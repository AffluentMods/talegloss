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
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import com.talegloss.app.data.api.language
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class TranslateState(
    val language: String = "es-MX",
    val input: String = "",
    val busy: Boolean = false,
    val response: TranslateResponseDto? = null,
    val history: List<HistoryItemDto> = emptyList(),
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

    init {
        viewModelScope.launch { loadHistory() }
        // Translate into and out of the language being learned; follow the switcher.
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                _state.update { it.copy(language = code, response = if (it.language == code) it.response else null) }
            }
        }
        viewModelScope.launch {
            shared.text.collect { text ->
                if (text != null) {
                    shared.consume()
                    _state.update { it.copy(input = text, response = null) }
                    translate()
                }
            }
        }
    }

    fun setInput(text: String) = _state.update { it.copy(input = text, error = null) }
    fun setLanguage(code: String) = _state.update { it.copy(language = code, response = null) }
    fun clear() = _state.update { it.copy(input = "", response = null, error = null) }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun translate() {
        val s = _state.value
        val text = s.input.trim()
        if (text.isEmpty() || s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val r = repo.translate(text, s.language)
                _state.update { it.copy(response = r) }
                loadHistory()
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    fun open(item: HistoryItemDto) = viewModelScope.launch {
        try {
            val r = repo.historyItem(item.id)
            _state.update { it.copy(input = r.inputText, response = r, language = r.language) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun hide(item: HistoryItemDto) = viewModelScope.launch {
        runCatching { repo.hideHistoryItem(item.id) }
        _state.update { s -> s.copy(history = s.history.filterNot { it.id == item.id }) }
    }

    fun clearHistory() = viewModelScope.launch {
        runCatching { repo.clearHistory() }
        _state.update { it.copy(history = emptyList()) }
    }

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

    fun speak(text: String, slow: Boolean = false) = speaker.speak(text, _state.value.language, slow)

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
        runCatching { repo.history() }.onSuccess { h -> _state.update { it.copy(history = h) } }
    }
}
