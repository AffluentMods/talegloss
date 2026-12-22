package com.talegloss.app.ui.learn

import com.talegloss.app.data.UserFacingException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class UndoWindowTest {
    @get:Rule val main = MainThread()
    private val log = CopyOnWriteArrayList<String>()

    private fun window(wait: Long) = UndoWindow(CoroutineScope(SupervisorJob() + Dispatchers.Main), CoroutineScope(SupervisorJob()), wait)
    private fun UndoWindow.remove(key: String, fail: Boolean = false) = remove(key, { log += "restore $key" }, { log += "settled $key" }, { log += "failed $key" }) {
        log += "commit $key"
        if (fail) throw UserFacingException("no")
    }

    @Test fun `undo brings it back and nothing is deleted`() {
        val w = window(60_000)
        onMain { w.remove("a"); assertTrue(w.hides("a")); w.undo(); w.settle() }
        assertEquals(listOf("restore a"), log)
        assertFalse(w.hides("a"))
    }

    @Test fun `the wait ends by itself`() {
        val w = window(30)
        onMain { w.remove("a") }
        eventually { "commit a" in log && !w.hides("a") }
        assertEquals(listOf("settled a", "commit a"), log)
    }

    @Test fun `a second removal settles the first`() {
        val w = window(60_000)
        onMain { w.remove("a"); w.remove("b") }
        eventually { "commit a" in log }
        assertFalse("commit b" in log)
    }

    @Test fun `a failed delete puts it back and says so`() {
        val w = window(60_000)
        onMain { w.remove("a", fail = true); w.settle() }
        eventually { "failed a" in log }
        assertEquals(listOf("settled a", "commit a", "restore a", "failed a"), log)
    }
}
