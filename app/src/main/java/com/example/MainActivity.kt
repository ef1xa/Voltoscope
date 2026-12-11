package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppDestination
import com.example.ui.TelemetryViewModel
import com.example.ui.screens.AlertsConfigScreen
import com.example.ui.screens.AppConsumptionScreen
import com.example.ui.screens.ChartsLabScreen
import com.example.ui.screens.KernelRootScreen
import com.example.ui.screens.LiveDashboardScreen
import com.example.ui.theme.LocalTelemetryColors
import com.example.ui.theme.VoltScopeTheme
import com.example.ui.theme.isThemeDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            VoltScopeApp(
                onUpdateSystemBars = { darkTheme ->
                    enableEdgeToEdge(
                        statusBarStyle = if (darkTheme) {
                            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                        },
                        navigationBarStyle = if (darkTheme) {
                            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                        } else {
                            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                        }
                    )
                }
            )
        }
    }
}

private data class NavItemSpec(
    val destination: AppDestination,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VoltScopeApp(
    viewModel: TelemetryViewModel = viewModel(),
    onUpdateSystemBars: (Boolean) -> Unit = {}
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val darkTheme = isThemeDark(uiState.settings.themeMode)

    LaunchedEffect(darkTheme) {
        onUpdateSystemBars(darkTheme)
    }

    VoltScopeTheme(
        themeMode = uiState.settings.themeMode,
        accentPreset = uiState.settings.accentPreset,
        fontType = uiState.settings.fontType
    ) {
        VoltScopeAppContent(viewModel = viewModel)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoltScopeAppContent(
    viewModel: TelemetryViewModel
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val sem = LocalTelemetryColors.current

    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val liveSamples by viewModel.liveOscilloscopeSamples.collectAsStateWithLifecycle()
    val chartSamples by viewModel.chartHistorySamples.collectAsStateWithLifecycle()
    val sessionHistory by viewModel.sessionHistory.collectAsStateWithLifecycle()
    val alertHistory by viewModel.alertHistory.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    var hasNotifPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.onResumeFromSettings()
                hasNotifPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.statusToastMessage) {
        val msg = uiState.statusToastMessage
        if (msg != null) {
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeStatusToast()
        }
    }

    val bgServiceNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
        viewModel.toggleBackgroundMonitorService()
    }

    val keepAliveNotifLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
        viewModel.setKeepAliveBackground(true)
    }

    val nativeNotifToggleLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
        if (granted) {
            viewModel.setNativeNotificationEnabled(true)
        }
    }

    val alertNotifOnlyLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifPermission = granted
    }

    val handleBgServiceToggle = {
        if (!uiState.isBgServiceRunning && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
            bgServiceNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.toggleBackgroundMonitorService()
        }
    }

    val handleKeepAliveToggle: (Boolean) -> Unit = { enabled ->
        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
            keepAliveNotifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setKeepAliveBackground(enabled)
        }
    }

    val handleNativeNotificationToggle: (Boolean) -> Unit = { enabled ->
        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifPermission) {
            nativeNotifToggleLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setNativeNotificationEnabled(enabled)
        }
    }

    val requestAlertNotifPermission = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            alertNotifOnlyLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val openBatteryOptimizationSettings = {
        val opened = runCatching {
            val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!opened) {
            runCatching {
                val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(fallback)
            }
        }
        Unit
    }

    val openUsageSettings = {
        val openedDirect = runCatching {
            val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        }.getOrDefault(false)
        if (!openedDirect) {
            runCatching {
                val intent = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
        Unit
    }

    val openAppSystemSettings: (String) -> Unit = { pkg ->
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", pkg, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    BackHandler(enabled = uiState.activeTab != AppDestination.LIVE && uiState.inspectedApp == null && !uiState.showAlertsPanel) {
        viewModel.selectTab(AppDestination.LIVE)
    }

    val navItems = remember {
        listOf(
            NavItemSpec(AppDestination.LIVE, R.string.nav_live, Icons.Filled.BatteryChargingFull, Icons.Outlined.BatteryStd),
            NavItemSpec(AppDestination.APPS, R.string.nav_apps, Icons.Filled.Apps, Icons.Outlined.Apps),
            NavItemSpec(AppDestination.CHARTS, R.string.nav_charts, Icons.Filled.ShowChart, Icons.Outlined.ShowChart),
            NavItemSpec(AppDestination.KERNEL, R.string.nav_kernel, Icons.Filled.Tune, Icons.Outlined.Tune)
        )
    }

    val topBarTitle = when {
        uiState.showAlertsPanel -> "Battery Alerts"
        uiState.inspectedApp != null -> uiState.inspectedApp?.appName ?: "App Details"
        uiState.activeTab == AppDestination.LIVE -> stringResource(R.string.app_name)
        uiState.activeTab == AppDestination.APPS -> "App Usage"
        uiState.activeTab == AppDestination.CHARTS -> "Charts & History"
        else -> "System & Root"
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Column(verticalArrangement = Arrangement.Center) {
                            Text(
                                text = topBarTitle,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (uiState.isSimulationMode) {
                                Text(
                                    text = "Demo preview • 10% simulated drain",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sem.amber
                                )
                            }
                        }
                    },
                    actions = {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (uiState.isSimulationMode) sem.amber.copy(alpha = 0.16f)
                            else sem.surfaceElevated,
                            border = BorderStroke(
                                1.dp,
                                if (uiState.isSimulationMode) sem.amber.copy(alpha = 0.6f) else sem.border
                            ),
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .testTag("simulation_mode_toggle")
                                .clickable { viewModel.toggleSimulationMode() }
                        ) {
                            Text(
                                text = if (uiState.isSimulationMode) "Demo 10%" else "Live Device",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (uiState.isSimulationMode) sem.amber else sem.cyan,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }

                        IconButton(
                            onClick = { viewModel.setShowAlertsPanel(!uiState.showAlertsPanel) },
                            modifier = Modifier.testTag("top_bar_alerts_button")
                        ) {
                            BadgedBox(
                                badge = {
                                    if (alertHistory.isNotEmpty()) {
                                        Badge(containerColor = sem.crimson) {
                                            Text(
                                                text = alertHistory.size.coerceAtMost(9).toString(),
                                                style = MaterialTheme.typography.labelSmall
                                            )
                                        }
                                    }
                                }
                            ) {
                                Icon(
                                    imageVector = if (uiState.showAlertsPanel || alertHistory.isNotEmpty()) {
                                        Icons.Filled.NotificationsActive
                                    } else {
                                        Icons.Outlined.Notifications
                                    },
                                    contentDescription = "Battery alerts",
                                    tint = if (uiState.showAlertsPanel) sem.amber
                                    else if (alertHistory.isNotEmpty()) sem.crimson
                                    else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        titleContentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    windowInsets = WindowInsets.statusBars
                )
            },
            bottomBar = {
                if (!useRail && !uiState.showAlertsPanel) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 0.dp
                    ) {
                        navItems.forEach { item ->
                            val selected = uiState.activeTab == item.destination
                            val label = stringResource(item.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = sem.onPillAccent,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = sem.pillAccent,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_${item.destination.route}")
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
                if (useRail && !uiState.showAlertsPanel) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        navItems.forEach { item ->
                            val selected = uiState.activeTab == item.destination
                            val label = stringResource(item.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = label
                                    )
                                },
                                label = {
                                    Text(label, style = MaterialTheme.typography.labelSmall)
                                },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = sem.onPillAccent,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                    indicatorColor = sem.pillAccent,
                                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("nav_rail_${item.destination.route}")
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(modifier = Modifier.widthIn(max = 880.dp).fillMaxSize()) {
                        if (uiState.showAlertsPanel) {
                            AlertsConfigScreen(
                                uiState = uiState,
                                alertHistory = alertHistory,
                                hasNotificationPermission = hasNotifPermission,
                                onRequestNotificationPermission = requestAlertNotifPermission,
                                onClose = { viewModel.setShowAlertsPanel(false) },
                                onToggleAlertsEnabled = viewModel::setAlertsEnabled,
                                onThermalThresholdChange = viewModel::setThermalThresholdC,
                                onHighDrainThresholdChange = viewModel::setHighDrainThresholdMa,
                                onToggleChargeTarget = viewModel::setChargeTargetEnabled,
                                onChargeTargetPercentChange = viewModel::setChargeTargetPercent,
                                onClearAlerts = viewModel::clearAlerts
                            )
                        } else {
                            when (uiState.activeTab) {
                                AppDestination.LIVE -> LiveDashboardScreen(
                                    uiState = uiState,
                                    oscilloscopeSamples = liveSamples,
                                    sessionHistory = sessionHistory,
                                    onProbeRoot = viewModel::recheckRootPrivileges,
                                    onTogglePause = viewModel::toggleSamplingPaused,
                                    onToggleBgService = handleBgServiceToggle,
                                    onSelectSamplingInterval = viewModel::setSamplingInterval,
                                    onResetChargeSession = viewModel::resetChargeSession,
                                    onOpenAlerts = { viewModel.setShowAlertsPanel(true) },
                                    onOpenAppsTab = { viewModel.selectTab(AppDestination.APPS) },
                                    onOpenChartsTab = { viewModel.selectTab(AppDestination.CHARTS) },
                                    onOpenKernelTab = { viewModel.selectTab(AppDestination.KERNEL) },
                                    onSelectApp = viewModel::inspectApp
                                )
                                AppDestination.APPS -> AppConsumptionScreen(
                                    uiState = uiState,
                                    onOpenUsageAccessSettings = openUsageSettings,
                                    onGrantUsageAccessViaRoot = viewModel::grantUsageAccessViaRoot,
                                    onOpenOwnAppInfo = { openAppSystemSettings(context.packageName) },
                                    onRefreshApps = viewModel::refreshAppUsageNow,
                                    onFilterChange = viewModel::setAppFilterMode,
                                    onSortChange = viewModel::setAppSortMode,
                                    onSearchChange = viewModel::setAppSearchQuery,
                                    onToggleSystemApps = viewModel::setShowSystemApps,
                                    onSelectApp = viewModel::inspectApp,
                                    onOpenAppSystemSettings = openAppSystemSettings
                                )
                                AppDestination.CHARTS -> ChartsLabScreen(
                                    uiState = uiState,
                                    historySamples = chartSamples,
                                    sessionHistory = sessionHistory,
                                    onSelectTimeframe = viewModel::selectTimeframe,
                                    onSelectSessionFilter = viewModel::setSessionFilterMode,
                                    onDeleteSession = viewModel::deleteSession,
                                    onClearSessionHistory = viewModel::clearSessionHistory,
                                    onClearHistory = viewModel::clearTelemetryLog
                                )
                                AppDestination.KERNEL -> KernelRootScreen(
                                    uiState = uiState,
                                    hasNotificationPermission = hasNotifPermission,
                                    onProbeRoot = viewModel::recheckRootPrivileges,
                                    onRefreshKernel = viewModel::refreshKernelNow,
                                    onTogglePreferRoot = viewModel::setPreferRootProbes,
                                    onResetBatteryStats = viewModel::resetRootBatteryStats,
                                    onSelectThemeMode = viewModel::setThemeMode,
                                    onSelectFontType = viewModel::setFontType,
                                    onSelectAccentPreset = viewModel::setAccentPreset,
                                    onToggleKeepAliveBackground = handleKeepAliveToggle,
                                    onOpenBatteryOptimizationSettings = openBatteryOptimizationSettings,
                                    onWhitelistBatteryOptViaRoot = viewModel::whitelistBatteryOptimizationViaRoot,
                                    onToggleNativeNotification = handleNativeNotificationToggle,
                                    onRequestNotificationPermission = requestAlertNotifPermission,
                                    onToggleNotifElectrical = viewModel::setNotifShowElectrical,
                                    onToggleNotifTempVoltage = viewModel::setNotifShowTempVoltage,
                                    onToggleNotifEta = viewModel::setNotifShowEta
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
