package com.talegloss.app.ui.learn

import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.profile.mistakeParts
import com.talegloss.app.ui.reader.ParagraphLayout
import com.talegloss.app.ui.reader.savedForms
import com.talegloss.app.ui.reader.shortMeaning
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.data.api.WordGlossDto
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TalkPartsTest {
    private fun target(t: String) = Piece(t, PieceKind.Target)
    private fun en(t: String) = Piece(t, PieceKind.Translation)
    private fun note(t: String) = Piece(t, PieceKind.Note)

    @Test fun aLineToSayStandsOnItsOwn() {
        val parts = replyParts(listOf(target("Buenas."), en("Hi."), note("Try saying:"), target("Con todo."), en("With everything."), note("Your turn.")))
        assertEquals(listOf(false, true, false), parts.map { it.trying })
        assertEquals(3, parts[1].pieces.size)
        assertEquals("Your turn.", parts[2].pieces.single().text)
    }

    @Test fun anOrdinaryReplyIsOneBubble() {
        assertEquals(1, replyParts(listOf(note("Good."), target("Hola."), en("Hello."))).size)
        assertTrue(replyParts(emptyList()).isEmpty())
    }

    @Test fun glossesSitOnTheirWords() {
        val marks = glossesIn("Que rico, comi tacos.", listOf(VocabItemDto("rico", "rico", "adj", "tasty; rich"), VocabItemDto("sopa", "sopa", "noun", "soup")))
        assertEquals(listOf(4..7), marks.map { it.range })
        assertEquals("tasty", marks.single().label)
    }

    @Test fun shortMeaningsFitUnderAWord() {
        assertEquals("shared van", shortMeaning("shared van (Mexico)"))
        assertEquals("to leave", shortMeaning("to leave; to go out"))
        assertEquals("(filler)", shortMeaning("(filler)"))
    }

    @Test fun savedWordsAreFoundByFormAndByDictionaryForm() {
        assertEquals(listOf("la carretera", "carretera"), savedForms("La carretera"))
        assertEquals(listOf("se me hizo tarde"), savedForms("se me hizo tarde"))
        val p = ParagraphLayout(ParagraphDto(id = "p", sentences = listOf(SentenceDto("s", "La carretera subio.", words = listOf(WordGlossDto("subio", lemma = "subir"))))))
        assertEquals(listOf(3..11, 13..17), p.savedRanges(setOf("carretera", "subir")))
        assertTrue(p.savedRanges(emptySet()).isEmpty())
    }

    @Test fun rememberedMistakesSplitIntoSlipAndFix() {
        assertEquals("yo fui", mistakeParts("yo fue \u2192 yo fui")?.right)
        assertNull(mistakeParts("ser and estar"))
    }

    @Test fun reviewTimesReadLikeSpeech() {
        assertEquals(BackUnit.Minutes to 10, comesBackIn(10.0))
        assertEquals(BackUnit.Days to 1, comesBackIn(1440.0))
        assertEquals(BackUnit.Weeks to 2, comesBackIn(14 * 1440.0))
        assertEquals(BackUnit.Months to 3, comesBackIn(91 * 1440.0))
    }

    @Test fun dueTimesReadWithAndWithoutAnOffset() {
        val now = Instant.parse("2026-05-01T12:00:00Z")
        assertTrue(isDue("2026-05-01T11:59:00+00:00", now))
        assertTrue(isDue("2026-05-01T11:59:00", now))
        assertFalse(isDue("2026-05-01T14:30:00+02:00", now))
        assertFalse(isDue("soon", now))
    }
}
