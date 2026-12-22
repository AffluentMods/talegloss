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
    val error: String? = null,
)

@HiltViewModel
class LibraryViewModel @Inject constructor(
    private val repo: BooksRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state
    private var poller: Job? = null
    private var searchJob: Job? = null

    init {
        // Follow the learner's language: the shelf and the catalog show that language.
        viewModelScope.launch {
            account.profile.filterNotNull().map { me -> me.language to me.languages.firstOrNull { it.language == me.language }?.cefrLevel }
                .distinctUntilChanged()
                .collect { (code, level) ->
                    _state.update {
                        if (it.language == code) it.copy(level = level)
                        else it.copy(language = code, level = level, catalog = emptyList(), catalogSize = -1)
                    }
                }
        }
    }

    fun refresh(pulled: Boolean = false) = viewModelScope.launch {
        if (pulled) _state.update { it.copy(refreshing = true) }
        try {
            val books = repo.books()
            _state.update { it.copy(books = books, error = null) }
            if (books.any { it.status == "processing" || it.generation.active }) startPolling()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(loading = false, refreshing = false) }
        }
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

    fun setLanguage(code: String) {
        _state.update { it.copy(language = code) }
        search()
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350)
            search()
        }
    }

    fun search() = viewModelScope.launch {
        _state.update { it.copy(searching = true) }
        try {
            val page = repo.discover(_state.value.language, _state.value.query)
            _state.update { it.copy(catalog = page.items, catalogTotal = page.total, catalogSize = page.catalogSize, error = null) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(searching = false) }
        }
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
                if (job.status == "queued" && job.error.isNotBlank()) {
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

    fun dismissMessage() = _state.update { it.copy(message = null) }

    fun coverUrl(book: BookDto): String? = repo.coverUrl(book.id, book.hasCover, book.coverPath)
}
