package com.talegloss.app.ui.learn

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.talegloss.app.ui.components.SpeakButton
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
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Review words", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (s.cards.isNotEmpty()) Text("${minOf(s.index + 1, s.cards.size)} / ${s.cards.size}", modifier = Modifier.padding(end = 16.dp))
        }
        if (s.cards.isNotEmpty()) LinearProgressIndicator(progress = { s.index.toFloat() / s.cards.size }, modifier = Modifier.fillMaxWidth())
        if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }

        if (s.done) {
            Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(if (s.reviewed > 0) "¡Listo!" else "Nothing to review", style = MaterialTheme.typography.displaySmall)
                Text(
                    if (s.reviewed > 0) "You reviewed ${s.reviewed} cards. They'll come back just before you'd forget them."
                    else "Save words from books, translations and lessons, and they'll show up here.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp),
                )
                OutlinedButton(onClick = onBack, modifier = Modifier.padding(top = 24.dp)) { Text("Done") }
            }
            return
        }

        val card = s.current ?: return
        Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.Center) {
            ElevatedCard(Modifier.fillMaxWidth().clickable(enabled = !s.revealed) { vm.reveal() }) {
                Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(card.term, style = MaterialTheme.typography.displaySmall)
                        SpeakButton({ vm.speak(card.term, card.language) })
                    }
                    if (card.contextSentence.isNotBlank()) {
                        Text(highlight(card.contextSentence, card.term), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    }
                    if (s.revealed) {
                        Text(card.meaning, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
                        if (card.lemma.isNotBlank() && card.lemma != card.term) Text("(${card.lemma})", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (card.contextTranslation.isNotBlank()) {
                            Text(card.contextTranslation, fontStyle = FontStyle.Italic, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (card.notes.isNotBlank()) Text(card.notes, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                    } else {
                        Text("Tap to show the meaning", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (s.revealed) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(1 to "Again", 2 to "Hard", 3 to "Good", 4 to "Easy").forEach { (r, label) ->
                    Button(
                        onClick = { vm.rate(r) },
                        modifier = Modifier.weight(1f),
                        colors = if (r == 1) ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error) else ButtonDefaults.buttonColors(),
                    ) { Text(label) }
                }
            }
        } else {
            Button(onClick = vm::reveal, modifier = Modifier.fillMaxWidth().padding(16.dp)) { Text("Show") }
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
