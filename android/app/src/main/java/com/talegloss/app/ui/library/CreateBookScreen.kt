package com.talegloss.app.ui.library

import com.talegloss.app.data.api.language
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.GenerateRequestDto
import com.talegloss.app.ui.components.SectionLabel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val FORMATS = listOf(
    "short_story" to "Short story",
    "collection" to "Story collection",
    "novella" to "Novella",
    "novel" to "Novel",
)
private val CHAPTER_RANGE = mapOf("collection" to 5..8, "novella" to 5..7, "novel" to 8..15)
private val GENRES = listOf(
    "adventure", "mystery", "romance", "thriller", "fantasy", "science fiction", "comedy",
    "everyday life", "travel", "workplace", "historical fiction",
)

data class CreateState(
    val language: String = "es-MX",
    val level: String = "A1",
    val format: String = "short_story",
    val genre: String = "adventure",
    val chapters: Int = 10,
    val prompt: String = "",
    val illustrate: Boolean = true,
    val busy: Boolean = false,
    val createdId: String? = null,
    val error: String? = null,
)

@HiltViewModel
class CreateBookViewModel @Inject constructor(
    private val books: BooksRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(CreateState())
    val state: StateFlow<CreateState> = _state

    init {
        viewModelScope.launch {
            runCatching { account.me() }.onSuccess { me ->
                val code = me.language
                val level = me.languages.firstOrNull { it.language == code }?.cefrLevel ?: "A1"
                _state.update { it.copy(language = code, level = level) }
            }
        }
    }

    fun edit(f: CreateState.() -> CreateState) = _state.update { it.f().copy(error = null) }

    fun create() {
        val s = _state.value
        if (s.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                val r = books.generate(
                    GenerateRequestDto(
                        language = s.language,
                        level = s.level,
                        genre = s.genre,
                        format = s.format,
                        chapters = CHAPTER_RANGE[s.format]?.let { s.chapters.coerceIn(it) },
                        prompt = s.prompt.trim(),
                        illustrate = s.illustrate,
                    ),
                )
                _state.update { it.copy(createdId = r.book.id) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateBookScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: CreateBookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.createdId) { s.createdId?.let(onCreated) }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Write a story for me", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionLabel("Language")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = s.language == "es-MX", onClick = { vm.edit { copy(language = "es-MX") } }, label = { Text("Español (México)") })
                FilterChip(selected = s.language == "de-DE", onClick = { vm.edit { copy(language = "de-DE") } }, label = { Text("Deutsch") })
            }
            SectionLabel("Level")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("A1", "A2", "B1", "B2", "C1").forEach { l ->
                    FilterChip(selected = s.level == l, onClick = { vm.edit { copy(level = l) } }, label = { Text(l) })
                }
            }
            SectionLabel("Format")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FORMATS.forEach { (k, label) ->
                    FilterChip(
                        selected = s.format == k,
                        onClick = {
                            vm.edit {
                                val range = CHAPTER_RANGE[k]
                                copy(format = k, chapters = range?.let { chapters.coerceIn(it) } ?: 1)
                            }
                        },
                        label = { Text(label) },
                    )
                }
            }
            CHAPTER_RANGE[s.format]?.let { range ->
                SectionLabel(if (s.format == "collection") "Stories" else "Chapters")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    range.forEach { n ->
                        FilterChip(selected = s.chapters == n, onClick = { vm.edit { copy(chapters = n) } }, label = { Text("$n") })
                    }
                }
            }
            SectionLabel("Genre")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                GENRES.forEach { g ->
                    FilterChip(selected = s.genre == g, onClick = { vm.edit { copy(genre = g) } }, label = { Text(g.replaceFirstChar { it.uppercase() }) })
                }
            }
            SectionLabel("What should it be about?")
            OutlinedTextField(
                value = s.prompt,
                onValueChange = { v -> vm.edit { copy(prompt = v) } },
                placeholder = { Text("A street-food vendor in Mexico City finds a mysterious letter… (optional)") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Illustrations", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Drawn on your PC's image generator when it's on.",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = s.illustrate, onCheckedChange = { v -> vm.edit { copy(illustrate = v) } })
            }
            Text(
                when (s.format) {
                    "short_story" -> "Usually ready in a minute or two. Costs a few cents."
                    else -> "The first chapter is ready in a couple of minutes; the rest follow in the background. " +
                        "A full novel costs roughly \$1–2 of your Claude budget."
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        Button(
            onClick = vm::create,
            enabled = !s.busy,
            modifier = Modifier.fillMaxWidth().padding(20.dp).height(52.dp),
        ) {
            if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text("Write it")
        }
    }
}
