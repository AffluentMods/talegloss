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

// Two typefaces, two jobs: whatever is being learned is set in the book face (Literata), and
// everything the app says in English is in Nunito, so the two never blend together.
// Nunito for the interface: rounded and friendly, heavy for headings and buttons (Latin and
// Cyrillic; handles Russian stress marks). Literata for reading and book titles, so books still
// feel like books. Chinese, Japanese and Korean fall back to the system's Noto CJK fonts.

private fun nunito(weight: Int) = Font(
    R.font.nunito,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

private fun literata(weight: Int, italic: Boolean = false) = Font(
    if (italic) R.font.literata_italic else R.font.literata,
    weight = FontWeight(weight),
    style = if (italic) FontStyle.Italic else FontStyle.Normal,
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Sans = FontFamily(nunito(500), nunito(600), nunito(700), nunito(800), nunito(900))

val Serif = FontFamily(
    literata(400), literata(500), literata(600), literata(700),
    literata(400, italic = true), literata(500, italic = true),
)

private fun sans(size: Int, line: Int, weight: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = Sans,
    fontWeight = FontWeight(weight),
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
)

// Headings are heavy and tight; body text is semi-bold, because Nunito's regular weight reads
// thin on a phone.
internal val TaleGlossTypography = Typography(
    displayLarge = sans(48, 52, 900, -0.02),
    displayMedium = sans(40, 46, 900, -0.02),
    displaySmall = sans(34, 40, 900, -0.015),
    headlineLarge = sans(30, 36, 900, -0.01),
    headlineMedium = sans(26, 32, 800, -0.01),
    headlineSmall = sans(22, 28, 800, -0.005),
    titleLarge = sans(20, 26, 800),
    titleMedium = sans(17, 22, 800),
    titleSmall = sans(15, 20, 800),
    bodyLarge = sans(17, 25, 600),
    bodyMedium = sans(15, 22, 600),
    bodySmall = sans(13, 18, 600),
    labelLarge = sans(15, 20, 800, 0.01),
    labelMedium = sans(13, 16, 800, 0.01),
    labelSmall = sans(12, 16, 800, 0.02),
)

/** Text styles outside the Material scale. */
object TaleType {
    /** Book titles on covers and heroes. */
    val bookTitle = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.01).em)
    val bookTitleSmall = TextStyle(fontFamily = Serif, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, lineHeight = 21.sp)

    /** Target-language text the learner studies outside the reader (translations, cards). */
    val study = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Medium, fontSize = 19.sp, lineHeight = 27.sp)
    val studyLarge = TextStyle(fontFamily = Serif, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 38.sp)

    /** The small meaning written under a highlighted word. */
    val gloss = TextStyle(fontFamily = Sans, fontWeight = FontWeight(800), fontSize = 13.sp, lineHeight = 16.sp)

    /** Reader body; size and line height come from the reader settings. */
    fun reading(size: Float, lineHeight: Float, serif: Boolean = true) = TextStyle(
        fontFamily = if (serif) Serif else Sans,
        fontWeight = if (serif) FontWeight.Normal else FontWeight(600),
        fontSize = size.sp,
        lineHeight = (size * lineHeight).sp,
    )
}
