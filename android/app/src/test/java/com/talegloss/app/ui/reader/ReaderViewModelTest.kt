package com.talegloss.app.ui.reader

import androidx.lifecycle.SavedStateHandle
import com.talegloss.app.MemoryPreferences
import com.talegloss.app.TestApp
import com.talegloss.app.data.ReaderSettings
import com.talegloss.app.eventually
import com.talegloss.app.until
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ReaderViewModelTest {
    private val t = TestApp()

    @Before fun book() {
        t.on("GET /api/books/b") { TestApp.detail("b", TestApp.place(1, "c1p4s0", 0.466)) }
        for (i in 0..2) t.on("GET /api/books/b/chapters/$i") { TestApp.chapter("b", i) }
        t.on("GET /api/vocabulary") { "[]" }
        t.on("PUT /api/books/b/progress") { TestApp.place(1, "s", 0.5) }
    }

    @After fun close() = t.close()

    private fun open(vararg route: Pair<String, Any>) = open(SavedStateHandle(mapOf("bookId" to "b", *route)))
    private fun open(handle: SavedStateHandle) = runBlocking(Dispatchers.Main) {
        ReaderViewModel(handle, t.books, t.learning, t.outbox, { error("no voice here") }, ReaderSettings(MemoryPreferences()), t.playback, t.app)
    }

    private suspend fun <T> ui(block: () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun ReaderViewModel.ready(chapter: Int) = state.until { it.chapter?.index == chapter && !it.loading }
    private suspend fun kept() = t.books.savedBooks().let { t.outbox.unsentProgress("b") }

    @Test fun opensWhereTheReaderStopped() = runBlocking {
        val vm = open()
        assertEquals(4, vm.ready(1).initialParagraph)
        assertNull("opening saves nothing", kept())
    }

    @Test fun thePlaceIsKeptTheMomentItChanges() = runBlocking {
        t.down = false
        val vm = open()
        vm.ready(1)
        t.down = true
        ui { vm.onVisible(6) }
        eventually { kept()?.sentenceId == "c1p6s0" }
        // Leaving and coming back without a connection opens there.
        assertEquals(6, open().ready(1).initialParagraph)
    }

    @Test fun lookingAtAnEarlierChapterDoesNotMoveThePlace() = runBlocking {
        val vm = open("chapter" to 0)
        assertEquals(1, vm.ready(0).placeInChapter)
        ui { vm.onVisible(5) }
        assertNull(kept())
        ui { vm.backToPlace() }
        assertEquals(4, vm.ready(1).initialParagraph)
        assertNull(vm.state.value.placeInChapter)
    }

    @Test fun readingFromHereMovesIt() = runBlocking {
        t.down = false
        val vm = open("chapter" to 0)
        vm.ready(0)
        t.down = true
        ui { vm.onVisible(3); vm.readFromHere() }
        eventually { kept()?.let { it.chapterIndex == 0 && it.sentenceId == "c0p3s0" && it.reread } == true }
        assertNull(vm.state.value.placeInChapter)
    }

    @Test fun afterAndroidClosedTheAppTheSameChapterOpens() = runBlocking {
        val handle = SavedStateHandle(mapOf("bookId" to "b"))
        val vm = open(handle)
        vm.ready(1)
        ui { vm.next() }
        vm.ready(2)
        ui { vm.onVisible(3) }
        val again = SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })
        assertEquals(3, open(again).ready(2).initialParagraph)
    }

    @Test fun bookmarksGoOnTheSentenceAndComeOff() = runBlocking {
        t.on("POST /api/books/b/bookmarks") { """{"id":"m1","chapter_index":1,"sentence_id":"c1p7s0"}""" }
        t.on("DELETE /api/books/b/bookmarks/m1") { "{}" }
        val vm = open()
        val sentence = vm.ready(1).chapter!!.content.paragraphs[7].sentences[0]
        ui { vm.bookmark(sentence) }
        eventually { t.sent("POST /api/books/b/bookmarks").isNotEmpty() }
        assertTrue(t.sent("POST /api/books/b/bookmarks").single().body.contains("c1p7s0"))
        assertTrue("c1p7s0" in vm.state.value.bookmarked)
        ui { vm.bookmark(sentence) }
        eventually { t.sent("DELETE /api/books/b/bookmarks/m1").isNotEmpty() || t.sent("GET /api/books/b").size > 1 }
        assertFalse("c1p7s0" in vm.state.value.bookmarked)
    }

    @Test fun aBookmarkThatFailsComesBackWithAMessage() = runBlocking {
        val vm = open()
        val sentence = vm.ready(1).chapter!!.content.paragraphs[7].sentences[0]
        ui { vm.bookmark(sentence) }
        assertTrue(vm.state.until { it.message != null }.bookmarked.isEmpty())
    }

    private suspend fun ReaderViewModel.tapGato() {
        val p = ready(1).chapter!!.content.paragraphs[5]
        ui { tapWord(p, p.sentences[0], "gato", 3..6) }
    }

    @Test fun aWordIsOnlySavedWithAMeaning() = runBlocking {
        t.on("POST /api/tutor/explain", 503) { """{"detail":"The tutor is busy"}""" }
        val vm = open()
        vm.tapGato()
        vm.state.until { (it.panel as? Panel.Word)?.error != null }
        ui { vm.saveWord() }
        assertTrue(vm.state.value.savedWords.isEmpty())

        t.on("POST /api/tutor/explain") {
            """{"cached":false,"result":{"selection":"gato","lemma":"gato","part_of_speech":"noun","meaning_in_context":"cat","grammar":"","sentence_translation":"","formality":"","pronunciation":"","confidence":"high"}}"""
        }
        ui { vm.retryPanel() }
        vm.state.until { (it.panel as? Panel.Word)?.explanation != null }
        t.on("POST /api/vocabulary") { """{"id":"v1","language":"es-MX","term":"gato","meaning":"cat","state":"new","due_at":"","reps":0}""" }
        t.on("DELETE /api/vocabulary/v1") { "{}" }
        ui { vm.saveWord() }
        assertTrue("gato" in vm.state.value.savedWords)
        eventually { t.sent("POST /api/vocabulary").size == 1 }
        eventually {
            ui { vm.unsaveWord() }
            t.sent("DELETE /api/vocabulary/v1").isNotEmpty()
        }
        vm.state.until { "gato" !in it.savedWords }
        assertEquals(1, t.sent("POST /api/vocabulary").size)
    }

    @Test fun thePageFollowsTheNarrationIntoTheNextChapter() = runBlocking {
        val vm = open()
        vm.ready(1)
        ui { t.playback.play(vm.state.value.book!!, vm.state.value.chapter!!, 0) }
        // The state flow may skip values, so let the reader notice the first chapter.
        kotlinx.coroutines.delay(100)
        ui { t.playback.playChapter(2) }
        vm.ready(2)
        Unit
    }

    @Test fun aChapterThatCannotBeLoadedCanBeTriedAgain() = runBlocking {
        t.on("GET /api/books/b/chapters/1", 500) { "{}" }
        val vm = open()
        assertNull(vm.state.until { it.error != null && !it.loading }.chapter)
        t.on("GET /api/books/b/chapters/1") { TestApp.chapter("b", 1) }
        ui { vm.retry() }
        assertEquals("still at the place", 4, vm.ready(1).initialParagraph)
    }
}
