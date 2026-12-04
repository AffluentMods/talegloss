package com.talegloss.app.ui.home

import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.ProgressDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeShelfTest {
    private val me = MeDto("owner", "Owner", "en", "ja-JP", "10", emptyList())

    private fun book(id: String, lang: String = "ja-JP", status: String = "ready", progress: Float? = null) =
        BookDto(id = id, kind = "original", title = id, language = lang, status = status,
            progress = progress?.let { ProgressDto(chapterIndex = 0, percent = it) })

    @Test fun splitsBooksForTheCurrentLanguage() {
        val s = shelves(
            listOf(book("a", progress = 0.4f), book("b"), book("c", status = "processing"), book("d", lang = "de-DE"), book("e", progress = 1f)),
            "ja-JP",
        )
        assertEquals(listOf("a"), s.reading.map { it.id })
        assertEquals(listOf("b"), s.unread.map { it.id })
        assertEquals(listOf("c"), s.writing.map { it.id })
    }

    @Test fun firstBookCardOnlyWhenTheShelfReallyIsEmpty() {
        assertTrue(showStartCard(HomeState(me = me, loaded = true)))
    }

    @Test fun failedLoadNeverShowsTheFirstBookCard() {
        assertFalse(showStartCard(HomeState(me = me, loaded = true, booksFailed = true, error = "Can't reach the server.")))
    }

    @Test fun noFirstBookCardWhileBooksExist() {
        assertFalse(showStartCard(HomeState(me = me, loaded = true, unread = listOf(book("b")))))
        assertFalse(showStartCard(HomeState(me = me, loaded = false)))
    }
}
