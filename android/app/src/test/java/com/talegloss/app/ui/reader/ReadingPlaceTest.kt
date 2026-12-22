package com.talegloss.app.ui.reader

import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.ProgressDto
import com.talegloss.app.data.api.SentenceDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadingPlaceTest {
    private val stored = ProgressDto(2, "c2p3s0", 0.5f)

    @Test fun peekingAtAnEarlierChapterKeepsThePlace() {
        val k = PlaceKeeper(stored)
        k.open(0, 0, chosen = true)
        assertTrue(k.lookingBack(0))
        assertNull(k.at(0, 5, "c0p5s0", 0.1f))
        assertEquals(2, k.kept?.chapterIndex)
    }

    @Test fun peekingAheadCountsOnlyOnceItIsRead() {
        val k = PlaceKeeper(stored)
        k.open(4, 0, chosen = true)
        assertNull(k.at(4, 0, "c4p0s0", 0.8f))
        assertNull(k.at(4, 1, "c4p1s0", 0.82f))
        assertNotNull(k.at(4, 2, "c4p2s0", 0.84f))
    }

    @Test fun turningThePageCountsAtOnce() {
        val k = PlaceKeeper(stored)
        k.open(3, 0, chosen = false)
        assertNotNull(k.at(3, 0, "c3p0s0", 0.6f))
    }

    @Test fun readingFromHereMovesThePlaceBackOnce() {
        val k = PlaceKeeper(stored)
        val to = k.rereadFrom(0, 0, "c0p0s0", 0f)
        assertTrue(to.reread)
        assertFalse(k.lookingBack(0))
        val next = k.at(0, 1, "c0p1s0", 0.02f)
        assertNotNull(next)
        assertFalse(next!!.reread)
    }

    private fun text(id: String, s: String) = ParagraphDto(id, sentences = listOf(SentenceDto(id, s)))

    @Test fun wordsCountOnceAndNoFasterThanAnyoneReads() {
        var now = 0L
        val meter = ReadingMeter { now }
        val ps = List(5) { text("p$it", "uno dos tres cuatro cinco") }
        now += 60_000
        meter.passed(0, 0, 2, ps)
        assertEquals(10, meter.take())
        meter.passed(0, 0, 2, ps) // scrolled up and down again
        assertEquals(0, meter.take())
        val quick = ReadingMeter { now }
        quick.passed(0, 0, 5, ps) // flicked through in no time
        assertEquals(0, quick.take())
    }

    @Test fun wordsAreCountedInTextWithoutSpaces() {
        assertEquals(5, wordsIn(text("a", "uno dos, tres - cuatro cinco.")))
        assertEquals(3, wordsIn(text("b", "我喜欢看书。")))
    }

    @Test fun everyWordOfAParagraphCanBeReachedWithoutTouch() {
        val layout = ParagraphLayout(ParagraphDto("p", sentences = listOf(SentenceDto("a", "¿Qué onda, güey?"), SentenceDto("b", "Es bien-conocido."))))
        assertEquals(listOf("Qué", "onda", "güey", "Es", "bien-conocido"), layout.words().map { it.word })
        assertEquals(listOf("a", "a", "a", "b", "b"), layout.words().map { it.sentence.id })
    }
}
