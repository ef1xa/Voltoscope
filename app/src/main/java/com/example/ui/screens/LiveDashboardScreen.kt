package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import com.example.telemetry.AppUsageTelemetry
import com.example.telemetry.RootState
import com.example.telemetry.TelemetryInsights
import com.example.ui.TelemetryUiState
import com.example.ui.components.AppMonogramAvatar
import com.example.ui.components.BentoHeaderPill
import com.example.ui.components.ChargerSpeedTesterCard
import com.example.ui.components.FormatUtils
import com.example.ui.components.HeroBatteryRing
import com.example.ui.components.ScallopedBadge
import com.example.ui.components.SevenCycleDrainSummaryCard
import com.example.ui.components.SoftAccentPill
import com.example.ui.components.StackedRatioBar
import com.example.ui.components.TelemetryCard
import com.example.ui.components.WavyDivider
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun LiveDashboardScreen(
    uiState: TelemetryUiState,
    oscilloscopeSamples: List<BatterySampleEntity>,
    sessionHistory: List<BatterySessionEntity>,
    onProbeRoot: () -> Unit,
    onTogglePause: () -> Unit,
    onToggleBgService: () -> Unit,
    onSelectSamplingInterval: (Long) -> Unit,
    onResetChargeSession: () -> Unit,
    onResetChargerPeak: () -> Unit,
    onOpenAlerts: () -> Unit,
    onOpenAppsTab: () -> Unit,
    onOpenHealthTab: () -> Unit,
    onOpenChartsTab: () -> Unit,
    onOpenKernelTab: () -> Unit,
    onSelectApp: (AppUsageTelemetry) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val snap = uiState.liveSnapshot
    val kernel = uiState.kernelSnapshot
    val settings = uiState.settings

    val activeAlertReason = remember(snap, settings) {
        if (!settings.alertsEnabled) null
        else when {
            snap.temperatureC >= settings.thermalThresholdC ->
                "Battery warm: ${FormatUtils.formatTemp(snap.temperatureC)} (limit ${settings.thermalThresholdC.toInt()}°C)"
            !snap.isCharging && abs(snap.currentMa) >= settings.highDrainThresholdMa ->
                "High drain: ${FormatUtils.formatSignedMa(snap.currentMa)}"
            settings.chargeTargetEnabled && snap.isCharging && snap.levelPercent >= settings.chargeTargetPercent ->
                "Charge target reached (${snap.levelPercent}%)"
            else -> null
        }
    }

    // Aggregate 24h used & charged percentages from sessions + active session
    val usedPct24h = remember(sessionHistory, snap.sessionLevelDelta, snap.isCharging) {
        val fromSessions = sessionHistory.filter { !it.isCharging }.sumOf { abs(it.levelDelta) }
        val activeDrain = if (!snap.isCharging) abs(snap.sessionLevelDelta) else 0
        (fromSessions + activeDrain).coerceAtLeast(abs(snap.sessionLevelDelta))
    }
    val chargedPct24h = remember(sessionHistory, snap.sessionLevelDelta, snap.isCharging) {
        val fromSessions = sessionHistory.filter { it.isCharging }.sumOf { abs(it.levelDelta) }
        val activeCharge = if (snap.isCharging) abs(snap.sessionLevelDelta) else 0
        fromSessions + activeCharge
    }

    val topApps = remember(uiState.appUsageList) {
        uiState.appUsageList
            .filter { !it.isSystemApp || it.estimatedMah > 20.0 }
            .sortedByDescending { it.estimatedMah }
            .take(3)
    }
    val totalAppsMah = remember(uiState.appUsageList) {
        uiState.appUsageList.sumOf { it.estimatedMah }.coerceAtLeast(snap.sessionMahDelta)
    }

    val maxTemp = remember(oscilloscopeSamples, snap.temperatureC) {
        oscilloscopeSamples.maxOfOrNull { it.temperatureC }?.coerceAtLeast(snap.temperatureC) ?: snap.temperatureC
    }
    val minTemp = remember(oscilloscopeSamples, snap.temperatureC) {
        oscilloscopeSamples.minOfOrNull { it.temperatureC }?.coerceAtMost(snap.temperatureC) ?: snap.temperatureC
    }
    val sevenCycleSummary = remember(sessionHistory) {
        TelemetryInsights.computeSevenCycleSummary(sessionHistory)
    }

    val totalDurationMs = snap.totalTimeMs.coerceAtLeast(1L).toFloat()
    val scrOnFrac = (snap.screenOnTimeMs / totalDurationMs).coerceIn(0f, 1f)
    val scrOffFrac = (snap.screenOffTimeMs / totalDurationMs).coerceIn(0f, 1f)

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Optional Active Alert Callout
        if (activeAlertReason != null) {
            item(key = "active_alert_banner") {
                val isChargeTarget = activeAlertReason.startsWith("Charge")
                val bannerColor = if (isChargeTarget) sem.emerald else sem.crimson
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("live_active_alert_banner")
                        .clickable { onOpenAlerts() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = "Active alert",
                            tint = bannerColor,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = activeAlertReason,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open alerts",
                            tint = bannerColor,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        // 1. HERO CARD: Battery info (Ring + Live Telemetry Summary + Used/Charged)
        item(key = "battery_info_hero") {
            TelemetryCard(contentPadding = PaddingValues(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Battery info",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    BentoHeaderPill(
                        label = if (snap.isCharging) "Charging" else "Discharging",
                        icon = Icons.Filled.BatteryChargingFull,
                        showChevron = true,
                        onClick = onOpenChartsTab
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    HeroBatteryRing(
                        levelPercent = snap.levelPercent,
                        isCharging = snap.isCharging,
                        sizeDp = 96.dp
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val sign = if (snap.currentMa > 0.5) "+" else ""
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s%.0f mA · %s%.2f W",
                                sign,
                                snap.currentMa,
                                sign,
                                snap.powerWatts
                            ),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (snap.isCharging) sem.emerald else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = String.format(
                                Locale.US,
                                "%.2f V · %.1f °C · %s",
                                snap.volts,
                                snap.temperatureC,
                                snap.pluggedSource
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = sem.surfaceElevated,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "Active %.1f%%/h · Idle %.1f%%/h",
                                    snap.activeRatePercentPerHr,
                                    snap.idleRatePercentPerHr
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                WavyDivider()
                Spacer(modifier = Modifier.height(12.dp))

                // Used vs Charged 2-column strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Used",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "-${usedPct24h}%",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(34.dp)
                            .background(sem.surfaceHighest)
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Charged",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "+${chargedPct24h}%",
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = sem.emerald
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                val totalFlow = (usedPct24h + chargedPct24h).coerceAtLeast(1).toFloat()
                val usedBarFrac = (usedPct24h / totalFlow).coerceIn(0.18f, 0.85f)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .weight(usedBarFrac)
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(sem.pillAccent)
                    )
                    Box(
                        modifier = Modifier
                            .weight((1f - usedBarFrac).coerceAtLeast(0.15f))
                            .height(8.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (chargedPct24h > 0) sem.emerald else sem.surfaceHighest
                            )
                    )
                }
            }
        }

        // 1b. Live Charger & Cable Speed Tester (shown automatically whenever plugged in)
        if (snap.isCharging || snap.pluggedSource != "Battery") {
            item(key = "overview_charger_tester") {
                ChargerSpeedTesterCard(
                    snapshot = snap,
                    protocol = kernel.chargerProtocol,
                    peakWatts = uiState.chargerTestPeakWatts,
                    peakAmps = uiState.chargerTestPeakAmps,
                    onResetPeak = onResetChargerPeak
                )
            }
        }

        // 2. ASYMMETRIC BENTO GRID: (Remaining + Battery Health) | (Current Session)
        item(key = "bento_session_health") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // LEFT COLUMN: Remaining + Battery Health
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Remaining Card with organic decorative dark corner accent
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, sem.border.copy(alpha = 0.75f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            Canvas(modifier = Modifier.matchParentSize()) {
                                drawCircle(
                                    color = sem.surfaceHighest.copy(alpha = 0.65f),
                                    radius = size.minDimension * 0.62f,
                                    center = Offset(size.width * 0.92f, size.height * 0.56f)
                                )
                            }
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(
                                    text = if (snap.isCharging) "Full in" else "Remaining",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                val etaText = when {
                                    snap.isCharging && snap.chargeTimeRemainingMs != null ->
                                        FormatUtils.formatDuration(snap.chargeTimeRemainingMs)
                                    !snap.isCharging && snap.estimatedDrainRemainingMs != null ->
                                        FormatUtils.formatDuration(snap.estimatedDrainRemainingMs)
                                    else -> "Calculating…"
                                }
                                Text(
                                    text = etaText,
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = JetBrainsMonoFamily,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // Battery Health Card with Material 3 Expressive scalloped badge
                    val healthPct = snap.healthPercent ?: 93
                    val fullMah = snap.fullChargeCapacityMah ?: 4650
                    val designMah = snap.designCapacityMah ?: 5000
                    val healthRating = when {
                        healthPct >= 90 -> "Excellent"
                        healthPct >= 80 -> "Good"
                        else -> "Fair"
                    }

                    TelemetryCard(
                        contentPadding = PaddingValues(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("overview_battery_health_card")
                            .clickable { onOpenHealthTab() }
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Battery health",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                contentDescription = "View health details",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        ScallopedBadge(sizeDp = 64.dp) {
                            Text(
                                text = buildAnnotatedString {
                                    withStyle(
                                        SpanStyle(
                                            fontSize = 20.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            fontFamily = JetBrainsMonoFamily
                                        )
                                    ) {
                                        append("$healthPct")
                                    }
                                    withStyle(SpanStyle(fontSize = 11.sp)) {
                                        append("%")
                                    }
                                },
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        SoftAccentPill(
                            text = "$fullMah of $designMah mAh",
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        Text(
                            text = healthRating,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = sem.surfaceElevated
                        ) {
                            Text(
                                text = snap.cycleCount?.let { "$it cycles" } ?: "Estimated",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                            )
                        }
                    }
                }

                // RIGHT COLUMN: Current Session (Tall Bento Card — auto-created when unplugging from charger)
                TelemetryCard(
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .testTag("current_session_card")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Current session",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = sem.surfaceElevated
                        ) {
                            Text(
                                text = "Auto",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Text(
                        text = if (snap.isCharging) "Charged" else "Used",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    val deltaSign = if (snap.sessionLevelDelta > 0) "+" else ""
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "$deltaSign${snap.sessionLevelDelta}%",
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontFamily = JetBrainsMonoFamily,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (snap.isCharging) sem.emerald else MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${snap.sessionMahDelta.roundToInt()} mAh",
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Total time",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = FormatUtils.formatDuration(snap.totalTimeMs),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontFamily = JetBrainsMonoFamily,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = FormatUtils.formatRatePercentPerHr(snap.sessionRatePercentPerHr),
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(12.dp))
                    WavyDivider()
                    Spacer(modifier = Modifier.height(12.dp))

                    StackedRatioBar(
                        primaryFraction = scrOnFrac,
                        secondaryFraction = scrOffFrac,
                        primaryColor = sem.pillAccent,
                        secondaryColor = sem.surfaceHighest,
                        heightDp = 7.dp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SessionBulletRow("Screen on", FormatUtils.formatDuration(snap.screenOnTimeMs), sem.pillAccent)
                        SessionBulletRow("Screen off", FormatUtils.formatDuration(snap.screenOffTimeMs), sem.mutedText)
                        SessionBulletRow("Deep sleep", FormatUtils.formatDuration(snap.deepSleepMs), sem.emerald)
                        SessionBulletRow("Awake", FormatUtils.formatDuration(snap.awakeScreenOffMs), sem.crimson)
                    }
                }
            }
        }

        // 3. SIDE-BY-SIDE LIVE METRIC CARDS: Electric Current (W/V/A/mA) & Temperature (°C)
        item(key = "live_electrical_metrics") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Electric Current Card
                TelemetryCard(
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenChartsTab() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Electric current",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open sessions",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontSize = 23.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = JetBrainsMonoFamily
                                )
                            ) {
                                append(String.format(Locale.US, "%.0f", abs(snap.currentMa)))
                            }
                            withStyle(
                                SpanStyle(
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                append(" mA")
                            }
                        },
                        color = if (snap.isCharging) sem.emerald else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.2f W · %.2f V",
                            abs(snap.powerWatts),
                            snap.volts
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = String.format(
                            Locale.US,
                            "Avg %.0f mA · %.2f A",
                            abs(snap.averageCurrentMa),
                            abs(snap.amps)
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = sem.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Battery Temperature Card
                TelemetryCard(
                    contentPadding = PaddingValues(16.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onOpenAlerts() }
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Battery temp",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                            contentDescription = "Open thermal alerts",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontSize = 23.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    fontFamily = JetBrainsMonoFamily
                                )
                            ) {
                                append(String.format(Locale.US, "%.1f", snap.temperatureC))
                            }
                            withStyle(
                                SpanStyle(
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            ) {
                                append(" °C")
                            }
                        },
                        color = if (snap.temperatureC >= 40.0) sem.crimson else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = String.format(Locale.US, "Max %.1f° · Min %.1f°", maxTemp, minTemp),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Thermal: ${snap.thermalStatusLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = sem.mutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 4. INLINE APP USAGE BENTO CARD (Top 3 Apps with Thin Progress Bars)
        item(key = "inline_app_usage") {
            TelemetryCard(contentPadding = PaddingValues(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column {
                        Text(
                            text = "App usage",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        fontFamily = JetBrainsMonoFamily
                                    )
                                ) {
                                    append("${totalAppsMah.roundToInt()}")
                                }
                                withStyle(
                                    SpanStyle(
                                        fontSize = 13.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                ) {
                                    append(" mAh")
                                }
                            },
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    BentoHeaderPill(
                        label = "Current session",
                        icon = Icons.Outlined.Schedule,
                        showChevron = true,
                        onClick = onOpenAppsTab,
                        modifier = Modifier.testTag("dashboard_open_apps_button")
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (topApps.isEmpty()) {
                    Text(
                        text = "Open the Apps tab to grant Usage Access or inspect per-app battery drain.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val maxAppMah = topApps.maxOf { it.estimatedMah }.coerceAtLeast(1.0)
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        topApps.forEach { app ->
                            val ratio = (app.estimatedMah / maxAppMah).toFloat().coerceIn(0.06f, 1f)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        onSelectApp(app)
                                        onOpenAppsTab()
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                AppMonogramAvatar(
                                    appName = app.appName,
                                    packageName = app.packageName,
                                    modifier = Modifier.size(34.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = app.appName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%.0f mAh • %.1f%%",
                                                app.estimatedMah,
                                                app.estimatedPercent
                                            ),
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(sem.surfaceHighest)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth(ratio)
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(
                                                    if (app.hasActiveWakelock) sem.crimson else sem.pillAccent
                                                )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // 5. WAKELOCKS & ROOT TELEMETRY GLANCE CARD (Clean Bento Style)
        item(key = "wakelocks_glance") {
            val activeLocks = kernel.activeWakelockCount
            TelemetryCard(
                contentPadding = PaddingValues(18.dp),
                modifier = Modifier
                    .testTag("live_inspect_wakelocks_button")
                    .clickable { onOpenKernelTab() }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Wakelocks & Alarms",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = "Inspect wakelocks",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(sem.surfaceElevated),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.LockOpen,
                            contentDescription = null,
                            tint = if (activeLocks > 0) sem.crimson else sem.emerald,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (activeLocks > 0) "$activeLocks active wakelocks" else "No active wakelocks",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${kernel.totalAlarmWakeups} alarm wakeups • Awake screen off ${FormatUtils.formatDuration(snap.awakeScreenOffMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                val topLock = kernel.activeUserspaceWakelocks.firstOrNull()
                if (topLock != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = sem.surfaceElevated,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${topLock.tag} (${topLock.packageName})",
                                style = MaterialTheme.typography.bodySmall,
                                color = sem.crimson,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = FormatUtils.formatDuration(topLock.heldDurationMs),
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // SECTION LABEL: Statistics
        item(key = "statistics_section_label") {
            Text(
                text = "Statistics",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(start = 6.dp, top = 6.dp, bottom = 2.dp)
            )
        }

        // 5b. 7-CYCLE CHARGING & SCREEN-OFF DRAIN SUMMARY
        item(key = "overview_seven_cycle_summary") {
            SevenCycleDrainSummaryCard(summary = sevenCycleSummary)
        }

        // 6. HISTORY SUMMARY CARD (Charged vs Discharged + Sessions)
        item(key = "history_summary_card") {
            val totalCharged = remember(sessionHistory) {
                sessionHistory.filter { it.isCharging }.sumOf { abs(it.levelDelta) }
            }
            val totalDischarged = remember(sessionHistory) {
                sessionHistory.filter { !it.isCharging }.sumOf { abs(it.levelDelta) }
            }

            TelemetryCard(contentPadding = PaddingValues(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "History",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    BentoHeaderPill(
                        label = "All sessions",
                        icon = Icons.Outlined.Schedule,
                        showChevron = true,
                        onClick = onOpenChartsTab
                    )
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Inset 3-column dark charcoal summary box
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = sem.surfaceElevated,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 14.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        HistorySummaryColumn(
                            label = "Charged",
                            value = "$totalCharged%",
                            valueColor = sem.emerald,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(sem.surfaceHighest)
                        )
                        HistorySummaryColumn(
                            label = "Discharged",
                            value = "$totalDischarged%",
                            valueColor = sem.crimson,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(30.dp)
                                .background(sem.surfaceHighest)
                        )
                        HistorySummaryColumn(
                            label = "Sessions",
                            value = "${sessionHistory.size}",
                            valueColor = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 7. COMPACT QUICK CONTROLS STRIP (Background Monitoring & Root Status)
        item(key = "quick_controls_footer") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(
                        1.dp,
                        if (uiState.isBgServiceRunning) sem.emerald.copy(alpha = 0.45f) else sem.border
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("bg_logger_toggle_button")
                        .clickable { onToggleBgService() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.NotificationsActive,
                            contentDescription = "Toggle background monitoring",
                            tint = if (uiState.isBgServiceRunning) sem.emerald else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "BG Monitor",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (uiState.isBgServiceRunning) "Active" else "Off • Tap to start",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (uiState.isBgServiceRunning) sem.emerald else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                val rootAccent = when (uiState.rootInfo.state) {
                    RootState.GRANTED -> sem.emerald
                    RootState.CHECKING -> sem.amber
                    RootState.UNAVAILABLE -> sem.mutedText
                }
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, sem.border),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("root_status_badge")
                        .clickable {
                            if (uiState.rootInfo.state == RootState.GRANTED) onOpenKernelTab()
                            else onProbeRoot()
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(rootAccent)
                        )
                        Column {
                            Text(
                                text = "Root Access",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = when (uiState.rootInfo.state) {
                                    RootState.GRANTED -> "Granted (su)"
                                    RootState.CHECKING -> "Checking…"
                                    RootState.UNAVAILABLE -> "Tap to request"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = rootAccent
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionBulletRow(
    label: String,
    value: String,
    dotColor: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun HistorySummaryColumn(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = valueColor
        )
    }
}
