package com.talegloss.app.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlin.math.max

/** A highlighted stretch of text with a small [label] written under it: the app's signature. */
data class GlossMark(
    val range: IntRange,
    val label: String,
    /** The highlighter colour, or null for the language's own. */
    val wash: Color? = null,
    val ink: Color? = null,
    /** A whole sentence's meaning: written across the full width under its last line, on as many lines as it needs. */
    val wide: Boolean = false,
)

/** A highlighted stretch with nothing under it, such as the sentence being read aloud. */
data class Wash(val range: IntRange, val color: Color)

/** Where everything goes once the text has been laid out. */
private class GlossGeometry {
    var text: TextLayoutResult? = null
    /** Extra pixels opened up above each line, to make room for the labels of the lines before it. */
    var shift: FloatArray = FloatArray(0)
    var labels: List<Triple<TextLayoutResult, Offset, Color>> = emptyList()

    fun shiftOf(line: Int): Float = shift.getOrElse(line) { 0f }

    /** A touch on the opened-up text, moved back to where the plain text layout has it. */
    fun offsetAt(p: Offset): Int? {
        val t = text ?: return null
        var line = 0
        while (line < t.lineCount - 1 && p.y >= t.getLineTop(line + 1) + shiftOf(line + 1)) line++
        val top = t.getLineTop(line)
        val y = (p.y - shiftOf(line)).coerceIn(top, max(top, t.getLineBottom(line) - 1f))
        return t.getOffsetForPosition(Offset(p.x, y))
    }
}

/**
 * Text in the language being learned, with meanings written under some of its words. The lines
 * after a labelled word move down just enough to make room; nothing rewraps, so the word stays
 * exactly where the reader touched it.
 */
@Composable
fun GlossText(
    text: AnnotatedString,
    marks: List<GlossMark>,
    modifier: Modifier = Modifier,
    style: TextStyle = TaleType.study,
    washes: List<Wash> = emptyList(),
    /** Words with a dotted line under them, such as the ones already saved. */
    dotted: List<IntRange> = emptyList(),
    highlight: Color = LocalCandy.current.highlight,
    labelColor: Color = LocalCandy.current.accentText,
    onTap: ((Int) -> Unit)? = null,
    onLongPress: ((Int) -> Unit)? = null,
    /** What a screen reader adds after the text, besides the meanings written under it. */
    state: String = "",
) {
    val measurer = rememberTextMeasurer()
    val geometry = remember { GlossGeometry() }
    val tap by rememberUpdatedState(onTap)
    val press by rememberUpdatedState(onLongPress)
    val said = (marks.map { it.label } + state).filter { it.isNotBlank() }.joinToString("; ")
    val touch = if (onTap == null && onLongPress == null) Modifier else {
        Modifier.pointerInput(Unit) {
            detectTapGestures(
                onTap = { p -> geometry.offsetAt(p)?.let { tap?.invoke(it) } },
                onLongPress = { p -> geometry.offsetAt(p)?.let { press?.invoke(it) } },
            )
        }
    }
    Text(
        text,
        style = style,
        onTextLayout = { geometry.text = it },
        modifier = modifier
            .then(if (said.isNotBlank()) Modifier.semantics { stateDescription = said } else Modifier)
            .then(touch)
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints)
                val extra = geometry.text?.let { t ->
                    arrange(geometry, t, marks, measurer, labelColor, 3.dp.toPx(), 1.dp.toPx())
                } ?: 0f
                layout(placeable.width, placeable.height + extra.toInt()) { placeable.place(0, 0) }
            }
            .drawWithContent {
                val t = geometry.text
                if (t == null) drawContent() else drawGlossed(geometry, t, marks, washes, dotted, highlight, labelColor)
            },
    )
}

