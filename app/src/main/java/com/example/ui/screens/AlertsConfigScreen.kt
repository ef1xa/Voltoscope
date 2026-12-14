package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PowerOff
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.VolumeUp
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AlertFeedbackMode
import com.example.telemetry.AlertType
import com.example.telemetry.TelemetryAlertEvent
import com.example.ui.TelemetryUiState
import com.example.ui.components.FormatUtils
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertsConfigScreen(
    uiState: TelemetryUiState,
    alertHistory: List<TelemetryAlertEvent>,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onClose: () -> Unit,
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
    modifier: Modifier = Modifier
) {
    BackHandler { onClose() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        batteryAlertsSettingsItems(
            uiState = uiState,
            alertHistory = alertHistory,
            hasNotificationPermission = hasNotificationPermission,
            onRequestNotificationPermission = onRequestNotificationPermission,
            onClose = onClose,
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
}

@OptIn(ExperimentalLayoutApi::class)
fun LazyListScope.batteryAlertsSettingsItems(
    uiState: TelemetryUiState,
    alertHistory: List<TelemetryAlertEvent>,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onClose: (() -> Unit)? = null,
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
    onClearAlerts: () -> Unit
) {
    val settings = uiState.settings
    val snap = uiState.liveSnapshot

    // 1. Master Switch Card
    item(key = "alerts_header") {
        val sem = LocalTelemetryColors.current
        TelemetryCard(accentGlow = if (settings.alertsEnabled) sem.amber else null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionHeader(
                    title = "Battery Alerts",
                    subtitle = "Smart charge milestones, unplug warnings, heat & drain alerts",
                    icon = Icons.Filled.NotificationsActive,
                    accentColor = sem.amber,
                    modifier = Modifier.weight(1f)
                )
                if (onClose != null) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("close_alerts_panel_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Monitor battery alerts",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Works live and even while screen is off when BG Monitor is active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.alertsEnabled,
                        onCheckedChange = onToggleAlertsEnabled,
                        modifier = Modifier.testTag("alerts_master_switch")
                    )
                }

                if (!hasNotificationPermission) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = onRequestNotificationPermission,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = sem.amber,
                            contentColor = MaterialTheme.colorScheme.background
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("grant_alert_notifications_button")
                    ) {
                        Text("Allow Notifications")
                    }
                }
            }
        }

        // 2. Smart Battery Milestones & Unplug Alerts Card
        item(key = "alerts_milestones") {
            val sem = LocalTelemetryColors.current
            val activeMilestonesCount = listOf(
                settings.chargeTargetEnabled,
                settings.fullChargeAlertEnabled,
                settings.lowBatteryAlertEnabled,
                settings.unplugAlertEnabled
            ).count { it }

            TelemetryCard(accentGlow = if (settings.alertsEnabled && activeMilestonesCount > 0) sem.emerald else null) {
                SectionHeader(
                    title = "Smart Milestones & Unplug",
                    subtitle = "Gentle chimes & distinct haptic pulses at key charge levels",
                    icon = Icons.Filled.BatteryChargingFull,
                    accentColor = sem.emerald,
                    trailing = {
                        StatusPillBadge(
                            label = "$activeMilestonesCount active",
                            color = if (activeMilestonesCount > 0 && settings.alertsEnabled) sem.emerald else sem.mutedText
                        )
                    }
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Charge Target Unplug Reminder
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
                        Icon(Icons.Filled.BatteryChargingFull, contentDescription = null, tint = sem.emerald, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Target Unplug Milestone", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Chime & vibrate when charge reaches ${settings.chargeTargetPercent}%",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = settings.chargeTargetEnabled,
                        onCheckedChange = onToggleChargeTarget,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("charge_target_switch")
                    )
                }
                if (settings.chargeTargetEnabled) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Slider(
                        value = settings.chargeTargetPercent.toFloat(),
                        onValueChange = { onChargeTargetPercentChange(it.roundToInt()) },
                        valueRange = 50f..95f,
                        steps = 8,
                        enabled = settings.alertsEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = sem.emerald,
                            activeTrackColor = sem.emerald
                        ),
                        modifier = Modifier.testTag("charge_target_slider")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(12.dp))

                // 100% Full Charge Milestone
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
                        Icon(Icons.Filled.BatteryFull, contentDescription = null, tint = sem.emerald, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Full Charge (100%)", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Notify once battery hits 100% full",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = settings.fullChargeAlertEnabled,
                        onCheckedChange = onToggleFullChargeAlert,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("full_charge_alert_switch")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(12.dp))

                // Low Battery Milestone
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
                        Icon(Icons.Filled.BatteryAlert, contentDescription = null, tint = sem.crimson, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Low Battery Milestone", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Warn when discharging drops to ${settings.lowBatteryThresholdPercent}% (now ${snap.levelPercent}%)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = settings.lowBatteryAlertEnabled,
                        onCheckedChange = onToggleLowBatteryAlert,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("low_battery_alert_switch")
                    )
                }
                if (settings.lowBatteryAlertEnabled) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Slider(
                        value = settings.lowBatteryThresholdPercent.toFloat(),
                        onValueChange = { onLowBatteryThresholdChange(it.roundToInt()) },
                        valueRange = 5f..35f,
                        steps = 5,
                        enabled = settings.alertsEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = sem.crimson,
                            activeTrackColor = sem.crimson
                        ),
                        modifier = Modifier.testTag("low_battery_threshold_slider")
                    )
                }

                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(12.dp))

                // Charger Unplugged Alert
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
                        Icon(Icons.Filled.PowerOff, contentDescription = null, tint = sem.amber, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Charger Unplug Alert", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Detect loose cables or unexpected power loss while charging",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Switch(
                        checked = settings.unplugAlertEnabled,
                        onCheckedChange = onToggleUnplugAlert,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("unplug_alert_switch")
                    )
                }

                if (settings.unplugAlertEnabled) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Only if unplugged early",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val targetRef = when {
                                settings.chargeTargetEnabled -> "${settings.chargeTargetPercent}% target"
                                settings.rootChargeLimitEnabled -> "${settings.rootChargeLimitPercent}% charge limit"
                                else -> "95%"
                            }
                            Text(
                                text = "Skip alert when unplugging at or above $targetRef",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Switch(
                            checked = settings.unplugAlertOnlyBelowTarget,
                            onCheckedChange = onToggleUnplugOnlyBelowTarget,
                            enabled = settings.alertsEnabled,
                            modifier = Modifier.testTag("unplug_only_early_switch")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(12.dp))

                // Feedback Mode Selector (Chime + Vibrate)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = sem.pillAccent, modifier = Modifier.size(18.dp))
                    Text(
                        text = "Alert Chime & Vibration",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AlertFeedbackMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.alertFeedbackMode == mode,
                            onClick = { onSelectAlertFeedbackMode(mode) },
                            enabled = settings.alertsEnabled,
                            label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = sem.pillAccent.copy(alpha = 0.20f),
                                selectedLabelColor = sem.pillAccent
                            ),
                            modifier = Modifier.testTag("alert_feedback_${mode.name.lowercase(Locale.US)}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Respect Do Not Disturb & Silent",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Mute chimes and haptics when DND or silent mode is active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Switch(
                        checked = settings.respectQuietDnd,
                        onCheckedChange = onToggleRespectQuietDnd,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("respect_quiet_dnd_switch")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onTestMilestoneAlert,
                    enabled = settings.alertsEnabled,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, sem.emerald.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("test_milestone_alert_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.NotificationsActive,
                        contentDescription = null,
                        tint = sem.emerald,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Chime & Vibration", color = sem.emerald)
                }
            }
        }

        // 3. Safety Threshold Rules Card (Heat + Drain)
        item(key = "alerts_thresholds") {
            val sem = LocalTelemetryColors.current
            var thermalSliderValue by remember(settings.thermalThresholdC) {
                mutableFloatStateOf(settings.thermalThresholdC.toFloat())
            }
            var highDrainSliderValue by remember(settings.highDrainThresholdMa) {
                mutableFloatStateOf(settings.highDrainThresholdMa.toFloat())
            }

            TelemetryCard {
                // Temperature Alert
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
                        Icon(Icons.Filled.Thermostat, contentDescription = null, tint = sem.crimson, modifier = Modifier.size(20.dp))
                        Column {
                            Text("Temperature Warning", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Notify above ${thermalSliderValue.roundToInt()}°C (now ${FormatUtils.formatTemp(snap.temperatureC)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "${thermalSliderValue.roundToInt()}°C",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = sem.crimson
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = thermalSliderValue,
                    onValueChange = { thermalSliderValue = it.roundToInt().toFloat() },
                    onValueChangeFinished = { onThermalThresholdChange(thermalSliderValue.roundToInt().toDouble()) },
                    valueRange = 34f..55f,
                    steps = 20,
                    enabled = settings.alertsEnabled,
                    colors = SliderDefaults.colors(
                        thumbColor = sem.crimson,
                        activeTrackColor = sem.crimson
                    ),
                    modifier = Modifier.testTag("thermal_threshold_slider")
                )

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(14.dp))

                // High Drain Alert (auto-scaled to detected chipset peak power draw)
                val chipsetSpec = uiState.chipsetPowerSpec
                val maxDrainMaLimit = maxOf(
                    chipsetSpec.maxDrainMa,
                    settings.highDrainThresholdMa.roundToInt()
                ).coerceIn(2500, 8000)
                val liveDrainMa = if (!snap.isCharging) abs(snap.currentMa) else 0.0
                val snappedDrainMa = ((highDrainSliderValue / 50f).roundToInt() * 50).coerceIn(300, maxDrainMaLimit)
                val refVolts = snap.volts.takeIf { it in 2.8..10.5 } ?: if (chipsetSpec.isDualCell) 7.7 else 3.85
                val thresholdWatts = (snappedDrainMa / 1000.0) * refVolts
                val isAtChipsetMax = abs(snappedDrainMa - chipsetSpec.maxDrainMa) <= 50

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
                        Icon(
                            Icons.Filled.ElectricBolt,
                            contentDescription = null,
                            tint = if (settings.highDrainAlertEnabled) sem.cyan else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text("High Drain Warning", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (settings.highDrainAlertEnabled) {
                                    String.format(
                                        Locale.US,
                                        "Notify above %d mA (~%.1f W) • now %.0f mA",
                                        snappedDrainMa,
                                        thresholdWatts,
                                        liveDrainMa
                                    )
                                } else {
                                    "Off — high discharge draw notifications muted"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = settings.highDrainAlertEnabled,
                        onCheckedChange = onToggleHighDrainAlert,
                        enabled = settings.alertsEnabled,
                        modifier = Modifier.testTag("high_drain_alert_switch")
                    )
                }
                if (settings.highDrainAlertEnabled) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Trigger threshold",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$snappedDrainMa mA",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = sem.cyan
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Slider(
                        value = highDrainSliderValue.coerceIn(300f, maxDrainMaLimit.toFloat()),
                        onValueChange = {
                            highDrainSliderValue = (((it / 50f).roundToInt() * 50).coerceIn(300, maxDrainMaLimit)).toFloat()
                        },
                        onValueChangeFinished = {
                            val finalMa = (((highDrainSliderValue / 50f).roundToInt() * 50).coerceIn(300, maxDrainMaLimit)).toDouble()
                            onHighDrainThresholdChange(finalMa)
                        },
                        valueRange = 300f..maxDrainMaLimit.toFloat(),
                        enabled = settings.alertsEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = sem.cyan,
                            activeTrackColor = sem.cyan
                        ),
                        modifier = Modifier.testTag("high_drain_threshold_slider")
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s max ~%.0f W (%d mA)",
                                chipsetSpec.chipsetLabel,
                                chipsetSpec.maxPowerWatts,
                                chipsetSpec.maxDrainMa
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        FilterChip(
                            selected = isAtChipsetMax,
                            onClick = {
                                val targetMa = chipsetSpec.maxDrainMa.toFloat()
                                highDrainSliderValue = targetMa
                                onHighDrainThresholdChange(targetMa.toDouble())
                            },
                            enabled = settings.alertsEnabled,
                            label = {
                                Text(
                                    text = if (isAtChipsetMax) "Chipset Max" else "Set Chipset Max",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = sem.cyan.copy(alpha = 0.20f),
                                selectedLabelColor = sem.cyan
                            ),
                            modifier = Modifier.testTag("set_chipset_max_drain_button")
                        )
                    }
                }
            }
        }

        // 4. Triggered Alert History
        item(key = "alerts_history_header") {
            val sem = LocalTelemetryColors.current
            SectionHeader(
                title = "Recent Alerts",
                subtitle = "${alertHistory.size} recorded events",
                icon = Icons.Filled.Warning,
                accentColor = sem.amber,
                trailing = {
                    if (alertHistory.isNotEmpty()) {
                        IconButton(
                            onClick = onClearAlerts,
                            modifier = Modifier.testTag("clear_alerts_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.DeleteSweep,
                                contentDescription = "Clear alert log",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            )
        }

        if (alertHistory.isEmpty()) {
            item(key = "alerts_empty") {
                TelemetryCard {
                    Text(
                        text = "All quiet — no battery milestones, unplug events, or safety alerts have fired yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(items = alertHistory, key = { it.id }) { event ->
                val sem = LocalTelemetryColors.current
                val color = when (event.type) {
                    AlertType.THERMAL -> sem.crimson
                    AlertType.HIGH_DRAIN -> sem.amber
                    AlertType.CHARGE_TARGET -> sem.emerald
                    AlertType.FULL_CHARGE -> sem.emerald
                    AlertType.LOW_BATTERY -> sem.crimson
                    AlertType.CHARGER_UNPLUGGED -> sem.amber
                }
                TelemetryCard(accentGlow = color) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        StatusPillBadge(event.type.label, color, pulsing = event.isCritical)
                        Text(
                            text = FormatUtils.formatTimeSec(event.timestampMs),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = event.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = event.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
}
