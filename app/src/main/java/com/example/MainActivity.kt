package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tab
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Hub
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tab
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.data.db.ProxyProtocol
import com.example.data.db.ThemePreference
import com.example.ui.MainViewModel
import com.example.ui.MainViewModelFactory
import com.example.ui.screens.BrowserSessionsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DeviceProfilesScreen
import com.example.ui.screens.ProxiesScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.screens.WebsiteTestingScreen
import com.example.ui.theme.ProxyBrowserTheme

enum class AppDestination(
  val route: String,
  val title: String,
  val shortLabel: String,
  val selectedIcon: ImageVector,
  val unselectedIcon: ImageVector,
  val testTag: String
) {
  DASHBOARD("dashboard", "Dashboard", "Dash", Icons.Filled.Dashboard, Icons.Outlined.Dashboard, "nav_dashboard"),
  PROXIES("proxies", "Proxy Manager", "Proxies", Icons.Filled.Hub, Icons.Outlined.Hub, "nav_proxies"),
  PROFILES("profiles", "Device Profiles", "Profiles", Icons.Filled.Devices, Icons.Outlined.Devices, "nav_profiles"),
  SESSIONS("sessions", "Browser Sessions", "Sessions", Icons.Filled.Tab, Icons.Outlined.Tab, "nav_sessions"),
  TESTING("testing", "Website Testing", "Testing", Icons.Filled.Language, Icons.Outlined.Language, "nav_testing"),
  SETTINGS("settings", "Settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings, "nav_settings")
}

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    val container = (application as ProxyBrowserApp).container
    val factory = MainViewModelFactory(
      repository = container.repository,
      proxyEngine = container.proxyTestingEngine,
      websiteEngine = container.websiteTestingEngine,
      sessionManager = container.browserSessionManager,
      networkMonitor = container.networkMonitor
    )

    setContent {
      val viewModel: MainViewModel = viewModel(factory = factory)
      val settings by viewModel.settings.collectAsStateWithLifecycle()
      val themePref = ThemePreference.fromString(settings.themeMode)

      ProxyBrowserTheme(themePreference = themePref) {
        ProxyBrowserManagerRoot(viewModel = viewModel)
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProxyBrowserManagerRoot(viewModel: MainViewModel) {
  val navController = rememberNavController()
  val navBackStackEntry by navController.currentBackStackEntryAsState()
  val currentDestination = navBackStackEntry?.destination
  val snackbarHostState = remember { SnackbarHostState() }

  val summary by viewModel.dashboardSummary.collectAsStateWithLifecycle()
  val proxies by viewModel.proxies.collectAsStateWithLifecycle()
  val profiles by viewModel.deviceProfiles.collectAsStateWithLifecycle()
  val sessions by viewModel.sessions.collectAsStateWithLifecycle()
  val websiteTests by viewModel.websiteTests.collectAsStateWithLifecycle()
  val errorLogs by viewModel.errorLogs.collectAsStateWithLifecycle()
  val recentActivity by viewModel.recentActivity.collectAsStateWithLifecycle()
  val settings by viewModel.settings.collectAsStateWithLifecycle()
  val proxyProgress by viewModel.proxyProgress.collectAsStateWithLifecycle()
  val isImportingProxies by viewModel.isImportingProxies.collectAsStateWithLifecycle()
  val importReport by viewModel.lastImportReport.collectAsStateWithLifecycle()
  val websiteRunState by viewModel.websiteTestState.collectAsStateWithLifecycle()
  val networkStatus by viewModel.networkStatus.collectAsStateWithLifecycle()
  val uiMessage by viewModel.uiMessage.collectAsStateWithLifecycle()

  LaunchedEffect(uiMessage) {
    val msg = uiMessage
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      viewModel.consumeUiMessage()
    }
  }

  val activeScreen = AppDestination.entries.firstOrNull { dest ->
    currentDestination?.hierarchy?.any { it.route == dest.route } == true
  } ?: AppDestination.DASHBOARD

  val navigateTo: (AppDestination) -> Unit = { destination ->
    navController.navigate(destination.route) {
      popUpTo(navController.graph.findStartDestination().id) {
        saveState = true
      }
      launchSingleTop = true
      restoreState = true
    }
  }

  BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    val useNavRail = maxWidth >= 600.dp

    Scaffold(
      contentWindowInsets = WindowInsets.safeDrawing,
      snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
      topBar = {
        TopAppBar(
          title = {
            Text(
              text = activeScreen.title,
              style = MaterialTheme.typography.titleLarge,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis
            )
          },
          colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface
          )
        )
      },
      bottomBar = {
        if (!useNavRail) {
          NavigationBar(modifier = Modifier.testTag("bottom_navigation_bar")) {
            AppDestination.entries.forEach { dest ->
              val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
              NavigationBarItem(
                selected = selected,
                onClick = { navigateTo(dest) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = dest.title
                  )
                },
                label = {
                  Text(
                    text = dest.shortLabel,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                  )
                },
                alwaysShowLabel = false,
                modifier = Modifier.testTag(dest.testTag)
              )
            }
          }
        }
      }
    ) { innerPadding ->
      Row(
        modifier = Modifier
          .fillMaxSize()
          .padding(innerPadding)
      ) {
        if (useNavRail) {
          NavigationRail(modifier = Modifier.testTag("side_navigation_rail")) {
            AppDestination.entries.forEach { dest ->
              val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
              NavigationRailItem(
                selected = selected,
                onClick = { navigateTo(dest) },
                icon = {
                  Icon(
                    imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                    contentDescription = dest.title
                  )
                },
                label = { Text(dest.shortLabel, maxLines = 1) },
                modifier = Modifier.testTag(dest.testTag)
              )
            }
          }
        }

        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxSize(),
          contentAlignment = Alignment.TopCenter
        ) {
          NavHost(
            navController = navController,
            startDestination = AppDestination.DASHBOARD.route,
            modifier = Modifier
              .fillMaxSize()
              .widthIn(max = 960.dp)
          ) {
            composable(AppDestination.DASHBOARD.route) {
              DashboardScreen(
                summary = summary,
                recentActivity = recentActivity,
                profileCount = profiles.size,
                engineCapabilities = viewModel.sessionManager.engineCapabilitiesSummary(),
                onNavigateToProxies = { navigateTo(AppDestination.PROXIES) },
                onNavigateToSessions = { navigateTo(AppDestination.SESSIONS) },
                onNavigateToTesting = { navigateTo(AppDestination.TESTING) }
              )
            }
            composable(AppDestination.PROXIES.route) {
              ProxiesScreen(
                proxies = proxies,
                defaultProtocol = ProxyProtocol.fromString(settings.defaultProxyProtocol),
                progress = proxyProgress,
                networkStatus = networkStatus,
                isImporting = isImportingProxies,
                importReport = importReport,
                onImportBulk = { raw, proto -> viewModel.importBulkProxies(raw, proto) },
                onDismissImportReport = viewModel::dismissImportReport,
                onTestAll = { viewModel.testProxies(onlyUntested = false) },
                onTestUntested = { viewModel.testProxies(onlyUntested = true) },
                onStopTesting = viewModel::stopProxyTesting,
                onTestSingle = viewModel::testSingleProxy,
                onUpdateProxy = viewModel::updateProxy,
                onDeleteProxy = viewModel::deleteProxy,
                onDeleteFailed = viewModel::deleteFailedProxies,
                onClearAll = viewModel::clearAllProxies,
                onBuildExportText = viewModel::buildExportContent,
                onNotify = { msg -> viewModel.showMessage(msg) },
                concurrencyLimit = settings.proxyConcurrencyLimit,
                onChangeConcurrency = { workers ->
                  viewModel.updateSettings { it.copy(proxyConcurrencyLimit = workers.coerceIn(1, 50)) }
                }
              )
            }
            composable(AppDestination.PROFILES.route) {
              DeviceProfilesScreen(
                profiles = profiles,
                onAddCustomProfile = viewModel::addCustomDeviceProfile,
                onDeleteCustomProfile = viewModel::deleteCustomProfile
              )
            }
            composable(AppDestination.SESSIONS.route) {
              BrowserSessionsScreen(
                sessions = sessions,
                proxies = proxies,
                profiles = profiles,
                maxActiveSessions = settings.maxActiveSessions,
                timeoutSeconds = settings.proxyTimeoutSeconds,
                sessionManager = viewModel.sessionManager,
                observeSession = viewModel::observeSession,
                observeSessionLogs = viewModel::observeSessionLogs,
                onCreateSession = viewModel::createBrowserSession,
                onStartSession = viewModel::startSession,
                onStopSession = viewModel::stopSession,
                onResetSessionData = viewModel::resetSessionData,
                onDeleteSession = viewModel::deleteSession,
                onReassignSession = viewModel::updateSessionAssignment,
                onRecordPageUpdate = viewModel::recordSessionPageUpdate,
                onAppendLog = viewModel::appendSessionLog
              )
            }
            composable(AppDestination.TESTING.route) {
              WebsiteTestingScreen(
                proxies = proxies,
                profiles = profiles,
                settings = settings,
                testHistory = websiteTests,
                runState = websiteRunState,
                networkStatus = networkStatus,
                sessionManager = viewModel.sessionManager,
                onStartTest = { url, mode, proxyId, randomize, profileId, dwellSec ->
                  viewModel.startWebsiteTest(url, mode, proxyId, randomize, profileId, dwellSec)
                },
                onStopTest = viewModel::stopWebsiteTest,
                onDwellPageTitle = viewModel::updateActiveDwellPageInfo,
                onDeleteTest = viewModel::deleteWebsiteTest,
                onClearHistory = viewModel::clearWebsiteTests
              )
            }
            composable(AppDestination.SETTINGS.route) {
              SettingsScreen(
                settings = settings,
                errorLogs = errorLogs,
                onUpdateSettings = viewModel::updateSettings,
                onResetSettings = viewModel::resetSettings,
                onClearErrorLogs = viewModel::clearErrorLogs,
                onNotify = viewModel::showMessage
              )
            }
          }
        }
      }
    }
  }
}
