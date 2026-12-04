package com.talegloss.app.audio

import org.junit.Assert.assertEquals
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
}
