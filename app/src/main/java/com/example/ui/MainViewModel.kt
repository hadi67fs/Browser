package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.browser.BrowserSessionManager
import com.example.browser.SessionRuntimeContext
import com.example.data.db.ActivityEventEntity
import com.example.data.db.AppSettingsEntity
import com.example.data.db.BrowserSessionEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ErrorLogEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import com.example.data.db.ProxyStatus
import com.example.data.db.SessionLogEntity
import com.example.data.db.SessionStatus
import com.example.data.db.TestStatus
import com.example.data.db.WebsiteTestEntity
import com.example.data.repository.AppRepository
import com.example.network.InvalidProxyLine
import com.example.network.NetworkConnectivityMonitor
import com.example.network.NetworkHealthStatus
import com.example.network.ProxyGeoContext
import com.example.network.ProxyParser
import com.example.network.ProxyTestingEngine
import com.example.network.TimezoneLocaleHelper
import com.example.network.WebsiteTestingEngine
import com.example.network.applyGeoDetails
import com.example.network.applyOutcome
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

data class DashboardSummary(
  val totalProxies: Int = 0,
  val workingProxies: Int = 0,
  val failedProxies: Int = 0,
  val untestedProxies: Int = 0,
  val totalSessions: Int = 0,
  val activeSessions: Int = 0,
  val completedTests: Int = 0,
  val failedTests: Int = 0
)

data class ProxyTestingProgress(
  val isRunning: Boolean = false,
  val testedCount: Int = 0,
  val totalCount: Int = 0,
  val currentEndpoint: String? = null
)

data class ProxyImportReport(
  val addedCount: Int,
  val skippedDuplicates: Int,
  val invalidLines: List<InvalidProxyLine>,
  val detectedProtocolCounts: Map<String, Int> = emptyMap()
)

enum class WebsiteTestProxyMode(val label: String) {
  ROTATE_WORKING("Rotate Working Proxies"),
  SINGLE_PROXY("Selected Proxy"),
  DIRECT("Direct (No Proxy)")
}

data class ActiveDwellSession(
  val runKey: String,
  val url: String,
  val proxy: ProxyEntity?,
  val profile: DeviceProfileEntity,
  val geoContext: ProxyGeoContext,
  val sessionContext: SessionRuntimeContext,
  val dwellTotalSeconds: Int,
  val dwellRemainingSeconds: Int,
  val currentProxyIndex: Int,
  val totalProxiesInBatch: Int,
  val pageTitle: String? = null,
  val httpStatusCode: Int? = null
)

data class WebsiteTestRunState(
  val isRunning: Boolean = false,
  val activeUrl: String? = null,
  val statusMessage: String? = null,
  val activeDwell: ActiveDwellSession? = null,
  val completedCount: Int = 0,
  val totalCount: Int = 0,
  val latestResult: WebsiteTestEntity? = null
)

