package com.example.ui.screens

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Policy
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import com.example.browser.BrowserSessionManager
import com.example.data.db.AppSettingsEntity
import com.example.data.db.DeviceProfileEntity
import com.example.data.db.ProxyEntity
import com.example.data.db.TestStatus
import com.example.data.db.WebsiteTestEntity
import com.example.network.NetworkHealthStatus
import com.example.network.TimezoneLocaleHelper
import com.example.ui.ActiveDwellSession
import com.example.ui.WebsiteTestProxyMode
import com.example.ui.WebsiteTestRunState
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.NoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatBytes
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.LocalStatusColors
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun WebsiteTestingScreen(
  proxies: List<ProxyEntity>,
  profiles: List<DeviceProfileEntity>,
  settings: AppSettingsEntity,
  testHistory: List<WebsiteTestEntity>,
  runState: WebsiteTestRunState,
  networkStatus: NetworkHealthStatus = NetworkHealthStatus(),
  sessionManager: BrowserSessionManager,
  onStartTest: (
    url: String,
    proxyMode: WebsiteTestProxyMode,
    proxyId: Long?,
    randomizeProfile: Boolean,
    profileId: Long?,
    dwellSeconds: Int
  ) -> Unit,
  onStopTest: () -> Unit,
  onDwellPageTitle: (String?) -> Unit,
  onDeleteTest: (Long) -> Unit,
  onClearHistory: () -> Unit,
  modifier: Modifier = Modifier
) {
  val statusColors = LocalStatusColors.current
  var urlInput by remember { mutableStateOf("https://example.com") }
  var userPickedMode by remember { mutableStateOf(false) }
  var proxyMode by remember {
    mutableStateOf(
      if (proxies.any { it.status == "WORKING" }) WebsiteTestProxyMode.ROTATE_WORKING
      else WebsiteTestProxyMode.DIRECT
    )
  }
  var selectedProxyId by remember { mutableStateOf<Long?>(proxies.firstOrNull { it.status == "WORKING" }?.id ?: proxies.firstOrNull()?.id) }
  var randomizeProfile by remember(settings.autoRandomizeProfile) { mutableStateOf(settings.autoRandomizeProfile) }
  var selectedProfileId by remember(profiles) { mutableStateOf(profiles.firstOrNull()?.id) }
  var dwellSeconds by remember(settings.websiteTestDwellSeconds) {
    mutableIntStateOf(settings.websiteTestDwellSeconds.coerceIn(5, 60))
  }

  var proxyExpanded by remember { mutableStateOf(false) }
  var profileExpanded by remember { mutableStateOf(false) }
  var showClearDialog by remember { mutableStateOf(false) }

  val workingCount = remember(proxies) { proxies.count { it.status == "WORKING" } }

  LaunchedEffect(proxies) {
    if (selectedProxyId == null || proxies.none { it.id == selectedProxyId }) {
      selectedProxyId = proxies.firstOrNull { it.status == "WORKING" }?.id ?: proxies.firstOrNull()?.id
    }
  }

  LaunchedEffect(workingCount) {
    if (!userPickedMode && workingCount > 0) {
      proxyMode = WebsiteTestProxyMode.ROTATE_WORKING
    }
  }

  val selectedProxyLabel = proxies.firstOrNull { it.id == selectedProxyId }?.let {
    "${it.displayAddress()} (${it.status})"
  } ?: "Select a proxy"

  val selectedProfileLabel = profiles.firstOrNull { it.id == selectedProfileId }?.let {
    "${it.name} • ${it.osVersion} • ${it.ramProfile} RAM"
  } ?: "Default Client"

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("testing_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      NoticeBanner(
        title = "Authorized Testing & Rate Limit Policy",
        message = "Use only authorized testing targets and respect website rate limits. Each proxy run opens an isolated WebView for your chosen 5s–60s duration with randomized device compatibility and proxy-matched Geo-IP timezone.",
        accentColor = MaterialTheme.colorScheme.secondary,
        icon = Icons.Outlined.Policy
      )
    }

    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColors.borderSubtle)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "Website & Proxy Runner",
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.weight(1f)
            )
            StatusBadge(
              label = networkStatus.transportLabel,
              color = if (networkStatus.isOnline) statusColors.success else MaterialTheme.colorScheme.error,
              containerColor = if (networkStatus.isOnline) statusColors.successContainer else MaterialTheme.colorScheme.errorContainer
            )
          }

          OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("Website or Link URL") },
            placeholder = { Text("https://example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(
              onGo = {
                if (!runState.isRunning && urlInput.isNotBlank()) {
                  onStartTest(urlInput, proxyMode, selectedProxyId, randomizeProfile, selectedProfileId, dwellSeconds)
                }
              }
            ),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("website_url_input")
          )

          Text("Proxy Routing Mode", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            WebsiteTestProxyMode.entries.forEach { mode ->
              val label = if (mode == WebsiteTestProxyMode.ROTATE_WORKING) {
                "${mode.label} ($workingCount)"
              } else {
                mode.label
              }
              FilterChip(
                selected = proxyMode == mode,
                onClick = {
                  userPickedMode = true
                  proxyMode = mode
                },
                label = { Text(label) },
                modifier = Modifier.testTag("website_proxy_mode_${mode.name.lowercase()}")
              )
            }
          }

          if (proxyMode == WebsiteTestProxyMode.ROTATE_WORKING) {
            Text(
              text = if (workingCount > 0) {
                "1 tap runs all $workingCount working proxies sequentially (${dwellSeconds}s each) without pressing Start again."
              } else {
                "No working proxies yet. Run 'Test All' on the Proxies tab first, or choose Direct."
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (workingCount > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
          }

          if (proxyMode == WebsiteTestProxyMode.SINGLE_PROXY) {
            ExposedDropdownMenuBox(
              expanded = proxyExpanded,
              onExpandedChange = { proxyExpanded = !proxyExpanded }
            ) {
              OutlinedTextField(
                value = selectedProxyLabel,
                onValueChange = {},
                readOnly = true,
                label = { Text("Selected Proxy") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = proxyExpanded) },
                modifier = Modifier
                  .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                  .fillMaxWidth()
              )
              ExposedDropdownMenu(
                expanded = proxyExpanded,
                onDismissRequest = { proxyExpanded = false }
              ) {
                proxies.forEach { proxy ->
                  DropdownMenuItem(
                    text = { Text("${proxy.displayAddress()} • ${proxy.status}") },
                    onClick = {
                      selectedProxyId = proxy.id
                      proxyExpanded = false
                    }
                  )
                }
              }
            }
          }

          // Randomize Device Profile Per Proxy Run Toggle
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.weight(1f)
            ) {
              Icon(Icons.Outlined.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
              Column {
                Text("Randomize Device Per Proxy", style = MaterialTheme.typography.bodyMedium)
                Text(
                  text = "Auto-picks random model, Android version, RAM & ROM per run",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
            Switch(
              checked = randomizeProfile,
              onCheckedChange = { randomizeProfile = it },
              modifier = Modifier.testTag("website_randomize_profile_switch")
            )
          }

          if (!randomizeProfile) {
            ExposedDropdownMenuBox(
              expanded = profileExpanded,
              onExpandedChange = { profileExpanded = !profileExpanded }
            ) {
              OutlinedTextField(
                value = selectedProfileLabel,
                onValueChange = {},
                readOnly = true,
                label = { Text("Manual Device Compatibility Profile") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = profileExpanded) },
                modifier = Modifier
                  .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                  .fillMaxWidth()
              )
              ExposedDropdownMenu(
                expanded = profileExpanded,
                onDismissRequest = { profileExpanded = false }
              ) {
                profiles.forEach { p ->
                  DropdownMenuItem(
                    text = { Text("${p.brand} ${p.name} (${p.osVersion} • ${p.ramProfile} / ${p.storageProfile})") },
                    onClick = {
                      selectedProfileId = p.id
                      profileExpanded = false
                    }
                  )
                }
              }
            }
          }

          // Per-Proxy Dwell Duration (5s to 60s)
          Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Text("Test Duration per Proxy", style = MaterialTheme.typography.bodyMedium)
              }
              Text(
                text = "${dwellSeconds}s",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
              )
            }

            Slider(
              value = dwellSeconds.toFloat(),
              onValueChange = { dwellSeconds = it.roundToInt().coerceIn(5, 60) },
              valueRange = 5f..60f,
              steps = 54,
              modifier = Modifier.testTag("website_dwell_slider")
            )

            FlowRow(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
              listOf(5, 15, 30, 45, 60).forEach { preset ->
                FilterChip(
                  selected = dwellSeconds == preset,
                  onClick = { dwellSeconds = preset },
                  label = { Text("${preset}s") },
                  modifier = Modifier.testTag("website_dwell_preset_$preset")
                )
              }
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Button(
              onClick = {
                onStartTest(
                  urlInput,
                  proxyMode,
                  selectedProxyId,
                  randomizeProfile,
                  selectedProfileId,
                  dwellSeconds
                )
              },
              enabled = !runState.isRunning && urlInput.isNotBlank(),
              modifier = Modifier
                .weight(1f)
                .testTag("website_start_test_button")
            ) {
              Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              val startLabel = if (proxyMode == WebsiteTestProxyMode.ROTATE_WORKING && workingCount > 1) {
                "Auto-Run ($workingCount)"
              } else {
                "Start Testing"
              }
              Text(startLabel)
            }

            Button(
              onClick = onStopTest,
              enabled = runState.isRunning,
              colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
              modifier = Modifier
                .weight(1f)
                .testTag("website_stop_test_button")
            ) {
              Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Stop Testing")
            }
          }
        }
      }
    }

    // Connecting Progress (shown while Geo-IP & initial route fetch are in flight)
    item {
      AnimatedVisibility(visible = runState.isRunning && runState.activeDwell == null) {
        Card(
          shape = MaterialTheme.shapes.large,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
          modifier = Modifier.testTag("website_connecting_card")
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text(
                text = "Route ${runState.completedCount + 1}/${runState.totalCount.coerceAtLeast(1)} • Connecting...",
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
              )
              StatusBadge(
                label = "CONNECTING",
                color = statusColors.warning,
                containerColor = statusColors.warningContainer
              )
            }
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().height(5.dp))
            Text(
              text = runState.statusMessage ?: "Opening proxy tunnel and loading ${runState.activeUrl ?: "URL"}...",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }

    // Active Isolated WebView Dwell Runner
    item {
      val dwell = runState.activeDwell
      AnimatedVisibility(visible = runState.isRunning && dwell != null) {
        if (dwell != null) {
          LiveDwellRunnerCard(
            dwell = dwell,
            sessionManager = sessionManager,
            onPageTitle = onDwellPageTitle
          )
        }
      }
    }

    // History Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text("Test History (${testHistory.size})", style = MaterialTheme.typography.titleMedium)
        if (testHistory.isNotEmpty()) {
          TextButton(
            onClick = { showClearDialog = true },
            modifier = Modifier.testTag("website_clear_history_button")
          ) {
            Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Clear History")
          }
        }
      }
    }

    if (testHistory.isEmpty()) {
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
              Icons.Outlined.Language,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(34.dp)
            )
            Text("No Website Tests Run", style = MaterialTheme.typography.titleSmall)
            Text(
              text = "Enter an authorized URL above, pick a 5s–60s test duration, and start testing with automatic random device specs and proxy-aligned timezones.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    } else {
      items(testHistory, key = { it.id }) { item ->
        WebsiteTestResultCard(
          test = item,
          onDelete = { onDeleteTest(item.id) }
        )
      }
    }
  }

  if (showClearDialog) {
    ConfirmActionDialog(
      title = "Clear Website Test History?",
      message = "Remove all website test records from the local SQLite database?",
      confirmLabel = "Clear History",
      isDestructive = true,
      onConfirm = {
        onClearHistory()
        showClearDialog = false
      },
      onDismiss = { showClearDialog = false }
    )
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun LiveDwellRunnerCard(
  dwell: ActiveDwellSession,
  sessionManager: BrowserSessionManager,
  onPageTitle: (String?) -> Unit
) {
  val statusColors = LocalStatusColors.current
  val tzScript = remember(dwell.runKey) {
    TimezoneLocaleHelper.buildWebViewTimezoneShim(dwell.geoContext)
  }
  val offsetLabel = TimezoneLocaleHelper.formatUtcOffset(dwell.geoContext.utcOffsetSeconds)
  val progress = (dwell.dwellTotalSeconds - dwell.dwellRemainingSeconds).toFloat() /
    dwell.dwellTotalSeconds.coerceAtLeast(1).toFloat()

  Card(
    shape = MaterialTheme.shapes.large,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
    modifier = Modifier.testTag("website_live_dwell_card")
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Live Browser Test (${dwell.currentProxyIndex}/${dwell.totalProxiesInBatch})",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = MaterialTheme.colorScheme.primary
        )
        StatusBadge(
          label = "${dwell.dwellRemainingSeconds}s / ${dwell.dwellTotalSeconds}s",
          color = statusColors.success,
          containerColor = statusColors.successContainer
        )
      }

      LinearProgressIndicator(
        progress = { progress.coerceIn(0f, 1f) },
        modifier = Modifier
          .fillMaxWidth()
          .height(6.dp)
      )

      val displayDeviceName = if (dwell.profile.name.startsWith(dwell.profile.brand, ignoreCase = true)) {
        dwell.profile.name
      } else {
        "${dwell.profile.brand} ${dwell.profile.name}"
      }
      Text(
        text = "Device: $displayDeviceName • ${dwell.profile.osVersion} • ${dwell.profile.ramProfile} RAM • ${dwell.profile.storageProfile} ROM",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurface
      )

      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(Icons.Outlined.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
        Text(
          text = "Exit IP: ${dwell.geoContext.exitIp ?: "Resolving"} • ${dwell.geoContext.locationAddress} • ${dwell.geoContext.ianaTimezone} ($offsetLabel)",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.primary
        )
      }

      // Fresh isolated WebView keyed per proxy run
      key(dwell.runKey) {
        var rendererCrashed by remember(dwell.runKey) { mutableStateOf(false) }

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(MaterialTheme.shapes.medium)
        ) {
          if (rendererCrashed) {
            Surface(
              modifier = Modifier.fillMaxSize(),
              color = MaterialTheme.colorScheme.surfaceContainer
            ) {
              Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize().padding(16.dp)) {
                Text(
                  text = "WebView renderer restarted cleanly. Continuing test timer...",
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant
                )
              }
            }
          } else {
            AndroidView(
              modifier = Modifier.fillMaxSize(),
              factory = { ctx ->
                WebView(ctx).apply {
                  settings.javaScriptEnabled = true
                  settings.domStorageEnabled = true
                  settings.useWideViewPort = true
                  settings.loadWithOverviewMode = true
                  settings.cacheMode = WebSettings.LOAD_NO_CACHE
                  settings.userAgentString = dwell.profile.userAgent

                  webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                      view: WebView?,
                      request: WebResourceRequest?
                    ): WebResourceResponse? {
                      if (request == null) return null
                      return sessionManager.interceptRequest(
                        context = dwell.sessionContext,
                        request = request,
                        userAgent = dwell.profile.userAgent,
                        onLog = { _, _ -> },
                        acceptLanguage = dwell.geoContext.acceptLanguageHeader,
                        timezoneShimScript = tzScript
                      )
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                      if (view != null && !rendererCrashed) {
                        runCatching { view.evaluateJavascript(tzScript, null) }
                        onPageTitle(view.title)
                      }
                    }

                    override fun onRenderProcessGone(
                      view: WebView?,
                      detail: RenderProcessGoneDetail?
                    ): Boolean {
                      rendererCrashed = true
                      if (view != null) {
                        sessionManager.cleanupWebView(view, clearSharedWebStorage = false)
                      }
                      return true
                    }
                  }

                  loadUrl(dwell.url)
                }
              },
              onRelease = { webView ->
                sessionManager.cleanupWebView(webView, clearSharedWebStorage = true)
              }
            )
          }
        }
      }
    }
  }
}

