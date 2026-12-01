package com.talegloss.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

// Neutral, slightly cool surfaces. The only strong colour in the app is the accent of the
// language being learned (see Languages.kt), so switching language visibly recolours the app.

internal object Neutral {
    // Light
    val Ground = Color(0xFFF5F6F8)
    val Surface = Color(0xFFFFFFFF)
    val ContainerLowest = Color(0xFFFFFFFF)
    val ContainerLow = Color(0xFFF0F1F4)
    val Container = Color(0xFFEAECF0)
    val ContainerHigh = Color(0xFFE3E6EA)
    val ContainerHighest = Color(0xFFDCDFE4)
    val Ink = Color(0xFF15171C)
    val InkSoft = Color(0xFF555B66) // 6.3:1 on Ground
    val Outline = Color(0xFF858B95) // 3.3:1 on Ground, for control borders
    val OutlineSoft = Color(0xFFDADDE2) // dividers only

    // Dark
    val NightGround = Color(0xFF0E1013)
    val NightSurface = Color(0xFF14171B)
    val NightContainerLowest = Color(0xFF0B0D10)
    val NightContainerLow = Color(0xFF181B20)
    val NightContainer = Color(0xFF1D2026)
    val NightContainerHigh = Color(0xFF252930)
    val NightContainerHighest = Color(0xFF2E323A)
    val Moon = Color(0xFFE8EAEE)
    val MoonSoft = Color(0xFFA2A8B2) // 7.6:1 on NightGround
    val NightOutline = Color(0xFF6E747E)
    val NightOutlineSoft = Color(0xFF2B2F36)
}

internal val ErrorLight = Color(0xFFBA1A1A)
internal val ErrorDark = Color(0xFFFFB4AB)

/** Known, learning and new word tints used in the reader and vocabulary. */
internal object WordState {
    val KnownLight = Color(0xFF1B7A47)
    val KnownDark = Color(0xFF7FD9A3)
    val LearningLight = Color(0xFFB26A00)
    val LearningDark = Color(0xFFF5B656)
}

/** Reading page themes. Each is a ground and an ink; the reader keeps them independent of the app theme. */
enum class PageTheme(val ground: Color, val ink: Color, val soft: Color, val dark: Boolean) {
    Light(Color(0xFFFFFFFF), Color(0xFF1A1C20), Color(0xFF5E636D), false),
    Sepia(Color(0xFFF6EFE3), Color(0xFF2E2419), Color(0xFF6E5F4D), false),
    Grey(Color(0xFF2A2D33), Color(0xFFDADDE2), Color(0xFF9BA1AB), true),
    Night(Color(0xFF000000), Color(0xFFC9CCD2), Color(0xFF7D838D), true),
}

internal fun mix(a: Color, b: Color, amount: Float): Color = lerp(a, b, amount)