class MainViewModel(
  private val repository: AppRepository,
  private val proxyEngine: ProxyTestingEngine,
  private val websiteEngine: WebsiteTestingEngine,
  val sessionManager: BrowserSessionManager,
  private val networkMonitor: NetworkConnectivityMonitor? = null
) : ViewModel() {

  val networkStatus: StateFlow<NetworkHealthStatus> = networkMonitor?.status
    ?: MutableStateFlow(NetworkHealthStatus(true, "Network Ready")).asStateFlow()

  val proxies: StateFlow<List<ProxyEntity>> = repository.proxies
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val deviceProfiles: StateFlow<List<DeviceProfileEntity>> = repository.deviceProfiles
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val sessions: StateFlow<List<BrowserSessionEntity>> = repository.sessions
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val websiteTests: StateFlow<List<WebsiteTestEntity>> = repository.websiteTests
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val errorLogs: StateFlow<List<ErrorLogEntity>> = repository.errorLogs
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val recentActivity: StateFlow<List<ActivityEventEntity>> = repository.recentActivity
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

  val settings: StateFlow<AppSettingsEntity> = repository.settings
    .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppSettingsEntity())

  val dashboardSummary: StateFlow<DashboardSummary> = combine(
    proxies,
    sessions,
    websiteTests
  ) { proxyList, sessionList, testList ->
    DashboardSummary(
      totalProxies = proxyList.size,
      workingProxies = proxyList.count { it.status == ProxyStatus.WORKING.name },
      failedProxies = proxyList.count { it.status == ProxyStatus.FAILED.name },
      untestedProxies = proxyList.count { it.status == ProxyStatus.UNTESTED.name || it.status == ProxyStatus.TESTING.name },
      totalSessions = sessionList.size,
      activeSessions = sessionList.count { it.status == SessionStatus.RUNNING.name },
      completedTests = testList.count { it.status == TestStatus.PASSED.name },
      failedTests = testList.count { it.status == TestStatus.FAILED.name }
    )
  }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardSummary())

  private val _proxyProgress = MutableStateFlow(ProxyTestingProgress())
  val proxyProgress: StateFlow<ProxyTestingProgress> = _proxyProgress.asStateFlow()

  private val _lastImportReport = MutableStateFlow<ProxyImportReport?>(null)
  val lastImportReport: StateFlow<ProxyImportReport?> = _lastImportReport.asStateFlow()

  private val _websiteTestState = MutableStateFlow(WebsiteTestRunState())
  val websiteTestState: StateFlow<WebsiteTestRunState> = _websiteTestState.asStateFlow()

  private val _uiMessage = MutableStateFlow<String?>(null)
  val uiMessage: StateFlow<String?> = _uiMessage.asStateFlow()

  private var proxyTestJob: Job? = null
  private var singleProxyTestJob: Job? = null
  private var websiteTestJob: Job? = null
  private var autoAssignCursor = 0

  init {
    viewModelScope.launch {
      repository.ensureSeeded()
    }
  }

  fun consumeUiMessage() {
    _uiMessage.value = null
  }

  fun showMessage(message: String) {
    _uiMessage.value = message
  }

  fun dismissImportReport() {
    _lastImportReport.value = null
  }

  private val _isImportingProxies = MutableStateFlow(false)
  val isImportingProxies: StateFlow<Boolean> = _isImportingProxies.asStateFlow()

  fun importBulkProxies(rawInput: String, defaultProtocolOverride: ProxyProtocol? = null) {
    viewModelScope.launch {
      _isImportingProxies.value = true
      try {
        val currentSettings = repository.getSettings()
        val defaultProto = defaultProtocolOverride ?: ProxyProtocol.fromString(currentSettings.defaultProxyProtocol)
        val parseResult = withContext(Dispatchers.Default) {
          ProxyParser.parseBulk(rawInput, defaultProto)
        }

        if (parseResult.valid.isEmpty() && parseResult.invalid.isEmpty()) {
          _uiMessage.value = "Paste one or more proxies before importing."
          return@launch
        }

        val (added, skippedDb) = withContext(Dispatchers.IO) {
          repository.insertProxiesDeduplicated(parseResult.valid)
        }
        val totalDupes = skippedDb + parseResult.duplicateInInputCount

        _lastImportReport.value = ProxyImportReport(
          addedCount = added,
          skippedDuplicates = totalDupes,
          invalidLines = parseResult.invalid,
          detectedProtocolCounts = parseResult.detectedProtocolCounts
        )
      } finally {
        _isImportingProxies.value = false
      }
    }
  }

  fun testProxies(onlyUntested: Boolean = false) {
    if (proxyTestJob?.isActive == true) return
    networkMonitor?.refresh()
    if (networkMonitor != null && !networkMonitor.readCurrentStatus().isOnline) {
      _uiMessage.value = "No internet connection detected on device. Check Wi-Fi or mobile data."
      return
    }

    proxyEngine.resetCancellationFlag()
    proxyTestJob = viewModelScope.launch {
      val currentSettings = repository.getSettings()
      val all = repository.getAllProxies()
      val targets = if (onlyUntested) {
        all.filter { it.status == ProxyStatus.UNTESTED.name || it.status == ProxyStatus.FAILED.name }
      } else {
        all
      }

      if (targets.isEmpty()) {
        _uiMessage.value = if (onlyUntested) "No untested or failed proxies to check." else "No proxies available to test."
        return@launch
      }

      val total = targets.size
      val completed = AtomicInteger(0)
      val workingCount = AtomicInteger(0)
      val failedCount = AtomicInteger(0)

      _proxyProgress.value = ProxyTestingProgress(isRunning = true, testedCount = 0, totalCount = total)

      val semaphore = Semaphore(currentSettings.proxyConcurrencyLimit.coerceIn(1, 50))

      try {
        coroutineScope {
          targets.map { proxy ->
            launch {
              semaphore.withPermit {
                ensureActive()
                _proxyProgress.update { it.copy(currentEndpoint = proxy.displayAddress()) }

                val outcome = proxyEngine.testProxy(proxy, currentSettings, autoProbeProtocol = true)
                ensureActive()
                val updated = proxy.applyOutcome(outcome)
                repository.updateProxy(updated)

                if (outcome.working) {
                  workingCount.incrementAndGet()
                } else {
                  failedCount.incrementAndGet()
                  if (total <= 20) {
                    repository.logError(
                      source = "PROXY_ENGINE",
                      summary = "Proxy failed: ${proxy.displayAddress()}",
                      details = outcome.errorMessage ?: "Connection failed"
                    )
                  }
                }

                val done = completed.incrementAndGet()
                _proxyProgress.update { it.copy(testedCount = done) }
              }
            }
          }
        }

        if (total > 20 && failedCount.get() > 0) {
          repository.logError(
            source = "PROXY_ENGINE",
            summary = "Batch proxy test: ${failedCount.get()} of $total failed",
            details = "${workingCount.get()} working, ${failedCount.get()} failed across $total tested endpoints."
          )
        }

        repository.logActivity(
          category = "PROXY",
          title = "Proxy batch test finished ($total tested)",
          subtitle = "${workingCount.get()} working • ${failedCount.get()} failed"
        )
        _uiMessage.value = "Tested $total proxies: ${workingCount.get()} working, ${failedCount.get()} failed."
      } catch (_: CancellationException) {
        withContext(NonCancellable) {
          repository.resetStuckTestingProxies()
          repository.logActivity(
            category = "PROXY",
            title = "Proxy testing stopped",
            subtitle = "${completed.get()} of $total completed before stop"
          )
          _uiMessage.value = "Proxy testing stopped (${completed.get()}/$total completed)."
        }
      } finally {
        withContext(NonCancellable) {
          _proxyProgress.update { it.copy(isRunning = false, currentEndpoint = null) }
        }
      }
    }
  }

  fun testSingleProxy(proxy: ProxyEntity) {
    networkMonitor?.refresh()
    if (networkMonitor != null && !networkMonitor.readCurrentStatus().isOnline) {
      _uiMessage.value = "No internet connection detected on device."
      return
    }
    proxyEngine.resetCancellationFlag()
    singleProxyTestJob?.cancel()
    singleProxyTestJob = viewModelScope.launch {
      try {
        val currentSettings = repository.getSettings()
        repository.updateProxy(proxy.copy(status = ProxyStatus.TESTING.name, lastError = null))
        val outcome = proxyEngine.testProxy(proxy, currentSettings, autoProbeProtocol = true)
        val updated = proxy.applyOutcome(outcome)
        repository.updateProxy(updated)
        if (!outcome.working) {
          repository.logError(
            source = "PROXY_ENGINE",
            summary = "Proxy failed: ${proxy.displayAddress()}",
            details = outcome.errorMessage ?: "Connection failed"
          )
        }
        val protoNote = outcome.detectedProtocol?.let { " [Detected $it]" } ?: ""
        _uiMessage.value = if (outcome.working) {
          "${proxy.host}:${proxy.port} OK$protoNote (${outcome.responseTimeMs} ms)"
        } else {
          "${proxy.host}:${proxy.port} failed: ${outcome.errorMessage}"
        }
      } catch (_: CancellationException) {
        withContext(NonCancellable) {
          repository.resetStuckTestingProxies()
        }
      }
    }
  }

  fun stopProxyTesting() {
    proxyEngine.cancelActiveTests()
    proxyTestJob?.cancel()
    singleProxyTestJob?.cancel()
    _proxyProgress.update { it.copy(isRunning = false, currentEndpoint = null) }
    viewModelScope.launch(NonCancellable) {
      repository.resetStuckTestingProxies()
    }
  }

  fun updateProxy(proxy: ProxyEntity) {
    viewModelScope.launch {
      repository.updateProxy(proxy)
      _uiMessage.value = "Updated ${proxy.displayAddress()}"
    }
  }

  fun deleteProxy(id: Long) {
    viewModelScope.launch {
      repository.deleteProxy(id)
    }
  }

  fun deleteFailedProxies() {
    viewModelScope.launch {
      repository.deleteFailedProxies()
      _uiMessage.value = "Removed failed proxies."
    }
  }

  fun clearAllProxies() {
    viewModelScope.launch {
      stopProxyTesting()
      repository.clearAllProxies()
      _uiMessage.value = "All proxies cleared."
    }
  }

  fun buildExportContent(onlyWorking: Boolean): String {
    val list = if (onlyWorking) {
      proxies.value.filter { it.status == ProxyStatus.WORKING.name }
    } else {
      proxies.value
    }
    return ProxyParser.formatExport(list)
  }

  fun addCustomDeviceProfile(
    name: String,
    brand: String,
    category: String,
    osVersion: String,
    ramProfile: String,
    storageProfile: String,
    screenResolution: String,
    screenSize: String,
    browserCompatibility: String,
    userAgent: String,
    viewportWidthDp: Int,
    viewportHeightDp: Int
  ) {
    viewModelScope.launch {
      val androidMajor = if (category == "Android") {
        Regex("""(\d+)""").find(osVersion)?.groupValues?.getOrNull(1)?.toIntOrNull()
      } else null
      repository.saveCustomProfile(
        DeviceProfileEntity(
          name = name.trim(),
          brand = brand.trim(),
          category = category,
          osVersion = osVersion.trim(),
          androidMajorVersion = androidMajor,
          ramProfile = ramProfile.trim(),
          storageProfile = storageProfile.trim(),
          screenResolution = screenResolution.trim(),
          screenSize = screenSize.trim(),
          browserCompatibility = browserCompatibility.trim(),
          userAgent = userAgent.trim(),
          viewportWidthDp = viewportWidthDp.coerceIn(320, 1920),
          viewportHeightDp = viewportHeightDp.coerceIn(480, 1440),
          devicePixelRatio = if (category == "Android") 3.0f else 1.0f,
          isCustom = true
        )
      )
      _uiMessage.value = "Saved custom profile '$name'."
    }
  }

  fun deleteCustomProfile(id: Long) {
    viewModelScope.launch {
      repository.deleteCustomProfile(id)
      _uiMessage.value = "Custom profile deleted."
    }
  }

  fun createBrowserSession(
    name: String,
    proxyId: Long?,
    profileId: Long?,
    targetUrl: String,
    autoAssignProfile: Boolean
  ) {
    viewModelScope.launch {
      val normalizedUrl = normalizeUrl(targetUrl)
      if (normalizedUrl == null) {
        _uiMessage.value = "Enter a valid http:// or https:// website URL."
        return@launch
      }

      val allProfiles = repository.getAllDeviceProfiles()
      if (allProfiles.isEmpty()) {
        _uiMessage.value = "No device profiles available."
        return@launch
      }

      val selectedProfile = if (autoAssignProfile || profileId == null) {
        val picked = allProfiles[autoAssignCursor % allProfiles.size]
        autoAssignCursor++
        picked
      } else {
        allProfiles.firstOrNull { it.id == profileId } ?: allProfiles.first()
      }

      val selectedProxy = if (proxyId != null) repository.getProxyById(proxyId) else null
      val shortId = "SES-" + UUID.randomUUID().toString().take(6).uppercase()
      val profileKey = "session_${shortId.lowercase().replace('-', '_')}"

      val session = BrowserSessionEntity(
        id = shortId,
        name = name.trim().ifBlank {
          if (selectedProfile.name.startsWith(selectedProfile.brand, ignoreCase = true)) selectedProfile.name
          else "${selectedProfile.brand} ${selectedProfile.name}"
        },
        profileKey = profileKey,
        proxyId = selectedProxy?.id,
        proxyLabel = selectedProxy?.displayAddress() ?: "Direct (No Proxy)",
        proxyStatusSnapshot = selectedProxy?.status ?: "DIRECT",
        deviceProfileId = selectedProfile.id,
        deviceProfileName = "${selectedProfile.name} (${selectedProfile.osVersion})",
        browserEngine = sessionManager.engineCapabilitiesSummary(),
        targetUrl = normalizedUrl,
        currentUrl = normalizedUrl,
        status = SessionStatus.IDLE.name,
        autoAssigned = autoAssignProfile
      )

      repository.upsertSession(session)
      repository.addSessionLog(
        shortId,
        "INFO",
        "Created isolated session $shortId • Profile: ${selectedProfile.name} • Proxy: ${session.proxyLabel}"
      )
      repository.logActivity(
        category = "SESSION",
        title = "Created session $shortId",
        subtitle = "${selectedProfile.name} via ${session.proxyLabel}"
      )
      _uiMessage.value = "Session $shortId created."
    }
  }

  fun startSession(sessionId: String, onStarted: (() -> Unit)? = null) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId) ?: return@launch
      val currentSettings = repository.getSettings()
      if (session.status != SessionStatus.RUNNING.name) {
        val running = repository.countRunningSessions()
        if (running >= currentSettings.maxActiveSessions) {
          _uiMessage.value = "Active session limit (${currentSettings.maxActiveSessions}) reached. Stop another session or raise limit in Settings."
          return@launch
        }
      }

      val proxy = session.proxyId?.let { repository.getProxyById(it) }
      sessionManager.getOrCreateContext(session, proxy, currentSettings.proxyTimeoutSeconds.coerceAtLeast(15))
      val updated = session.copy(
        status = SessionStatus.RUNNING.name,
        proxyLabel = proxy?.displayAddress() ?: "Direct (No Proxy)",
        proxyStatusSnapshot = proxy?.status ?: "DIRECT",
        startedAt = session.startedAt ?: System.currentTimeMillis(),
        updatedAt = System.currentTimeMillis()
      )
      repository.upsertSession(updated)
      repository.addSessionLog(sessionId, "INFO", "Session started (${updated.browserEngine})")
      repository.logActivity("SESSION", "Started $sessionId", updated.targetUrl)
      onStarted?.invoke()
    }
  }

  fun stopSession(sessionId: String) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId) ?: return@launch
      sessionManager.releaseContext(sessionId)
      repository.upsertSession(
        session.copy(
          status = SessionStatus.STOPPED.name,
          updatedAt = System.currentTimeMillis()
        )
      )
      repository.addSessionLog(sessionId, "INFO", "Session stopped and network pool released")
      repository.logActivity("SESSION", "Stopped $sessionId", session.name)
    }
  }

  fun resetSessionData(sessionId: String) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId) ?: return@launch
      sessionManager.resetSessionData(session.id, session.profileKey)
      repository.clearSessionLogs(sessionId)
      repository.upsertSession(
        session.copy(
          cookieCount = 0,
          cacheBytes = 0L,
          currentUrl = session.targetUrl,
          status = if (session.status == SessionStatus.RUNNING.name) SessionStatus.STOPPED.name else session.status,
          updatedAt = System.currentTimeMillis()
        )
      )
      repository.addSessionLog(sessionId, "INFO", "Session cookies, cache, and storage wiped")
      repository.logActivity("SESSION", "Reset data for $sessionId", "Cookies & cache cleared")
      _uiMessage.value = "Session $sessionId data reset."
    }
  }

  fun deleteSession(sessionId: String) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId)
      if (session != null) {
        sessionManager.resetSessionData(session.id, session.profileKey)
      } else {
        sessionManager.releaseContext(sessionId)
      }
      repository.deleteSession(sessionId)
      _uiMessage.value = "Session $sessionId closed and deleted."
    }
  }

  fun updateSessionAssignment(sessionId: String, proxyId: Long?, profileId: Long, targetUrl: String) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId) ?: return@launch
      val normalizedUrl = normalizeUrl(targetUrl) ?: session.targetUrl
      val proxy = proxyId?.let { repository.getProxyById(it) }
      val profile = repository.getDeviceProfileById(profileId) ?: return@launch
      val currentSettings = repository.getSettings()

      if (session.status == SessionStatus.RUNNING.name) {
        sessionManager.rebuildContext(session, proxy, currentSettings.proxyTimeoutSeconds.coerceAtLeast(15))
      }

      repository.upsertSession(
        session.copy(
          proxyId = proxy?.id,
          proxyLabel = proxy?.displayAddress() ?: "Direct (No Proxy)",
          proxyStatusSnapshot = proxy?.status ?: "DIRECT",
          deviceProfileId = profile.id,
          deviceProfileName = "${profile.name} (${profile.osVersion})",
          targetUrl = normalizedUrl,
          currentUrl = normalizedUrl,
          autoAssigned = false,
          updatedAt = System.currentTimeMillis()
        )
      )
      repository.addSessionLog(sessionId, "INFO", "Reassigned to ${profile.name} via ${proxy?.displayAddress() ?: "Direct"}")
      _uiMessage.value = "Updated assignment for $sessionId."
    }
  }

  fun recordSessionPageUpdate(sessionId: String, url: String) {
    viewModelScope.launch {
      val session = repository.getSessionById(sessionId) ?: return@launch
      val cookies = sessionManager.getCookieCount(sessionId)
      val cacheBytes = sessionManager.getCacheSizeBytes(session.profileKey)
      repository.upsertSession(
        session.copy(
          currentUrl = url,
          cookieCount = cookies,
          cacheBytes = cacheBytes,
          updatedAt = System.currentTimeMillis()
        )
      )
    }
  }

  fun appendSessionLog(sessionId: String, level: String, message: String) {
    viewModelScope.launch {
      repository.addSessionLog(sessionId, level, message)
    }
  }

  fun observeSession(sessionId: String): Flow<BrowserSessionEntity?> =
    repository.observeSessionById(sessionId)

  fun observeSessionLogs(sessionId: String): Flow<List<SessionLogEntity>> =
    repository.observeSessionLogs(sessionId)

  fun startWebsiteTest(
    urlInput: String,
    proxyMode: WebsiteTestProxyMode,
    selectedProxyId: Long?,
    randomizeProfile: Boolean,
    selectedProfileId: Long?,
    dwellSeconds: Int,
    sessionId: String? = null
  ) {
    val normalized = normalizeUrl(urlInput)
    if (normalized == null) {
      _uiMessage.value = "Enter a valid website URL (e.g. https://example.com)."
      return
    }
    networkMonitor?.refresh()
    if (networkMonitor != null && !networkMonitor.readCurrentStatus().isOnline) {
      _uiMessage.value = "No internet connection detected on device. Check Wi-Fi or mobile data."
      return
    }
    if (websiteTestJob?.isActive == true) return

    val boundedDwell = dwellSeconds.coerceIn(5, 60)
    proxyEngine.resetCancellationFlag()

    websiteTestJob = viewModelScope.launch {
      var activeRunKey: String? = null
      var currentRunningRecord: WebsiteTestEntity? = null
      var completedRuns = 0
      var totalRuns = 0

      try {
        val currentSettings = repository.getSettings()
        repository.updateSettings(
          currentSettings.copy(
            websiteTestDwellSeconds = boundedDwell,
            autoRandomizeProfile = randomizeProfile
          )
        )

        val proxyQueue: List<ProxyEntity?> = when (proxyMode) {
          WebsiteTestProxyMode.DIRECT -> listOf(null)
          WebsiteTestProxyMode.SINGLE_PROXY -> {
            val p = selectedProxyId?.let { repository.getProxyById(it) }
            if (p == null) {
              _uiMessage.value = "Select a proxy or switch to Direct / Rotate Working mode."
              return@launch
            }
            listOf(p)
          }
          WebsiteTestProxyMode.ROTATE_WORKING -> {
            val working = repository.getAllProxies().filter { it.status == ProxyStatus.WORKING.name }
            if (working.isEmpty()) {
              _uiMessage.value = "No working proxies available. Test your proxies first or pick Selected/Direct."
              return@launch
            }
            working
          }
        }

        var lastUsedProfileId: Long? = null
        totalRuns = proxyQueue.size
        _websiteTestState.value = WebsiteTestRunState(
          isRunning = true,
          activeUrl = normalized,
          statusMessage = "Preparing test queue ($totalRuns route${if (totalRuns == 1) "" else "s"})...",
          completedCount = 0,
          totalCount = totalRuns
        )

        for ((index, rawProxy) in proxyQueue.withIndex()) {
          ensureActive()

          val profile = if (randomizeProfile) {
            repository.pickRandomAndroidOrAnyProfile(excludeProfileId = lastUsedProfileId, preferAndroid = true)
          } else {
            selectedProfileId?.let { repository.getDeviceProfileById(it) }
              ?: repository.getAllDeviceProfiles().firstOrNull()
          }

          if (profile == null) {
            _uiMessage.value = "No device profiles available."
            break
          }
          lastUsedProfileId = profile.id

          val routeLabel = rawProxy?.displayAddress() ?: "Direct (No Proxy)"
          _websiteTestState.update {
            it.copy(
              isRunning = true,
              activeUrl = normalized,
              statusMessage = "Route ${index + 1}/$totalRuns: Connecting via $routeLabel...",
              activeDwell = null,
              completedCount = index,
              totalCount = totalRuns
            )
          }

          // Enrich proxy Geo-IP if missing (only before page fetch, never colliding with WebView)
          var effectiveProxy = rawProxy
          if (effectiveProxy != null &&
            currentSettings.enableGeoIpLookup &&
            (effectiveProxy.timezone.isNullOrBlank() || effectiveProxy.exitIp.isNullOrBlank())
          ) {
            val geo = proxyEngine.resolveGeoIpForProxy(effectiveProxy, currentSettings.proxyTimeoutSeconds)
            ensureActive()
            if (geo != null) {
              effectiveProxy = effectiveProxy.applyGeoDetails(geo)
              repository.updateProxy(effectiveProxy)
            }
          }

          val geoContext = TimezoneLocaleHelper.buildContext(effectiveProxy)
          val deviceSpecs = "${profile.name} • ${profile.osVersion} • ${profile.ramProfile} RAM • ${profile.storageProfile} ROM"
          val runKey = "wtest_${System.currentTimeMillis()}_$index"
          activeRunKey = runKey

          val dummySession = BrowserSessionEntity(
            id = runKey,
            name = "Website Test",
            profileKey = runKey,
            proxyId = effectiveProxy?.id,
            proxyLabel = effectiveProxy?.displayAddress() ?: "Direct (No Proxy)",
            deviceProfileId = profile.id,
            deviceProfileName = profile.name,
            browserEngine = "Isolated WebView Dwell Runner",
            targetUrl = normalized,
            currentUrl = normalized
          )
          val sessionCtx = sessionManager.getOrCreateContext(
            dummySession,
            effectiveProxy,
            currentSettings.proxyTimeoutSeconds.coerceAtLeast(15)
          )

          val initialRecord = WebsiteTestEntity(
            url = normalized,
            proxyId = effectiveProxy?.id,
            proxyLabel = effectiveProxy?.displayAddress() ?: "Direct (No Proxy)",
            deviceProfileId = profile.id,
            deviceProfileName = "${profile.name} (${profile.osVersion})",
            sessionId = sessionId,
            status = TestStatus.RUNNING.name,
            proxyExitIp = geoContext.exitIp,
            proxyLocation = geoContext.locationAddress,
            proxyTimezone = geoContext.ianaTimezone,
            dwellSeconds = boundedDwell,
            deviceSpecs = deviceSpecs
          )
          val rowId = repository.insertWebsiteTest(initialRecord)
          val runningRecord = initialRecord.copy(id = rowId)
          currentRunningRecord = runningRecord

          _websiteTestState.update {
            it.copy(
              statusMessage = "Route ${index + 1}/$totalRuns: Loading $normalized via $routeLabel...",
              latestResult = runningRecord
            )
          }

          // Fetch main page ONCE via sessionCtx.okHttpClient before mounting WebView (prevents double-hitting proxy)
          val outcome = websiteEngine.runTestWithClient(
            url = normalized,
            proxy = effectiveProxy,
            profile = profile,
            settings = currentSettings,
            existingClient = sessionCtx.okHttpClient
          )
          ensureActive()

          if (outcome.passed) {
            outcome.preloadedResponse?.let { preloaded ->
              sessionManager.storePreloadedMainResponse(runKey, preloaded)
            }
            val displayUrl = outcome.finalUrl ?: normalized

            _websiteTestState.update {
              it.copy(
                statusMessage = null,
                activeDwell = ActiveDwellSession(
                  runKey = runKey,
                  url = displayUrl,
                  proxy = effectiveProxy,
                  profile = profile,
                  geoContext = geoContext,
                  sessionContext = sessionCtx,
                  dwellTotalSeconds = boundedDwell,
                  dwellRemainingSeconds = boundedDwell,
                  currentProxyIndex = index + 1,
                  totalProxiesInBatch = totalRuns,
                  pageTitle = outcome.pageTitle,
                  httpStatusCode = outcome.httpStatusCode
                )
              )
            }

            // Keep isolated WebView open for the configured dwell duration (5s - 60s)
            for (sec in boundedDwell downTo 1) {
              ensureActive()
              _websiteTestState.update { state ->
                state.copy(
                  activeDwell = state.activeDwell?.copy(dwellRemainingSeconds = sec)
                )
              }
              delay(1000L)
            }
          }

          val completedRecord = runningRecord.copy(
            status = if (outcome.passed) TestStatus.PASSED.name else TestStatus.FAILED.name,
            httpStatusCode = outcome.httpStatusCode,
            httpProtocol = outcome.httpProtocol,
            contentType = outcome.contentType,
            contentLengthBytes = outcome.contentLengthBytes,
            ttfbMs = outcome.ttfbMs,
            loadDurationMs = outcome.loadDurationMs,
            pageTitle = _websiteTestState.value.activeDwell?.pageTitle ?: outcome.pageTitle,
            renderingSummary = "${outcome.renderingSummary ?: ""} • TZ ${geoContext.ianaTimezone} • Dwell ${if (outcome.passed) boundedDwell else 0}s".trim(),
            headersSummary = outcome.headersSummary,
            errorMessage = outcome.errorMessage
          )
          repository.updateWebsiteTest(completedRecord)
          currentRunningRecord = null
          completedRuns = index + 1

          _websiteTestState.update {
            it.copy(
              activeDwell = null,
              completedCount = completedRuns,
              latestResult = completedRecord
            )
          }

          if (!outcome.passed) {
            repository.logError(
              source = "WEBSITE_TEST",
              summary = "Website test failed: $normalized",
              details = "${runningRecord.proxyLabel} • ${outcome.errorMessage ?: "HTTP error"}"
            )
          } else {
            repository.logActivity(
              category = "WEBSITE_TEST",
              title = "Passed HTTP ${outcome.httpStatusCode} (${boundedDwell}s) • $normalized",
              subtitle = "${profile.name} (${profile.osVersion}) • ${geoContext.ianaTimezone} • ${runningRecord.proxyLabel}"
            )
          }

          withContext(NonCancellable) {
            delay(150L)
            sessionManager.resetSessionData(runKey, runKey)
            activeRunKey = null
          }
        }

        _uiMessage.value = "Completed website test across $totalRuns route${if (totalRuns == 1) "" else "s"}."
      } catch (_: CancellationException) {
        withContext(NonCancellable) {
          currentRunningRecord?.let { running ->
            val stopped = running.copy(
              status = TestStatus.STOPPED.name,
              errorMessage = "Test stopped by user"
            )
            repository.updateWebsiteTest(stopped)
            _websiteTestState.update { it.copy(latestResult = stopped) }
          }
          repository.stopAllRunningWebsiteTests()
          _uiMessage.value = "Website testing stopped ($completedRuns/$totalRuns completed)."
        }
      } finally {
        withContext(NonCancellable) {
          activeRunKey?.let { key ->
            delay(120L)
            sessionManager.resetSessionData(key, key)
          }
          repository.stopAllRunningWebsiteTests()
          _websiteTestState.update {
            it.copy(
              isRunning = false,
              statusMessage = null,
              activeDwell = null
            )
          }
        }
      }
    }
  }

  fun updateActiveDwellPageInfo(title: String?) {
    if (title.isNullOrBlank()) return
    _websiteTestState.update { state ->
      state.copy(activeDwell = state.activeDwell?.copy(pageTitle = title))
    }
  }

  fun stopWebsiteTest() {
    websiteEngine.cancelActiveTests()
    proxyEngine.cancelActiveTests()
    sessionManager.cancelWebsiteTestContexts()
    websiteTestJob?.cancel()
    _websiteTestState.update {
      it.copy(
        isRunning = false,
        statusMessage = null,
        activeDwell = null
      )
    }
    viewModelScope.launch(NonCancellable) {
      repository.stopAllRunningWebsiteTests()
    }
  }

  fun deleteWebsiteTest(id: Long) {
    viewModelScope.launch { repository.deleteWebsiteTest(id) }
  }

  fun clearWebsiteTests() {
    viewModelScope.launch {
      stopWebsiteTest()
      repository.clearWebsiteTests()
      _websiteTestState.value = WebsiteTestRunState()
      _uiMessage.value = "Website test history cleared."
    }
  }

  fun updateSettings(transform: (AppSettingsEntity) -> AppSettingsEntity) {
    viewModelScope.launch {
      val updated = transform(repository.getSettings())
      repository.updateSettings(updated)
    }
  }

  fun resetSettings() {
    viewModelScope.launch {
      repository.resetSettings()
      _uiMessage.value = "Settings reset to defaults."
    }
  }

  fun clearErrorLogs() {
    viewModelScope.launch {
      repository.clearErrorLogs()
      _uiMessage.value = "Error logs cleared."
    }
  }

  fun onAppBackgrounded() {
    // Pause active session states gracefully when backgrounded if needed
  }

  companion object {
    fun normalizeUrl(raw: String): String? {
      val trimmed = raw.trim()
      if (trimmed.isEmpty()) return null
      val withScheme = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
        trimmed
      } else {
        "https://$trimmed"
      }
      val uri = runCatching { java.net.URI(withScheme) }.getOrNull() ?: return null
      val host = uri.host ?: return null
      if (host.isBlank() || ' ' in host) return null
      return withScheme
    }
  }
}

class MainViewModelFactory(
  private val repository: AppRepository,
  private val proxyEngine: ProxyTestingEngine,
  private val websiteEngine: WebsiteTestingEngine,
  private val sessionManager: BrowserSessionManager,
  private val networkMonitor: NetworkConnectivityMonitor? = null
) : ViewModelProvider.Factory {
  @Suppress("UNCHECKED_CAST")
  override fun <T : ViewModel> create(modelClass: Class<T>): T {
    if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
      return MainViewModel(repository, proxyEngine, websiteEngine, sessionManager, networkMonitor) as T
    }
    throw IllegalArgumentException("Unknown ViewModel class: ${modelClass.name}")
  }
}
