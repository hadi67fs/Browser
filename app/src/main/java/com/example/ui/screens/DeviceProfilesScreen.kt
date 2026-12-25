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
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.LaptopMac
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.db.DeviceProfileEntity
import com.example.ui.components.NoticeBanner
import com.example.ui.components.StatusBadge
import com.example.ui.theme.LocalStatusColors

@Composable
fun DeviceProfilesScreen(
  profiles: List<DeviceProfileEntity>,
  onAddCustomProfile: (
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
  ) -> Unit,
  onDeleteCustomProfile: (Long) -> Unit,
  modifier: Modifier = Modifier
) {
  val statusColors = LocalStatusColors.current
  var searchQuery by remember { mutableStateOf("") }
  var selectedCategory by remember { mutableStateOf("All") }
  var selectedAndroidMajor by remember { mutableStateOf<Int?>(null) }
  var showAddDialog by remember { mutableStateOf(false) }

  val categories = listOf("All", "Android", "Windows", "macOS", "MacBook")
  val androidVersions = (16 downTo 7).toList()

  val brandCount = remember(profiles) {
    profiles.map { it.brand }.distinct().size
  }

  val filtered = remember(profiles, searchQuery, selectedCategory, selectedAndroidMajor) {
    profiles.filter { p ->
      val catOk = selectedCategory == "All" || p.category == selectedCategory
      val verOk = selectedCategory != "Android" || selectedAndroidMajor == null || p.androidMajorVersion == selectedAndroidMajor
      val q = searchQuery.trim()
      val queryOk = q.isEmpty() ||
        p.name.contains(q, ignoreCase = true) ||
        p.brand.contains(q, ignoreCase = true) ||
        p.osVersion.contains(q, ignoreCase = true) ||
        p.browserCompatibility.contains(q, ignoreCase = true)
      catOk && verOk && queryOk
    }
  }

  LazyColumn(
    modifier = modifier
      .fillMaxSize()
      .testTag("profiles_screen"),
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp)
  ) {
    item {
      NoticeBanner(
        title = "Browser Compatibility Profiles (Not Hardware Virtualization)",
        message = "Selecting an Android 7–16, Windows 10/11, macOS, or MacBook profile adjusts User-Agent, client hints, and browser viewport metrics for web compatibility testing. It does not emulate physical device hardware or OS kernels.",
        accentColor = statusColors.warning,
        icon = Icons.Outlined.WarningAmber
      )
    }

    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text("Compatibility Catalog", style = MaterialTheme.typography.titleMedium)
          Text(
            text = "${profiles.size} profiles • $brandCount manufacturers",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
          )
        }
        Button(
          onClick = { showAddDialog = true },
          modifier = Modifier.testTag("profile_add_custom_button")
        ) {
          Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
          Spacer(Modifier.width(4.dp))
          Text("Custom")
        }
      }
    }

    item {
      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        label = { Text("Search model, manufacturer, OS, or browser") },
        singleLine = true,
        modifier = Modifier
          .fillMaxWidth()
          .testTag("profile_search_input")
      )
    }

    item {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        categories.forEach { cat ->
          FilterChip(
            selected = selectedCategory == cat,
            onClick = {
              selectedCategory = cat
              if (cat != "Android") selectedAndroidMajor = null
            },
            label = { Text(cat) },
            modifier = Modifier.testTag("profile_category_${cat.lowercase()}")
          )
        }
      }
    }

    if (selectedCategory == "Android" || selectedCategory == "All") {
      item {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically
        ) {
          FilterChip(
            selected = selectedAndroidMajor == null,
            onClick = { selectedAndroidMajor = null },
            label = { Text("All Android") }
          )
          androidVersions.forEach { ver ->
            FilterChip(
              selected = selectedAndroidMajor == ver,
              onClick = {
                selectedCategory = "Android"
                selectedAndroidMajor = if (selectedAndroidMajor == ver) null else ver
              },
              label = { Text("Android $ver") },
              modifier = Modifier.testTag("profile_android_$ver")
            )
          }
        }
      }
    }

    items(filtered, key = { it.id }) { profile ->
      DeviceProfileCard(
        profile = profile,
        onDeleteCustom = { onDeleteCustomProfile(profile.id) }
      )
    }
  }

  if (showAddDialog) {
    AddCustomProfileDialog(
      onSave = { name, brand, cat, os, ram, storage, res, size, browser, ua, vw, vh ->
        onAddCustomProfile(name, brand, cat, os, ram, storage, res, size, browser, ua, vw, vh)
        showAddDialog = false
      },
      onDismiss = { showAddDialog = false }
    )
  }
}

