package com.talegloss.app.ui.reader

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.Wash

/**
 * Word ranges in a piece of unspaced text (Chinese, Japanese), relative to its start. Android's
 * ICU word breaker has a dictionary for both languages, so an imported book without glosses still
 * gets whole words instead of single characters.
 */
fun icuWordRanges(text: String): List<IntRange> {
    val it = android.icu.text.BreakIterator.getWordInstance(java.util.Locale.ROOT)
    it.setText(text)
    val out = mutableListOf<IntRange>()
    var start = it.first()
    var end = it.next()
    while (end != android.icu.text.BreakIterator.DONE) {
        if (end > start && text.substring(start, end).any { c -> c.isLetterOrDigit() }) out += start until end
        start = end
        end = it.next()
    }
    return out
}

data class ParagraphWord(val sentence: SentenceDto, val word: String, val range: IntRange)

/** A paragraph laid out as one text, with the character range of each sentence. */
class ParagraphLayout(
    val paragraph: ParagraphDto,
    private val wordBreaks: (String) -> List<IntRange> = ::icuWordRanges,
) {
    val text: String
    val ranges: List<Pair<SentenceDto, IntRange>>

    init {
        val sb = StringBuilder()
        val r = mutableListOf<Pair<SentenceDto, IntRange>>()
        paragraph.sentences.forEachIndexed { i, s ->
            // Japanese and Chinese put no space after a full stop.
            if (i > 0 && !isCjk(sb.last())) sb.append(' ')
            val start = sb.length
            sb.append(s.text)
            r += s to (start until sb.length)
        }
        text = sb.toString()
        ranges = r
    }

    fun rangeOf(sentenceId: String?): IntRange? = ranges.firstOrNull { it.first.id == sentenceId }?.second

    /** Where the learner's saved words stand, by the word itself or by its dictionary form. */
    fun savedRanges(saved: Set<String>): List<IntRange> {
        if (saved.isEmpty()) return emptyList()
        val lemmas = paragraph.sentences.flatMap { it.words }.filter { it.lemma.isNotBlank() }.associate { it.text.lowercase() to it.lemma.lowercase() }
        val out = mutableListOf<IntRange>()
        var i = 0
        while (i < text.length) {
            val word = if (text[i].isLetter()) wordAt(i) else null
            if (word == null) { i++; continue }
            val w = word.first.lowercase()
            if (w in saved || lemmas[w]?.let { it in saved } == true) out += word.second
            i = maxOf(i, word.second.last) + 1
        }
        return out
    }

    /** Every word in order, for choosing one without touching the text itself. */
    fun words(): List<ParagraphWord> {
        val out = mutableListOf<ParagraphWord>()
        var i = 0
        while (i < text.length) {
            val word = if (text[i].isLetterOrDigit()) wordAt(i) else null
            if (word == null) { i++; continue }
            sentenceAt(word.second.first)?.first?.let { out += ParagraphWord(it, word.first, word.second) }
            i = maxOf(i, word.second.last) + 1
        }
        return out
    }

    fun sentenceAt(offset: Int): Pair<SentenceDto, IntRange>? =
        ranges.firstOrNull { offset in it.second } ?: ranges.minByOrNull { (_, range) ->
            minOf(kotlin.math.abs(range.first - offset), kotlin.math.abs(range.last - offset))
        }

    /** The word under [offset], as text and range, or null when the tap hit punctuation or space. */
    fun wordAt(offset: Int): Pair<String, IntRange>? {
        if (text.isEmpty()) return null
        val o = offset.coerceIn(0, text.length - 1)
        if (isUnspaced(text[o])) return unspacedWordAt(o)
        fun isWordChar(i: Int) = text[i].isLetterOrDigit()
        fun isJoiner(i: Int) = text[i] in "'’-" && i > 0 && i < text.length - 1 && isWordChar(i - 1) && isWordChar(i + 1)
        val at = when {
            isWordChar(o) -> o
            o > 0 && isWordChar(o - 1) -> o - 1
            else -> return null
        }
        var start = at
        while (start > 0 && (isWordChar(start - 1) || isJoiner(start - 1))) start--
        var end = at
        while (end < text.length - 1 && (isWordChar(end + 1) || isJoiner(end + 1))) end++
        return text.substring(start, end + 1) to (start..end)
    }

    /**
     * Chinese and Japanese have no spaces, so word boundaries come from the sentence's glosses
     * (AI-written books split every sentence into words). Without glosses (imported books), a
     * dictionary word breaker finds the word; one character is one word only if that fails.
     */
    private fun unspacedWordAt(o: Int): Pair<String, IntRange> {
        val (sentence, range) = sentenceAt(o) ?: return text[o].toString() to (o..o)
        var cursor = range.first
        for (w in sentence.words) {
            if (w.text.isEmpty()) continue
            val at = text.indexOf(w.text, cursor)
            if (at < 0 || at > range.last) continue
            val end = at + w.text.length - 1
            if (o in at..end) return w.text to (at..end)
            cursor = end + 1
        }
        val sentenceText = text.substring(range.first, range.last + 1)
        val local = o - range.first
        val word = runCatching { wordBreaks(sentenceText) }.getOrNull()?.firstOrNull { local in it }
        if (word != null) {
            val abs = (word.first + range.first)..(word.last + range.first)
            return text.substring(abs.first, abs.last + 1) to abs
        }
        return text[o].toString() to (o..o)
    }

    private fun isCjk(c: Char) = isUnspaced(c) || c in "。、！？」』）…" && paragraph.sentences.any { s -> s.text.any(::isUnspaced) }

    private fun isUnspaced(c: Char): Boolean {
        val b = Character.UnicodeBlock.of(c)
        return b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            b == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            b == Character.UnicodeBlock.HIRAGANA ||
            b == Character.UnicodeBlock.KATAKANA ||
            b == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS
    }
}

