package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val ColorCyanContainer = androidx.compose.ui.graphics.Color(0xFF0A3A4F)

private val HydroLinkDarkColors = darkColorScheme(
    primary = LiquidCyan,
    onPrimary = DeepOceanBg,
    primaryContainer = ColorCyanContainer,
    onPrimaryContainer = IceMist,
    secondary = AquaGlow,
    onSecondary = DeepOceanBg,
    secondaryContainer = AbyssalSurface,
    onSecondaryContainer = TextPrimary,
    tertiary = SapphireAccent,
    onTertiary = TextPrimary,
    background = DeepOceanBg,
    onBackground = TextPrimary,
    surface = MidnightSlate,
    onSurface = TextPrimary,
    surfaceVariant = AbyssalSurface,
    onSurfaceVariant = TextSecondary,
    outline = GlassBorderBottom,
    outlineVariant = GlassTintLight,
    error = CoralOffline,
    onError = DeepOceanBg
)

val HydroLinkShapes = Shapes(
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp)
)

@Composable
fun HydroLinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = HydroLinkDarkColors,
        typography = HydroLinkTypography,
        shapes = HydroLinkShapes,
        content = content
    )
}
