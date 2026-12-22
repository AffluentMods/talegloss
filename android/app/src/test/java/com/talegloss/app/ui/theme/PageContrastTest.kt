package com.talegloss.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

class PageContrastTest {
    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test fun textIsReadableOnEveryPage() {
        for (p in PageTheme.entries) {
            assertTrue("$p ink", contrast(p.ink, p.ground) >= 7f)
            assertTrue("$p soft", contrast(p.soft, p.ground) >= 4.5f)
        }
    }

    @Test fun quietTextOnDuskIsReadableInTintedBoxesToo() {
        val box = mix(PageTheme.Grey.ground, Color.White, 0.16f)
        assertTrue(contrast(PageTheme.Grey.soft, box) >= 4.5f)
    }
}
