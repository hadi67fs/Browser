package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.ActivityEventEntity
import com.example.ui.DashboardSummary
import com.example.ui.components.MetricTile
import com.example.ui.components.NoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.components.formatTimestamp
import com.example.ui.theme.LocalStatusColors

@Composable
fun DashboardScreen(
  summary: DashboardSummary,
  recentActivity: List<ActivityEventEntity>,
  profileCount: Int,
  engineCapabilities: String,
  onNavigateToProxies: () -> Unit,
  onNavigateToSessions: () -> Unit,
  onNavigateToTesting: () -> Unit,
  modifier: Modifier = Modifier
) {
  val statusColors = LocalStatusColors.current

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("dashboard_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp)
  ) {
    // Hero Console Header
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .background(
              Brush.linearGradient(
                colors = listOf(
                  MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                  MaterialTheme.colorScheme.secondary.copy(alpha = 0.10f),
                  MaterialTheme.colorScheme.surfaceContainerLow
                )
              )
            )
            .padding(18.dp)
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              StatusBadge(
                label = "LOCAL SQLITE • NO CLOUD",
                color = statusColors.success,
                containerColor = statusColors.successContainer
              )
              Text(
                text = "$profileCount Profiles",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
              )
            }
            Text(
              text = "Proxy & Browser Testing Manager",
              style = MaterialTheme.typography.headlineSmall,
              color = MaterialTheme.colorScheme.onSurface
            )
            Text(
              text = engineCapabilities,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
              Button(
                onClick = onNavigateToProxies,
                modifier = Modifier
                  .weight(1f)
                  .testTag("dashboard_quick_proxies")
              ) {
                Icon(Icons.Outlined.Hub, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Proxies", maxLines = 1)
              }
              FilledTonalButton(
                onClick = onNavigateToSessions,
                modifier = Modifier
                  .weight(1f)
                  .testTag("dashboard_quick_sessions")
              ) {
                Icon(Icons.Outlined.Tab, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Sessions", maxLines = 1)
              }
              FilledTonalButton(
                onClick = onNavigateToTesting,
                modifier = Modifier
                  .weight(1f)
                  .testTag("dashboard_quick_testing")
              ) {
                Icon(Icons.Outlined.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.size(6.dp))
                Text("Test URL", maxLines = 1)
              }
            }
          }
        }
      }
    }

    // Proxy Health Bar
    if (summary.totalProxies > 0) {
      item {
        val ratio = summary.workingProxies.toFloat() / summary.totalProxies.coerceAtLeast(1).toFloat()
        Card(
          shape = MaterialTheme.shapes.medium,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          border = BorderStroke(1.dp, statusColors.borderSubtle)
        ) {
          Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically
            ) {
              Text("Proxy Pool Health", style = MaterialTheme.typography.titleSmall)
              Text(
                text = "${(ratio * 100).toInt()}% Working (${summary.workingProxies}/${summary.totalProxies})",
                style = MaterialTheme.typography.labelSmall,
                color = statusColors.success
              )
            }
            LinearProgressIndicator(
              progress = { ratio.coerceIn(0f, 1f) },
              modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .clip(RoundedCornerShape(999.dp)),
              color = statusColors.success,
              trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )
          }
        }
      }
    }

    // Primary Metrics Grid (2-column rows)
    item {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = "Total Proxies",
            value = summary.totalProxies.toString(),
            subtitle = "${summary.untestedProxies} untested",
            icon = Icons.Outlined.Hub,
            accentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Working Proxies",
            value = summary.workingProxies.toString(),
            subtitle = "Verified connectivity",
            icon = Icons.Outlined.CheckCircle,
            accentColor = statusColors.success,
            modifier = Modifier.weight(1f)
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = "Failed Proxies",
            value = summary.failedProxies.toString(),
            subtitle = "Timeout / rejected",
            icon = Icons.Outlined.ErrorOutline,
            accentColor = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Total Sessions",
            value = summary.totalSessions.toString(),
            subtitle = "${summary.activeSessions} active now",
            icon = Icons.Outlined.Tab,
            accentColor = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = "Active Sessions",
            value = summary.activeSessions.toString(),
            subtitle = "Isolated contexts",
            icon = Icons.Outlined.PlayCircle,
            accentColor = statusColors.success,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Completed Tests",
            value = summary.completedTests.toString(),
            subtitle = "${summary.failedTests} failed tests",
            icon = Icons.Outlined.Speed,
            accentColor = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f)
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
          MetricTile(
            label = "Failed Tests",
            value = summary.failedTests.toString(),
            subtitle = "HTTP / network errors",
            icon = Icons.Outlined.Security,
            accentColor = MaterialTheme.colorScheme.error,
            modifier = Modifier.weight(1f)
          )
          MetricTile(
            label = "Device Profiles",
            value = profileCount.toString(),
            subtitle = "Android 7–16 & Desktop",
            icon = Icons.Outlined.Devices,
            accentColor = statusColors.warning,
            modifier = Modifier.weight(1f)
          )
        }
      }
    }

    // Platform & Compliance Note
    item {
      NoticeBanner(
        title = "Environment & Scope",
        message = "All metrics are read directly from local SQLite storage. Device profiles simulate browser compatibility (UA, viewport, client hints) and do not virtualize physical hardware.",
        accentColor = MaterialTheme.colorScheme.secondary,
        icon = Icons.Outlined.Public
      )
    }

    // Recent Activity Header
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Recent Activity",
          style = MaterialTheme.typography.titleMedium,
          fontWeight = FontWeight.SemiBold
        )
        Text(
          text = "${recentActivity.size} events",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant
        )
      }
    }

    if (recentActivity.isEmpty()) {
      item {
        Surface(
          modifier = Modifier.fillMaxWidth(),
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(1.dp, statusColors.borderSubtle)
        ) {
          Column(
            modifier = Modifier.padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            Icon(
              imageVector = Icons.Outlined.History,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(32.dp)
            )
            Text(
              text = "No activity recorded yet",
              style = MaterialTheme.typography.titleSmall
            )
            Text(
              text = "Import proxies, create a browser session, or run a website test to see real-time logs here.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    } else {
      items(recentActivity, key = { it.id }) { event ->
        Card(
          shape = MaterialTheme.shapes.medium,
          colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
          border = BorderStroke(1.dp, statusColors.borderSubtle)
        ) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
          ) {
            val dotColor = if (event.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            Box(
              modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(dotColor)
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = event.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Text(
                text = event.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
              )
            }
            Text(
              text = formatTimestamp(event.timestamp),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
      }
    }
  }
}
