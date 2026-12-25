package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.db.AppSettingsEntity
import com.example.data.db.ErrorLogEntity
import com.example.data.db.ProxyProtocol
import com.example.data.db.ThemePreference
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.NoticeBanner
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.LocalStatusColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
  settings: AppSettingsEntity,
  errorLogs: List<ErrorLogEntity>,
  onUpdateSettings: ((AppSettingsEntity) -> AppSettingsEntity) -> Unit,
  onResetSettings: () -> Unit,
  onClearErrorLogs: () -> Unit,
  onNotify: (String) -> Unit = {},
  modifier: Modifier = Modifier
) {
  val statusColors = LocalStatusColors.current
  var testTargetUrl by remember(settings.proxyTestTargetUrl) { mutableStateOf(settings.proxyTestTargetUrl) }
  var showResetDialog by remember { mutableStateOf(false) }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("settings_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // Appearance / Theme
    item {
      Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColors.borderSubtle)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Appearance", style = MaterialTheme.typography.titleMedium)
          val currentTheme = ThemePreference.fromString(settings.themeMode)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            ThemePreference.entries.forEach { pref ->
              FilterChip(
                selected = currentTheme == pref,
                onClick = { onUpdateSettings { it.copy(themeMode = pref.name) } },
                label = { Text(pref.label) },
                modifier = Modifier.testTag("settings_theme_${pref.name.lowercase()}")
              )
            }
          }
        }
      }
    }

    // Proxy Engine Configuration
    item {
      Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColors.borderSubtle)
      ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text("Proxy & Testing Engine", style = MaterialTheme.typography.titleMedium)

          Text(
            text = "Connection Timeout: ${settings.proxyTimeoutSeconds}s",
            style = MaterialTheme.typography.bodyMedium
          )
          Slider(
            value = settings.proxyTimeoutSeconds.toFloat(),
            onValueChange = {
              val sec = it.roundToInt().coerceIn(3, 30)
              onUpdateSettings { s -> s.copy(proxyTimeoutSeconds = sec) }
            },
            valueRange = 3f..30f,
            steps = 26,
            modifier = Modifier.testTag("settings_timeout_slider")
          )

          Text(
            text = "Concurrent Proxy Workers: ${settings.proxyConcurrencyLimit}",
            style = MaterialTheme.typography.bodyMedium
          )
          Slider(
            value = settings.proxyConcurrencyLimit.coerceIn(1, 50).toFloat(),
            onValueChange = {
              val conc = it.roundToInt().coerceIn(1, 50)
              onUpdateSettings { s -> s.copy(proxyConcurrencyLimit = conc) }
            },
            valueRange = 1f..50f,
            steps = 48,
            modifier = Modifier.testTag("settings_concurrency_slider")
          )

          Text(
            text = "Max Active Browser Sessions: ${settings.maxActiveSessions}",
            style = MaterialTheme.typography.bodyMedium
          )
          Slider(
            value = settings.maxActiveSessions.toFloat(),
            onValueChange = {
              val sess = it.roundToInt().coerceIn(1, 6)
              onUpdateSettings { s -> s.copy(maxActiveSessions = sess) }
            },
            valueRange = 1f..6f,
            steps = 4,
            modifier = Modifier.testTag("settings_max_sessions_slider")
          )

          Text(
            text = "Default Website Dwell Time per Proxy: ${settings.websiteTestDwellSeconds}s",
            style = MaterialTheme.typography.bodyMedium
          )
          Slider(
            value = settings.websiteTestDwellSeconds.toFloat(),
            onValueChange = {
              val dwell = it.roundToInt().coerceIn(5, 60)
              onUpdateSettings { s -> s.copy(websiteTestDwellSeconds = dwell) }
            },
            valueRange = 5f..60f,
            steps = 54,
            modifier = Modifier.testTag("settings_dwell_slider")
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Auto-Randomize Profile Per Proxy", style = MaterialTheme.typography.bodyMedium)
              Text(
                text = "Automatically picks random device model, Android OS, RAM & ROM",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Switch(
              checked = settings.autoRandomizeProfile,
              onCheckedChange = { enabled -> onUpdateSettings { it.copy(autoRandomizeProfile = enabled) } },
              modifier = Modifier.testTag("settings_randomize_switch")
            )
          }

          Text("Default Proxy Protocol", style = MaterialTheme.typography.bodyMedium)
          val defaultProto = ProxyProtocol.fromString(settings.defaultProxyProtocol)
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            ProxyProtocol.entries.forEach { proto ->
              FilterChip(
                selected = defaultProto == proto,
                onClick = { onUpdateSettings { it.copy(defaultProxyProtocol = proto.name) } },
                label = { Text(proto.displayName) }
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text("Detect Proxy Country (Geo-IP)", style = MaterialTheme.typography.bodyMedium)
              Text(
                text = "Queries Geo-IP endpoint through working proxies",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Switch(
              checked = settings.enableGeoIpLookup,
              onCheckedChange = { enabled -> onUpdateSettings { it.copy(enableGeoIpLookup = enabled) } },
              modifier = Modifier.testTag("settings_geoip_switch")
            )
          }

          OutlinedTextField(
            value = testTargetUrl,
            onValueChange = { testTargetUrl = it },
            label = { Text("Proxy Verification Target URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
          )
          Button(
            onClick = {
              val clean = testTargetUrl.trim().ifBlank { "https://httpbin.org/ip" }
              testTargetUrl = clean
              onUpdateSettings { it.copy(proxyTestTargetUrl = clean) }
              onNotify("Proxy verification target URL saved.")
            },
            modifier = Modifier.testTag("settings_save_target_url")
          ) {
            Text("Save Target URL")
          }
        }
      }
    }

    // Platform Limitations & Architecture
    item {
      NoticeBanner(
        title = "Android Platform Architecture & Limits",
        message = "• Simultaneous WebView instances are capped (configurable 1–6) to prevent Chromium renderer OOM.\n• Per-session cookie, cache, and proxy isolation uses AndroidX WebKit Multi-Profile + per-session OkHttpClient interceptors.\n• Device profiles simulate User-Agent, client hints, and viewport metrics—not physical hardware or desktop OS kernels.",
        icon = Icons.Outlined.Info
      )
    }

    // Reset Settings
    item {
      OutlinedButton(
        onClick = { showResetDialog = true },
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_reset_button")
      ) {
        Icon(Icons.Outlined.Restore, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text("Reset Settings to Defaults")
      }
    }

    // Error Logs Viewer
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          Icon(Icons.Outlined.BugReport, contentDescription = null, tint = MaterialTheme.colorScheme.error)
          Text("SQLite Error Logs (${errorLogs.size})", style = MaterialTheme.typography.titleMedium)
        }
        if (errorLogs.isNotEmpty()) {
          TextButton(onClick = onClearErrorLogs, modifier = Modifier.testTag("settings_clear_errors")) {
            Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
            Text("Clear")
          }
        }
      }
    }

    if (errorLogs.isEmpty()) {
      item {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(1.dp, statusColors.borderSubtle)
        ) {
          Text(
            text = "No error logs recorded.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp)
          )
        }
      }
    } else {
      items(errorLogs, key = { it.id }) { err ->
        Card(
          shape = MaterialTheme.shapes.small,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f))
        ) {
          Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text(
                text = err.source,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                fontWeight = FontWeight.Bold
              )
              Text(
                text = formatTimestamp(err.timestamp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
              )
            }
            Text(text = err.summary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
            Text(
              text = err.details,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }
  }

  if (showResetDialog) {
    ConfirmActionDialog(
      title = "Reset Settings?",
      message = "Restore default timeout, concurrency, session limit, and theme preferences?",
      confirmLabel = "Reset",
      onConfirm = {
        onResetSettings()
        showResetDialog = false
      },
      onDismiss = { showResetDialog = false }
    )
  }
}
