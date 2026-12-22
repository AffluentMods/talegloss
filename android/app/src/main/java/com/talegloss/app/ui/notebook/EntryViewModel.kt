package com.talegloss.app.ui.notebook

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookDraft
import com.talegloss.app.data.NotebookDrafts
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.EntryDto
import com.talegloss.app.ink.Handwriting
import com.talegloss.app.ink.InkPage
import com.talegloss.app.ink.InkState
import com.talegloss.app.ui.EntryRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class Busy { None, Loading, Saving, Converting, Downloading, Checking, Studying, Deleting }

data class EntryState(
    val id: String? = null,
    val kind: String = "journal",
    val language: String = "es-MX",
    val title: String = "",
    val body: String = "",
    val handwriting: Boolean = false,
    val entry: EntryDto? = null,
    val dirty: Boolean = false,
    /** Changing an entry that has been checked; otherwise it is shown with its marking. */
    val editing: Boolean = false,
    val busy: Busy = Busy.Loading,
    val error: String? = null,
    /** The entry couldn't be opened, so there is nothing here to write in yet. */
    val loadFailed: Boolean = false,
    /** What is written here is only on this phone: saving it failed. */
    val saveFailed: Boolean = false,
    /** Unsaved writing from an earlier time has been brought back. */
    val recovered: Boolean = false,
    /** A study sheet was made; open it. */
    val openId: String? = null,
    val deleted: Boolean = false,
) {
    /** The writing can't be changed: the server is working on it as it stands. */
    val locked: Boolean get() = busy != Busy.None && busy != Busy.Saving && busy != Busy.Downloading
}

