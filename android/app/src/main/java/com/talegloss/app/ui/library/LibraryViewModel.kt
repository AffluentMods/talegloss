package com.talegloss.app.ui.library

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.CatalogItemDto
import com.talegloss.app.data.api.language
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class LibraryState(
    val books: List<BookDto> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val importing: Boolean = false,
    val language: String = "es-MX",
    val level: String? = null,
    val query: String = "",
    val catalog: List<CatalogItemDto> = emptyList(),
    val catalogTotal: Int = 0,
    val catalogSize: Int = -1,
    val searching: Boolean = false,
    val adding: Set<String> = emptySet(),
    val message: String? = null,
    /** Something the reader just asked for didn't work. */
    val error: String? = null,
    /** Why the shelf couldn't be loaded. With no books that means "unknown", not "none". */
    val booksError: String? = null,
    val catalogError: String? = null,
    val loadingMore: Boolean = false,
    val offline: Boolean = false,
) {
    val hasMore: Boolean get() = catalog.size < catalogTotal
}

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repo: BooksRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state
    private var poller: Job? = null
    private var searchJob: Job? = null

    private var loadJob: Job? = null

    init {
        // Follow the learner's language: the shelf and the catalog show that language.
        viewModelScope.launch {
            account.profile.filterNotNull().map { me -> me.language to me.languages.firstOrNull { it.language == me.language }?.cefrLevel }
                .distinctUntilChanged()
                .collect { (code, level) ->
                    if (_state.value.language != code) searchJob?.cancel()
                    _state.update {
                        if (it.language == code) it.copy(level = level)
                        else it.copy(language = code, level = level, catalog = emptyList(), catalogTotal = 0, catalogSize = -1, catalogError = null, searching = false, loadingMore = false)
                    }
                }
        }
        viewModelScope.launch { repo.offline.collect { off -> _state.update { it.copy(offline = off) } } }
    }

    fun refresh(pulled: Boolean = false): Job {
        // The newest request wins, so a slow older reply can't put back what has changed since.
        loadJob?.cancel()
        return viewModelScope.launch {
            if (pulled) _state.update { it.copy(refreshing = true) }
            try {
                val books = repo.books()
                _state.update { it.copy(books = books, booksError = null) }
                if (books.any { it.status == "processing" || it.generation.active }) startPolling()
            } catch (e: UserFacingException) {
                _state.update { it.copy(booksError = e.message) }
            } finally {
                if (isActive) _state.update { it.copy(loading = false, refreshing = false) }
            }
        }.also { loadJob = it }
    }

    /** False while the screen is off (another screen on top, app in the background): polling waits. */
    private val visible = MutableStateFlow(true)
    fun setVisible(v: Boolean) { visible.value = v }

    private fun startPolling() {
        if (poller?.isActive == true) return
        poller = viewModelScope.launch {
            while (true) {
                delay(3000)
                visible.first { it }
                val books = runCatching { repo.books() }.getOrNull() ?: continue
                _state.update { it.copy(books = books) }
                if (books.none { it.status == "processing" || it.generation.active }) break
            }
        }
    }

    fun import(uri: Uri) = viewModelScope.launch {
        _state.update { it.copy(importing = true, error = null) }
        try {
            val r = repo.importBook(uri, _state.value.language)
            _state.update { s -> s.copy(books = listOf(r.book) + s.books, message = "Importing “${r.book.title}”…") }
            startPolling()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(importing = false) }
        }
    }

    fun delete(book: BookDto) = viewModelScope.launch {
        try {
            repo.delete(book.id)
            _state.update { s -> s.copy(books = s.books.filterNot { it.id == book.id }) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        search(wait = 350)
    }

    /** Looks through the free classics from the start. A newer search ends an older one. */
    fun search(wait: Long = 0): Job {
        searchJob?.cancel()
        return viewModelScope.launch {
            delay(wait)
            val language = _state.value.language
            val query = _state.value.query
            _state.update { it.copy(searching = true, loadingMore = false, catalogError = null) }
            try {
                val page = repo.discover(language, query)
                _state.update {
                    if (it.language != language || it.query != query) it
                    else it.copy(catalog = page.items, catalogTotal = page.total, catalogSize = page.catalogSize)
                }
            } catch (e: UserFacingException) {
                _state.update { it.copy(catalogError = e.message) }
            } finally {
                if (isActive) _state.update { it.copy(searching = false) }
            }
        }.also { searchJob = it }
    }

    /** The next 50 classics. */
    fun loadMore() {
        val s = _state.value
        if (s.loadingMore || s.searching || !s.hasMore) return
        _state.update { it.copy(loadingMore = true, catalogError = null) }
        searchJob = viewModelScope.launch {
            try {
                val page = repo.discover(s.language, s.query, s.catalog.size)
                _state.update {
                    if (it.language != s.language || it.query != s.query) it
                    else {
                        val known = it.catalog.map { c -> c.id }.toSet()
                        val new = page.items.filter { c -> c.id !in known }
                        // A page with nothing new is the end, whatever the count says.
                        it.copy(catalog = it.catalog + new, catalogTotal = if (new.isEmpty()) it.catalog.size else page.total)
                    }
                }
            } catch (e: UserFacingException) {
                _state.update { it.copy(catalogError = e.message) }
            } finally {
                if (isActive) _state.update { it.copy(loadingMore = false) }
            }
        }
    }

    fun retryCatalog() {
        if (_state.value.catalog.isEmpty()) search() else loadMore()
    }

    fun refreshCatalog() = viewModelScope.launch {
        try {
            val jobId = repo.refreshCatalog()
            _state.update { it.copy(message = "Downloading the Project Gutenberg catalog…", searching = true) }
            while (true) {
                delay(3000)
                val job = repo.job(jobId)
                if (job.status == "succeeded") {
                    search()
                    break
                }
                if (job.status == "failed" || job.status == "cancelled") {
                    _state.update { it.copy(error = job.error.ifBlank { "The catalog download failed." }, searching = false) }
                    break
                }
                if (job.status == "queued" && job.queuePosition > 0) {
                    _state.update { it.copy(message = "Waiting for ${job.queuePosition} other job${if (job.queuePosition == 1) "" else "s"} to finish first.") }
                } else if (job.status == "queued" && job.error.isNotBlank()) {
                    _state.update { it.copy(message = "Gutenberg is unavailable; retrying shortly.") }
                }
            }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message, searching = false) }
        }
    }

    fun add(item: CatalogItemDto) = viewModelScope.launch {
        _state.update { it.copy(adding = it.adding + item.id) }
        try {
            val r = repo.addFromCatalog(item.id)
            _state.update { s ->
                s.copy(
                    books = listOf(r.book) + s.books,
                    catalog = s.catalog.map { if (it.id == item.id) it.copy(inLibrary = true) else it },
                    message = "Adding “${item.title}” to your library…",
                )
            }
            startPolling()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(adding = it.adding - item.id) }
        }
    }

    /** Called when returning from the create screen, so the new book shows up and is followed. */
    fun followNewBook() = refresh()

    fun dismissError() = _state.update { it.copy(error = null) }
    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun coverUrl(book: BookDto): String? = repo.coverUrl(book.id, book.hasCover, book.coverPath)
}
