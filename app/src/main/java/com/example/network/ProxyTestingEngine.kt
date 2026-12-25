package com.example.network

import com.example.data.db.AppSettingsEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import com.example.data.db.ProxyStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request

data class GeoIpDetails(
  val country: String?,
  val countryCode: String?,
  val region: String?,
  val city: String?,
  val timezone: String?,
  val utcOffsetSeconds: Int?,
  val exitIp: String?
)

data class ProxyCheckOutcome(
  val working: Boolean,
  val responseTimeMs: Long,
  val country: String?,
  val countryCode: String?,
  val region: String? = null,
  val city: String? = null,
  val timezone: String? = null,
  val utcOffsetSeconds: Int? = null,
  val exitIp: String?,
  val errorMessage: String?,
  val detectedProtocol: String? = null
)

class ProxyTestingEngine {

  private val sharedDispatcher = Dispatcher().apply {
    maxRequests = 128
    maxRequestsPerHost = 64
  }
  private val baseClient = OkHttpClient.Builder()
    .dispatcher(sharedDispatcher)
    .build()

  private val activeCalls = ConcurrentHashMap.newKeySet<Call>()
  private val cancelRequested = AtomicBoolean(false)

  fun resetCancellationFlag() {
    cancelRequested.set(false)
  }

  fun cancelActiveTests() {
    cancelRequested.set(true)
    activeCalls.forEach { call ->
      runCatching { call.cancel() }
    }
    activeCalls.clear()
    runCatching { sharedDispatcher.cancelAll() }
  }

  suspend fun testProxy(
    proxy: ProxyEntity,
    settings: AppSettingsEntity,
    autoProbeProtocol: Boolean = true
  ): ProxyCheckOutcome = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val assignedProto = ProxyProtocol.fromString(proxy.protocol)

    // Fast TCP pre-check: dead/firewalled endpoints fail quickly before spinning up TLS/HTTP/fallbacks
    val tcpTimeoutMs = (settings.proxyTimeoutSeconds.coerceIn(2, 5) * 1000)
    if (!ProxyOkHttpFactory.isTcpReachable(proxy.host, proxy.port, tcpTimeoutMs)) {
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      return@withContext ProxyCheckOutcome(
        working = false,
        responseTimeMs = elapsedMs,
        country = null,
        countryCode = null,
        exitIp = null,
        errorMessage = "Port ${proxy.port} unreachable or timed out (${tcpTimeoutMs}ms)"
      )
    }

    if (cancelRequested.get()) throw CancellationException("Proxy test cancelled")
    currentCoroutineContext().ensureActive()

    val primary = attemptWithProtocol(
      proxy = proxy,
      protocol = assignedProto,
      settings = settings,
      allowBackupUrls = true
    )
    if (primary.working || !autoProbeProtocol || cancelRequested.get()) {
      return@withContext primary
    }

    currentCoroutineContext().ensureActive()

    val fastProbeSettings = settings.copy(
      proxyTimeoutSeconds = settings.proxyTimeoutSeconds.coerceIn(2, 5)
    )
    val candidates = orderedProbeProtocols(proxy.port, assignedProto)
    for (candidateProto in candidates) {
      if (cancelRequested.get()) break
      currentCoroutineContext().ensureActive()
      val probeProxy = proxy.copy(protocol = candidateProto.name)
      val attempt = attemptWithProtocol(
        proxy = probeProxy,
        protocol = candidateProto,
        settings = fastProbeSettings,
        allowBackupUrls = false
      )
      if (attempt.working) {
        val totalElapsed = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(attempt.responseTimeMs)
        return@withContext attempt.copy(
          responseTimeMs = totalElapsed,
          detectedProtocol = candidateProto.name
        )
      }
    }

