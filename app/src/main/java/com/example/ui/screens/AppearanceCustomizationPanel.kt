package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RoundedCorner
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.AppAccentPreset
import com.example.data.AppCardCornerStyle
import com.example.data.AppFontType
import com.example.data.AppPopularTheme
import com.example.data.AppSurfaceStyle
import com.example.data.AppThemeMode
import com.example.data.TelemetrySettings
import com.example.telemetry.BatterySnapshot
import com.example.ui.components.SectionHeader
import com.example.ui.components.SegmentedPillBar
import com.example.ui.components.TelemetryCard
import com.example.ui.theme.InterFamily
import com.example.ui.theme.JetBrainsMonoFamily
import com.example.ui.theme.LocalTelemetryColors
import com.example.ui.theme.SpaceGroteskFamily
import com.example.ui.theme.accentSwatchColor
import com.example.ui.theme.isThemeDark
import com.example.ui.theme.popularThemePreviewColors
import kotlin.math.roundToInt

@Composable
fun PopularThemesAndModeCard(
    settings: TelemetrySettings,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onSelectPopularTheme: (AppPopularTheme) -> Unit,
    onToggleAmoledPureBlack: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val context = LocalContext.current
    val darkTheme = isThemeDark(settings.themeMode)
    val themeModes = AppThemeMode.entries
    val selectedThemeIdx = themeModes.indexOf(settings.themeMode).coerceAtLeast(0)

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "Popular Themes",
            subtitle = "${settings.popularTheme.label} • ${settings.themeMode.label}",
            icon = Icons.Filled.AutoAwesome,
            accentColor = sem.pillAccent
        )
        Spacer(modifier = Modifier.height(14.dp))

        // Follow system / Light / Dark
        SegmentedPillBar(
            options = listOf("Follow system", "Light", "Dark"),
            selectedIndex = selectedThemeIdx,
            onSelect = { idx ->
                themeModes.getOrNull(idx)?.let { onSelectThemeMode(it) }
            },
            testTagPrefix = "theme_mode"
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 5 Most Popular Themes Picker with visual palette cards
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AppPopularTheme.entries.forEach { theme ->
                val isSelected = settings.popularTheme == theme
                val preview = popularThemePreviewColors(theme, darkTheme, context)
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = if (isSelected) sem.pillAccent.copy(alpha = 0.14f) else sem.surfaceElevated,
                    border = BorderStroke(
                        width = if (isSelected) 1.6.dp else 1.dp,
                        color = if (isSelected) sem.pillAccent else sem.border.copy(alpha = 0.6f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelectPopularTheme(theme) }
                        .testTag("popular_theme_${theme.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Mini live theme preview chip showing canvas, surface & 3 accent dots
                        Box(
                            modifier = Modifier
                                .size(width = 58.dp, height = 42.dp)
                                .clip(RoundedCornerShape(11.dp))
                                .background(preview.canvas)
                                .border(1.dp, preview.accent.copy(alpha = 0.55f), RoundedCornerShape(11.dp))
                                .padding(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(16.dp)
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(preview.surface)
                            )
                            Row(
                                modifier = Modifier.align(Alignment.BottomStart),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(preview.accent)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(preview.secondary)
                                )
                                Box(
                                    modifier = Modifier
                                        .size(10.dp)
                                        .clip(CircleShape)
                                        .background(preview.tertiary)
                                )
                            }
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = theme.label,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isSelected) sem.pillAccent else MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = theme.tagline,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(sem.pillAccent),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = "Selected theme",
                                    tint = sem.onPillAccent,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        if (darkTheme) {
            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Pure black AMOLED canvas",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Forces true #000000 background on any dark theme to save OLED power",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Switch(
                    checked = settings.amoledPureBlack,
                    onCheckedChange = onToggleAmoledPureBlack,
                    modifier = Modifier.testTag("amoled_pure_black_switch")
                )
            }
        }
    }
}

