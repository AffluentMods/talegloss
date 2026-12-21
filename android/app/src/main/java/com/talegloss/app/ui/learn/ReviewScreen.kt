package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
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
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.Confetti
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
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
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    Column(Modifier.fillMaxSize()) {
        BackHeader(
            if (s.cards.isNotEmpty() && !s.done) stringResource(R.string.learn_review_card_of, minOf(s.index + 1, s.cards.size), s.cards.size)
            else stringResource(R.string.learn_review_title),
            onBack,
        )
        if (s.cards.isNotEmpty()) {
            ChunkyProgress(s.index.toFloat() / s.cards.size, Modifier.padding(horizontal = 20.dp), color = candy.correct, height = 14.dp)
        }
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        ErrorNote(s.error, Modifier.padding(16.dp), onRetry = vm::load)

        if (s.done) {
            Done(s.reviewed, onBack)
            return
        }

        val card = s.current ?: return
        // Centred when it fits; long notes or large text scroll instead of being cut off.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(20.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Tile(onClick = if (s.revealed) null else vm::reveal, modifier = Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Text(card.term, style = TaleType.studyLarge.copy(localeList = look.locale), textAlign = TextAlign.Center)
                        IconButton(onClick = { vm.speak(card.term, card.language) }) {
                            Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = stringResource(R.string.learn_say_word, card.term), tint = candy.accentText)
                        }
                        if (card.contextSentence.isNotBlank()) {
                            Text(
                                highlight(card.contextSentence, card.term),
                                style = TaleType.study.copy(localeList = look.locale),
                                textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (s.revealed) {
                            HorizontalDivider(Modifier.padding(vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            Text(card.meaning, style = MaterialTheme.typography.headlineSmall, color = candy.accentText, textAlign = TextAlign.Center)
                            if (card.lemma.isNotBlank() && card.lemma != card.term) {
                                Text(
                                    stringResource(R.string.learn_review_dictionary_form, card.lemma),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            if (card.contextTranslation.isNotBlank()) {
                                Text(card.contextTranslation, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (card.notes.isNotBlank()) Text(card.notes, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                        } else {
                            Text(
                                stringResource(R.string.learn_review_tap_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (s.revealed) {
                Text(
                    stringResource(R.string.learn_review_how_well),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
                RatingRow(onRate = vm::rate)
            } else {
                Button(onClick = vm::reveal, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.learn_review_show_meaning)) }
            }
        }
    }
}

/** Forgot, Hard, Good, Easy: four compact keys in the candy colours, sized to fit a 360dp phone. */
@Composable
private fun RatingRow(onRate: (Int) -> Unit) {
    val candy = LocalCandy.current
    val light = onCandy()
    val ratings = listOf(
        Triple(1, R.string.learn_rate_forgot, candy.wrong to light),
        Triple(2, R.string.learn_rate_hard, candy.sun to candy.onSun),
        Triple(3, R.string.learn_rate_good, candy.correct to light),
        Triple(4, R.string.learn_rate_easy, candy.gem to light),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ratings.forEach { (r, label, colors) ->
            // The key itself gives the tap haptic; no second one here.
            Button(
                onClick = { onRate(r) },
                colors = ButtonDefaults.buttonColors(containerColor = colors.first, contentColor = colors.second),
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 10.dp),
                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
            ) {
                Text(stringResource(label), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun Done(reviewed: Int, onBack: () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PopIn { Art(if (reviewed > 0) "mascot_cheer" else "mascot_sleep", Modifier.size(180.dp)) }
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
            Button(onClick = onBack, modifier = Modifier.padding(top = 28.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.learn_back_to_learn)) }
        }
        if (reviewed > 0) Confetti()
    }
}

private fun highlight(sentence: String, term: String) = buildAnnotatedString {
    val i = sentence.indexOf(term, ignoreCase = true)
    if (i < 0) {
        append(sentence)
        return@buildAnnotatedString
    }
    append(sentence.substring(0, i))
    withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(sentence.substring(i, i + term.length)) }
    append(sentence.substring(i + term.length))
}
