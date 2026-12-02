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
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp),
)

private fun lightScheme(c: Candy) = lightColorScheme(
    primary = c.accent,
    onPrimary = c.onAccent,
    primaryContainer = c.accentTint,
    onPrimaryContainer = mix(c.accentEdge, Color.Black, 0.15f),
    secondary = Neutral.InkSoft,
    onSecondary = Color.White,
    secondaryContainer = c.accentTint,
    onSecondaryContainer = Neutral.Ink,
    tertiary = c.correct,
    onTertiary = Color.White,
    tertiaryContainer = c.correctTint,
    onTertiaryContainer = c.onCorrectTint,
    background = Neutral.Ground,
    onBackground = Neutral.Ink,
    surface = Neutral.Ground,
    onSurface = Neutral.Ink,
    surfaceVariant = Neutral.Container,
    onSurfaceVariant = Neutral.InkSoft,
    surfaceTint = c.accent,
    surfaceBright = Neutral.Surface,
    surfaceDim = Neutral.ContainerHigh,
    surfaceContainerLowest = Neutral.ContainerLowest,
    surfaceContainerLow = Neutral.ContainerLow,
    surfaceContainer = Neutral.Container,
    surfaceContainerHigh = Neutral.ContainerHigh,
    surfaceContainerHighest = Neutral.ContainerHighest,
    outline = Neutral.Outline,
    outlineVariant = Neutral.Line,
    inverseSurface = Neutral.Ink,
    inverseOnSurface = Color.White,
    inversePrimary = mix(Color.White, c.accent, 0.45f),
    error = c.wrong,
    onError = Color.White,
    errorContainer = c.wrongTint,
    onErrorContainer = c.onWrongTint,
    scrim = Color.Black,
)

private fun darkScheme(c: Candy) = darkColorScheme(
    primary = c.accent,
    onPrimary = c.onAccent,
    primaryContainer = c.accentTint,
    onPrimaryContainer = mix(c.accent, Color.White, 0.35f),
    secondary = Neutral.MoonSoft,
    onSecondary = Neutral.NightGround,
    secondaryContainer = c.accentTint,
    onSecondaryContainer = Neutral.Moon,
    tertiary = c.correct,
    onTertiary = Color(0xFF0D2A0A),
    tertiaryContainer = c.correctTint,
    onTertiaryContainer = c.onCorrectTint,
    background = Neutral.NightGround,
    onBackground = Neutral.Moon,
    surface = Neutral.NightGround,
    onSurface = Neutral.Moon,
    surfaceVariant = Neutral.NightContainer,
    onSurfaceVariant = Neutral.MoonSoft,
    surfaceTint = c.accent,
    surfaceBright = Neutral.NightContainerHigh,
    surfaceDim = Neutral.NightGround,
    surfaceContainerLowest = Neutral.NightContainerLowest,
    surfaceContainerLow = Neutral.NightContainerLow,
    surfaceContainer = Neutral.NightContainer,
    surfaceContainerHigh = Neutral.NightContainerHigh,
    surfaceContainerHighest = Neutral.NightContainerHighest,
    outline = Neutral.NightOutline,
    outlineVariant = Neutral.NightLine,
    inverseSurface = Neutral.Moon,
    inverseOnSurface = Neutral.NightGround,
    inversePrimary = mix(c.accent, Color.Black, 0.4f),
    error = c.wrong,
    onError = Color(0xFF3B0A07),
    errorContainer = c.wrongTint,
    onErrorContainer = c.onWrongTint,
    scrim = Color.Black,
)

/** The learning language the app is currently themed for. */
val LocalLanguage = staticCompositionLocalOf { Languages.look("es-MX") }

/** True when the app theme is dark (independent of the reader's page theme). */
val LocalDark = staticCompositionLocalOf { false }

/** Candy colours for chunky components. */
val LocalCandy = staticCompositionLocalOf { lightCandy(Color(0xFF0F72EE), Color(0xFF0056BC), Color(0xFFE7F1FF)) }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun TaleGlossTheme(
    language: String? = null,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val look = Languages.look(language)
    // Switching language glides the colours to the new language rather than snapping.
    val spec = tween<Color>(450)
    val accent by animateColorAsState(if (darkTheme) look.dark else look.light, spec, label = "accent")
    val edge by animateColorAsState(if (darkTheme) look.darkEdge else look.lightEdge, spec, label = "edge")
    val tint by animateColorAsState(if (darkTheme) look.darkTint else look.lightTint, spec, label = "tint")
    val candy = if (darkTheme) darkCandy(accent, edge, tint) else lightCandy(accent, edge, tint)
    val scheme: ColorScheme = if (darkTheme) darkScheme(candy) else lightScheme(candy)
    CompositionLocalProvider(LocalLanguage provides look, LocalDark provides darkTheme, LocalCandy provides candy) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = TaleGlossShapes,
            typography = TaleGlossTypography,
            content = content,
        )
    }
}
