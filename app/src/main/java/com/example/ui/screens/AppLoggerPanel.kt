package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.telemetry.AppLogEntry
import com.example.telemetry.AppLogLevel
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppLoggerCard(
    logs: List<AppLogEntry>,
    loggerEnabled: Boolean,
    onToggleLoggerEnabled: (Boolean) -> Unit,
    onCopyLogs: () -> Unit,
    onShareLogs: () -> Unit,
    onClearLogs: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    var filterIdx by remember { mutableIntStateOf(0) }
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.US) }

    val filtered = remember(logs, filterIdx) {
        when (filterIdx) {
            1 -> logs.filter { it.level == AppLogLevel.ROOT }
            2 -> logs.filter { it.level == AppLogLevel.TELEMETRY }
            3 -> logs.filter { it.level == AppLogLevel.WARN || it.level == AppLogLevel.ERROR }
            else -> logs
        }
    }

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "App Logger",
            subtitle = if (loggerEnabled) {
                "${filtered.size} diagnostic events captured"
            } else {
                "Paused — new events are not being recorded"
            },
            icon = Icons.Filled.Terminal,
            accentColor = if (loggerEnabled) sem.pillAccent else sem.mutedText,
            trailing = {
                Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                    IconButton(
                        onClick = onCopyLogs,
                        modifier = Modifier.testTag("copy_app_logs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ContentCopy,
                            contentDescription = "Copy app logs",
                            tint = sem.cyan,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onShareLogs,
                        modifier = Modifier.testTag("share_app_logs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Share,
                            contentDescription = "Share app logs",
                            tint = sem.pillAccent,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    IconButton(
                        onClick = onClearLogs,
                        modifier = Modifier.testTag("clear_app_logs_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = "Clear app logs",
                            tint = sem.crimson,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = sem.surfaceElevated,
            border = BorderStroke(
                width = 1.dp,
                color = if (loggerEnabled) sem.emerald.copy(alpha = 0.35f) else sem.border.copy(alpha = 0.5f)
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Diagnostic logging",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        StatusPillBadge(
                            label = if (loggerEnabled) "On" else "Off",
                            color = if (loggerEnabled) sem.emerald else sem.mutedText,
                            pulsing = loggerEnabled
                        )
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = if (loggerEnabled) {
                            "Recording root, service, theme, and session events"
                        } else {
                            "Turn off to save memory and skip diagnostic log capture"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Switch(
                    checked = loggerEnabled,
                    onCheckedChange = onToggleLoggerEnabled,
                    modifier = Modifier.testTag("app_logger_enabled_switch")
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val labels = listOf("All", "Root", "Telemetry", "Warn / Err")
            labels.forEachIndexed { idx, label ->
                FilterChip(
                    selected = filterIdx == idx,
                    onClick = { filterIdx = idx },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                        selectedLabelColor = sem.pillAccent
                    ),
                    modifier = Modifier.testTag("app_logger_filter_$idx")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = sem.surfaceElevated,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "No log entries match this filter yet.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                filtered.take(80).forEach { entry ->
                    val badgeColor = when (entry.level) {
                        AppLogLevel.ROOT -> sem.emerald
                        AppLogLevel.TELEMETRY -> sem.cyan
                        AppLogLevel.WARN -> sem.amber
                        AppLogLevel.ERROR -> sem.crimson
                        AppLogLevel.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = sem.surfaceElevated.copy(alpha = 0.8f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (entry.level == AppLogLevel.ERROR || entry.level == AppLogLevel.WARN) {
                                badgeColor.copy(alpha = 0.4f)
                            } else {
                                sem.border.copy(alpha = 0.45f)
                            }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(badgeColor.copy(alpha = 0.16f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = entry.level.tag,
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                fontFamily = JetBrainsMonoFamily,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = badgeColor
                                        )
                                    }
                                    Text(
                                        text = entry.category,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = timeFormatter.format(Date(entry.timestampMs)),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.92f)
                            )
                        }
                    }
                }
            }
        }
    }
}
