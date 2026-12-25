package com.example

import android.app.Application
import com.example.browser.BrowserSessionManager
import com.example.data.db.AppDatabase
import com.example.data.repository.AppRepository
import com.example.network.NetworkConnectivityMonitor
import com.example.network.ProxyTestingEngine
import com.example.network.WebsiteTestingEngine
import java.io.File

class AppContainer(application: Application) {
  val database: AppDatabase by lazy { AppDatabase.getInstance(application) }
  val repository: AppRepository by lazy { AppRepository(database) }
  val networkMonitor: NetworkConnectivityMonitor by lazy { NetworkConnectivityMonitor(application) }
  val proxyTestingEngine: ProxyTestingEngine by lazy { ProxyTestingEngine() }
  val websiteTestingEngine: WebsiteTestingEngine by lazy { WebsiteTestingEngine() }
  val browserSessionManager: BrowserSessionManager by lazy { BrowserSessionManager(application) }
}

class ProxyBrowserApp : Application() {
  lateinit var container: AppContainer
    private set

  override fun onCreate() {
    super.onCreate()
    clearStaleWebViewVariationsSeed()
    container = AppContainer(this)
  }

  private fun clearStaleWebViewVariationsSeed() {
    runCatching {
      val webViewDir = File(applicationInfo.dataDir, "app_webview")
      if (webViewDir.exists()) {
        File(webViewDir, "variations_seed").takeIf { it.exists() }?.delete()
        File(webViewDir, "variations_seed_new").takeIf { it.exists() }?.delete()
        File(webViewDir, "variations_stamp").takeIf { it.exists() }?.delete()
      }
    }
  }
}
