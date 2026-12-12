package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.TelemetrySettings
import com.example.telemetry.BatterySnapshot
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import kotlin.math.roundToInt

/**
 * Unified BG Monitor card (combines Background Service toggle, Sampling interval, and Battery Optimization whitelist).
 */
@Composable
fun BackgroundProtectionCard(
    keepAliveEnabled: Boolean,
    startOnBootEnabled: Boolean,
    isServiceRunning: Boolean,
    isIgnoringBatteryOptimizations: Boolean,
    isRootGranted: Boolean,
    samplingIntervalMs: Long,
    onToggleKeepAlive: (Boolean) -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onSelectSamplingInterval: (Long) -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    onWhitelistViaRoot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val monitorActive = keepAliveEnabled || isServiceRunning
    val badgeColor = if (monitorActive) sem.emerald else sem.mutedText
    val intervals = listOf(1000L to "1s", 2000L to "2s", 5000L to "5s", 10_000L to "10s")

    TelemetryCard(
        accentGlow = if (monitorActive) sem.emerald else null,
        modifier = modifier
    ) {
        SectionHeader(
            title = "BG Monitor",
            subtitle = if (isIgnoringBatteryOptimizations) {
                "Unrestricted background telemetry & persistent foreground service"
            } else {
                "Keep VoltScope running without Android killing background logging"
            },
            icon = Icons.Filled.Shield,
            accentColor = if (monitorActive) sem.emerald else sem.pillAccent,
            trailing = {
                StatusPillBadge(
                    label = if (monitorActive) "Active" else "Off",
                    color = badgeColor,
                    pulsing = monitorActive
                )
            }
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Background monitoring",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Runs a low-overhead foreground service; pauses root probes when screen is off",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = monitorActive,
                onCheckedChange = onToggleKeepAlive,
                modifier = Modifier.testTag("keep_alive_background_switch")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Start on boot",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Automatically restore monitoring, pinned notification & charge limit after reboot",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = startOnBootEnabled,
                onCheckedChange = onToggleStartOnBoot,
                modifier = Modifier.testTag("start_on_boot_switch")
            )
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Telemetry sampling interval",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            intervals.forEach { (ms, label) ->
                FilterChip(
                    selected = samplingIntervalMs == ms,
                    onClick = { onSelectSamplingInterval(ms) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                        selectedLabelColor = sem.pillAccent
                    ),
                    modifier = Modifier.testTag("system_sampling_$label")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Button(
                onClick = onOpenBatteryOptimizationSettings,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (isIgnoringBatteryOptimizations) sem.surfaceElevated else sem.pillAccent,
                    contentColor = if (isIgnoringBatteryOptimizations) MaterialTheme.colorScheme.onSurface else sem.onPillAccent
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("open_battery_optimization_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.BatterySaver,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = if (isIgnoringBatteryOptimizations) "Unrestricted ✓" else "Set Unrestricted",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (isRootGranted && !isIgnoringBatteryOptimizations) {
                OutlinedButton(
                    onClick = onWhitelistViaRoot,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, sem.emerald.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("whitelist_root_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Terminal,
                        contentDescription = null,
                        tint = sem.emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Root Whitelist",
                        color = sem.emerald,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Unified Status Bar & Lockscreen Notification card (includes pinned/lockscreen toggles,
 * live app-theme-matched preview, refresh cycle, font size slider & presets, and now-row items).
 */
@Composable
fun NativeNotificationCard(
    settings: TelemetrySettings,
    liveSnapshot: BatterySnapshot,
    hasNotificationPermission: Boolean,
    onToggleNativeNotification: (Boolean) -> Unit,
    onToggleLockscreenNotification: (Boolean) -> Unit,
    onSelectNotificationUpdateInterval: (Long) -> Unit,
    onSelectNotificationFontSizeSp: (Int) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleShowElectrical: (Boolean) -> Unit,
    onToggleShowTempVoltage: (Boolean) -> Unit,
    onToggleShowEta: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val enabled = settings.nativeNotificationEnabled
    val display = com.example.service.BatteryMonitorService.formatMetricsDisplay(liveSnapshot, settings)
    val refreshIntervals = listOf(1_000L to "1s", 2_000L to "2s", 5_000L to "5s", 10_000L to "10s", 30_000L to "30s")
    val fontSizeSp = settings.notificationFontSizeSp.coerceIn(10, 20)
    val fontPresets = listOf(11, 13, 15, 18)

    TelemetryCard(
        accentGlow = if (enabled) sem.pillAccent else null,
        modifier = modifier
    ) {
        SectionHeader(
            title = "Status Bar & Lockscreen",
            subtitle = "Live color-matched notification with battery progress bar & stats",
            icon = Icons.Filled.NotificationsActive,
            accentColor = if (enabled) sem.emerald else sem.pillAccent,
            trailing = {
                StatusPillBadge(
                    label = if (enabled) "Pinned" else "Off",
                    color = if (enabled) sem.emerald else sem.mutedText,
                    pulsing = enabled
                )
            }
        )

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Pinned status-bar notification",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Always-expanded notification matching your app colors",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = enabled,
                onCheckedChange = onToggleNativeNotification,
                modifier = Modifier.testTag("native_notification_switch")
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Show on lockscreen",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Display full live battery stats publicly on the lockscreen",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = settings.lockscreenNotificationEnabled,
                onCheckedChange = onToggleLockscreenNotification,
                modifier = Modifier.testTag("lockscreen_notification_switch")
            )
        }

        if (!hasNotificationPermission) {
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRequestNotificationPermission,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.6f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("grant_native_notif_permission_button")
            ) {
                Text("Allow Android Notifications", color = sem.amber)
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Live Colorized Shade & Lockscreen Notification Preview matching active app theme
        val colorizedBg = MaterialTheme.colorScheme.surface
        val previewBolt = if (liveSnapshot.isCharging) "⚡" else ""
        val previewHeader = if (settings.notifShowEta) {
            "VoltScope · ${liveSnapshot.levelPercent}%$previewBolt · ${display.etaText}"
        } else {
            "VoltScope · ${liveSnapshot.levelPercent}%$previewBolt"
        }
        val previewHeadline = display.rowNow
        val previewProgress = (liveSnapshot.levelPercent / 100f).coerceIn(0f, 1f)

        Surface(
            shape = RoundedCornerShape(20.dp),
            color = colorizedBg,
            border = BorderStroke(1.dp, sem.border),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = previewHeader,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = previewHeadline,
                    fontSize = (fontSizeSp + 1).coerceAtMost(21).sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = display.rowRates,
                    fontSize = (fontSizeSp - 0.5f).coerceAtLeast(9.5f).sp,
                    fontFamily = JetBrainsMonoFamily,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                // Dynamic horizontal battery line shifting color with state of charge (crimson -> amber -> emerald)
                val socLineColor = Color(
                    com.example.service.BatteryMonitorService.socColorForLevel(liveSnapshot.levelPercent)
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(sem.surfaceHighest)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(previewProgress)
                            .height(4.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(socLineColor)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NotificationPreviewRow("Unplugged", display.unpluggedTime, display.unpluggedPct, display.unpluggedMah, sem.pillAccent, fontSizeSp)
                    NotificationPreviewRow("Screen on", display.screenOnTime, display.screenOnPct, display.screenOnMah, MaterialTheme.colorScheme.onSurface, fontSizeSp)
                    NotificationPreviewRow("Screen off", display.screenOffTime, display.screenOffPct, display.screenOffMah, sem.violet, fontSizeSp)
                    NotificationPreviewRow("Deep sleep", display.deepSleepTime, display.deepSleepPct, display.deepSleepMah, sem.emerald, fontSizeSp)
                    NotificationPreviewRow("Awake", display.awakeTime, display.awakePct, display.awakeMah, sem.amber, fontSizeSp)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Refresh cycle",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            refreshIntervals.forEach { (ms, label) ->
                FilterChip(
                    selected = settings.notificationUpdateIntervalMs == ms,
                    onClick = { onSelectNotificationUpdateInterval(ms) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                        selectedLabelColor = sem.pillAccent
                    ),
                    modifier = Modifier.testTag("notif_refresh_$label")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Notification text size",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "${fontSizeSp} sp",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = sem.pillAccent
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { onSelectNotificationFontSizeSp((fontSizeSp - 1).coerceIn(10, 20)) },
                modifier = Modifier.testTag("notif_font_size_decrease")
            ) {
                Icon(
                    imageVector = Icons.Filled.Remove,
                    contentDescription = "Decrease notification font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Slider(
                value = fontSizeSp.toFloat(),
                onValueChange = { onSelectNotificationFontSizeSp(it.roundToInt().coerceIn(10, 20)) },
                valueRange = 10f..20f,
                steps = 9,
                colors = SliderDefaults.colors(
                    thumbColor = sem.pillAccent,
                    activeTrackColor = sem.pillAccent
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("notif_font_size_slider")
            )
            IconButton(
                onClick = { onSelectNotificationFontSizeSp((fontSizeSp + 1).coerceIn(10, 20)) },
                modifier = Modifier.testTag("notif_font_size_increase")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Increase notification font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            fontPresets.forEach { spVal ->
                FilterChip(
                    selected = fontSizeSp == spVal,
                    onClick = { onSelectNotificationFontSizeSp(spVal) },
                    label = { Text("${spVal}sp", style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                        selectedLabelColor = sem.pillAccent
                    ),
                    modifier = Modifier.testTag("notif_font_preset_$spVal")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Now row items",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = settings.notifShowElectrical,
                onClick = { onToggleShowElectrical(!settings.notifShowElectrical) },
                label = { Text("mA / W", style = MaterialTheme.typography.labelMedium) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                    selectedLabelColor = sem.pillAccent
                ),
                modifier = Modifier.testTag("notif_toggle_electrical")
            )
            FilterChip(
                selected = settings.notifShowTempVoltage,
                onClick = { onToggleShowTempVoltage(!settings.notifShowTempVoltage) },
                label = { Text("Temp °C", style = MaterialTheme.typography.labelMedium) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                    selectedLabelColor = sem.pillAccent
                ),
                modifier = Modifier.testTag("notif_toggle_temp_voltage")
            )
            FilterChip(
                selected = settings.notifShowEta,
                onClick = { onToggleShowEta(!settings.notifShowEta) },
                label = { Text("Time left", style = MaterialTheme.typography.labelMedium) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                    selectedLabelColor = sem.pillAccent
                ),
                modifier = Modifier.testTag("notif_toggle_eta")
            )
        }
    }
}

@Composable
private fun NotificationPreviewRow(
    label: String,
    timeText: String,
    pctText: String,
    mahText: String,
    accent: androidx.compose.ui.graphics.Color,
    fontSizeSp: Int
) {
    val size = fontSizeSp.coerceIn(10, 16).sp
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            fontSize = size,
            fontWeight = FontWeight.Medium,
            color = accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1.18f)
        )
        Text(
            text = timeText,
            fontSize = size,
            fontFamily = JetBrainsMonoFamily,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.weight(0.98f)
        )
        Text(
            text = pctText,
            fontSize = size,
            fontFamily = JetBrainsMonoFamily,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            modifier = Modifier.weight(0.80f)
        )
        Text(
            text = mahText,
            fontSize = size,
            fontFamily = JetBrainsMonoFamily,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            maxLines = 1,
            modifier = Modifier.weight(1.04f)
        )
    }
}

@Composable
fun BatteryAlertsSettingsCard(
    alertsEnabled: Boolean,
    onOpenAlerts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "Battery Alerts",
            subtitle = "Thermal limit, high drain spike, and charge target alerts",
            icon = Icons.Filled.Warning,
            accentColor = if (alertsEnabled) sem.amber else sem.mutedText,
            trailing = {
                OutlinedButton(
                    onClick = onOpenAlerts,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, sem.pillAccent.copy(alpha = 0.6f)),
                    modifier = Modifier.testTag("system_manage_alerts_button")
                ) {
                    Text(
                        text = if (alertsEnabled) "Configure" else "Set up",
                        color = sem.pillAccent
                    )
                }
            }
        )
    }
}
