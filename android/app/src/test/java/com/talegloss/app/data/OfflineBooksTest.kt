package com.talegloss.app.data

import com.talegloss.app.TestApp
import com.talegloss.app.data.api.ProgressInDto
import com.talegloss.app.eventually
import com.talegloss.app.offline.Download
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineBooksTest {
    private val t = TestApp()

    @After fun close() = t.close()

    private fun fails(block: suspend () -> Unit) = assertThrows(UserFacingException::class.java) { runBlocking { block() } }

    // ---------- the account ----------

    @Test fun aPageThatIsNotTheServerIsExplained() {
        t.onRaw("GET /api/me") { mockwebserver3.MockResponse.Builder().code(200).addHeader("Content-Type", "text/html").body("<html>Sign in to the wifi</html>").build() }
        assertTrue(fails { t.account.me() }.message!!.contains("couldn't be read"))
        t.on("GET /api/me") { "" }
        assertTrue(fails { t.account.me() }.message!!.contains("couldn't be read"))
    }

    @Test fun aPlainHttpAddressIsRefusedWithTheReason() {
        val e = fails { t.account.connect("http://books.example") }
        assertTrue(e.message!!, e.message!!.contains("https", ignoreCase = true))
        assertEquals("not even tried", 0, t.asked.size)
    }

    @Test fun signingOutWorksWithTheServerGone() = runBlocking {
        t.on("GET /api/me") { TestApp.me() }
        t.on("GET /api/books") { "[${TestApp.book("b")}]" }
        t.account.me()
        t.books.books()
        t.store.chapter("b", 0).writeSafely("{}")
        var told = false
        t.account.onSignOut { told = true }
        t.down = true
        t.account.logout()
        assertFalse(t.account.signedIn())
        assertNull(t.account.profile.value)
        assertTrue(told)
        assertFalse(t.store.chapters.exists())
        assertTrue(t.books.savedBooks().isEmpty())
    }

    @Test fun theLearnerIsKnownWithoutAConnection() = runBlocking {
        t.on("GET /api/me") { TestApp.me("de-DE") }
        t.account.me()
        eventually { t.store.load("me", com.talegloss.app.data.api.MeDto.serializer()) != null }
        t.down = true
        assertEquals("de-DE", t.account.me().currentLanguage)
        assertTrue(t.account.offline.value)
    }

    @Test fun theLastLanguageIsKnownBeforeTheServerAnswers() = runBlocking {
        assertNull(t.account.lastLanguage())
        t.on("GET /api/me") { TestApp.me("de-DE") }
        t.account.me()
        eventually { t.account.lastLanguage() == "de-DE" }
        t.account.logout()
        assertNull("nothing of the last person is left", t.account.lastLanguage())
    }

    // ---------- books ----------

    @Test fun booksOpenOffline() = runBlocking {
        t.on("GET /api/books") { "[${TestApp.book("b")}]" }
        t.on("GET /api/books/b") { TestApp.detail("b") }
        t.on("GET /api/books/b/chapters/0") { TestApp.chapter("b", 0) }
        t.books.books(); t.books.book("b"); t.books.chapter("b", 0)
        t.down = true
        assertEquals("b", t.books.books().single().id)
        assertEquals(3, t.books.book("b").chapters.size)
        assertEquals("Chapter 0", t.books.chapter("b", 0).title)
        fails { t.books.chapter("b", 1) }
        Unit
    }

    @Test fun aDeletedBookIsNotShownFromThePhone() = runBlocking {
        t.on("GET /api/books/b") { TestApp.detail("b") }
        t.books.book("b")
        t.on("GET /api/books/b", 404) { """{"detail":"Book not found"}""" }
        assertEquals("Book not found", fails { t.books.book("b") }.message)
    }

    @Test fun aPlaceKeptOfflineShowsEverywhereAtOnce() = runBlocking {
        t.on("GET /api/books") { "[${TestApp.book("b", progress = TestApp.place(0, "c0p1s0", 0.05))}]" }
        t.on("GET /api/books/b") { TestApp.detail("b", TestApp.place(0, "c0p1s0", 0.05)) }
        t.books.books(); t.books.book("b")
        t.down = true
        t.books.saveProgress("b", ProgressInDto(1, "c1p4s0", 0.46f))
        assertEquals(1, t.books.books().single().progress?.chapterIndex)
        assertEquals("c1p4s0", t.books.book("b").progress?.sentenceId)
        // Back online, before the queue has been sent: the older place of the server doesn't win.
        t.down = false
        assertEquals("c1p4s0", t.books.book("b").progress?.sentenceId)
        // Once it is sent the server decides again.
        t.on("PUT /api/books/b/progress") { TestApp.place(1, "c1p4s0", 0.46) }
        assertTrue(t.outbox.flush())
        t.on("GET /api/books/b") { TestApp.detail("b", TestApp.place(2, "c2p0s0", 0.7)) }
        assertEquals(2, t.books.book("b").progress?.chapterIndex)
    }

    // ---------- downloads ----------

    private fun withSound(index: Int) = TestApp.chapter("b", index).dropLast(1) +
        ""","audio":{"url":"/api/books/b/files/audio/c$index.mp3","duration":1.0,"segments":[{"id":"c${index}p0s0","start":0.0,"end":1.0}]}}"""

    private fun downloadable() {
        t.on("GET /api/books/b") { TestApp.detail("b", extra = ""","has_cover":true""") }
        for (i in 0..2) {
            t.on("GET /api/books/b/chapters/$i") { withSound(i) }
            t.on("GET /api/books/b/files/audio/c$i.mp3") { "sound $i" }
        }
    }

    @Test fun aDownloadedBookPlaysAndReadsWithoutAConnection() = runBlocking {
        downloadable()
        t.downloads.start(t.books.book("b"))
        eventually { t.downloads.all.value["b"] != null }
        assertTrue("a missing cover doesn't stop it", t.downloads.run("b"))
        val d = t.downloads.all.value.getValue("b")
        assertEquals(Download.Status.Done, d.status)
        assertEquals(3, d.narrated)
        assertTrue(d.bytes > 0)
        t.down = true
        val ch = t.books.chapter("b", 2)
        assertTrue(t.books.audioUrl("b", ch)!!.startsWith("file://"))
        t.downloads.remove("b")
        eventually { !t.books.hasChapter("b", 0) && t.downloads.all.value.isEmpty() }
    }

    @Test fun aBrokenDownloadSaysSoAndCarriesOnLater() = runBlocking {
        downloadable()
        t.on("GET /api/books/b/files/audio/c1.mp3", 500) { "" }
        t.downloads.start(t.books.book("b"))
        eventually { t.downloads.all.value["b"] != null }
        t.downloads.run("b")
        assertEquals(Download.Status.Failed, t.downloads.all.value["b"]?.status)
        assertFalse("no half file is taken for sound", t.store.media("b", "audio/c1.mp3")!!.exists())
        t.on("GET /api/books/b/files/audio/c1.mp3") { "sound 1" }
        assertTrue(t.downloads.run("b"))
        assertEquals(Download.Status.Done, t.downloads.all.value["b"]?.status)
        assertEquals("what was there isn't fetched twice", 1, t.sent("GET /api/books/b/files/audio/c0.mp3").size)
    }
}
