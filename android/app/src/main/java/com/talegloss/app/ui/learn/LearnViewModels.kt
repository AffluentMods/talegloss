package com.talegloss.app.ui.learn

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ConversationDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabInDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.data.api.VocabOutDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.TutorChatRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LearnState(
    val progress: com.talegloss.app.data.api.LearningProgressDto? = null,
    val course: com.talegloss.app.data.api.CourseDto? = null,
    val courseLoading: Boolean = false,
    val conversations: List<ConversationDto> = emptyList(),
    val words: List<VocabOutDto> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class LearnViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val speaker: Speaker,
    private val account: com.talegloss.app.data.AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = _state
    private var language: String? = null

    init {
        // Everything on this tab belongs to the current language; reload when it changes.
        viewModelScope.launch {
            account.profile.collect { me ->
                val code = me?.language
                if (code != null && code != language) {
                    language = code
                    _state.update { it.copy(course = null) }
                    refresh()
                    loadCourse()
                }
            }
        }
    }

    fun refresh() = viewModelScope.launch {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val lang = language
            val convs = repo.conversations().filter { lang == null || it.language == lang }
            val words = repo.vocabulary(lang)
            val progress = runCatching { repo.progress(lang) }.getOrNull()
            _state.update { it.copy(conversations = convs, words = words, progress = progress) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    /** The course outline is generated the first time, which takes a few seconds. */
    fun loadCourse() = viewModelScope.launch {
        _state.update { it.copy(courseLoading = true) }
        try {
            _state.update { it.copy(course = repo.course(language)) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(courseLoading = false) }
        }
    }

    suspend fun start(scenario: String, correctionMode: String): String? = try {
        repo.newConversation(scenario, correctionMode, language).id
    } catch (e: UserFacingException) {
        _state.update { it.copy(error = e.message) }
        null
    }

    fun deleteConversation(id: String) = viewModelScope.launch {
        runCatching { repo.deleteConversation(id) }
        _state.update { s -> s.copy(conversations = s.conversations.filterNot { it.id == id }) }
    }

    fun deleteWord(id: String) = viewModelScope.launch {
        runCatching { repo.deleteVocabulary(id) }
        _state.update { s -> s.copy(words = s.words.filterNot { it.id == id }) }
    }

    fun speak(text: String, language: String) = speaker.speak(text, language)
}

data class ChatState(
    val title: String = "",
    val language: String = "es-MX",
    val correctionMode: String = "important",
    val messages: List<MessageDto> = emptyList(),
    val draft: String = "",
    val sending: Boolean = false,
    val saved: Set<String> = emptySet(),
    val error: String? = null,
)

@HiltViewModel
class TutorChatViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: LearningRepository,
    private val speaker: Speaker,
) : ViewModel() {
    /** "new" starts a relaxed free conversation in the current language (used from Today). */
    private var id = savedState.toRoute<TutorChatRoute>().id
    private val _state = MutableStateFlow(ChatState())
    val state: StateFlow<ChatState> = _state

    init {
        viewModelScope.launch {
            try {
                if (id == "new") id = repo.newConversation("free", "important").id
                val c = repo.conversation(id)
                _state.update {
                    it.copy(title = c.title, language = c.language, correctionMode = c.correctionMode, messages = c.messages)
                }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    fun setDraft(text: String) = _state.update { it.copy(draft = text, error = null) }

    fun send() {
        val text = _state.value.draft.trim()
        if (text.isEmpty() || _state.value.sending) return
        val pending = MessageDto(id = "pending", role = "user", content = text, createdAt = "")
        _state.update { it.copy(messages = it.messages + pending, draft = "", sending = true, error = null) }
        viewModelScope.launch {
            try {
                val reply = repo.send(id, text)
                _state.update { s ->
                    s.copy(messages = s.messages.map { if (it.id == "pending") it.copy(id = "u-${reply.id}") else it } + reply)
                }
                if (_state.value.title.isEmpty()) {
                    runCatching { repo.conversation(id) }.onSuccess { c -> _state.update { it.copy(title = c.title) } }
                }
            } catch (e: UserFacingException) {
                _state.update { s -> s.copy(messages = s.messages.filterNot { it.id == "pending" }, draft = text, error = e.message) }
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    fun speak(text: String) = speaker.speak(text, _state.value.language)

    fun save(word: VocabItemDto, context: String) = viewModelScope.launch {
        try {
            repo.saveVocabulary(
                VocabInDto(
                    language = _state.value.language,
                    term = word.text,
                    lemma = word.lemma,
                    partOfSpeech = word.partOfSpeech,
                    meaning = word.meaning,
                    notes = word.notes,
                    contextSentence = context,
                    sourceType = "tutor",
                    sourceRef = id,
                ),
            )
            _state.update { it.copy(saved = it.saved + word.text) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }
}
