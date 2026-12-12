package com.example.ui.screens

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
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.BatterySessionEntity
import com.example.telemetry.SessionFilterMode
import com.example.telemetry.TelemetryInsights
import com.example.ui.TelemetryUiState
import com.example.ui.components.FormatUtils
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.SevenCycleDrainSummaryCard
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale

@Composable
fun ChartsLabScreen(
    uiState: TelemetryUiState,
    sessionHistory: List<BatterySessionEntity>,
    onSelectAnalyticsSection: (Int) -> Unit,
    onSelectSessionFilter: (SessionFilterMode) -> Unit,
    onSelectSession: (BatterySessionEntity) -> Unit,
    onSaveActiveSessionNow: () -> Unit,
    onDeleteSession: (Long) -> Unit,
    onClearSessionHistory: () -> Unit,
    onRefreshKernel: () -> Unit,
    onForceStopApp: (packageName: String, appLabel: String) -> Unit,
    onRestrictAppBg: (packageName: String, appLabel: String) -> Unit,
    onOpenAppSettings: (packageName: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val selectedSection = uiState.analyticsSectionIndex.coerceIn(0, 1)
    var diagSubTab by remember { mutableIntStateOf(0) }
    var selectedSysfsCategory by remember { mutableStateOf("All") }
    val sevenCycleSummary = remember(sessionHistory) {
        TelemetryInsights.computeSevenCycleSummary(sessionHistory)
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
        // Unified Analytics switcher: Sessions | Diagnostics
        item(key = "analytics_segment_switcher") {
            SegmentedPillBar(
                options = listOf("Sessions (${sessionHistory.size})", "Diagnostics"),
                selectedIndex = selectedSection,
                onSelect = onSelectAnalyticsSection,
                testTagPrefix = "analytics_segment"
            )
        }

        when (selectedSection) {
            0 -> {
                // 7-Cycle Drain Summary
                item(key = "sessions_seven_cycle_summary") {
                    SevenCycleDrainSummaryCard(summary = sevenCycleSummary)
                }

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

                val visibleActiveSession = uiState.activeSession?.takeIf { active ->
                    when (uiState.sessionFilterMode) {
                        SessionFilterMode.ALL -> true
                        SessionFilterMode.CHARGING -> active.isCharging
                        SessionFilterMode.DISCHARGING -> !active.isCharging
                    }
                }

                if (visibleActiveSession != null) {
                    item(key = "active_live_session_card") {
                        ActiveSessionCard(
                            session = visibleActiveSession,
                            onClick = { onSelectSession(visibleActiveSession) },
                            onSaveNow = onSaveActiveSessionNow
                        )
                    }
                }

                if (filteredSessions.isEmpty() && visibleActiveSession == null) {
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
                                    text = "Sessions are checkpointed automatically across restarts and archived whenever you plug in or unplug.",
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
                            onClick = { onSelectSession(session) },
                            onDelete = { onDeleteSession(session.id) }
                        )
                    }
                }
            }

            else -> {
                diagnosticsSections(
                    uiState = uiState,
                    sem = sem,
                    selectedSubTab = diagSubTab,
                    onSelectSubTab = { diagSubTab = it },
                    selectedSysfsCategory = selectedSysfsCategory,
                    onSelectSysfsCategory = { selectedSysfsCategory = it },
                    onRefreshKernel = onRefreshKernel,
                    onForceStopApp = onForceStopApp,
                    onRestrictAppBg = onRestrictAppBg,
                    onOpenAppSettings = onOpenAppSettings
                )
            }
        }
    }
}

@Composable
private fun ActiveSessionCard(
    session: BatterySessionEntity,
    onClick: () -> Unit,
    onSaveNow: () -> Unit
) {
    val sem = LocalTelemetryColors.current
    val accent = if (session.isCharging) sem.emerald else sem.cyan
    val deltaSign = if (session.levelDelta > 0) "+" else ""

    TelemetryCard(
        accentGlow = accent,
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag("active_live_session_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            StatusPillBadge(
                label = if (session.isCharging) {
                    "LIVE • Charging • ${session.pluggedSource}"
                } else {
                    "LIVE • Discharging"
                },
                color = accent
            )
            Text(
                text = "${FormatUtils.formatDateTimeShort(session.startTimeMs)} – Now",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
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

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onSaveNow,
                modifier = Modifier.testTag("save_active_session_now_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.BookmarkAdd,
                    contentDescription = "Save current session to history",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "Save now",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ShowChart,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(14.dp)
                )
                Spacer(modifier = Modifier.size(4.dp))
                Text(
                    text = "Tap for live graph",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun SessionHistoryCard(
    session: BatterySessionEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val sem = LocalTelemetryColors.current
    val accent = if (session.isCharging) sem.emerald else sem.cyan
    val deltaSign = if (session.levelDelta > 0) "+" else ""

    TelemetryCard(
        accentGlow = accent,
        modifier = Modifier
            .clickable(onClick = onClick)
            .testTag("session_history_card_${session.id}")
    ) {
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

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ShowChart,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.size(4.dp))
            Text(
                text = "Tap for detailed graph",
                style = MaterialTheme.typography.labelSmall,
                color = accent
            )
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
