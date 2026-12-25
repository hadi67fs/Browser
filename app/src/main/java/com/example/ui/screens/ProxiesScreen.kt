package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ProxyEntity
import com.example.data.db.ProxyProtocol
import com.example.data.db.ProxyStatus
import com.example.network.NetworkHealthStatus
import com.example.ui.ProxyImportReport
import com.example.ui.ProxyTestingProgress
import com.example.ui.components.ConfirmActionDialog
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.LocalStatusColors

enum class ProxyFilterTab(val label: String) {
  ALL("All"),
  WORKING("Working"),
  FAILED("Failed"),
  UNTESTED("Untested")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProxiesScreen(
  proxies: List<ProxyEntity>,
  defaultProtocol: ProxyProtocol,
  progress: ProxyTestingProgress,
  networkStatus: NetworkHealthStatus = NetworkHealthStatus(),
  isImporting: Boolean,
  importReport: ProxyImportReport?,
  onImportBulk: (String, ProxyProtocol) -> Unit,
  onDismissImportReport: () -> Unit,
  onTestAll: () -> Unit,
  onTestUntested: () -> Unit,
  onStopTesting: () -> Unit,
  onTestSingle: (ProxyEntity) -> Unit,
  onUpdateProxy: (ProxyEntity) -> Unit,
  onDeleteProxy: (Long) -> Unit,
  onDeleteFailed: () -> Unit,
  onClearAll: () -> Unit,
  onBuildExportText: (Boolean) -> String,
  onNotify: (String) -> Unit,
  concurrencyLimit: Int = 20,
  onChangeConcurrency: (Int) -> Unit = {},
  modifier: Modifier = Modifier
) {
  val context = LocalContext.current
  val statusColors = LocalStatusColors.current

  var bulkInput by remember { mutableStateOf("") }
  var autoDetectMode by remember { mutableStateOf(true) }
  var selectedDefaultProto by remember(defaultProtocol) { mutableStateOf(defaultProtocol) }
  var selectedFilter by remember { mutableStateOf(ProxyFilterTab.ALL) }
  var editingProxy by remember { mutableStateOf<ProxyEntity?>(null) }
  var showClearAllDialog by remember { mutableStateOf(false) }
  var showDeleteFailedDialog by remember { mutableStateOf(false) }
  var exportOnlyWorking by remember { mutableStateOf(false) }

  // SAF Import text file
  val importFileLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri ->
    if (uri != null) {
      runCatching {
        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
      }.onSuccess { text ->
        if (!text.isNullOrBlank()) {
          bulkInput = text
          onImportBulk(text, selectedDefaultProto)
        } else {
          onNotify("Selected file is empty.")
        }
      }.onFailure {
        onNotify("Failed to read file: ${it.message}")
      }
    }
  }

