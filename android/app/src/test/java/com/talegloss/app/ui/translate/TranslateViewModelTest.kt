package com.talegloss.app.ui.translate

import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.SharedText
import com.talegloss.app.ui.learn.MainThread
import com.talegloss.app.ui.learn.SilentSpeaker
import com.talegloss.app.ui.learn.TestServer
import com.talegloss.app.ui.learn.eventually
import com.talegloss.app.ui.learn.onMain
import com.talegloss.app.ui.profile.MemoryViewModel
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TranslateViewModelTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    private val shared = SharedText()

    private fun answer(text: String, language: String) =
        """{"id":"$text","language":"$language","input_text":"$text","cached":false,"created_at":"2026-01-01T00:00:00Z","result":{"detected_language":"$language","natural_translation":"x","literal_translation":"x","explanation":"","formality":"neutral","naturalness":"natural","confidence":"high"}}"""
    private fun item(id: String) = """{"id":"$id","language":"es-MX","input_text":"$id","natural_translation":"x","created_at":"2026-01-01T00:00:00Z"}"""

    private fun screen() = onMain { TranslateViewModel(LearningRepository(server.account, server.offline), server.account, SilentSpeaker(), shared) }

    @Test fun `text shared into a fresh start uses the language being learned`() {
        server.on("GET /api/me", TestServer.me("de-DE"))
        server.on("POST /api/translate", answer("Haus", "de-DE"))
        shared.offer("Haus")
        val vm = screen()
        eventually { vm.state.value.response != null }
        assertTrue("\"language\":\"de-DE\"" in server.bodies("POST /api/translate").single())
        assertTrue(vm.state.value.fromShare)
        assertEquals("Haus", vm.state.value.response?.inputText)
    }

    @Test fun `sharing again replaces the search under way`() {
        val slow = CountDownLatch(1)
        server.answer("POST /api/translate") {
            if ("uno" in it.body!!.utf8()) { slow.await(5, TimeUnit.SECONDS); TestServer.json(answer("uno", "es-MX")) } else TestServer.json(answer("dos", "es-MX"))
        }
        val vm = screen()
        shared.offer("uno")
        eventually { server.count("POST /api/translate") == 1 }
        shared.offer("dos")
        eventually { vm.state.value.response?.inputText == "dos" }
        slow.countDown()
        Thread.sleep(150)
        assertEquals("dos", vm.state.value.response?.inputText)
    }

    @Test fun `going back to the question keeps the text`() {
        server.on("POST /api/translate", answer("Hola", "es-MX"))
        val vm = screen()
        onMain { vm.setInput("Hola"); vm.translate() }
        eventually { vm.state.value.response != null }
        onMain { vm.backToQuestion() }
        assertEquals("Hola", vm.state.value.input)
        assertNull(vm.state.value.response)
    }

    @Test fun `clearing the history can be undone`() {
        server.on("GET /api/translations", "[${item("uno")},${item("dos")}]")
        val vm = screen()
        eventually { vm.state.value.history.size == 2 }
        onMain { vm.clearHistory() }
        assertTrue(vm.state.value.history.isEmpty())
        assertEquals(2, vm.state.value.removed.size)
        onMain { vm.undo() }
        assertEquals(listOf("uno", "dos"), vm.state.value.history.map { it.id })
        assertEquals(0, server.count("DELETE /api/translations"))
    }

    @Test fun `memory that failed to load is not empty, and forgetting can be undone`() {
        server.on("GET /api/memory", "{}", 500)
        val vm = onMain { MemoryViewModel(NotebookRepository(server.account), server.account) }
        eventually { vm.state.value.error != null && !vm.state.value.loading }
        assertNull(vm.state.value.items)
        server.on("GET /api/memory", """[{"id":"a","kind":"fact","text":"Has a dog","language":"es-MX","last_seen_at":"2026-01-01T00:00:00Z"}]""")
        onMain { vm.load() }
        eventually { vm.state.value.items?.size == 1 }
        onMain { vm.forget(vm.state.value.items!!.single()) }
        assertEquals(0, vm.state.value.items?.size)
        onMain { vm.undo() }
        assertEquals("a", vm.state.value.items?.single()?.id)
    }
}
