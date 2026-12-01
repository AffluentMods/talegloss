package com.talegloss.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.talegloss.app.R

// Geologica for the interface (Latin, Cyrillic, Greek; handles Russian stress marks).
// Literata for reading and book titles, designed for long-form reading on screens.
// Chinese, Japanese and Korean fall back to the system's Noto CJK fonts.

private fun geologica(weight: Int) = Font(
    R.font.geologica,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private fun literata(weight: Int, italic: Boolean = false) = Font(
    if (italic) R.font.literata_italic else R.font.literata,
    weight = FontWeight(weight),
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Sans = FontFamily(geologica(300), geologica(400), geologica(500), geologica(600), geologica(700))

val Serif = FontFamily(
    literata(400), literata(500), literata(600), literata(700),
    literata(400, italic = true), literata(500, italic = true),
)

private fun sans(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
    fontFamily = Sans,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

internal val TaleGlossTypography = Typography(
    displayLarge = sans(48, 52, FontWeight.SemiBold, -0.025),
    displayMedium = sans(40, 46, FontWeight.SemiBold, -0.022),
    displaySmall = sans(34, 40, FontWeight.SemiBold, -0.02),
    headlineLarge = sans(30, 36, FontWeight.SemiBold, -0.018),
    headlineMedium = sans(26, 32, FontWeight.SemiBold, -0.015),
    headlineSmall = sans(22, 28, FontWeight.SemiBold, -0.01),
    titleLarge = sans(20, 26, FontWeight.SemiBold, -0.005),
    titleMedium = sans(16, 22, FontWeight.SemiBold),
    titleSmall = sans(14, 20, FontWeight.SemiBold),
    bodyLarge = sans(16, 24, FontWeight.Normal),
    bodyMedium = sans(15, 22, FontWeight.Normal),
    bodySmall = sans(13, 18, FontWeight.Normal),
    labelLarge = sans(14, 20, FontWeight.Medium),
    labelMedium = sans(13, 16, FontWeight.Medium),
    labelSmall = sans(12, 16, FontWeight.Medium),
)

/** Text styles outside the Material scale. */
object TaleType {
    /** Book titles on covers and heroes. */
    val bookTitle = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.01).em)
    val bookTitleSmall = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp)

    /** Target-language text the learner studies outside the reader (translations, cards). */
    val study = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Normal, fontSize = 20.sp, lineHeight = 30.sp)
    val studyLarge = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Medium, fontSize = 30.sp, lineHeight = 38.sp, letterSpacing = (-0.01).em)

    /** Reader body; size and line height come from the reader settings. */
    fun reading(size: Float, lineHeight: Float, serif: Boolean = true) = TextStyle(
        fontFamily = if (serif) Serif else Sans,
        fontWeight = FontWeight.Normal,
        fontSize = size.sp,
        lineHeight = (size * lineHeight).sp,
    )
}
