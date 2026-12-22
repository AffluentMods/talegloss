package com.talegloss.app.ink

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InkPageTest {
    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = listOf(StrokePoint(x1, y1, 0), StrokePoint(x2, y2, 10))

    @Test fun `a page is shown as written where it was written`() {
        val page = InkPage(listOf(line(20f, 100f, 900f, 1200f)), 1000f, 1600f)
        assertEquals(InkFit(), fitPage(page, 1000f, 1600f))
    }

    @Test fun `turning the phone shows everything, in the middle`() {
        val page = InkPage(listOf(line(20f, 100f, 900f, 1600f)), 1000f, 1600f)
        val fit = fitPage(page, 1600f, 800f)
        assertEquals(0.5f, fit.scale)
        assertEquals(550f, fit.x)
        val bottom = 1600f * fit.scale + fit.y
        assertTrue(bottom <= 800f)
        // Touching where a point is shown gives the point back.
        assertEquals(Offset(900f, 1600f), fit.toPage(Offset(900f * fit.scale + fit.x, bottom)))
    }

    @Test fun `writing beside the page still fits`() {
        val fit = fitPage(InkPage(listOf(line(-200f, 10f, 1100f, 20f)), 1000f, 1000f), 1000f, 1000f)
        assertTrue(-200f * fit.scale + fit.x >= -0.01f)
        assertTrue(1100f * fit.scale + fit.x <= 1000.01f)
    }

    @Test fun `a cleared page comes back whole`() {
        val state = InkState()
        var changes = 0
        state.onChanged = { changes++ }
        val page = InkPage(listOf(line(0f, 0f, 5f, 5f), line(9f, 9f, 12f, 12f)), 100f, 100f)
        state.show(page)
        assertEquals(0, changes)
        state.clear()
        assertTrue(state.isEmpty)
        assertEquals(1, state.clearings)
        state.undoClear()
        assertEquals(page, state.page())
        assertEquals(0, state.clearings)
        assertEquals(2, changes)
    }

    @Test fun `undo takes back strokes, then the clearing`() {
        val state = InkState()
        state.show(InkPage(listOf(line(0f, 0f, 5f, 5f)), 100f, 100f))
        state.clear()
        state.add(line(1f, 1f, 2f, 2f))
        state.undo()
        assertTrue(state.isEmpty)
        state.undo()
        assertEquals(1, state.page().strokes.size)
    }
}
