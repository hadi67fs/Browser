package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.browser.BrowserSessionManager
import com.example.data.db.BrowserSessionEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.SessionLogEntity
import com.example.data.db.SessionStatus
import com.example.network.TimezoneLocaleHelper
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.NoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.LocalStatusColors
import kotlinx.coroutines.flow.Flow

@Composable
fun BrowserSessionsScreen(
  sessions: List<BrowserSessionEntity>,
  proxies: List<ProxyEntity>,
  profiles: List<DeviceProfileEntity>,
  maxActiveSessions: Int,
  timeoutSeconds: Int,
  sessionManager: BrowserSessionManager,
  observeSession: (String) -> Flow<BrowserSessionEntity?>,
  observeSessionLogs: (String) -> Flow<List<SessionLogEntity>>,
  onCreateSession: (name: String, proxyId: Long?, profileId: Long?, targetUrl: String, autoAssign: Boolean) -> Unit,
  onStartSession: (String, onStarted: () -> Unit) -> Unit,
  onStopSession: (String) -> Unit,
  onResetSessionData: (String) -> Unit,
  onDeleteSession: (String) -> Unit,
  onReassignSession: (sessionId: String, proxyId: Long?, profileId: Long, targetUrl: String) -> Unit,
  onRecordPageUpdate: (sessionId: String, url: String) -> Unit,
  onAppendLog: (sessionId: String, level: String, message: String) -> Unit,
  modifier: Modifier = Modifier
) {
  val statusColors = LocalStatusColors.current
  var showCreateDialog by remember { mutableStateOf(false) }
  var editingSession by remember { mutableStateOf<BrowserSessionEntity?>(null) }
  var deletingSession by remember { mutableStateOf<BrowserSessionEntity?>(null) }
  var logsSessionId by remember { mutableStateOf<String?>(null) }
  var activeBrowserSessionId by remember { mutableStateOf<String?>(null) }

  // Fullscreen isolated live browser view
  val openSessionId = activeBrowserSessionId
  if (openSessionId != null) {
    val liveSession by observeSession(openSessionId).collectAsState(initial = sessions.firstOrNull { it.id == openSessionId })
    val liveLogs by observeSessionLogs(openSessionId).collectAsState(initial = emptyList())
    val currentSession = liveSession
    if (currentSession != null) {
      val assignedProxy = proxies.firstOrNull { it.id == currentSession.proxyId }
      val assignedProfile = profiles.firstOrNull { it.id == currentSession.deviceProfileId }
      LiveSessionBrowserView(
        session = currentSession,
        proxy = assignedProxy,
        profile = assignedProfile,
        logs = liveLogs,
        timeoutSeconds = timeoutSeconds,
        sessionManager = sessionManager,
        onPageNavigated = { url -> onRecordPageUpdate(currentSession.id, url) },
        onLog = { lvl, msg -> onAppendLog(currentSession.id, lvl, msg) },
        onResetData = { onResetSessionData(currentSession.id) },
        onStopSession = {
          onStopSession(currentSession.id)
          activeBrowserSessionId = null
        },
        onCloseViewer = { activeBrowserSessionId = null }
      )
      return
    } else {
      activeBrowserSessionId = null
    }
  }

  val runningCount = sessions.count { it.status == SessionStatus.RUNNING.name }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("sessions_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      NoticeBanner(
        title = "Isolated Browser Sessions ($runningCount / $maxActiveSessions Active)",
        message = "Engine: ${sessionManager.engineCapabilitiesSummary()}. Each session uses its own cookie jar, disk cache directory, WebKit profile, and proxy tunnel. Do not use device profiles to disguise automated ad traffic.",
        accentColor = MaterialTheme.colorScheme.primary
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Managed Sessions (${sessions.size})", style = MaterialTheme.typography.titleMedium)
        Button(
          onClick = { showCreateDialog = true },
          modifier = Modifier.testTag("session_create_button")
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("New Session")
        }
      }
    }

    if (sessions.isEmpty()) {
      item {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(1.dp, statusColors.borderSubtle)
        ) {
          Column(
            modifier = Modifier.padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              Icons.Outlined.Tab,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(34.dp)
            )
            Text("No Browser Sessions", style = MaterialTheme.typography.titleSmall)
            Text(
              text = "Create a session with an assigned proxy and manual or auto-assigned compatibility profile.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    } else {
      items(sessions, key = { it.id }) { session ->
        SessionCard(
          session = session,
          liveProxy = proxies.firstOrNull { it.id == session.proxyId },
          onStartAndOpen = {
            onStartSession(session.id) {
              activeBrowserSessionId = session.id
            }
          },
          onStop = { onStopSession(session.id) },
          onResetData = { onResetSessionData(session.id) },
          onEdit = { editingSession = session },
          onViewLogs = { logsSessionId = session.id },
          onDelete = { deletingSession = session }
        )
      }
    }
  }

  if (showCreateDialog) {
    SessionAssignmentDialog(
      title = "Create Browser Session",
      initialName = "",
      initialUrl = "https://httpbin.org/headers",
      initialProxyId = proxies.firstOrNull { it.status == "WORKING" }?.id,
      initialProfileId = profiles.firstOrNull()?.id,
      proxies = proxies,
      profiles = profiles,
      allowAutoAssign = true,
      onConfirm = { name, proxyId, profileId, url, autoAssign ->
        onCreateSession(name, proxyId, profileId, url, autoAssign)
        showCreateDialog = false
      },
      onDismiss = { showCreateDialog = false }
    )
  }

  editingSession?.let { sess ->
    SessionAssignmentDialog(
      title = "Assign Proxy & Profile (${sess.id})",
      initialName = sess.name,
      initialUrl = sess.targetUrl,
      initialProxyId = sess.proxyId,
      initialProfileId = sess.deviceProfileId,
      proxies = proxies,
      profiles = profiles,
      allowAutoAssign = false,
      onConfirm = { _, proxyId, profileId, url, _ ->
        if (profileId != null) {
          onReassignSession(sess.id, proxyId, profileId, url)
        }
        editingSession = null
      },
      onDismiss = { editingSession = null }
    )
  }

  deletingSession?.let { sess ->
    ConfirmActionDialog(
      title = "Close & Delete Session ${sess.id}?",
      message = "This will stop the session, wipe its isolated cookies, disk cache, and logs, and remove it from SQLite.",
      confirmLabel = "Delete Session",
      isDestructive = true,
      onConfirm = {
        onDeleteSession(sess.id)
        deletingSession = null
      },
      onDismiss = { deletingSession = null }
    )
  }

  logsSessionId?.let { sid ->
    val logs by observeSessionLogs(sid).collectAsState(initial = emptyList())
    SessionLogsDialog(
      sessionId = sid,
      logs = logs,
      onDismiss = { logsSessionId = null }
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCard(
  session: BrowserSessionEntity,
  liveProxy: ProxyEntity?,
  onStartAndOpen: () -> Unit,
  onStop: () -> Unit,
  onResetData: () -> Unit,
  onEdit: () -> Unit,
  onViewLogs: () -> Unit,
  onDelete: () -> Unit
) {
  val statusColors = LocalStatusColors.current
  val status = runCatching { SessionStatus.valueOf(session.status) }.getOrDefault(SessionStatus.IDLE)
  val (badgeColor, containerColor) = when (status) {
    SessionStatus.RUNNING -> statusColors.success to statusColors.successContainer
    SessionStatus.ERROR -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
    SessionStatus.PAUSED -> statusColors.warning to statusColors.warningContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
  }

  Card(
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    border = BorderStroke(1.dp, statusColors.borderSubtle),
    modifier = Modifier.testTag("session_card_${session.id}")
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Text(
              text = session.id,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary
            )
            if (session.autoAssigned) {
              Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = MaterialTheme.colorScheme.secondaryContainer
              ) {
                Text(
                  text = "AUTO-ASSIGNED",
                  style = MaterialTheme.typography.labelSmall,
                  color = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                )
              }
            }
          }
          Text(
            text = session.name,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        StatusBadge(label = status.name, color = badgeColor, containerColor = containerColor)
      }

      val proxyStatusText = liveProxy?.status ?: session.proxyStatusSnapshot
      Text(
        text = "Proxy: ${session.proxyLabel} ($proxyStatusText)",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = "Profile: ${session.deviceProfileName}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = "URL: ${session.currentUrl}",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = "Cookies: ${session.cookieCount}  •  Cache: ${formatBytes(session.cacheBytes)}  •  Started: ${formatTimestamp(session.startedAt)}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
      )

      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        itemVerticalAlignment = Alignment.CenterVertically
      ) {
        Button(
          onClick = onStartAndOpen,
          modifier = Modifier.testTag("session_open_${session.id}")
        ) {
          Icon(
            if (status == SessionStatus.RUNNING) Icons.Outlined.OpenInBrowser else Icons.Outlined.PlayArrow,
            contentDescription = null,
            modifier = Modifier.size(16.dp)
          )
          Spacer(Modifier.width(4.dp))
          Text(if (status == SessionStatus.RUNNING) "Open" else "Start")
        }

        if (status == SessionStatus.RUNNING) {
          OutlinedButton(
            onClick = onStop,
            modifier = Modifier.testTag("session_stop_${session.id}")
          ) {
            Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Stop")
          }
        }

        OutlinedButton(
          onClick = onResetData,
          modifier = Modifier.testTag("session_reset_${session.id}")
        ) {
          Icon(Icons.Outlined.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(4.dp))
          Text("Reset")
        }

        IconButton(onClick = onEdit, modifier = Modifier.testTag("session_edit_${session.id}")) {
          Icon(Icons.Outlined.Edit, contentDescription = "Reassign session", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onViewLogs, modifier = Modifier.testTag("session_logs_${session.id}")) {
          Icon(Icons.Outlined.Terminal, contentDescription = "View session logs", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = onDelete, modifier = Modifier.testTag("session_delete_${session.id}")) {
          Icon(
            Icons.Outlined.Delete,
            contentDescription = "Delete session",
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(20.dp)
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LiveSessionBrowserView(
  session: BrowserSessionEntity,
  proxy: ProxyEntity?,
  profile: DeviceProfileEntity?,
  logs: List<SessionLogEntity>,
  timeoutSeconds: Int,
  sessionManager: BrowserSessionManager,
  onPageNavigated: (String) -> Unit,
  onLog: (level: String, message: String) -> Unit,
  onResetData: () -> Unit,
  onStopSession: () -> Unit,
  onCloseViewer: () -> Unit
) {
  BackHandler { onCloseViewer() }

  var urlBarText by remember(session.currentUrl) { mutableStateOf(session.currentUrl) }
  var pageProgress by remember { mutableIntStateOf(0) }
  var showLogsDrawer by remember { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }

  val runtimeContext = remember(session.id, proxy?.id, proxy?.host, proxy?.port) {
    sessionManager.getOrCreateContext(session, proxy, timeoutSeconds)
  }
  val geoContext = remember(proxy?.id, proxy?.timezone, proxy?.countryCode, proxy?.exitIp) {
    TimezoneLocaleHelper.buildContext(proxy)
  }
  val timezoneScript = remember(geoContext) {
    TimezoneLocaleHelper.buildWebViewTimezoneShim(geoContext)
  }
  val effectiveUa = profile?.userAgent
    ?: "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Column {
            Text(
              text = "${session.id} • ${profile?.name ?: "Browser"}",
              style = MaterialTheme.typography.titleSmall,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "${session.proxyLabel} • ${geoContext.ianaTimezone}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
        },
        navigationIcon = {
          IconButton(onClick = onCloseViewer, modifier = Modifier.testTag("browser_close_button")) {
            Icon(Icons.Outlined.Close, contentDescription = "Close browser view")
          }
        },
        actions = {
          IconButton(onClick = { showLogsDrawer = !showLogsDrawer }, modifier = Modifier.testTag("browser_logs_toggle")) {
            Icon(Icons.Outlined.Terminal, contentDescription = "Toggle session logs")
          }
          IconButton(
            onClick = {
              onResetData()
              webViewRef?.clearCache(true)
              webViewRef?.clearHistory()
            },
            modifier = Modifier.testTag("browser_reset_button")
          ) {
            Icon(Icons.Outlined.CleaningServices, contentDescription = "Reset session data")
          }
          IconButton(onClick = onStopSession, modifier = Modifier.testTag("browser_stop_session_button")) {
            Icon(Icons.Outlined.Stop, contentDescription = "Stop session", tint = MaterialTheme.colorScheme.error)
          }
        }
      )
    }
  ) { innerPadding ->
    Column(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding)
    ) {
      // Address & Navigation Controls
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
      ) {
        IconButton(onClick = { webViewRef?.goBack() }) {
          Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = { webViewRef?.goForward() }) {
          Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = "Forward", modifier = Modifier.size(20.dp))
        }
        OutlinedTextField(
          value = urlBarText,
          onValueChange = { urlBarText = it },
          singleLine = true,
          textStyle = MaterialTheme.typography.labelSmall,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
          keyboardActions = KeyboardActions(
            onGo = {
              val target = com.example.ui.MainViewModel.normalizeUrl(urlBarText)
              if (target != null) {
                urlBarText = target
                webViewRef?.loadUrl(target)
              }
            }
          ),
          modifier = Modifier
            .weight(1f)
            .testTag("browser_url_input")
        )
        IconButton(onClick = {
          val target = com.example.ui.MainViewModel.normalizeUrl(urlBarText)
          if (target != null) {
            urlBarText = target
            webViewRef?.loadUrl(target)
          }
        }, modifier = Modifier.testTag("browser_go_button")) {
          Icon(Icons.Outlined.PlayArrow, contentDescription = "Load URL", modifier = Modifier.size(20.dp))
        }
        IconButton(onClick = { webViewRef?.reload() }) {
          Icon(Icons.Outlined.Refresh, contentDescription = "Reload", modifier = Modifier.size(20.dp))
        }
      }

      if (pageProgress in 1..99) {
        LinearProgressIndicator(
          progress = { pageProgress / 100f },
          modifier = Modifier
            .fillMaxWidth()
            .height(3.dp)
        )
      }

      if (showLogsDrawer) {
        Surface(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1f),
          color = MaterialTheme.colorScheme.surfaceContainerLow
        ) {
          LazyColumn(
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            item {
              Text("Isolated Session Logs (${logs.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(logs, key = { it.id }) { log ->
              Text(
                text = "[${formatTimestamp(log.timestamp)}] [${log.level}] ${log.message}",
                style = MaterialTheme.typography.labelSmall,
                color = if (log.level == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
          }
        }
      } else {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
          AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
              WebView(ctx).apply {
                sessionManager.applyWebKitProfileIfSupported(this, session.profileKey)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.useWideViewPort = true
                settings.loadWithOverviewMode = true
                settings.cacheMode = WebSettings.LOAD_DEFAULT
                settings.userAgentString = effectiveUa

                webChromeClient = object : WebChromeClient() {
                  override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    pageProgress = newProgress
                  }

                  override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                    if (consoleMessage != null && consoleMessage.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                      onLog("WARN", "JS Console: ${consoleMessage.message().take(120)}")
                    }
                    return false
                  }
                }

                webViewClient = object : WebViewClient() {
                  override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?
                  ): WebResourceResponse? {
                    if (request == null) return null
                    return sessionManager.interceptRequest(
                      context = runtimeContext,
                      request = request,
                      userAgent = effectiveUa,
                      onLog = onLog,
                      acceptLanguage = geoContext.acceptLanguageHeader,
                      timezoneShimScript = timezoneScript
                    )
                  }

                  override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    if (!url.isNullOrBlank()) {
                      urlBarText = url
                    }
                  }

                  override fun onPageFinished(view: WebView?, url: String?) {
                    if (!url.isNullOrBlank()) {
                      urlBarText = url
                      onPageNavigated(url)
                    }
                  }

                  override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                  ) {
                    if (request?.isForMainFrame == true) {
                      onLog("ERROR", "Load error: ${error?.description ?: "Unknown"}")
                    }
                  }

                  override fun onRenderProcessGone(
                    view: WebView?,
                    detail: android.webkit.RenderProcessGoneDetail?
                  ): Boolean {
                    onLog("ERROR", "WebView renderer terminated; recovering")
                    if (view != null) {
                      sessionManager.cleanupWebView(view, clearSharedWebStorage = false)
                    }
                    webViewRef = null
                    return true
                  }
                }

                loadUrl(session.currentUrl)
                webViewRef = this
              }
            },
            onRelease = { webView ->
              if (webViewRef === webView) {
                webViewRef = null
              }
              sessionManager.cleanupWebView(webView, clearSharedWebStorage = false)
            }
          )
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SessionAssignmentDialog(
  title: String,
  initialName: String,
  initialUrl: String,
  initialProxyId: Long?,
  initialProfileId: Long?,
  proxies: List<ProxyEntity>,
  profiles: List<DeviceProfileEntity>,
  allowAutoAssign: Boolean,
  onConfirm: (name: String, proxyId: Long?, profileId: Long?, targetUrl: String, autoAssign: Boolean) -> Unit,
  onDismiss: () -> Unit
) {
  var name by remember { mutableStateOf(initialName) }
  var targetUrl by remember { mutableStateOf(initialUrl) }
  var selectedProxyId by remember { mutableStateOf(initialProxyId) }
  var selectedProfileId by remember { mutableStateOf(initialProfileId ?: profiles.firstOrNull()?.id) }
  var autoAssign by remember { mutableStateOf(false) }

  var proxyMenuOpen by remember { mutableStateOf(false) }
  var profileMenuOpen by remember { mutableStateOf(false) }

  val selectedProxyLabel = proxies.firstOrNull { it.id == selectedProxyId }?.let {
    "${it.displayAddress()} (${it.status})"
  } ?: "Direct (No Proxy)"

  val selectedProfileLabel = profiles.firstOrNull { it.id == selectedProfileId }?.let {
    "${it.name} • ${it.osVersion}"
  } ?: "Select Profile"

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title, style = MaterialTheme.typography.titleLarge) },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (allowAutoAssign) {
          OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("Session Label (optional)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("session_name_input")
          )
        }

        OutlinedTextField(
          value = targetUrl,
          onValueChange = { targetUrl = it },
          label = { Text("Target Website URL") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth().testTag("session_url_input")
        )

        // Proxy selector dropdown
        ExposedDropdownMenuBox(
          expanded = proxyMenuOpen,
          onExpandedChange = { proxyMenuOpen = !proxyMenuOpen }
        ) {
          OutlinedTextField(
            value = selectedProxyLabel,
            onValueChange = {},
            readOnly = true,
            label = { Text("Assigned Proxy") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = proxyMenuOpen) },
            modifier = Modifier
              .menuAnchor(MenuAnchorType.PrimaryNotEditable)
              .fillMaxWidth()
          )
          ExposedDropdownMenu(
            expanded = proxyMenuOpen,
            onDismissRequest = { proxyMenuOpen = false }
          ) {
            DropdownMenuItem(
              text = { Text("Direct (No Proxy)") },
              onClick = {
                selectedProxyId = null
                proxyMenuOpen = false
              }
            )
            proxies.forEach { proxy ->
              DropdownMenuItem(
                text = { Text("${proxy.displayAddress()} • ${proxy.status}") },
                onClick = {
                  selectedProxyId = proxy.id
                  proxyMenuOpen = false
                }
              )
            }
          }
        }

        if (allowAutoAssign) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              modifier = Modifier.weight(1f)
            ) {
              Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
              Text("Auto-assign next compatibility profile", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = autoAssign, onCheckedChange = { autoAssign = it })
          }
        }

        if (!autoAssign) {
          ExposedDropdownMenuBox(
            expanded = profileMenuOpen,
            onExpandedChange = { profileMenuOpen = !profileMenuOpen }
          ) {
            OutlinedTextField(
              value = selectedProfileLabel,
              onValueChange = {},
              readOnly = true,
              label = { Text("Device Compatibility Profile") },
              trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = profileMenuOpen) },
              modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth()
            )
            ExposedDropdownMenu(
              expanded = profileMenuOpen,
              onDismissRequest = { profileMenuOpen = false }
            ) {
              profiles.forEach { p ->
                DropdownMenuItem(
                  text = { Text("${p.brand} ${p.name} (${p.osVersion})") },
                  onClick = {
                    selectedProfileId = p.id
                    profileMenuOpen = false
                  }
                )
              }
            }
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(name, selectedProxyId, selectedProfileId, targetUrl, autoAssign) },
        modifier = Modifier.testTag("session_dialog_confirm")
      ) {
        Text(if (allowAutoAssign) "Create" else "Save")
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}

@Composable
private fun SessionLogsDialog(
  sessionId: String,
  logs: List<SessionLogEntity>,
  onDismiss: () -> Unit
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Session Logs ($sessionId)") },
    text = {
      if (logs.isEmpty()) {
        Text("No logs recorded for this session yet.", style = MaterialTheme.typography.bodySmall)
      } else {
        LazyColumn(
          modifier = Modifier.height(280.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
          items(logs, key = { it.id }) { log ->
            Text(
              text = "[${formatTimestamp(log.timestamp)}] [${log.level}] ${log.message}",
              style = MaterialTheme.typography.labelSmall,
              color = if (log.level == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) { Text("Close") }
    }
  )
}
