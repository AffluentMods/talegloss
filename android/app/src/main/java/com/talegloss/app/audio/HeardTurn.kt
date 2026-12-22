package com.talegloss.app.audio

/**
 * What the learner has said so far in one turn, put together from the recognizer's pieces.
 *
 * "Hold on" asks for a moment and isn't part of the answer, so it is left out when more follows.
 * When nothing follows, the words are kept as they were said: they may have been the answer.
 * Only a clear phrase on its own ("hold on", "un momento") is never part of the turn.
 */
internal class HeardTurn {
    private val kept = StringBuilder()
    /** The turn with its last "hold on" still in it, until something more is said. */
    private var whole: String? = null

    val isEmpty: Boolean get() = kept.isEmpty()

    /** Adds what was just heard; true when it ended by asking for a moment. */
    fun add(text: String): Boolean {
        val (piece, holdOn) = LiveVoice.stripHoldOn(text)
        if (piece.isEmpty() && !holdOn) return false
        val before = kept.toString()
        append(piece)
        whole = if (holdOn && !LiveVoice.onlyHoldOn(text)) "$before ${text.trim()}".trim() else null
        return holdOn
    }

    private fun append(piece: String) {
        if (piece.isEmpty()) return
        if (kept.isNotEmpty()) kept.append(' ')
        kept.append(piece)
    }

    /** Without a trailing "hold on": what to show while waiting for the rest. */
    fun soFar(): String = kept.toString()

    /** The finished turn. */
    fun text(): String = (whole ?: kept.toString()).trim()

    fun clear() {
        kept.clear()
        whole = null
    }
}
