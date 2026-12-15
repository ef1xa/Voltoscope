package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Expressive bento card honoring the active theme's corner style and surface style.
 */
@Composable
fun TelemetryCard(
    modifier: Modifier = Modifier,
    accentGlow: Color? = null,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val sem = LocalTelemetryColors.current
    val cardColor = when (sem.surfaceStyle) {
        com.example.data.AppSurfaceStyle.OUTLINED -> MaterialTheme.colorScheme.surface
        com.example.data.AppSurfaceStyle.FILLED -> sem.surfaceElevated.copy(alpha = 0.72f)
        com.example.data.AppSurfaceStyle.ELEVATED -> MaterialTheme.colorScheme.surface
    }
    val cardBorder = when (sem.surfaceStyle) {
        com.example.data.AppSurfaceStyle.OUTLINED -> BorderStroke(
            width = 1.dp,
            color = if (accentGlow != null && accentGlow == sem.crimson) {
                sem.crimson.copy(alpha = 0.28f)
            } else {
                sem.border.copy(alpha = 0.75f)
            }
        )
        com.example.data.AppSurfaceStyle.FILLED -> if (accentGlow != null && accentGlow == sem.crimson) {
            BorderStroke(1.dp, sem.crimson.copy(alpha = 0.30f))
        } else {
            null
        }
        com.example.data.AppSurfaceStyle.ELEVATED -> BorderStroke(
            width = 1.25.dp,
            color = (accentGlow ?: sem.pillAccent).copy(alpha = 0.26f)
        )
    }
    val elevation = when (sem.surfaceStyle) {
        com.example.data.AppSurfaceStyle.ELEVATED -> 4.dp
        else -> 0.dp
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = cardColor,
        border = cardBorder,
        tonalElevation = elevation,
        shadowElevation = elevation
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Signature Material 3 Expressive sine-wave horizontal divider.
 */
@Composable
fun WavyDivider(
    modifier: Modifier = Modifier,
    color: Color = LocalTelemetryColors.current.surfaceHighest,
    wavelengthDp: Dp = 18.dp,
    amplitudeDp: Dp = 2.6.dp,
    strokeWidthDp: Dp = 1.4.dp
) {
    Canvas(
        modifier = modifier
            .fillMaxWidth()
            .height(amplitudeDp * 2 + strokeWidthDp * 2)
    ) {
        val w = size.width
        val midY = size.height / 2f
        val wavelength = wavelengthDp.toPx().coerceAtLeast(8f)
        val amp = amplitudeDp.toPx()
        val path = Path()
        val step = 3f
        var x = 0f
        path.moveTo(0f, midY)
        while (x <= w) {
            val angle = (x / wavelength) * (2.0 * PI)
            val y = midY + (sin(angle) * amp).toFloat()
            path.lineTo(x, y)
            x += step
        }
        drawPath(
            path = path,
            color = color,
            style = Stroke(width = strokeWidthDp.toPx(), cap = StrokeCap.Round)
        )
    }
}

/**
 * Material 3 Expressive 10-petal scalloped badge used for Battery Health percentage.
 */
@Composable
fun ScallopedBadge(
    modifier: Modifier = Modifier,
    sizeDp: Dp = 66.dp,
    fillColor: Color = LocalTelemetryColors.current.surfaceHighest,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.size(sizeDp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val baseR = size.minDimension * 0.44f
            val amp = size.minDimension * 0.055f
            val petals = 10
            val steps = 120
            val path = Path()
            for (i in 0..steps) {
                val theta = (i.toDouble() / steps) * 2.0 * PI
                val r = baseR + (cos(petals * theta) * amp).toFloat()
                val x = cx + (r * cos(theta)).toFloat()
                val y = cy + (r * sin(theta)).toFloat()
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path = path, color = fillColor)
        }
        content()
    }
}

/**
 * Compact dark charcoal capsule pill used in card headers (e.g., "Discharging", "Current session").
 */
@Composable
fun BentoHeaderPill(
    label: String,
    icon: ImageVector? = null,
    showChevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = modifier
    ) {
        Surface(
            shape = RoundedCornerShape(999.dp),
            color = sem.surfaceElevated,
            border = BorderStroke(1.dp, sem.border),
            modifier = if (onClick != null) Modifier.clickable { onClick() } else Modifier
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1
                )
            }
        }
        if (showChevron) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

