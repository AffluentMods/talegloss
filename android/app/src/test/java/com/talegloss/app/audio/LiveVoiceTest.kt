package com.talegloss.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveVoiceTest {

    @Test
    fun `standalone hold on returns empty text and holdOn true`() {
        assertEquals("" to true, LiveVoice.stripHoldOn("Hold on"))
        assertEquals("" to true, LiveVoice.stripHoldOn("un momento"))
        assertEquals("" to true, LiveVoice.stripHoldOn("Espérame"))
        assertEquals("" to true, LiveVoice.stripHoldOn("I'm thinking."))
    }

    @Test
    fun `trailing hold on preserves speech before it`() {
        assertEquals("Quiero pedir" to true, LiveVoice.stripHoldOn("Quiero pedir, hold on"))
        assertEquals("Quiero dos tacos" to true, LiveVoice.stripHoldOn("Quiero dos tacos un momento"))
        assertEquals("Ich möchte" to true, LiveVoice.stripHoldOn("Ich möchte einen Moment"))
        assertEquals("Je voudrais" to true, LiveVoice.stripHoldOn("Je voudrais, attends"))
    }

    @Test
    fun `normal speech without hold on is unchanged`() {
        assertEquals("Quiero la roja" to false, LiveVoice.stripHoldOn("Quiero la roja"))
        assertEquals("Wait for the bus" to false, LiveVoice.stripHoldOn("Wait for the bus"))
        assertEquals("" to false, LiveVoice.stripHoldOn("   "))
    }

    @Test
    fun `syllables made only of separators say nothing`() {
        assertTrue(LiveVoice.expandSpeech(Speech("- -", target = true, pace = "syllables"), Speed.Normal).isEmpty())
    }

    @Test
    fun `a single syllable is said once without pauses`() {
        val steps = LiveVoice.expandSpeech(Speech("sol", target = true, pace = "syllables"), Speed.Normal)
        assertEquals(1, steps.size)
        assertEquals("sol", (steps[0] as LiveVoice.Step.Utter).text)
    }

    @Test
    fun `syllables are said apart then together`() {
        val steps = LiveVoice.expandSpeech(Speech("ca-sa", target = true, pace = "syllables"), Speed.Normal)
        val said = steps.filterIsInstance<LiveVoice.Step.Utter>().map { it.text }
        assertEquals(listOf("ca", "sa", "casa"), said)
        assertTrue(steps.none { it is LiveVoice.Step.Utter && it.text.isBlank() })
    }
}
