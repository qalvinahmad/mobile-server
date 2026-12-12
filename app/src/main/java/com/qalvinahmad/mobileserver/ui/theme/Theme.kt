package com.qalvinahmad.mobileserver.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

/** Buttons, fields, chips and code blocks. */
val ControlShape = RoundedCornerShape(8.dp)

/** Panels. */
val CardShape = RoundedCornerShape(10.dp)

private fun Palette.toColorScheme(): ColorScheme {
    val base = if (isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = accentInk,
        primaryContainer = surfaceRaised,
        onPrimaryContainer = accent,
        secondary = textSecondary,
        onSecondary = ink,
        background = ink,
        onBackground = textPrimary,
        surface = surface,
        onSurface = textPrimary,
        surfaceVariant = surfaceRaised,
        onSurfaceVariant = textSecondary,
        surfaceContainer = overlay,
        surfaceContainerHigh = overlay,
        surfaceContainerHighest = surfaceRaised,
        outline = line,
        outlineVariant = line,
        error = danger,
        onError = ink,
    )
}

private val LightColors = LightPalette.toColorScheme()
private val DarkColors = DarkPalette.toColorScheme()

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = ControlShape,
    large = CardShape,
    extraLarge = RoundedCornerShape(14.dp),
)

@Composable
fun MobileServerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalPalette provides if (darkTheme) DarkPalette else LightPalette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
