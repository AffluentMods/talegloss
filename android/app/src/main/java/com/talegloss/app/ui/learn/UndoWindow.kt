package com.talegloss.app.ui.learn

import com.talegloss.app.data.UserFacingException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * A removal that waits a few seconds before it reaches the server, so Undo can bring everything
 * back exactly as it was. One at a time: a new removal settles the one before it.
 *
 * [later] outlives the screen, so leaving during the wait still removes.
 */
@OptIn(DelicateCoroutinesApi::class)
internal class UndoWindow(
    private val scope: CoroutineScope,
    private val later: CoroutineScope = GlobalScope,
    private val wait: Long = 6000,
) {
    private class Waiting(
        val key: String,
        val restore: () -> Unit,
        val onSettled: () -> Unit,
        val onFailed: (String) -> Unit,
        val commit: suspend () -> Unit,
    )

    private var waiting: Waiting? = null
    private var timer: Job? = null
    private val gone: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Whether [key] was removed here and the server may not know yet, so a reload shouldn't show it. */
    fun hides(key: String): Boolean = key in gone

    /**
     * [commit] tells the server once the wait is over. If that fails the thing isn't gone, so
     * [restore] puts it back and [onFailed] says why. [onSettled] runs when Undo is no longer offered.
     */
    fun remove(key: String, restore: () -> Unit, onSettled: () -> Unit, onFailed: (String) -> Unit, commit: suspend () -> Unit) {
        settle()
        gone += key
        waiting = Waiting(key, restore, onSettled, onFailed, commit)
        timer = scope.launch {
            delay(wait)
            settle()
        }
    }

    fun undo() {
        val w = waiting ?: return
        waiting = null
        timer?.cancel()
        gone -= w.key
        w.restore()
    }

    /** Ends the wait now and removes for good. */
    fun settle() {
        val w = waiting ?: return
        waiting = null
        w.onSettled()
        later.launch(Dispatchers.Main.immediate) {
            try {
                w.commit()
            } catch (e: UserFacingException) {
                w.restore()
                w.onFailed(e.message.orEmpty())
            } finally {
                gone -= w.key
            }
        }
        timer?.cancel()
    }
}
