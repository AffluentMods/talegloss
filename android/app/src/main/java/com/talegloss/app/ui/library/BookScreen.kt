package com.talegloss.app.ui.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.ui.BookRoute
import com.talegloss.app.ui.components.SectionLabel
import com.talegloss.app.ui.components.Tags
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class BookState(val book: BookDetailDto? = null, val error: String? = null, val deleted: Boolean = false)

@HiltViewModel
class BookViewModel @Inject constructor(savedState: SavedStateHandle, private val repo: BooksRepository) : ViewModel() {
    val id = savedState.toRoute<BookRoute>().id
    private val _state = MutableStateFlow(BookState())
    val state: StateFlow<BookState> = _state

    private var poller: kotlinx.coroutines.Job? = null

    fun load() = viewModelScope.launch {
        try {
            val b = repo.book(id)
            _state.update { it.copy(book = b, error = null) }
            if (b.generation.active) follow()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    /** Refreshes while the book is being written, so new chapters appear as they finish. */
    private fun follow() {
        if (poller?.isActive == true) return
        poller = viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(4000)
                val b = runCatching { repo.book(id) }.getOrNull() ?: continue
                _state.update { it.copy(book = b) }
                if (!b.generation.active) break
            }
        }
    }

    fun resume() = viewModelScope.launch {
        try {
            repo.resume(id)
            load()
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun delete() = viewModelScope.launch {
        try {
            repo.delete(id)
            _state.update { it.copy(deleted = true) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
    }

    fun coverUrl(): String? = _state.value.book?.takeIf { it.hasCover }?.let { repo.fileUrl(id, "cover.webp") }
}

@Composable
fun BookScreen(onBack: () -> Unit, onRead: (String, Int) -> Unit, vm: BookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.load() }
    androidx.compose.runtime.LaunchedEffect(s.deleted) { if (s.deleted) onBack() }

    val b = s.book
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(4.dp)) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                Column(Modifier.weight(1f)) {}
                if (b != null) IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete book") }
            }
            if (b == null) {
                if (s.error != null) Text(s.error!!, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp))
                else LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
        if (b != null) {
            item {
                Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    BookCover(b.title, b.author, vm.coverUrl(), Modifier.width(120.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(b.title, style = MaterialTheme.typography.titleLarge)
                        if (b.author.isNotBlank()) Text(b.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Tags(
                            listOfNotNull(
                                b.level.takeIf { it.isNotBlank() }?.let { "Level $it (estimated)" },
                                b.language,
                                "${b.wordCount / 1000}k words".takeIf { b.wordCount >= 1000 } ?: "${b.wordCount} words",
                            ),
                        )
                    }
                }
            }
            item {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    b.generation.describe()?.let { status ->
                        if (b.generation.active) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(
                            status,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (b.generation.stage == "stopped") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (b.generation.stage == "stopped") {
                            androidx.compose.material3.OutlinedButton(onClick = vm::resume) { Text("Resume writing") }
                        }
                    }
                    s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    val p = b.progress
                    Button(onClick = { onRead(b.id, p?.chapterIndex ?: 0) }, enabled = b.chapters.isNotEmpty(), modifier = Modifier.fillMaxWidth()) {
                        Text(if (p == null) "Start reading" else "Continue · chapter ${p.chapterIndex + 1}")
                    }
                    if (p != null) LinearProgressIndicator(progress = { p.percent }, modifier = Modifier.fillMaxWidth())
                    if (b.description.isNotBlank()) Text(b.description, style = MaterialTheme.typography.bodyMedium)
                    if (b.license.isNotBlank()) {
                        Text(
                            "${b.license}${if (b.sourceUrl.isNotBlank()) " · ${b.sourceUrl}" else ""}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (b.bookmarks.isNotEmpty()) {
                        SectionLabel("Bookmarks")
                        b.bookmarks.forEach { m ->
                            Text(
                                "Ch. ${m.chapterIndex + 1} · ${m.excerpt}",
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                modifier = Modifier.fillMaxWidth().clickable { onRead(b.id, m.chapterIndex) }.padding(vertical = 6.dp),
                            )
                        }
                    }
                    SectionLabel("Chapters")
                }
            }
            items(b.chapters, key = { it.index }) { ch ->
                Column(Modifier.fillMaxWidth().clickable { onRead(b.id, ch.index) }.padding(horizontal = 20.dp, vertical = 12.dp)) {
                    Text("${ch.index + 1}. ${ch.title}", style = MaterialTheme.typography.bodyLarge)
                    Text("${ch.wordCount} words", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                HorizontalDivider(Modifier.padding(horizontal = 20.dp))
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this book?") },
            text = { Text("The book, its progress and bookmarks are removed from your server. Saved words stay.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
