package com.talegloss.app.audio

import com.talegloss.app.data.api.AudioSegmentDto

/** Pure helpers for following narration in the text. */
object Narration {
    /** The sentence playing at [positionMs], or the last one that started before it (during pauses). */
    fun sentenceAt(segments: List<AudioSegmentDto>, positionMs: Long): AudioSegmentDto? {
        if (segments.isEmpty()) return null
        val t = positionMs / 1000.0
        var lo = 0
        var hi = segments.lastIndex
        var best = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (segments[mid].start <= t) {
                best = mid
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return if (best >= 0) segments[best] else null
    }

    fun startMs(segments: List<AudioSegmentDto>, sentenceId: String): Long? =
        segments.firstOrNull { it.id == sentenceId }?.let { (it.start * 1000).toLong() }

    /** Start of the sentence [delta] places away from the one playing (for previous/next buttons). */
    fun neighbourMs(segments: List<AudioSegmentDto>, positionMs: Long, delta: Int): Long? {
        val current = sentenceAt(segments, positionMs) ?: return segments.firstOrNull()?.let { (it.start * 1000).toLong() }
        val i = segments.indexOf(current)
        // "Previous" from more than a second into a sentence restarts that sentence, like a music player.
        val target = if (delta < 0 && positionMs / 1000.0 - current.start > 1.0) i else i + delta
        return segments.getOrNull(target)?.let { (it.start * 1000).toLong() }
    }
}
