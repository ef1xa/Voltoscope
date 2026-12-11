package com.example.ui.theme

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.data.AppAccentPreset
import com.example.data.AppCardCornerStyle
import com.example.data.AppFontType
import com.example.data.AppPopularTheme
import com.example.data.AppSurfaceStyle
import com.example.data.AppThemeMode
import com.example.data.TelemetrySettings

@Immutable
data class TelemetrySemanticColors(
    val pillAccent: Color = ExpressivePill,
    val onPillAccent: Color = ExpressiveOnPill,
    val cyan: Color = PhosphorCyan,
    val cyanContainer: Color = PhosphorCyanDim,
    val emerald: Color = ChargeEmerald,
    val emeraldContainer: Color = ChargeEmeraldDim,
    val amber: Color = ThermalAmber,
    val amberContainer: Color = ThermalAmberDim,
    val crimson: Color = DrainCrimson,
    val crimsonContainer: Color = DrainCrimsonDim,
    val violet: Color = WakelockViolet,
    val gridLine: Color = GridLineColor,
    val border: Color = HairlineBorder,
    val surfaceElevated: Color = CarbonElevated,
    val surfaceHighest: Color = CarbonHighest,
    val mutedText: Color = MutedTertiaryText,
    val surfaceStyle: AppSurfaceStyle = AppSurfaceStyle.OUTLINED
)

@Immutable
data class ThemePreviewPalette(
    val canvas: Color,
    val surface: Color,
    val accent: Color,
    val secondary: Color,
    val tertiary: Color
)

private data class ResolvedThemePalette(
    val background: Color,
    val surface: Color,
    val surfaceElevated: Color,
    val surfaceHighest: Color,
    val border: Color,
    val gridLine: Color,
    val onBackground: Color,
    val onSurfaceVariant: Color,
    val mutedText: Color,
    val defaultAccent: Color,
    val emerald: Color,
    val emeraldDim: Color,
    val amber: Color,
    val amberDim: Color,
    val crimson: Color,
    val crimsonDim: Color,
    val violet: Color,
    val cyanDim: Color
)

