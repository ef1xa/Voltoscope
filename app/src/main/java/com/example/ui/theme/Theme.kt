package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.AppAccentPreset
import com.example.data.AppFontType
import com.example.data.AppThemeMode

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
    val mutedText: Color = MutedTertiaryText
)

fun accentSwatchColor(preset: AppAccentPreset, darkTheme: Boolean): Color = when (preset) {
    AppAccentPreset.PERIWINKLE -> if (darkTheme) ExpressivePill else LightExpressivePill
    AppAccentPreset.MINT -> if (darkTheme) Color(0xFF43DF88) else Color(0xFF139652)
    AppAccentPreset.SKY -> if (darkTheme) Color(0xFF5AC8FA) else Color(0xFF0277BD)
    AppAccentPreset.CORAL -> if (darkTheme) Color(0xFFF6A49D) else Color(0xFFC94A47)
    AppAccentPreset.AMBER -> if (darkTheme) Color(0xFFF6C667) else Color(0xFFB86E00)
    AppAccentPreset.VIOLET -> if (darkTheme) Color(0xFFC4B5FD) else Color(0xFF6441A5)
}

private fun onAccentSwatchColor(preset: AppAccentPreset, darkTheme: Boolean): Color = when {
    darkTheme -> Color(0xFF101218)
    else -> Color(0xFFFFFFFF)
}

private fun darkSemanticColors(preset: AppAccentPreset): TelemetrySemanticColors {
    val accent = accentSwatchColor(preset, darkTheme = true)
    val onAccent = onAccentSwatchColor(preset, darkTheme = true)
    return TelemetrySemanticColors(
        pillAccent = accent,
        onPillAccent = onAccent,
        cyan = accent
    )
}

private fun lightSemanticColors(preset: AppAccentPreset): TelemetrySemanticColors {
    val accent = accentSwatchColor(preset, darkTheme = false)
    val onAccent = onAccentSwatchColor(preset, darkTheme = false)
    return TelemetrySemanticColors(
        pillAccent = accent,
        onPillAccent = onAccent,
        cyan = accent,
        cyanContainer = LightCyanDim,
        emerald = LightEmerald,
        emeraldContainer = LightEmeraldDim,
        amber = LightAmber,
        amberContainer = LightAmberDim,
        crimson = LightCrimson,
        crimsonContainer = LightCrimsonDim,
        violet = LightViolet,
        gridLine = LightGridLine,
        border = LightHairlineBorder,
        surfaceElevated = LightSurfaceElevated,
        surfaceHighest = LightSurfaceHighest,
        mutedText = LightMutedText
    )
}

val LocalTelemetryColors = staticCompositionLocalOf { TelemetrySemanticColors() }

val VoltScopeShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(24.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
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
    accentPreset: AppAccentPreset = AppAccentPreset.PERIWINKLE,
    fontType: AppFontType = AppFontType.GEOMETRIC,
    content: @Composable () -> Unit
) {
    val darkTheme = isThemeDark(themeMode)
    val semanticColors = if (darkTheme) darkSemanticColors(accentPreset) else lightSemanticColors(accentPreset)
    val typography = buildVoltScopeTypography(fontType)

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            primary = semanticColors.pillAccent,
            onPrimary = semanticColors.onPillAccent,
            primaryContainer = PhosphorCyanDim,
            onPrimaryContainer = IcePrimaryText,
            secondary = ChargeEmerald,
            onSecondary = ObsidianBg,
            secondaryContainer = ChargeEmeraldDim,
            onSecondaryContainer = IcePrimaryText,
            tertiary = DrainCrimson,
            onTertiary = ObsidianBg,
            tertiaryContainer = DrainCrimsonDim,
            onTertiaryContainer = IcePrimaryText,
            error = DrainCrimson,
            onError = ObsidianBg,
            errorContainer = DrainCrimsonDim,
            onErrorContainer = IcePrimaryText,
            background = ObsidianBg,
            onBackground = IcePrimaryText,
            surface = CarbonSurface,
            onSurface = IcePrimaryText,
            surfaceVariant = CarbonElevated,
            onSurfaceVariant = SlateSecondaryText,
            surfaceContainerLowest = ObsidianBg,
            surfaceContainerLow = CarbonSurface,
            surfaceContainer = CarbonElevated,
            surfaceContainerHigh = CarbonHighest,
            outline = HairlineBorder,
            outlineVariant = GridLineColor
        )
    } else {
        lightColorScheme(
            primary = semanticColors.pillAccent,
            onPrimary = semanticColors.onPillAccent,
            primaryContainer = LightCyanDim,
            onPrimaryContainer = LightPrimaryText,
            secondary = LightEmerald,
            onSecondary = LightCardSurface,
            secondaryContainer = LightEmeraldDim,
            onSecondaryContainer = LightPrimaryText,
            tertiary = LightCrimson,
            onTertiary = LightCardSurface,
            tertiaryContainer = LightCrimsonDim,
            onTertiaryContainer = LightPrimaryText,
            error = LightCrimson,
            onError = LightCardSurface,
            errorContainer = LightCrimsonDim,
            onErrorContainer = LightPrimaryText,
            background = LightCanvasBg,
            onBackground = LightPrimaryText,
            surface = LightCardSurface,
            onSurface = LightPrimaryText,
            surfaceVariant = LightSurfaceElevated,
            onSurfaceVariant = LightSecondaryText,
            surfaceContainerLowest = LightCardSurface,
            surfaceContainerLow = LightCanvasBg,
            surfaceContainer = LightSurfaceElevated,
            surfaceContainerHigh = LightSurfaceHighest,
            outline = LightHairlineBorder,
            outlineVariant = LightGridLine
        )
    }

    CompositionLocalProvider(LocalTelemetryColors provides semanticColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            shapes = VoltScopeShapes,
            content = content
        )
    }
}
