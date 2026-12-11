package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.TelemetryUiState
import com.example.ui.components.ChargerSpeedTesterCard
import com.example.ui.components.FormatUtils
import com.example.ui.components.ScallopedBadge
import com.example.ui.components.SectionHeader
import com.example.ui.components.SoftAccentPill
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun BatteryHealthScreen(
    uiState: TelemetryUiState,
    onRefreshDiagnostics: () -> Unit,
    onResetChargerPeak: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val snap = uiState.liveSnapshot
    val kernel = uiState.kernelSnapshot

    val designMah = snap.designCapacityMah
    val fullMah = snap.fullChargeCapacityMah
    val healthPct = snap.healthPercent
    val wearMah = if (designMah != null && fullMah != null) (designMah - fullMah).coerceAtLeast(0) else null
    val wearPct = healthPct?.let { (100 - it).coerceAtLeast(0) }

    val (ratingLabel, ratingColor, ratingDesc) = when {
        healthPct == null -> Triple(
            "Estimating",
            sem.cyan,
            "Waiting for enough fuel-gauge capacity data from the battery controller."
        )
        healthPct >= 90 -> Triple(
            "Excellent",
            sem.emerald,
            "Your battery retains nearly its full original factory capacity with minimal chemical wear."
        )
        healthPct >= 80 -> Triple(
            "Good",
            sem.cyan,
            "Normal aging for a lithium-ion cell. Peak voltage and daily runtime remain healthy."
        )
        healthPct >= 70 -> Triple(
            "Fair",
            sem.amber,
            "Noticeable capacity loss compared to factory specs. Shorter screen-on time is expected."
        )
        else -> Triple(
            "Degraded",
            sem.crimson,
            "Significant cell wear detected. Battery replacement is recommended for reliable runtime."
        )
    }

    val storedWh = remember(snap.chargeCounterMah, snap.volts) {
        if (snap.chargeCounterMah > 0.0 && snap.volts > 2.5) {
            (snap.chargeCounterMah / 1000.0) * snap.volts
        } else null
    }

    val batterySysfsNodes = remember(kernel.sysfsNodes) {
        kernel.sysfsNodes.filter {
            it.category.equals("battery", ignoreCase = true) ||
                it.category.equals("bms", ignoreCase = true) ||
                it.category.equals("BAT0", ignoreCase = true)
        }
    }

    val dataSourceLabel = if (snap.fromRootSysfs) {
        "Root Fuel-Gauge Sysfs"
    } else {
        "Android BatteryManager"
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .testTag("battery_health_screen"),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Hero Battery Health Summary Card
        item(key = "health_hero_card") {
            TelemetryCard(accentGlow = ratingColor) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionHeader(
                        title = "Battery Health",
                        subtitle = dataSourceLabel,
                        icon = Icons.Filled.Favorite,
                        accentColor = ratingColor,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onRefreshDiagnostics,
                        modifier = Modifier.testTag("health_refresh_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "Refresh battery health stats",
                            tint = sem.cyan
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    ScallopedBadge(sizeDp = 92.dp) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = JetBrainsMonoFamily
                                    )
                                ) {
                                    append(healthPct?.toString() ?: "--")
                                }
                                withStyle(SpanStyle(fontSize = 13.sp)) {
                                    append("%")
                                }
                            },
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = ratingLabel,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = ratingColor
                            )
                            StatusPillBadge(
                                label = snap.cycleCount?.let { "$it cycles" } ?: "Live read",
                                color = ratingColor
                            )
                        }
                        Text(
                            text = ratingDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Capacity retention bar
                val retentionFrac = ((healthPct ?: 0) / 100f).coerceIn(0.05f, 1f)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Measured full: ${fullMah?.let { "$it mAh" } ?: "N/A"}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Design: ${designMah?.let { "$it mAh" } ?: "N/A"}",
                            style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(10.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(sem.surfaceHighest)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(retentionFrac)
                                .height(10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(ratingColor)
                        )
                    }
                    if (wearMah != null && wearPct != null) {
                        Text(
                            text = "Estimated wear: -$wearMah mAh (-$wearPct% from factory capacity)",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // 1b. Charger & Cable Speed Tester
        item(key = "charger_speed_tester") {
            ChargerSpeedTesterCard(
                snapshot = snap,
                protocol = kernel.chargerProtocol,
                peakWatts = uiState.chargerTestPeakWatts,
                peakAmps = uiState.chargerTestPeakAmps,
                onResetPeak = onResetChargerPeak
            )
        }

        // 2. Detailed Hardware Battery Stats Acquired From Phone
        item(key = "health_detailed_specs") {
            TelemetryCard {
                SectionHeader(
                    title = "Detailed Battery Telemetry",
                    subtitle = "Live hardware metrics read from your device",
                    icon = Icons.Filled.BatteryChargingFull,
                    accentColor = sem.cyan
                )
                Spacer(modifier = Modifier.height(12.dp))

                HealthSpecRow("Android Health Status", snap.healthLabel, ratingColor)
                HealthSpecDivider(sem.border)
                HealthSpecRow("Battery Chemistry", snap.technology, MaterialTheme.colorScheme.onSurface)
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Design Capacity",
                    designMah?.let { "$it mAh" } ?: "Unavailable",
                    MaterialTheme.colorScheme.onSurface
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Measured Full Capacity",
                    fullMah?.let { "$it mAh" } ?: "Unavailable",
                    sem.emerald
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Current Charge Stored",
                    if (snap.chargeCounterMah > 0.0) {
                        val whStr = storedWh?.let { String.format(Locale.US, " (%.2f Wh)", it) }.orEmpty()
                        "${snap.chargeCounterMah.roundToInt()} mAh$whStr"
                    } else "Unavailable",
                    sem.cyan
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Charge Cycle Count",
                    snap.cycleCount?.let { "$it cycles" } ?: "Not exposed by kernel",
                    MaterialTheme.colorScheme.onSurface
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Live Voltage",
                    String.format(Locale.US, "%.3f V (%d mV)", snap.volts, snap.voltageMv),
                    MaterialTheme.colorScheme.onSurface
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Live Current & Power",
                    String.format(
                        Locale.US,
                        "%s%.0f mA · %.2f W",
                        if (snap.currentMa > 0) "+" else "",
                        snap.currentMa,
                        abs(snap.powerWatts)
                    ),
                    if (snap.isCharging) sem.emerald else MaterialTheme.colorScheme.onSurface
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Temperature & Thermal",
                    String.format(Locale.US, "%.1f °C (%s)", snap.temperatureC, snap.thermalStatusLabel),
                    if (snap.temperatureC >= 40.0) sem.crimson else sem.amber
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Power Source & State",
                    "${snap.pluggedSource} · ${snap.statusLabel} (${snap.levelPercent}%)",
                    MaterialTheme.colorScheme.onSurface
                )
                HealthSpecDivider(sem.border)
                HealthSpecRow(
                    "Telemetry Source",
                    dataSourceLabel,
                    if (snap.fromRootSysfs) sem.emerald else sem.cyan
                )
            }
        }

        // 3. What Battery Health Means & How It's Calculated
        item(key = "health_explainer_card") {
            TelemetryCard {
                SectionHeader(
                    title = "What Battery Health Means",
                    subtitle = "How lithium-ion wear is measured on Android",
                    icon = Icons.Filled.Info,
                    accentColor = sem.pillAccent
                )
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Battery health compares how much energy your battery can still hold at a full 100% charge against its original factory design capacity:",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.height(10.dp))

                SoftAccentPill(
                    text = "Health % = (Measured Full mAh ÷ Design mAh) × 100",
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = if (snap.fromRootSysfs) {
                        "Root active: VoltScope reads charge_full and charge_full_design directly from your phone's kernel fuel-gauge controller (/sys/class/power_supply/battery), giving the most accurate hardware wear reading."
                    } else {
                        "Standard mode: VoltScope calculates full capacity from Android's BatteryManager hardware charge counter (CHARGE_COUNTER ÷ level %) against your device's PowerProfile design capacity. Grant root in System for direct fuel-gauge readings."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "Health Rating Guide",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(modifier = Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HealthTierRow("90% – 100%", "Excellent — Near factory capacity", sem.emerald)
                    HealthTierRow("80% – 89%", "Good — Normal everyday chemical aging", sem.cyan)
                    HealthTierRow("70% – 79%", "Fair — Noticeably shorter battery life", sem.amber)
                    HealthTierRow("Below 70%", "Degraded — Consider battery replacement", sem.crimson)
                }
            }
        }

        // 4. Battery Longevity Tips
        item(key = "health_care_tips") {
            TelemetryCard {
                SectionHeader(
                    title = "Preserving Battery Lifespan",
                    subtitle = "Practical habits that slow chemical degradation",
                    icon = Icons.Filled.Shield,
                    accentColor = sem.emerald
                )
                Spacer(modifier = Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HealthTipItem("Avoid sustained heat above 40 °C while charging or gaming — heat accelerates cathode wear fastest.")
                    HealthTipItem("Keeping daily charge levels mostly between 20% and 80% significantly reduces cycle stress.")
                    HealthTipItem("Use VoltScope's Charge Target & Thermal alerts (top-right bell) to get warned before heat or 100% saturation builds up.")
                }
            }
        }

        // 5. Direct Fuel-Gauge Sysfs Readings (when available via Root)
        if (batterySysfsNodes.isNotEmpty()) {
            item(key = "health_fuel_gauge_sysfs") {
                TelemetryCard {
                    SectionHeader(
                        title = "Fuel-Gauge Hardware Registers",
                        subtitle = "${batterySysfsNodes.size} raw battery controller nodes",
                        icon = Icons.Filled.DeveloperBoard,
                        accentColor = sem.violet
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Column {
                        batterySysfsNodes.forEachIndexed { idx, node ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = node.key,
                                    style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                    color = sem.cyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = node.formattedValue,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            if (idx < batterySysfsNodes.lastIndex) {
                                HorizontalDivider(color = sem.border.copy(alpha = 0.35f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthSpecRow(
    label: String,
    value: String,
    valueColor: Color
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HealthSpecDivider(borderColor: Color) {
    HorizontalDivider(color = borderColor.copy(alpha = 0.4f))
}

@Composable
private fun HealthTierRow(
    range: String,
    desc: String,
    accent: Color
) {
    val sem = LocalTelemetryColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = sem.surfaceElevated,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Text(
                text = range,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = accent,
                modifier = Modifier.width(86.dp)
            )
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun HealthTipItem(text: String) {
    val sem = LocalTelemetryColors.current
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .padding(top = 6.dp)
                .size(6.dp)
                .clip(CircleShape)
                .background(sem.emerald)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
    }
}
