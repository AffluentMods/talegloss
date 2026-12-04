package com.talegloss.app.ui.library

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.NarratorDto
import com.talegloss.app.ui.BookRoute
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
)

@HiltViewModel
class BookViewModel @Inject constructor(savedState: SavedStateHandle, private val repo: BooksRepository) : ViewModel() {
    val id = savedState.toRoute<BookRoute>().id
    private val _state = MutableStateFlow(BookState())
    val state: StateFlow<BookState> = _state

    private var poller: Job? = null

    fun load() = viewModelScope.launch {
        try {
            val b = repo.book(id)
            _state.update { it.copy(book = b, error = null) }
            if (b.generation.active || b.narration.status in setOf("queued", "narrating")) follow()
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
                if (!b.generation.active && b.narration.status !in setOf("queued", "narrating")) break
            }
        }
    }

    fun narrate(narrator: String, mode: String) = act { repo.narrate(id, narrator, mode); load() }

    fun resume() = act { repo.resume(id); load() }

    fun delete() = act { repo.delete(id); _state.update { it.copy(deleted = true) } }

    private fun act(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun coverUrl(): String? = _state.value.book?.let { repo.coverUrl(id, it.hasCover, it.coverPath) }
}
