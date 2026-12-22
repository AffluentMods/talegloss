package com.talegloss.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

// A calm page with one loud thing on it. The main colour is the accent of the language being
// learned (see Languages.kt), and the greys are tinted with it, so each language feels like its own
// place. Cards are soft fills without outlines; only the main button on a screen is raised. Green
// and red mean right and wrong, and nothing else.

internal object Neutral {
    // Light
    val Ground = Color(0xFFFFFFFF)
    val Surface = Color(0xFFFFFFFF)
    val ContainerLowest = Color(0xFFFFFFFF)
    val ContainerLow = Color(0xFFF7F7F8)
    val Container = Color(0xFFF0F1F3)
    val ContainerHigh = Color(0xFFE9EBEE)
    val ContainerHighest = Color(0xFFDFE2E6)
    val Ink = Color(0xFF2B2D33)
    val InkSoft = Color(0xFF5F6673) // 5.8:1 on white, 4.9:1 on ContainerHigh
    val Outline = Color(0xFF8A909B) // 3.2:1 on white, for field and chip outlines
    val Line = Color(0xFFE2E5EA) // card borders and dividers
    val LineEdge = Color(0xFFCFD4DB) // the lip under white cards and buttons

    // Dark
    val NightGround = Color(0xFF131519)
    val NightSurface = Color(0xFF1B1E24)
    val NightContainerLowest = Color(0xFF1B1E24)
    val NightContainerLow = Color(0xFF1F2229)
    val NightContainer = Color(0xFF242830)
    val NightContainerHigh = Color(0xFF2B2F38)
    val NightContainerHighest = Color(0xFF343944)
    val Moon = Color(0xFFECEEF2)
    val MoonSoft = Color(0xFFA9B0BA)
    val NightOutline = Color(0xFF737A86)
    val NightLine = Color(0xFF333843)
    val NightLineEdge = Color(0xFF262A32)
}

internal val ErrorLight = Color(0xFFE8182C)
internal val ErrorDark = Color(0xFFFFB4AB)

/** Known, learning and new word tints used in the reader and vocabulary. */
internal object WordState {
    val KnownLight = Color(0xFF17723F)
    val KnownDark = Color(0xFF7FD9A3)
    val LearningLight = Color(0xFF985A00)
    val LearningDark = Color(0xFFF5B656)
}

/**
 * The fixed candy colours and the current language's button colours, for chunky components.
 * `accent` fills, `accentEdge` is the lip beneath, `accentText` is accent-coloured text that
 * stays readable on tints.
 */
data class Candy(
    val accent: Color,
    val onAccent: Color,
    val accentEdge: Color,
    val accentTint: Color,
    val accentText: Color,
    val card: Color,
    val line: Color,
    val lineEdge: Color,
    val correct: Color,
    val correctEdge: Color,
    val correctTint: Color,
    val onCorrectTint: Color,
    val wrong: Color,
    val wrongEdge: Color,
    val wrongTint: Color,
    val onWrongTint: Color,
    val sun: Color,
    val sunEdge: Color,
    val onSun: Color,
    val flame: Color,
    val gem: Color,
    val gemEdge: Color,
    val gemTint: Color,
    val violet: Color,
    val violetEdge: Color,
    val violetTint: Color,
    /** A second, slightly stronger soft fill: quiet buttons, tracks, segmented controls. */
    val fill: Color,
    /** The panel for the one thing that matters most on a screen, and the well sunk into it. */
    val hero: Color,
    val heroWell: Color,
    val onHero: Color,
    /** The highlighter behind a word being learned (see Gloss.kt). */
    val highlight: Color,
)

/** A grey that leans towards the language's colour, for fills and lines. */
private fun tinted(ground: Color, accent: Color, amount: Float): Color = lerp(ground, lerp(accent, Color(0xFF80868F), 0.3f), amount)

internal fun lightCandy(accent: Color, edge: Color, tint: Color) = Candy(
    accent = accent, onAccent = Color.White, accentEdge = edge, accentTint = tint, accentText = edge,
    card = tinted(Color.White, edge, 0.045f), line = tinted(Color.White, edge, 0.17f), lineEdge = tinted(Color.White, edge, 0.24f),
    fill = tinted(Color.White, edge, 0.10f),
    hero = accent, heroWell = edge, onHero = Color.White, highlight = lerp(tint, accent, 0.14f),
    correct = Color(0xFF19890E), correctEdge = Color(0xFF066800), correctTint = Color(0xFFE3F7E1), onCorrectTint = Color(0xFF066800),
    wrong = Color(0xFFE8182C), wrongEdge = Color(0xFFB9001C), wrongTint = Color(0xFFFFE8E4), onWrongTint = Color(0xFFB9001C),
    sun = Color(0xFFFFC800), sunEdge = Color(0xFFE0A800), onSun = Color(0xFF2B2D33), flame = Color(0xFFFF9600),
    gem = Color(0xFF117BC0), gemEdge = Color(0xFF005E96), gemTint = Color(0xFFDDF3FF),
    violet = Color(0xFF9A47FA), violetEdge = Color(0xFF7D1BD7), violetTint = Color(0xFFF3EBFF),
)

/** [vivid] is the language's daytime accent, which makes deep panels with real colour at night. */
internal fun darkCandy(accent: Color, edge: Color, tint: Color, vivid: Color) = Candy(
    accent = accent, onAccent = Color(0xFF14161A), accentEdge = edge, accentTint = tint, accentText = accent,
    card = tinted(Neutral.NightGround, accent, 0.06f), line = tinted(Neutral.NightGround, accent, 0.19f), lineEdge = tinted(Neutral.NightGround, accent, 0.24f),
    fill = tinted(Neutral.NightGround, accent, 0.13f),
    hero = lerp(Neutral.NightGround, vivid, 0.27f), heroWell = lerp(Neutral.NightGround, vivid, 0.44f), onHero = lerp(Color.White, accent, 0.2f),
    highlight = lerp(Neutral.NightGround, vivid, 0.46f),
    correct = Color(0xFF79D76B), correctEdge = Color(0xFF4AA63F), correctTint = Color(0xFF172E15), onCorrectTint = Color(0xFF9BE58F),
    wrong = Color(0xFFFF8A80), wrongEdge = Color(0xFFCC5F57), wrongTint = Color(0xFF3B1917), onWrongTint = Color(0xFFFFB0A8),
    sun = Color(0xFFFFC800), sunEdge = Color(0xFFC79B00), onSun = Color(0xFF2B2D33), flame = Color(0xFFFFA733),
    gem = Color(0xFF76C8F9), gemEdge = Color(0xFF499CCA), gemTint = Color(0xFF082A3B),
    violet = Color(0xFFC6A6FF), violetEdge = Color(0xFF9478CC), violetTint = Color(0xFF2A1F3F),
)

/** Reading page themes. Each is a ground and an ink; the reader keeps them independent of the app theme. */
enum class PageTheme(val ground: Color, val ink: Color, val soft: Color, val dark: Boolean) {
    Light(Color(0xFFFFFFFF), Color(0xFF1A1C20), Color(0xFF5E636D), false),
    Sepia(Color(0xFFF6EFE3), Color(0xFF2E2419), Color(0xFF6E5F4D), false),
    Grey(Color(0xFF2A2D33), Color(0xFFDADDE2), Color(0xFF9BA1AB), true),
    Night(Color(0xFF000000), Color(0xFFC9CCD2), Color(0xFF7D838D), true),
}

internal fun mix(a: Color, b: Color, amount: Float): Color = lerp(a, b, amount)
