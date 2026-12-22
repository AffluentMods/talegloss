package com.talegloss.app.audio

import com.talegloss.app.data.api.AudioSegmentDto
import com.talegloss.app.data.api.ChapterAudioDto
import com.talegloss.app.data.api.ChapterContentDto
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListeningTest {
    private fun chapter(index: Int, hasNext: Boolean) = ChapterDto(
        "b", index, "t",
        ChapterContentDto(List(4) { ParagraphDto("p$it", sentences = listOf(SentenceDto("s$it", "Hola."))) }),
        hasNext,
        audio = ChapterAudioDto("/x.mp3", 4.0, List(4) { AudioSegmentDto("s$it", it.toDouble(), it + 0.9) }),
    )

    @Test fun thePlaceFollowsTheVoice() {
        val p = placeWhileListening(chapter(1, true), 2_500, 4, ended = false)!!
        assertEquals("s2", p.sentenceId)
        assertEquals((1 + 0.5f) / 4, p.percent, 0.001f)
        assertEquals("listen", p.mode)
    }

    @Test fun onlyTheLastChapterFinishesTheBook() {
        assertEquals(1f, placeWhileListening(chapter(3, false), 3_900, 4, ended = true)!!.percent, 0f)
        assertEquals(0.4375f, placeWhileListening(chapter(1, true), 3_900, 4, ended = true)!!.percent, 0.001f)
        assertNull(placeWhileListening(chapter(1, true).copy(audio = ChapterAudioDto()), 100, 4, ended = false))
    }

    @Test fun onlyTimeReallyHeardCounts() {
        var now = 0L
        val clock = ListeningClock { now }
        clock.run(true)
        now += 10_600
        clock.run(true)
        assertEquals(10, clock.take())
        now += 500
        clock.run(false)
        assertEquals("the rest of a second is kept", 1, clock.take())
        now += 60_000 // paused
        clock.run(true)
        assertEquals(0, clock.take())
    }
}
