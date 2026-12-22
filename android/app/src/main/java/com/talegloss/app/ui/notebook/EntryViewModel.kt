package com.talegloss.app.ui.notebook

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.EntryDto
import com.talegloss.app.ink.Handwriting
import com.talegloss.app.ink.InkPage
import com.talegloss.app.ui.EntryRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

enum class Busy { None, Loading, Saving, Converting, Downloading, Checking, Studying }

data class EntryState(
    val id: String? = null,
    val kind: String = "journal",
    val language: String = "es-MX",
    val title: String = "",
    val body: String = "",
    val handwriting: Boolean = false,
    val ink: InkPage = InkPage(),
    val entry: EntryDto? = null,
    val dirty: Boolean = false,
    /** Changing an entry that has been checked; otherwise it is shown with its marking. */
    val editing: Boolean = false,
    val busy: Busy = Busy.None,
    val error: String? = null,
    /** A study sheet was made; open it. */
    val openId: String? = null,
    val deleted: Boolean = false,
)

@HiltViewModel
class EntryViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: NotebookRepository,
    private val account: AccountRepository,
    private val handwriting: Handwriting,
    private val speaker: Speaker,
) : ViewModel() {
    private val route = savedState.toRoute<EntryRoute>()
    private val _state = MutableStateFlow(EntryState(kind = route.kind, handwriting = route.handwrite))
    val state: StateFlow<EntryState> = _state.asStateFlow()

    /** Set by the screen: the strokes on the page right now. */
    var currentInk: () -> InkPage = { _state.value.ink }
    private val saveMutex = Mutex()
    private val supportedCache = mutableMapOf<String, Boolean>()

    init {
        viewModelScope.launch {
            val lang = account.currentLanguage() ?: "es-MX"
            _state.update { it.copy(language = lang) }
            if (route.id != "new") load(route.id)
        }
    }

    private suspend fun load(id: String) {
        _state.update { it.copy(busy = Busy.Loading) }
        try {
            val e = repo.entry(id)
            val ink = InkPage.fromJson(e.ink)
            _state.update {
                it.copy(
                    id = e.id, kind = e.kind, language = e.language, title = e.title, body = e.body,
                    ink = ink, handwriting = !ink.isEmpty && e.body.isBlank(), entry = e, dirty = false,
                )
            }
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun setTitle(t: String) = _state.update { it.copy(title = t, dirty = true) }
    fun setBody(t: String) = _state.update { it.copy(body = t, dirty = true) }
    fun inkChanged(page: InkPage = currentInk()) = _state.update { it.copy(ink = page, dirty = true) }
    fun setHandwriting(on: Boolean) = _state.update { it.copy(handwriting = on, ink = currentInk()) }
    fun edit() = _state.update { it.copy(editing = true) }
    fun dismissError() = _state.update { it.copy(error = null) }
    fun opened() = _state.update { it.copy(openId = null) }

    /** Saves if anything changed. Returns the entry id, or null if there is nothing to save. */
    suspend fun saveNow(): String? = saveMutex.withLock {
        val s = _state.value
        val ink = currentInk()
        if (s.id != null && !s.dirty) return@withLock s.id
        if (s.id == null && s.title.isBlank() && s.body.isBlank() && ink.isEmpty) return@withLock null
        _state.update { it.copy(busy = Busy.Saving) }
        try {
            val e = if (s.id == null) repo.create(s.kind, s.title, s.body, ink.toJson())
            else repo.update(s.id, title = s.title, body = s.body, ink = ink.toJson())
            _state.update { it.copy(id = e.id, entry = e, ink = ink, dirty = false) }
            e.id
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
            null
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun save() = viewModelScope.launch { saveNow() }

    /**
     * Saves on the way out. The save finishes even after the screen has closed, so the screen
     * can leave without waiting for a slow server.
     */
    fun saveForLeaving(): Job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) { runCatching { saveNow() } }
    }

    /** Reads the handwriting and adds it to the text, keeping the written page. */
    fun convert() = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        val page = currentInk()
        if (page.isEmpty) return@launch
        val lang = _state.value.language
        var neededDownload = false
        try {
            if (!handwriting.isReady(lang)) {
                neededDownload = true
                _state.update { it.copy(busy = Busy.Downloading) }
                handwriting.prepare(lang)
            }
            _state.update { it.copy(busy = Busy.Converting) }
            val text = handwriting.recognize(page, lang)
            _state.update {
                val body = listOf(it.body.trim(), text.trim()).filter { t -> t.isNotEmpty() }.joinToString("\n")
                it.copy(body = body, ink = page, dirty = true, handwriting = false)
            }
            saveNow()
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            val msg = when {
                ex is IllegalStateException && !ex.message.isNullOrBlank() -> ex.message
                neededDownload -> "Couldn't download handwriting recognition. Check your connection and try again."
                else -> "Couldn't read the handwriting. Try writing a little larger or clearer."
            }
            _state.update { it.copy(error = msg) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun check() = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        val id = saveNow() ?: return@launch
        _state.update { it.copy(busy = Busy.Checking) }
        try {
            val e = repo.check(id)
            _state.update { it.copy(entry = e, title = e.title, body = e.body, editing = false) }
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun makeStudySheet() = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        val id = saveNow() ?: return@launch
        _state.update { it.copy(busy = Busy.Studying) }
        try {
            val sheet = repo.studySheet(id)
            _state.update { it.copy(openId = sheet.id) }
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun delete() = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        val id = _state.value.id
        try {
            if (id != null) repo.delete(id)
            _state.update { it.copy(deleted = true, dirty = false) }
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        }
    }

    fun speak(text: String) = speaker.speak(text, _state.value.language)

    fun handwritingSupported(): Boolean =
        supportedCache.getOrPut(_state.value.language) { handwriting.supports(_state.value.language) }
}