  // SAF Export text file
  val exportFileLauncher = rememberLauncherForActivityResult(
    ActivityResultContracts.CreateDocument("text/plain")
  ) { uri ->
    if (uri != null) {
      val content = onBuildExportText(exportOnlyWorking)
      runCatching {
        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(content) }
      }.onSuccess {
        onNotify("Exported ${if (exportOnlyWorking) "working" else "all"} proxies.")
      }.onFailure {
        onNotify("Export failed: ${it.message}")
      }
    }
  }

  val filteredProxies = remember(proxies, selectedFilter) {
    when (selectedFilter) {
      ProxyFilterTab.ALL -> proxies
      ProxyFilterTab.WORKING -> proxies.filter { it.status == ProxyStatus.WORKING.name }
      ProxyFilterTab.FAILED -> proxies.filter { it.status == ProxyStatus.FAILED.name }
      ProxyFilterTab.UNTESTED -> proxies.filter {
        it.status == ProxyStatus.UNTESTED.name || it.status == ProxyStatus.TESTING.name
      }
    }
  }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("proxies_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp)
  ) {
    // Bulk Multiline Input Card
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColors.borderSubtle)
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Add & Validate Proxies (Unlimited)", style = MaterialTheme.typography.titleMedium)
            Text(
              text = "${proxies.size} saved",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary
            )
          }

          if (isImporting) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            Text(
              text = "Parsing and deduplicating proxies in background...",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary
            )
          }

          OutlinedTextField(
            value = bulkInput,
            onValueChange = { bulkInput = it },
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 120.dp, max = 200.dp)
              .testTag("proxy_bulk_input"),
            label = { Text("Paste multiple proxies (one per line)") },
            placeholder = {
              Text(
                "http://192.168.1.10:8080\nsocks5://user:pass@10.0.0.2:1080\nsocks4://203.0.113.5:1080\n198.51.100.4:3128",
                style = MaterialTheme.typography.labelSmall
              )
            },
            textStyle = MaterialTheme.typography.labelSmall
          )

          Text(
            text = "Protocol auto-detect (reads HTTP/HTTPS/SOCKS4/SOCKS5 labels in file, or uses fallback):",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )

          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            FilterChip(
              selected = autoDetectMode,
              onClick = {
                autoDetectMode = true
                selectedDefaultProto = defaultProtocol
              },
              label = { Text("Auto") },
              modifier = Modifier.testTag("proxy_proto_chip_auto")
            )
            ProxyProtocol.entries.forEach { proto ->
              FilterChip(
                selected = !autoDetectMode && selectedDefaultProto == proto,
                onClick = {
                  autoDetectMode = false
                  selectedDefaultProto = proto
                },
                label = { Text(proto.displayName) },
                modifier = Modifier.testTag("proxy_proto_chip_${proto.name.lowercase()}")
              )
            }
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Button(
              onClick = {
                onImportBulk(bulkInput, selectedDefaultProto)
                bulkInput = ""
              },
              enabled = bulkInput.isNotBlank(),
              modifier = Modifier
                .weight(1f)
                .testTag("proxy_import_button")
            ) {
              Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Import Proxies")
            }

            OutlinedButton(
              onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                if (clipText.isNotBlank()) {
                  bulkInput = if (bulkInput.isBlank()) clipText else "$bulkInput\n$clipText"
                } else {
                  onNotify("Clipboard is empty.")
                }
              },
              modifier = Modifier.testTag("proxy_paste_clipboard_button")
            ) {
              Icon(Icons.Outlined.ContentPaste, contentDescription = "Paste", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("Paste")
            }
          }

          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
          ) {
            OutlinedButton(
              onClick = { importFileLauncher.launch(arrayOf("text/*", "*/*")) },
              modifier = Modifier.testTag("proxy_import_file_button")
            ) {
              Icon(Icons.Outlined.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Import File")
            }
            OutlinedButton(
              onClick = {
                exportOnlyWorking = false
                exportFileLauncher.launch("proxies_all.txt")
              },
              enabled = proxies.isNotEmpty(),
              modifier = Modifier.testTag("proxy_export_all_button")
            ) {
              Icon(Icons.Outlined.Download, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Export All")
            }
            OutlinedButton(
              onClick = {
                val workingText = onBuildExportText(true)
                if (workingText.isBlank()) {
                  onNotify("No working proxies to copy.")
                } else {
                  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                  cm.setPrimaryClip(ClipData.newPlainText("Working Proxies", workingText))
                  onNotify("Copied working proxies to clipboard.")
                }
              },
              enabled = proxies.any { it.status == ProxyStatus.WORKING.name },
              modifier = Modifier.testTag("proxy_copy_working_button")
            ) {
              Icon(Icons.Outlined.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(6.dp))
              Text("Copy Working")
            }
          }
        }
      }
    }

    // Import Validation Feedback
    if (importReport != null) {
      item {
        Card(
          shape = MaterialTheme.shapes.medium,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
        ) {
          Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text("Import Summary", style = MaterialTheme.typography.titleSmall)
              TextButton(onClick = onDismissImportReport) { Text("Dismiss") }
            }
            Text(
              text = "Added: ${importReport.addedCount} • Duplicates skipped: ${importReport.skippedDuplicates} • Invalid: ${importReport.invalidLines.size}",
              style = MaterialTheme.typography.bodySmall
            )
            if (importReport.detectedProtocolCounts.isNotEmpty()) {
              val breakdown = importReport.detectedProtocolCounts.entries.joinToString(", ") { (proto, count) ->
                "$count $proto"
              }
              Text(
                text = "Detected protocols: $breakdown",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
              )
            }
            importReport.invalidLines.take(5).forEach { inv ->
              Text(
                text = "Line ${inv.lineNumber}: '${inv.rawText}' — ${inv.reason}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
              )
            }
          }
        }
      }
    }

    // Proxy Connectivity Test Engine Bar
    item {
      Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, statusColors.borderSubtle)
      ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text("Connectivity Checker", style = MaterialTheme.typography.titleSmall)
            StatusBadge(
              label = networkStatus.transportLabel,
              color = if (networkStatus.isOnline) statusColors.success else MaterialTheme.colorScheme.error,
              containerColor = if (networkStatus.isOnline) statusColors.successContainer else MaterialTheme.colorScheme.errorContainer
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
          ) {
            if (progress.isRunning) {
              Button(
                onClick = onStopTesting,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                modifier = Modifier
                  .weight(1f)
                  .testTag("proxy_stop_test_button")
              ) {
                Icon(Icons.Outlined.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Stop Testing (${progress.testedCount}/${progress.totalCount})")
              }
            } else {
              Button(
                onClick = onTestAll,
                enabled = proxies.isNotEmpty(),
                modifier = Modifier
                  .weight(1f)
                  .testTag("proxy_test_all_button")
              ) {
                Icon(Icons.Outlined.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Test All")
              }
              OutlinedButton(
                onClick = onTestUntested,
                enabled = proxies.any { it.status != ProxyStatus.WORKING.name },
                modifier = Modifier
                  .weight(1f)
                  .testTag("proxy_test_pending_button")
              ) {
                Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Retry Failed")
              }
            }
          }

          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            Text(
              text = "Speed:",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.align(Alignment.CenterVertically)
            )
            listOf(10, 20, 35, 50).forEach { workers ->
              FilterChip(
                selected = concurrencyLimit == workers,
                onClick = { onChangeConcurrency(workers) },
                enabled = !progress.isRunning,
                label = { Text("${workers}x") },
                modifier = Modifier.testTag("proxy_speed_chip_$workers")
              )
            }
          }

          AnimatedVisibility(visible = progress.isRunning) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
              val pct = if (progress.totalCount > 0) {
                progress.testedCount.toFloat() / progress.totalCount.toFloat()
              } else 0f
              LinearProgressIndicator(
                progress = { pct },
                modifier = Modifier
                  .fillMaxWidth()
                  .height(6.dp)
              )
              Text(
                text = "Testing: ${progress.currentEndpoint ?: "..."} (${progress.testedCount}/${progress.totalCount})",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
            }
          }

          // Filter Tabs & Cleanup Actions
          FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
          ) {
            ProxyFilterTab.entries.forEach { tab ->
              val count = when (tab) {
                ProxyFilterTab.ALL -> proxies.size
                ProxyFilterTab.WORKING -> proxies.count { it.status == ProxyStatus.WORKING.name }
                ProxyFilterTab.FAILED -> proxies.count { it.status == ProxyStatus.FAILED.name }
                ProxyFilterTab.UNTESTED -> proxies.count {
                  it.status == ProxyStatus.UNTESTED.name || it.status == ProxyStatus.TESTING.name
                }
              }
              FilterChip(
                selected = selectedFilter == tab,
                onClick = { selectedFilter = tab },
                label = { Text("${tab.label} ($count)") },
                modifier = Modifier.testTag("proxy_filter_${tab.name.lowercase()}")
              )
            }
            if (proxies.any { it.status == ProxyStatus.FAILED.name }) {
              TextButton(
                onClick = { showDeleteFailedDialog = true },
                modifier = Modifier.testTag("proxy_delete_failed_button")
              ) {
                Icon(Icons.Outlined.DeleteSweep, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("Clear Failed")
              }
            }
            if (proxies.isNotEmpty()) {
              TextButton(
                onClick = { showClearAllDialog = true },
                modifier = Modifier.testTag("proxy_clear_all_button")
              ) {
                Text("Clear All", color = MaterialTheme.colorScheme.error)
              }
            }
          }
        }
      }
    }

    // Results Table / List
    if (filteredProxies.isEmpty()) {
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
              Icons.Outlined.Hub,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(34.dp)
            )
            Text("No proxies in '${selectedFilter.label}'", style = MaterialTheme.typography.titleSmall)
            Text(
              text = "Paste proxies above and tap '+ Import Proxies' first, then tap 'Test All' to check real connectivity.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    } else {
      items(filteredProxies, key = { it.id }) { proxy ->
        ProxyRowCard(
          proxy = proxy,
          onTest = { onTestSingle(proxy) },
          onEdit = { editingProxy = proxy },
          onDelete = { onDeleteProxy(proxy.id) }
        )
      }
    }
  }

  editingProxy?.let { proxy ->
    EditProxyDialog(
      proxy = proxy,
      onSave = { updated ->
        onUpdateProxy(updated)
        editingProxy = null
      },
      onDismiss = { editingProxy = null }
    )
  }

  if (showDeleteFailedDialog) {
    ConfirmActionDialog(
      title = "Delete Failed Proxies?",
      message = "Remove all proxies currently marked as FAILED from the local SQLite database?",
      confirmLabel = "Delete Failed",
      isDestructive = true,
      onConfirm = {
        onDeleteFailed()
        showDeleteFailedDialog = false
      },
      onDismiss = { showDeleteFailedDialog = false }
    )
  }

  if (showClearAllDialog) {
    ConfirmActionDialog(
      title = "Clear All Proxies?",
      message = "This will delete all saved proxies from SQLite. Active sessions referencing them will lose proxy routing.",
      confirmLabel = "Clear All",
      isDestructive = true,
      onConfirm = {
        onClearAll()
        showClearAllDialog = false
      },
      onDismiss = { showClearAllDialog = false }
    )
  }
}