@HiltViewModel
class EntryViewModel internal constructor(
    private val kept: SavedStateHandle,
    private val route: EntryRoute,
    private val repo: NotebookRepository,
    private val drafts: NotebookDrafts,
    private val account: AccountRepository,
    private val handwriting: Handwriting,
    private val speaker: Speaker,
) : ViewModel() {
    @Inject constructor(
        kept: SavedStateHandle,
        repo: NotebookRepository,
        drafts: NotebookDrafts,
        account: AccountRepository,
        handwriting: Handwriting,
        speaker: Speaker,
    ) : this(kept, kept.toRoute<EntryRoute>(), repo, drafts, account, handwriting, speaker)

    private val _state = MutableStateFlow(EntryState(kind = route.kind, handwriting = route.handwrite))
    val state: StateFlow<EntryState> = _state.asStateFlow()

    /** The handwritten page. It lives here, so turning the phone keeps it and its undo. */
    val ink = InkState()

    /** The draft's name, kept so writing is found again when Android brings the app back. */
    private val key: String = when {
        route.id == NEW -> kept[DRAFT] ?: UUID.randomUUID().toString().also { kept[DRAFT] = it }
        else -> route.id.removePrefix(DRAFT_ROUTE)
    }
    private val saveMutex = Mutex()
    private val supportedCache = mutableMapOf<String, Boolean>()
    private var keeping: Job? = null
    /** Null until it's known which language a new entry is in; saving then asks again. */
    private var language: String? = null

    init {
        ink.onChanged = { changed() }
        open()
    }

    /** Opens the entry and brings back any unsaved writing; again after a failure. */
    fun open() {
        _state.update { it.copy(busy = Busy.Loading, error = null, loadFailed = false) }
        viewModelScope.launch {
            try {
                language = account.currentLanguage()
                val draft = drafts.find(owner(), key)
                val id: String? = kept[ENTRY] ?: draft?.entryId ?: route.id.takeUnless { it == NEW || it.startsWith(DRAFT_ROUTE) }
                val entry = id?.let { fetch(it, draft != null) }
                if (entry != null) show(entry)
                if (draft != null) {
                    // Found by its entry: from now on it goes by this screen's name.
                    if (draft.key != key) {
                        drafts.keep(owner(), draft.copy(key = key))
                        drafts.remove(draft.key)
                    }
                    if (entry != null && draft.sameWriting(entry.asDraft())) drafts.remove(key, saved = draft) else restore(draft, id)
                }
                if (id == null) _state.update { it.copy(language = draft?.language ?: language ?: it.language) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, loadFailed = true) }
            } finally {
                _state.update { it.copy(busy = Busy.None) }
            }
        }
    }

    /** Null when the entry can't be loaded but there is unsaved writing to show in its place. */
    private suspend fun fetch(id: String, hasDraft: Boolean): EntryDto? = try {
        repo.entry(id)
    } catch (e: UserFacingException) {
        if (!hasDraft) throw e
        null
    }

    private fun show(e: EntryDto) {
        val page = InkPage.fromJson(e.ink)
        ink.show(page)
        language = e.language
        kept[ENTRY] = e.id
        _state.update {
            it.copy(
                id = e.id, kind = e.kind, language = e.language, title = e.title, body = e.body,
                handwriting = !page.isEmpty && e.body.isBlank(), entry = e, dirty = false,
            )
        }
    }

    private fun restore(d: NotebookDraft, id: String?) {
        ink.show(d.ink)
        language = d.language ?: language
        _state.update {
            it.copy(
                id = id, kind = d.kind, language = language ?: it.language, title = d.title, body = d.body,
                handwriting = d.handwriting, dirty = true, editing = true, recovered = true,
            )
        }
    }

    private fun owner(): String? = account.profile.value?.username

    fun setTitle(t: String) = edit { it.copy(title = t) }
    fun setBody(t: String) = edit { it.copy(body = t) }

    private fun edit(change: (EntryState) -> EntryState) {
        if (_state.value.locked) return
        _state.update(change)
        changed()
    }

    /** Keeps the writing on the phone a moment after it changes. */
    private fun changed() {
        _state.update { it.copy(dirty = true) }
        keeping?.cancel()
        keeping = viewModelScope.launch {
            delay(400)
            keepDraft()
        }
    }

    /** Keeps unsaved writing on the phone now, for example because the app is being left. */
    fun keepDraft() {
        keeping?.cancel()
        val now = writing()
        // Something emptied on purpose is still a change when there is an entry to change.
        if (_state.value.dirty && !_state.value.deleted && (now.entryId != null || !now.isBlank)) drafts.keep(owner(), now)
    }

    private fun writing(): NotebookDraft = _state.value.let {
        NotebookDraft(key, it.id, it.kind, language, it.title, it.body, ink.page(), it.handwriting, System.currentTimeMillis())
    }

    private fun EntryDto.asDraft() = NotebookDraft(key, id, kind, language, title, body, InkPage.fromJson(ink))

    fun setHandwriting(on: Boolean) = _state.update { it.copy(handwriting = on) }
    fun edit() = _state.update { it.copy(editing = true) }
    fun opened() = _state.update { it.copy(openId = null) }

    /**
     * Saves if anything changed. Returns the entry id, or null if there is nothing to save or it
     * couldn't be saved. The draft on the phone goes only once the server has the same writing.
     */
    suspend fun saveNow(): String? = saveMutex.withLock {
        val s = _state.value
        if (s.loadFailed || s.deleted) return@withLock null
        if (s.id != null && !s.dirty) return@withLock s.id
        val sent = writing()
        if (s.id == null && sent.isBlank) {
            drafts.remove(key)
            return@withLock null
        }
        keepDraft()
        // Checking and the like save first, and stay what the screen shows.
        _state.update { if (it.busy == Busy.None) it.copy(busy = Busy.Saving, error = null) else it.copy(error = null) }
        drafts.sending(key, true)
        try {
            val e = if (s.id == null) repo.create(s.kind, s.title, s.body, sent.ink.toJson(), language, id = key)
            else repo.update(s.id, title = s.title, body = s.body, ink = sent.ink.toJson())
            kept[ENTRY] = e.id
            language = e.language
            _state.update { it.copy(id = e.id, entry = e, language = e.language, saveFailed = false, recovered = false) }
            // Whatever was written during the save is still only here.
            if (writing().sameWriting(sent)) {
                keeping?.cancel()
                _state.update { it.copy(dirty = false) }
                drafts.remove(key, saved = sent)
            } else {
                keepDraft()
            }
            e.id
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message, saveFailed = true) }
            null
        } finally {
            drafts.sending(key, false)
            _state.update { if (it.busy == Busy.Saving) it.copy(busy = Busy.None) else it }
        }
    }

    fun save() = viewModelScope.launch { saveNow() }

    /**
     * Saves on the way out. The save finishes even after the screen has closed, so the screen
     * can leave without waiting for a slow server.
     */
    fun saveForLeaving(): Job = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
        withContext(NonCancellable) { saveNow() }
    }

    override fun onCleared() = keepDraft()

    /** Reads the handwriting and adds it to the text, keeping the written page. */
    fun convert() = viewModelScope.launch {
        if (_state.value.busy != Busy.None || ink.isEmpty) return@launch
        val lang = _state.value.language
        var neededDownload = false
        try {
            if (!handwriting.isReady(lang)) {
                neededDownload = true
                _state.update { it.copy(busy = Busy.Downloading) }
                handwriting.prepare(lang)
            }
            // From here the page is locked, so nothing written is left out of the text.
            _state.update { it.copy(busy = Busy.Converting) }
            val text = handwriting.recognize(ink.page(), lang)
            _state.update {
                val body = listOf(it.body.trim(), text.trim()).filter { t -> t.isNotEmpty() }.joinToString("\n")
                it.copy(body = body, dirty = true, handwriting = false)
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

    /** Saves, then has the server work on exactly what was saved: nothing can be changed meanwhile. */
    private fun onServer(busy: Busy, work: suspend (id: String) -> Unit) = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        _state.update { it.copy(busy = busy, error = null) }
        try {
            work(saveNow() ?: return@launch)
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun check() = onServer(Busy.Checking) { id ->
        val e = repo.check(id)
        _state.update { it.copy(entry = e, title = e.title, body = e.body, editing = false) }
    }

    fun makeStudySheet() = onServer(Busy.Studying) { id ->
        val sheet = repo.studySheet(id)
        _state.update { it.copy(openId = sheet.id) }
    }

    /** Deletes the entry, or only the draft when the server never had it. */
    fun delete() = viewModelScope.launch {
        if (_state.value.busy != Busy.None) return@launch
        _state.update { it.copy(busy = Busy.Deleting, error = null) }
        try {
            _state.value.id?.let { repo.delete(it) }
            keeping?.cancel()
            _state.update { it.copy(deleted = true, dirty = false) }
            drafts.remove(key)
        } catch (ex: UserFacingException) {
            _state.update { it.copy(error = ex.message) }
        } finally {
            _state.update { it.copy(busy = Busy.None) }
        }
    }

    fun speak(text: String) = speaker.speak(text, _state.value.language)

    fun handwritingSupported(): Boolean =
        supportedCache.getOrPut(_state.value.language) { handwriting.supports(_state.value.language) }

    companion object {
        /** Opens a draft from the notebook's list. */
        const val DRAFT_ROUTE = "draft-"
        private const val NEW = "new"
        private const val ENTRY = "entry"
        private const val DRAFT = "draft"
    }
}
