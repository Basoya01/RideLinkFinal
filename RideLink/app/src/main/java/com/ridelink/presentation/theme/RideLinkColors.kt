package com.ridelink.presentation.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Calibrated automotive cockpit palette supporting both Night Cabin (dark) and
 * Daylight Ceramic (light) instrument modes with consistent contrast hierarchy.
 */
@Immutable
data class RideLinkColorPalette(
    val isDark: Boolean,
    val background: Color,
    val surfaceInstrument: Color,
    val surfaceElevated: Color,
    val surfaceOverlay: Color,
    val borderHairline: Color,
    val borderStrong: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val accentCobalt: Color,
    val accentAmber: Color,
    val statusGreen: Color,
    val statusRed: Color,
    val statusRedSurface: Color,
    val statusAmberSurface: Color,
    val onAccent: Color,
    val onWarning: Color
)

val DarkRideLinkPalette = RideLinkColorPalette(
    isDark = true,
    background = Color(0xFF0A0C0F),
    surfaceInstrument = Color(0xFF12161B),
    surfaceElevated = Color(0xFF1A2028),
    surfaceOverlay = Color(0xEA10141A),
    borderHairline = Color(0xFF252D38),
    borderStrong = Color(0xFF364252),
    textPrimary = Color(0xFFF2F4F7),
    textSecondary = Color(0xFF8E99A8),
    textMuted = Color(0xFF687485),
    accentCobalt = Color(0xFF2E86DE),
    accentAmber = Color(0xFFE87A24),
    statusGreen = Color(0xFF2CA56D),
    statusRed = Color(0xFFD64545),
    statusRedSurface = Color(0xFF281517),
    statusAmberSurface = Color(0xFF281C11),
    onAccent = Color(0xFFFFFFFF),
    onWarning = Color(0xFF0A0C0F)
)

val LightRideLinkPalette = RideLinkColorPalette(
    isDark = false,
    background = Color(0xFFF4F6F9),
    surfaceInstrument = Color(0xFFFFFFFF),
    surfaceElevated = Color(0xFFEAEEF4),
    surfaceOverlay = Color(0xF2FFFFFF),
    borderHairline = Color(0xFFD8DFE9),
    borderStrong = Color(0xFFB4C0D0),
    textPrimary = Color(0xFF0F141B),
    textSecondary = Color(0xFF4D5968),
    textMuted = Color(0xFF6F7D8F),
    accentCobalt = Color(0xFF1A6FD1),
    accentAmber = Color(0xFFD46610),
    statusGreen = Color(0xFF1E8A58),
    statusRed = Color(0xFFC93636),
    statusRedSurface = Color(0xFFFCECEC),
    statusAmberSurface = Color(0xFFFDF2E6),
    onAccent = Color(0xFFFFFFFF),
    onWarning = Color(0xFF11161D)
)

val LocalRideLinkColors = staticCompositionLocalOf { DarkRideLinkPalette }

/**
 * Theme-aware semantic color accessors backed by [LocalRideLinkColors].
 */
object RideLinkColors {
    val IsDark: Boolean
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.isDark

    val Background: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.background

    val SurfaceInstrument: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.surfaceInstrument

    val SurfaceElevated: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.surfaceElevated

    val SurfaceOverlay: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.surfaceOverlay

    val BorderHairline: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.borderHairline

    val BorderStrong: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.borderStrong

    val TextPrimary: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.textPrimary

    val TextSecondary: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.textSecondary

    val TextMuted: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.textMuted

    val AccentCobalt: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.accentCobalt

    val AccentAmber: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.accentAmber

    val StatusGreen: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.statusGreen

    val StatusRed: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.statusRed

    val StatusRedSurface: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.statusRedSurface

    val StatusAmberSurface: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.statusAmberSurface

    val OnAccent: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.onAccent

    val OnWarning: Color
        @Composable @ReadOnlyComposable get() = LocalRideLinkColors.current.onWarning
}
