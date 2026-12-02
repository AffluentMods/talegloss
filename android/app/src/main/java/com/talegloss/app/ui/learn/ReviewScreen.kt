package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material3.HorizontalDivider
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ReviewCardDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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
    val done: Boolean get() = !loading && current == null
}

@HiltViewModel
class ReviewViewModel @Inject constructor(private val repo: LearningRepository, private val speaker: Speaker) : ViewModel() {
    private val _state = MutableStateFlow(ReviewState())
    val state: StateFlow<ReviewState> = _state

    init { load() }

    private fun load() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val q = repo.reviewQueue()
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
    Column(Modifier.fillMaxSize()) {
        BackHeader(
            if (s.cards.isNotEmpty() && !s.done) "Card ${minOf(s.index + 1, s.cards.size)} of ${s.cards.size}" else "Review",
            onBack,
        )
        if (s.cards.isNotEmpty()) ProgressTrack(s.index.toFloat() / s.cards.size, Modifier.padding(horizontal = 20.dp))
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        ErrorNote(s.error, Modifier.padding(16.dp))

        if (s.done) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                com.talegloss.app.ui.components.PopIn {
                    com.talegloss.app.ui.components.Art(if (s.reviewed > 0) "mascot_cheer" else "mascot_sleep", Modifier.size(180.dp))
                }
                Text(if (s.reviewed > 0) "All done!" else "Nothing to review", style = MaterialTheme.typography.headlineLarge)
                Text(
                    if (s.reviewed > 0) "You reviewed ${s.reviewed} ${if (s.reviewed == 1) "card" else "cards"}. Each comes back just before you'd forget it."
                    else "Save words while you read, translate or chat, and they'll show up here.",
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Button(onClick = onBack, modifier = Modifier.padding(top = 28.dp).heightIn(min = 48.dp)) { Text("Back to Learn") }
            }
            return
        }

        val card = s.current ?: return
        Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.Center) {
            Tile(onClick = if (s.revealed) null else vm::reveal, modifier = Modifier.fillMaxWidth()) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 36.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(card.term, style = TaleType.studyLarge.copy(localeList = look.locale), textAlign = TextAlign.Center)
                    IconButton(onClick = { vm.speak(card.term, card.language) }) {
                        Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Say ${card.term}", tint = MaterialTheme.colorScheme.primary)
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
                        Text(card.meaning, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                        if (card.lemma.isNotBlank() && card.lemma != card.term) {
                            Text("Dictionary form: ${card.lemma}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (card.contextTranslation.isNotBlank()) {
                            Text(card.contextTranslation, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (card.notes.isNotBlank()) Text(card.notes, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    }
                }
            }
        }
        Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp)) {
            if (s.revealed) {
                Text(
                    "How well did you know it?",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp, bottom = 8.dp),
                )
                val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(1 to "Forgot", 2 to "Hard", 3 to "Good", 4 to "Easy").forEach { (r, label) ->
                        val colors = when (r) {
                            1 -> ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.errorContainer, contentColor = MaterialTheme.colorScheme.onErrorContainer)
                            3 -> ButtonDefaults.buttonColors()
                            else -> ButtonDefaults.filledTonalButtonColors()
                        }
                        Button(onClick = {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.SegmentTick)
                            vm.rate(r)
                        }, colors = colors, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(label) }
                    }
                }
            } else {
                Button(onClick = vm::reveal, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text("Show the meaning") }
            }
        }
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
