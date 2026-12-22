package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ReviewCardDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.CloseHeader
import com.talegloss.app.ui.components.Confetti
import com.talegloss.app.ui.components.Dock
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.findSpan
import com.talegloss.app.ui.components.upToScale
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.Serif
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ReviewState(
    val cards: List<ReviewCardDto> = emptyList(),
    val index: Int = 0,
    val revealed: Boolean = false,
    val loading: Boolean = true,
    val reviewed: Int = 0,
    val error: String? = null,
) {
    val current: ReviewCardDto? get() = cards.getOrNull(index)
    val done: Boolean get() = !loading && error == null && current == null
}

@HiltViewModel
class ReviewViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val speaker: Speaker,
    private val account: com.talegloss.app.data.AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state

    init { load() }

    fun load() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        try {
            // Only the language being learned now, as on the Learn tab that opened this.
            val q = repo.reviewQueue(account.profile.filterNotNull().first().language)
            _state.update { it.copy(cards = q.cards, index = 0, revealed = false) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    fun reveal() {
        _state.update { it.copy(revealed = true) }
        _state.value.current?.let { speaker.speak(it.term, it.language) }
    }

    fun rate(rating: Int) {
        val card = _state.value.current ?: return
        // Again: show the card once more at the end of this session.
        _state.update { s ->
            s.copy(
                cards = if (rating == 1) s.cards + card else s.cards,
                index = s.index + 1,
                revealed = false,
                reviewed = s.reviewed + 1,
            )
        }
        viewModelScope.launch {
            runCatching { repo.rate(card.id, rating) }.onFailure { e ->
                _state.update { it.copy(error = (e as? UserFacingException)?.message ?: "Couldn't save that review.") }
            }
        }
    }

    fun speak(text: String, language: String) = speaker.speak(text, language)
}

@Composable
fun ReviewScreen(onBack: () -> Unit, vm: ReviewViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    if (s.done) {
        Done(s.reviewed, onBack)
        return
    }
    Column(Modifier.fillMaxSize()) {
        CloseHeader(onBack, stringResource(R.string.common_close)) {
            if (s.cards.isNotEmpty()) {
                ChunkyProgress((s.index + 1f) / s.cards.size, Modifier.weight(1f))
                Text(
                    stringResource(R.string.learn_unit_progress, minOf(s.index + 1, s.cards.size), s.cards.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 12.dp),
                )
            }
        }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        ErrorNote(s.error, Modifier.padding(20.dp), onRetry = vm::load)
        val card = s.current ?: return@Column
        // Centred when it fits; long notes or large text scroll instead of being cut off.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.Center,
            ) { Card(card, s.revealed) { vm.speak(it, card.language) } }
        }
        Dock(Modifier.navigationBarsPadding()) {
            if (s.revealed) {
                Text(
                    stringResource(R.string.learn_review_how_well),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp),
                )
                RatingRow(card.nextMinutes, vm::rate)
            } else {
                AskMeaning(card.term, Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp))
                Button(onClick = vm::reveal, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.learn_review_show_meaning)) }
            }
        }
    }
}

