package com.example.browser

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.data.db.BrowserSessionEntity
import com.example.data.db.ProxyEntity
import java.io.ByteArrayInputStream
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import okhttp3.Cache
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import com.example.network.ProxyOkHttpFactory

/**
 * Per-session isolated cookie jar so sessions never leak cookies or session tokens to each other.
 */
class IsolatedCookieJar : CookieJar {
  private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

  override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
    val hostKey = url.host.lowercase()
    val list = store.getOrPut(hostKey) { mutableListOf() }
    synchronized(list) {
      for (cookie in cookies) {
        list.removeAll { it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path }
        if (cookie.expiresAt > System.currentTimeMillis()) {
          list.add(cookie)
        }
      }
    }
  }

  override fun loadForRequest(url: HttpUrl): List<Cookie> {
    val now = System.currentTimeMillis()
    val result = mutableListOf<Cookie>()
    store.values.forEach { list ->
      synchronized(list) {
        list.removeAll { it.expiresAt <= now }
        list.filterTo(result) { it.matches(url) }
      }
    }
    return result
  }

  fun countCookies(): Int = store.values.sumOf { synchronized(it) { it.size } }

  fun clear() {
    store.clear()
  }
}

data class PreloadedMainResponse(
  val url: String,
  val statusCode: Int,
  val statusMessage: String,
  val mimeType: String,
  val encoding: String,
  val headers: Map<String, String>,
  val bodyBytes: ByteArray
)

data class SessionRuntimeContext(
  val sessionId: String,
  val profileKey: String,
  val cacheDir: File,
  val cookieJar: IsolatedCookieJar,
  val cache: Cache,
  val okHttpClient: OkHttpClient,
  val usesWebKitMultiProfile: Boolean,
  val preloadedResponses: ConcurrentHashMap<String, PreloadedMainResponse> = ConcurrentHashMap()
)

class BrowserSessionManager(private val appContext: Context) {

  private val contexts = ConcurrentHashMap<String, SessionRuntimeContext>()
  private val sessionsRootDir: File by lazy {
    File(appContext.cacheDir, "isolated_sessions").apply { mkdirs() }
  }

  @Volatile
  private var cachedMultiProfileSupport: Boolean? = null

