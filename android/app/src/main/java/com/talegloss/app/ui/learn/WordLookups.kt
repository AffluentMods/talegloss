package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.talegloss.app.R
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.WordExplanationDto
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** A word tapped in the conversation, and what the tutor says about it. */
data class WordLookup(
    val word: String,
    val line: String,
    val loading: Boolean = true,
    val explanation: WordExplanationDto? = null,
    /** Why there is no explanation. Asking again may help. */
    val error: String? = null,
    val saving: Boolean = false,
    val saveError: String? = null,
)

internal data class LookupState(
    val open: WordLookup? = null,
    /** Words saved to flashcards from here (lowercased). */
    val saved: Set<String> = emptySet(),
)

/** Looks up and saves the words tapped in a conversation, spoken or typed. */
internal class WordLookups(
    private val scope: CoroutineScope,
    private val repo: LearningRepository,
    private val sourceType: String,
    private val language: () -> String,
    private val sourceRef: () -> String?,
) {
    private val _state = MutableStateFlow(LookupState())
    val state: StateFlow<LookupState> = _state.asStateFlow()
    private var job: Job? = null

    fun lookUp(word: String, line: String) {
        job?.cancel()
        _state.update { it.copy(open = WordLookup(word, line)) }
        job = scope.launch {
            try {
                val r = repo.explain(word, line, language = language())
                change(word) { it.copy(loading = false, explanation = r.result) }
            } catch (e: UserFacingException) {
                change(word) { it.copy(loading = false, error = e.message) }
            }
        }
    }

    fun retry() {
        _state.value.open?.let { lookUp(it.word, it.line) }
    }

    fun close() {
        job?.cancel()
        _state.update { it.copy(open = null) }
    }

    /** Saves the open word. Without its meaning there would be nothing to review, so that comes first. */
    fun save() {
        val l = _state.value.open ?: return
        val e = l.explanation ?: return
        if (l.saving) return
        change(l.word) { it.copy(saving = true, saveError = null) }
        scope.launch {
            try {
                repo.saveVocabulary(
                    VocabInDto(
                        language = language(),
                        term = l.word,
                        lemma = e.lemma,
                        partOfSpeech = e.partOfSpeech,
                        meaning = e.meaningInContext,
                        notes = e.grammar,
                        contextSentence = l.line,
                        contextTranslation = e.sentenceTranslation,
                        sourceType = sourceType,
                        sourceRef = sourceRef().orEmpty(),
                    ),
                )
                _state.update { it.copy(saved = it.saved + l.word.lowercase()) }
                change(l.word) { it.copy(saving = false) }
            } catch (ex: UserFacingException) {
                change(l.word) { it.copy(saving = false, saveError = ex.message) }
            }
        }
    }

    /** Changes the open sheet, unless another word has been opened since. */
    private fun change(word: String, f: (WordLookup) -> WordLookup) =
        _state.update { s -> s.copy(open = s.open?.let { if (it.word == word) f(it) else it }) }
}

/** The word sheet: what a tapped word means in its line, explained by the tutor. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LookupSheet(
    l: WordLookup,
    saved: Boolean,
    onDismiss: () -> Unit,
    onSpeak: (slow: Boolean) -> Unit,
    onSave: () -> Unit,
    onRetry: () -> Unit,
) {
    val e = l.explanation
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(l.word, style = TaleType.studyLarge.copy(localeList = LocalLanguage.current.locale))
                    val from = e?.lemma?.takeIf { it.isNotBlank() && it != l.word }?.let { stringResource(R.string.common_from_lemma, it) }
                    val sub = listOfNotNull(from, e?.partOfSpeech?.takeIf { it.isNotBlank() }).joinToString(", ")
                    if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
                SpeakButton({ onSpeak(false) })
                SpeakButton({ onSpeak(true) }, slow = true)
            }
            if (l.loading) {
                Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Text(stringResource(R.string.learn_talk_word_loading), style = MaterialTheme.typography.bodyLarge)
                }
            }
            ErrorNote(l.error, onRetry = onRetry)
            if (e != null) {
                Text(e.meaningInContext, style = MaterialTheme.typography.headlineSmall)
                if (e.grammar.isNotBlank()) Text(e.grammar, style = MaterialTheme.typography.bodyMedium)
                listOf(
                    R.string.learn_talk_word_line to e.sentenceTranslation,
                    R.string.learn_talk_word_sound to e.formality,
                    R.string.learn_talk_word_say to e.pronunciation,
                ).filter { it.second.isNotBlank() }.forEach { (label, value) ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), color = scheme.outlineVariant)
                    SectionLabel(stringResource(label))
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
                ErrorNote(l.saveError)
                if (saved) {
                    val good = LocalCandy.current.onCorrectTint
                    Row(Modifier.padding(top = 12.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = good)
                        Text(stringResource(R.string.common_saved_to_words), style = MaterialTheme.typography.titleSmall, color = good, modifier = Modifier.padding(start = 8.dp))
                    }
                } else {
                    Button(onClick = onSave, enabled = !l.saving, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 52.dp)) {
                        Text(stringResource(R.string.common_save_to_words))
                    }
                }
            }
        }
    }
}
