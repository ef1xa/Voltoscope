package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import com.example.telemetry.SessionFilterMode
import com.example.telemetry.TelemetryTimeframe
import com.example.ui.TelemetryUiState
import com.example.ui.components.BatteryLevelTimelineChart
import com.example.ui.components.CpuCoreBarsChart
import com.example.ui.components.DualAxisVoltageThermalChart
import com.example.ui.components.FormatUtils
import com.example.ui.components.MetricTile
import com.example.ui.components.OscilloscopeCurrentChart
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs

@Composable
fun ChartsLabScreen(
    uiState: TelemetryUiState,
    historySamples: List<BatterySampleEntity>,
    sessionHistory: List<BatterySessionEntity>,
    onSelectTimeframe: (TelemetryTimeframe) -> Unit,
    onSelectSessionFilter: (SessionFilterMode) -> Unit,
    onDeleteSession: (Long) -> Unit,
    onClearSessionHistory: () -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    var selectedSection by remember { mutableIntStateOf(0) }
    var showWatts by remember { mutableStateOf(true) }

    val peakDrainMa = remember(historySamples) {
        historySamples.minOfOrNull { it.currentMa } ?: 0.0
    }
    val peakChargeMa = remember(historySamples) {
        historySamples.maxOfOrNull { it.currentMa } ?: 0.0
    }
    val avgAbsMa = remember(historySamples) {
        if (historySamples.isEmpty()) 0.0 else historySamples.map { abs(it.currentMa) }.average()
    }
    val maxTempC = remember(historySamples) {
        historySamples.maxOfOrNull { it.temperatureC } ?: uiState.liveSnapshot.temperatureC
    }
    val voltageDeltaMv = remember(historySamples) {
        if (historySamples.size < 2) 0 else historySamples.last().voltageMv - historySamples.first().voltageMv
    }

    val filteredSessions = remember(sessionHistory, uiState.sessionFilterMode) {
        when (uiState.sessionFilterMode) {
            SessionFilterMode.ALL -> sessionHistory
            SessionFilterMode.CHARGING -> sessionHistory.filter { it.isCharging }
            SessionFilterMode.DISCHARGING -> sessionHistory.filter { !it.isCharging }
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Clean Top Switcher: Live Graphs vs Session History
        item(key = "charts_segment_switcher") {
            SegmentedPillBar(
                options = listOf("Live Graphs", "Sessions (${sessionHistory.size})"),
                selectedIndex = selectedSection,
                onSelect = { selectedSection = it },
                testTagPrefix = "charts_segment"
            )
        }

        if (selectedSection == 0) {
            // Timeframe selector strip
            item(key = "timeframe_bar") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TelemetryTimeframe.entries.forEach { tf ->
                            FilterChip(
                                selected = uiState.selectedTimeframe == tf,
                                onClick = { onSelectTimeframe(tf) },
                                label = { Text(tf.label, style = MaterialTheme.typography.labelMedium) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = sem.cyan.copy(alpha = 0.18f),
                                    selectedLabelColor = sem.cyan
                                ),
                                modifier = Modifier.testTag("timeframe_${tf.label.lowercase()}")
                            )
                        }
                    }

                    IconButton(
                        onClick = onClearHistory,
                        modifier = Modifier.testTag("clear_history_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = stringResource(R.string.action_clear_history),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Window statistics strip
            item(key = "window_stats") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricTile(
                        label = "Average Draw",
                        value = String.format(Locale.US, "%.2f A", avgAbsMa / 1000.0),
                        subValue = "Peak ${FormatUtils.formatSignedMa(if (abs(peakDrainMa) > abs(peakChargeMa)) peakDrainMa else peakChargeMa)}",
                        icon = Icons.Filled.ElectricBolt,
                        accentColor = sem.cyan,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Peak Temp",
                        value = FormatUtils.formatTemp(maxTempC),
                        subValue = "Voltage ${if (voltageDeltaMv >= 0) "+" else ""}$voltageDeltaMv mV",
                        icon = Icons.Filled.Thermostat,
                        accentColor = sem.amber,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Chart 1: Power & Current
            item(key = "chart_current_power") {
                TelemetryCard {
                    SectionHeader(
                        title = "Power & Current",
                        subtitle = "${historySamples.size} readings (${uiState.selectedTimeframe.label})",
                        icon = Icons.Filled.ElectricBolt,
                        accentColor = sem.cyan,
                        trailing = {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = sem.cyan.copy(alpha = 0.16f),
                                border = BorderStroke(1.dp, sem.cyan.copy(alpha = 0.5f)),
                                modifier = Modifier
                                    .testTag("charts_toggle_watts")
                                    .clickable { showWatts = !showWatts }
                            ) {
                                Text(
                                    text = if (showWatts) "Watts (W)" else "Current (mA)",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = sem.cyan,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OscilloscopeCurrentChart(
                        samples = historySamples,
                        showPowerWatts = showWatts
                    )
                }
            }

            // Chart 2: Voltage & Temperature
            item(key = "chart_voltage_thermal") {
                TelemetryCard {
                    SectionHeader(
                        title = "Voltage & Temperature",
                        subtitle = "Sky: Voltage (mV) • Amber: Battery temp (°C)",
                        icon = Icons.Filled.Thermostat,
                        accentColor = sem.amber
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    DualAxisVoltageThermalChart(samples = historySamples)
                }
            }

            // Chart 3: Battery Level Timeline
            item(key = "chart_level_timeline") {
                TelemetryCard {
                    SectionHeader(
                        title = "Battery Level History",
                        subtitle = "Level curve with charging, screen on, and sleep markers",
                        icon = Icons.Filled.BatteryStd,
                        accentColor = sem.emerald
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    BatteryLevelTimelineChart(samples = historySamples)
                }
            }

            // Chart 4: CPU Core Scaling
            item(key = "chart_cpu_cores") {
                val cores = uiState.kernelSnapshot.cpuCores
                TelemetryCard {
                    SectionHeader(
                        title = "CPU Core Activity",
                        subtitle = if (cores.isNotEmpty()) {
                            "Average ${uiState.kernelSnapshot.avgCpuMhz} MHz • ${cores.first().governor}"
                        } else {
                            "Waiting for CPU frequency data"
                        },
                        icon = Icons.Filled.Memory,
                        accentColor = sem.violet
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (cores.isNotEmpty()) {
                        CpuCoreBarsChart(cores = cores)
                    } else {
                        Text(
                            text = "CPU scaling frequencies require root access on this device.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            // Session History Sub-Tab
            item(key = "session_history_header") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SessionFilterMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = uiState.sessionFilterMode == mode,
                                    onClick = { onSelectSessionFilter(mode) },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelMedium) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = sem.emerald.copy(alpha = 0.18f),
                                        selectedLabelColor = sem.emerald
                                    ),
                                    modifier = Modifier.testTag("session_filter_${mode.name.lowercase()}")
                                )
                            }
                        }

                        if (sessionHistory.isNotEmpty()) {
                            IconButton(
                                onClick = onClearSessionHistory,
                                modifier = Modifier.testTag("clear_sessions_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.DeleteSweep,
                                    contentDescription = "Clear saved sessions",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            if (filteredSessions.isEmpty()) {
                item(key = "session_history_empty") {
                    TelemetryCard {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                imageVector = Icons.Filled.History,
                                contentDescription = null,
                                tint = sem.mutedText,
                                modifier = Modifier.size(34.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "No saved sessions yet",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Sessions are saved automatically when you plug or unplug your charger, or tap Save session on the Battery tab.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            } else {
                items(items = filteredSessions, key = { it.id }) { session ->
                    SessionHistoryCard(
                        session = session,
                        onDelete = { onDeleteSession(session.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionHistoryCard(
    session: BatterySessionEntity,
    onDelete: () -> Unit
) {
    val sem = LocalTelemetryColors.current
    val accent = if (session.isCharging) sem.emerald else sem.cyan
    val deltaSign = if (session.levelDelta > 0) "+" else ""

    TelemetryCard(accentGlow = accent) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPillBadge(
                label = if (session.isCharging) {
                    "Charging • ${session.pluggedSource}"
                } else {
                    "Discharging"
                },
                color = accent
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${FormatUtils.formatDateTimeShort(session.startTimeMs)} – ${FormatUtils.formatTimeMin(session.endTimeMs)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Delete,
                        contentDescription = "Delete session",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Column {
                Text(
                    text = "${session.startLevel}% → ${session.endLevel}% ($deltaSign${session.levelDelta}%)",
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = accent
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${FormatUtils.formatMah(session.mahDelta)} • ${FormatUtils.formatRatePercentPerHr(session.ratePercentPerHr)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = String.format(Locale.US, "Peak %.2f W", session.peakPowerWatts),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "%.2f A • Max %.1f°C",
                        session.peakAmps,
                        session.maxTempC
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (session.maxTempC >= 42.0) sem.crimson else sem.amber
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(sem.surfaceElevated.copy(alpha = 0.65f))
                .padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            SessionTimeCol("Total", FormatUtils.formatDuration(session.durationMs), MaterialTheme.colorScheme.onSurface)
            SessionTimeCol("Screen On", FormatUtils.formatDuration(session.screenOnMs), sem.cyan)
            SessionTimeCol("Screen Off", FormatUtils.formatDuration(session.screenOffMs), MaterialTheme.colorScheme.onSurfaceVariant)
            SessionTimeCol("Deep Sleep", FormatUtils.formatDuration(session.deepSleepMs), sem.emerald)
        }
    }
}

@Composable
private fun SessionTimeCol(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = color
        )
    }
}