/** Measures the labels, places them under their words, and works out how far each line moves. */
private fun arrange(
    g: GlossGeometry,
    t: TextLayoutResult,
    marks: List<GlossMark>,
    measurer: TextMeasurer,
    labelColor: Color,
    gap: Float,
    pad: Float,
): Float {
    val size = t.layoutInput.text.length
    val fontPx = with(t.layoutInput.density) { t.layoutInput.style.fontSize.toPx() }
    val shift = FloatArray(t.lineCount)
    val labels = mutableListOf<Triple<TextLayoutResult, Offset, Color>>()
    val byLine = marks
        .filter { it.label.isNotBlank() && it.range.first in 0 until size && it.range.last in 0 until size }
        .sortedBy { it.range.first }
        .groupBy { t.getLineForOffset(it.range.last) }
    var moved = 0f
    for (line in 0 until t.lineCount) {
        shift[line] = moved
        val here = byLine[line] ?: continue
        val top = t.getLineBaseline(line) + fontPx * 0.34f + pad
        var tallest = 0f
        var free = 0f
        here.forEach { m ->
            val from = max(m.range.first, t.getLineStart(line))
            val a = t.getBoundingBox(from)
            val b = t.getBoundingBox(m.range.last)
            val label = measurer.measure(
                m.label,
                if (m.wide) TaleType.gloss.copy(fontSize = 15.sp, lineHeight = 21.sp) else TaleType.gloss,
                overflow = TextOverflow.Ellipsis,
                softWrap = m.wide,
                maxLines = if (m.wide) Int.MAX_VALUE else 1,
                constraints = Constraints(maxWidth = t.size.width.coerceAtLeast(1)),
                density = t.layoutInput.density,
            )
            val w = label.size.width.toFloat()
            val centred = (minOf(a.left, b.left) + maxOf(a.right, b.right)) / 2 - w / 2
            val x = if (m.wide) 0f else max(centred, free).coerceIn(0f, max(0f, t.size.width - w))
            free = x + w + gap * 2
            tallest = max(tallest, label.size.height + if (m.wide) gap * 2 else 0f)
            labels += Triple(label, Offset(x, top + moved + if (m.wide) gap else 0f), m.ink ?: labelColor)
        }
        moved += max(0f, top + tallest + gap - t.getLineBottom(line))
    }
    g.shift = shift
    g.labels = labels
    return moved
}

private fun ContentDrawScope.drawGlossed(
    g: GlossGeometry,
    t: TextLayoutResult,
    marks: List<GlossMark>,
    washes: List<Wash>,
    dotted: List<IntRange>,
    highlight: Color,
    dots: Color,
) {
    val size = t.layoutInput.text.length
    val fontPx = t.layoutInput.style.fontSize.toPx()
    fun wash(range: IntRange, color: Color) {
        if (range.isEmpty() || range.first !in 0 until size) return
        val last = range.last.coerceAtMost(size - 1)
        for (line in t.getLineForOffset(range.first)..t.getLineForOffset(last)) {
            val from = max(range.first, t.getLineStart(line))
            val to = minOf(last, t.getLineEnd(line, visibleEnd = true) - 1)
            if (to < from) continue
            val a = t.getBoundingBox(from)
            val b = t.getBoundingBox(to)
            val left = minOf(a.left, b.left) - 3.dp.toPx()
            val right = maxOf(a.right, b.right) + 3.dp.toPx()
            val base = t.getLineBaseline(line) + g.shiftOf(line)
            drawRoundRect(
                color,
                topLeft = Offset(left, base - fontPx * 0.98f),
                size = Size(right - left, fontPx * 1.32f),
                cornerRadius = CornerRadius(5.dp.toPx()),
            )
        }
    }
    dotted.forEach { range ->
        if (range.isEmpty() || range.first !in 0 until size || marks.any { it.range.first <= range.first && it.range.last >= range.last }) return@forEach
        val line = t.getLineForOffset(range.first)
        val a = t.getBoundingBox(range.first)
        val b = t.getBoundingBox(minOf(range.last, t.getLineEnd(line, visibleEnd = true) - 1).coerceAtLeast(range.first))
        val y = t.getLineBaseline(line) + g.shiftOf(line) + fontPx * 0.3f
        drawLine(
            dots,
            Offset(minOf(a.left, b.left), y),
            Offset(maxOf(a.right, b.right), y),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.1f, 4.dp.toPx())),
        )
    }
    washes.forEach { wash(it.range, it.color) }
    marks.forEach { wash(it.range, it.wash ?: highlight) }
    if (g.labels.isEmpty()) {
        drawContent()
        return
    }
    // Draw the one text layout in strips, each moved down by the room opened above it.
    val far = 10_000f
    var line = 0
    while (line < t.lineCount) {
        val shift = g.shiftOf(line)
        var end = line
        while (end + 1 < t.lineCount && g.shiftOf(end + 1) == shift) end++
        translate(top = shift) {
            clipRect(
                left = -far,
                right = far,
                top = if (line == 0) -far else t.getLineTop(line),
                bottom = if (end == t.lineCount - 1) far else t.getLineBottom(end),
            ) { this@drawGlossed.drawContent() }
        }
        line = end + 1
    }
    g.labels.forEach { (label, at, color) -> drawText(label, color = color, topLeft = at) }
}