    return@withContext primary
  }

  private suspend fun attemptWithProtocol(
    proxy: ProxyEntity,
    protocol: ProxyProtocol,
    settings: AppSettingsEntity,
    allowBackupUrls: Boolean
  ): ProxyCheckOutcome {
    val startNs = System.nanoTime()
    val effectiveProxy = if (proxy.protocol == protocol.name) proxy else proxy.copy(protocol = protocol.name)
    val client = ProxyOkHttpFactory.createClient(
      proxy = effectiveProxy,
      timeoutSeconds = settings.proxyTimeoutSeconds,
      baseClient = baseClient
    )

    try {
      val primaryUrl = settings.proxyTestTargetUrl.ifBlank { "https://httpbin.org/ip" }
      val targetUrls = buildVerificationUrls(primaryUrl, allowBackupUrls)
      var lastError: String? = null
      var lastCode: Int? = null

      for (targetUrl in targetUrls) {
        if (cancelRequested.get()) throw CancellationException("Proxy test cancelled")
        currentCoroutineContext().ensureActive()

        var call: Call? = null
        try {
          val request = Request.Builder()
            .url(targetUrl)
            .header("User-Agent", "ProxyBrowserTestingManager/1.0")
            .header("Accept", "application/json,text/plain,*/*")
            .get()
            .build()

          call = client.newCall(request)
          activeCalls.add(call)
          call.execute().use { response ->
            val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
            val bodyStr = response.body?.string().orEmpty()

            if (!response.isSuccessful) {
              lastCode = response.code
              if (response.code == 407) {
                return ProxyCheckOutcome(
                  working = false,
                  responseTimeMs = elapsedMs,
                  country = null,
                  countryCode = null,
                  exitIp = null,
                  errorMessage = "Proxy Authentication Required (HTTP 407)"
                )
              }
              lastError = "HTTP ${response.code} ${response.message}"
              if (response.code == 429 || response.code >= 500) {
                return@use
              }
              return ProxyCheckOutcome(
                working = false,
                responseTimeMs = elapsedMs,
                country = null,
                countryCode = null,
                exitIp = null,
                errorMessage = lastError
              )
            }

            val parsedOriginIp = extractIpFromJsonOrPlain(bodyStr)
            val geoFromTarget = if (targetUrl.contains("ip-api.com")) parseIpApiDetails(bodyStr) else null
            val geo = geoFromTarget ?: if (settings.enableGeoIpLookup && !cancelRequested.get()) {
              lookupGeoThroughProxy(client)
            } else {
              null
            }

            return ProxyCheckOutcome(
              working = true,
              responseTimeMs = elapsedMs,
              country = geo?.country,
              countryCode = geo?.countryCode,
              region = geo?.region,
              city = geo?.city,
              timezone = geo?.timezone,
              utcOffsetSeconds = geo?.utcOffsetSeconds,
              exitIp = parsedOriginIp?.takeIf { it.isNotBlank() } ?: geo?.exitIp,
              errorMessage = null
            )
          }
        } catch (ce: CancellationException) {
          throw ce
        } catch (t: Throwable) {
          if (cancelRequested.get()) throw CancellationException("Proxy test cancelled")
          lastError = t.message?.take(180) ?: t::class.java.simpleName
          if (isProxyHandshakeOrConnectFailure(lastError)) {
            break
          }
        } finally {
          call?.let { activeCalls.remove(it) }
        }
      }

      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      return ProxyCheckOutcome(
        working = false,
        responseTimeMs = elapsedMs,
        country = null,
        countryCode = null,
        exitIp = null,
        errorMessage = lastError ?: lastCode?.let { "HTTP $it" } ?: "Connection failed"
      )
    } finally {
      runCatching { client.connectionPool.evictAll() }
    }
  }

  private fun buildVerificationUrls(primaryUrl: String, allowBackupUrls: Boolean): List<String> {
    val isDefaultHttpbin = primaryUrl.contains("httpbin.org/ip", ignoreCase = true)
    if (!isDefaultHttpbin) return listOf(primaryUrl)
    return if (allowBackupUrls) {
      listOf(
        "https://api.ipify.org?format=json",
        primaryUrl,
        "http://ip-api.com/json/?fields=status,country,countryCode,regionName,city,timezone,offset,query"
      )
    } else {
      listOf("https://api.ipify.org?format=json")
    }
  }

  private fun orderedProbeProtocols(port: Int, alreadyTried: ProxyProtocol): List<ProxyProtocol> {
    val preferred = when (port) {
      1080, 1081, 4145, 9050, 9150 -> listOf(
        ProxyProtocol.SOCKS5,
        ProxyProtocol.SOCKS4,
        ProxyProtocol.HTTP,
        ProxyProtocol.HTTPS
      )
      443, 8443 -> listOf(
        ProxyProtocol.HTTPS,
        ProxyProtocol.HTTP,
        ProxyProtocol.SOCKS5,
        ProxyProtocol.SOCKS4
      )
      else -> listOf(
        ProxyProtocol.HTTP,
        ProxyProtocol.SOCKS5,
        ProxyProtocol.SOCKS4,
        ProxyProtocol.HTTPS
      )
    }
    return preferred.filter { it != alreadyTried }
  }

  private fun isProxyHandshakeOrConnectFailure(error: String?): Boolean {
    if (error.isNullOrBlank()) return false
    val lower = error.lowercase()
    return "socks" in lower ||
      "connect rejected" in lower ||
      "econnrefused" in lower ||
      "connection refused" in lower ||
      "authentication" in lower
  }

  suspend fun resolveGeoIpForProxy(
    proxy: ProxyEntity,
    timeoutSeconds: Int
  ): GeoIpDetails? = withContext(Dispatchers.IO) {
    val client = ProxyOkHttpFactory.createClient(
      proxy = proxy,
      timeoutSeconds = timeoutSeconds.coerceIn(3, 8),
      baseClient = baseClient
    )
    try {
      lookupGeoThroughProxy(client)
    } finally {
      runCatching { client.connectionPool.evictAll() }
    }
  }

  private fun lookupGeoThroughProxy(client: OkHttpClient): GeoIpDetails? {
    val fastGeoClient = client.newBuilder()
      .callTimeout(4, TimeUnit.SECONDS)
      .readTimeout(4, TimeUnit.SECONDS)
      .build()
    var call: Call? = null
    return runCatching {
      val geoReq = Request.Builder()
        .url("http://ip-api.com/json/?fields=status,country,countryCode,regionName,city,timezone,offset,query")
        .header("User-Agent", "ProxyBrowserTestingManager/1.0")
        .get()
        .build()
      call = fastGeoClient.newCall(geoReq)
      activeCalls.add(call!!)
      call!!.execute().use { resp ->
        if (!resp.isSuccessful) return null
        val jsonStr = resp.body?.string().orEmpty()
        parseIpApiDetails(jsonStr)
      }
    }.also {
      call?.let { activeCalls.remove(it) }
    }.getOrNull()
  }

  private fun parseIpApiDetails(jsonStr: String): GeoIpDetails? {
    if (extractJsonString(jsonStr, "status") != "success") return null
    return GeoIpDetails(
      country = extractJsonString(jsonStr, "country")?.takeIf { it.isNotBlank() },
      countryCode = extractJsonString(jsonStr, "countryCode")?.takeIf { it.isNotBlank() },
      region = extractJsonString(jsonStr, "regionName")?.takeIf { it.isNotBlank() },
      city = extractJsonString(jsonStr, "city")?.takeIf { it.isNotBlank() },
      timezone = extractJsonString(jsonStr, "timezone")?.takeIf { it.isNotBlank() },
      utcOffsetSeconds = extractJsonInt(jsonStr, "offset"),
      exitIp = extractJsonString(jsonStr, "query")?.takeIf { it.isNotBlank() }
    )
  }

  private fun extractIpFromJsonOrPlain(body: String): String? {
    val trimmed = body.trim()
    if (trimmed.startsWith("{")) {
      return extractJsonString(trimmed, "origin")?.takeIf { it.isNotBlank() }
        ?: extractJsonString(trimmed, "ip")?.takeIf { it.isNotBlank() }
        ?: extractJsonString(trimmed, "query")?.takeIf { it.isNotBlank() }
    }
    val ipMatch = Regex("""^(\d{1,3}\.){3}\d{1,3}$""").find(trimmed)
    return ipMatch?.value
  }

  private fun extractJsonString(json: String, key: String): String? {
    val regex = Regex(""""${Regex.escape(key)}"\s*:\s*"([^"]*)"""")
    return regex.find(json)?.groupValues?.getOrNull(1)
  }

  private fun extractJsonInt(json: String, key: String): Int? {
    val regex = Regex(""""${Regex.escape(key)}"\s*:\s*(-?\d+)""")
    return regex.find(json)?.groupValues?.getOrNull(1)?.toIntOrNull()
  }
}