@Composable
private fun ProxyRowCard(
  proxy: ProxyEntity,
  onTest: () -> Unit,
  onEdit: () -> Unit,
  onDelete: () -> Unit
) {
  val statusColors = LocalStatusColors.current
  val status = runCatching { ProxyStatus.valueOf(proxy.status) }.getOrDefault(ProxyStatus.UNTESTED)

  val (badgeColor, containerColor) = when (status) {
    ProxyStatus.WORKING -> statusColors.success to statusColors.successContainer
    ProxyStatus.FAILED -> MaterialTheme.colorScheme.error to MaterialTheme.colorScheme.errorContainer
    ProxyStatus.TESTING -> statusColors.warning to statusColors.warningContainer
    ProxyStatus.UNTESTED -> MaterialTheme.colorScheme.onSurfaceVariant to MaterialTheme.colorScheme.surfaceContainerHigh
  }

  Card(
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    border = BorderStroke(1.dp, statusColors.borderSubtle),
    modifier = Modifier.testTag("proxy_card_${proxy.id}")
  ) {
    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
          Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.primaryContainer
          ) {
            Text(
              text = proxy.protocol,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onPrimaryContainer,
              modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
          }
          Text(
            text = "${proxy.host}:${proxy.port}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
          )
        }
        StatusBadge(label = status.name, color = badgeColor, containerColor = containerColor)
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          val latencyStr = proxy.responseTimeMs?.let { "${it} ms" } ?: "—"
          val locationText = proxy.formattedLocation()
          val geoPrefix = proxy.countryCode?.takeIf { it.isNotBlank() }?.let { "[$it] " } ?: ""
          Text(
            text = "Latency: $latencyStr  |  $geoPrefix$locationText",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
          )
          if (!proxy.exitIp.isNullOrBlank() || !proxy.timezone.isNullOrBlank()) {
            val ipPart = proxy.exitIp?.let { "IP: $it" } ?: ""
            val tzPart = proxy.timezone?.let { "TZ: $it" } ?: ""
            val combined = listOf(ipPart, tzPart).filter { it.isNotBlank() }.joinToString("  •  ")
            Text(
              text = combined,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          }
          if (!proxy.lastError.isNullOrBlank()) {
            Text(
              text = "Error: ${proxy.lastError}",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis
            )
          }
          if (proxy.lastTestedAt != null) {
            Text(
              text = "Tested: ${formatTimestamp(proxy.lastTestedAt)}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = onTest,
            enabled = status != ProxyStatus.TESTING,
            modifier = Modifier.testTag("proxy_test_single_${proxy.id}")
          ) {
            Icon(
              Icons.Outlined.PlayArrow,
              contentDescription = "Test proxy",
              modifier = Modifier.size(20.dp)
            )
          }
          IconButton(
            onClick = onEdit,
            modifier = Modifier.testTag("proxy_edit_${proxy.id}")
          ) {
            Icon(
              Icons.Outlined.Edit,
              contentDescription = "Edit proxy",
              modifier = Modifier.size(20.dp)
            )
          }
          IconButton(
            onClick = onDelete,
            modifier = Modifier.testTag("proxy_delete_${proxy.id}")
          ) {
            Icon(
              Icons.Outlined.Delete,
              contentDescription = "Delete proxy",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(20.dp)
            )
          }
        }
      }
    }
  }
}