/**
 * Signature bright periwinkle-white capsule pill with dark ink text (e.g., "4320 of 4650 mAh", "Excellent").
 */
@Composable
fun SoftAccentPill(
    text: String,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = sem.pillAccent
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = sem.onPillAccent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

@Composable
fun SectionHeader(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trailing: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            if (icon != null) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(sem.surfaceElevated),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
            }
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        if (trailing != null) {
            Spacer(modifier = Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
fun StatusPillBadge(
    label: String,
    color: Color,
    pulsing: Boolean = false,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(999.dp),
        color = sem.surfaceElevated,
        border = BorderStroke(1.dp, color.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(if (pulsing) color else color.copy(alpha = 0.85f))
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1
            )
        }
    }
}

@Composable
fun MetricTile(
    label: String,
    value: String,
    subValue: String? = null,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, sem.border.copy(alpha = 0.75f))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.SemiBold
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subValue.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = subValue,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun StackedRatioBar(
    primaryFraction: Float,
    secondaryFraction: Float,
    primaryColor: Color,
    secondaryColor: Color,
    heightDp: Dp = 8.dp,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val p = primaryFraction.coerceIn(0f, 1f)
    val s = secondaryFraction.coerceIn(0f, (1f - p).coerceAtLeast(0f))
    val rem = (1f - p - s).coerceAtLeast(0f)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clip(RoundedCornerShape(999.dp))
            .background(sem.surfaceHighest),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (p > 0.005f) {
            Box(
                modifier = Modifier
                    .weight(p)
                    .height(heightDp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(primaryColor)
            )
        }
        if (s > 0.005f) {
            Box(
                modifier = Modifier
                    .weight(s)
                    .height(heightDp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(secondaryColor)
            )
        }
        if (rem > 0.005f) {
            Box(
                modifier = Modifier
                    .weight(rem)
                    .height(heightDp)
                    .background(Color.Transparent)
            )
        }
    }
}

/**
 * Clean monochrome capsule segmented switcher for sub-views.
 */
@Composable
fun SegmentedPillBar(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    testTagPrefix: String,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, sem.border)
    ) {
        Row(
            modifier = Modifier.padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            options.forEachIndexed { idx, label ->
                val selected = idx == selectedIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (selected) sem.pillAccent else Color.Transparent
                        )
                        .testTag("${testTagPrefix}_$idx")
                        .clickable { onSelect(idx) }
                        .padding(
                            vertical = 9.dp,
                            horizontal = if (options.size >= 5) 4.dp else 8.dp
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) sem.onPillAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/**
 * Circular monogram avatar for apps (matches circular icons in the reference App usage card).
 */
@Composable
fun AppMonogramAvatar(
    appName: String,
    packageName: String,
    modifier: Modifier = Modifier
) {
    val palette = listOf(
        Color(0xFFD7DDF2),
        Color(0xFF43DF88),
        Color(0xFFF6A49D),
        Color(0xFFF6C667),
        Color(0xFF7DD3FC),
        Color(0xFFC4B5FD)
    )
    val accent = when {
        packageName.contains("youtube") -> Color(0xFFF87171)
        packageName.contains("spotify") -> Color(0xFF43DF88)
        packageName.contains("whatsapp") -> Color(0xFF43DF88)
        packageName.contains("instagram") -> Color(0xFFF472B6)
        packageName.contains("chrome") -> Color(0xFF60A5FA)
        packageName.contains("maps") -> Color(0xFF4ADE80)
        packageName.contains("discord") -> Color(0xFFA5B4FC)
        packageName.contains("voltscope") -> Color(0xFFD7DDF2)
        else -> palette[kotlin.math.abs(packageName.hashCode()) % palette.size]
    }
    val initial = appName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "?"

    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(accent.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = accent
        )
    }
}
