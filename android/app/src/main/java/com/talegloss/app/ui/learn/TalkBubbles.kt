package com.talegloss.app.ui.learn

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.components.Fix
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.findSpan
import com.talegloss.app.ui.components.locate
import com.talegloss.app.ui.components.markInline
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.components.studyKeyboard
import com.talegloss.app.ui.reader.ParagraphLayout
import com.talegloss.app.ui.reader.shortMeaning
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

private val YouShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp)
internal val TutorShape = RoundedCornerShape(topStart = 6.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 22.dp)

/** Text where every word can be tapped (Japanese and Chinese split with the dictionary breaker). */
@Composable
internal fun TappableLine(
    text: AnnotatedString,
    style: TextStyle,
    onWord: (String) -> Unit,
    modifier: Modifier = Modifier,
    marks: List<GlossMark> = emptyList(),
) {
    val layout = remember(text.text) { ParagraphLayout(ParagraphDto(id = "line", sentences = listOf(SentenceDto(id = "line", text = text.text)))) }
    // A screen reader can't point at one word, so every word is offered as an action instead.
    val lookUp = stringResource(R.string.talk_look_up_word)
    val current by rememberUpdatedState(onWord)
    val actions = remember(layout, lookUp) { wordsOf(layout).map { w -> CustomAccessibilityAction(lookUp.format(w)) { current(w); true } } }
    GlossText(text, marks, modifier.semantics { customActions = actions }, style = style, onTap = { at -> layout.wordAt(at)?.let { onWord(it.first) } })
}

/** Every different word of the line, in order. */
internal fun wordsOf(layout: ParagraphLayout): List<String> {
    val out = LinkedHashSet<String>()
    var i = 0
    while (i < layout.text.length) {
        val word = if (layout.text[i].isLetterOrDigit()) layout.wordAt(i) else null
        if (word != null) out += word.first
        i = maxOf(i, word?.second?.last ?: i) + 1
    }
    return out.toList()
}

/**
 * What the learner said, marked the way a teacher would: the slip struck through with the right
 * form beside it, and the reason underneath. [text] stays exactly what was said.
 */
@Composable
internal fun YouBubble(
    text: String,
    corrections: List<CorrectionDto>,
    faded: Boolean = false,
    cardsAdded: List<String> = emptyList(),
    onWord: ((String, String) -> Unit)? = null,
) {
    val candy = LocalCandy.current
    val look = LocalLanguage.current
    val fixes = remember(corrections) { corrections.map { Fix(it.original, it.corrected) } }
    val placed = remember(text, fixes) { locate(text, fixes).map { it.second } }
    val marked = remember(text, fixes) { markInline(text, fixes, SpanStyle()) }
    Column(Modifier.fillMaxWidth().padding(start = 52.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Surface(shape = YouShape, color = if (faded) candy.accentTint else candy.accent, contentColor = if (faded) MaterialTheme.colorScheme.onSurface else candy.onAccent) {
            val style = TaleType.study.copy(localeList = look.locale)
            val pad = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            if (onWord == null) Text(marked, style = style, modifier = pad) else TappableLine(marked, style, onWord = { onWord(it, text) }, modifier = pad)
        }
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        corrections.forEach { c ->
            Text(
                buildAnnotatedString {
                    // A fix that could not be shown in the line itself is spelled out here.
                    if (Fix(c.original, c.corrected) !in placed) {
                        withStyle(SpanStyle(fontFamily = TaleType.study.fontFamily, textDecoration = TextDecoration.LineThrough)) { append(c.original) }
                        append(' ')
                    }
                    withStyle(SpanStyle(fontFamily = TaleType.study.fontFamily, fontWeight = FontWeight.Bold, color = candy.onCorrectTint)) { append(c.corrected) }
                    append("  ")
                    append(c.explanation)
                },
                style = MaterialTheme.typography.bodySmall.copy(localeList = look.locale),
                color = soft,
                textAlign = TextAlign.End,
            )
        }
        if (cardsAdded.isNotEmpty()) CardsAdded(cardsAdded, TextAlign.End)
    }
}

@Composable
internal fun CardsAdded(cards: List<String>, align: TextAlign = TextAlign.Start) = Text(
    stringResource(R.string.learn_added_to_flashcards, cards.joinToString(", ")),
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    textAlign = align,
)

/** The new words of a reply, as meanings under the words themselves. */
internal fun glossesIn(text: String, words: List<VocabItemDto>): List<GlossMark> {
    val out = mutableListOf<GlossMark>()
    words.forEach { w ->
        val at = findSpan(text, w.text) ?: return@forEach
        if (w.meaning.isNotBlank() && out.none { it.range.first <= at.last && at.first <= it.range.last }) out += GlossMark(at, shortMeaning(w.meaning))
    }
    return out
}

/** One bubble's worth of a spoken reply. [trying] is a line for the learner to say next. */
internal data class ReplyPart(val trying: Boolean, val pieces: List<Piece>)

/** Splits a reply so that a line introduced as something to say ("Try saying:") stands on its own. */
internal fun replyParts(pieces: List<Piece>): List<ReplyPart> {
    val out = mutableListOf<ReplyPart>()
    var current = mutableListOf<Piece>()
    var trying = false
    fun close() {
        if (current.isNotEmpty()) out += ReplyPart(trying, current)
        current = mutableListOf()
    }
    pieces.forEachIndexed { i, p ->
        val leads = p.kind == PieceKind.Note && p.text.trimEnd().endsWith(':') && pieces.getOrNull(i + 1)?.kind == PieceKind.Target
        // The suggestion ends with its translation; whatever follows is ordinary talk again.
        val over = trying && p.kind != PieceKind.Translation && current.any { it.kind == PieceKind.Target }
        if (leads || over) {
            close()
            trying = leads
        }
        current += p
    }
    close()
    return out
}

/** A soft bubble on the tutor's side. */
@Composable
internal fun TutorSide(tinted: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val candy = LocalCandy.current
    Surface(shape = TutorShape, color = if (tinted) candy.accentTint else candy.card, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    }
}

/** Three dots while the tutor writes, like any messaging app. */
@Composable
internal fun TypingBubble() {
    val pulse = rememberInfiniteTransition(label = "dots")
    val phase by pulse.animateFloat(0f, 3f, infiniteRepeatable(tween(900)), label = "phase")
    val dot = MaterialTheme.colorScheme.onSurfaceVariant
    TutorSide {
        Row(Modifier.padding(vertical = 5.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(3) { i -> Box(Modifier.size(8.dp).clip(CircleShape).background(dot.copy(alpha = if (phase.toInt() == i) 0.9f else 0.35f))) }
        }
    }
}

/** A message field shared by the chat and typing during a spoken conversation. */
@Composable
internal fun MessageField(value: String, onValueChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier, trailing: @Composable (() -> Unit)? = null) {
    val (text, change) = rememberFieldText(value, onValueChange)
    OutlinedTextField(
        value = text,
        onValueChange = change,
        placeholder = { Text(hint, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        shape = RoundedCornerShape(26.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = LocalLanguage.current.locale),
        trailingIcon = trailing,
        keyboardOptions = studyKeyboard(),
        maxLines = 5,
        modifier = modifier,
    )
}
