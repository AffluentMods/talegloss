package com.talegloss.app.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HoldOnTest {
    private fun heard(vararg pieces: String) = HeardTurn().apply { pieces.forEach { add(it) } }

    @Test fun `sentences that only contain waiting words are left alone`() {
        listOf("Ella me espera", "No puedo ir en este momento", "Ich warte", "I can't wait", "Le train attend").forEach {
            assertEquals(it to false, LiveVoice.stripHoldOn(it))
        }
    }

    @Test fun `asking for a moment in the middle of an answer is left out`() {
        assertEquals("Quiero pedir dos tacos", heard("Quiero pedir, hold on", "dos tacos").text())
    }

    @Test fun `words that could have been the answer are kept when nothing follows`() {
        val turn = heard("Quiero dos tacos un momento")
        assertEquals("Quiero dos tacos", turn.soFar())
        assertEquals("Quiero dos tacos un momento", turn.text())
    }

    @Test fun `a clear hold on alone is not a turn`() {
        val turn = HeardTurn()
        assertTrue(turn.add("Hold on"))
        assertEquals("", turn.text())
    }

    @Test fun `a cleared turn starts empty`() {
        val turn = heard("Hola")
        assertFalse(turn.isEmpty)
        turn.clear()
        assertTrue(turn.isEmpty)
        assertEquals("", turn.text())
    }
}
