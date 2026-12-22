package com.talegloss.app.ui.reader

import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import org.junit.Assert.assertEquals
import org.junit.Test

class UnspacedWordsTest {
    private val sentence = "私は図書館で本を読みます。"

    // Stands in for ICU on the JVM: the splits a dictionary breaker gives for this sentence.
    private val fakeBreaks: (String) -> List<IntRange> = { text ->
        listOf("私", "は", "図書館", "で", "本", "を", "読みます").map { w ->
            val at = text.indexOf(w)
            at until at + w.length
        }
    }

    private fun layout(breaks: (String) -> List<IntRange>) = ParagraphLayout(
        ParagraphDto(id = "p0", sentences = listOf(SentenceDto(id = "s0", text = sentence))),
        breaks,
    )

    @Test fun importedJapaneseTapsWholeWordsWithoutGlosses() {
        val l = layout(fakeBreaks)
        assertEquals("図書館", l.wordAt(sentence.indexOf("書"))?.first)
        assertEquals("読みます", l.wordAt(sentence.indexOf("み"))?.first)
    }

    @Test fun fallsBackToOneCharacterWhenTheBreakerFails() {
        val l = layout { error("no ICU here") }
        assertEquals("書", l.wordAt(sentence.indexOf("書"))?.first)
    }

    @Test fun sentencesJoinWithoutASpaceOnlyInUnspacedText() {
        fun joined(vararg s: String) = ParagraphLayout(ParagraphDto(id = "p", sentences = s.mapIndexed { i, t -> SentenceDto("s$i", t) }), fakeBreaks).text
        assertEquals("猫である。名前はまだ無い。", joined("猫である。", "名前はまだ無い。"))
        assertEquals("Bueno… Vamos.", joined("Bueno…", "Vamos."))
    }
}
