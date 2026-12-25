package com.example.network

import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol

data class InvalidProxyLine(
  val lineNumber: Int,
  val rawText: String,
  val reason: String
)

data class ProxyParseResult(
  val valid: List<ProxyEntity>,
  val invalid: List<InvalidProxyLine>,
  val duplicateInInputCount: Int,
  val detectedProtocolCounts: Map<String, Int> = emptyMap()
)

object ProxyParser {

  private val schemeRegex = Regex("""^([a-zA-Z0-9]+)://(.+)$""")
  private val embeddedSchemeRegex = Regex("""([a-zA-Z0-9]+://[^\s,;]+)""")
  private val hostPortRegex = Regex("""^(\[[0-9a-fA-F:]+]|[^:\s/@]+):(\d{1,5})$""")
  private val hostPortUserPassRegex = Regex("""^(\[[0-9a-fA-F:]+]|[^:\s/@]+):(\d{1,5}):([^:\s]+):([^\s]+)$""")
  private val endpointWithOptionalCredsRegex = Regex(
    """(?:[^\s:@,;|\[\]()]+:[^\s@,;|\[\]()]+@)?(?:\[[0-9a-fA-F:]+]|(?:[a-zA-Z0-9-]+\.)+[a-zA-Z]{2,}|(?:\d{1,3}\.){3}\d{1,3}):\d{1,5}(?::[^\s:;,|()]+:[^\s:;,|()]+)?"""
  )
  private val bareHostPortTokenRegex = Regex(
    """(?:\[[0-9a-fA-F:]+]|(?:\d{1,3}\.){3}\d{1,3}|[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}):\d{1,5}"""
  )
  private val inlineProtoTokenRegex = Regex("""(?<![a-zA-Z0-9])(socks5h?|socks4a?|https?|socks)(?![a-zA-Z0-9])""", RegexOption.IGNORE_CASE)
  private val ipv4Regex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
  private val domainRegex = Regex("""^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$|^[a-zA-Z0-9-]+$""")
  private val csvHeaderKeywords = setOf("ip", "host", "address", "proxy", "server", "port", "protocol", "type", "country")

  fun parseBulk(
    rawInput: String,
    defaultProtocol: ProxyProtocol = ProxyProtocol.HTTP
  ): ProxyParseResult {
    val validList = mutableListOf<ProxyEntity>()
    val invalidList = mutableListOf<InvalidProxyLine>()
    val seenKeys = mutableSetOf<String>()
    val protoCounts = linkedMapOf<String, Int>()
    var duplicateInBatch = 0
    var activeSectionProtocol: ProxyProtocol? = null

    val rawLines = rawInput.split('\n', '\r')
    var logicalLineNumber = 0
    for (rawLine in rawLines) {
      val trimmedLine = rawLine.trim()
      if (trimmedLine.isEmpty()) continue
      logicalLineNumber++

      // Check section header or comment line (e.g. "# SOCKS5 proxies", "=== HTTP ===", "SOCKS4:")
      if (trimmedLine.startsWith("#") || trimmedLine.startsWith("//") || !trimmedLine.any { it.isDigit() }) {
        val headerProto = detectInlineProtocol(trimmedLine)
        if (headerProto != null) {
          activeSectionProtocol = headerProto
        }
        continue
      }

      if (isCsvHeaderLine(trimmedLine)) continue

      // Split on ';' always; split on ',' only if multiple host:port endpoints appear on the same line
      val semiParts = trimmedLine.split(';').map { it.trim() }.filter { it.isNotEmpty() }
      val entries = mutableListOf<String>()
      for (part in semiParts) {
        val endpointMatches = bareHostPortTokenRegex.findAll(part).count()
        if (endpointMatches > 1 && ',' in part) {
          part.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { entries.add(it) }
        } else {
          entries.add(part)
        }
      }

      val effectiveDefault = activeSectionProtocol ?: defaultProtocol
      for (entry in entries) {
        when (val parsed = parseSingle(entry, effectiveDefault)) {
          is SingleParseResult.Success -> {
            val key = parsed.proxy.normalizedEndpoint()
            if (seenKeys.add(key)) {
              validList.add(parsed.proxy)
              protoCounts[parsed.proxy.protocol] = (protoCounts[parsed.proxy.protocol] ?: 0) + 1
            } else {
              duplicateInBatch++
            }
          }
          is SingleParseResult.Failure -> {
            invalidList.add(InvalidProxyLine(logicalLineNumber, entry, parsed.reason))
          }
        }
      }
    }

    return ProxyParseResult(
      valid = validList,
      invalid = invalidList,
      duplicateInInputCount = duplicateInBatch,
      detectedProtocolCounts = protoCounts
    )
  }

