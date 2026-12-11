package com.example.ui.screens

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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.telemetry.TelemetryInsights
import com.example.ui.TelemetryUiState
import com.example.ui.components.AppMonogramAvatar
import com.example.ui.components.AwakeBlameBreakdownCard
import com.example.ui.components.FormatUtils
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.TelemetrySemanticColors
import java.util.Locale

/**
 * Reusable kernel & hardware diagnostics sections placed inside Analytics -> Diagnostics:
 *  - Deep Sleep & Awake Blame Breakdown, Wakelocks, Alarm Wakeups & Kernel Wakeup Sources
 *  - CPU Core Frequencies & Device Thermal Sensors
 *  - Raw Power Supply Sysfs Nodes
 */
fun LazyListScope.diagnosticsSections(
    uiState: TelemetryUiState,
    sem: TelemetrySemanticColors,
    selectedSubTab: Int,
    onSelectSubTab: (Int) -> Unit,
    selectedSysfsCategory: String,
    onSelectSysfsCategory: (String) -> Unit,
    onRefreshKernel: () -> Unit,
    onForceStopApp: (packageName: String, appLabel: String) -> Unit,
    onRestrictAppBg: (packageName: String, appLabel: String) -> Unit,
    onOpenAppSettings: (packageName: String) -> Unit
) {
    val root = uiState.rootInfo
    val kernel = uiState.kernelSnapshot
    val sysfsCategories = listOf("All") + kernel.sysfsNodes.map { it.category }.distinct()
    val visibleSysfs = if (selectedSysfsCategory == "All") {
        kernel.sysfsNodes
    } else {
        kernel.sysfsNodes.filter { it.category == selectedSysfsCategory }
    }

    item(key = "diag_sub_bar") {
        SegmentedPillBar(
            options = listOf("Wakelocks", "Hardware", "Raw Sysfs"),
            selectedIndex = selectedSubTab,
            onSelect = onSelectSubTab,
            testTagPrefix = "diag_segment"
        )
    }

    when (selectedSubTab) {
        0 -> {
            item(key = "awake_blame_breakdown") {
                val ownPkg = LocalContext.current.packageName
                val blameItems = remember(ownPkg, uiState.appUsageList, kernel) {
                    TelemetryInsights.computeAwakeBlame(
                        ownPackageName = ownPkg,
                        apps = uiState.appUsageList,
                        kernel = kernel
                    )
                }
                AwakeBlameBreakdownCard(
                    snapshot = uiState.liveSnapshot,
                    blameItems = blameItems,
                    isRootGranted = root.isGranted,
                    onForceStopApp = onForceStopApp,
                    onRestrictAppBg = onRestrictAppBg,
                    onOpenAppSettings = onOpenAppSettings
                )
            }

            item(key = "active_userspace_wakelocks") {
                val activeLocks = kernel.activeUserspaceWakelocks
                TelemetryCard(accentGlow = if (activeLocks.isNotEmpty()) sem.crimson else null) {
                    SectionHeader(
                        title = "Active Wakelocks",
                        subtitle = "${activeLocks.size} currently keeping device awake",
                        icon = Icons.Filled.LockOpen,
                        accentColor = if (activeLocks.isNotEmpty()) sem.crimson else sem.emerald,
                        trailing = {
                            IconButton(
                                onClick = onRefreshKernel,
                                modifier = Modifier.testTag("refresh_kernel_button")
                            ) {
                                if (uiState.isRefreshingKernel) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = sem.cyan
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Filled.Refresh,
                                        contentDescription = "Refresh diagnostics",
                                        tint = sem.cyan
                                    )
                                }
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (activeLocks.isEmpty()) {
                        Text(
                            text = if (root.isGranted) {
                                "No active app wakelocks are holding the CPU awake right now."
                            } else {
                                "Grant root access in the System tab to inspect real-time app wakelocks."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            activeLocks.forEach { wl ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(sem.surfaceElevated.copy(alpha = 0.65f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = wl.tag,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = sem.crimson,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${wl.packageName} • ${wl.lockType}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = FormatUtils.formatDuration(wl.heldDurationMs),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = sem.amber
                                    )
                                }
                            }
                        }
                    }
                }
            }

            item(key = "alarm_wakeup_inspector") {
                val alarms = kernel.alarmWakeups
                TelemetryCard(accentGlow = if (alarms.isNotEmpty()) sem.amber else null) {
                    SectionHeader(
                        title = "Alarm Wakeups",
                        subtitle = "${kernel.totalAlarmWakeups} background wakeups recorded",
                        icon = Icons.Filled.Alarm,
                        accentColor = sem.amber
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (alarms.isEmpty()) {
                        Text(
                            text = if (root.isGranted) {
                                "No alarm wakeups reported yet."
                            } else {
                                "Grant root access in the System tab to inspect scheduled alarm wakeups."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            alarms.take(15).forEach { alarm ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(sem.surfaceElevated.copy(alpha = 0.65f))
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
                                            AppMonogramAvatar(
                                                appName = alarm.appName,
                                                packageName = alarm.packageName,
                                                modifier = Modifier.size(36.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = alarm.appName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "Running ${FormatUtils.formatDuration(alarm.totalRunningMs)}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(8.dp))
                                        StatusPillBadge(
                                            label = "${alarm.wakeupCount} wakes",
                                            color = if (alarm.wakeupCount >= 25) sem.crimson else sem.amber
                                        )
                                    }
                                    if (alarm.topActions.isNotEmpty()) {
                                        Spacer(modifier = Modifier.height(8.dp))
                                        alarm.topActions.forEach { act ->
                                            Text(
                                                text = "• $act",
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                                color = sem.cyan.copy(alpha = 0.9f),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            item(key = "wakeup_sources") {
                TelemetryCard {
                    SectionHeader(
                        title = "Kernel Wakeup Sources",
                        subtitle = "${kernel.activeKernelWakelockCount} hardware sources active",
                        icon = Icons.Filled.LockOpen,
                        accentColor = sem.violet
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (kernel.wakeupSources.isEmpty()) {
                        Text(
                            text = if (root.isGranted) {
                                "No kernel wakeup sources exposed on this kernel build."
                            } else {
                                "Grant root access in the System tab to view kernel wakeup sources."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            kernel.wakeupSources.take(14).forEach { src ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(sem.surfaceElevated.copy(alpha = 0.65f))
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = src.name,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = if (src.isActive) sem.amber else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (src.isActive) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(999.dp))
                                                        .background(sem.crimson.copy(alpha = 0.18f))
                                                        .padding(horizontal = 7.dp, vertical = 1.dp)
                                                ) {
                                                    Text(
                                                        text = "Active",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = sem.crimson
                                                    )
                                                }
                                            }
                                        }
                                        Text(
                                            text = "${src.eventCount} events • ${src.wakeupCount} wakeups",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = FormatUtils.formatDuration(src.totalTimeMs),
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = sem.violet
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        1 -> {
            item(key = "hw_cpu_cores") {
                val cores = kernel.cpuCores
                TelemetryCard {
                    SectionHeader(
                        title = "CPU Core Frequencies",
                        subtitle = if (cores.isNotEmpty()) {
                            "Average ${kernel.avgCpuMhz} MHz • Governor: ${cores.first().governor}"
                        } else {
                            "Processor scaling telemetry"
                        },
                        icon = Icons.Filled.Memory,
                        accentColor = sem.violet,
                        trailing = {
                            IconButton(
                                onClick = onRefreshKernel,
                                modifier = Modifier.testTag("refresh_kernel_hw_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Refresh hardware sensors",
                                    tint = sem.cyan
                                )
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    if (cores.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            cores.chunked(2).forEach { pair ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    pair.forEach { core ->
                                        val loadColor = when {
                                            !core.online -> sem.mutedText
                                            core.utilizationRatio > 0.8f -> sem.crimson
                                            core.utilizationRatio > 0.55f -> sem.amber
                                            else -> sem.emerald
                                        }
                                        Column(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(12.dp))
                                                .background(sem.surfaceElevated.copy(alpha = 0.7f))
                                                .padding(horizontal = 12.dp, vertical = 9.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "Core ${core.coreIndex}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = if (!core.online) "OFF"
                                                    else if (core.curFreqMhz > 0) "${core.curFreqMhz} MHz"
                                                    else "--",
                                                    style = MaterialTheme.typography.labelMedium.copy(
                                                        fontFamily = JetBrainsMonoFamily,
                                                        fontWeight = FontWeight.SemiBold
                                                    ),
                                                    color = loadColor
                                                )
                                            }
                                            Spacer(modifier = Modifier.height(3.dp))
                                            Text(
                                                text = if (core.maxFreqMhz > 0) {
                                                    "Max ${core.maxFreqMhz} MHz • ${core.governor}"
                                                } else {
                                                    core.governor
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = sem.mutedText,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (pair.size == 1) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    } else {
                        Text(
                            text = "Grant root access in the System tab to view live per-core CPU frequencies.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item(key = "thermal_zones") {
                TelemetryCard {
                    SectionHeader(
                        title = "Device Thermal Sensors",
                        subtitle = "${kernel.thermalZones.size} temperature zones monitored",
                        icon = Icons.Filled.Thermostat,
                        accentColor = sem.amber,
                        trailing = {
                            IconButton(
                                onClick = onRefreshKernel,
                                modifier = Modifier.testTag("refresh_thermal_sensors_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Refresh thermal sensors",
                                    tint = sem.amber
                                )
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    if (kernel.thermalZones.isEmpty()) {
                        Text(
                            text = if (root.isGranted) {
                                "No active thermal sensors reported yet. Tap refresh to re-scan kernel thermal zones and Android Thermal HAL."
                            } else {
                                "Grant root access in the System tab to inspect all device thermal sensors."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            kernel.thermalZones.forEach { z ->
                                val tempColor = when {
                                    z.tempC >= 55.0 -> sem.crimson
                                    z.tempC >= 42.0 -> sem.amber
                                    else -> sem.emerald
                                }
                                val fillRatio = ((z.tempC - 15.0) / 70.0).toFloat().coerceIn(0.05f, 1f)
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = z.type,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = String.format(Locale.US, "%.1f °C", z.tempC),
                                            style = MaterialTheme.typography.labelLarge.copy(
                                                fontFamily = JetBrainsMonoFamily,
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            color = tempColor
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(sem.gridLine)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(fillRatio)
                                                .height(7.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(tempColor)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        else -> {
            item(key = "sysfs_nodes") {
                TelemetryCard {
                    SectionHeader(
                        title = "Power Supply Sysfs",
                        subtitle = "${kernel.sysfsNodes.size} raw fuel-gauge nodes",
                        icon = Icons.Filled.DeveloperBoard,
                        accentColor = sem.cyan,
                        trailing = {
                            IconButton(
                                onClick = onRefreshKernel,
                                modifier = Modifier.testTag("refresh_sysfs_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Refresh sysfs nodes",
                                    tint = sem.cyan
                                )
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (sysfsCategories.size > 1) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            sysfsCategories.forEach { cat ->
                                FilterChip(
                                    selected = selectedSysfsCategory == cat,
                                    onClick = { onSelectSysfsCategory(cat) },
                                    label = { Text(cat, style = MaterialTheme.typography.labelMedium) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = sem.cyan.copy(alpha = 0.18f),
                                        selectedLabelColor = sem.cyan
                                    )
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                    }

                    if (visibleSysfs.isEmpty()) {
                        Text(
                            text = if (root.isGranted) {
                                "No readable power_supply nodes detected."
                            } else {
                                "Android restricts direct fuel-gauge sysfs reads without root. Standard battery readings remain active on Overview."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column {
                            visibleSysfs.forEach { node ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 9.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${node.category}/${node.key}",
                                            style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                                            color = sem.cyan
                                        )
                                        Text(
                                            text = "Raw: ${node.rawValue}",
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = node.formattedValue,
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            fontFamily = JetBrainsMonoFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                                HorizontalDivider(color = sem.border.copy(alpha = 0.4f))
                            }
                        }
                    }
                }
            }
        }
    }
}
