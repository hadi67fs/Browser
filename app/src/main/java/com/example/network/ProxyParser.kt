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
  val duplicateInInputCount: Int
)

object ProxyParser {

  private val schemeRegex = Regex("""^([a-zA-Z0-9]+)://(.+)$""")
  private val hostPortRegex = Regex("""^(\[[0-9a-fA-F:]+]|[^:\s/@]+):(\d{1,5})$""")
  private val hostPortUserPassRegex = Regex("""^(\[[0-9a-fA-F:]+]|[^:\s/@]+):(\d{1,5}):([^:\s]+):([^\s]+)$""")
  private val ipv4Regex = Regex("""^(\d{1,3}\.){3}\d{1,3}$""")
  private val domainRegex = Regex("""^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$|^[a-zA-Z0-9-]+$""")

  fun parseBulk(
    rawInput: String,
    defaultProtocol: ProxyProtocol = ProxyProtocol.HTTP
  ): ProxyParseResult {
    val validList = mutableListOf<ProxyEntity>()
    val invalidList = mutableListOf<InvalidProxyLine>()
    val seenKeys = mutableSetOf<String>()
    var duplicateInBatch = 0

    val lines = rawInput.split('\n', ';', ',')
    lines.forEachIndexed { index, rawLine ->
      val line = rawLine.trim()
      if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed

      when (val parsed = parseSingle(line, defaultProtocol)) {
        is SingleParseResult.Success -> {
          val key = parsed.proxy.normalizedEndpoint()
          if (seenKeys.add(key)) {
            validList.add(parsed.proxy)
          } else {
            duplicateInBatch++
          }
        }
        is SingleParseResult.Failure -> {
          invalidList.add(InvalidProxyLine(index + 1, line, parsed.reason))
        }
      }
    }

    return ProxyParseResult(
      valid = validList,
      invalid = invalidList,
      duplicateInInputCount = duplicateInBatch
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

    var protocol = defaultProtocol
    var remainder = trimmed

    val schemeMatch = schemeRegex.matchEntire(trimmed)
    if (schemeMatch != null) {
      val rawScheme = schemeMatch.groupValues[1].lowercase()
      protocol = when (rawScheme) {
        "http" -> ProxyProtocol.HTTP
        "https" -> ProxyProtocol.HTTPS
        "socks4", "socks4a" -> ProxyProtocol.SOCKS4
        "socks5", "socks5h", "socks" -> ProxyProtocol.SOCKS5
        else -> return SingleParseResult.Failure("Unsupported protocol '$rawScheme'")
      }
      remainder = schemeMatch.groupValues[2].trim().trimEnd('/')
    }

    var username: String? = null
    var password: String? = null
    var hostPart = remainder

    if ('@' in remainder) {
      val atIdx = remainder.lastIndexOf('@')
      val creds = remainder.substring(0, atIdx)
      hostPart = remainder.substring(atIdx + 1)
      val colonIdx = creds.indexOf(':')
      if (colonIdx <= 0 || colonIdx == creds.length - 1) {
        return SingleParseResult.Failure("Invalid credentials format (expected user:pass@host:port)")
      }
      username = creds.substring(0, colonIdx)
      password = creds.substring(colonIdx + 1)
    } else {
      val hpup = hostPortUserPassRegex.matchEntire(remainder)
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

  private fun isValidHost(host: String): Boolean {
    if (host.isBlank() || host.length > 253) return false
    if (host.contains(':')) {
      // Basic IPv6 literal check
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
