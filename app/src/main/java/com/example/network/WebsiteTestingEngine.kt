package com.example.network

import com.example.data.db.AppSettingsEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ProxyEntity
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
  val errorMessage: String?
)

class WebsiteTestingEngine {

  private val titleRegex = Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
  private val viewportRegex = Regex("""<meta[^>]+name=["']viewport["'][^>]*>""", RegexOption.IGNORE_CASE)

  suspend fun runTest(
    url: String,
    proxy: ProxyEntity?,
    profile: DeviceProfileEntity?,
    settings: AppSettingsEntity
  ): WebsiteTestOutcome = withContext(Dispatchers.IO) {
    val startNs = System.nanoTime()
    val client = ProxyOkHttpFactory.createClient(
      proxy = proxy,
      timeoutSeconds = settings.proxyTimeoutSeconds.coerceAtLeast(10)
    )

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

      client.newCall(reqBuilder.build()).execute().use { response ->
        val ttfbMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val bodyBytes = response.body?.bytes() ?: ByteArray(0)
        val totalMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(ttfbMs)
        val contentType = response.header("Content-Type")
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

        val headersText = response.headers.toMultimap()
          .entries
          .take(12)
          .joinToString("\n") { (k, v) -> "$k: ${v.joinToString(", ")}" }

        val passed = response.isSuccessful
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
          errorMessage = if (passed) null else "HTTP ${response.code} ${response.message}"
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
      client.dispatcher.executorService.shutdown()
      client.connectionPool.evictAll()
    }
  }
}