@Composable
private fun WebsiteTestResultCard(
  test: WebsiteTestEntity,
  onDelete: () -> Unit
) {
  val statusColors = LocalStatusColors.current
  var showHeaders by remember { mutableStateOf(false) }

  val status = runCatching { TestStatus.valueOf(test.status) }.getOrDefault(TestStatus.FAILED)
  val (badgeColor, containerColor) = when (status) {
    TestStatus.PASSED -> statusColors.success to statusColors.successContainer
    TestStatus.FAILED -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
    TestStatus.RUNNING -> statusColors.warning to statusColors.warningContainer
    TestStatus.STOPPED -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
  }

  Card(
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    border = BorderStroke(1.dp, statusColors.borderSubtle),
    modifier = Modifier.testTag("website_test_card_${test.id}")
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = test.url,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f)
        )
        StatusBadge(
          label = test.httpStatusCode?.let { "HTTP $it" } ?: status.name,
          color = badgeColor,
          containerColor = containerColor
        )
      }

      if (!test.pageTitle.isNullOrBlank()) {
        Text(
          text = "Title: ${test.pageTitle}",
          style = MaterialTheme.typography.bodySmall,
          fontWeight = FontWeight.Medium,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
      }

      Text(
        text = "Device: ${test.deviceSpecs ?: test.deviceProfileName}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
      )

      Text(
        text = "Proxy: ${test.proxyLabel}",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )

      if (!test.proxyLocation.isNullOrBlank() || !test.proxyTimezone.isNullOrBlank() || !test.proxyExitIp.isNullOrBlank()) {
        val geoBits = listOfNotNull(
          test.proxyExitIp?.let { "IP: $it" },
          test.proxyLocation?.takeIf { it.isNotBlank() },
          test.proxyTimezone?.let { "TZ: $it" }
        ).joinToString(" • ")
        Text(
          text = geoBits,
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.secondary
        )
      }

      val duration = test.loadDurationMs?.let { "${it} ms" } ?: "—"
      val ttfb = test.ttfbMs?.let { "${it} ms" } ?: "—"
      val sizeStr = test.contentLengthBytes?.let { formatBytes(it) } ?: "—"
      val dwellLabel = if (test.dwellSeconds > 0) " • Dwell: ${test.dwellSeconds}s" else ""
      Text(
        text = "Load: $duration (TTFB $ttfb) • Size: $sizeStr$dwellLabel",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary
      )

      if (!test.renderingSummary.isNullOrBlank()) {
        Text(
          text = "Compatibility: ${test.renderingSummary}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }

      if (!test.errorMessage.isNullOrBlank()) {
        Text(
          text = "Error: ${test.errorMessage}",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = formatTimestamp(test.testedAt),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
          if (!test.headersSummary.isNullOrBlank()) {
            TextButton(onClick = { showHeaders = !showHeaders }) {
              Text(if (showHeaders) "Hide Headers" else "Headers")
            }
          }
          IconButton(onClick = onDelete) {
            Icon(
              Icons.Outlined.Delete,
              contentDescription = "Delete test record",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }

      if (showHeaders && !test.headersSummary.isNullOrBlank()) {
        Surface(
          shape = MaterialTheme.shapes.small,
          color = MaterialTheme.colorScheme.surfaceContainer
        ) {
          Text(
            text = test.headersSummary,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(10.dp)
          )
        }
      }
    }
  }
}
