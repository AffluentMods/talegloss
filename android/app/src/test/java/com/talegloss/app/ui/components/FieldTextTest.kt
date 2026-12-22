package com.talegloss.app.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class FieldTextTest {
    @Test
    fun `late echoes never undo newer typing`() {
        val f = FieldText("")
        f.typed("h"); f.typed("ht"); f.arrived("h")
        assertEquals("ht", f.text)
        f.typed("htt"); f.arrived("htt")
        assertEquals("htt", f.text)
    }

    @Test
    fun `text set by the view model replaces what is shown`() {
        val f = FieldText("")
        f.typed("hola"); f.arrived("hola"); f.arrived("")
        assertEquals("", f.text)
    }

    @Test
    fun `clearing before the echo arrives still clears`() {
        val f = FieldText("old")
        f.typed("old!"); f.arrived("")
        assertEquals("", f.text)
    }

    @Test
    fun `typing the same text back is kept`() {
        val f = FieldText("a")
        f.typed("ab"); f.typed("a"); f.arrived("a")
        assertEquals("a", f.text)
        f.typed("ac"); f.arrived("ac")
        assertEquals("ac", f.text)
    }
}
