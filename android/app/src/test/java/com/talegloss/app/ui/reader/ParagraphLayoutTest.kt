package com.talegloss.app.ui.reader

import com.talegloss.app.data.api.ExpressionGlossDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParagraphLayoutTest {
    private val layout = ParagraphLayout(
        ParagraphDto(
            id = "c0p0",
            sentences = listOf(
                SentenceDto("c0p0s0", "¿Qué onda, güey?"),
                SentenceDto("c0p0s1", "El zorro se despierta temprano."),
                SentenceDto("c0p0s2", "Es un lugar bien-conocido, ¿no?"),
            ),
        ),
    )

    private fun wordAt(fragment: String, offsetInFragment: Int = 1): String? {
        val i = layout.text.indexOf(fragment) + offsetInFragment
        return layout.wordAt(i)?.first
    }

    @Test fun joinsSentencesWithSingleSpaces() {
        assertEquals("¿Qué onda, güey? El zorro se despierta temprano. Es un lugar bien-conocido, ¿no?", layout.text)
    }

    @Test fun findsAccentedWords() {
        assertEquals("Qué", wordAt("Qué"))
        assertEquals("güey", wordAt("güey", 2))
        assertEquals("despierta", wordAt("despierta", 5))
    }

    @Test fun keepsHyphenatedWordsTogether() {
        assertEquals("bien-conocido", wordAt("conocido"))
    }

    @Test fun punctuationAndSpacesAreNotWords() {
        assertNull(layout.wordAt(layout.text.indexOf("¿")))
        assertNull(layout.wordAt(layout.text.indexOf(" El") ))
    }

    @Test fun tapRightAfterAWordStillSelectsIt() {
        val end = layout.text.indexOf("onda") + 4 // the comma after "onda"
        assertEquals("onda", layout.wordAt(end)?.first)
    }

    @Test fun mapsOffsetsToSentences() {
        assertEquals("c0p0s0", layout.sentenceAt(2)!!.first.id)
        assertEquals("c0p0s1", layout.sentenceAt(layout.text.indexOf("zorro"))!!.first.id)
        assertEquals("c0p0s2", layout.sentenceAt(layout.text.length - 1)!!.first.id)
    }

    @Test fun matchExpressionHandlesGermanAndSpanishQuotes() {
        val sentence = SentenceDto(
            id = "c0p0s0",
            text = "Auf dem Herz stand „Kleine Hexe“.",
            expressions = listOf(ExpressionGlossDto("„Kleine Hexe“", "Little Witch")),
        )
        assertEquals("Little Witch", matchExpression(sentence, "Kleine")?.meaning)
        assertEquals("Little Witch", matchExpression(sentence, "hexe")?.meaning)
        assertNull(matchExpression(sentence, "Herz"))
    }
}
