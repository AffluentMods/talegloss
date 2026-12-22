package com.talegloss.app.ui.learn

import androidx.lifecycle.SavedStateHandle
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.ui.TutorChatRoute
import com.talegloss.app.ui.reader.ParagraphLayout
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LearnAndChatTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val repo get() = LearningRepository(server.account, server.offline)

    private fun word(id: String, language: String) = """{"id":"$id","language":"$language","term":"$id","state":"new","due_at":"2026-01-01T00:00:00Z","reps":0}"""

    private fun learn(): LearnViewModel {
        server.on("GET /api/progress", "{}")
        server.on("GET /api/course", """{"language":"es-MX","level":"A1","units":[]}""")
        val vm = onMain { LearnViewModel(repo, SilentSpeaker(), server.account) }
        onMain { server.account.me() }
        return vm
    }

    @Test fun `a slow answer for the old language never replaces the new one`() {
        val slow = CountDownLatch(1)
        server.answer("GET /api/vocabulary?language=es-MX") { slow.await(10, TimeUnit.SECONDS); TestServer.json("[${word("casa", "es-MX")}]") }
        server.on("GET /api/vocabulary?language=de-DE", "[${word("Haus", "de-DE")}]")
        server.on("PUT /api/me/preferences", TestServer.me("de-DE"))
        val vm = learn()
        eventually { server.count("GET /api/vocabulary") == 1 }
        onMain { server.account.setCurrentLanguage("de-DE") }
        eventually { vm.state.value.words?.singleOrNull()?.id == "Haus" }
        slow.countDown()
        Thread.sleep(200)
        assertEquals("Haus", vm.state.value.words?.single()?.id)
        assertEquals("de-DE", vm.state.value.language)
    }

    @Test fun `a list that failed to load is not an empty list`() {
        server.on("GET /api/vocabulary", "{}", 500)
        val vm = learn()
        eventually { vm.state.value.error != null && !vm.state.value.loading }
        assertNull(vm.state.value.words)
        server.on("GET /api/vocabulary", "[]")
        onMain { vm.refresh() }
        eventually { vm.state.value.words?.isEmpty() == true }
        assertNull(vm.state.value.error)
    }

    @Test fun `a removed word comes back where it was`() {
        server.on("GET /api/vocabulary", "[${word("uno", "es-MX")},${word("dos", "es-MX")},${word("tres", "es-MX")}]")
        val vm = learn()
        eventually { vm.state.value.words?.size == 3 }
        onMain { vm.deleteWord("dos") }
        assertEquals(listOf("uno", "tres"), vm.state.value.words?.map { it.id })
        onMain { vm.undo() }
        assertEquals(listOf("uno", "dos", "tres"), vm.state.value.words?.map { it.id })
        assertEquals(0, server.count("DELETE /api/vocabulary/dos"))
    }

    private val c = """"id":"c1","language":"es-MX","title":"T","scenario":"free","correction_mode":"important","updated_at":"2026-01-01T00:00:00Z""""
    private fun message(id: String, text: String) = """{"id":"$id","role":"assistant","content":"$text","created_at":"2026-01-01T00:00:00Z"}"""

    private fun chat(kept: SavedStateHandle = SavedStateHandle()) = onMain { TutorChatViewModel(kept, TutorChatRoute("new"), repo, SilentSpeaker()) }

    @Test fun `a chat that failed to open can be opened again and is made once`() {
        server.on("POST /api/tutor/conversations", "{$c}")
        server.on("GET /api/tutor/conversations/c1", "{}", 500)
        val kept = SavedStateHandle()
        val vm = chat(kept)
        eventually { vm.state.value.error != null && !vm.state.value.loading }
        assertFalse(vm.state.value.opened)
        server.on("GET /api/tutor/conversations/c1", """{$c,"messages":[${message("m1", "Hola")}]}""")
        onMain { vm.open() }
        eventually { vm.state.value.opened }
        val again = chat(kept)
        eventually { again.state.value.opened }
        assertEquals(1, server.count("POST /api/tutor/conversations"))
    }

    @Test fun `a message that failed to send goes back in the field`() {
        server.on("POST /api/tutor/conversations", "{$c}")
        server.on("GET /api/tutor/conversations/c1", """{$c,"messages":[]}""")
        server.on("POST /api/tutor/conversations/c1/messages", "{}", 500)
        val vm = chat()
        eventually { vm.state.value.opened }
        onMain { vm.setDraft("Hola"); vm.send() }
        eventually { !vm.state.value.sending }
        assertEquals("Hola", vm.state.value.draft)
        assertTrue(vm.state.value.messages.isEmpty())
    }

    @Test fun `a message is translated once, and an older server hides it`() {
        val path = "POST /api/tutor/conversations/c1/messages/m1/translate"
        server.on("POST /api/tutor/conversations", "{$c}")
        server.on("GET /api/tutor/conversations/c1", """{$c,"messages":[${message("m1", "Hola")},${message("m2", "Vale")}]}""")
        server.on(path, """{"translation":"Hello"}""")
        val vm = chat()
        eventually { vm.state.value.opened }
        val (m1, m2) = vm.state.value.messages
        onMain { vm.translate(m1) }
        eventually { vm.state.value.translations["m1"]?.text == "Hello" }
        onMain { vm.translate(m1) }
        assertEquals(false, vm.state.value.translations["m1"]?.shown)
        onMain { vm.translate(m1) }
        assertEquals(1, server.count(path))
        onMain { vm.translate(m2) }
        eventually { !vm.state.value.canTranslate }
    }

    @Test fun `every word of a line is offered to a screen reader`() {
        val layout = ParagraphLayout(ParagraphDto(id = "l", sentences = listOf(SentenceDto(id = "l", text = "¿Qué quieres, qué buscas?"))))
        assertEquals(listOf("Qué", "quieres", "qué", "buscas"), wordsOf(layout))
    }
}
