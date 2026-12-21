package com.talegloss.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VoiceTurnsTest {

    @Test
    fun parseVoiceEventDecodesValidSayEvent() {
        val ev = parseVoiceEvent("say", """{"text":"Hola","lang":"target","pace":"slow"}""")
        assertEquals(VoiceEvent.Say("Hola", "target", "slow"), ev)
    }

    @Test
    fun parseVoiceEventWrapsMalformedJsonInUserFacingException() {
        try {
            parseVoiceEvent("say", "{not valid json")
            fail("Expected UserFacingException")
        } catch (e: UserFacingException) {
            assertTrue(e.message!!.contains("unreadable reply"))
        }
    }

    @Test
    fun parseVoiceEventTurnsServerErrorIntoUserFacingException() {
        try {
            parseVoiceEvent("error", """{"detail":"Monthly budget reached."}""")
            fail("Expected UserFacingException")
        } catch (e: UserFacingException) {
            assertEquals("Monthly budget reached.", e.message)
        }
    }
}
