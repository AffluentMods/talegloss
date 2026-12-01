package com.talegloss.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

internal val TaleGlossShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

private fun lightScheme(accent: Color) = lightColorScheme(
    primary = accent,
    onPrimary = Color.White,
    primaryContainer = mix(Color.White, accent, 0.13f),
    onPrimaryContainer = mix(accent, Color.Black, 0.35f),
    secondary = Neutral.InkSoft,
    onSecondary = Color.White,
    secondaryContainer = mix(Neutral.Container, accent, 0.10f),
    onSecondaryContainer = Neutral.Ink,
    tertiary = WordState.KnownLight,
    onTertiary = Color.White,
    tertiaryContainer = mix(Color.White, WordState.KnownLight, 0.14f),
    onTertiaryContainer = mix(WordState.KnownLight, Color.Black, 0.35f),
    background = Neutral.Ground,
    onBackground = Neutral.Ink,
    surface = Neutral.Ground,
    onSurface = Neutral.Ink,
    surfaceVariant = Neutral.Container,
    onSurfaceVariant = Neutral.InkSoft,
    surfaceTint = accent,
    surfaceBright = Neutral.Surface,
    surfaceDim = Neutral.ContainerHigh,
    surfaceContainerLowest = Neutral.ContainerLowest,
    surfaceContainerLow = Neutral.ContainerLow,
    surfaceContainer = Neutral.Container,
    surfaceContainerHigh = Neutral.ContainerHigh,
    surfaceContainerHighest = Neutral.ContainerHighest,
    outline = Neutral.Outline,
    outlineVariant = Neutral.OutlineSoft,
    inverseSurface = Neutral.Ink,
    inverseOnSurface = Neutral.Ground,
    inversePrimary = mix(Color.White, accent, 0.55f),
    error = ErrorLight,
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    scrim = Color.Black,
)

private fun darkScheme(accent: Color) = darkColorScheme(
    primary = accent,
    onPrimary = mix(accent, Color.Black, 0.78f),
    primaryContainer = mix(Neutral.NightSurface, accent, 0.22f),
    onPrimaryContainer = mix(accent, Color.White, 0.55f),
    secondary = Neutral.MoonSoft,
    onSecondary = Neutral.NightGround,
    secondaryContainer = mix(Neutral.NightContainerHigh, accent, 0.10f),
    onSecondaryContainer = Neutral.Moon,
    tertiary = WordState.KnownDark,
    onTertiary = Color(0xFF00391F),
    tertiaryContainer = mix(Neutral.NightSurface, WordState.KnownDark, 0.2f),
    onTertiaryContainer = mix(WordState.KnownDark, Color.White, 0.5f),
    background = Neutral.NightGround,
    onBackground = Neutral.Moon,
    surface = Neutral.NightGround,
    onSurface = Neutral.Moon,
    surfaceVariant = Neutral.NightContainer,
    onSurfaceVariant = Neutral.MoonSoft,
    surfaceTint = accent,
    surfaceBright = Neutral.NightContainerHigh,
    surfaceDim = Neutral.NightGround,
    surfaceContainerLowest = Neutral.NightContainerLowest,
    surfaceContainerLow = Neutral.NightContainerLow,
    surfaceContainer = Neutral.NightContainer,
    surfaceContainerHigh = Neutral.NightContainerHigh,
    surfaceContainerHighest = Neutral.NightContainerHighest,
    outline = Neutral.NightOutline,
    outlineVariant = Neutral.NightOutlineSoft,
    inverseSurface = Neutral.Moon,
    inverseOnSurface = Neutral.NightGround,
    inversePrimary = mix(accent, Color.Black, 0.4f),
    error = ErrorDark,
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color.Black,
)

/** The learning language the app is currently themed for. */
val LocalLanguage = staticCompositionLocalOf { Languages.look("es-MX") }

/** True when the app theme is dark (independent of the reader's page theme). */
val LocalDark = staticCompositionLocalOf { false }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TaleGlossTheme(
    language: String? = null,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val look = Languages.look(language)
    // Switching language glides the accent to the new colour rather than snapping.
    val accent by animateColorAsState(
        if (darkTheme) look.dark else look.light,
        animationSpec = tween(450),
        label = "accent",
    )
    val scheme: ColorScheme = if (darkTheme) darkScheme(accent) else lightScheme(accent)
    CompositionLocalProvider(LocalLanguage provides look, LocalDark provides darkTheme) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = TaleGlossShapes,
            typography = TaleGlossTypography,
            content = content,
        )
    }
}
