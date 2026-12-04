package com.talegloss.app.ui.notebook

import com.talegloss.app.R
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotebookLabelsTest {
    private fun iso(daysAgo: Long): String =
        OffsetDateTime.now(ZoneId.systemDefault()).minusDays(daysAgo).toString()

    @Test
    fun todayAndYesterdayUseTheSuppliedWords() {
        assertEquals("hoy", friendlyDate(iso(0), "hoy", "ayer"))
        assertEquals("ayer", friendlyDate(iso(1), "hoy", "ayer"))
    }

    @Test
    fun olderDatesAreFormattedAndBareTimesAreRead() {
        val older = friendlyDate(iso(30), "today", "yesterday")
        assertTrue(older.isNotEmpty() && older != "today" && older != "yesterday")
        // A bare time (SQLite in development) still parses.
        assertTrue(friendlyDate(LocalDateTime.now().minusDays(40).toString(), "today", "yesterday").isNotEmpty())
    }

    @Test
    fun unreadableDatesGiveAnEmptyLabel() {
        assertEquals("", friendlyDate("not a date", "today", "yesterday"))
    }

    @Test
    fun kindsMapToTheirLabels() {
        assertEquals(R.string.notebook_kind_notes, kindLabel("note"))
        assertEquals(R.string.notebook_kind_study, kindLabel("study"))
        assertEquals(R.string.notebook_kind_journal, kindLabel("journal"))
        assertEquals(R.string.notebook_kind_journal, kindLabel("anything else"))
    }
}
