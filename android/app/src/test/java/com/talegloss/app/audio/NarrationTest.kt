package com.talegloss.app.audio

import com.talegloss.app.data.api.AudioSegmentDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NarrationTest {
    private val segs = listOf(
        AudioSegmentDto("a", 0.0, 1.8),
        AudioSegmentDto("b", 2.15, 4.0),
        AudioSegmentDto("c", 4.8, 7.2),
    )

    @Test fun findsSentencePlaying() {
        assertEquals("a", Narration.sentenceAt(segs, 500)?.id)
        assertEquals("b", Narration.sentenceAt(segs, 3000)?.id)
        assertEquals("c", Narration.sentenceAt(segs, 7000)?.id)
    }

    @Test fun pauseBetweenSentencesKeepsPreviousHighlighted() {
        assertEquals("a", Narration.sentenceAt(segs, 2000)?.id)
    }

    @Test fun emptyNarration() {
        assertNull(Narration.sentenceAt(emptyList(), 1000))
    }

    @Test fun nextAndPrevious() {
        assertEquals(4800L, Narration.neighbourMs(segs, 2500, +1))
        assertEquals(0L, Narration.neighbourMs(segs, 2300, -1)) // just started b: go back to a
        assertEquals(2150L, Narration.neighbourMs(segs, 3500, -1)) // well into b: restart b
        assertNull(Narration.neighbourMs(segs, 6000, +1)) // nothing after c
    }

    @Test fun startOfSentence() {
        assertEquals(4800L, Narration.startMs(segs, "c"))
        assertNull(Narration.startMs(segs, "zzz"))
    }
}