  sealed class SingleParseResult {
    data class Success(val proxy: ProxyEntity) : SingleParseResult()
    data class Failure(val reason: String) : SingleParseResult()
  }

  fun parseSingle(
    raw: String,
    defaultProtocol: ProxyProtocol = ProxyProtocol.HTTP
  ): SingleParseResult {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return SingleParseResult.Failure("Empty entry")

    // If line has an explicit scheme:// at start, keep strict scheme validation (e.g. reject ftp://)
    val directSchemeMatch = schemeRegex.matchEntire(trimmed)
    if (directSchemeMatch != null) {
      val rawScheme = directSchemeMatch.groupValues[1].lowercase()
      val schemeProto = protocolFromToken(rawScheme)
        ?: return SingleParseResult.Failure("Unsupported protocol '$rawScheme'")
      val cleanRemainder = directSchemeMatch.groupValues[2]
        .substringBefore('#')
        .trim()
        .split(Regex("""[\s|,]+"""))
        .firstOrNull { it.isNotBlank() }
        ?.trimEnd('/')
        .orEmpty()
      return buildProxyEntity(cleanRemainder, schemeProto)
    }

    // Check if an embedded scheme:// exists inside a mixed text/CSV line (e.g. "US | socks5://1.2.3.4:1080 | fast")
    val embeddedMatch = embeddedSchemeRegex.find(trimmed)
    if (embeddedMatch != null) {
      val token = embeddedMatch.groupValues[1]
      val innerScheme = schemeRegex.matchEntire(token)
      if (innerScheme != null) {
        val rawScheme = innerScheme.groupValues[1].lowercase()
        val schemeProto = protocolFromToken(rawScheme)
          ?: return SingleParseResult.Failure("Unsupported protocol '$rawScheme'")
        return buildProxyEntity(innerScheme.groupValues[2].trim().trimEnd('/'), schemeProto)
      }
    }

    // Detect inline protocol labels anywhere on the line (e.g. "1.2.3.4:1080 SOCKS5", "socks4 1.2.3.4 4145", "1.2.3.4,1080,HTTPS,DE")
    val detectedInlineProto = detectInlineProtocol(trimmed) ?: defaultProtocol

    // Try extracting a standard endpoint token (optional user:pass@ + host:port + optional :user:pass)
    val endpointCandidate = endpointWithOptionalCredsRegex.find(trimmed)?.value
    if (endpointCandidate != null) {
      return buildProxyEntity(endpointCandidate, detectedInlineProto)
    }

    // Try CSV / whitespace / pipe-delimited host + port (e.g. "1.2.3.4,1080,SOCKS5" or "socks5 1.2.3.4 1080 user pass")
    val nonProtoTokens = trimmed
      .replace("#", " ")
      .split(Regex("""[\s,;|()\[\]]+"""))
      .map { it.trim() }
      .filter { it.isNotEmpty() && protocolFromToken(it.trimEnd(':').lowercase()) == null }

    if (nonProtoTokens.size >= 2) {
      val first = nonProtoTokens[0]
      val second = nonProtoTokens[1]
      if (isValidHost(first) && second.toIntOrNull() in 1..65535) {
        val combined = if (nonProtoTokens.size >= 4) {
          "$first:$second:${nonProtoTokens[2]}:${nonProtoTokens[3]}"
        } else {
          "$first:$second"
        }
        return buildProxyEntity(combined, detectedInlineProto)
      }
    }

    return buildProxyEntity(trimmed, detectedInlineProto)
  }