/**
 * A paragraph to read: tap a word for its meaning, hold a sentence for its translation. Screen
 * readers, switches and keyboards get the same through actions: choosing a word from a list
 * ([onChoose]) and translating each sentence.
 */
@Composable
fun TappableParagraph(
    layout: ParagraphLayout,
    style: TextStyle,
    marks: List<GlossMark>,
    washes: List<Wash>,
    dotted: List<IntRange>,
    onWord: (SentenceDto, String, IntRange) -> Unit,
    onSentence: (SentenceDto) -> Unit,
    modifier: Modifier = Modifier,
    state: String = "",
    onChoose: () -> Unit = {},
) {
    val chooseLabel = stringResource(R.string.reader_choose_word)
    val translateLabel = stringResource(R.string.reader_translate_sentence)
    var focused by remember { mutableStateOf(false) }
    val focusColor = LocalCandy.current.accent
    GlossText(
        AnnotatedString(layout.text),
        marks,
        modifier
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { e ->
                val enter = e.key == Key.Enter || e.key == Key.NumPadEnter || e.key == Key.DirectionCenter
                if (enter && e.type == KeyEventType.KeyUp) onChoose()
                enter
            }
            .focusable()
            .drawBehind {
                if (focused) drawRoundRect(focusColor, Offset(-6.dp.toPx(), 0f), Size(size.width + 12.dp.toPx(), size.height), CornerRadius(8.dp.toPx()), Stroke(2.dp.toPx()))
            }
            .semantics {
                onClick(chooseLabel) { onChoose(); true }
                customActions = layout.ranges.map { (sentence, _) ->
                    CustomAccessibilityAction(translateLabel.format(sentence.text.take(60))) { onSentence(sentence); true }
                }
            },
        style = style,
        washes = washes,
        dotted = dotted,
        onTap = { offset ->
            layout.sentenceAt(offset)?.first?.let { sentence ->
                val word = layout.wordAt(offset)
                if (word != null) onWord(sentence, word.first, word.second) else onSentence(sentence)
            }
        },
        onLongPress = { offset -> layout.sentenceAt(offset)?.let { onSentence(it.first) } },
        state = state,
    )
}

private val ARTICLES = setOf("el", "la", "los", "las", "un", "una", "der", "die", "das", "ein", "eine", "le", "les", "une", "il", "lo", "gli", "i", "o", "a", "os", "as", "um", "uma")

/** The ways a saved word may stand in a text: itself, and without its article. */
fun savedForms(term: String): List<String> {
    val t = term.trim().lowercase()
    val rest = t.substringAfter(' ', "")
    return if (rest.isNotEmpty() && t.substringBefore(' ') in ARTICLES) listOf(t, rest) else listOf(t)
}