@Composable
private fun EditProxyDialog(
  proxy: ProxyEntity,
  onSave: (ProxyEntity) -> Unit,
  onDismiss: () -> Unit
) {
  var host by remember { mutableStateOf(proxy.host) }
  var portText by remember { mutableStateOf(proxy.port.toString()) }
  var protocol by remember { mutableStateOf(ProxyProtocol.fromString(proxy.protocol)) }
  var username by remember { mutableStateOf(proxy.username.orEmpty()) }
  var password by remember { mutableStateOf(proxy.password.orEmpty()) }
  var errorMsg by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Edit Proxy") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          ProxyProtocol.entries.forEach { proto ->
            FilterChip(
              selected = protocol == proto,
              onClick = { protocol = proto },
              label = { Text(proto.displayName) }
            )
          }
        }
        OutlinedTextField(
          value = host,
          onValueChange = { host = it },
          label = { Text("Host / IP") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = portText,
          onValueChange = { portText = it.filter { ch -> ch.isDigit() } },
          label = { Text("Port (1–65535)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = username,
          onValueChange = { username = it },
          label = { Text("Username (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
          value = password,
          onValueChange = { password = it },
          label = { Text("Password (optional)") },
          singleLine = true,
          modifier = Modifier.fillMaxWidth()
        )
        if (errorMsg != null) {
          Text(errorMsg!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
      }
    },
    confirmButton = {
      Button(onClick = {
        val port = portText.toIntOrNull()
        if (host.isBlank() || port == null || port !in 1..65535) {
          errorMsg = "Enter a valid host and port (1–65535)."
        } else {
          onSave(
            proxy.copy(
              host = host.trim().lowercase(),
              port = port,
              protocol = protocol.name,
              username = username.trim().ifBlank { null },
              password = password.ifBlank { null },
              status = ProxyStatus.UNTESTED.name,
              lastError = null
            )
          )
        }
      }) { Text("Save") }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) { Text("Cancel") }
    }
  )
}