@Composable
fun AccentAndSurfaceCard(
    settings: TelemetrySettings,
    onSelectAccentPreset: (AppAccentPreset) -> Unit,
    onSelectCardCornerStyle: (AppCardCornerStyle) -> Unit,
    onSelectSurfaceStyle: (AppSurfaceStyle) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val context = LocalContext.current
    val darkTheme = isThemeDark(settings.themeMode)
    val themeDefaultAccent = popularThemePreviewColors(settings.popularTheme, darkTheme, context).accent

    val cornerStyles = AppCardCornerStyle.entries
    val selectedCornerIdx = cornerStyles.indexOf(settings.cardCornerStyle).coerceAtLeast(0)
    val surfaceStyles = AppSurfaceStyle.entries
    val selectedSurfaceIdx = surfaceStyles.indexOf(settings.surfaceStyle).coerceAtLeast(0)

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "Accent & Card Styling",
            subtitle = "${settings.accentPreset.label} accent • ${settings.cardCornerStyle.label} • ${settings.surfaceStyle.label}",
            icon = Icons.Filled.Palette,
            accentColor = sem.pillAccent
        )
        Spacer(modifier = Modifier.height(14.dp))

        // 8 Accent color swatches in 2 neat rows of 4
        val swatchRows = AppAccentPreset.entries.chunked(4)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            swatchRows.forEach { rowPresets ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    rowPresets.forEach { preset ->
                        val swatchColor = accentSwatchColor(preset, darkTheme, themeDefaultAccent)
                        val isSelected = settings.accentPreset == preset
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(14.dp))
                                .clickable { onSelectAccentPreset(preset) }
                                .padding(vertical = 4.dp, horizontal = 2.dp)
                                .semantics { contentDescription = "Accent color ${preset.label}" }
                                .testTag("accent_color_${preset.name.lowercase()}")
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (isSelected) Modifier.border(2.dp, swatchColor, CircleShape)
                                        else Modifier
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(swatchColor),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected",
                                            tint = if (swatchColor.red * 0.299f + swatchColor.green * 0.587f + swatchColor.blue * 0.114f > 0.55f) {
                                                Color(0xFF101218)
                                            } else {
                                                Color.White
                                            },
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = preset.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSelected) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Filled.RoundedCorner,
                contentDescription = null,
                tint = sem.pillAccent,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "Card corner radius",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedPillBar(
            options = cornerStyles.map { it.label },
            selectedIndex = selectedCornerIdx,
            onSelect = { idx -> cornerStyles.getOrNull(idx)?.let(onSelectCardCornerStyle) },
            testTagPrefix = "card_corner"
        )

        Spacer(modifier = Modifier.height(14.dp))
        Text(
            text = "Card surface style",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(8.dp))
        SegmentedPillBar(
            options = surfaceStyles.map { it.label },
            selectedIndex = selectedSurfaceIdx,
            onSelect = { idx -> surfaceStyles.getOrNull(idx)?.let(onSelectSurfaceStyle) },
            testTagPrefix = "card_surface"
        )
    }
}

