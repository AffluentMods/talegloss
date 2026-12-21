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
    /** A pull to refresh is running. */
    val refreshing: Boolean = false,
    val error: String? = null,
    /** A removal that can still be undone. */
    val undo: Undo? = null,
)

enum class UndoKind { Conversation, Word }

/** A removal waiting out its Undo: [name] is the word or the conversation's title (may be blank). */
data class Undo(val key: String, val kind: UndoKind, val name: String)

@HiltViewModel
class LearnViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val speaker: Speaker,
    private val account: com.talegloss.app.data.AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = _state
    private var language: String? = null

    // Removals wait a few seconds before reaching the server, so Undo can bring them back intact
    // (a re-saved word would lose its review history).
    private val pending = mutableMapOf<String, Pair<kotlinx.coroutines.Job, () -> Unit>>()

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

    fun refresh() = viewModelScope.launch { loadLists() }

    private suspend fun loadLists() {
        _state.update { it.copy(loading = true, error = null) }
        try {
            val lang = language
            // Removals still waiting out their Undo stay hidden.
            val convs = repo.conversations().filter { (lang == null || it.language == lang) && "c:${it.id}" !in pending }
            val words = repo.vocabulary(lang).filterNot { "w:${it.id}" in pending }
            val progress = runCatching { repo.progress(lang) }.getOrNull()
            _state.update { it.copy(conversations = convs, words = words, progress = progress) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    /** The course outline is generated the first time, which takes a few seconds. */
    fun loadCourse() = viewModelScope.launch { fetchCourse() }

    private suspend fun fetchCourse() {
        _state.update { it.copy(courseLoading = true) }
        try {
            _state.update { it.copy(course = repo.course(language)) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(courseLoading = false) }
        }
    }

    private var shownBefore = false

    /**
     * The tab came back into view (from a lesson, a review or a chat): reload what those change.
     * The first showing is skipped, since opening the tab already loads everything.
     */
    fun onShown() {
        if (!shownBefore) {
            shownBefore = true
            return
        }
        if (language == null) return
        refresh()
        loadCourse()
    }

    /** Pull to refresh: reloads everything and shows the spinner until done. */
    fun pullRefresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            try {
                kotlinx.coroutines.coroutineScope {
                    launch { loadLists() }
                    launch { fetchCourse() }
                }
            } finally {
                _state.update { it.copy(refreshing = false) }
            }
        }
    }

    suspend fun start(scenario: String, correctionMode: String): String? = try {
        repo.newConversation(scenario, correctionMode, language).id
    } catch (e: UserFacingException) {
        _state.update { it.copy(error = e.message) }
        null
    }

    private fun removeLater(undo: Undo, restore: () -> Unit, commit: suspend () -> Unit) {
        val key = undo.key
        pending.remove(key)?.first?.cancel()
        val job = viewModelScope.launch {
            kotlinx.coroutines.delay(6000)
            pending.remove(key)
            runCatching { commit() }
            _state.update { if (it.undo?.key == key) it.copy(undo = null) else it }
        }
        pending[key] = job to restore
        _state.update { it.copy(undo = undo) }
    }

    fun undo(key: String) {
        pending.remove(key)?.let { (job, restore) -> job.cancel(); restore() }
        _state.update { it.copy(undo = null) }
    }

    fun deleteConversation(id: String) {
        val before = _state.value.conversations
        val index = before.indexOfFirst { it.id == id }
        val c = before.getOrNull(index) ?: return
        _state.update { s -> s.copy(conversations = s.conversations.filterNot { it.id == id }) }
        removeLater(
            Undo("c:$id", UndoKind.Conversation, c.title),
            // Put it back where it was, keeping anything that was reloaded meanwhile.
            restore = {
                _state.update { s ->
                    if (s.conversations.any { it.id == id }) s
                    else s.copy(conversations = s.conversations.toMutableList().apply { add(index.coerceAtMost(size), c) })
                }
            },
            commit = { repo.deleteConversation(id) },
        )
    }

    fun deleteWord(id: String) {
        val before = _state.value.words
        val index = before.indexOfFirst { it.id == id }
        val w = before.getOrNull(index) ?: return
        _state.update { s -> s.copy(words = s.words.filterNot { it.id == id }) }
        removeLater(
            Undo("w:$id", UndoKind.Word, w.term),
            restore = {
                _state.update { s ->
                    if (s.words.any { it.id == id }) s
                    else s.copy(words = s.words.toMutableList().apply { add(index.coerceAtMost(size), w) })
                }
            },
            commit = { repo.deleteVocabulary(id) },
        )
    }

    @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
    override fun onCleared() {
        // Leaving the screen commits anything not undone; the screen's own scope is gone by now.
        val keys = pending.keys.toList()
        pending.clear()
        if (keys.isEmpty()) return
        kotlinx.coroutines.GlobalScope.launch {
            keys.forEach { key ->
                val id = key.substringAfter(':')
                runCatching { if (key.startsWith("w:")) repo.deleteVocabulary(id) else repo.deleteConversation(id) }
            }
        }
    }

    fun speak(text: String, language: String, slow: Boolean = false) = speaker.speak(text, language, slow)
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
    /** The conversation's id once it exists (a "new" one is created when the screen opens). */
    val conversationId: String? get() = id.takeIf { it != "new" }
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
        if (text.isEmpty() || _state.value.sending || id == "new") return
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

    fun speak(text: String, slow: Boolean = false) = speaker.speak(text, _state.value.language, slow)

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
