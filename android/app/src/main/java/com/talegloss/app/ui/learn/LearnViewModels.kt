package com.talegloss.app.ui.learn

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.CourseDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.MessageDto
import com.talegloss.app.data.api.VocabOutDto
import com.talegloss.app.data.api.language
import com.talegloss.app.data.notOnThisServer
import com.talegloss.app.ui.TutorChatRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch

data class LearnState(
    /** The language everything below belongs to. */
    val language: String? = null,
    val progress: LearningProgressDto? = null,
    val course: CourseDto? = null,
    val courseLoading: Boolean = false,
    /** Null until loaded, so a list that failed to load is never taken for an empty one. */
    val words: List<VocabOutDto>? = null,
    val loading: Boolean = true,
    /** A pull to refresh is running. */
    val refreshing: Boolean = false,
    val error: String? = null,
    /** A word just removed, which can still be brought back. */
    val removed: VocabOutDto? = null,
)

@HiltViewModel
class LearnViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val speaker: Speaker,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = _state

    // A re-saved word would lose its review history, so a removal waits out its Undo first.
    private val undoWindow = UndoWindow(viewModelScope)
    private var lists: Job? = null
    private var course: Job? = null

    init {
        // Everything on this tab belongs to the current language; reload when it changes.
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                undoWindow.settle()
                // Answers still coming for the old language are dropped with their requests.
                lists?.cancel()
                course?.cancel()
                _state.value = LearnState(language = code)
                refresh()
                loadCourse()
            }
        }
    }

    fun refresh(): Job {
        lists?.cancel()
        return viewModelScope.launch { loadLists() }.also { lists = it }
    }

    private suspend fun loadLists() {
        val lang = _state.value.language ?: return
        _state.update { it.copy(loading = true, error = null) }
        try {
            // Removals still waiting out their Undo stay hidden.
            val words = repo.vocabulary(lang).filterNot { undoWindow.hides(it.id) }
            _state.update { it.copy(words = words) }
            val progress = repo.progress(lang)
            _state.update { it.copy(progress = progress) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
        _state.update { it.copy(loading = false) }
    }

    /** The course outline is generated the first time, which takes a few seconds. */
    fun loadCourse(): Job {
        course?.cancel()
        return viewModelScope.launch { fetchCourse() }.also { course = it }
    }

    private suspend fun fetchCourse() {
        val lang = _state.value.language ?: return
        _state.update { it.copy(courseLoading = true) }
        try {
            val c = repo.course(lang)
            _state.update { it.copy(course = c) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
        _state.update { it.copy(courseLoading = false) }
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
        if (_state.value.language == null) return
        refresh()
        loadCourse()
    }

    /** Pull to refresh: reloads everything and shows the spinner until done. */
    fun pullRefresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true) }
        viewModelScope.launch {
            joinAll(refresh(), loadCourse())
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun undo() {
        undoWindow.undo()
        _state.update { it.copy(removed = null) }
    }

    fun deleteWord(id: String) {
        val before = _state.value.words ?: return
        val index = before.indexOfFirst { it.id == id }
        val w = before.getOrNull(index) ?: return
        undoWindow.remove(
            id,
            // Put it back where it was, keeping anything that was reloaded meanwhile.
            restore = {
                _state.update { s ->
                    if (s.language != w.language || s.words == null || s.words.any { it.id == id }) s
                    else s.copy(words = s.words.toMutableList().apply { add(index.coerceAtMost(size), w) })
                }
            },
            onSettled = { _state.update { if (it.removed?.id == id) it.copy(removed = null) else it } },
            onFailed = { why -> _state.update { it.copy(error = "“${w.term}” is still in your words. $why") } },
        ) { repo.deleteVocabulary(id) }
        _state.update { s -> s.copy(words = s.words?.filterNot { it.id == id }, removed = w) }
    }

    /** Leaving the screen removes what wasn't undone. */
    override fun onCleared() = undoWindow.settle()

    fun speak(text: String, language: String, slow: Boolean = false) = speaker.speak(text, language, slow)
}

data class ChatState(
    val title: String = "",
    val language: String = "es-MX",
    val messages: List<MessageDto> = emptyList(),
    val draft: String = "",
    /** Opening the conversation: there is nothing to say hello to yet. */
    val loading: Boolean = true,
    /** Set once the conversation exists on the server. */
    val conversationId: String? = null,
    val opened: Boolean = false,
    val sending: Boolean = false,
    val error: String? = null,
    val translations: Map<String, Translation> = emptyMap(),
    /** The server is too old to translate messages. */
    val canTranslate: Boolean = true,
    val lookup: WordLookup? = null,
    val saved: Set<String> = emptySet(),
)

/** The English of one message: being fetched, shown, or put away again. */
data class Translation(val text: String? = null, val shown: Boolean = true, val failed: Boolean = false)

@HiltViewModel
class TutorChatViewModel internal constructor(
    private val kept: SavedStateHandle,
    private val route: TutorChatRoute,
    private val repo: LearningRepository,
    private val speaker: Speaker,
) : ViewModel() {
    @Inject constructor(kept: SavedStateHandle, repo: LearningRepository, speaker: Speaker) : this(kept, kept.toRoute<TutorChatRoute>(), repo, speaker)

    private val _state = MutableStateFlow(
        // "new" starts a relaxed free conversation (used from Today). Once it exists its id is
        // kept, so Android bringing the app back doesn't start another one.
        ChatState(conversationId = kept[CONVERSATION] ?: route.id.takeIf { it != "new" }, draft = kept[DRAFT] ?: ""),
    )
    val state: StateFlow<ChatState> = _state
    private val lookups = WordLookups(viewModelScope, repo, "tutor", { _state.value.language }, { _state.value.conversationId })

    init {
        viewModelScope.launch { lookups.state.collect { l -> _state.update { it.copy(lookup = l.open, saved = l.saved) } } }
        open()
    }

    /** Opens the conversation; again after a failure. */
    fun open() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            try {
                val id = _state.value.conversationId ?: repo.newConversation("free", "important").id
                kept[CONVERSATION] = id
                _state.update { it.copy(conversationId = id) }
                val c = repo.conversation(id)
                _state.update { it.copy(title = c.title, language = c.language, messages = c.messages, opened = true) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    fun setDraft(text: String) {
        kept[DRAFT] = text
        _state.update { it.copy(draft = text, error = if (it.opened) null else it.error) }
    }

    fun send() {
        val s = _state.value
        val id = s.conversationId ?: return
        val text = s.draft.trim()
        if (text.isEmpty() || s.sending || !s.opened) return
        val pending = MessageDto(id = "pending", role = "user", content = text, createdAt = "")
        kept[DRAFT] = ""
        _state.update { it.copy(messages = it.messages + pending, draft = "", sending = true, error = null) }
        viewModelScope.launch {
            try {
                val reply = repo.send(id, text)
                _state.update { s ->
                    s.copy(messages = s.messages.map { if (it.id == "pending") it.copy(id = "u-${reply.id}") else it } + reply)
                }
                if (_state.value.title.isEmpty()) {
                    try {
                        val c = repo.conversation(id)
                        _state.update { it.copy(title = c.title) }
                    } catch (e: UserFacingException) {
                        // Only the title is missing; it comes with the next reply.
                    }
                }
            } catch (e: UserFacingException) {
                // Back in the field, in front of anything typed since.
                _state.update { s ->
                    s.copy(messages = s.messages.filterNot { it.id == "pending" }, draft = listOf(text, s.draft).filter { it.isNotBlank() }.joinToString(" "), error = e.message)
                }
                kept[DRAFT] = _state.value.draft
            } finally {
                _state.update { it.copy(sending = false) }
            }
        }
    }

    /** Shows the English of a message, or puts it away. It is fetched the first time only. */
    fun translate(message: MessageDto) {
        val id = _state.value.conversationId ?: return
        val have = _state.value.translations[message.id]
        if (have != null && !have.failed) {
            if (have.text != null) put(message.id, have.copy(shown = !have.shown))
            return
        }
        put(message.id, Translation())
        viewModelScope.launch {
            try {
                put(message.id, Translation(repo.translateMessage(id, message.id)))
            } catch (e: UserFacingException) {
                if (e.notOnThisServer) _state.update { it.copy(canTranslate = false, translations = it.translations - message.id) }
                else put(message.id, Translation(failed = true))
            }
        }
    }

    private fun put(message: String, t: Translation) = _state.update { it.copy(translations = it.translations + (message to t)) }

    fun speak(text: String, slow: Boolean = false) = speaker.speak(text, _state.value.language, slow)

    fun lookUp(word: String, line: String) = lookups.lookUp(word, line)
    fun retryLookup() = lookups.retry()
    fun closeLookup() = lookups.close()
    fun saveLookup() = lookups.save()

    private companion object {
        const val CONVERSATION = "conversation"
        const val DRAFT = "draft"
    }
}
