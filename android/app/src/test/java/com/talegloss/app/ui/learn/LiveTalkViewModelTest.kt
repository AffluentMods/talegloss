package com.talegloss.app.ui.learn

import androidx.lifecycle.SavedStateHandle
import com.talegloss.app.R
import com.talegloss.app.audio.ListenProblem
import com.talegloss.app.audio.Speed
import com.talegloss.app.audio.TalkVoices
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.VoiceTurns
import com.talegloss.app.ui.LiveTalkRoute
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LiveTalkViewModelTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val voice = FakeVoice()
    private val focus = FakeFocus()
    private val settings = TalkSettings(MemoryPreferences())
    private val turnPath = "POST /api/tutor/conversations/c1/voice"

    private fun talk(kept: SavedStateHandle = SavedStateHandle()): LiveTalkViewModel {
        val c = """"id":"c1","language":"es-MX","title":"T","scenario":"free","correction_mode":"important","updated_at":"2026-01-01T00:00:00Z""""
        server.on("POST /api/tutor/conversations", "{$c}")
        server.on("GET /api/tutor/conversations/c1", """{$c,"messages":[]}""")
        val vm = onMain {
            LiveTalkViewModel(
                kept, LiveTalkRoute("new"), { id, args -> "$id ${args.joinToString()}" }, LearningRepository(server.account, server.offline), server.account,
                VoiceTurns(server.account), TalkVoices { voice }, focus, settings,
            )
        }
        eventually("Never got ready") { vm.state.value.phase == TalkPhase.Ready }
        return vm
    }

    private fun events(vararg e: Pair<String, String>) =
        MockResponse.Builder().addHeader("Content-Type", "text/event-stream").body(e.joinToString("") { (k, d) -> "event: $k\ndata: $d\n\n" }).build()

    private fun reply(text: String) = events("say" to """{"text":"$text","lang":"target"}""", "reply" to """{"text":"$text"}""", "done" to "{}")

    private fun LiveTalkViewModel.hear(text: String) = onMain {
        if (state.value.phase == TalkPhase.Ready) tap()
        onHeard(text, 0.9f)
    }

    @Test fun `interrupting a reply that never comes does not hold up the next turn`() {
        val silent = CountDownLatch(1)
        val first = AtomicBoolean(true)
        server.answer(turnPath) {
            if (first.getAndSet(false)) silent.await(20, TimeUnit.SECONDS)
            reply("Muy bien")
        }
        val vm = talk()
        vm.hear("Hola")
        eventually { server.count(turnPath) == 1 }
        onMain { vm.tap() }
        assertEquals(TalkPhase.Listening, vm.state.value.phase)
        assertTrue(vm.state.value.turns.single().interrupted)
        vm.hear("Otra cosa")
        eventually("The second turn is stuck in Thinking") { "Muy bien" in voice.said }
        silent.countDown()
    }

    @Test fun `the conversation is made once, however often Android recreates the screen`() {
        val kept = SavedStateHandle()
        talk(kept)
        talk(kept)
        assertEquals(1, server.count("POST /api/tutor/conversations"))
    }

    @Test fun `choices are kept for the next conversation`() {
        val vm = talk()
        onMain { vm.setSpeed(Speed.Slow); vm.setHandsFree(false); vm.setInterruptByTalking(false) }
        eventually { runBlocking { settings.prefs.first() }.let { it.speed == Speed.Slow && !it.handsFree && !it.interruptByTalking } }
        val again = talk()
        assertEquals(Speed.Slow, again.state.value.speed)
        assertFalse(again.state.value.handsFree)
        assertFalse(voice.bargeInEnabled)
    }

    @Test fun `turning the mic off stops listening for interruptions too`() {
        val vm = talk()
        assertTrue(voice.bargeInEnabled)
        onMain { vm.tap(); vm.setMuted(true) }
        assertFalse(voice.bargeInEnabled)
        assertEquals(TalkPhase.Ready, vm.state.value.phase)
    }

    @Test fun `a listening problem says what is wrong`() {
        val vm = talk()
        onMain { vm.tap(); vm.onListenError(ListenProblem.Network) }
        assertEquals(TalkPhase.Ready, vm.state.value.phase)
        assertEquals("${R.string.talk_hear_network} ", vm.state.value.error)
        onMain { vm.tap(); vm.onListenError(ListenProblem.Permission) }
        assertEquals(TalkFix.AllowMic, vm.state.value.fix)
    }

    @Test fun `a line that did not get through can be sent again`() {
        server.on(turnPath, """{"detail":"Busy"}""", 503)
        val vm = talk()
        vm.hear("Hola")
        eventually { vm.state.value.unsent }
        assertEquals("Busy", vm.state.value.error)
        server.answer(turnPath) { reply("Hola a ti") }
        onMain { vm.retry {} }
        eventually { "Hola a ti" in voice.said }
        assertEquals(listOf("Hola"), vm.state.value.turns.map { it.you })
        assertNull(vm.state.value.error)
    }

    @Test fun `an answer that ends before it began is an error, not endless thinking`() {
        server.answer(turnPath) { events("delta" to """{"text":"Ho"}""") }
        val vm = talk()
        vm.hear("Hola")
        eventually { vm.state.value.phase == TalkPhase.Ready }
        assertTrue(vm.state.value.unsent)
    }

    @Test fun `a call pauses the tutor, and the recognizer taking the sound does not`() {
        server.answer(turnPath) { reply("Muy bien") }
        val vm = talk()
        onMain { vm.tap(); focus.lost() }
        assertEquals(TalkPhase.Listening, vm.state.value.phase)
        vm.hear("Hola")
        eventually { vm.state.value.phase == TalkPhase.Speaking }
        onMain { focus.lost() }
        assertEquals(TalkPhase.Ready, vm.state.value.phase)
        assertFalse(focus.held)
    }

    @Test fun `without a voice the learner reads and says when to go on`() {
        server.answer(turnPath) { reply("Muy bien") }
        val vm = talk()
        vm.hear("Hola")
        eventually { vm.state.value.phase == TalkPhase.Speaking && vm.state.value.turns.last().tutor.isNotEmpty() }
        val before = voice.listening
        onMain { vm.onNoVoice(); voice.finish() }
        eventually { vm.state.value.phase == TalkPhase.Ready }
        assertEquals(before, voice.listening)
        assertEquals(TalkFix.GetVoice, vm.state.value.fix)
    }
}
