package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.DeveloperBoard
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppAccentPreset
import com.example.data.AppFontType
import com.example.data.AppThemeMode
import com.example.telemetry.RootState
import com.example.ui.TelemetryUiState
import com.example.ui.components.AppMonogramAvatar
import com.example.ui.components.CpuCoreBarsChart
import com.example.ui.components.FormatUtils
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale

@Composable
fun KernelRootScreen(
    uiState: TelemetryUiState,
    hasNotificationPermission: Boolean,
    onProbeRoot: () -> Unit,
    onRefreshKernel: () -> Unit,
    onTogglePreferRoot: (Boolean) -> Unit,
    onResetBatteryStats: () -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectFontType: (AppFontType) -> Unit,
    onSelectAccentPreset: (AppAccentPreset) -> Unit,
    onToggleKeepAliveBackground: (Boolean) -> Unit,
    onOpenBatteryOptimizationSettings: () -> Unit,
    onWhitelistBatteryOptViaRoot: () -> Unit,
    onToggleNativeNotification: (Boolean) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onToggleNotifElectrical: (Boolean) -> Unit,
    onToggleNotifTempVoltage: (Boolean) -> Unit,
    onToggleNotifEta: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val root = uiState.rootInfo
    val kernel = uiState.kernelSnapshot
    var selectedSection by remember { mutableIntStateOf(0) }
    var selectedSysfsCategory by remember { mutableStateOf("All") }
    var showResetConfirm by remember { mutableStateOf(false) }

    val sysfsCategories = remember(kernel.sysfsNodes) {
        listOf("All") + kernel.sysfsNodes.map { it.category }.distinct()
    }
    val visibleSysfs = remember(kernel.sysfsNodes, selectedSysfsCategory) {
        if (selectedSysfsCategory == "All") kernel.sysfsNodes
        else kernel.sysfsNodes.filter { it.category == selectedSysfsCategory }
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset Battery Stats?") },
            text = {
                Text("This runs Android's batterystats reset with root privileges to start a fresh tracking window.")
            },
            confirmButton = {
                Button(
                    onClick = {
                        showResetConfirm = false
                        onResetBatteryStats()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = sem.amber,
                        contentColor = MaterialTheme.colorScheme.background
                    )
                ) {
                    Text("Reset")
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Clean Root Access Status Card
        item(key = "root_control_card") {
            val accent = when (root.state) {
                RootState.GRANTED -> sem.emerald
                RootState.CHECKING -> sem.amber
                RootState.UNAVAILABLE -> sem.crimson
            }
            TelemetryCard(accentGlow = accent) {
                SectionHeader(
                    title = "Root Privileges",
                    subtitle = when (root.state) {
                        RootState.GRANTED -> root.suVersion.ifBlank { "Superuser access active" }
                        RootState.CHECKING -> "Checking for su binary…"
                        RootState.UNAVAILABLE -> "Standard mode (no root detected)"
                    },
                    icon = Icons.Filled.AdminPanelSettings,
                    accentColor = accent,
                    trailing = {
                        StatusPillBadge(
                            label = when (root.state) {
                                RootState.GRANTED -> "Active"
                                RootState.CHECKING -> "Checking"
                                RootState.UNAVAILABLE -> "Standard"
                            },
                            color = accent,
                            pulsing = root.state == RootState.GRANTED
                        )
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Use root hardware probes",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Reads sysfs fuel gauge, wakelocks, and alarm stats",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(
                        checked = uiState.settings.preferRootProbes,
                        onCheckedChange = onTogglePreferRoot,
                        modifier = Modifier.testTag("prefer_root_probes_switch")
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onProbeRoot,
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = accent,
                            contentColor = MaterialTheme.colorScheme.background
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("probe_root_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Terminal,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.action_request_root))
                    }

                    if (root.isGranted) {
                        OutlinedButton(
                            onClick = { showResetConfirm = true },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("reset_batterystats_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = null,
                                tint = sem.amber,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Reset Stats", color = sem.amber)
                        }
                    }
                }
            }
        }

        // 2. Theme Settings Card (Follow System / Light / Dark + Accent Color + Font Type)
        item(key = "theme_settings_card") {
            ThemeCustomizationCard(
                settings = uiState.settings,
                onSelectThemeMode = onSelectThemeMode,
                onSelectAccentPreset = onSelectAccentPreset,
                onSelectFontType = onSelectFontType
            )
        }

        // 3. Background Protection Card (Keep app alive & disable Android battery optimization)
        item(key = "background_protection_card") {
            BackgroundProtectionCard(
                keepAliveEnabled = uiState.settings.keepAliveBackground,
                isServiceRunning = uiState.isBgServiceRunning,
                isIgnoringBatteryOptimizations = uiState.isIgnoringBatteryOptimizations,
                isRootGranted = root.isGranted,
                onToggleKeepAlive = onToggleKeepAliveBackground,
                onOpenBatteryOptimizationSettings = onOpenBatteryOptimizationSettings,
                onWhitelistViaRoot = onWhitelistBatteryOptViaRoot
            )
        }

        // 4. Android Native Notification Card (Live status bar info + basic info toggles)
        item(key = "native_notification_card") {
            NativeNotificationCard(
                settings = uiState.settings,
                liveSnapshot = uiState.liveSnapshot,
                hasNotificationPermission = hasNotificationPermission,
                onToggleNativeNotification = onToggleNativeNotification,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onToggleShowElectrical = onToggleNotifElectrical,
                onToggleShowTempVoltage = onToggleNotifTempVoltage,
                onToggleShowEta = onToggleNotifEta
            )
        }

        // 3. Clean Segmented Sub-Navigation
        item(key = "kernel_segment_bar") {
            SegmentedPillBar(
                options = listOf("Wakelocks", "Hardware", "Raw Sysfs"),
                selectedIndex = selectedSection,
                onSelect = { selectedSection = it },
                testTagPrefix = "kernel_segment"
            )
        }

        when (selectedSection) {
            0 -> {
                // Active Userspace Wakelocks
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
                                            contentDescription = "Refresh system data",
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
                                    "Grant root access above to inspect real-time app wakelocks."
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

                // Alarm & Wakeup Inspector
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
                                    "Grant root access to see which apps wake your phone with scheduled alarms."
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

                // Kernel Wakeup Sources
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
                                    "No kernel wakeup sources exposed on this build."
                                } else {
                                    "Grant root access to view low-level hardware wakeup sources."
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
                // Hardware Tab: CPU Cores & Thermal Sensors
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
                            CpuCoreBarsChart(cores = cores)
                        } else {
                            Text(
                                text = "Grant root access to view live per-core CPU frequencies.",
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
                                    "Grant root access above to view all device thermal sensors."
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
                // Raw Sysfs Nodes Tab
                item(key = "sysfs_nodes") {
                    TelemetryCard {
                        SectionHeader(
                            title = "Power Supply Sysfs",
                            subtitle = "${kernel.sysfsNodes.size} raw fuel-gauge nodes",
                            icon = Icons.Filled.DeveloperBoard,
                            accentColor = sem.cyan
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
                                        onClick = { selectedSysfsCategory = cat },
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
                                    "Android restricts direct fuel-gauge sysfs reads without root. Standard live battery readings remain active on the Battery tab."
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
}
