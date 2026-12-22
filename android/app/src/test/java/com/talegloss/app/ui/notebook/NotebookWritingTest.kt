package com.talegloss.app.ui.notebook

import androidx.lifecycle.SavedStateHandle
import com.talegloss.app.data.NotebookDraft
import com.talegloss.app.data.NotebookDrafts
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.ink.Handwriting
import com.talegloss.app.ink.InkPage
import com.talegloss.app.ink.StrokePoint
import com.talegloss.app.ui.EntryRoute
import com.talegloss.app.ui.learn.MainThread
import com.talegloss.app.ui.learn.SilentSpeaker
import com.talegloss.app.ui.learn.TestServer
import com.talegloss.app.ui.learn.eventually
import com.talegloss.app.ui.learn.onMain
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotebookWritingTest {
    @get:Rule(order = 0) val main = MainThread()
    @get:Rule(order = 1) val server = TestServer()
    @get:Rule(order = 2) val folder = TemporaryFolder()
    private val drafts by lazy { NotebookDrafts(folder.root) }

    private fun entry(id: String, body: String) =
        """{"id":"$id","kind":"journal","language":"es-MX","title":"","body":"$body","created_at":"2026-01-01T00:00:00Z","updated_at":"2026-01-01T00:00:00Z"}"""

    private fun editor(id: String, kept: SavedStateHandle = SavedStateHandle()): EntryViewModel {
        val vm = onMain { EntryViewModel(kept, EntryRoute(id), NotebookRepository(server.account), drafts, server.account, Handwriting(), SilentSpeaker()) }
        eventually("Never opened") { vm.state.value.busy == Busy.None }
        return vm
    }

    private fun kept() = runBlocking { drafts.all("demo") }

    @Test fun `writing the server never got is there after the app is closed`() {
        server.on("POST /api/notebook", "{}", 503)
        val handle = SavedStateHandle()
        val vm = editor("new", handle)
        onMain { vm.setBody("Hoy llueve"); vm.save().join() }
        assertTrue(vm.state.value.saveFailed)
        assertTrue(vm.state.value.dirty)
        val draft = kept().single()
        assertEquals("Hoy llueve", draft.body)
        // Android brings the screen back, or the learner opens it from the list.
        assertEquals("Hoy llueve", editor("new", handle).state.value.body)
        val again = editor(EntryViewModel.DRAFT_ROUTE + draft.key)
        assertTrue(again.state.value.recovered)
        server.on("POST /api/notebook", entry("e1", "Hoy llueve"))
        onMain { again.save().join() }
        assertFalse(again.state.value.dirty)
        eventually { kept().isEmpty() }
    }

    @Test fun `typing is kept on the phone a moment later, without saving`() {
        val vm = editor("new")
        onMain { vm.setBody("Hoy") }
        eventually { kept().singleOrNull()?.body == "Hoy" }
        assertEquals(0, server.count("POST /api/notebook"))
        onMain { vm.setBody("Hoy no"); vm.keepDraft() }
        assertEquals("Hoy no", kept().single().body)
    }

    @Test fun `what is typed while saving is not lost`() {
        val slow = CountDownLatch(1)
        server.answer("POST /api/notebook") { slow.await(5, TimeUnit.SECONDS); TestServer.json(entry("e1", "Uno")) }
        server.on("PUT /api/notebook/e1", entry("e1", "Uno dos"))
        val vm = editor("new")
        val saving = onMain { vm.setBody("Uno"); vm.save() }
        eventually { server.count("POST /api/notebook") == 1 }
        onMain { vm.setBody("Uno dos") }
        slow.countDown()
        onMain { saving.join() }
        assertTrue(vm.state.value.dirty)
        assertEquals("Uno dos", vm.state.value.body)
        assertEquals("e1", kept().single().entryId)
        // Opened from the list by its own id, the change is still found.
        server.on("GET /api/notebook/e1", entry("e1", "Uno"))
        val again = editor("e1")
        assertEquals("Uno dos", again.state.value.body)
        onMain { again.save().join() }
        eventually { kept().isEmpty() }
        assertEquals(1, server.count("POST /api/notebook"))
    }

    @Test fun `nothing changes while the server checks`() {
        val slow = CountDownLatch(1)
        server.on("POST /api/notebook", entry("e1", "Uno"))
        server.answer("POST /api/notebook/e1/check") { slow.await(5, TimeUnit.SECONDS); TestServer.json(entry("e1", "Uno")) }
        val vm = editor("new")
        val checking = onMain { vm.setBody("Uno"); vm.check() }
        eventually { server.count("POST /api/notebook/e1/check") == 1 }
        assertTrue(vm.state.value.locked)
        onMain { vm.setBody("Otra cosa") }
        assertEquals("Uno", vm.state.value.body)
        slow.countDown()
        onMain { checking.join() }
        assertEquals(Busy.None, vm.state.value.busy)
    }

    @Test fun `an entry that cannot be loaded is not a blank page to write over`() {
        server.on("GET /api/notebook/e1", "{}", 500)
        val vm = editor("e1")
        assertTrue(vm.state.value.loadFailed)
        assertNotNull(vm.state.value.error)
        assertNull(onMain { vm.saveNow() })
        server.on("GET /api/notebook/e1", entry("e1", "Hola"))
        onMain { vm.open() }
        eventually { vm.state.value.body == "Hola" }
        assertFalse(vm.state.value.loadFailed)
        assertEquals(0, server.count("PUT /api/notebook/e1"))
    }

    @Test fun `deleting removes the draft too`() {
        server.on("GET /api/notebook/e1", entry("e1", "Hola"))
        server.on("DELETE /api/notebook/e1", "{}")
        val vm = editor("e1")
        onMain { vm.setBody("Hola!"); vm.keepDraft(); vm.delete().join() }
        assertTrue(vm.state.value.deleted)
        eventually { kept().isEmpty() }
    }

    @Test fun `drafts hold the page, and belong to one learner`() = runBlocking {
        val ink = InkPage(listOf(listOf(StrokePoint(1f, 2f, 3), StrokePoint(4f, 5f, 6))), 100f, 200f)
        drafts.keep("demo", NotebookDraft("k1", title = "T", ink = ink, handwriting = true)).join()
        assertEquals(ink, drafts.find("demo", "k1")?.ink)
        // Offline, before the learner is known, it is still the same one.
        assertEquals("T", NotebookDrafts(folder.root).find(null, "k1")?.title)
        assertNull(drafts.find("someone", "k1"))
        drafts.remove("k1", saved = NotebookDraft("k1", title = "Older")).join()
        assertEquals(1, drafts.all("demo").size)
    }

    @Test fun `a notebook that failed to load is not empty, and shows what is only on the phone`() {
        server.on("GET /api/notebook", "{}", 500)
        runBlocking { drafts.keep("demo", NotebookDraft("k1", language = "es-MX", body = "Hoy")).join() }
        val vm = onMain { NotebookViewModel(NotebookRepository(server.account), drafts, server.account).also { it.refresh() } }
        eventually { vm.state.value.error != null && !vm.state.value.loading && vm.state.value.unsent.size == 1 }
        assertNull(vm.state.value.entries)
    }
}
