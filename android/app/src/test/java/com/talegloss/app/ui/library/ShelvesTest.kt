package com.talegloss.app.ui.library

import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.ProgressDto
import org.junit.Assert.assertEquals
import org.junit.Test

class ShelvesTest {
    private fun book(id: String, level: String = "", status: String = "ready", percent: Float? = null, at: String = "") =
        BookDto(id = id, kind = "original", title = id, language = "es-MX", level = level, status = status,
            progress = percent?.let { ProgressDto(chapterIndex = 0, percent = it, updatedAt = at) })

    @Test fun booksNearTheLearnersLevelComeFirst() {
        val shelves = arrangeShelves(
            listOf(book("c1", "C1"), book("a1", "A1"), book("b1", "B1"), book("a2", "A2"), book("b2", "B2"), book("own")),
            "A2",
        )
        assertEquals(listOf(ShelfKind.YourLevel, ShelfKind.Easier, ShelfKind.Harder, ShelfKind.Own), shelves.map { it.first })
        assertEquals(listOf("b1", "b2", "c1"), shelves.first { it.first == ShelfKind.Harder }.second.map { it.id })
    }

    @Test fun startedBooksAreNewestFirstAndFinishedOnesGoLast() {
        val shelves = arrangeShelves(
            listOf(book("old", "A1", percent = 0.2f, at = "2026-01-01"), book("done", "A1", percent = 1f), book("new", "C1", percent = 0.1f, at = "2026-02-01"), book("w", status = "processing")),
            "A1",
        )
        assertEquals(listOf(ShelfKind.Writing, ShelfKind.Reading, ShelfKind.Finished), shelves.map { it.first })
        assertEquals(listOf("new", "old"), shelves[1].second.map { it.id })
    }

    @Test fun authorsReadTheWayTheyAreSaid() {
        assertEquals("Horacio Quiroga", readableAuthor("Quiroga, Horacio, 1878-1937"))
        assertEquals("Homer", readableAuthor("Homer, 751? BCE-651? BCE"))
        assertEquals("Jacob Grimm, Wilhelm Grimm", readableAuthor("Grimm, Jacob, 1785-1863; Grimm, Wilhelm, 1786-1859"))
        assertEquals("H. G. Wells", readableAuthor("Wells, H. G. (Herbert George), 1866-1946"))
        assertEquals("", readableAuthor(""))
    }
}
