package com.talegloss.app.ui.components

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextDecoration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GlossTest {
    @Test fun findsWholeWordsOnly() {
        assertEquals(12..13, findSpan("Esta casa y es mia, es tuya", "es"))
        assertNull(findSpan("Estamos listos", "esta"))
        assertEquals(0..3, findSpan("Hola, amigo", "hola"))
        assertEquals(20..21, findSpan("Esta casa y es mia, es tuya", "es", from = 14))
    }

    @Test fun findsPhrasesAndUnspacedText() {
        assertEquals(8..20, findSpan("Perdon, se hizo tarde", "se hizo tarde"))
        assertEquals(2..3, findSpan("\u6211\u5728\u5b78\u6821", "\u5b78\u6821"))
    }

    @Test fun repeatedSlipsLandOnDifferentWords() {
        val at = locate("Yo fue y luego fue otra vez", listOf(Fix("fue", "fui"), Fix("fue", "fui")))
        assertEquals(listOf(3..5, 15..17), at.map { it.first })
    }

    @Test fun fixesThatAreNotThereAreLeftOut() {
        assertTrue(locate("Todo bien", listOf(Fix("mal", "bien"), Fix("", "x"), Fix("Todo", "Todo"))).isEmpty())
    }

    @Test fun marksTheSlipAndWritesTheFixBesideIt() {
        val marked = markInline("Yo fue al mercado.", listOf(Fix("fue", "fui")), SpanStyle())
        assertEquals("Yo fue fui al mercado.", marked.text)
        val struck = marked.spanStyles.single { it.item.textDecoration == TextDecoration.LineThrough }
        assertEquals("fue", marked.text.substring(struck.start, struck.end))
    }
}