/** The word in the sentence it was met in; turned over, its meaning appears right under it. */
@Composable
private fun Card(card: ReviewCardDto, revealed: Boolean, onSpeak: (String) -> Unit) {
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val sentence = card.contextSentence.ifBlank { card.term }
    val span = findSpan(sentence, card.term)
    val style = TaleType.studyLarge.copy(fontSize = 32.sp, lineHeight = 46.sp, localeList = LocalLanguage.current.locale)
    val from = when {
        card.sourceTitle.isNotBlank() -> stringResource(R.string.learn_from_book, card.sourceTitle)
        else -> null
    }
    if (from != null) Text(from, style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(bottom = 12.dp))
    if (span != null) {
        GlossText(AnnotatedString(sentence), listOf(GlossMark(span, if (revealed) card.meaning else "")), style = style)
    } else {
        // Saved in a form the sentence doesn't contain word for word, so it stands on its own above it.
        GlossText(AnnotatedString(card.term), listOf(GlossMark(card.term.indices, if (revealed) card.meaning else "")), style = style)
        Text(sentence, style = TaleType.study.copy(localeList = LocalLanguage.current.locale), color = soft, modifier = Modifier.padding(top = 14.dp))
    }
    if (revealed) {
        // The label under the word is one line; a longer meaning is given in full here.
        if (card.meaning.length > 28) Text(card.meaning, style = MaterialTheme.typography.titleMedium, color = candy.accentText, modifier = Modifier.padding(top = 14.dp))
        if (card.contextTranslation.isNotBlank()) Text(card.contextTranslation, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp))
        if (card.lemma.isNotBlank() && !card.lemma.equals(card.term, ignoreCase = true)) {
            Text(stringResource(R.string.learn_review_dictionary_form, card.lemma), style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(top = 10.dp))
        }
        if (card.notes.isNotBlank()) Text(card.notes, style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(top = 10.dp))
    }
    TextButton(onClick = { onSpeak(sentence) }, modifier = Modifier.padding(top = 12.dp).offset(x = (-12).dp)) {
        Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(20.dp))
        Text(stringResource(R.string.learn_hear_it), color = candy.accentText, modifier = Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun AskMeaning(term: String, modifier: Modifier = Modifier) {
    val text = stringResource(R.string.learn_what_means, term)
    val candy = LocalCandy.current
    val at = text.indexOf(term)
    Text(
        buildAnnotatedString {
            append(text)
            if (at >= 0) {
                addStyle(
                    SpanStyle(fontFamily = Serif, background = candy.highlight, color = MaterialTheme.colorScheme.onSurface),
                    at, at + term.length,
                )
            }
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = modifier,
    )
}

/** Forgot, Hard, Good, Easy, each saying when the word would come back. */
@Composable
private fun RatingRow(minutes: List<Double>, onRate: (Int) -> Unit) {
    val candy = LocalCandy.current
    val ink = MaterialTheme.colorScheme.onSurface
    val ratings = listOf(
        Triple(1, R.string.learn_rate_forgot, candy.wrongTint to candy.onWrongTint),
        Triple(2, R.string.learn_rate_hard, candy.fill to ink),
        Triple(3, R.string.learn_rate_good, candy.correctTint to candy.onCorrectTint),
        Triple(4, R.string.learn_rate_easy, candy.fill to ink),
    )
    val haptics = LocalHapticFeedback.current
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ratings.forEach { (r, label, colors) ->
            Surface(
                onClick = { haptics.performHapticFeedback(HapticFeedbackType.ContextClick); onRate(r) },
                shape = RoundedCornerShape(18.dp),
                color = colors.first,
                contentColor = colors.second,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            ) {
                Column(
                    Modifier.heightIn(min = 72.dp).padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(stringResource(label), style = MaterialTheme.typography.titleSmall.upToScale(1.25f), maxLines = 1, softWrap = false)
                    minutes.getOrNull(r - 1)?.let { Text(soon(it), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

/** "10 min", "2 days", "2 weeks": how long until a card returns. */
@Composable
private fun soon(minutes: Double): String {
    val (unit, n) = comesBackIn(minutes)
    return when (unit) {
        BackUnit.Minutes -> stringResource(R.string.soon_minutes, n)
        BackUnit.Hours -> pluralStringResource(R.plurals.soon_hours, n, n)
        BackUnit.Days -> pluralStringResource(R.plurals.soon_days, n, n)
        BackUnit.Weeks -> pluralStringResource(R.plurals.soon_weeks, n, n)
        BackUnit.Months -> pluralStringResource(R.plurals.soon_months, n, n)
    }
}

internal enum class BackUnit { Minutes, Hours, Days, Weeks, Months }

internal fun comesBackIn(minutes: Double): Pair<BackUnit, Int> {
    val days = minutes / 1440
    return when {
        minutes < 60 -> BackUnit.Minutes to minutes.roundToInt().coerceAtLeast(1)
        days < 0.95 -> BackUnit.Hours to (minutes / 60).roundToInt()
        days < 13.5 -> BackUnit.Days to days.roundToInt().coerceAtLeast(1)
        days < 59 -> BackUnit.Weeks to (days / 7).roundToInt()
        else -> BackUnit.Months to (days / 30.4).roundToInt()
    }
}

@Composable
private fun Done(reviewed: Int, onBack: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.weight(1f)) {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PopIn { Art(if (reviewed > 0) "mascot_cheer" else "mascot_sleep", Modifier.size(200.dp)) }
                    Text(
                        stringResource(if (reviewed > 0) R.string.learn_review_all_done else R.string.learn_review_nothing),
                        style = MaterialTheme.typography.headlineLarge,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        if (reviewed > 0) pluralStringResource(R.plurals.learn_review_done_body, reviewed, reviewed)
                        else stringResource(R.string.learn_review_nothing_body),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
            Dock(Modifier.navigationBarsPadding()) {
                Button(onClick = onBack, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.learn_done)) }
            }
        }
        if (reviewed > 0) Confetti()
    }
}