@Composable
private fun DeviceProfileCard(
  profile: DeviceProfileEntity,
  onDeleteCustom: () -> Unit
) {
  val statusColors = LocalStatusColors.current
  var showUa by remember { mutableStateOf(false) }

  val icon = when (profile.category) {
    "Windows" -> Icons.Outlined.Computer
    "macOS", "MacBook" -> Icons.Outlined.LaptopMac
    else -> Icons.Outlined.PhoneAndroid
  }

  Card(
    shape = MaterialTheme.shapes.medium,
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    border = BorderStroke(1.dp, statusColors.borderSubtle),
    modifier = Modifier.testTag("profile_card_${profile.id}")
  ) {
    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.weight(1f)
        ) {
          Icon(icon, contentDescription = profile.category, tint = MaterialTheme.colorScheme.primary)
          Column {
            Text(
              text = profile.name,
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
            Text(
              text = "${profile.brand} • ${profile.osVersion}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant
            )
          }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
          StatusBadge(
            label = if (profile.isCustom) "CUSTOM" else profile.category.uppercase(),
            color = MaterialTheme.colorScheme.primary,
            containerColor = MaterialTheme.colorScheme.primaryContainer
          )
          if (profile.isCustom) {
            IconButton(onClick = onDeleteCustom) {
              Icon(
                Icons.Outlined.Delete,
                contentDescription = "Delete custom profile",
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(20.dp)
              )
            }
          }
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        SpecPill("RAM: ${profile.ramProfile}", Modifier.weight(1f))
        SpecPill("Storage: ${profile.storageProfile}", Modifier.weight(1f))
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
      ) {
        SpecPill("${profile.screenResolution} (${profile.screenSize})", Modifier.weight(1f))
        SpecPill("Viewport: ${profile.viewportWidthDp}x${profile.viewportHeightDp}dp", Modifier.weight(1f))
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = "Browser: ${profile.browserCompatibility}",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.secondary,
          modifier = Modifier.weight(1f),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis
        )
        TextButton(onClick = { showUa = !showUa }) {
          Text(if (showUa) "Hide UA" else "Show UA")
        }
      }

      if (showUa) {
        Surface(
          shape = MaterialTheme.shapes.small,
          color = MaterialTheme.colorScheme.surfaceContainer
        ) {
          Text(
            text = profile.userAgent,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(10.dp)
          )
        }
      }
    }
  }
}

@Composable
private fun SpecPill(text: String, modifier: Modifier = Modifier) {
  Surface(
    modifier = modifier,
    shape = MaterialTheme.shapes.small,
    color = MaterialTheme.colorScheme.surfaceContainer
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddCustomProfileDialog(
  onSave: (String, String, String, String, String, String, String, String, String, String, Int, Int) -> Unit,
  onDismiss: () -> Unit
) {
  var name by remember { mutableStateOf("") }
  var brand by remember { mutableStateOf("") }
  var category by remember { mutableStateOf("Android") }
  var osVersion by remember { mutableStateOf("Android 15") }
  var ram by remember { mutableStateOf("8 GB") }
  var storage by remember { mutableStateOf("256 GB") }
  var resolution by remember { mutableStateOf("1080 x 2400") }
  var screenSize by remember { mutableStateOf("6.6\"") }
  var browser by remember { mutableStateOf("Chrome 133 Mobile") }
  var userAgent by remember {
    mutableStateOf("Mozilla/5.0 (Linux; Android 15; CustomDevice) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36")
  }
  var vw by remember { mutableStateOf("412") }
  var vh by remember { mutableStateOf("915") }
  var err by remember { mutableStateOf<String?>(null) }

  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Create Compatibility Profile") },
    text = {
      Column(
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
      ) {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
          listOf("Android", "Windows", "macOS", "MacBook").forEach { cat ->
            FilterChip(
              selected = category == cat,
              onClick = { category = cat },
              label = { Text(cat) }
            )
          }
        }
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Device Model") }, singleLine = true)
        OutlinedTextField(value = brand, onValueChange = { brand = it }, label = { Text("Manufacturer") }, singleLine = true)
        OutlinedTextField(value = osVersion, onValueChange = { osVersion = it }, label = { Text("OS Version") }, singleLine = true)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedTextField(value = ram, onValueChange = { ram = it }, label = { Text("RAM") }, singleLine = true, modifier = Modifier.weight(1f))
          OutlinedTextField(value = storage, onValueChange = { storage = it }, label = { Text("Storage") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          OutlinedTextField(value = resolution, onValueChange = { resolution = it }, label = { Text("Resolution") }, singleLine = true, modifier = Modifier.weight(1f))
          OutlinedTextField(value = screenSize, onValueChange = { screenSize = it }, label = { Text("Size") }, singleLine = true, modifier = Modifier.weight(1f))
        }
        OutlinedTextField(value = browser, onValueChange = { browser = it }, label = { Text("Browser Compatibility") }, singleLine = true)
        OutlinedTextField(value = userAgent, onValueChange = { userAgent = it }, label = { Text("User-Agent") }, maxLines = 2)
        if (err != null) Text(err!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
      }
    },
    confirmButton = {
      Button(onClick = {
        if (name.isBlank() || brand.isBlank() || userAgent.isBlank()) {
          err = "Model, manufacturer, and User-Agent are required."
        } else {
          onSave(
            name, brand, category, osVersion, ram, storage, resolution, screenSize, browser, userAgent,
            vw.toIntOrNull() ?: 412, vh.toIntOrNull() ?: 915
          )
        }
      }) { Text("Save Profile") }
    },
    dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
  )
}
