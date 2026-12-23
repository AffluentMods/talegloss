package com.talegloss.app.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    surfaceVariant = c.fill,
    onSurfaceVariant = Neutral.InkSoft,
    surfaceTint = c.accent,
    surfaceBright = Neutral.Surface,
    surfaceDim = Neutral.ContainerHigh,
    surfaceContainerLowest = Neutral.ContainerLowest,
    surfaceContainerLow = c.card,
    surfaceContainer = c.card,
    surfaceContainerHigh = c.fill,
    surfaceContainerHighest = c.fill,
    outline = Neutral.Outline,
    outlineVariant = c.line,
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
    surfaceVariant = c.fill,
    onSurfaceVariant = Neutral.MoonSoft,
    surfaceTint = c.accent,
    surfaceBright = Neutral.NightContainerHigh,
    surfaceDim = Neutral.NightGround,
    surfaceContainerLowest = Neutral.NightContainerLowest,
    surfaceContainerLow = c.card,
    surfaceContainer = c.card,
    surfaceContainerHigh = c.fill,
    surfaceContainerHighest = c.fill,
    outline = Neutral.NightOutline,
    outlineVariant = c.line,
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
    // Switching language glides the colours to the new language; the first one is simply there.
    var before by remember { mutableStateOf(language) }
    val spec: AnimationSpec<Color> = if (before == null) snap() else tween(450)
    SideEffect { before = language }
    val accent by animateColorAsState(if (darkTheme) look.dark else look.light, spec, label = "accent")
    val edge by animateColorAsState(if (darkTheme) look.darkEdge else look.lightEdge, spec, label = "edge")
    val tint by animateColorAsState(if (darkTheme) look.darkTint else look.lightTint, spec, label = "tint")
    val vivid by animateColorAsState(look.light, spec, label = "vivid")
    val candy = if (darkTheme) darkCandy(accent, edge, tint, vivid) else lightCandy(accent, edge, tint)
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

/**
 * The reading page's own colours, whatever the app's theme is: everything inside, buttons and
 * panels included, is drawn to match [page]. Null keeps the app's.
 */
@Composable
fun PageStyle(page: PageTheme?, language: String?, content: @Composable () -> Unit) {
    val look = if (language == null) LocalLanguage.current else Languages.look(language)
    val dark = page?.dark ?: LocalDark.current
    val ground = page?.ground ?: MaterialTheme.colorScheme.background
    val candy = remember(look, dark, ground) {
        if (dark) darkCandy(look.dark, look.darkEdge, mix(ground, look.dark, 0.16f), look.light, ground)
        else lightCandy(look.light, look.lightEdge, mix(ground, look.light, 0.10f), ground)
    }
    val scheme = (if (dark) darkScheme(candy) else lightScheme(candy)).let {
        val ink = page?.ink ?: it.onSurface
        it.copy(background = ground, surface = ground, onBackground = ink, onSurface = ink, onSurfaceVariant = page?.soft ?: it.onSurfaceVariant)
    }
    CompositionLocalProvider(LocalLanguage provides look, LocalDark provides dark, LocalCandy provides candy) {
        MaterialTheme(colorScheme = scheme, shapes = TaleGlossShapes, typography = TaleGlossTypography) {
            CompositionLocalProvider(LocalContentColor provides scheme.onSurface, content = content)
        }
    }
}