/** The range of [part] in [whole] as a whole word, ignoring case; null when it isn't there. */
fun findSpan(whole: String, part: String, from: Int = 0): IntRange? {
    if (part.isBlank()) return null
    val first = whole.indexOf(part, from, ignoreCase = true)
    var at = first
    while (at >= 0) {
        val end = at + part.length
        val before = at == 0 || !whole[at - 1].isLetterOrDigit()
        val after = end >= whole.length || !whole[end].isLetterOrDigit()
        if (before && after) return at until end
        at = whole.indexOf(part, at + 1, ignoreCase = true)
    }
    // Languages without spaces never have word edges, so the first match counts there.
    val unspaced = part.any { Character.UnicodeScript.of(it.code) in UNSPACED }
    return if (first >= 0 && unspaced) first until first + part.length else null
}

private val UNSPACED = setOf(
    Character.UnicodeScript.HAN,
    Character.UnicodeScript.HIRAGANA,
    Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL,
)

/** One mistake in a learner's own text. */
data class Fix(val wrong: String, val right: String)

/** Where each fix sits in [text], in order and without overlaps. Fixes that aren't in it are left out. */
fun locate(text: String, fixes: List<Fix>): List<Pair<IntRange, Fix>> {
    val out = mutableListOf<Pair<IntRange, Fix>>()
    fixes.forEach { f ->
        if (f.wrong.isBlank() || f.wrong == f.right) return@forEach
        var from = 0
        while (true) {
            val r = findSpan(text, f.wrong, from) ?: break
            if (out.none { (o, _) -> r.first <= o.last && o.first <= r.last }) {
                out += r to f
                break
            }
            from = r.last + 1
        }
    }
    return out.sortedBy { it.first.first }
}

/** A learner's sentence as a teacher marks it: the slip struck through, the right form beside it. */
fun markInline(text: String, fixes: List<Fix>, right: SpanStyle, wrong: SpanStyle = SpanStyle()): AnnotatedString = buildAnnotatedString {
    var at = 0
    locate(text, fixes).forEach { (range, fix) ->
        append(text.substring(at, range.first))
        withStyle(wrong.copy(textDecoration = TextDecoration.LineThrough)) { append(text.substring(range.first, range.last + 1)) }
        if (fix.right.isNotBlank()) {
            append(' ')
            withStyle(right.copy(fontWeight = FontWeight.Bold)) { append(fix.right) }
        }
        at = range.last + 1
    }
    append(text.substring(at))
}

/** A word on a soft tile with its meaning beneath it. */
@Composable
fun GlossChip(term: String, meaning: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    Surface(onClick = onClick, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, modifier = modifier.semantics { role = Role.Button }) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 9.dp, bottom = 11.dp)) {
            Text(term, style = TaleType.study.copy(localeList = look.locale))
            Text(meaning, style = TaleType.gloss, color = LocalCandy.current.accentText)
        }
    }
}