@Composable
fun TypographyAndAppFontSizeCard(
    settings: TelemetrySettings,
    onSelectFontType: (AppFontType) -> Unit,
    onSelectAppFontScale: (Float) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val scalePercent = (settings.appFontScale * 100f).roundToInt()
    val presets = listOf(0.85f to "85%", 1.0f to "100%", 1.15f to "115%", 1.30f to "130%")

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "App Typography & Size",
            subtitle = "${settings.fontType.label} • $scalePercent% text scale",
            icon = Icons.Filled.FormatSize,
            accentColor = sem.pillAccent
        )
        Spacer(modifier = Modifier.height(14.dp))

        // 2x2 Font Family Picker
        val fontRows = AppFontType.entries.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            fontRows.forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    pair.forEach { font ->
                        val isSelected = settings.fontType == font
                        val previewFamily = when (font) {
                            AppFontType.GEOMETRIC -> SpaceGroteskFamily
                            AppFontType.CLEAN -> InterFamily
                            AppFontType.TECHNICAL -> JetBrainsMonoFamily
                            AppFontType.SYSTEM -> FontFamily.Default
                        }
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = if (isSelected) sem.pillAccent.copy(alpha = 0.14f) else sem.surfaceElevated,
                            border = BorderStroke(
                                width = if (isSelected) 1.5.dp else 1.dp,
                                color = if (isSelected) sem.pillAccent else sem.border.copy(alpha = 0.6f)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onSelectFontType(font) }
                                .testTag("font_type_${font.name.lowercase()}")
                        ) {
                            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "Aa 84%",
                                        style = MaterialTheme.typography.titleMedium.copy(
                                            fontFamily = previewFamily,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        color = if (isSelected) sem.pillAccent else MaterialTheme.colorScheme.onSurface
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Filled.Check,
                                            contentDescription = "Selected font",
                                            tint = sem.pillAccent,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = font.label,
                                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = previewFamily),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = font.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
        HorizontalDivider(color = sem.border.copy(alpha = 0.5f))
        Spacer(modifier = Modifier.height(14.dp))

        // Manual App Font Size Slider + Stepper
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "App font size",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$scalePercent%",
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontFamily = JetBrainsMonoFamily,
                        fontWeight = FontWeight.Bold
                    ),
                    color = sem.pillAccent
                )
                if (scalePercent != 100) {
                    TextButton(
                        onClick = { onSelectAppFontScale(1.0f) },
                        modifier = Modifier.testTag("reset_app_font_scale_button")
                    ) {
                        Text("Reset", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = {
                    val next = ((settings.appFontScale * 20f).roundToInt() - 1) / 20f
                    onSelectAppFontScale(next.coerceIn(0.75f, 1.35f))
                },
                modifier = Modifier.testTag("app_font_size_decrease")
            ) {
                Icon(
                    imageVector = Icons.Filled.Remove,
                    contentDescription = "Decrease app font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Slider(
                value = settings.appFontScale,
                onValueChange = { raw ->
                    val snapped = (raw * 20f).roundToInt() / 20f
                    onSelectAppFontScale(snapped.coerceIn(0.75f, 1.35f))
                },
                valueRange = 0.75f..1.35f,
                steps = 11,
                colors = SliderDefaults.colors(
                    thumbColor = sem.pillAccent,
                    activeTrackColor = sem.pillAccent
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("app_font_size_slider")
            )
            IconButton(
                onClick = {
                    val next = ((settings.appFontScale * 20f).roundToInt() + 1) / 20f
                    onSelectAppFontScale(next.coerceIn(0.75f, 1.35f))
                },
                modifier = Modifier.testTag("app_font_size_increase")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Increase app font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { (value, label) ->
                val selected = (settings.appFontScale - value).let { it > -0.02f && it < 0.02f }
                FilterChip(
                    selected = selected,
                    onClick = { onSelectAppFontScale(value) },
                    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.pillAccent.copy(alpha = 0.18f),
                        selectedLabelColor = sem.pillAccent
                    ),
                    modifier = Modifier.testTag("app_font_preset_$label")
                )
            }
        }
    }
}

@Composable
fun NotificationFontSizeCard(
    settings: TelemetrySettings,
    liveSnapshot: BatterySnapshot,
    onSelectNotificationFontSizeSp: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val sem = LocalTelemetryColors.current
    val fontSizeSp = settings.notificationFontSizeSp.coerceIn(10, 20)
    val presets = listOf(11, 13, 15, 18)
    val display = com.example.service.BatteryMonitorService.formatMetricsDisplay(liveSnapshot, settings)

    TelemetryCard(modifier = modifier) {
        SectionHeader(
            title = "Notification Font Size",
            subtitle = "Applies to status bar, lockscreen & alert notifications",
            icon = Icons.Filled.NotificationsActive,
            accentColor = sem.emerald
        )
        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "All notifications text size",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = "${fontSizeSp} sp",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Bold
                ),
                color = sem.emerald
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { onSelectNotificationFontSizeSp((fontSizeSp - 1).coerceIn(10, 20)) },
                modifier = Modifier.testTag("notif_font_size_decrease")
            ) {
                Icon(
                    imageVector = Icons.Filled.Remove,
                    contentDescription = "Decrease notification font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
            Slider(
                value = fontSizeSp.toFloat(),
                onValueChange = { onSelectNotificationFontSizeSp(it.roundToInt().coerceIn(10, 20)) },
                valueRange = 10f..20f,
                steps = 9,
                colors = SliderDefaults.colors(
                    thumbColor = sem.emerald,
                    activeTrackColor = sem.emerald
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("notif_font_size_slider")
            )
            IconButton(
                onClick = { onSelectNotificationFontSizeSp((fontSizeSp + 1).coerceIn(10, 20)) },
                modifier = Modifier.testTag("notif_font_size_increase")
            ) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = "Increase notification font size",
                    tint = MaterialTheme.colorScheme.onSurface
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            presets.forEach { spVal ->
                FilterChip(
                    selected = fontSizeSp == spVal,
                    onClick = { onSelectNotificationFontSizeSp(spVal) },
                    label = { Text("${spVal}sp", style = MaterialTheme.typography.labelMedium) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = sem.emerald.copy(alpha = 0.18f),
                        selectedLabelColor = sem.emerald
                    ),
                    modifier = Modifier.testTag("notif_font_preset_$spVal")
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Live preview at exact notification sp size
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = sem.surfaceElevated,
            border = BorderStroke(1.dp, sem.border.copy(alpha = 0.7f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = display.contentTitle,
                    fontSize = (fontSizeSp + 0.5f).sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = display.rowRates,
                    fontSize = fontSizeSp.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Screen on   ${display.screenOnTime}   ${display.screenOnPct}   ${display.screenOnMah}",
                    fontSize = fontSizeSp.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
