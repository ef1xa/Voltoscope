package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AlertFeedbackMode
import com.example.data.AppAccentPreset
import com.example.data.AppCardCornerStyle
import com.example.data.AppFontType
import com.example.data.AppPopularTheme
import com.example.data.AppSurfaceStyle
import com.example.data.AppThemeMode
import com.example.telemetry.AppLogEntry
import com.example.telemetry.RootState
import com.example.telemetry.TelemetryAlertEvent
import com.example.ui.TelemetryUiState
import com.example.ui.components.RootChargingControlCard
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.LocalTelemetryColors

/**
 * Reorganized Settings tab with 5 clean, zero-duplicate sections:
 *  0 = General (BG Monitor + Sampling, Root Access, Root Charging Control)
 *  1 = Notifications (Status Bar & Lockscreen Notification + Font Size + Refresh, Battery Alerts)
 *  2 = Appearance (Themes & Mode, Accent & Card Style, Typography & App Font Size)
 *  3 = Logger (Live diagnostic App Logger with On/Off switch, filters, copy, share, clear)
 *  4 = About (VoltScope description, developer ef1x, build info, copyrights)
 */
@Composable
fun KernelRootScreen(
    uiState: TelemetryUiState,
    alertHistory: List<TelemetryAlertEvent>,
    appLogs: List<AppLogEntry>,
    hasNotificationPermission: Boolean,
    onSelectSystemSection: (Int) -> Unit,
    onProbeRoot: () -> Unit,
    onTogglePreferRoot: (Boolean) -> Unit,
    onResetBatteryStats: () -> Unit,
    onSelectSamplingInterval: (Long) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectPopularTheme: (AppPopularTheme) -> Unit,
    onToggleAmoledPureBlack: (Boolean) -> Unit,
    onSelectFontType: (AppFontType) -> Unit,
    onSelectAppFontScale: (Float) -> Unit,
    onSelectNotificationFontSizeSp: (Int) -> Unit,
    onSelectAccentPreset: (AppAccentPreset) -> Unit,
    onSelectCardCornerStyle: (AppCardCornerStyle) -> Unit,
    onSelectSurfaceStyle: (AppSurfaceStyle) -> Unit,
    onToggleKeepAliveBackground: (Boolean) -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    onWhitelistBatteryOptViaRoot: () -> Unit,
    onToggleNativeNotification: (Boolean) -> Unit,
    onToggleLockscreenNotification: (Boolean) -> Unit,
    onSelectNotificationUpdateInterval: (Long) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleNotifElectrical: (Boolean) -> Unit,
    onToggleNotifTempVoltage: (Boolean) -> Unit,
    onToggleNotifEta: (Boolean) -> Unit,
    onToggleAlertsEnabled: (Boolean) -> Unit,
    onThermalThresholdChange: (Double) -> Unit,
    onToggleHighDrainAlert: (Boolean) -> Unit,
    onHighDrainThresholdChange: (Double) -> Unit,
    onToggleChargeTarget: (Boolean) -> Unit,
    onChargeTargetPercentChange: (Int) -> Unit,
    onToggleFullChargeAlert: (Boolean) -> Unit,
    onToggleLowBatteryAlert: (Boolean) -> Unit,
    onLowBatteryThresholdChange: (Int) -> Unit,
    onToggleUnplugAlert: (Boolean) -> Unit,
    onToggleUnplugOnlyBelowTarget: (Boolean) -> Unit,
    onSelectAlertFeedbackMode: (AlertFeedbackMode) -> Unit,
    onToggleRespectQuietDnd: (Boolean) -> Unit,
    onTestMilestoneAlert: () -> Unit,
    onClearAlerts: () -> Unit,
    onToggleRootChargeLimit: (Boolean) -> Unit,
    onSelectRootChargeLimitPercent: (Int) -> Unit,
    onToggleRootThermalPause: (Boolean) -> Unit,
    onSelectRootThermalPauseTemp: (Double) -> Unit,
    onToggleManualChargePause: () -> Unit,
    onToggleAppLogger: (Boolean) -> Unit,
    onCopyAppLogs: () -> Unit,
    onShareAppLogs: () -> Unit,
    onClearAppLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val root = uiState.rootInfo
    var showResetConfirm by remember { mutableStateOf(false) }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Battery Stats?") },
            text = {
                Text("This runs Android's batterystats reset with root privileges to start a fresh tracking window.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetBatteryStats()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sem.amber,
                        contentColor = MaterialTheme.colorScheme.background
                    )
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item(key = "system_segment_bar") {
            SegmentedPillBar(
                options = listOf("General", "Notifs", "Theme", "Logger", "About"),
                selectedIndex = uiState.systemSectionIndex.coerceIn(0, 4),
                onSelect = onSelectSystemSection,
                testTagPrefix = "system_segment"
            )
        }

        when (uiState.systemSectionIndex.coerceIn(0, 4)) {
            0 -> {
                // 1. BG Monitor (Service + Sampling + Battery Optimization Whitelist)
                item(key = "background_protection_card") {
                    BackgroundProtectionCard(
                        keepAliveEnabled = uiState.settings.keepAliveBackground,
                        startOnBootEnabled = uiState.settings.startOnBoot,
                        isServiceRunning = uiState.isBgServiceRunning,
                        isIgnoringBatteryOptimizations = uiState.isIgnoringBatteryOptimizations,
                        isRootGranted = root.isGranted,
                        samplingIntervalMs = uiState.settings.samplingIntervalMs,
                        onToggleKeepAlive = onToggleKeepAliveBackground,
                        onToggleStartOnBoot = onToggleStartOnBoot,
                        onSelectSamplingInterval = onSelectSamplingInterval,
                        onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
                        onWhitelistViaRoot = onWhitelistBatteryOptViaRoot
                    )
                }

                // 2. Root Access & Hardware Probes
                item(key = "root_control_card") {
                    val accent = when (root.state) {
                        RootState.GRANTED -> sem.emerald
                        RootState.CHECKING -> sem.amber
                        RootState.UNAVAILABLE -> sem.crimson
                    }
                    TelemetryCard(accentGlow = accent) {
                        SectionHeader(
                            title = "Root Access",
                            subtitle = when (root.state) {
                                RootState.GRANTED -> root.suVersion.ifBlank { "Superuser access active" }
                                RootState.CHECKING -> "Checking for su binary…"
                                RootState.UNAVAILABLE -> "Standard mode (no root detected)"
                            },
                            icon = Icons.Filled.AdminPanelSettings,
                            accentColor = accent,
                            trailing = {
                                StatusPillBadge(
                                    label = when (root.state) {
                                        RootState.GRANTED -> "Granted"
                                        RootState.CHECKING -> "Checking"
                                        RootState.UNAVAILABLE -> "Standard"
                                    },
                                    color = accent,
                                    pulsing = root.state == RootState.GRANTED
                                )
                            }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Use root hardware probes",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Reads sysfs fuel gauge, thermal zones, wakelocks, and alarm stats",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = uiState.settings.preferRootProbes,
                                onCheckedChange = onTogglePreferRoot,
                                modifier = Modifier.testTag("prefer_root_probes_switch")
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = onProbeRoot,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = accent,
                                    contentColor = MaterialTheme.colorScheme.background
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("probe_root_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_request_root))
                            }

                            if (root.isGranted) {
                                OutlinedButton(
                                    onClick = { showResetConfirm = true },
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("reset_batterystats_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.RestartAlt,
                                        contentDescription = null,
                                        tint = sem.amber,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Reset Stats", color = sem.amber)
                                }
                            }
                        }
                    }
                }

                // 3. Root Charging Limit & Bypass Control
                item(key = "root_charging_control_card") {
                    RootChargingControlCard(
                        settings = uiState.settings,
                        controlState = uiState.chargingControl,
                        isRootGranted = root.isGranted,
                        onToggleRootChargeLimit = onToggleRootChargeLimit,
                        onSelectLimitPercent = onSelectRootChargeLimitPercent,
                        onToggleThermalPause = onToggleRootThermalPause,
                        onSelectThermalPauseTemp = onSelectRootThermalPauseTemp,
                        onToggleManualPause = onToggleManualChargePause
                    )
                }
            }

            1 -> {
                // Dedicated Notifications & Battery Alerts section (all notification controls unified in Settings)
                item(key = "native_notification_card") {
                    NativeNotificationCard(
                        settings = uiState.settings,
                        liveSnapshot = uiState.liveSnapshot,
                        hasNotificationPermission = hasNotificationPermission,
                        onToggleNativeNotification = onToggleNativeNotification,
                        onToggleLockscreenNotification = onToggleLockscreenNotification,
                        onSelectNotificationUpdateInterval = onSelectNotificationUpdateInterval,
                        onSelectNotificationFontSizeSp = onSelectNotificationFontSizeSp,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onToggleShowElectrical = onToggleNotifElectrical,
                        onToggleShowTempVoltage = onToggleNotifTempVoltage,
                        onToggleShowEta = onToggleNotifEta
                    )
                }

                batteryAlertsSettingsItems(
                    uiState = uiState,
                    alertHistory = alertHistory,
                    hasNotificationPermission = hasNotificationPermission,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onClose = null,
                    onToggleAlertsEnabled = onToggleAlertsEnabled,
                    onThermalThresholdChange = onThermalThresholdChange,
                    onToggleHighDrainAlert = onToggleHighDrainAlert,
                    onHighDrainThresholdChange = onHighDrainThresholdChange,
                    onToggleChargeTarget = onToggleChargeTarget,
                    onChargeTargetPercentChange = onChargeTargetPercentChange,
                    onToggleFullChargeAlert = onToggleFullChargeAlert,
                    onToggleLowBatteryAlert = onToggleLowBatteryAlert,
                    onLowBatteryThresholdChange = onLowBatteryThresholdChange,
                    onToggleUnplugAlert = onToggleUnplugAlert,
                    onToggleUnplugOnlyBelowTarget = onToggleUnplugOnlyBelowTarget,
                    onSelectAlertFeedbackMode = onSelectAlertFeedbackMode,
                    onToggleRespectQuietDnd = onToggleRespectQuietDnd,
                    onTestMilestoneAlert = onTestMilestoneAlert,
                    onClearAlerts = onClearAlerts
                )
            }

            2 -> {
                // Pure App Appearance section (no duplicate notification cards)
                item(key = "popular_themes_card") {
                    PopularThemesAndModeCard(
                        settings = uiState.settings,
                        onSelectThemeMode = onSelectThemeMode,
                        onSelectPopularTheme = onSelectPopularTheme,
                        onToggleAmoledPureBlack = onToggleAmoledPureBlack
                    )
                }
                item(key = "accent_surface_card") {
                    AccentAndSurfaceCard(
                        settings = uiState.settings,
                        onSelectAccentPreset = onSelectAccentPreset,
                        onSelectCardCornerStyle = onSelectCardCornerStyle,
                        onSelectSurfaceStyle = onSelectSurfaceStyle
                    )
                }
                item(key = "typography_app_size_card") {
                    TypographyAndAppFontSizeCard(
                        settings = uiState.settings,
                        onSelectFontType = onSelectFontType,
                        onSelectAppFontScale = onSelectAppFontScale
                    )
                }
            }

            3 -> {
                // Live Diagnostic App Logger
                item(key = "app_logger_card") {
                    AppLoggerCard(
                        logs = appLogs,
                        loggerEnabled = uiState.settings.appLoggerEnabled,
                        onToggleLoggerEnabled = onToggleAppLogger,
                        onCopyLogs = onCopyAppLogs,
                        onShareLogs = onShareAppLogs,
                        onClearLogs = onClearAppLogs
                    )
                }
            }

            else -> {
                // About VoltScope (App description, developer ef1x, build info, copyrights)
                settingsAboutItems(uiState = uiState)
            }
        }
    }
}
