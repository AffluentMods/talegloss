package com.talegloss.app.ui.translate

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.SharedText
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.HistoryItemDto
import com.talegloss.app.data.api.TranslateResponseDto
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.learn.UndoWindow
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TranslateState(
    /** The language being learned; null until it is known. */
    val language: String? = null,
    val input: String = "",
    val busy: Boolean = false,
    val response: TranslateResponseDto? = null,
    /** The text came from another app, so Back from its answer returns there. */
    val fromShare: Boolean = false,
    val history: List<HistoryItemDto> = emptyList(),
    /** What was just taken out of the history and can still be brought back. */
    val removed: List<HistoryItemDto> = emptyList(),
    val saved: Set<String> = emptySet(),
    val message: String? = null,
    val error: String? = null,
)

@HiltViewModel
class TranslateViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val account: AccountRepository,
    private val speaker: Speaker,
    private val shared: SharedText,
) : ViewModel() {
    private val _state = MutableStateFlow(TranslateState())
    val state: StateFlow<TranslateState> = _state
    private val undoWindow = UndoWindow(viewModelScope)
    private var asking: Job? = null

    init {
        viewModelScope.launch { loadHistory() }
        // Translate into and out of the language being learned; follow the switcher.
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                _state.update { it.copy(language = code, response = if (it.language == null || it.language == code) it.response else null) }
            }
        }
        viewModelScope.launch {
            shared.text.collect { text ->
                if (text != null) {
                    shared.consume()
                    _state.update { it.copy(input = text, response = null, fromShare = true) }
                    translate()
                }
            }
        }
    }

    fun setInput(text: String) = _state.update { it.copy(input = text, error = null, fromShare = false) }

    /** Empties the field and stops a search under way. */
    fun clear() {
        asking?.cancel()
        _state.update { it.copy(input = "", response = null, error = null, busy = false, fromShare = false) }
    }

    /** From an answer back to the question, with the text still there to change. */
    fun backToQuestion() = _state.update { it.copy(response = null, fromShare = false) }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    /** Looks up what is in the field. A newer question replaces one still being answered. */
    fun translate() {
        val text = _state.value.input.trim()
        if (text.isEmpty()) return
        asking?.cancel()
        _state.update { it.copy(busy = true, error = null) }
        asking = viewModelScope.launch {
            try {
                // Text shared into a fresh start of the app arrives before the language is known.
                val r = repo.translate(text, account.currentLanguage())
                _state.update { it.copy(response = r) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
            _state.update { it.copy(busy = false) }
            loadHistory()
        }
    }

    fun open(item: HistoryItemDto) {
        asking?.cancel()
        _state.update { it.copy(busy = true, error = null) }
        asking = viewModelScope.launch {
            try {
                val r = repo.historyItem(item.id)
                _state.update { it.copy(input = r.inputText, response = r, fromShare = false) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
            _state.update { it.copy(busy = false) }
        }
    }

    fun hide(item: HistoryItemDto) = remove(listOf(item)) { repo.hideHistoryItem(item.id) }

    fun clearHistory() = remove(_state.value.history) { repo.clearHistory() }

    /** Takes [items] out of the list now and off the server once the chance to undo has passed. */
    private fun remove(items: List<HistoryItemDto>, commit: suspend () -> Unit) {
        val before = _state.value.history
        if (items.isEmpty()) return
        val ids = items.map { it.id }.toSet()
        hidden += ids
        undoWindow.remove(
            ids.toString(),
            restore = {
                hidden -= ids
                _state.update { s -> s.copy(history = s.history.filterNot { it in before } + before) }
            },
            onSettled = { _state.update { if (it.removed == items) it.copy(removed = emptyList()) else it } },
            onFailed = { why -> _state.update { it.copy(message = "Still in your history. $why") } },
            commit = commit,
        )
        _state.update { it.copy(history = before - items.toSet(), removed = items) }
    }

    /** Everything removed here; the server may not know yet. */
    private var hidden: Set<String> = emptySet()

    fun undo() {
        undoWindow.undo()
        _state.update { it.copy(removed = emptyList()) }
    }

    override fun onCleared() = undoWindow.settle()

    /** The target-language side of the current translation: what to pronounce and save context from. */
    private fun targetSide(r: TranslateResponseDto): Pair<String, String> =
        if (r.result.detectedLanguage.startsWith("en")) r.result.naturalTranslation to r.inputText
        else r.inputText to r.result.naturalTranslation

    fun speakTarget() {
        val r = _state.value.response ?: return
        speaker.speak(targetSide(r).first, r.language)
    }

    /** The target-language sentence of the current translation and its language, for practising aloud. */
    fun practiceTarget(): Pair<String, String>? {
        val r = _state.value.response ?: return null
        val text = targetSide(r).first.trim()
        return if (text.isEmpty()) null else text to r.language
    }

    fun speak(text: String, slow: Boolean = false) {
        speaker.speak(text, _state.value.response?.language ?: _state.value.language ?: return, slow)
    }

    fun save(word: VocabItemDto) {
        val r = _state.value.response ?: return
        val (sentence, translation) = targetSide(r)
        viewModelScope.launch {
            try {
                repo.saveVocabulary(
                    VocabInDto(
                        language = r.language,
                        term = word.text,
                        lemma = word.lemma,
                        partOfSpeech = word.partOfSpeech,
                        meaning = word.meaning,
                        notes = word.notes,
                        contextSentence = sentence,
                        contextTranslation = translation,
                        sourceType = "translate",
                        sourceRef = r.id,
                    ),
                )
                _state.update { it.copy(saved = it.saved + word.text, message = "Saved “${word.text}”") }
            } catch (e: UserFacingException) {
                _state.update { it.copy(message = e.message) }
            }
        }
    }

    private suspend fun loadHistory() {
        try {
            val all = repo.history()
            _state.update { s -> s.copy(history = all.filterNot { it.id in hidden }) }
        } catch (e: UserFacingException) {
            // Looking something up works without the list of earlier ones.
        }
    }
}
