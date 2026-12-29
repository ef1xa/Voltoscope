package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.LockClock
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import com.example.telemetry.AppFilterMode
import com.example.telemetry.AppSortMode
import com.example.telemetry.AppUsageTelemetry
import com.example.ui.TelemetryUiState
import com.example.ui.components.AppMonogramAvatar
import com.example.ui.components.FormatUtils
import com.example.ui.components.MetricTile
import com.example.ui.components.SectionHeader
import com.example.ui.components.StackedRatioBar
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale

@Composable
fun AppConsumptionScreen(
    uiState: TelemetryUiState,
    onOpenUsageAccessSettings: () -> Unit,
    onGrantUsageAccessViaRoot: () -> Unit,
    onOpenOwnAppInfo: () -> Unit,
    onRefreshApps: () -> Unit,
    onFilterChange: (AppFilterMode) -> Unit,
    onSortChange: (AppSortMode) -> Unit,
    onSearchChange: (String) -> Unit,
    onToggleSystemApps: (Boolean) -> Unit,
    onSelectApp: (AppUsageTelemetry?) -> Unit,
    onOpenAppSystemSettings: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val snap = uiState.liveSnapshot
    var showSortMenu by remember { mutableStateOf(false) }

    if (uiState.inspectedApp != null) {
        AppDetailInspectorScreen(
            app = uiState.inspectedApp,
            onBack = { onSelectApp(null) },
            onOpenSystemSettings = { onOpenAppSystemSettings(uiState.inspectedApp.packageName) },
            modifier = modifier
        )
        return
    }

    val filteredApps = remember(
        uiState.appUsageList,
        uiState.appFilterMode,
        uiState.appSortMode,
        uiState.appSearchQuery,
        uiState.settings.showSystemApps
    ) {
        val q = uiState.appSearchQuery.trim().lowercase(Locale.US)
        uiState.appUsageList
            .asSequence()
            .filter { uiState.settings.showSystemApps || !it.isSystemApp }
            .filter {
                q.isEmpty() ||
                    it.appName.lowercase(Locale.US).contains(q) ||
                    it.packageName.lowercase(Locale.US).contains(q)
            }
            .filter {
                when (uiState.appFilterMode) {
                    AppFilterMode.ALL -> true
                    AppFilterMode.FOREGROUND -> it.screenOnTimeMs > 0L
                    AppFilterMode.BACKGROUND -> it.backgroundEstimatedMah >= 0.05 ||
                        it.backgroundTimeMs > 0L ||
                        it.foregroundServiceTimeMs > 0L ||
                        it.bgCpuMs > 0L ||
                        it.jobTimeMs > 0L ||
                        it.syncTimeMs > 0L ||
                        it.bgNetworkBytes > 0L
                    AppFilterMode.WAKELOCKS -> it.wakelockTimeMs > 0L || it.wakelockCount > 0 || it.hasActiveWakelock
                }
            }
            .let { seq ->
                when (uiState.appSortMode) {
                    AppSortMode.POWER -> seq.sortedByDescending { it.estimatedMah }
                    AppSortMode.FOREGROUND -> seq.sortedByDescending { it.screenOnTimeMs }
                    AppSortMode.BACKGROUND -> seq.sortedWith(
                        compareByDescending<AppUsageTelemetry> { it.backgroundEstimatedMah }
                            .thenByDescending { it.backgroundTimeMs + it.bgCpuMs }
                    )
                    AppSortMode.WAKELOCKS -> seq.sortedWith(
                        compareByDescending<AppUsageTelemetry> { it.hasActiveWakelock }
                            .thenByDescending { it.wakelockTimeMs }
                            .thenByDescending { it.wakelockCount }
                    )
                    AppSortMode.NETWORK -> seq.sortedByDescending { it.totalNetworkBytes }
                }
            }
            .toList()
    }

    val totalFgMs = remember(filteredApps) { filteredApps.sumOf { it.screenOnTimeMs } }
    val totalBgMs = remember(filteredApps) { filteredApps.sumOf { it.backgroundTimeMs } }
    val totalMah = remember(filteredApps) { filteredApps.sumOf { it.estimatedMah } }
    val totalFgMah = remember(filteredApps) { filteredApps.sumOf { it.foregroundEstimatedMah } }
    val totalBgMah = remember(filteredApps) { filteredApps.sumOf { it.backgroundEstimatedMah } }
    val rootAttributedCount = remember(filteredApps) { filteredApps.count { it.hasRootStats } }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!uiState.hasUsageAccess) {
            item(key = "usage_access_banner") {
                TelemetryCard(accentGlow = sem.amber) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = sem.amber,
                            modifier = Modifier.size(22.dp)
                        )
                        Text(
                            text = stringResource(R.string.usage_banner_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = sem.amber
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (uiState.rootInfo.isGranted) {
                            "Android 13+ blocks sideloaded Usage Access in Settings. Tap Grant via Root to activate it instantly."
                        } else {
                            "If Usage Access is greyed out on Android 13+, tap App Info → ⋮ menu → Allow restricted settings, then enable Usage Access."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (uiState.rootInfo.isGranted) {
                            Button(
                                onClick = onGrantUsageAccessViaRoot,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = sem.emerald,
                                    contentColor = MaterialTheme.colorScheme.background
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("grant_usage_root_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Terminal,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Grant via Root", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            OutlinedButton(
                                onClick = onOpenUsageAccessSettings,
                                border = BorderStroke(1.dp, sem.amber.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("grant_usage_access_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    tint = sem.amber,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Settings", color = sem.amber, maxLines = 1)
                            }
                        } else {
                            Button(
                                onClick = onOpenUsageAccessSettings,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = sem.amber,
                                    contentColor = MaterialTheme.colorScheme.background
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("grant_usage_access_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Settings,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.action_grant_usage), maxLines = 1)
                            }
                            OutlinedButton(
                                onClick = onOpenOwnAppInfo,
                                border = BorderStroke(1.dp, sem.border),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("open_own_app_info_button")
                            ) {
                                Text("App Info", maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // 1. Clean Summary Card
        item(key = "apps_summary") {
            TelemetryCard(accentGlow = if (rootAttributedCount > 0) sem.emerald else sem.cyan) {
                SectionHeader(
                    title = "App Battery Usage",
                    subtitle = "Since unplugged • ${filteredApps.size} apps • ${FormatUtils.formatMah(totalMah)}",
                    icon = Icons.Filled.Apps,
                    accentColor = if (rootAttributedCount > 0) sem.emerald else sem.cyan,
                    trailing = {
                        IconButton(
                            onClick = onRefreshApps,
                            modifier = Modifier.testTag("refresh_apps_button")
                        ) {
                            if (uiState.isRefreshingApps) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = sem.cyan
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = "Refresh app usage",
                                    tint = sem.cyan
                                )
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Prominent total mAh used readout
                val capacityMah = (snap.fullChargeCapacityMah ?: snap.designCapacityMah ?: 4500).coerceAtLeast(1000).toDouble()
                val totalCapacityPct = ((totalMah / capacityMah) * 100.0).coerceIn(0.0, 100.0)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column {
                        Text(
                            text = "Total App Energy Used",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = FormatUtils.formatMah(totalMah),
                            style = MaterialTheme.typography.headlineMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.Bold
                            ),
                            color = if (rootAttributedCount > 0) sem.emerald else sem.cyan
                        )
                    }
                    StatusPillBadge(
                        label = String.format(Locale.US, "%.1f%% of battery", totalCapacityPct),
                        color = if (rootAttributedCount > 0) sem.emerald else sem.cyan
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                val combinedEnergyMah = totalFgMah + totalBgMah
                val (fgFrac, bgFrac) = if (combinedEnergyMah > 0.05) {
                    (totalFgMah / combinedEnergyMah).toFloat().coerceIn(0f, 1f) to
                        (totalBgMah / combinedEnergyMah).toFloat().coerceIn(0f, 1f)
                } else {
                    val combined = (totalFgMs + totalBgMs).coerceAtLeast(1L).toFloat()
                    (totalFgMs / combined).coerceIn(0f, 1f) to (totalBgMs / combined).coerceIn(0f, 1f)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Screen On · ${FormatUtils.formatMah(totalFgMah)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${FormatUtils.formatDuration(totalFgMs)} (${(fgFrac * 100f).toInt()}%)",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = sem.cyan
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "Background · ${FormatUtils.formatMah(totalBgMah)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "${FormatUtils.formatDuration(totalBgMs)} (${(bgFrac * 100f).toInt()}%)",
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = sem.violet
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                StackedRatioBar(
                    primaryFraction = fgFrac,
                    secondaryFraction = bgFrac,
                    primaryColor = sem.cyan,
                    secondaryColor = sem.violet
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Device sleep & energy context strip
                val unpluggedUsedMah = (snap.screenOnUsedMah + snap.screenOffUsedMah).coerceAtLeast(0.0)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(sem.surfaceElevated.copy(alpha = 0.65f))
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    CompactTimeStat(
                        "Unplugged",
                        FormatUtils.formatDuration(snap.totalTimeMs),
                        MaterialTheme.colorScheme.onSurface,
                        subValue = FormatUtils.formatMah(unpluggedUsedMah)
                    )
                    CompactTimeStat(
                        "Screen On",
                        FormatUtils.formatDuration(snap.screenOnTimeMs),
                        sem.cyan,
                        subValue = FormatUtils.formatMah(snap.screenOnUsedMah)
                    )
                    CompactTimeStat(
                        "Deep Sleep",
                        FormatUtils.formatDuration(snap.deepSleepMs),
                        sem.emerald,
                        subValue = FormatUtils.formatMah(snap.deepSleepUsedMah)
                    )
                    CompactTimeStat(
                        "Awake",
                        FormatUtils.formatDuration(snap.awakeScreenOffMs),
                        sem.amber,
                        subValue = FormatUtils.formatMah(snap.awakeScreenOffUsedMah)
                    )
                }
            }
        }

        // 2. Streamlined Search, Filter & Sort Controls
        item(key = "apps_controls") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = uiState.appSearchQuery,
                    onValueChange = onSearchChange,
                    placeholder = {
                        Text(
                            text = "Search apps…",
                            style = MaterialTheme.typography.bodyMedium
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Filled.Search,
                            contentDescription = "Search apps",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    },
                    trailingIcon = {
                        if (uiState.appSearchQuery.isNotEmpty()) {
                            IconButton(onClick = { onSearchChange("") }) {
                                Icon(Icons.Filled.Close, contentDescription = "Clear search")
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = sem.cyan,
                        unfocusedBorderColor = sem.border.copy(alpha = 0.7f),
                        focusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("apps_search_input")
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AppFilterMode.entries.forEach { mode ->
                        FilterChip(
                            selected = uiState.appFilterMode == mode,
                            onClick = { onFilterChange(mode) },
                            label = {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = sem.cyan.copy(alpha = 0.18f),
                                selectedLabelColor = sem.cyan
                            ),
                            modifier = Modifier.testTag("app_filter_${mode.name.lowercase()}")
                        )
                    }
                }

                // Single clean row: Sort Dropdown + System Apps Toggle
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, sem.border.copy(alpha = 0.75f)),
                            modifier = Modifier
                                .testTag("app_sort_dropdown")
                                .clickable { showSortMenu = true }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Sort,
                                    contentDescription = "Sort apps",
                                    tint = sem.cyan,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "Sort: ${uiState.appSortMode.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showSortMenu,
                            onDismissRequest = { showSortMenu = false }
                        ) {
                            AppSortMode.entries.forEach { sort ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = sort.label,
                                            color = if (uiState.appSortMode == sort) sem.cyan
                                            else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = if (uiState.appSortMode == sort) FontWeight.SemiBold
                                            else FontWeight.Normal
                                        )
                                    },
                                    onClick = {
                                        onSortChange(sort)
                                        showSortMenu = false
                                    },
                                    modifier = Modifier.testTag("app_sort_${sort.name.lowercase()}")
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "System apps",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Switch(
                            checked = uiState.settings.showSystemApps,
                            onCheckedChange = onToggleSystemApps,
                            modifier = Modifier.testTag("show_system_apps_switch")
                        )
                    }
                }
            }
        }

        if (filteredApps.isEmpty()) {
            item(key = "apps_empty") {
                TelemetryCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Apps,
                            contentDescription = null,
                            tint = sem.mutedText,
                            modifier = Modifier.size(36.dp)
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "No matching apps found",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Try showing system apps or clearing your search filter.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(items = filteredApps, key = { it.packageName }) { app ->
                AppTelemetryRowCard(
                    app = app,
                    onClick = { onSelectApp(app) }
                )
            }
        }
    }
}

@Composable
private fun CompactTimeStat(
    label: String,
    value: String,
    color: androidx.compose.ui.graphics.Color,
    subValue: String? = null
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
        if (!subValue.isNullOrBlank()) {
            Text(
                text = subValue,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun AppTelemetryRowCard(
    app: AppUsageTelemetry,
    onClick: () -> Unit
) {
    val sem = LocalTelemetryColors.current
    val appTotalEnergyMah = app.foregroundEstimatedMah + app.backgroundEstimatedMah
    val (scrOnFrac, bgFrac) = if (appTotalEnergyMah > 0.05) {
        (app.foregroundEstimatedMah / appTotalEnergyMah).toFloat().coerceIn(0f, 1f) to
            (app.backgroundEstimatedMah / appTotalEnergyMah).toFloat().coerceIn(0f, 1f)
    } else {
        val totalMs = app.totalUsageTimeMs.coerceAtLeast(1L).toFloat()
        (app.screenOnTimeMs / totalMs).coerceIn(0f, 1f) to
            (app.backgroundTimeMs / totalMs).coerceIn(0f, 1f)
    }

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            width = 1.dp,
            color = if (app.hasActiveWakelock) sem.crimson.copy(alpha = 0.45f) else sem.border.copy(alpha = 0.65f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("app_card_${app.packageName}")
            .clickable { onClick() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                AppMonogramAvatar(
                    appName = app.appName,
                    packageName = app.packageName
                )

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = app.appName,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (app.hasActiveWakelock) {
                            MiniTag("Wakelock", sem.crimson)
                        }
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append("${FormatUtils.formatDuration(app.screenOnTimeMs)} screen on")
                            if (app.backgroundTimeMs > 0L) {
                                append(" • ${FormatUtils.formatDuration(app.backgroundTimeMs)} bg")
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = FormatUtils.formatMah(app.estimatedMah),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.Bold
                        ),
                        color = if (app.estimatedPercent > 15f) sem.amber else sem.cyan
                    )
                    Text(
                        text = String.format(Locale.US, "%.1f%% • %.1f%% batt", app.estimatedPercent, app.batteryCapacityPercent),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            StackedRatioBar(
                primaryFraction = scrOnFrac,
                secondaryFraction = bgFrac,
                primaryColor = sem.cyan,
                secondaryColor = sem.violet
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = buildString {
                        append("FG ${FormatUtils.formatMah(app.foregroundEstimatedMah)}")
                        if (app.backgroundEstimatedMah >= 0.05) {
                            append(" • BG ${FormatUtils.formatMah(app.backgroundEstimatedMah)}")
                        } else {
                            append(" • Total ${FormatUtils.formatDuration(app.totalUsageTimeMs)}")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (app.wakelockTimeMs > 0L || app.wakelockCount > 0) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "${app.wakelockCount} wakes (${FormatUtils.formatDuration(app.wakelockTimeMs)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (app.hasActiveWakelock) sem.crimson else sem.amber
                    )
                }
            }
        }
    }
}

@Composable
private fun AppDetailInspectorScreen(
    app: AppUsageTelemetry,
    onBack: () -> Unit,
    onOpenSystemSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    BackHandler { onBack() }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item(key = "detail_header") {
            TelemetryCard(accentGlow = if (app.hasActiveWakelock) sem.crimson else sem.cyan) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        AppMonogramAvatar(
                            appName = app.appName,
                            packageName = app.packageName,
                            modifier = Modifier.size(48.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = app.appName,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.1f%% of usage • %s (%.1f%% of battery)",
                                    app.estimatedPercent,
                                    FormatUtils.formatMah(app.estimatedMah),
                                    app.batteryCapacityPercent
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = sem.cyan
                            )
                        }
                    }
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("close_app_inspector_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = stringResource(R.string.action_close),
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPillBadge("Bucket: ${app.standbyBucket}", sem.violet)
                    if (app.hasActiveWakelock) {
                        StatusPillBadge("Active Wakelock", sem.crimson, pulsing = true)
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedButton(
                    onClick = onOpenSystemSettings,
                    border = BorderStroke(1.dp, sem.cyan.copy(alpha = 0.5f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_app_system_info_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OpenInNew,
                        contentDescription = null,
                        tint = sem.cyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.action_app_info),
                        color = sem.cyan
                    )
                }
            }
        }

        // Spacious 2x2 Time Breakdown Grid
        item(key = "detail_metrics") {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricTile(
                        label = "Total Used",
                        value = FormatUtils.formatMah(app.estimatedMah),
                        subValue = "${FormatUtils.formatDuration(app.totalUsageTimeMs)} · ${app.launchCount} launches",
                        icon = Icons.Outlined.Schedule,
                        accentColor = sem.cyan,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Screen On",
                        value = FormatUtils.formatDuration(app.screenOnTimeMs),
                        subValue = "${FormatUtils.formatMah(app.foregroundEstimatedMah)} used",
                        icon = Icons.Outlined.Smartphone,
                        accentColor = sem.emerald,
                        modifier = Modifier.weight(1f)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    MetricTile(
                        label = "Screen Off",
                        value = FormatUtils.formatDuration(app.screenOffTimeMs),
                        subValue = "${FormatUtils.formatMah(app.backgroundEstimatedMah)} used",
                        icon = Icons.Outlined.Bedtime,
                        accentColor = sem.amber,
                        modifier = Modifier.weight(1f)
                    )
                    MetricTile(
                        label = "Background",
                        value = FormatUtils.formatDuration(app.backgroundTimeMs),
                        subValue = buildString {
                            append(FormatUtils.formatMah(app.backgroundEstimatedMah))
                            if (app.foregroundServiceTimeMs > 0L) {
                                append(" · FGS ${FormatUtils.formatDuration(app.foregroundServiceTimeMs)}")
                            }
                        },
                        icon = Icons.Outlined.Memory,
                        accentColor = sem.violet,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // Detected Wakelocks Card
        item(key = "detail_wakelocks") {
            TelemetryCard(accentGlow = if (app.hasActiveWakelock || app.wakelockTimeMs > 0L) sem.amber else null) {
                SectionHeader(
                    title = "Wakelocks",
                    subtitle = "${FormatUtils.formatDuration(app.wakelockTimeMs)} held • ${app.wakelockCount} wake events",
                    icon = Icons.Filled.LockOpen,
                    accentColor = if (app.hasActiveWakelock) sem.crimson else sem.amber
                )
                Spacer(modifier = Modifier.height(12.dp))
                if (app.wakelockDetails.isEmpty()) {
                    Text(
                        text = if (app.hasRootStats) {
                            "This app hasn't held any significant wakelocks."
                        } else {
                            "Grant root access to inspect exact wakelock tag names for this app."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        app.wakelockDetails.forEach { wl ->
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
                                        text = wl.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (wl.name.endsWith("(LIVE)")) sem.crimson else sem.amber,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${wl.count} wake events",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = FormatUtils.formatDuration(wl.durationMs),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        // Technical Details Card
        item(key = "detail_low_level") {
            TelemetryCard {
                SectionHeader(
                    title = "Technical Details",
                    subtitle = "CPU time, network usage, and package info",
                    icon = Icons.Outlined.LockClock,
                    accentColor = sem.cyan
                )
                Spacer(modifier = Modifier.height(10.dp))
                DetailKeyValueRow("Total Energy Used", FormatUtils.formatMah(app.estimatedMah))
                DetailKeyValueRow("Screen On Energy", FormatUtils.formatMah(app.foregroundEstimatedMah))
                DetailKeyValueRow("Background Energy", FormatUtils.formatMah(app.backgroundEstimatedMah))
                DetailKeyValueRow("Package", app.packageName)
                DetailKeyValueRow("UID", "${app.uid}")
                DetailKeyValueRow("CPU User Time", FormatUtils.formatDuration(app.cpuUserMs))
                DetailKeyValueRow("CPU System Time", FormatUtils.formatDuration(app.cpuSystemMs))
                if (app.bgCpuMs > 0L) {
                    DetailKeyValueRow("Background CPU", FormatUtils.formatDuration(app.bgCpuMs))
                }
                if (app.jobTimeMs > 0L || app.jobCount > 0) {
                    DetailKeyValueRow(
                        "Background Jobs",
                        "${FormatUtils.formatDuration(app.jobTimeMs)} (${app.jobCount}x)"
                    )
                }
                if (app.syncTimeMs > 0L || app.syncCount > 0) {
                    DetailKeyValueRow(
                        "Background Syncs",
                        "${FormatUtils.formatDuration(app.syncTimeMs)} (${app.syncCount}x)"
                    )
                }
                DetailKeyValueRow("Data Received", FormatUtils.formatBytes(app.rxBytes))
                DetailKeyValueRow("Data Sent", FormatUtils.formatBytes(app.txBytes))
                if (app.bgNetworkBytes > 0L) {
                    DetailKeyValueRow("Background Data", FormatUtils.formatBytes(app.bgNetworkBytes))
                }
                DetailKeyValueRow("BG Data Source", app.backgroundDataSource)
                DetailKeyValueRow(
                    "Last Active",
                    if (app.lastTimeUsedMs > 0L) FormatUtils.formatTimeSec(app.lastTimeUsedMs) else "N/A"
                )
                DetailKeyValueRow("Category", if (app.isSystemApp) "System App" else "Installed App")
            }
        }
    }
}

@Composable
private fun DetailKeyValueRow(label: String, value: String) {
    val sem = LocalTelemetryColors.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        HorizontalDivider(color = sem.border.copy(alpha = 0.4f))
    }
}

@Composable
private fun MiniTag(label: String, color: androidx.compose.ui.graphics.Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}
