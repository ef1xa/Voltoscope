package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.BatterySampleEntity
import com.example.telemetry.CpuCoreInfo
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Builds a clockwise rounded-square path starting at top-center (12 o'clock)
 * so progress sweeps cleanly around all four rounded corners.
 */
private fun buildClockwiseRoundedSquarePath(
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float
): Path {
    val r = radius.coerceAtMost(min(right - left, bottom - top) / 2f)
    val midX = (left + right) / 2f
    return Path().apply {
        moveTo(midX, top)
        lineTo(right - r, top)
        arcTo(Rect(right - 2 * r, top, right, top + 2 * r), -90f, 90f, false)
        lineTo(right, bottom - r)
        arcTo(Rect(right - 2 * r, bottom - 2 * r, right, bottom), 0f, 90f, false)
        lineTo(left + r, bottom)
        arcTo(Rect(left, bottom - 2 * r, left + 2 * r, bottom), 90f, 90f, false)
        lineTo(left, top + r)
        arcTo(Rect(left, top, left + 2 * r, top + 2 * r), 180f, 90f, false)
        lineTo(midX, top)
    }
}

/**
 * Rounded-square battery percentage gauge with smooth clockwise perimeter progress.
 */
@Composable
fun HeroBatteryRing(
    levelPercent: Int,
    isCharging: Boolean,
    sizeDp: Dp = 94.dp,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val strokeColor = if (isCharging) sem.emerald else sem.pillAccent
    val animatedFraction by animateFloatAsState(
        targetValue = (levelPercent / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 200f),
        label = "hero_square_ring"
    )

    Box(
        modifier = modifier
            .size(sizeDp)
            .semantics { contentDescription = "Battery $levelPercent percent" },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.5.dp.toPx()
            val inset = strokePx / 2f + 2.dp.toPx()
            val cornerR = 24.dp.toPx()

            val fullPath = buildClockwiseRoundedSquarePath(
                left = inset,
                top = inset,
                right = size.width - inset,
                bottom = size.height - inset,
                radius = cornerR
            )

            // Rounded-square background track
            drawPath(
                path = fullPath,
                color = sem.surfaceHighest,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            // Active clockwise progress sweep around rounded-square perimeter
            if (animatedFraction > 0.01f) {
                val measure = PathMeasure().apply { setPath(fullPath, false) }
                val progressPath = Path()
                measure.getSegment(0f, measure.length * animatedFraction, progressPath, true)
                drawPath(
                    path = progressPath,
                    color = strokeColor,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }

        Text(
            text = buildAnnotatedString {
                withStyle(
                    SpanStyle(
                        fontSize = 24.sp,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = JetBrainsMonoFamily
                    )
                ) {
                    append("$levelPercent")
                }
                withStyle(
                    SpanStyle(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                ) {
                    append("%")
                }
            },
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * Hero discharge/charge curve with translucent fill, current hollow dot marker,
 * and dashed rightward projection line (or vertical bar mode when toggled).
 */
@Composable
fun HeroBatteryProjectionChart(
    samples: List<BatterySampleEntity>,
    currentLevel: Int,
    isCharging: Boolean,
    showBarMode: Boolean,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val surfaceBg = MaterialTheme.colorScheme.surface
    val lineColor = if (isCharging) sem.emerald else sem.pillAccent

    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(84.dp)
            .semantics { contentDescription = "Battery level curve with estimated projection" }
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val levels = if (samples.size >= 2) {
            samples.takeLast(24).map { it.levelPercent.toFloat() }
        } else {
            listOf((currentLevel + 6).coerceAtMost(100).toFloat(), currentLevel.toFloat())
        }

        val minL = (levels.min() - 12f).coerceAtLeast(0f)
        val maxL = (levels.max() + 10f).coerceAtMost(100f)
        val span = (maxL - minL).coerceAtLeast(18f)

        if (showBarMode) {
            val bars = levels.takeLast(12)
            val gap = 5.dp.toPx()
            val barW = ((w - gap * (bars.size - 1)) / bars.size.coerceAtLeast(1)).coerceAtLeast(6.dp.toPx())
            bars.forEachIndexed { i, lvl ->
                val x = i * (barW + gap)
                val norm = ((lvl - minL) / span).coerceIn(0.14f, 1f)
                val barH = h * norm
                drawRoundRect(
                    color = if (i == bars.lastIndex) lineColor else sem.surfaceHighest,
                    topLeft = Offset(x, h - barH),
                    size = Size(barW, barH),
                    cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                )
            }
            return@Canvas
        }

        // Split width: 65% actual history, 35% dashed estimated projection
        val historyWidth = w * 0.66f
        val stepX = historyWidth / (levels.size - 1).coerceAtLeast(1)

        val points = levels.mapIndexed { idx, lvl ->
            val x = idx * stepX
            val y = (h - ((lvl - minL) / span) * (h * 0.82f) - h * 0.08f).coerceIn(6f, h - 6f)
            Offset(x, y)
        }

        val linePath = Path()
        val fillPath = Path()
        linePath.moveTo(points.first().x, points.first().y)
        fillPath.moveTo(points.first().x, h)
        fillPath.lineTo(points.first().x, points.first().y)

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val midX = (prev.x + curr.x) / 2f
            linePath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
            fillPath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
        }
        fillPath.lineTo(points.last().x, h)
        fillPath.close()

        // Subtle charcoal translucent fill under actual curve
        drawPath(
            path = fillPath,
            brush = Brush.verticalGradient(
                colors = listOf(
                    lineColor.copy(alpha = 0.16f),
                    lineColor.copy(alpha = 0.03f)
                ),
                startY = 0f,
                endY = h
            )
        )

        // Crisp actual line
        drawPath(
            path = linePath,
            color = lineColor,
            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        // Dashed projection line into the future
        val lastPt = points.last()
        val projectedEndY = if (isCharging) {
            (lastPt.y - h * 0.28f).coerceAtLeast(8f)
        } else {
            (lastPt.y + h * 0.22f).coerceAtMost(h - 8f)
        }
        drawLine(
            color = lineColor.copy(alpha = 0.72f),
            start = lastPt,
            end = Offset(w, projectedEndY),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(9f, 9f), 0f)
        )

        // Hollow live marker dot on current position
        drawCircle(
            color = surfaceBg,
            radius = 5.5.dp.toPx(),
            center = lastPt
        )
        drawCircle(
            color = lineColor,
            radius = 5.5.dp.toPx(),
            center = lastPt,
            style = Stroke(width = 2.2.dp.toPx())
        )
    }
}

/**
 * Clean bottom-edge white sparkline for the side-by-side Electric Current & Temperature bento cards.
 */
@Composable
fun MiniSparklineCanvas(
    values: List<Double>,
    lineColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(34.dp)
    ) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas

        val pts = if (values.size >= 2) values.takeLast(20) else listOf(0.5, 0.52, 0.48, 0.55)
        val minV = pts.min()
        val maxV = pts.max()
        val span = (maxV - minV).coerceAtLeast(0.5)
        val stepX = w / (pts.size - 1).coerceAtLeast(1)

        val offsets = pts.mapIndexed { idx, v ->
            val x = idx * stepX
            val norm = ((v - minV) / span).toFloat().coerceIn(0f, 1f)
            val y = h - 4.dp.toPx() - norm * (h - 8.dp.toPx())
            Offset(x, y)
        }

        val path = Path()
        val fill = Path()
        path.moveTo(offsets.first().x, offsets.first().y)
        fill.moveTo(offsets.first().x, h)
        fill.lineTo(offsets.first().x, offsets.first().y)

        for (i in 1 until offsets.size) {
            val p = offsets[i - 1]
            val c = offsets[i]
            val midX = (p.x + c.x) / 2f
            path.cubicTo(midX, p.y, midX, c.y, c.x, c.y)
            fill.cubicTo(midX, p.y, midX, c.y, c.x, c.y)
        }
        fill.lineTo(offsets.last().x, h)
        fill.close()

        drawPath(
            path = fill,
            brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.14f), Color.Transparent),
                startY = 0f,
                endY = h
            )
        )
        drawPath(
            path = path,
            color = lineColor,
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

data class DailyHistoryBarItem(
    val label: String,
    val chargedPercent: Int,
    val dischargedPercent: Int,
    val hasData: Boolean
)

/**
 * Paired Mint-Green (Charged) + Salmon-Coral (Discharged) rounded bar chart
 * with dashed 100% reference line matching the reference "History" card.
 */
@Composable
fun PairedHistoryBarChart(
    items: List<DailyHistoryBarItem>,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    if (items.isEmpty()) return

    val maxScale = remember(items) {
        max(100, items.maxOf { max(it.chargedPercent, it.dischargedPercent) }).coerceAtLeast(100)
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp)
                .semantics { contentDescription = "Charged and discharged history bar chart" }
        ) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Dashed 100% reference line
            val refY = h - (100f / maxScale.toFloat()) * (h - 10.dp.toPx())
            drawLine(
                color = sem.mutedText.copy(alpha = 0.55f),
                start = Offset(0f, refY),
                end = Offset(w, refY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            )

            val count = items.size
            val groupW = w / count.toFloat()
            val innerGap = 3.dp.toPx()
            val barW = ((groupW * 0.64f) - innerGap) / 2f
            val clampedBarW = barW.coerceIn(5.dp.toPx(), 10.dp.toPx())
            val radius = CornerRadius(clampedBarW / 2f, clampedBarW / 2f)

            items.forEachIndexed { idx, item ->
                val centerX = groupW * idx + groupW / 2f
                val leftX = centerX - innerGap / 2f - clampedBarW
                val rightX = centerX + innerGap / 2f

                if (!item.hasData) {
                    val emptyH = h * 0.42f
                    drawRoundRect(
                        color = sem.surfaceHighest,
                        topLeft = Offset(leftX, h - emptyH),
                        size = Size(clampedBarW, emptyH),
                        cornerRadius = radius
                    )
                    drawRoundRect(
                        color = sem.surfaceHighest,
                        topLeft = Offset(rightX, h - emptyH),
                        size = Size(clampedBarW, emptyH),
                        cornerRadius = radius
                    )
                } else {
                    val cFrac = (item.chargedPercent / maxScale.toFloat()).coerceIn(0f, 1f)
                    val dFrac = (item.dischargedPercent / maxScale.toFloat()).coerceIn(0f, 1f)

                    val cH = if (item.chargedPercent > 0) max(clampedBarW, cFrac * (h - 10.dp.toPx())) else h * 0.34f
                    val dH = if (item.dischargedPercent > 0) max(clampedBarW, dFrac * (h - 10.dp.toPx())) else h * 0.34f

                    drawRoundRect(
                        color = if (item.chargedPercent > 0) sem.emerald else sem.surfaceHighest,
                        topLeft = Offset(leftX, h - cH),
                        size = Size(clampedBarW, cH),
                        cornerRadius = radius
                    )
                    drawRoundRect(
                        color = if (item.dischargedPercent > 0) sem.crimson else sem.surfaceHighest,
                        topLeft = Offset(rightX, h - dH),
                        size = Size(clampedBarW, dH),
                        cornerRadius = radius
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            items.forEach { item ->
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/**
 * Rounded-square score gauge for the bottom Battery summary card.
 */
@Composable
fun ScoreRingGauge(
    score: Int,
    sizeDp: Dp = 66.dp,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val fraction by animateFloatAsState(
        targetValue = (score / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.85f, stiffness = 200f),
        label = "score_square_ring"
    )
    Box(
        modifier = modifier.size(sizeDp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 6.dp.toPx()
            val inset = strokePx / 2f + 2.dp.toPx()
            val cornerR = 18.dp.toPx()

            val fullPath = buildClockwiseRoundedSquarePath(
                left = inset,
                top = inset,
                right = size.width - inset,
                bottom = size.height - inset,
                radius = cornerR
            )

            drawPath(
                path = fullPath,
                color = sem.surfaceHighest,
                style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )

            if (fraction > 0.01f) {
                val measure = PathMeasure().apply { setPath(fullPath, false) }
                val progressPath = Path()
                measure.getSegment(0f, measure.length * fraction, progressPath, true)
                drawPath(
                    path = progressPath,
                    color = sem.pillAccent,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        Text(
            text = "$score",
            style = MaterialTheme.typography.titleLarge.copy(
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

/**
 * Legacy-compatible radial arc gauge styled for the AMOLED palette.
 */
@Composable
fun PowerArcGauge(
    levelPercent: Int,
    currentMa: Double,
    powerWatts: Double,
    isCharging: Boolean,
    statusLabel: String,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val activeColor = when {
        isCharging -> sem.emerald
        levelPercent <= 15 -> sem.crimson
        abs(currentMa) >= 900.0 -> sem.amber
        else -> sem.pillAccent
    }

    val animatedFraction by animateFloatAsState(
        targetValue = (levelPercent / 100f).coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.82f, stiffness = 220f),
        label = "battery_arc"
    )

    val infinite = rememberInfiniteTransition(label = "pulse_ring")
    val pulseAlpha by infinite.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse_alpha"
    )

    Box(
        modifier = modifier
            .size(148.dp)
            .semantics {
                contentDescription = "Battery $levelPercent percent, $statusLabel, ${FormatUtils.formatSignedMa(currentMa)}"
            },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 10.dp.toPx()
            val inset = strokePx / 2f + 5.dp.toPx()
            val arcSize = Size(size.width - inset * 2f, size.height - inset * 2f)
            val topLeft = Offset(inset, inset)

            drawArc(
                color = activeColor.copy(alpha = pulseAlpha * 0.25f),
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = Offset(inset - 3.dp.toPx(), inset - 3.dp.toPx()),
                size = Size(arcSize.width + 6.dp.toPx(), arcSize.height + 6.dp.toPx()),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawArc(
                color = sem.gridLine,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                topLeft = topLeft,
                size = arcSize,
                style = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
            if (animatedFraction > 0.005f) {
                drawArc(
                    color = activeColor,
                    startAngle = 135f,
                    sweepAngle = 270f * animatedFraction,
                    useCenter = false,
                    topLeft = topLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                )
            }
        }

        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "$levelPercent%",
                style = MaterialTheme.typography.displaySmall.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = FormatUtils.formatSignedWatts(powerWatts),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = activeColor
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Interactive real-time oscilloscope waveform for electric current (mA) or power (W).
 */
@Composable
fun OscilloscopeCurrentChart(
    samples: List<BatterySampleEntity>,
    showPowerWatts: Boolean = false,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    var scrubbedIndex by remember(samples.size) { mutableStateOf<Int?>(null) }

    val values = remember(samples, showPowerWatts) {
        samples.map { if (showPowerWatts) it.powerWatts else it.currentMa }
    }

    val activeSample = scrubbedIndex?.let { samples.getOrNull(it) } ?: samples.lastOrNull()

    val minVal = remember(values) {
        if (values.isEmpty()) -500.0 else min(values.min(), 0.0)
    }
    val maxVal = remember(values) {
        if (values.isEmpty()) 500.0 else max(values.max(), 0.0)
    }
    val paddedMin = minVal - max(abs(maxVal - minVal) * 0.14, if (showPowerWatts) 0.5 else 60.0)
    val paddedMax = maxVal + max(abs(maxVal - minVal) * 0.14, if (showPowerWatts) 0.5 else 60.0)
    val span = (paddedMax - paddedMin).coerceAtLeast(1.0)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .background(sem.surfaceElevated)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (activeSample != null) {
                val valueColor = if (activeSample.currentMa >= 0.0) sem.emerald else sem.pillAccent
                Text(
                    text = if (scrubbedIndex != null) {
                        "At ${FormatUtils.formatTimeSec(activeSample.timestampMs)}"
                    } else {
                        "Latest • ${FormatUtils.formatTimeSec(activeSample.timestampMs)}"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${FormatUtils.formatSignedWatts(activeSample.powerWatts)}  •  ${FormatUtils.formatSignedMa(activeSample.currentMa)}",
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = valueColor
                )
            } else {
                Text(
                    text = "Waiting for live readings…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(168.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(samples.size) {
                    detectTapGestures { offset ->
                        if (samples.size > 1 && size.width > 0) {
                            val idx = ((offset.x / size.width) * (samples.size - 1))
                                .roundToInt()
                                .coerceIn(0, samples.lastIndex)
                            scrubbedIndex = if (scrubbedIndex == idx) null else idx
                        }
                    }
                }
                .pointerInput(samples.size) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubbedIndex = null },
                        onDragCancel = { scrubbedIndex = null },
                        onHorizontalDrag = { change, _ ->
                            if (samples.size > 1 && size.width > 0) {
                                val idx = ((change.position.x / size.width) * (samples.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, samples.lastIndex)
                                scrubbedIndex = idx
                            }
                        }
                    )
                }
                .semantics {
                    contentDescription = "Real-time current and power waveform chart with ${samples.size} samples"
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 12.dp)) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                val hLines = 3
                for (i in 0..hLines) {
                    val y = h * (i.toFloat() / hLines)
                    drawLine(
                        color = sem.gridLine.copy(alpha = 0.65f),
                        start = Offset(0f, y),
                        end = Offset(w, y),
                        strokeWidth = 1.dp.toPx()
                    )
                }

                val zeroY = (h - ((0.0 - paddedMin) / span) * h).toFloat().coerceIn(0f, h)
                drawLine(
                    color = sem.mutedText.copy(alpha = 0.55f),
                    start = Offset(0f, zeroY),
                    end = Offset(w, zeroY),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
                )

                if (values.size < 2) return@Canvas

                val stepX = w / (values.size - 1).coerceAtLeast(1)
                val linePath = Path()
                val fillPath = Path()

                val points = values.mapIndexed { idx, v ->
                    val x = idx * stepX
                    val y = (h - ((v - paddedMin) / span) * h).toFloat().coerceIn(2f, h - 2f)
                    Offset(x, y)
                }

                linePath.moveTo(points.first().x, points.first().y)
                fillPath.moveTo(points.first().x, zeroY)
                fillPath.lineTo(points.first().x, points.first().y)

                for (i in 1 until points.size) {
                    val prev = points[i - 1]
                    val curr = points[i]
                    val midX = (prev.x + curr.x) / 2f
                    linePath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                    fillPath.cubicTo(midX, prev.y, midX, curr.y, curr.x, curr.y)
                }

                fillPath.lineTo(points.last().x, zeroY)
                fillPath.close()

                val latestVal = values.last()
                val traceColor = if (latestVal >= 0.0) sem.emerald else sem.pillAccent

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(traceColor.copy(alpha = 0.22f), Color.Transparent),
                        startY = 0f,
                        endY = h
                    )
                )

                drawPath(
                    path = linePath,
                    color = traceColor,
                    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val highlightIdx = scrubbedIndex ?: points.lastIndex
                val pt = points[highlightIdx]
                if (scrubbedIndex != null) {
                    drawLine(
                        color = sem.mutedText.copy(alpha = 0.65f),
                        start = Offset(pt.x, 0f),
                        end = Offset(pt.x, h),
                        strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    )
                }
                drawCircle(color = traceColor.copy(alpha = 0.25f), radius = 7.dp.toPx(), center = pt)
                drawCircle(color = traceColor, radius = 3.5.dp.toPx(), center = pt)
            }
        }

        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val unit = if (showPowerWatts) "W" else "mA"
            val minText = if (showPowerWatts) String.format(Locale.US, "Min %.2f %s", minVal, unit)
            else String.format(Locale.US, "Min %.0f %s", minVal, unit)
            val maxText = if (showPowerWatts) String.format(Locale.US, "Max %.2f %s", maxVal, unit)
            else String.format(Locale.US, "Max %.0f %s", maxVal, unit)

            Text(minText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Drag to inspect", style = MaterialTheme.typography.labelSmall, color = sem.mutedText)
            Text(maxText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * Dual-axis Voltage (mV) & Temperature (°C) chart in AMOLED monochrome + coral-amber styling.
 */
@Composable
fun DualAxisVoltageThermalChart(
    samples: List<BatterySampleEntity>,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    var scrubbedIndex by remember(samples.size) { mutableStateOf<Int?>(null) }
    val active = scrubbedIndex?.let { samples.getOrNull(it) } ?: samples.lastOrNull()

    val minV = remember(samples) { (samples.minOfOrNull { it.voltageMv } ?: 3600) - 60 }
    val maxV = remember(samples) { (samples.maxOfOrNull { it.voltageMv } ?: 4300) + 60 }
    val spanV = (maxV - minV).coerceAtLeast(100).toFloat()

    val minT = remember(samples) { (samples.minOfOrNull { it.temperatureC } ?: 24.0) - 2.0 }
    val maxT = remember(samples) { (samples.maxOfOrNull { it.temperatureC } ?: 42.0) + 2.0 }
    val spanT = (maxT - minT).coerceAtLeast(4.0).toFloat()

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (active != null) {
                Text(
                    text = "${active.voltageMv} mV",
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                    color = sem.pillAccent
                )
                Text(
                    text = FormatUtils.formatTimeSec(active.timestampMs),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = FormatUtils.formatTemp(active.temperatureC),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFamily),
                    color = sem.crimson
                )
            } else {
                Text(
                    text = "Collecting voltage & temperature readings…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(148.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background)
                .pointerInput(samples.size) {
                    detectHorizontalDragGestures(
                        onDragEnd = { scrubbedIndex = null },
                        onDragCancel = { scrubbedIndex = null },
                        onHorizontalDrag = { change, _ ->
                            if (samples.size > 1 && size.width > 0) {
                                scrubbedIndex = ((change.position.x / size.width) * (samples.size - 1))
                                    .roundToInt()
                                    .coerceIn(0, samples.lastIndex)
                            }
                        }
                    )
                }
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 12.dp)) {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@Canvas

                for (i in 0..3) {
                    val y = h * (i / 3f)
                    drawLine(sem.gridLine.copy(alpha = 0.65f), Offset(0f, y), Offset(w, y), 1.dp.toPx())
                }
                if (samples.size < 2) return@Canvas

                val stepX = w / (samples.size - 1).coerceAtLeast(1)
                val vPath = Path()
                val tPath = Path()

                samples.forEachIndexed { i, s ->
                    val x = i * stepX
                    val yV = (h - ((s.voltageMv - minV) / spanV) * h).coerceIn(2f, h - 2f)
                    val yT = (h - (((s.temperatureC - minT).toFloat()) / spanT) * h).coerceIn(2f, h - 2f)
                    if (i == 0) {
                        vPath.moveTo(x, yV)
                        tPath.moveTo(x, yT)
                    } else {
                        vPath.lineTo(x, yV)
                        tPath.lineTo(x, yT)
                    }
                }

                drawPath(vPath, sem.pillAccent, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(tPath, sem.crimson, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

                val idx = scrubbedIndex ?: samples.lastIndex
                val x = idx * stepX
                val s = samples[idx]
                val yV = (h - ((s.voltageMv - minV) / spanV) * h).coerceIn(2f, h - 2f)
                val yT = (h - (((s.temperatureC - minT).toFloat()) / spanT) * h).coerceIn(2f, h - 2f)

                if (scrubbedIndex != null) {
                    drawLine(
                        Color.White.copy(alpha = 0.45f),
                        Offset(x, 0f),
                        Offset(x, h),
                        1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                    )
                }
                drawCircle(sem.pillAccent, 3.5.dp.toPx(), Offset(x, yV))
                drawCircle(sem.crimson, 3.5.dp.toPx(), Offset(x, yT))
            }
        }
    }
}

/**
 * Battery level % curve with a screen-on / charging / sleep strip along the bottom edge.
 */
@Composable
fun BatteryLevelTimelineChart(
    samples: List<BatterySampleEntity>,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Column(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(132.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background)
        ) {
            Canvas(modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 12.dp)) {
                val w = size.width
                val h = size.height - 10.dp.toPx()
                if (w <= 0f || h <= 0f) return@Canvas

                for (i in 0..4) {
                    val y = h * (i / 4f)
                    drawLine(sem.gridLine.copy(alpha = 0.65f), Offset(0f, y), Offset(w, y), 1.dp.toPx())
                }
                if (samples.size < 2) return@Canvas

                val stepX = w / (samples.size - 1).coerceAtLeast(1)
                val linePath = Path()
                val fillPath = Path()

                samples.forEachIndexed { i, s ->
                    val x = i * stepX
                    val y = (h - (s.levelPercent / 100f) * h).coerceIn(2f, h - 2f)
                    if (i == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, h)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    val stripColor = when {
                        s.isCharging -> sem.emerald
                        s.isScreenOn -> sem.pillAccent.copy(alpha = 0.85f)
                        else -> sem.surfaceHighest
                    }
                    drawRect(
                        color = stripColor,
                        topLeft = Offset(x, h + 4.dp.toPx()),
                        size = Size(max(stepX + 1f, 2f), 4.dp.toPx())
                    )
                }

                fillPath.lineTo(w, h)
                fillPath.close()

                drawPath(
                    path = fillPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(sem.pillAccent.copy(alpha = 0.18f), Color.Transparent),
                        startY = 0f,
                        endY = h
                    )
                )
                drawPath(
                    path = linePath,
                    color = sem.pillAccent,
                    style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = samples.firstOrNull()?.let { FormatUtils.formatTimeMin(it.timestampMs) } ?: "--:--",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "Mint: Charging • White: Screen On",
                style = MaterialTheme.typography.labelSmall,
                color = sem.mutedText
            )
            Text(
                text = samples.lastOrNull()?.let { FormatUtils.formatTimeMin(it.timestampMs) } ?: "--:--",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Per-core SoC CPU frequency bar chart.
 */
@Composable
fun CpuCoreBarsChart(
    cores: List<CpuCoreInfo>,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    if (cores.isEmpty()) return

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(88.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(MaterialTheme.colorScheme.background)
                .padding(horizontal = 12.dp, vertical = 12.dp)
        ) {
            val w = size.width
            val h = size.height
            val count = cores.size.coerceAtLeast(1)
            val gap = 8.dp.toPx()
            val barW = ((w - gap * (count - 1)) / count).coerceAtLeast(8.dp.toPx())

            cores.forEachIndexed { i, core ->
                val x = i * (barW + gap)
                drawRoundRect(
                    color = sem.surfaceHighest,
                    topLeft = Offset(x, 0f),
                    size = Size(barW, h),
                    cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                )
                val ratio = core.utilizationRatio
                val fillH = (h * ratio).coerceAtLeast(if (core.online) 6.dp.toPx() else 0f)
                val barColor = when {
                    !core.online -> sem.mutedText.copy(alpha = 0.25f)
                    ratio > 0.8f -> sem.crimson
                    ratio > 0.55f -> sem.amber
                    else -> sem.pillAccent
                }
                if (fillH > 0f) {
                    drawRoundRect(
                        color = barColor,
                        topLeft = Offset(x, h - fillH),
                        size = Size(barW, fillH),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            cores.forEach { core ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "C${core.coreIndex}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = if (!core.online) "OFF" else if (core.curFreqMhz > 0) "${core.curFreqMhz}" else "--",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFamily),
                        color = if (core.online) MaterialTheme.colorScheme.onSurface else sem.mutedText
                    )
                }
            }
        }
    }
}
