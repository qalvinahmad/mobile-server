package com.qalvinahmad.mobileserver.ui.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Two accents with separate jobs: orange is the brand and the filled call to action, blue is
 * everything else you can interact with (links, switches, focus). Neutrals carry no hue.
 */
@Immutable
data class Palette(
    val isDark: Boolean,
    val ink: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val overlay: Color,
    val line: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    val accentInk: Color,
    val brandText: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
)

val LightPalette = Palette(
    isDark = false,
    ink = Color(0xFFF6F6F6),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFF0F0F0),
    overlay = Color(0xFFFFFFFF),
    line = Color(0xFFDEDEDE),
    textPrimary = Color(0xFF1D1D1D),
    textSecondary = Color(0xFF595959),
    accent = Color(0xFF0051C3),
    accentInk = Color(0xFFFFFFFF),
    brandText = Color(0xFFB04A00),
    success = Color(0xFF1B7A3D),
    warning = Color(0xFF8A5A00),
    danger = Color(0xFFC21F1F),
)

val DarkPalette = Palette(
    isDark = true,
    ink = Color(0xFF121212),
    surface = Color(0xFF1C1C1C),
    surfaceRaised = Color(0xFF292929),
    overlay = Color(0xFF232323),
    line = Color(0xFF363636),
    textPrimary = Color(0xFFF2F2F2),
    textSecondary = Color(0xFFB0B0B0),
    accent = Color(0xFF7FB2FF),
    accentInk = Color(0xFF06214D),
    brandText = Color(0xFFFF9D4D),
    success = Color(0xFF63CC89),
    warning = Color(0xFFF0B84A),
    danger = Color(0xFFFF8080),
)

val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Brand orange is identical in both themes. Never set text in it; use [BrandText]. */
val Brand = Color(0xFFF6821F)
val BrandInk = Color(0xFF1D1D1D)

/** The terminal stays dark in both themes. */
val TerminalBackground = Color(0xFF121212)
val TerminalForeground = Color(0xFFEDEDED)

val Ink: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ink
val Surface: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surface
val SurfaceRaised: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.surfaceRaised
val Overlay: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.overlay
val Line: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.line
val TextPrimary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textPrimary
val TextSecondary: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.textSecondary
val Accent: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accent
val AccentInk: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.accentInk
val BrandText: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.brandText
val Success: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.success
val Warning: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.warning
val Danger: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.danger
