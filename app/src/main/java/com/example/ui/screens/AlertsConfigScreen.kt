package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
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

@Composable
fun AlertsConfigScreen(
    uiState: TelemetryUiState,
    alertHistory: List<TelemetryAlertEvent>,
    hasNotificationPermission: Boolean,
    onRequestNotificationPermission: () -> Unit,
    onClose: () -> Unit,
    onToggleAlertsEnabled: (Boolean) -> Unit,
    onThermalThresholdChange: (Double) -> Unit,
    onHighDrainThresholdChange: (Double) -> Unit,
    onToggleChargeTarget: (Boolean) -> Unit,
    onChargeTargetPercentChange: (Int) -> Unit,
    onClearAlerts: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val settings = uiState.settings
    val snap = uiState.liveSnapshot

    BackHandler { onClose() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Master Switch Card
        item(key = "alerts_header") {
            TelemetryCard(accentGlow = if (settings.alertsEnabled) sem.amber else null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(
                        title = "Battery Alerts",
                        subtitle = "Get notified on heat spikes, fast drain, or charge targets",
                        icon = Icons.Filled.NotificationsActive,
                        accentColor = sem.amber,
                        modifier = Modifier.weight(1f)
                    )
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
                            text = "Works live and while Background Monitoring is on",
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

        // Alert Threshold Rules Card
        item(key = "alerts_thresholds") {
            TelemetryCard {
                // 1. Temperature Alert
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
                                text = "Notify above ${settings.thermalThresholdC.toInt()}°C (now ${FormatUtils.formatTemp(snap.temperatureC)})",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "${settings.thermalThresholdC.toInt()}°C",
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = sem.crimson
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = settings.thermalThresholdC.toFloat(),
                    onValueChange = { onThermalThresholdChange(it.roundToInt().toDouble()) },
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

                // 2. High Drain Alert
                val liveDrainMa = if (!snap.isCharging) abs(snap.currentMa) else 0.0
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
                        Icon(Icons.Filled.ElectricBolt, contentDescription = null, tint = sem.cyan, modifier = Modifier.size(20.dp))
                        Column {
                            Text("High Drain Warning", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = String.format(Locale.US, "Notify above %.0f mA (now %.0f mA)", settings.highDrainThresholdMa, liveDrainMa),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = "${settings.highDrainThresholdMa.toInt()} mA",
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = sem.cyan
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Slider(
                    value = settings.highDrainThresholdMa.toFloat(),
                    onValueChange = { onHighDrainThresholdChange(((it / 50f).roundToInt() * 50).toDouble()) },
                    valueRange = 300f..3500f,
                    enabled = settings.alertsEnabled,
                    colors = SliderDefaults.colors(
                        thumbColor = sem.cyan,
                        activeTrackColor = sem.cyan
                    ),
                    modifier = Modifier.testTag("high_drain_threshold_slider")
                )

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(14.dp))

                // 3. Charge Target Reminder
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
                            Text("Charge Target Reminder", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "Remind me to unplug at ${settings.chargeTargetPercent}%",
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
                        valueRange = 50f..100f,
                        steps = 9,
                        enabled = settings.alertsEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = sem.emerald,
                            activeTrackColor = sem.emerald
                        ),
                        modifier = Modifier.testTag("charge_target_slider")
                    )
                }
            }
        }

        // Triggered Alert History
        item(key = "alerts_history_header") {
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
                        text = "All quiet — no thermal, high-drain, or charge-target alerts have been triggered yet.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            items(items = alertHistory, key = { it.id }) { event ->
                val color = when (event.type) {
                    AlertType.THERMAL -> sem.crimson
                    AlertType.HIGH_DRAIN -> sem.amber
                    AlertType.CHARGE_TARGET -> sem.emerald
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
}