  fun isMultiProfileSupported(): Boolean {
    cachedMultiProfileSupport?.let { return it }
    val supported = runCatching { WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE) }.getOrDefault(false)
    cachedMultiProfileSupport = supported
    return supported
  }

  fun engineCapabilitiesSummary(): String {
    val pkgVersion = runCatching {
      WebViewCompat.getCurrentWebViewPackage(appContext)?.versionName
    }.getOrNull()
    return if (!pkgVersion.isNullOrBlank()) {
      "WebView $pkgVersion • Per-Session Isolated Cookie/Cache Sandbox"
    } else {
      "Isolated WebView + Per-Session OkHttp Cookie/Cache Sandbox"
    }
  }

  fun getOrCreateContext(
    session: BrowserSessionEntity,
    proxy: ProxyEntity?,
    timeoutSeconds: Int
  ): SessionRuntimeContext {
    return contexts.getOrPut(session.id) {
      val sessionDir = File(sessionsRootDir, session.profileKey).apply { mkdirs() }
      val httpCacheDir = File(sessionDir, "http_cache").apply { mkdirs() }
      val cache = Cache(httpCacheDir, 10L * 1024L * 1024L) // 10 MB isolated disk cache
      val cookieJar = IsolatedCookieJar()
      val client = ProxyOkHttpFactory.createClient(
        proxy = proxy,
        timeoutSeconds = timeoutSeconds,
        cookieJar = cookieJar,
        cache = cache
      )
      SessionRuntimeContext(
        sessionId = session.id,
        profileKey = session.profileKey,
        cacheDir = sessionDir,
        cookieJar = cookieJar,
        cache = cache,
        okHttpClient = client,
        usesWebKitMultiProfile = cachedMultiProfileSupport == true
      )
    }
  }

  fun rebuildContext(
    session: BrowserSessionEntity,
    proxy: ProxyEntity?,
    timeoutSeconds: Int
  ): SessionRuntimeContext {
    releaseContext(session.id)
    return getOrCreateContext(session, proxy, timeoutSeconds)
  }

  fun applyWebKitProfileIfSupported(webView: WebView, profileKey: String): Boolean {
    if (!isMultiProfileSupported()) return false
    return runCatching {
      ProfileStore.getInstance().getOrCreateProfile(profileKey)
      WebViewCompat.setProfile(webView, profileKey)
      true
    }.getOrDefault(false)
  }

  fun cleanupWebView(webView: WebView, clearSharedWebStorage: Boolean = false) {
    runCatching {
      webView.stopLoading()
      webView.onPause()
      if (clearSharedWebStorage) {
        webView.clearCache(true)
        webView.clearFormData()
        webView.clearHistory()
        android.webkit.WebStorage.getInstance().deleteAllData()
        android.webkit.CookieManager.getInstance().removeAllCookies(null)
      }
      webView.webViewClient = android.webkit.WebViewClient()
      webView.webChromeClient = null
      (webView.parent as? android.view.ViewGroup)?.removeView(webView)
      webView.loadUrl("about:blank")
      webView.removeAllViews()
      webView.destroy()
    }
  }

  fun storePreloadedMainResponse(sessionId: String, preloaded: PreloadedMainResponse) {
    contexts[sessionId]?.preloadedResponses?.put(preloaded.url, preloaded)
  }

  /**
   * Routes GET/HEAD HTTP(S) WebView requests through the session's isolated OkHttpClient so each
   * session uses its own proxy (HTTP/HTTPS/SOCKS4/SOCKS5), cookie jar, and HTTP cache.
   */
  fun interceptRequest(
    context: SessionRuntimeContext,
    request: WebResourceRequest,
    userAgent: String,
    onLog: (level: String, message: String) -> Unit,
    acceptLanguage: String? = null,
    timezoneShimScript: String? = null
  ): WebResourceResponse? {
    val method = request.method.uppercase()
    val urlStr = request.url.toString()
    if (!urlStr.startsWith("http://") && !urlStr.startsWith("https://")) return null
    if (method != "GET" && method != "HEAD") return null

    // Serve preloaded main-frame document once to avoid hitting rate-limited proxies twice
    if (request.isForMainFrame && method == "GET") {
      val preloaded = context.preloadedResponses.remove(urlStr)
        ?: context.preloadedResponses.remove(urlStr.trimEnd('/'))
      if (preloaded != null) {
        val bytes = injectTimezoneShimIfHtml(preloaded.bodyBytes, preloaded.mimeType, timezoneShimScript)
        onLog("NET", "${preloaded.statusCode} PRELOADED $urlStr (${bytes.size} B)")
        return WebResourceResponse(
          preloaded.mimeType,
          preloaded.encoding,
          preloaded.statusCode,
          preloaded.statusMessage.ifBlank { "OK" },
          preloaded.headers,
          ByteArrayInputStream(bytes)
        )
      }
    }

    return try {
      val reqBuilder = Request.Builder().url(urlStr)
      if (method == "HEAD") reqBuilder.head() else reqBuilder.get()

      request.requestHeaders?.forEach { (k, v) ->
        if (!k.equals("Cookie", ignoreCase = true) &&
          !k.equals("Host", ignoreCase = true) &&
          !k.equals("Accept-Language", ignoreCase = true) &&
          !k.equals("Accept-Encoding", ignoreCase = true) &&
          !k.equals("Connection", ignoreCase = true) &&
          !k.equals("Keep-Alive", ignoreCase = true) &&
          !k.equals("Proxy-Connection", ignoreCase = true) &&
          !k.equals("Transfer-Encoding", ignoreCase = true) &&
          !k.equals("Content-Length", ignoreCase = true)
        ) {
          reqBuilder.header(k, v)
        }
      }
      reqBuilder.header("User-Agent", userAgent)
      if (!acceptLanguage.isNullOrBlank()) {
        reqBuilder.header("Accept-Language", acceptLanguage)
      }

      val response = context.okHttpClient.newCall(reqBuilder.build()).execute()
      val contentTypeHeader = response.header("Content-Type") ?: "text/html; charset=utf-8"
      val mimeType = contentTypeHeader.substringBefore(';').trim().ifBlank { "text/html" }
      val encoding = contentTypeHeader
        .substringAfter("charset=", "")
        .substringBefore(';')
        .trim()
        .ifBlank { "UTF-8" }

      val responseHeaders = mutableMapOf<String, String>()
      for (i in 0 until response.headers.size) {
        val name = response.headers.name(i)
        if (!name.equals("Set-Cookie", ignoreCase = true) &&
          !name.equals("Content-Encoding", ignoreCase = true) &&
          !name.equals("Transfer-Encoding", ignoreCase = true) &&
          !name.equals("Content-Length", ignoreCase = true)
        ) {
          responseHeaders[name] = response.headers.value(i)
        }
      }

      var bytes = response.body?.bytes() ?: ByteArray(0)
      response.close()

      if (request.isForMainFrame) {
        bytes = injectTimezoneShimIfHtml(bytes, mimeType, timezoneShimScript)
        onLog("NET", "${response.code} $method $urlStr (${bytes.size} B)")
      }

      WebResourceResponse(
        mimeType,
        encoding,
        response.code,
        response.message.ifBlank { "OK" },
        responseHeaders,
        ByteArrayInputStream(bytes)
      )
    } catch (t: Throwable) {
      if (request.isForMainFrame) {
        onLog("ERROR", "Request failed for $urlStr: ${t.message ?: t::class.java.simpleName}")
      }
      val errorHtml = """
        <html><body style="font-family:sans-serif;padding:24px;background:#0b1017;color:#e2e8f0;">
        <h3>Session Proxy Request Failed</h3>
        <p><strong>URL:</strong> ${urlStr.escapeHtml()}</p>
        <p><strong>Error:</strong> ${(t.message ?: t::class.java.simpleName).escapeHtml()}</p>
        </body></html>
      """.trimIndent().toByteArray(Charsets.UTF_8)
      WebResourceResponse(
        "text/html",
        "UTF-8",
        502,
        "Bad Gateway",
        mapOf("Content-Type" to "text/html; charset=utf-8"),
        ByteArrayInputStream(errorHtml)
      )
    }
  }

  fun getCookieCount(sessionId: String): Int = contexts[sessionId]?.cookieJar?.countCookies() ?: 0

  fun getCacheSizeBytes(profileKey: String): Long {
    val dir = File(sessionsRootDir, profileKey)
    if (!dir.exists()) return 0L
    return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
  }

  fun resetSessionData(sessionId: String, profileKey: String) {
    contexts[sessionId]?.let { ctx ->
      ctx.cookieJar.clear()
      runCatching { ctx.cache.evictAll() }
    }
    releaseContext(sessionId)

    val dir = File(sessionsRootDir, profileKey)
    if (dir.exists()) {
      dir.deleteRecursively()
    }
    if (cachedMultiProfileSupport == true && !profileKey.startsWith("wtest_")) {
      android.os.Handler(android.os.Looper.getMainLooper()).post {
        runCatching { ProfileStore.getInstance().deleteProfile(profileKey) }
      }
    }
  }

  private fun injectTimezoneShimIfHtml(
    bytes: ByteArray,
    mimeType: String,
    timezoneShimScript: String?
  ): ByteArray {
    if (timezoneShimScript.isNullOrBlank() || !mimeType.contains("html", ignoreCase = true)) {
      return bytes
    }
    val html = bytes.toString(Charsets.UTF_8)
    val scriptTag = "<script>$timezoneShimScript</script>"
    val injected = when {
      html.contains("<head>", ignoreCase = true) ->
        html.replaceFirst(Regex("<head>", RegexOption.IGNORE_CASE), "<head>$scriptTag")
      html.contains("<html", ignoreCase = true) ->
        html.replaceFirst(Regex("(<html[^>]*>)", RegexOption.IGNORE_CASE), "$1<head>$scriptTag</head>")
      else -> "$scriptTag$html"
    }
    return injected.toByteArray(Charsets.UTF_8)
  }

  fun cancelWebsiteTestContexts() {
    contexts.keys.filter { it.startsWith("wtest_") }.forEach { key ->
      contexts[key]?.let { ctx ->
        runCatching { ctx.okHttpClient.dispatcher.cancelAll() }
        runCatching { ctx.okHttpClient.connectionPool.evictAll() }
      }
    }
  }

  fun releaseContext(sessionId: String) {
    contexts.remove(sessionId)?.let { ctx ->
      runCatching { ctx.okHttpClient.dispatcher.cancelAll() }
      runCatching { ctx.okHttpClient.dispatcher.executorService.shutdown() }
      runCatching { ctx.okHttpClient.connectionPool.evictAll() }
      runCatching { ctx.cache.close() }
    }
  }

  fun getActiveContextCount(): Int = contexts.size
}

private fun String.escapeHtml(): String =
  replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
