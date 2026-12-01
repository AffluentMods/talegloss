package com.talegloss.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColors = lightColorScheme(
    primary = Terracotta,
    onPrimary = Paper,
    secondary = Teal,
    onSecondary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    surfaceVariant = PaperDim,
    onSurfaceVariant = InkSoft,
    surfaceContainer = PaperDim,
)

private val DarkColors = darkColorScheme(
    primary = TerracottaLight,
    onPrimary = Night,
    secondary = TealLight,
    onSecondary = Night,
    background = Night,
    onBackground = Moon,
    surface = Night,
    onSurface = Moon,
    surfaceVariant = NightRaised,
    onSurfaceVariant = MoonSoft,
    surfaceContainer = NightRaised,
)

@Composable
fun TaleGlossTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = TaleGlossTypography,
        content = content,
    )
}
