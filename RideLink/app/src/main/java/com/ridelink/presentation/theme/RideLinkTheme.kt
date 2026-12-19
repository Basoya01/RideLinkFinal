package com.ridelink.presentation.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

object RideLinkSpacing {
    val Xs = 4.dp
    val Sm = 8.dp
    val Md = 12.dp
    val Lg = 16.dp
    val Xl = 20.dp
    val Xxl = 24.dp
}

val RideLinkShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(12.dp),
    extraLarge = RoundedCornerShape(16.dp)
)

private val RideLinkDarkColorScheme = darkColorScheme(
    primary = DarkRideLinkPalette.accentCobalt,
    onPrimary = DarkRideLinkPalette.onAccent,
    secondary = DarkRideLinkPalette.accentAmber,
    onSecondary = DarkRideLinkPalette.onWarning,
    background = DarkRideLinkPalette.background,
    onBackground = DarkRideLinkPalette.textPrimary,
    surface = DarkRideLinkPalette.surfaceInstrument,
    onSurface = DarkRideLinkPalette.textPrimary,
    surfaceVariant = DarkRideLinkPalette.surfaceElevated,
    onSurfaceVariant = DarkRideLinkPalette.textSecondary,
    outline = DarkRideLinkPalette.borderHairline,
    outlineVariant = DarkRideLinkPalette.borderStrong,
    error = DarkRideLinkPalette.statusRed,
    onError = DarkRideLinkPalette.onAccent,
    errorContainer = DarkRideLinkPalette.statusRedSurface,
    onErrorContainer = DarkRideLinkPalette.textPrimary
)

private val RideLinkLightColorScheme = lightColorScheme(
    primary = LightRideLinkPalette.accentCobalt,
    onPrimary = LightRideLinkPalette.onAccent,
    secondary = LightRideLinkPalette.accentAmber,
    onSecondary = LightRideLinkPalette.onWarning,
    background = LightRideLinkPalette.background,
    onBackground = LightRideLinkPalette.textPrimary,
    surface = LightRideLinkPalette.surfaceInstrument,
    onSurface = LightRideLinkPalette.textPrimary,
    surfaceVariant = LightRideLinkPalette.surfaceElevated,
    onSurfaceVariant = LightRideLinkPalette.textSecondary,
    outline = LightRideLinkPalette.borderHairline,
    outlineVariant = LightRideLinkPalette.borderStrong,
    error = LightRideLinkPalette.statusRed,
    onError = LightRideLinkPalette.onAccent,
    errorContainer = LightRideLinkPalette.statusRedSurface,
    onErrorContainer = LightRideLinkPalette.textPrimary
)

@Composable
fun RideLinkTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) DarkRideLinkPalette else LightRideLinkPalette
    val colorScheme = if (darkTheme) RideLinkDarkColorScheme else RideLinkLightColorScheme

    CompositionLocalProvider(LocalRideLinkColors provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = RideLinkTypography,
            shapes = RideLinkShapes,
            content = content
        )
    }
}
