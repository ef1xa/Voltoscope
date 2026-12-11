package com.example.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import kotlin.math.min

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