private fun resolveBasePalette(
    popularTheme: AppPopularTheme,
    darkTheme: Boolean,
    context: Context
): ResolvedThemePalette = when (popularTheme) {
    AppPopularTheme.AMOLED_MIDNIGHT -> if (darkTheme) {
        ResolvedThemePalette(
            background = ObsidianBg,
            surface = CarbonSurface,
            surfaceElevated = CarbonElevated,
            surfaceHighest = CarbonHighest,
            border = HairlineBorder,
            gridLine = GridLineColor,
            onBackground = IcePrimaryText,
            onSurfaceVariant = SlateSecondaryText,
            mutedText = MutedTertiaryText,
            defaultAccent = ExpressivePill,
            emerald = ChargeEmerald,
            emeraldDim = ChargeEmeraldDim,
            amber = ThermalAmber,
            amberDim = ThermalAmberDim,
            crimson = DrainCrimson,
            crimsonDim = DrainCrimsonDim,
            violet = WakelockViolet,
            cyanDim = PhosphorCyanDim
        )
    } else {
        ResolvedThemePalette(
            background = LightCanvasBg,
            surface = LightCardSurface,
            surfaceElevated = LightSurfaceElevated,
            surfaceHighest = LightSurfaceHighest,
            border = LightHairlineBorder,
            gridLine = LightGridLine,
            onBackground = LightPrimaryText,
            onSurfaceVariant = LightSecondaryText,
            mutedText = LightMutedText,
            defaultAccent = LightExpressivePill,
            emerald = LightEmerald,
            emeraldDim = LightEmeraldDim,
            amber = LightAmber,
            amberDim = LightAmberDim,
            crimson = LightCrimson,
            crimsonDim = LightCrimsonDim,
            violet = LightViolet,
            cyanDim = LightCyanDim
        )
    }

    AppPopularTheme.CATPPUCCIN -> if (darkTheme) {
        // Catppuccin Mocha
        ResolvedThemePalette(
            background = Color(0xFF181825),
            surface = Color(0xFF1E1E2E),
            surfaceElevated = Color(0xFF2A2B3D),
            surfaceHighest = Color(0xFF36384E),
            border = Color(0xFF313244),
            gridLine = Color(0xFF3B3D54),
            onBackground = Color(0xFFCDD6F4),
            onSurfaceVariant = Color(0xFFA6ADC8),
            mutedText = Color(0xFF7F849C),
            defaultAccent = Color(0xFFCBA6F7),
            emerald = Color(0xFFA6E3A1),
            emeraldDim = Color(0xFF1F3827),
            amber = Color(0xFFFAB387),
            amberDim = Color(0xFF3F2B1D),
            crimson = Color(0xFFF38BA8),
            crimsonDim = Color(0xFF422230),
            violet = Color(0xFF89B4FA),
            cyanDim = Color(0xFF2D2745)
        )
    } else {
        // Catppuccin Latte
        ResolvedThemePalette(
            background = Color(0xFFEFF1F5),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFE6E9EF),
            surfaceHighest = Color(0xFFDCE0E8),
            border = Color(0xFFCCD0DA),
            gridLine = Color(0xFFDCE0E8),
            onBackground = Color(0xFF4C4F69),
            onSurfaceVariant = Color(0xFF6C6F85),
            mutedText = Color(0xFF8C8FA1),
            defaultAccent = Color(0xFF8839EF),
            emerald = Color(0xFF40A02B),
            emeraldDim = Color(0xFFE1F3DC),
            amber = Color(0xFFDF8E1D),
            amberDim = Color(0xFFFDF1DC),
            crimson = Color(0xFFD20F39),
            crimsonDim = Color(0xFFFCE0E6),
            violet = Color(0xFF1E66F5),
            cyanDim = Color(0xFFEDE3FC)
        )
    }

    AppPopularTheme.NORD -> if (darkTheme) {
        // Nord Polar Night + Frost
        ResolvedThemePalette(
            background = Color(0xFF242933),
            surface = Color(0xFF2E3440),
            surfaceElevated = Color(0xFF3B4252),
            surfaceHighest = Color(0xFF434C5E),
            border = Color(0xFF434C5E),
            gridLine = Color(0xFF4C566A),
            onBackground = Color(0xFFECEFF4),
            onSurfaceVariant = Color(0xFFD8DEE9),
            mutedText = Color(0xFF8F9BB3),
            defaultAccent = Color(0xFF88C0D0),
            emerald = Color(0xFFA3BE8C),
            emeraldDim = Color(0xFF2A392B),
            amber = Color(0xFFEBCB8B),
            amberDim = Color(0xFF3F3722),
            crimson = Color(0xFFBF616A),
            crimsonDim = Color(0xFF3F2327),
            violet = Color(0xFFB48EAD),
            cyanDim = Color(0xFF283D47)
        )
    } else {
        // Nord Snow Storm
        ResolvedThemePalette(
            background = Color(0xFFECEFF4),
            surface = Color(0xFFF8FAFC),
            surfaceElevated = Color(0xFFE5E9F0),
            surfaceHighest = Color(0xFFD8DEE9),
            border = Color(0xFFD0D7E3),
            gridLine = Color(0xFFDCE2EC),
            onBackground = Color(0xFF2E3440),
            onSurfaceVariant = Color(0xFF4C566A),
            mutedText = Color(0xFF7B88A1),
            defaultAccent = Color(0xFF5E81AC),
            emerald = Color(0xFF5B8A5A),
            emeraldDim = Color(0xFFE1F0E1),
            amber = Color(0xFFB8862D),
            amberDim = Color(0xFFFAF0DC),
            crimson = Color(0xFFBF616A),
            crimsonDim = Color(0xFFF8E3E5),
            violet = Color(0xFF8E6387),
            cyanDim = Color(0xFFE2ECF5)
        )
    }

    AppPopularTheme.DRACULA -> if (darkTheme) {
        // Dracula Classic
        ResolvedThemePalette(
            background = Color(0xFF191A21),
            surface = Color(0xFF282A36),
            surfaceElevated = Color(0xFF343746),
            surfaceHighest = Color(0xFF44475A),
            border = Color(0xFF44475A),
            gridLine = Color(0xFF4D5168),
            onBackground = Color(0xFFF8F8F2),
            onSurfaceVariant = Color(0xFFBDC3DF),
            mutedText = Color(0xFF8A94B8),
            defaultAccent = Color(0xFFBD93F9),
            emerald = Color(0xFF50FA7B),
            emeraldDim = Color(0xFF183B28),
            amber = Color(0xFFFFB86C),
            amberDim = Color(0xFF42311E),
            crimson = Color(0xFFFF5555),
            crimsonDim = Color(0xFF461D22),
            violet = Color(0xFFFF79C6),
            cyanDim = Color(0xFF32284E)
        )
    } else {
        // Dracula Alucard (Light)
        ResolvedThemePalette(
            background = Color(0xFFF5F5EE),
            surface = Color(0xFFFFFFFF),
            surfaceElevated = Color(0xFFECECE3),
            surfaceHighest = Color(0xFFE0E0D4),
            border = Color(0xFFD5D5C8),
            gridLine = Color(0xFFE4E4DA),
            onBackground = Color(0xFF1F1F29),
            onSurfaceVariant = Color(0xFF5A5D7A),
            mutedText = Color(0xFF8588A1),
            defaultAccent = Color(0xFF644AC9),
            emerald = Color(0xFF14710A),
            emeraldDim = Color(0xFFDEF5DC),
            amber = Color(0xFFA34D14),
            amberDim = Color(0xFFFBE9DC),
            crimson = Color(0xFFCB3A2A),
            crimsonDim = Color(0xFFFCE2DF),
            violet = Color(0xFFA3144D),
            cyanDim = Color(0xFFEBE6FC)
        )
    }

    AppPopularTheme.MATERIAL_YOU -> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val dyn = if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            ResolvedThemePalette(
                background = dyn.background,
                surface = dyn.surfaceContainerLow,
                surfaceElevated = dyn.surfaceContainer,
                surfaceHighest = dyn.surfaceContainerHigh,
                border = dyn.outlineVariant,
                gridLine = dyn.outlineVariant,
                onBackground = dyn.onBackground,
                onSurfaceVariant = dyn.onSurfaceVariant,
                mutedText = dyn.outline,
                defaultAccent = dyn.primary,
                emerald = if (darkTheme) Color(0xFF6DD58C) else Color(0xFF146C2E),
                emeraldDim = if (darkTheme) Color(0xFF133A22) else Color(0xFFDDF5E4),
                amber = if (darkTheme) Color(0xFFF6C667) else Color(0xFFB86E00),
                amberDim = if (darkTheme) Color(0xFF3E3012) else Color(0xFFFEF3D6),
                crimson = dyn.error,
                crimsonDim = dyn.errorContainer,
                violet = dyn.tertiary,
                cyanDim = dyn.primaryContainer
            )
        } else if (darkTheme) {
            // Material 3 Tonal Sage/Indigo Dark fallback
            ResolvedThemePalette(
                background = Color(0xFF111318),
                surface = Color(0xFF1A1D24),
                surfaceElevated = Color(0xFF242832),
                surfaceHighest = Color(0xFF2E3340),
                border = Color(0xFF333846),
                gridLine = Color(0xFF393F4E),
                onBackground = Color(0xFFE2E2E9),
                onSurfaceVariant = Color(0xFFC4C6D0),
                mutedText = Color(0xFF8E9099),
                defaultAccent = Color(0xFFAAC7FF),
                emerald = Color(0xFF7AD89A),
                emeraldDim = Color(0xFF173824),
                amber = Color(0xFFF6C667),
                amberDim = Color(0xFF3E3012),
                crimson = Color(0xFFFFB4AB),
                crimsonDim = Color(0xFF561E19),
                violet = Color(0xFFDDBCE0),
                cyanDim = Color(0xFF284777)
            )
        } else {
            // Material 3 Tonal Light fallback
            ResolvedThemePalette(
                background = Color(0xFFF9F9FF),
                surface = Color(0xFFFFFFFF),
                surfaceElevated = Color(0xFFEDEDF6),
                surfaceHighest = Color(0xFFE1E2EC),
                border = Color(0xFFD6D8E4),
                gridLine = Color(0xFFE3E5F0),
                onBackground = Color(0xFF191C20),
                onSurfaceVariant = Color(0xFF44474E),
                mutedText = Color(0xFF74777F),
                defaultAccent = Color(0xFF415F91),
                emerald = Color(0xFF197A42),
                emeraldDim = Color(0xFFDDF5E7),
                amber = Color(0xFFB86E00),
                amberDim = Color(0xFFFEF3D6),
                crimson = Color(0xFFBA1A1A),
                crimsonDim = Color(0xFFFFDAD6),
                violet = Color(0xFF705575),
                cyanDim = Color(0xFFD6E3FF)
            )
        }
    }
}

