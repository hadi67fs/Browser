package com.example.network

import com.example.data.db.AppSettingsEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
  val errorMessage: String?
)

class ProxyTestingEngine {

  suspend fun testProxy(
    proxy: ProxyEntity,
    settings: AppSettingsEntity
  ): ProxyCheckOutcome = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val client = ProxyOkHttpFactory.createClient(
      proxy = proxy,
      timeoutSeconds = settings.proxyTimeoutSeconds
    )

    try {
      val targetUrl = settings.proxyTestTargetUrl.ifBlank { "https://httpbin.org/ip" }
      val request = Request.Builder()
        .url(targetUrl)
        .header("User-Agent", "ProxyBrowserTestingManager/1.0")
        .header("Accept", "application/json,text/plain,*/*")
        .get()
        .build()

      client.newCall(request).execute().use { response ->
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val bodyStr = response.body?.string().orEmpty()

        if (!response.isSuccessful) {
          val msg = if (response.code == 407) {
            "Proxy Authentication Required (HTTP 407)"
          } else {
            "HTTP ${response.code} ${response.message}"
          }
          return@withContext ProxyCheckOutcome(
            working = false,
            responseTimeMs = elapsedMs,
            country = null,
            countryCode = null,
            exitIp = null,
            errorMessage = msg
          )
        }

        val parsedOriginIp = extractIpFromJson(bodyStr)
        val geo = if (settings.enableGeoIpLookup) lookupGeoThroughProxy(client) else null

        return@withContext ProxyCheckOutcome(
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
    } catch (t: Throwable) {
      val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      return@withContext ProxyCheckOutcome(
        working = false,
        responseTimeMs = elapsedMs,
        country = null,
        countryCode = null,
        exitIp = null,
        errorMessage = t.message?.take(180) ?: t::class.java.simpleName
      )
    } finally {
      client.dispatcher.executorService.shutdown()
      client.connectionPool.evictAll()
    }
  }

  suspend fun resolveGeoIpForProxy(
    proxy: ProxyEntity,
    timeoutSeconds: Int
  ): GeoIpDetails? = withContext(Dispatchers.IO) {
    val client = ProxyOkHttpFactory.createClient(proxy = proxy, timeoutSeconds = timeoutSeconds)
    try {
      lookupGeoThroughProxy(client)
    } finally {
      client.dispatcher.executorService.shutdown()
      client.connectionPool.evictAll()
    }
  }

  private fun lookupGeoThroughProxy(client: OkHttpClient): GeoIpDetails? {
    return runCatching {
      val geoReq = Request.Builder()
        .url("http://ip-api.com/json/?fields=status,country,countryCode,regionName,city,timezone,offset,query")
        .header("User-Agent", "ProxyBrowserTestingManager/1.0")
        .get()
        .build()
      client.newCall(geoReq).execute().use { resp ->
        if (!resp.isSuccessful) return null
        val jsonStr = resp.body?.string().orEmpty()
        if (extractJsonString(jsonStr, "status") == "success") {
          GeoIpDetails(
            country = extractJsonString(jsonStr, "country")?.takeIf { it.isNotBlank() },
            countryCode = extractJsonString(jsonStr, "countryCode")?.takeIf { it.isNotBlank() },
            region = extractJsonString(jsonStr, "regionName")?.takeIf { it.isNotBlank() },
            city = extractJsonString(jsonStr, "city")?.takeIf { it.isNotBlank() },
            timezone = extractJsonString(jsonStr, "timezone")?.takeIf { it.isNotBlank() },
            utcOffsetSeconds = extractJsonInt(jsonStr, "offset"),
            exitIp = extractJsonString(jsonStr, "query")?.takeIf { it.isNotBlank() }
          )
        } else {
          null
        }
      }
    }.getOrNull()
  }

  private fun extractIpFromJson(body: String): String? {
    if (!body.trimStart().startsWith("{")) return null
    return extractJsonString(body, "origin")?.takeIf { it.isNotBlank() }
      ?: extractJsonString(body, "ip")?.takeIf { it.isNotBlank() }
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
