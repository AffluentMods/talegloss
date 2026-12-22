package com.talegloss.app.audio

import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ProgressInDto

/** How far into the whole book a paragraph is. Chapters count as equal shares. */
fun percentAt(chapter: Int, paragraph: Int, paragraphs: Int, chapters: Int): Float =
    ((chapter + paragraph.toFloat() / paragraphs.coerceAtLeast(1)) / chapters.coerceAtLeast(1)).coerceIn(0f, 1f)

/** The reading place that belongs to a moment in a chapter's narration. */
internal fun placeWhileListening(chapter: ChapterDto, positionMs: Long, chapters: Int, ended: Boolean): ProgressInDto? {
    val sentence = Narration.sentenceAt(chapter.audio.segments, positionMs)?.id ?: return null
    val at = chapter.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == sentence } }
    if (at < 0) return null
    val percent = if (ended && !chapter.hasNext) 1f else percentAt(chapter.index, at, chapter.content.paragraphs.size, chapters)
    return ProgressInDto(chapter.index, sentence, percent, mode = "listen")
}

/** Adds up the time narration was really heard, in whole seconds, by a clock that never jumps. */
internal class ListeningClock(private val now: () -> Long) {
    private var since: Long? = null
    private var heard = 0L

    fun run(playing: Boolean) {
        val t = now()
        since?.let { heard += (t - it).coerceAtLeast(0) }
        since = if (playing) t else null
    }

    /** The whole seconds since the last call; the rest is kept for the next one. */
    fun take(): Int {
        val seconds = heard / 1000
        heard -= seconds * 1000
        return seconds.toInt()
    }
}
