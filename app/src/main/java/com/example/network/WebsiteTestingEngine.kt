package com.example.network

import com.example.browser.PreloadedMainResponse
import com.example.data.db.AppSettingsEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ProxyEntity
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

data class WebsiteTestOutcome(
  val passed: Boolean,
  val httpStatusCode: Int?,
  val httpProtocol: String?,
  val contentType: String?,
  val contentLengthBytes: Long?,
  val ttfbMs: Long?,
  val loadDurationMs: Long,
  val pageTitle: String?,
  val renderingSummary: String?,
  val headersSummary: String?,
  val errorMessage: String?,
  val finalUrl: String? = null,
  val preloadedResponse: PreloadedMainResponse? = null
)

class WebsiteTestingEngine {

  private val titleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
  private val viewportRegex = Regex("""<meta[^>]+name=["']viewport["'][^>]*>""", RegexOption.IGNORE_CASE)
  private val activeCalls = ConcurrentHashMap.newKeySet<Call>()

  fun cancelActiveTests() {
    activeCalls.forEach { call ->
      runCatching { call.cancel() }
    }
    activeCalls.clear()
  }

  suspend fun runTest(
    url: String,
    proxy: ProxyEntity?,
    profile: DeviceProfileEntity?,
    settings: AppSettingsEntity
  ): WebsiteTestOutcome = runTestWithClient(
    url = url,
    proxy = proxy,
    profile = profile,
    settings = settings,
    existingClient = null
  )

  suspend fun runTestWithClient(
    url: String,
    proxy: ProxyEntity?,
    profile: DeviceProfileEntity?,
    settings: AppSettingsEntity,
    existingClient: OkHttpClient?
  ): WebsiteTestOutcome = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val ownsClient = existingClient == null
    val client = existingClient ?: ProxyOkHttpFactory.createClient(
      proxy = proxy,
      timeoutSeconds = settings.proxyTimeoutSeconds.coerceAtLeast(15)
    )

    var call: Call? = null
    try {
      val geoContext = TimezoneLocaleHelper.buildContext(proxy)
      val reqBuilder = Request.Builder().url(url).get()
      if (profile != null) {
        reqBuilder.header("User-Agent", profile.userAgent)
        val platformHint = when (profile.category) {
          "Windows" -> "\"Windows\""
          "macOS", "MacBook" -> "\"macOS\""
          else -> "\"Android\""
        }
        reqBuilder.header("Sec-CH-UA-Platform", platformHint)
        reqBuilder.header("Sec-CH-UA-Mobile", if (profile.category == "Android") "?1" else "?0")
      }
      reqBuilder.header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
      reqBuilder.header("Accept-Language", geoContext.acceptLanguageHeader)

      call = client.newCall(reqBuilder.build())
      activeCalls.add(call)
      call.execute().use { response ->
        val ttfbMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val bodyBytes = response.body?.bytes() ?: ByteArray(0)
        val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(ttfbMs)
        val contentType = response.header("Content-Type")
        val mimeType = contentType?.substringBefore(';')?.trim()?.ifBlank { "text/html" } ?: "text/html"
        val encoding = contentType
          ?.substringAfter("charset=", "")
          ?.substringBefore(';')
          ?.trim()
          ?.ifBlank { "UTF-8" }
          ?: "UTF-8"
        val finalUrl = response.request.url.toString()

        val bodyText = if (contentType?.contains("text", ignoreCase = true) == true ||
          contentType?.contains("html", ignoreCase = true) == true ||
          contentType?.contains("json", ignoreCase = true) == true
        ) {
          bodyBytes.toString(Charsets.UTF_8)
        } else {
          ""
        }

        val title = titleRegex.find(bodyText)?.groupValues?.getOrNull(1)
          ?.replace(Regex("\\s+"), " ")
          ?.trim()
          ?.take(120)
        val hasViewport = viewportRegex.containsMatchIn(bodyText)
        val isHtml = contentType?.contains("html", ignoreCase = true) == true
        val renderCheck = buildString {
          if (!isHtml) {
            append("Non-HTML payload (${contentType ?: "unknown"})")
          } else {
            append(if (hasViewport) "Responsive viewport meta present" else "No viewport meta tag detected")
            if (bodyText.contains("<script", ignoreCase = true)) append(" • Scripts detected")
            if (profile != null) append(" • Target ${profile.viewportWidthDp}x${profile.viewportHeightDp}dp")
          }
        }

        val filteredHeaders = mutableMapOf<String, String>()
        for (i in 0 until response.headers.size) {
          val name = response.headers.name(i)
          if (!name.equals("Set-Cookie", ignoreCase = true) &&
            !name.equals("Content-Encoding", ignoreCase = true) &&
            !name.equals("Transfer-Encoding", ignoreCase = true) &&
            !name.equals("Content-Length", ignoreCase = true)
          ) {
            filteredHeaders[name] = response.headers.value(i)
          }
        }

        val headersText = response.headers.toMultimap()
          .entries
          .take(12)
          .joinToString("\n") { (k, v) -> "$k: ${v.joinToString(", ")}" }

        val passed = response.isSuccessful
        val preloaded = if (passed) {
          PreloadedMainResponse(
            url = finalUrl,
            statusCode = response.code,
            statusMessage = response.message.ifBlank { "OK" },
            mimeType = mimeType,
            encoding = encoding,
            headers = filteredHeaders,
            bodyBytes = bodyBytes
          )
        } else {
          null
        }

        WebsiteTestOutcome(
          passed = passed,
          httpStatusCode = response.code,
          httpProtocol = response.protocol.toString(),
          contentType = contentType,
          contentLengthBytes = bodyBytes.size.toLong(),
          ttfbMs = ttfbMs,
          loadDurationMs = totalMs,
          pageTitle = title,
          renderingSummary = renderCheck,
          headersSummary = headersText,
          errorMessage = if (passed) null else "HTTP ${response.code} ${response.message}",
          finalUrl = finalUrl,
          preloadedResponse = preloaded
        )
      }
    } catch (e: IOException) {
      val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      WebsiteTestOutcome(
        passed = false,
        httpStatusCode = null,
        httpProtocol = null,
        contentType = null,
        contentLengthBytes = null,
        ttfbMs = null,
        loadDurationMs = totalMs,
        pageTitle = null,
        renderingSummary = "Connection failed before DOM load",
        headersSummary = null,
        errorMessage = e.message ?: "Network I/O error"
      )
    } catch (t: Throwable) {
      val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      WebsiteTestOutcome(
        passed = false,
        httpStatusCode = null,
        httpProtocol = null,
        contentType = null,
        contentLengthBytes = null,
        ttfbMs = null,
        loadDurationMs = totalMs,
        pageTitle = null,
        renderingSummary = "Test aborted with error",
        headersSummary = null,
        errorMessage = t.message ?: t::class.java.simpleName
      )
    } finally {
      call?.let { activeCalls.remove(it) }
      if (ownsClient) {
        runCatching { client.dispatcher.executorService.shutdown() }
        runCatching { client.connectionPool.evictAll() }
      }
    }
  }
}
