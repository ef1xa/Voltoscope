package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Hotel
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.StopCircle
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.TelemetrySettings
import com.example.telemetry.AwakeBlameItem
import com.example.telemetry.BatterySnapshot
import com.example.telemetry.ChargerProtocolInfo
import com.example.telemetry.ChargingControlState
import com.example.telemetry.CycleDrainSummary
import com.example.telemetry.TelemetryInsights
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs

/**
 * 1. Root Charging Limit & Bypass Control Card
 */
@Composable
fun RootChargingControlCard(
    settings: TelemetrySettings,
    controlState: ChargingControlState,
    isRootGranted: Boolean,
    onToggleRootChargeLimit: (Boolean) -> Unit,
    onSelectLimitPercent: (Int) -> Unit,
    onToggleThermalPause: (Boolean) -> Unit,
    onSelectThermalPauseTemp: (Double) -> Unit,
    onToggleManualPause: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val accent = when {
        controlState.isChargingPaused -> sem.amber
        settings.rootChargeLimitEnabled -> sem.emerald
        else -> sem.cyan
    }

    TelemetryCard(accentGlow = if (controlState.isChargingPaused || settings.rootChargeLimitEnabled) accent else null, modifier = modifier) {
        SectionHeader(
            title = "Root Charging Control",
            subtitle = when {
                !isRootGranted -> "Requires root (KernelSU / Magisk)"
                controlState.isSupported -> controlState.activeNodeLabel
                else -> "Probing kernel charging switch…"
            },
            icon = Icons.Filled.BatteryChargingFull,
            accentColor = accent,
            trailing = {
                StatusPillBadge(
                    label = when {
                        controlState.isChargingPaused && controlState.isBypassNode -> "Bypass"
                        controlState.isChargingPaused -> "Paused"
                        settings.rootChargeLimitEnabled -> "Cap ${settings.rootChargeLimitPercent}%"
                        else -> "Off"
                    },
                    color = accent,
                    pulsing = controlState.isChargingPaused
                )
            }
        )

        if (controlState.isChargingPaused && controlState.pauseReason.isNotBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = sem.amber.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = controlState.pauseReason,
                    style = MaterialTheme.typography.labelMedium,
                    color = sem.amber,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Auto charge limit",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Stop charging at target % (resumes 5% below)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = settings.rootChargeLimitEnabled,
                onCheckedChange = onToggleRootChargeLimit,
                enabled = isRootGranted,
                modifier = Modifier.testTag("root_charge_limit_switch")
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(70, 75, 80, 85, 90).forEach { pct ->
                FilterChip(
                    selected = settings.rootChargeLimitPercent == pct,
                    onClick = { onSelectLimitPercent(pct) },
                    enabled = isRootGranted,
                    label = {
                        Text(
                            text = "$pct%",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.emerald.copy(alpha = 0.18f),
                        selectedLabelColor = sem.emerald
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("charge_limit_pct_$pct")
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Thermal auto-pause",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "Pause charging above ${settings.rootThermalPauseTempC.toInt()}°C to prevent wear",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = settings.rootThermalChargePauseEnabled,
                onCheckedChange = onToggleThermalPause,
                enabled = isRootGranted,
                modifier = Modifier.testTag("root_thermal_pause_switch")
            )
        }

        Spacer(modifier = Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(38.0, 40.0, 42.0, 45.0).forEach { tempC ->
                FilterChip(
                    selected = settings.rootThermalPauseTempC.toInt() == tempC.toInt(),
                    onClick = { onSelectThermalPauseTemp(tempC) },
                    enabled = isRootGranted && settings.rootThermalChargePauseEnabled,
                    label = {
                        Text(
                            text = "${tempC.toInt()}°C",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily)
                        )
                    },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.amber.copy(alpha = 0.18f),
                        selectedLabelColor = sem.amber
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("thermal_pause_temp_${tempC.toInt()}")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        val pauseActive = settings.manualChargePause || controlState.isChargingPaused
        Button(
            onClick = onToggleManualPause,
            enabled = isRootGranted,
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = if (pauseActive) sem.emerald else sem.amber,
                contentColor = MaterialTheme.colorScheme.background
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("manual_charge_bypass_button")
        ) {
            Icon(
                imageVector = if (pauseActive) Icons.Filled.PlayCircle else Icons.Filled.PauseCircle,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = when {
                    pauseActive -> "Resume Charging Now"
                    controlState.isBypassNode -> "Enable Charging Bypass Now"
                    else -> "Pause Charging Now"
                }
            )
        }
    }
}

/**
 * 2. Charger & Cable Speed Tester Card
 */
@Composable
fun ChargerSpeedTesterCard(
    snapshot: BatterySnapshot,
    protocol: ChargerProtocolInfo,
    peakWatts: Double,
    peakAmps: Double,
    onResetPeak: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val isPlugged = snapshot.isCharging || snapshot.pluggedSource != "Battery"
    val liveWatts = if (isPlugged) abs(snapshot.powerWatts) else 0.0
    val liveAmps = if (isPlugged) abs(snapshot.amps) else 0.0
    val effectivePeakW = maxOf(peakWatts, snapshot.sessionPeakWatts, liveWatts)
    val effectivePeakA = maxOf(peakAmps, snapshot.sessionPeakAmps, liveAmps)
    val speedRating = if (isPlugged) {
        TelemetryInsights.rateChargerSpeed(effectivePeakW, protocol.negotiatedMaxWatts)
    } else {
        "Unplugged"
    }
    val accent = when {
        !isPlugged -> sem.mutedText
        protocol.isFastCharging || effectivePeakW >= 18.0 -> sem.emerald
        effectivePeakW >= 8.0 -> sem.cyan
        else -> sem.amber
    }

    TelemetryCard(accentGlow = if (isPlugged) accent else null, modifier = modifier) {
        SectionHeader(
            title = "Charger & Cable Tester",
            subtitle = if (isPlugged) protocol.protocolName else "Plug in a charger to measure protocol & speed",
            icon = Icons.Filled.Bolt,
            accentColor = accent,
            trailing = {
                StatusPillBadge(
                    label = speedRating,
                    color = accent,
                    pulsing = isPlugged && liveWatts > 1.0
                )
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(sem.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SpeedStatCol(
                label = "Live Power",
                value = String.format(Locale.US, "%.2f W", liveWatts),
                sub = String.format(Locale.US, "%.2f A", liveAmps),
                color = if (isPlugged) sem.emerald else sem.mutedText,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Session Peak",
                value = String.format(Locale.US, "%.2f W", effectivePeakW),
                sub = String.format(Locale.US, "%.2f A", effectivePeakA),
                color = sem.cyan,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Negotiated",
                value = if (protocol.negotiatedMaxWatts > 0.0) {
                    String.format(Locale.US, "%.0f W", protocol.negotiatedMaxWatts)
                } else "--",
                sub = if (protocol.negotiatedMaxVoltageMv > 0) {
                    String.format(Locale.US, "%.1f V", protocol.negotiatedMaxVoltageMv / 1000.0)
                } else snapshot.pluggedSource,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }

        if (isPlugged) {
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = TelemetryInsights.formatNegotiatedSpec(protocol),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (protocol.usbTypeRaw.isNotBlank() || protocol.chargeTypeLabel.isNotBlank()) {
                        val rawMeta = listOf(protocol.usbTypeRaw, protocol.chargeTypeLabel)
                            .filter { it.isNotBlank() }
                            .joinToString(" · ")
                        Text(
                            text = "Controller: $rawMeta",
                            style = MaterialTheme.typography.labelSmall,
                            color = sem.mutedText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                OutlinedButton(
                    onClick = onResetPeak,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("reset_charger_peak_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.RestartAlt,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Reset Peak", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun SpeedStatCol(
    label: String,
    value: String,
    sub: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Bold
            ),
            color = color
        )
        Text(
            text = sub,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * 3. 7-Cycle Charging & Screen-Off Drain Summary Card
 */
@Composable
fun SevenCycleDrainSummaryCard(
    summary: CycleDrainSummary,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val statusColor = when {
        summary.dischargeCycleCount == 0 -> sem.mutedText
        summary.statusLabel.contains("High", ignoreCase = true) -> sem.crimson
        summary.statusLabel.contains("Moderate", ignoreCase = true) -> sem.amber
        else -> sem.emerald
    }

    TelemetryCard(modifier = modifier.testTag("seven_cycle_summary_card")) {
        SectionHeader(
            title = "7-Cycle Drain Summary",
            subtitle = if (summary.dischargeCycleCount > 0 || summary.chargeCycleCount > 0) {
                "${summary.dischargeCycleCount} discharge · ${summary.chargeCycleCount} charge cycles"
            } else {
                "Auto-tracks averages after charge/discharge cycles"
            },
            icon = Icons.Filled.Speed,
            accentColor = statusColor,
            trailing = {
                StatusPillBadge(label = summary.statusLabel, color = statusColor)
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(sem.surfaceElevated)
                .padding(horizontal = 10.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SpeedStatCol(
                label = "Active / hr",
                value = if (summary.dischargeCycleCount > 0) {
                    String.format(Locale.US, "%.1f%%", summary.avgActiveDrainPercentPerHr)
                } else "--",
                sub = "Screen on",
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Idle / hr",
                value = if (summary.dischargeCycleCount > 0) {
                    String.format(Locale.US, "%.1f%%", summary.avgIdleDrainPercentPerHr)
                } else "--",
                sub = "Screen off",
                color = statusColor,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Deep Sleep",
                value = if (summary.totalScreenOffMs > 0L) {
                    String.format(Locale.US, "%.0f%%", summary.avgDeepSleepRatioPercent)
                } else "--",
                sub = "of off time",
                color = sem.emerald,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Avg Charge",
                value = if (summary.chargeCycleCount > 0) {
                    String.format(Locale.US, "%.0f%%/h", summary.avgChargeRatePercentPerHr)
                } else "--",
                sub = if (summary.avgPeakChargeWatts > 0.0) {
                    String.format(Locale.US, "%.1f W pk", summary.avgPeakChargeWatts)
                } else "Peak W",
                color = sem.cyan,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/**
 * 4. Deep Sleep & Awake Blame Breakdown Card (with root Force-Stop & Restrict BG controls)
 */
@Composable
fun AwakeBlameBreakdownCard(
    snapshot: BatterySnapshot,
    blameItems: List<AwakeBlameItem>,
    isRootGranted: Boolean,
    onForceStopApp: (packageName: String, appLabel: String) -> Unit,
    onRestrictAppBg: (packageName: String, appLabel: String) -> Unit,
    onOpenAppSettings: (packageName: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val deepSleepPct = if (snapshot.screenOffTimeMs > 0L) {
        (snapshot.deepSleepMs.toDouble() / snapshot.screenOffTimeMs.toDouble() * 100.0).coerceIn(0.0, 100.0)
    } else 0.0
    val awakeHeavy = snapshot.screenOffTimeMs > 300_000L && deepSleepPct < 75.0
    val accent = if (awakeHeavy) sem.crimson else sem.emerald

    TelemetryCard(accentGlow = if (awakeHeavy) sem.crimson else null, modifier = modifier.testTag("awake_blame_card")) {
        SectionHeader(
            title = "Deep Sleep & Awake Blame",
            subtitle = "Top culprits keeping CPU awake while screen is off",
            icon = Icons.Filled.Hotel,
            accentColor = accent,
            trailing = {
                StatusPillBadge(
                    label = String.format(Locale.US, "%.0f%% Sleep", deepSleepPct),
                    color = accent
                )
            }
        )

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(sem.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SpeedStatCol(
                label = "Screen Off",
                value = FormatUtils.formatDuration(snapshot.screenOffTimeMs),
                sub = String.format(Locale.US, "%.1f%%", snapshot.screenOffUsedPercent),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Deep Sleep",
                value = FormatUtils.formatDuration(snapshot.deepSleepMs),
                sub = String.format(Locale.US, "%.0f%%", deepSleepPct),
                color = sem.emerald,
                modifier = Modifier.weight(1f)
            )
            SpeedStatCol(
                label = "Awake Off",
                value = FormatUtils.formatDuration(snapshot.awakeScreenOffMs),
                sub = String.format(Locale.US, "%.0f mAh", snapshot.awakeScreenOffUsedMah),
                color = if (awakeHeavy) sem.crimson else sem.amber,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (blameItems.isEmpty()) {
            Text(
                text = if (isRootGranted) {
                    "No significant screen-off awake culprits detected since last unplug."
                } else {
                    "Grant root access in System to inspect kernel wakeup sources and per-app wakelock blame."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                blameItems.forEach { item ->
                    val badgeColor = when {
                        item.isActiveNow -> sem.crimson
                        item.category == "Kernel" -> sem.violet
                        else -> sem.amber
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(sem.surfaceElevated.copy(alpha = 0.72f))
                            .padding(12.dp)
                    ) {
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
                                if (item.packageName != null) {
                                    AppMonogramAvatar(
                                        appName = item.title,
                                        packageName = item.packageName,
                                        modifier = Modifier.size(34.dp)
                                    )
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(34.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(sem.violet.copy(alpha = 0.18f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.ElectricBolt,
                                            contentDescription = null,
                                            tint = sem.violet,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.detail,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = FormatUtils.formatDuration(item.durationMs),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = badgeColor
                                )
                                Text(
                                    text = if (item.isActiveNow) "ACTIVE" else item.category,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeColor
                                )
                            }
                        }

                        if (item.packageName != null && item.canControlViaRoot) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isRootGranted) {
                                    OutlinedButton(
                                        onClick = { onForceStopApp(item.packageName, item.title) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sem.crimson.copy(alpha = 0.55f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("blame_force_stop_${item.packageName}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.StopCircle,
                                            contentDescription = null,
                                            tint = sem.crimson,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Force Stop", style = MaterialTheme.typography.labelSmall, color = sem.crimson)
                                    }
                                    OutlinedButton(
                                        onClick = { onRestrictAppBg(item.packageName, item.title) },
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.55f)),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("blame_restrict_${item.packageName}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Block,
                                            contentDescription = null,
                                            tint = sem.amber,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Spacer(modifier = Modifier.width(5.dp))
                                        Text("Restrict BG", style = MaterialTheme.typography.labelSmall, color = sem.amber)
                                    }
                                } else {
                                    OutlinedButton(
                                        onClick = { onOpenAppSettings(item.packageName) },
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Open App Info", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
