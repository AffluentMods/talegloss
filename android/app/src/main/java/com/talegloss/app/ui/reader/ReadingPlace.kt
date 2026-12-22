package com.talegloss.app.ui.reader

import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.ProgressDto
import com.talegloss.app.data.api.ProgressInDto

/**
 * Decides what counts as the reader's place. The place only moves forward: opening an earlier
 * chapter or a bookmark is looking, not going back, until the reader says to read from there.
 */
internal class PlaceKeeper(stored: ProgressDto?, private var reread: Boolean = false) {
    var kept: ProgressInDto? = stored?.let { ProgressInDto(it.chapterIndex, it.sentenceId, it.percent, it.mode) }
        private set

    /** In a chapter opened ahead of the place: how far down it has to be read before it counts. */
    private var hold: Pair<Int, Int>? = null

    /** A chapter was opened at [paragraph]; [chosen] when it was picked rather than read up to. */
    fun open(chapter: Int, paragraph: Int, chosen: Boolean) {
        val at = kept?.chapterIndex
        hold = if (chosen && !reread && at != null && chapter > at) chapter to paragraph + 2 else null
    }

    /** Whether [chapter] lies before the kept place. */
    fun lookingBack(chapter: Int): Boolean = !reread && kept.let { it != null && chapter < it.chapterIndex }

    /** The reader is here now. Returns the place to save, or null when it stays where it is. */
    fun at(chapter: Int, paragraph: Int, sentence: String, percent: Float): ProgressInDto? {
        val before = kept
        if (!reread) {
            if (before != null && (percent <= before.percent || sentence == before.sentenceId && percent < 1f)) return null
            hold?.let { (c, p) -> if (chapter == c && paragraph < p && percent < 1f) return null }
        }
        hold = null
        return ProgressInDto(chapter, sentence, percent, reread = reread).also {
            kept = it
            reread = false
        }
    }

    /** The reader wants to go on from here, even though it is further back. */
    fun rereadFrom(chapter: Int, paragraph: Int, sentence: String, percent: Float): ProgressInDto {
        reread = true
        return at(chapter, paragraph, sentence, percent)!!
    }
}

internal fun wordsIn(p: ParagraphDto): Int = p.sentences.sumOf { s ->
    when {
        s.words.isNotEmpty() -> s.words.count { w -> w.text.any(Char::isLetterOrDigit) }
        ' ' in s.text.trim() -> s.text.split(' ').count { t -> t.any(Char::isLetterOrDigit) }
        // Chinese and Japanese without word data: about two characters a word.
        else -> (s.text.count(Char::isLetterOrDigit) + 1) / 2
    }
}

/**
 * Counts words read as paragraphs are left behind. Flicking through a chapter counts for no more
 * than the time it took would allow, and nothing counts twice.
 */
internal class ReadingMeter(private val now: () -> Long) {
    private val counted = mutableSetOf<Pair<Int, Int>>()
    private var since = now()
    private var allowance = 0.0
    private var words = 0

    /** The reader has moved to paragraph [visible]: everything above it has been read. */
    fun passed(chapter: Int, from: Int, visible: Int, paragraphs: List<ParagraphDto>) {
        val t = now()
        allowance = (allowance + (t - since).coerceAtLeast(0) / 1000.0 * WORDS_A_SECOND).coerceAtMost(MOST_AT_ONCE)
        since = t
        for (i in from.coerceAtLeast(0) until visible.coerceAtMost(paragraphs.size)) {
            if (!counted.add(chapter to i)) continue
            val n = minOf(wordsIn(paragraphs[i]).toDouble(), allowance)
            allowance -= n
            words += n.toInt()
        }
    }

    fun waiting(): Int = words

    fun take(): Int = words.also { words = 0 }

    private companion object {
        const val WORDS_A_SECOND = 5.0 // a fast reader
        const val MOST_AT_ONCE = 900.0 // three minutes on one screen
    }
}