fun ProxyEntity.applyOutcome(outcome: ProxyCheckOutcome): ProxyEntity {
  return copy(
    protocol = outcome.detectedProtocol ?: protocol,
    status = if (outcome.working) ProxyStatus.WORKING.name else ProxyStatus.FAILED.name,
    responseTimeMs = outcome.responseTimeMs,
    country = outcome.country ?: if (outcome.working) country else null,
    countryCode = outcome.countryCode ?: if (outcome.working) countryCode else null,
    region = outcome.region ?: if (outcome.working) region else null,
    city = outcome.city ?: if (outcome.working) city else null,
    timezone = outcome.timezone ?: if (outcome.working) timezone else null,
    utcOffsetSeconds = outcome.utcOffsetSeconds ?: if (outcome.working) utcOffsetSeconds else null,
    exitIp = outcome.exitIp ?: if (outcome.working) exitIp else null,
    lastError = outcome.errorMessage,
    lastTestedAt = System.currentTimeMillis()
  )
}

fun ProxyEntity.applyGeoDetails(details: GeoIpDetails): ProxyEntity {
  return copy(
    country = details.country ?: country,
    countryCode = details.countryCode ?: countryCode,
    region = details.region ?: region,
    city = details.city ?: city,
    timezone = details.timezone ?: timezone,
    utcOffsetSeconds = details.utcOffsetSeconds ?: utcOffsetSeconds,
    exitIp = details.exitIp ?: exitIp
  )
}
