package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ActiveSessionCheckpointStore
import com.example.data.BatterySampleEntity
import com.example.data.BatterySessionEntity
import com.example.ui.components.FormatUtils
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

private enum class SessionChartMetric(val label: String, val unit: String) {
    LEVEL("Level", "%"),
    MAH("mAh", "mAh"),
    POWER("Power", "W"),
    CURRENT("Current", "mA"),
    TEMP("Temp", "°C"),
    VOLTAGE("Voltage", "V")
}

@Composable
fun SessionDetailScreen(
    session: BatterySessionEntity,
    samples: List<BatterySampleEntity>,
    isLoading: Boolean,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val sessionAccent = if (session.isCharging) sem.emerald else sem.cyan
    val deltaSign = if (session.levelDelta > 0) "+" else ""
    var selectedMetric by remember(session.id) { mutableStateOf(SessionChartMetric.LEVEL) }
    var scrubbedIndex by remember(session.id, samples.size) { mutableIntStateOf(-1) }

    BackHandler { onClose() }

    // Downsample smoothly to <= 180 points for silky 60fps Canvas drawing while preserving endpoints
    val plotSamples = remember(samples, session.id) {
        val raw = if (samples.size >= 2) {
            samples
        } else {
            // Summary fallback curve for legacy sessions recorded before sample capture
            listOf(
                BatterySampleEntity(
                    timestampMs = session.startTimeMs,
                    currentMa = session.avgCurrentMa,
                    powerWatts = session.avgPowerWatts,
                    voltageMv = if (session.isCharging) 3800 else 4150,
                    temperatureC = session.avgTempC,
                    levelPercent = session.startLevel,
                    isCharging = session.isCharging,
                    isScreenOn = true,
                    deepSleepPercent = 0f,
                    avgCpuMhz = 0,
                    activeWakelockCount = 0
                ),
                BatterySampleEntity(
                    timestampMs = session.endTimeMs.coerceAtLeast(session.startTimeMs + 1000L),
                    currentMa = session.avgCurrentMa,
                    powerWatts = session.avgPowerWatts,
                    voltageMv = if (session.isCharging) 4250 else 3750,
                    temperatureC = session.maxTempC.coerceAtLeast(session.avgTempC),
                    levelPercent = session.endLevel,
                    isCharging = session.isCharging,
                    isScreenOn = true,
                    deepSleepPercent = 0f,
                    avgCpuMhz = 0,
                    activeWakelockCount = 0
                )
            )
        }
        if (raw.size <= 180) {
            raw
        } else {
            val step = (raw.size - 1).toDouble() / 179.0
            List(180) { i -> raw[(i * step).roundToInt().coerceIn(0, raw.lastIndex)] }
        }
    }

    val isSyntheticFallback = samples.size < 2

    val cumulativeMahSeries = remember(plotSamples, session.mahDelta, session.id) {
        computeCumulativeMahSeries(plotSamples, session.mahDelta)
    }

    val metricColor = when (selectedMetric) {
        SessionChartMetric.LEVEL -> sessionAccent
        SessionChartMetric.MAH -> sem.amber
        SessionChartMetric.POWER -> sem.emerald
        SessionChartMetric.CURRENT -> sem.cyan
        SessionChartMetric.TEMP -> sem.crimson
        SessionChartMetric.VOLTAGE -> sem.violet
    }

    val activeSample = plotSamples.getOrNull(scrubbedIndex)
    val activeSampleIndex = if (scrubbedIndex in plotSamples.indices) scrubbedIndex else plotSamples.lastIndex

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // 1. Session Summary Header Card
        item(key = "session_detail_header") {
            TelemetryCard(accentGlow = sessionAccent) {
                val isLiveSession = session.id == ActiveSessionCheckpointStore.ACTIVE_SESSION_ID
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPillBadge(
                        label = when {
                            isLiveSession && session.isCharging -> "LIVE • Charging • ${session.pluggedSource}"
                            isLiveSession -> "LIVE • Discharging"
                            session.isCharging -> "Charging • ${session.pluggedSource}"
                            else -> "Discharging Session"
                        },
                        color = sessionAccent
                    )
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.testTag("close_session_detail_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close session detail",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "${session.startLevel}% → ${session.endLevel}% ($deltaSign${session.levelDelta}%)",
                    style = MaterialTheme.typography.headlineSmall.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = sessionAccent
                )
                Spacer(modifier = Modifier.height(4.dp))
                val endLabel = if (isLiveSession) "Now" else FormatUtils.formatTimeMin(session.endTimeMs)
                Text(
                    text = "${FormatUtils.formatDateTimeShort(session.startTimeMs)} – $endLabel • ${FormatUtils.formatMah(session.mahDelta)} • ${FormatUtils.formatRatePercentPerHr(session.ratePercentPerHr)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(sem.surfaceElevated.copy(alpha = 0.7f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    DetailStatCol("Duration", FormatUtils.formatDuration(session.durationMs), MaterialTheme.colorScheme.onSurface)
                    DetailStatCol("Screen On", FormatUtils.formatDuration(session.screenOnMs), sem.cyan)
                    DetailStatCol("Screen Off", FormatUtils.formatDuration(session.screenOffMs), MaterialTheme.colorScheme.onSurfaceVariant)
                    DetailStatCol("Deep Sleep", FormatUtils.formatDuration(session.deepSleepMs), sem.emerald)
                }
            }
        }

        // 2. Interactive Multi-Metric Graph Card
        item(key = "session_detail_graph") {
            TelemetryCard(accentGlow = metricColor) {
                SectionHeader(
                    title = "Session Telemetry Graph",
                    subtitle = if (isSyntheticFallback) {
                        "Summary view — point-by-point samples record on new sessions"
                    } else {
                        "${samples.size} pts • tap or drag graph to inspect"
                    },
                    icon = Icons.AutoMirrored.Filled.ShowChart,
                    accentColor = metricColor
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Metric switcher chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SessionChartMetric.entries.forEach { metric ->
                        val chipColor = when (metric) {
                            SessionChartMetric.LEVEL -> sessionAccent
                            SessionChartMetric.MAH -> sem.amber
                            SessionChartMetric.POWER -> sem.emerald
                            SessionChartMetric.CURRENT -> sem.cyan
                            SessionChartMetric.TEMP -> sem.crimson
                            SessionChartMetric.VOLTAGE -> sem.violet
                        }
                        FilterChip(
                            selected = selectedMetric == metric,
                            onClick = { selectedMetric = metric },
                            label = { Text(metric.label, style = MaterialTheme.typography.labelMedium) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = chipColor.copy(alpha = 0.18f),
                                selectedLabelColor = chipColor
                            ),
                            modifier = Modifier.testTag("session_chart_metric_${metric.name.lowercase(Locale.US)}")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Scrub readout banner
                val inspectPoint = activeSample ?: plotSamples.lastOrNull()
                val inspectMah = cumulativeMahSeries.getOrNull(activeSampleIndex) ?: 0.0
                if (inspectPoint != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(sem.surfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (activeSample != null) {
                                    "At ${FormatUtils.formatTimeSec(inspectPoint.timestampMs)}"
                                } else {
                                    "Session End • ${FormatUtils.formatTimeMin(inspectPoint.timestampMs)}"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatMetricValue(
                                    sample = inspectPoint,
                                    metric = selectedMetric,
                                    cumulativeMah = inspectMah,
                                    isCharging = session.isCharging
                                ),
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = JetBrainsMonoFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = metricColor
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%d%% · %.0f mAh · %.2f W",
                                    inspectPoint.levelPercent,
                                    inspectMah,
                                    abs(inspectPoint.powerWatts)
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = String.format(
                                    Locale.US,
                                    "%.0f mA · %.3f V · %.1f°C",
                                    abs(inspectPoint.currentMa),
                                    inspectPoint.voltageMv / 1000.0,
                                    inspectPoint.temperatureC
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = metricColor,
                            strokeWidth = 2.5.dp
                        )
                    }
                } else {
                    InteractiveSessionLineChart(
                        samples = plotSamples,
                        cumulativeMahSeries = cumulativeMahSeries,
                        metric = selectedMetric,
                        lineColor = metricColor,
                        gridColor = sem.border.copy(alpha = 0.45f),
                        labelColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        selectedIndex = scrubbedIndex,
                        onSelectIndex = { scrubbedIndex = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("session_detail_canvas_graph")
                    )
                }
            }
        }

        // 3. Detailed Electrical & Thermal Stats Card
        item(key = "session_detail_stats") {
            TelemetryCard {
                SectionHeader(
                    title = "Electrical & Thermal Summary",
                    subtitle = if (session.isCharging) "Active charging phase statistics" else "Discharge session statistics",
                    icon = Icons.Filled.ElectricBolt,
                    accentColor = sem.amber
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricTile(
                        label = "Avg Power",
                        value = String.format(Locale.US, "%.2f W", abs(session.avgPowerWatts)),
                        color = sem.emerald,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricTile(
                        label = "Peak Power",
                        value = String.format(Locale.US, "%.2f W", session.peakPowerWatts),
                        color = sem.cyan,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricTile(
                        label = "Avg Current",
                        value = String.format(Locale.US, "%.0f mA", abs(session.avgCurrentMa)),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricTile(
                        label = "Peak Current",
                        value = String.format(Locale.US, "%.2f A", session.peakAmps),
                        color = sem.violet,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = sem.border.copy(alpha = 0.45f))
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SummaryMetricTile(
                        label = "Avg Temp",
                        value = String.format(Locale.US, "%.1f °C", session.avgTempC),
                        color = sem.amber,
                        modifier = Modifier.weight(1f)
                    )
                    SummaryMetricTile(
                        label = "Max Temp",
                        value = String.format(Locale.US, "%.1f °C", session.maxTempC),
                        color = if (session.maxTempC >= 42.0) sem.crimson else sem.amber,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractiveSessionLineChart(
    samples: List<BatterySampleEntity>,
    cumulativeMahSeries: List<Double>,
    metric: SessionChartMetric,
    lineColor: Color,
    gridColor: Color,
    labelColor: Color,
    selectedIndex: Int,
    onSelectIndex: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val values = remember(samples, cumulativeMahSeries, metric) {
        samples.indices.map { i ->
            extractMetricValue(samples[i], metric, cumulativeMahSeries.getOrElse(i) { 0.0 })
        }
    }
    val rawMin = values.minOrNull() ?: 0.0
    val rawMax = values.maxOrNull() ?: 100.0
    val (yMin, yMax) = remember(rawMin, rawMax, metric) {
        when (metric) {
            SessionChartMetric.LEVEL -> {
                if (rawMax - rawMin >= 45.0 || (rawMax >= 85.0 && rawMin <= 15.0)) {
                    0.0 to 100.0
                } else {
                    val lo = (floor((rawMin - 5.0) / 10.0) * 10.0).coerceIn(0.0, 90.0)
                    val hi = (ceil((rawMax + 5.0) / 10.0) * 10.0).coerceIn(lo + 10.0, 100.0)
                    lo to hi
                }
            }
            SessionChartMetric.MAH -> {
                val hi = (rawMax * 1.12).coerceAtLeast(10.0)
                0.0 to hi
            }
            SessionChartMetric.POWER, SessionChartMetric.CURRENT -> {
                val hi = (rawMax * 1.12).coerceAtLeast(rawMin + 1.0)
                0.0 to hi
            }
            SessionChartMetric.TEMP -> {
                val lo = (rawMin - 2.0).coerceAtLeast(0.0)
                val hi = (rawMax + 2.0).coerceAtLeast(lo + 4.0)
                lo to hi
            }
            SessionChartMetric.VOLTAGE -> {
                val lo = (rawMin - 0.1).coerceAtLeast(2.5)
                val hi = (rawMax + 0.1).coerceAtLeast(lo + 0.2)
                lo to hi
            }
        }
    }
    val yMid = (yMin + yMax) / 2.0

    val startTs = samples.firstOrNull()?.timestampMs ?: 0L
    val endTs = samples.lastOrNull()?.timestampMs ?: startTs
    val midTs = startTs + (endTs - startTs) / 2L

    Column(modifier = modifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Y-axis scale labels aligned with Canvas top/mid/bottom gridlines (8.dp inset)
            Column(
                modifier = Modifier
                    .height(196.dp)
                    .padding(end = 8.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = formatAxisTick(yMax, metric),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = labelColor
                )
                Text(
                    text = formatAxisTick(yMid, metric),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = labelColor
                )
                Text(
                    text = formatAxisTick(yMin, metric),
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                    color = labelColor
                )
            }

            // Interactive Canvas with time-accurate touch/drag scrubbing
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(196.dp)
                    .pointerInput(samples, startTs, endTs) {
                        detectTapGestures { offset ->
                            if (samples.size >= 2 && size.width > 0) {
                                val frac = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                                onSelectIndex(findNearestSampleIndexByTime(samples, startTs, endTs, frac))
                            }
                        }
                    }
                    .pointerInput(samples, startTs, endTs) {
                        detectHorizontalDragGestures { change, _ ->
                            if (samples.size >= 2 && size.width > 0) {
                                val frac = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                                onSelectIndex(findNearestSampleIndexByTime(samples, startTs, endTs, frac))
                            }
                        }
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    // Align gridlines with vertical centers of top/bottom Y-axis labelSmall text (~8.dp)
                    val padTop = 8.dp.toPx()
                    val padBottom = 8.dp.toPx()
                    val chartH = (h - padTop - padBottom).coerceAtLeast(1f)
                    val span = (yMax - yMin).coerceAtLeast(0.001)

                    // Horizontal dashed gridlines
                    val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                    listOf(0f, 0.5f, 1f).forEach { frac ->
                        val y = padTop + chartH * frac
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.5f,
                            pathEffect = dashEffect
                        )
                    }

                    if (samples.size >= 2) {
                        val timeSpan = (endTs - startTs).coerceAtLeast(1L).toDouble()
                        val points = samples.indices.map { i ->
                            val xFrac = ((samples[i].timestampMs - startTs) / timeSpan).toFloat().coerceIn(0f, 1f)
                            val yNorm = ((values[i] - yMin) / span).toFloat().coerceIn(0f, 1f)
                            Offset(x = xFrac * w, y = padTop + chartH * (1f - yNorm))
                        }

                        val strokePath = Path().apply {
                            moveTo(points.first().x, points.first().y)
                            for (i in 1 until points.size) {
                                val prev = points[i - 1]
                                val curr = points[i]
                                val midX = (prev.x + curr.x) / 2f
                                cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                            }
                        }

                        val fillPath = Path().apply {
                            addPath(strokePath)
                            lineTo(points.last().x, padTop + chartH)
                            lineTo(points.first().x, padTop + chartH)
                            close()
                        }

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.01f)),
                                startY = padTop,
                                endY = padTop + chartH
                            )
                        )

                        drawPath(
                            path = strokePath,
                            color = lineColor,
                            style = Stroke(
                                width = 4.5f,
                                cap = StrokeCap.Round,
                                join = StrokeJoin.Round
                            )
                        )

                        // Highlight selected or latest point
                        val idx = if (selectedIndex in points.indices) selectedIndex else points.lastIndex
                        val pt = points[idx]
                        if (selectedIndex in points.indices) {
                            drawLine(
                                color = lineColor.copy(alpha = 0.55f),
                                start = Offset(pt.x, padTop),
                                end = Offset(pt.x, padTop + chartH),
                                strokeWidth = 2f
                            )
                        }
                        drawCircle(color = lineColor.copy(alpha = 0.25f), radius = 12f, center = pt)
                        drawCircle(color = lineColor, radius = 6f, center = pt)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))

        // X-axis clock ticks
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 46.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = FormatUtils.formatTimeMin(startTs),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = labelColor
            )
            Text(
                text = FormatUtils.formatTimeMin(midTs),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = labelColor
            )
            Text(
                text = FormatUtils.formatTimeMin(endTs),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                color = labelColor
            )
        }
    }
}

private fun findNearestSampleIndexByTime(
    samples: List<BatterySampleEntity>,
    startTs: Long,
    endTs: Long,
    xFraction: Float
): Int {
    if (samples.size <= 1) return 0
    val span = (endTs - startTs).coerceAtLeast(1L)
    val targetTs = startTs + (xFraction.coerceIn(0f, 1f) * span.toDouble()).toLong()
    var lo = 0
    var hi = samples.lastIndex
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (samples[mid].timestampMs < targetTs) lo = mid + 1 else hi = mid
    }
    if (lo > 0) {
        val dCurr = abs(samples[lo].timestampMs - targetTs)
        val dPrev = abs(samples[lo - 1].timestampMs - targetTs)
        if (dPrev < dCurr) return lo - 1
    }
    return lo
}

private fun computeCumulativeMahSeries(
    samples: List<BatterySampleEntity>,
    sessionTotalMah: Double
): List<Double> {
    if (samples.isEmpty()) return emptyList()
    val raw = MutableList(samples.size) { 0.0 }
    val totalLevelDelta = abs(samples.last().levelPercent - samples.first().levelPercent)
    val estMahPerPercent = if (totalLevelDelta >= 2 && sessionTotalMah > 10.0) {
        sessionTotalMah / totalLevelDelta.toDouble()
    } else 45.0

    for (i in 1 until samples.size) {
        val dtMs = (samples[i].timestampMs - samples[i - 1].timestampMs).coerceAtLeast(0L)
        val dtHours = dtMs / 3_600_000.0
        val stepMah = if (dtMs > 120_000L) {
            // Long screen-off / deep-sleep gap: never multiply active-use endpoint mA across hours of sleep.
            // Use actual battery % change across the gap, or a conservative idle current when % stayed flat.
            val dLevel = abs(samples[i].levelPercent - samples[i - 1].levelPercent)
            if (dLevel > 0) {
                dLevel * estMahPerPercent
            } else {
                val idleMa = minOf(abs(samples[i - 1].currentMa), abs(samples[i].currentMa), 30.0)
                idleMa * dtHours
            }
        } else {
            val avgMa = (abs(samples[i - 1].currentMa) + abs(samples[i].currentMa)) / 2.0
            avgMa * dtHours
        }
        raw[i] = raw[i - 1] + stepMah
    }
    val rawTotal = raw.lastOrNull() ?: 0.0
    val targetTotal = sessionTotalMah.coerceAtLeast(0.0)
    return when {
        targetTotal > 0.5 && rawTotal > 0.5 -> {
            val scale = targetTotal / rawTotal
            raw.map { it * scale }
        }
        targetTotal > 0.5 && samples.size >= 2 -> {
            val startTs = samples.first().timestampMs
            val span = (samples.last().timestampMs - startTs).coerceAtLeast(1L).toDouble()
            samples.map { sample ->
                val frac = ((sample.timestampMs - startTs) / span).coerceIn(0.0, 1.0)
                targetTotal * frac
            }
        }
        else -> raw
    }
}

private fun extractMetricValue(
    sample: BatterySampleEntity,
    metric: SessionChartMetric,
    cumulativeMah: Double
): Double = when (metric) {
    SessionChartMetric.LEVEL -> sample.levelPercent.toDouble()
    SessionChartMetric.MAH -> cumulativeMah
    SessionChartMetric.POWER -> abs(sample.powerWatts)
    SessionChartMetric.CURRENT -> abs(sample.currentMa)
    SessionChartMetric.TEMP -> sample.temperatureC
    SessionChartMetric.VOLTAGE -> sample.voltageMv / 1000.0
}

private fun formatMetricValue(
    sample: BatterySampleEntity,
    metric: SessionChartMetric,
    cumulativeMah: Double,
    isCharging: Boolean
): String = when (metric) {
    SessionChartMetric.LEVEL -> "${sample.levelPercent}%"
    SessionChartMetric.MAH -> {
        val sign = if (cumulativeMah < 0.5) "" else if (isCharging) "+" else "-"
        "$sign${FormatUtils.formatMah(cumulativeMah)}"
    }
    SessionChartMetric.POWER -> String.format(Locale.US, "%.2f W", abs(sample.powerWatts))
    SessionChartMetric.CURRENT -> String.format(Locale.US, "%.0f mA", abs(sample.currentMa))
    SessionChartMetric.TEMP -> String.format(Locale.US, "%.1f °C", sample.temperatureC)
    SessionChartMetric.VOLTAGE -> String.format(Locale.US, "%.3f V", sample.voltageMv / 1000.0)
}

private fun formatAxisTick(value: Double, metric: SessionChartMetric): String = when (metric) {
    SessionChartMetric.LEVEL -> "${value.roundToInt()}%"
    SessionChartMetric.MAH -> if (value >= 1000.0) {
        String.format(Locale.US, "%.1fk", value / 1000.0)
    } else {
        String.format(Locale.US, "%.0f", value)
    }
    SessionChartMetric.POWER -> String.format(Locale.US, "%.0fW", value)
    SessionChartMetric.CURRENT -> String.format(Locale.US, "%.0f", value)
    SessionChartMetric.TEMP -> String.format(Locale.US, "%.0f°", value)
    SessionChartMetric.VOLTAGE -> String.format(Locale.US, "%.2fV", value)
}

@Composable
private fun DetailStatCol(label: String, value: String, color: Color) {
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

@Composable
private fun SummaryMetricTile(
    label: String,
    value: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(sem.surfaceElevated.copy(alpha = 0.7f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = color
        )
    }
}
