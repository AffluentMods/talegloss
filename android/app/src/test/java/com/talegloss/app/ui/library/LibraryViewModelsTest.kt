package com.talegloss.app.ui.library

import androidx.lifecycle.SavedStateHandle
import com.talegloss.app.TestApp
import com.talegloss.app.until
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewModelsTest {
    private val t = TestApp()

    @After fun close() = t.close()

    private suspend fun <T> ui(block: () -> T): T = withContext(Dispatchers.Main) { block() }
    private suspend fun library() = ui { LibraryViewModel(t.books, t.account) }
    private fun page(ids: IntRange, total: Int, language: String = "es") =
        """{"total":$total,"catalog_size":1000,"items":[${ids.joinToString(",") { """{"id":"$language$it","title":"T$it","language":"$language"}""" }}]}"""

    @Test fun aFailedLoadIsNotAnEmptyShelf() = runBlocking {
        t.on("GET /api/books", 500) { "{}" }
        val vm = library()
        ui { vm.refresh() }
        val failed = vm.state.until { !it.loading }
        assertNotNull(failed.booksError)
        t.on("GET /api/books") { "[]" }
        ui { vm.refresh() }
        assertTrue(vm.state.until { it.booksError == null }.books.isEmpty())
    }

    @Test fun theCatalogGoesOnPastTheFirstPage() = runBlocking {
        t.on("GET /api/discover") { a -> if ("offset=50" in a.path) page(50..79, 80) else page(0..49, 80) }
        val vm = library()
        ui { vm.search() }
        assertTrue(vm.state.until { it.catalog.size == 50 && !it.searching }.hasMore)
        ui { vm.loadMore() }
        val all = vm.state.until { it.catalog.size == 80 && !it.loadingMore }
        assertFalse(all.hasMore)
        assertEquals(80, all.catalog.map { it.id }.toSet().size)
    }

    @Test fun aFailedNextPageKeepsTheFirstAndCanBeRetried() = runBlocking {
        t.on("GET /api/discover") { page(0..49, 80) }
        val vm = library()
        ui { vm.search() }
        vm.state.until { it.catalog.size == 50 && !it.searching }
        t.on("GET /api/discover", 500) { "{}" }
        ui { vm.loadMore() }
        assertEquals(50, vm.state.until { it.catalogError != null && !it.loadingMore }.catalog.size)
        t.on("GET /api/discover") { page(50..79, 80) }
        ui { vm.retryCatalog() }
        vm.state.until { it.catalog.size == 80 }
        Unit
    }

    @Test fun aSlowAnswerForTheLastLanguageIsDropped() = runBlocking {
        t.on("GET /api/me") { TestApp.me("es-MX") }
        t.account.me()
        val late = CountDownLatch(1)
        t.onRaw("GET /api/discover") { a ->
            if ("es-MX" in a.path) { late.await(5, TimeUnit.SECONDS); t.json(page(0..9, 10, "es")) } else t.json(page(0..4, 5, "de"))
        }
        val vm = library()
        ui { vm.search() }
        vm.state.until { it.searching }
        delay(200)
        t.on("GET /api/me") { TestApp.me("de-DE") }
        t.account.me()
        vm.state.until { it.language == "de-DE" }
        ui { vm.search() }
        vm.state.until { it.catalog.size == 5 }
        late.countDown()
        delay(300)
        assertTrue(vm.state.value.catalog.all { it.language == "de" })
    }

    // ---------- one book ----------

    private suspend fun book() = ui { BookViewModel(SavedStateHandle(mapOf("id" to "b")), t.books, t.downloads) }

    @Test fun aBookBeingWrittenCanBeStopped() = runBlocking {
        t.on("GET /api/worker-status") { """{"pc_online":false,"waiting":2}""" }
        t.on("GET /api/narrators") { "[]" }
        t.on("GET /api/books/b") { TestApp.detail("b", extra = ""","generation":{"stage":"writing"}""") }
        t.on("POST /api/books/b/cancel") { "{}" }
        val vm = book()
        ui { vm.load() }
        val writing = vm.state.until { it.worker != null }
        assertTrue(writing.book!!.generation.active)
        assertFalse(writing.worker!!.pcOnline)
        t.on("GET /api/books/b") { TestApp.detail("b", extra = ""","generation":{"stage":"cancelled"}""") }
        ui { vm.stop() }
        assertTrue(vm.state.until { it.book?.generation?.halted == true }.error == null)
        assertEquals(1, t.sent("POST /api/books/b/cancel").size)
    }

    @Test fun aBookmarkThatCannotBeRemovedStays() = runBlocking {
        t.on("GET /api/narrators") { "[]" }
        t.on("GET /api/books/b") { TestApp.detail("b", extra = ""","bookmarks":[{"id":"m","chapter_index":0,"sentence_id":"c0p0s0"}]""") }
        val vm = book()
        ui { vm.load() }
        val mark = vm.state.until { it.book != null }.book!!.bookmarks.single()
        t.on("DELETE /api/books/b/bookmarks/m", 500) { "{}" }
        ui { vm.removeBookmark(mark) }
        assertEquals(1, vm.state.until { it.error != null && !it.busy }.book!!.bookmarks.size)
        t.on("DELETE /api/books/b/bookmarks/m") { "{}" }
        ui { vm.removeBookmark(mark) }
        assertNull(vm.state.until { it.book!!.bookmarks.isEmpty() && !it.busy }.error)
    }
}
