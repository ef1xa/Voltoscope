package com.example

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.BatteryStd
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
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
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.example.telemetry.AppLogger
import com.example.ui.AppDestination
import com.example.ui.TelemetryViewModel
import com.example.ui.screens.AlertsConfigScreen
import com.example.ui.screens.AppConsumptionScreen
import com.example.ui.screens.BatteryHealthScreen
import com.example.ui.screens.ChartsLabScreen
import com.example.ui.screens.KernelRootScreen
import com.example.ui.screens.LiveDashboardScreen
import com.example.ui.screens.SessionDetailScreen
import com.example.ui.theme.LocalTelemetryColors
import com.example.ui.theme.VoltScopeTheme
import com.example.ui.theme.isThemeDark
import kotlinx.coroutines.launch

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
        popularTheme = uiState.settings.popularTheme,
        accentPreset = uiState.settings.accentPreset,
        fontType = uiState.settings.fontType,
        cardCornerStyle = uiState.settings.cardCornerStyle,
        surfaceStyle = uiState.settings.surfaceStyle,
        amoledPureBlack = uiState.settings.amoledPureBlack,
        appFontScale = uiState.settings.appFontScale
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
    val sessionHistory by viewModel.sessionHistory.collectAsStateWithLifecycle()
    val alertHistory by viewModel.alertHistory.collectAsStateWithLifecycle()
    val appLogs by viewModel.appLogs.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val uiScope = rememberCoroutineScope()

    var hasNotifPermission by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> viewModel.setAppInForeground(true)
                Lifecycle.Event.ON_STOP -> viewModel.setAppInForeground(false)
                Lifecycle.Event.ON_RESUME -> {
                    viewModel.onResumeFromSettings()
                    hasNotifPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                        PackageManager.PERMISSION_GRANTED
                }
                else -> Unit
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

    val copyAppLogs = {
        val logText = AppLogger.exportText()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        clipboard?.setPrimaryClip(ClipData.newPlainText("VoltScope Logs", logText))
        uiScope.launch { snackbarHostState.showSnackbar("App logs copied to clipboard") }
        Unit
    }

    val shareAppLogs = {
        val logText = AppLogger.exportText()
        runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "VoltScope Diagnostic Logs")
                putExtra(Intent.EXTRA_TEXT, logText)
            }
            context.startActivity(Intent.createChooser(sendIntent, "Share VoltScope Logs"))
        }
        Unit
    }

    BackHandler(
        enabled = uiState.activeTab != AppDestination.LIVE &&
            uiState.inspectedApp == null &&
            uiState.inspectedSession == null &&
            !uiState.showAlertsPanel
    ) {
        viewModel.selectTab(AppDestination.LIVE)
    }

    val navItems = remember {
        listOf(
            NavItemSpec(AppDestination.LIVE, R.string.nav_live, Icons.Filled.BatteryChargingFull, Icons.Outlined.BatteryStd),
            NavItemSpec(AppDestination.APPS, R.string.nav_apps, Icons.Filled.Apps, Icons.Outlined.Apps),
            NavItemSpec(AppDestination.HEALTH, R.string.nav_health, Icons.Filled.Favorite, Icons.Outlined.FavoriteBorder),
            NavItemSpec(AppDestination.CHARTS, R.string.nav_charts, Icons.Filled.History, Icons.Outlined.History),
            NavItemSpec(AppDestination.KERNEL, R.string.nav_kernel, Icons.Filled.Tune, Icons.Outlined.Tune)
        )
    }

    val topBarTitle = when {
        uiState.showAlertsPanel -> "Battery Alerts"
        uiState.inspectedSession != null -> if (uiState.inspectedSession?.isCharging == true) "Charging Graph" else "Discharge Graph"
        uiState.inspectedApp != null -> uiState.inspectedApp?.appName ?: "App Details"
        uiState.activeTab == AppDestination.LIVE -> stringResource(R.string.app_name)
        uiState.activeTab == AppDestination.APPS -> "App Usage"
        uiState.activeTab == AppDestination.HEALTH -> "Battery Health"
        uiState.activeTab == AppDestination.CHARTS -> "Analytics"
        else -> "Settings"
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
                        Text(
                            text = topBarTitle,
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    },
                    actions = {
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
                                onToggleFullChargeAlert = viewModel::setFullChargeAlertEnabled,
                                onToggleLowBatteryAlert = viewModel::setLowBatteryAlertEnabled,
                                onLowBatteryThresholdChange = viewModel::setLowBatteryThresholdPercent,
                                onToggleUnplugAlert = viewModel::setUnplugAlertEnabled,
                                onToggleUnplugOnlyBelowTarget = viewModel::setUnplugAlertOnlyBelowTarget,
                                onSelectAlertFeedbackMode = viewModel::setAlertFeedbackMode,
                                onToggleRespectQuietDnd = viewModel::setRespectQuietDnd,
                                onTestMilestoneAlert = viewModel::testMilestoneAlert,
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
                                    onResetChargerPeak = viewModel::resetChargerSpeedPeak,
                                    onOpenAlerts = { viewModel.setShowAlertsPanel(true) },
                                    onOpenAppsTab = { viewModel.selectTab(AppDestination.APPS) },
                                    onOpenHealthTab = { viewModel.selectTab(AppDestination.HEALTH) },
                                    onOpenChartsTab = { viewModel.openAnalyticsSection(0) },
                                    onOpenKernelTab = { viewModel.openAnalyticsSection(1) },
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
                                AppDestination.HEALTH -> BatteryHealthScreen(
                                    uiState = uiState,
                                    onRefreshDiagnostics = viewModel::refreshKernelNow,
                                    onResetChargerPeak = viewModel::resetChargerSpeedPeak
                                )
                                AppDestination.CHARTS -> {
                                    val inspectedSession = uiState.inspectedSession
                                    if (inspectedSession != null) {
                                        SessionDetailScreen(
                                            session = inspectedSession,
                                            samples = uiState.inspectedSessionSamples,
                                            isLoading = uiState.isLoadingSessionSamples,
                                            onClose = { viewModel.inspectSession(null) }
                                        )
                                    } else {
                                        ChartsLabScreen(
                                            uiState = uiState,
                                            sessionHistory = sessionHistory,
                                            onSelectAnalyticsSection = viewModel::selectAnalyticsSection,
                                            onSelectSessionFilter = viewModel::setSessionFilterMode,
                                            onSelectSession = viewModel::inspectSession,
                                            onSaveActiveSessionNow = viewModel::resetChargeSession,
                                            onDeleteSession = viewModel::deleteSession,
                                            onClearSessionHistory = viewModel::clearSessionHistory,
                                            onRefreshKernel = viewModel::refreshKernelNow,
                                            onForceStopApp = viewModel::forceStopAppViaRoot,
                                            onRestrictAppBg = viewModel::restrictAppBackgroundViaRoot,
                                            onOpenAppSettings = openAppSystemSettings
                                        )
                                    }
                                }
                                AppDestination.KERNEL -> KernelRootScreen(
                                    uiState = uiState,
                                    appLogs = appLogs,
                                    hasNotificationPermission = hasNotifPermission,
                                    onSelectSystemSection = viewModel::selectSystemSection,
                                    onProbeRoot = viewModel::recheckRootPrivileges,
                                    onTogglePreferRoot = viewModel::setPreferRootProbes,
                                    onResetBatteryStats = viewModel::resetRootBatteryStats,
                                    onSelectSamplingInterval = viewModel::setSamplingInterval,
                                    onOpenAlerts = { viewModel.setShowAlertsPanel(true) },
                                    onSelectThemeMode = viewModel::setThemeMode,
                                    onSelectPopularTheme = viewModel::setPopularTheme,
                                    onToggleAmoledPureBlack = viewModel::setAmoledPureBlack,
                                    onSelectFontType = viewModel::setFontType,
                                    onSelectAppFontScale = viewModel::setAppFontScale,
                                    onSelectNotificationFontSizeSp = viewModel::setNotificationFontSizeSp,
                                    onSelectAccentPreset = viewModel::setAccentPreset,
                                    onSelectCardCornerStyle = viewModel::setCardCornerStyle,
                                    onSelectSurfaceStyle = viewModel::setSurfaceStyle,
                                    onToggleKeepAliveBackground = handleKeepAliveToggle,
                                    onToggleStartOnBoot = viewModel::setStartOnBoot,
                                    onOpenBatteryOptimizationSettings = openBatteryOptimizationSettings,
                                    onWhitelistBatteryOptViaRoot = viewModel::whitelistBatteryOptimizationViaRoot,
                                    onToggleNativeNotification = handleNativeNotificationToggle,
                                    onToggleLockscreenNotification = viewModel::setLockscreenNotificationEnabled,
                                    onSelectNotificationUpdateInterval = viewModel::setNotificationUpdateInterval,
                                    onRequestNotificationPermission = requestAlertNotifPermission,
                                    onToggleNotifElectrical = viewModel::setNotifShowElectrical,
                                    onToggleNotifTempVoltage = viewModel::setNotifShowTempVoltage,
                                    onToggleNotifEta = viewModel::setNotifShowEta,
                                    onToggleRootChargeLimit = viewModel::setRootChargeLimitEnabled,
                                    onSelectRootChargeLimitPercent = viewModel::setRootChargeLimitPercent,
                                    onToggleRootThermalPause = viewModel::setRootThermalChargePauseEnabled,
                                    onSelectRootThermalPauseTemp = viewModel::setRootThermalPauseTempC,
                                    onToggleManualChargePause = viewModel::toggleManualChargePause,
                                    onToggleAppLogger = viewModel::setAppLoggerEnabled,
                                    onCopyAppLogs = copyAppLogs,
                                    onShareAppLogs = shareAppLogs,
                                    onClearAppLogs = viewModel::clearAppLogs
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