fun popularThemePreviewColors(
    theme: AppPopularTheme,
    darkTheme: Boolean,
    context: Context
): ThemePreviewPalette {
    val p = resolveBasePalette(theme, darkTheme, context)
    return ThemePreviewPalette(
        canvas = p.background,
        surface = p.surface,
        accent = p.defaultAccent,
        secondary = p.emerald,
        tertiary = p.amber
    )
}

fun accentSwatchColor(
    preset: AppAccentPreset,
    darkTheme: Boolean,
    themeDefaultAccent: Color? = null
): Color = when (preset) {
    AppAccentPreset.PERIWINKLE -> themeDefaultAccent ?: if (darkTheme) ExpressivePill else LightExpressivePill
    AppAccentPreset.MINT -> if (darkTheme) Color(0xFF43DF88) else Color(0xFF139652)
    AppAccentPreset.SKY -> if (darkTheme) Color(0xFF5AC8FA) else Color(0xFF0277BD)
    AppAccentPreset.CORAL -> if (darkTheme) Color(0xFFF6A49D) else Color(0xFFC94A47)
    AppAccentPreset.AMBER -> if (darkTheme) Color(0xFFF6C667) else Color(0xFFB86E00)
    AppAccentPreset.VIOLET -> if (darkTheme) Color(0xFFC4B5FD) else Color(0xFF6441A5)
    AppAccentPreset.ROSE -> if (darkTheme) Color(0xFFF48FB1) else Color(0xFFC2185B)
    AppAccentPreset.TEAL -> if (darkTheme) Color(0xFF4DD0E1) else Color(0xFF00796B)
}

