package com.talegloss.app.widget

import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.ProgressDto
import com.talegloss.app.reminder.untilNext
import com.talegloss.app.reminder.worthReminding
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodayTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 3, day, hour, minute, 0, 0, zone)

    @Test fun theReminderIsAlwaysAhead() {
        assertEquals(Duration.ofHours(2), untilNext(at(10, 17), 19, 0))
        assertEquals(Duration.ofHours(24), untilNext(at(10, 19), 19, 0))
        assertEquals(Duration.ofHours(23), untilNext(at(10, 20), 19, 0))
        // The night the clocks go forward is an hour shorter.
        assertEquals(Duration.ofHours(22), untilNext(at(28, 20), 19, 0))
    }

    @Test fun noReminderOnceTheGoalIsReached() {
        val done = LearningProgressDto(todayXp = 30, dailyGoal = 30)
        assertFalse(worthReminding(done, current = true))
        assertTrue("yesterday's points say nothing about today", worthReminding(done, current = false))
        assertTrue(worthReminding(done.copy(todayXp = 10), current = true))
        assertTrue(worthReminding(null, current = true))
    }

    private fun book(id: String, language: String, percent: Float, on: String) =
        BookDto(id, "generated", "Book $id", language = language, status = "ready", chapterCount = 4, progress = ProgressDto(1, "s", percent, updatedAt = on))

    @Test fun theWidgetShowsTheBookLastReadInThisLanguage() {
        val books = listOf(book("old", "es-MX", 0.2f, "2026-01-01"), book("new", "es-MX", 0.4f, "2026-02-01"), book("done", "es-MX", 1f, "2026-03-01"), book("de", "de-DE", 0.4f, "2026-03-02"))
        val f = widgetFacts(books, LearningProgressDto(streakDays = 3, reviewsDue = 7), "es-MX")
        assertEquals("new", f.bookId)
        assertEquals(2, f.chapter)
        assertEquals(40, f.percent)
        assertEquals(7, f.due)
        assertNull(widgetFacts(emptyList(), null, "es-MX").bookId)
    }

    @Test fun aShortWidgetDropsLinesBeforeItCutsTheButtons() {
        val usual = widgetHeights(1f)
        assertTrue(usual.buttons < usual.whole)
        assertTrue("two rows of a phone's home screen show everything", usual.whole < 150f)
        assertTrue(widgetHeights(2f).whole > usual.whole)
    }
}