  private fun buildProxyEntity(endpoint: String, protocol: ProxyProtocol): SingleParseResult {
    var username: String? = null
    var password: String? = null
    var hostPart = endpoint

    if ('@' in endpoint) {
      val atIdx = endpoint.lastIndexOf('@')
      val creds = endpoint.substring(0, atIdx)
      hostPart = endpoint.substring(atIdx + 1)
      val colonIdx = creds.indexOf(':')
      if (colonIdx <= 0 || colonIdx == creds.length - 1) {
        return SingleParseResult.Failure("Invalid credentials format (expected user:pass@host:port)")
      }
      username = creds.substring(0, colonIdx)
      password = creds.substring(colonIdx + 1)
    } else {
      val hpup = hostPortUserPassRegex.matchEntire(endpoint)
      if (hpup != null) {
        hostPart = "${hpup.groupValues[1]}:${hpup.groupValues[2]}"
        username = hpup.groupValues[3]
        password = hpup.groupValues[4]
      }
    }

    val hpMatch = hostPortRegex.matchEntire(hostPart)
      ?: return SingleParseResult.Failure(
        if (isValidHost(hostPart)) "Missing port — use IP:PORT (e.g. $hostPart:8080)"
        else "Invalid host:port format"
      )

    val host = hpMatch.groupValues[1].removePrefix("[").removeSuffix("]")
    val port = hpMatch.groupValues[2].toIntOrNull()
      ?: return SingleParseResult.Failure("Invalid port number")

    if (port !in 1..65535) {
      return SingleParseResult.Failure("Port $port out of range (1..65535)")
    }

    if (!isValidHost(host)) {
      return SingleParseResult.Failure("Invalid host '$host'")
    }

    return SingleParseResult.Success(
      ProxyEntity(
        host = host.lowercase(),
        port = port,
        protocol = protocol.name,
        username = username,
        password = password
      )
    )
  }

  private fun detectInlineProtocol(text: String): ProxyProtocol? {
    val matches = inlineProtoTokenRegex.findAll(text).mapNotNull { m ->
      protocolFromToken(m.groupValues[1].lowercase())
    }.toList()
    // Prefer specific protocols (SOCKS5/SOCKS4/HTTPS) if present
    return matches.firstOrNull { it != ProxyProtocol.HTTP } ?: matches.firstOrNull()
  }

  private fun protocolFromToken(token: String): ProxyProtocol? = when (token) {
    "http" -> ProxyProtocol.HTTP
    "https" -> ProxyProtocol.HTTPS
    "socks4", "socks4a" -> ProxyProtocol.SOCKS4
    "socks5", "socks5h", "socks" -> ProxyProtocol.SOCKS5
    else -> null
  }

  private fun isCsvHeaderLine(line: String): Boolean {
    val tokens = line.lowercase().split(',', ';', '\t', '|').map { it.trim() }.filter { it.isNotEmpty() }
    if (tokens.size < 2) return false
    val keywordHits = tokens.count { it in csvHeaderKeywords }
    return keywordHits >= 2 && !line.any { it.isDigit() }
  }

  private fun isValidHost(host: String): Boolean {
    if (host.isBlank() || host.length > 253) return false
    if (host.contains(':')) {
      return host.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' }
    }
    if (ipv4Regex.matches(host)) {
      return host.split('.').all { octet ->
        val num = octet.toIntOrNull() ?: return false
        num in 0..255
      }
    }
    return domainRegex.matches(host)
  }

  fun formatExport(proxies: List<ProxyEntity>): String {
    return proxies.joinToString(separator = "\n") { proxy ->
      val scheme = proxy.protocol.lowercase()
      if (!proxy.username.isNullOrBlank() && !proxy.password.isNullOrBlank()) {
        "$scheme://${proxy.username}:${proxy.password}@${proxy.host}:${proxy.port}"
      } else {
        "$scheme://${proxy.host}:${proxy.port}"
      }
    }
  }
}
