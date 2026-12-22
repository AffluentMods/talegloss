package com.talegloss.app.ui.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.BookmarkDto
import com.talegloss.app.data.api.WorkerStatusDto
import com.talegloss.app.offline.Download
import com.talegloss.app.offline.Downloads
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.talegloss.app.data.api.NarratorDto
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BookState(
    val book: BookDetailDto? = null,
    val narrators: List<NarratorDto> = emptyList(),
    val error: String? = null,
    val deleted: Boolean = false,
    val offline: Boolean = false,
    val download: Download? = null,
    /** Whether the PC is on; null until known. Asked only while something waits for it. */
    val worker: WorkerStatusDto? = null,
    /** An action (stop, resume, narrate) is on its way. */
    val busy: Boolean = false,
)

@HiltViewModel
class BookViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: BooksRepository,
    private val downloads: Downloads,
) : ViewModel() {
    val id: String = checkNotNull(savedState["id"])
    private val _state = MutableStateFlow(BookState())
    val state: StateFlow<BookState> = _state

    private var poller: Job? = null
    private var loadJob: Job? = null

    init {
        viewModelScope.launch { repo.offline.collect { off -> _state.update { it.copy(offline = off) } } }
        viewModelScope.launch { downloads.all.map { it[id] }.distinctUntilChanged().collect { d -> _state.update { it.copy(download = d) } } }
    }

    fun load(): Job {
        loadJob?.cancel()
        return viewModelScope.launch { fetch() }.also { loadJob = it }
    }

    private suspend fun fetch() {
        try {
            val b = repo.book(id)
            _state.update { it.copy(book = b, error = null) }
            if (b.generation.active || b.narration.active) {
                askPc()
                follow()
            }
            if (_state.value.narrators.isEmpty()) {
                runCatching { repo.narrators() }.onSuccess { n -> _state.update { it.copy(narrators = n.filter { v -> v.language == b.language }) } }
            }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    /** False while the screen is off (another screen on top, app in the background): polling waits. */
    private val visible = MutableStateFlow(true)
    fun setVisible(v: Boolean) { visible.value = v }

    /** Refreshes while the book is being written or narrated, so new chapters appear as they finish. */
    private fun follow() {
        if (poller?.isActive == true) return
        poller = viewModelScope.launch {
            while (true) {
                delay(4000)
                visible.first { it }
                val b = runCatching { repo.book(id) }.getOrNull() ?: continue
                _state.update { it.copy(book = b) }
                if (!b.generation.active && !b.narration.active) break
                askPc()
            }
        }
    }

    private suspend fun askPc() {
        val now = runCatching { repo.workerStatus() }.getOrNull()
        _state.update { it.copy(worker = now) }
    }

    fun narrate(narrator: String, mode: String) = act { repo.narrate(id, narrator, mode); fetch() }

    fun resume() = act { repo.resume(id); fetch() }

    /** Stops writing, drawing and narrating. What is finished stays. */
    fun stop() = act { repo.cancel(id); fetch() }

    fun download() { _state.value.book?.let(downloads::start) }
    fun removeDownload() = downloads.remove(id)

    fun removeBookmark(mark: BookmarkDto) = act {
        fun marks(edit: (List<BookmarkDto>) -> List<BookmarkDto>) = _state.update { s -> s.copy(book = s.book?.let { it.copy(bookmarks = edit(it.bookmarks)) }) }
        val before = _state.value.book?.bookmarks.orEmpty()
        marks { it - mark }
        try {
            repo.deleteBookmark(id, mark.id)
        } catch (e: UserFacingException) {
            marks { before }
            throw e
        }
    }

    fun delete() = act { repo.delete(id); downloads.remove(id); _state.update { it.copy(deleted = true) } }

    private fun act(block: suspend () -> Unit) = viewModelScope.launch {
        _state.update { it.copy(error = null, busy = true) }
        try {
            block()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(busy = false) }
        }
    }

    fun coverUrl(): String? = _state.value.book?.let { repo.coverUrl(id, it.hasCover, it.coverPath) }
}