data class NotificationThemeColors(
    val cardBackground: Int,
    val primaryText: Int,
    val secondaryText: Int,
    val accent: Int,
    val progressTrack: Int,
    val screenOnLabel: Int,
    val screenOffLabel: Int,
    val deepSleepLabel: Int,
    val awakeLabel: Int
)

fun resolveNotificationThemeColors(
    context: Context,
    settings: TelemetrySettings
): NotificationThemeColors {
    val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val darkTheme = when (settings.themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    val base = resolveBasePalette(settings.popularTheme, darkTheme, context)
    val effectiveSurface = if (darkTheme && settings.amoledPureBlack) {
        Color(0xFF000000)
    } else {
        base.surface
    }
    val accent = accentSwatchColor(settings.accentPreset, darkTheme, base.defaultAccent)
    return NotificationThemeColors(
        cardBackground = effectiveSurface.toArgb(),
        primaryText = base.onBackground.toArgb(),
        secondaryText = base.onSurfaceVariant.toArgb(),
        accent = accent.toArgb(),
        progressTrack = base.surfaceHighest.toArgb(),
        screenOnLabel = base.onBackground.toArgb(),
        screenOffLabel = base.violet.toArgb(),
        deepSleepLabel = base.emerald.toArgb(),
        awakeLabel = base.amber.toArgb()
    )
}

private fun contrastOnColor(bg: Color): Color =
    if (bg.luminance() > 0.42f) Color(0xFF101218) else Color(0xFFFFFFFF)

val LocalTelemetryColors = staticCompositionLocalOf { TelemetrySemanticColors() }

fun buildVoltScopeShapes(cornerStyle: AppCardCornerStyle): Shapes = Shapes(
    small = RoundedCornerShape(cornerStyle.smallDp.dp),
    medium = RoundedCornerShape(cornerStyle.mediumDp.dp),
    large = RoundedCornerShape(cornerStyle.largeDp.dp),
    extraLarge = RoundedCornerShape((cornerStyle.largeDp + 4).dp)
)

@Composable
fun isThemeDark(themeMode: AppThemeMode): Boolean = when (themeMode) {
    AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    AppThemeMode.LIGHT -> false
    AppThemeMode.DARK -> true
}

@Composable
fun VoltScopeTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    popularTheme: AppPopularTheme = AppPopularTheme.AMOLED_MIDNIGHT,
    accentPreset: AppAccentPreset = AppAccentPreset.PERIWINKLE,
    fontType: AppFontType = AppFontType.GEOMETRIC,
    cardCornerStyle: AppCardCornerStyle = AppCardCornerStyle.ROUNDED,
    surfaceStyle: AppSurfaceStyle = AppSurfaceStyle.OUTLINED,
    amoledPureBlack: Boolean = false,
    appFontScale: Float = 1.0f,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val darkTheme = isThemeDark(themeMode)
    val basePalette = resolveBasePalette(popularTheme, darkTheme, context)
    val effectiveBackground = if (darkTheme && amoledPureBlack) Color(0xFF000000) else basePalette.background
    val effectiveSurface = if (darkTheme && amoledPureBlack && popularTheme != AppPopularTheme.AMOLED_MIDNIGHT) {
        Color(0xFF0D0E12)
    } else {
        basePalette.surface
    }

    val accent = accentSwatchColor(accentPreset, darkTheme, basePalette.defaultAccent)
    val onAccent = contrastOnColor(accent)

    val semanticColors = TelemetrySemanticColors(
        pillAccent = accent,
        onPillAccent = onAccent,
        cyan = accent,
        cyanContainer = basePalette.cyanDim,
        emerald = basePalette.emerald,
        emeraldContainer = basePalette.emeraldDim,
        amber = basePalette.amber,
        amberContainer = basePalette.amberDim,
        crimson = basePalette.crimson,
        crimsonContainer = basePalette.crimsonDim,
        violet = basePalette.violet,
        gridLine = basePalette.gridLine,
        border = basePalette.border,
        surfaceElevated = basePalette.surfaceElevated,
        surfaceHighest = basePalette.surfaceHighest,
        mutedText = basePalette.mutedText,
        surfaceStyle = surfaceStyle
    )

    val typography = buildVoltScopeTypography(fontType)
    val shapes = buildVoltScopeShapes(cardCornerStyle)

    val colorScheme: ColorScheme = if (darkTheme) {
        darkColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = basePalette.cyanDim,
            onPrimaryContainer = basePalette.onBackground,
            secondary = basePalette.emerald,
            onSecondary = contrastOnColor(basePalette.emerald),
            secondaryContainer = basePalette.emeraldDim,
            onSecondaryContainer = basePalette.onBackground,
            tertiary = basePalette.crimson,
            onTertiary = contrastOnColor(basePalette.crimson),
            tertiaryContainer = basePalette.crimsonDim,
            onTertiaryContainer = basePalette.onBackground,
            error = basePalette.crimson,
            onError = contrastOnColor(basePalette.crimson),
            errorContainer = basePalette.crimsonDim,
            onErrorContainer = basePalette.onBackground,
            background = effectiveBackground,
            onBackground = basePalette.onBackground,
            surface = effectiveSurface,
            onSurface = basePalette.onBackground,
            surfaceVariant = basePalette.surfaceElevated,
            onSurfaceVariant = basePalette.onSurfaceVariant,
            surfaceContainerLowest = effectiveBackground,
            surfaceContainerLow = effectiveSurface,
            surfaceContainer = basePalette.surfaceElevated,
            surfaceContainerHigh = basePalette.surfaceHighest,
            outline = basePalette.border,
            outlineVariant = basePalette.gridLine
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = onAccent,
            primaryContainer = basePalette.cyanDim,
            onPrimaryContainer = basePalette.onBackground,
            secondary = basePalette.emerald,
            onSecondary = contrastOnColor(basePalette.emerald),
            secondaryContainer = basePalette.emeraldDim,
            onSecondaryContainer = basePalette.onBackground,
            tertiary = basePalette.crimson,
            onTertiary = contrastOnColor(basePalette.crimson),
            tertiaryContainer = basePalette.crimsonDim,
            onTertiaryContainer = basePalette.onBackground,
            error = basePalette.crimson,
            onError = contrastOnColor(basePalette.crimson),
            errorContainer = basePalette.crimsonDim,
            onErrorContainer = basePalette.onBackground,
            background = effectiveBackground,
            onBackground = basePalette.onBackground,
            surface = effectiveSurface,
            onSurface = basePalette.onBackground,
            surfaceVariant = basePalette.surfaceElevated,
            onSurfaceVariant = basePalette.onSurfaceVariant,
            surfaceContainerLowest = effectiveSurface,
            surfaceContainerLow = effectiveBackground,
            surfaceContainer = basePalette.surfaceElevated,
            surfaceContainerHigh = basePalette.surfaceHighest,
            outline = basePalette.border,
            outlineVariant = basePalette.gridLine
        )
    }

    val currentDensity = LocalDensity.current
    val scaledDensity = Density(
        density = currentDensity.density,
        fontScale = (currentDensity.fontScale * appFontScale).coerceIn(0.65f, 1.85f)
    )

    CompositionLocalProvider(
        LocalTelemetryColors provides semanticColors,
        LocalDensity provides scaledDensity
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = shapes,
            content = content
        )
    }
}
