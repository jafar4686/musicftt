package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = PlusBlue,
    onPrimary = PureWhite,
    primaryContainer = ColorTokens.LightPrimaryContainer,
    onPrimaryContainer = PlusBlueDark,
    secondary = CyanAccent,
    onSecondary = PureWhite,
    tertiary = EmeraldAccent,
    background = PureWhite,
    onBackground = SlateInk,
    surface = PureWhite,
    onSurface = SlateInk,
    surfaceVariant = SoftSnow,
    onSurfaceVariant = SlateMuted,
    outline = LightBorder
)

private val DarkColorScheme = darkColorScheme(
    primary = PlusBlueLight,
    onPrimary = ObsidianBg,
    primaryContainer = ColorTokens.DarkPrimaryContainer,
    onPrimaryContainer = SnowText,
    secondary = CyanAccent,
    onSecondary = ObsidianBg,
    tertiary = EmeraldAccent,
    background = ObsidianBg,
    onBackground = SnowText,
    surface = ObsidianSurface,
    onSurface = SnowText,
    surfaceVariant = ObsidianCard,
    onSurfaceVariant = MutedGray,
    outline = ObsidianBorder
)

private object ColorTokens {
    val LightPrimaryContainer = androidx.compose.ui.graphics.Color(0xFFDBEAFE)
    val DarkPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF1E3A8A)
}

val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colors,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
