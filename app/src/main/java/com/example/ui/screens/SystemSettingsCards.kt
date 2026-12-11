package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.BatterySaver
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TelemetrySettings
import com.example.telemetry.BatterySnapshot
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors


@Composable
fun BackgroundProtectionCard(
    keepAliveEnabled: Boolean,
    isServiceRunning: Boolean,
    isIgnoringBatteryOptimizations: Boolean,
    isRootGranted: Boolean,
    onToggleKeepAlive: (Boolean) -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    onWhitelistViaRoot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val protectionActive = keepAliveEnabled || isServiceRunning
    val badgeColor = if (isIgnoringBatteryOptimizations) sem.emerald else sem.amber

    TelemetryCard(
        accentGlow = if (protectionActive && isIgnoringBatteryOptimizations) sem.emerald else null,
        modifier = modifier
    ) {
        SectionHeader(
            title = "Background Protection",
            subtitle = if (isIgnoringBatteryOptimizations) {
                "Android allows unrestricted background monitoring"
            } else {
                "Keep VoltScope running without Android killing it"
            },
            icon = Icons.Filled.Shield,
            accentColor = badgeColor,
            trailing = {
                StatusPillBadge(
                    label = if (isIgnoringBatteryOptimizations) "Unrestricted" else "Optimized",
                    color = badgeColor,
                    pulsing = protectionActive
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
                    text = "Keep app alive in background",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Runs a persistent foreground service so Android does not suspend live battery logging",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
            Switch(
                checked = protectionActive,
                onCheckedChange = onToggleKeepAlive,
                modifier = Modifier.testTag("keep_alive_background_switch")
            )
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
                    text = if (isIgnoringBatteryOptimizations) "Battery Settings" else "Set Unrestricted",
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

@Composable
fun NativeNotificationCard(
    settings: TelemetrySettings,
    liveSnapshot: BatterySnapshot,
    hasNotificationPermission: Boolean,
    onToggleNativeNotification: (Boolean) -> Unit,
    onToggleLockscreenNotification: (Boolean) -> Unit,
    onSelectNotificationUpdateInterval: (Long) -> Unit,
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

    TelemetryCard(
        accentGlow = if (enabled) sem.pillAccent else null,
        modifier = modifier
    ) {
        SectionHeader(
            title = "Status Bar & Lockscreen",
            subtitle = "Pinned notification with 6-row live battery breakdown",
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
                    text = "Shows color-coded SoC battery badge on the left and stays pinned after Clear All",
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
                    text = "Display full live battery stats publicly on the Android lockscreen",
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

        // Live 6-row Lockscreen & Shade Notification Preview
        val socColor = androidx.compose.ui.graphics.Color(
            com.example.service.BatteryMonitorService.socColorForLevel(liveSnapshot.levelPercent)
        )
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = sem.surfaceElevated,
            border = BorderStroke(1.dp, socColor.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Mini SoC battery badge matching left notification icon
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = socColor.copy(alpha = 0.14f),
                        border = BorderStroke(1.dp, socColor.copy(alpha = 0.7f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(10.dp)
                                    .height(20.dp)
                                    .clip(RoundedCornerShape(2.5.dp))
                                    .border(1.5.dp, socColor, RoundedCornerShape(2.5.dp))
                                    .padding(1.5.dp),
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                val fillFraction = (liveSnapshot.levelPercent / 100f).coerceIn(0.05f, 1f)
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height((16f * fillFraction).dp)
                                        .clip(RoundedCornerShape(1.dp))
                                        .background(socColor)
                                )
                            }
                            Text(
                                text = "${liveSnapshot.levelPercent}%",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = socColor
                            )
                        }
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = display.rowNow,
                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = display.rowRates,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HorizontalDivider(color = sem.border.copy(alpha = 0.5f))

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    NotificationPreviewRow("Unplugged", display.unpluggedTime, display.unpluggedPct, display.unpluggedMah, sem.cyan)
                    NotificationPreviewRow("Screen on", display.screenOnTime, display.screenOnPct, display.screenOnMah, MaterialTheme.colorScheme.onSurface)
                    NotificationPreviewRow("Screen off", display.screenOffTime, display.screenOffPct, display.screenOffMah, sem.violet)
                    NotificationPreviewRow("Deep sleep", display.deepSleepTime, display.deepSleepPct, display.deepSleepMah, sem.emerald)
                    NotificationPreviewRow("Awake", display.awakeTime, display.awakePct, display.awakeMah, sem.amber)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Notification refresh cycle",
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

        Spacer(modifier = Modifier.height(10.dp))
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
    accent: androidx.compose.ui.graphics.Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = accent,
            modifier = Modifier.weight(1.1f)
        )
        Text(
            text = timeText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = pctText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(0.7f)
        )
        Text(
            text = mahText,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.95f)
        )
    }
}

@Composable
fun SamplingAndAlertsCard(
    samplingIntervalMs: Long,
    alertsEnabled: Boolean,
    onSelectSamplingInterval: (Long) -> Unit,
    onOpenAlerts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val intervals = listOf(1000L to "1s", 2000L to "2s", 5000L to "5s", 10_000L to "10s")

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "Sampling & Alerts",
            subtitle = "Uses a persistent root shell & pauses root probes when screen is off",
            icon = Icons.Filled.Speed,
            accentColor = sem.cyan
        )

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Sampling interval",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))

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
                        selectedContainerColor = sem.cyan.copy(alpha = 0.18f),
                        selectedLabelColor = sem.cyan
                    ),
                    modifier = Modifier.testTag("system_sampling_$label")
                )
            }
        }

        Spacer(modifier = Modifier.height(14.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Battery alerts",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Thermal limit, high drain spike, and charge target notifications",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(10.dp))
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
    }
}

