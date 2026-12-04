package com.talegloss.app.ui.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.levelHint
import com.talegloss.app.ui.components.OutlinedDot
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.components.Chunky
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class Format(val key: String, @StringRes val label: Int, @StringRes val about: Int, @StringRes val go: Int)

private val FORMATS = listOf(
    Format("short_story", R.string.library_format_short_story, R.string.library_format_short_story_about, R.string.library_create_go_short_story),
    Format("collection", R.string.library_format_collection, R.string.library_format_collection_about, R.string.library_create_go_collection),
    Format("novella", R.string.library_format_novella, R.string.library_format_novella_about, R.string.library_create_go_novella),
    Format("novel", R.string.library_format_novel, R.string.library_format_novel_about, R.string.library_create_go_novel),
)
private val CHAPTER_RANGE = mapOf("collection" to 5..8, "novella" to 5..7, "novel" to 8..15)

/** Genre keys as the server knows them, with the label shown for each. */
private val GENRES = listOf(
    "adventure" to R.string.library_genre_adventure,
    "mystery" to R.string.library_genre_mystery,
    "romance" to R.string.library_genre_romance,
    "thriller" to R.string.library_genre_thriller,
    "fantasy" to R.string.library_genre_fantasy,
    "science fiction" to R.string.library_genre_science_fiction,
    "comedy" to R.string.library_genre_comedy,
    "everyday life" to R.string.library_genre_everyday_life,
    "travel" to R.string.library_genre_travel,
    "workplace" to R.string.library_genre_workplace,
    "historical fiction" to R.string.library_genre_historical_fiction,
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
            runCatching { account.profile.value ?: account.me() }.onSuccess { me ->
                val code = me.language
                val level = me.languages.firstOrNull { it.language == code }?.cefrLevel ?: "A1"
                _state.update { it.copy(language = code, level = level) }
            }
        }
    }

    fun edit(f: CreateState.() -> CreateState) = _state.update { it.f().copy(error = null) }

    /** The screen has moved on to the new book; don't send it there a second time. */
    fun opened() = _state.update { it.copy(createdId = null) }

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

/** One length to pick: a chunky key that turns the language's tint when chosen, like ChoiceChip. */
@Composable
private fun FormatOption(label: String, about: String, selected: Boolean, onClick: () -> Unit) {
    val candy = LocalCandy.current
    Chunky(
        face = if (selected) candy.accentTint else candy.card,
        edge = if (selected) candy.accent else candy.lineEdge,
        border = if (selected) candy.accent else candy.line,
        onClick = onClick,
        radius = 18.dp,
        contentAlignment = Alignment.TopStart,
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            this.selected = selected
            role = Role.RadioButton
        },
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (selected) candy.accentText else MaterialTheme.colorScheme.onSurface,
                )
                Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedDot(selected, Modifier.padding(start = 12.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CreateBookScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: CreateBookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.createdId) { s.createdId?.let { vm.opened(); onCreated(it) } }
    val look = Languages.look(s.language)

    Column(Modifier.fillMaxSize().imePadding().dismissKeyboardOnTap()) {
        BackHeader(stringResource(R.string.library_write_story), onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text(
                stringResource(R.string.library_create_intro, look.englishName),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionHeader(stringResource(R.string.library_create_level))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CEFR.forEach { l ->
                    ChoiceChip(selected = s.level == l, onClick = { vm.edit { copy(level = l) } }, label = { Text(stringResource(R.string.lang_level_chip, l, levelHint(l))) })
                }
            }

            SectionHeader(stringResource(R.string.library_create_length))
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FORMATS.forEach { f ->
                    FormatOption(stringResource(f.label), stringResource(f.about), selected = s.format == f.key) {
                        vm.edit {
                            val range = CHAPTER_RANGE[f.key]
                            copy(format = f.key, chapters = range?.let { chapters.coerceIn(it) } ?: 1)
                        }
                    }
                }
            }
            CHAPTER_RANGE[s.format]?.let { range ->
                Text(
                    stringResource(if (s.format == "collection") R.string.library_create_how_many_stories else R.string.library_create_how_many_chapters),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    range.forEach { n -> ChoiceChip(selected = s.chapters == n, onClick = { vm.edit { copy(chapters = n) } }, label = { Text("$n") }) }
                }
            }

            SectionHeader(stringResource(R.string.library_create_genre))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GENRES.forEach { (g, label) ->
                    ChoiceChip(selected = s.genre == g, onClick = { vm.edit { copy(genre = g) } }, label = { Text(stringResource(label)) })
                }
            }

            SectionHeader(stringResource(R.string.library_create_idea))
            OutlinedTextField(
                value = s.prompt,
                onValueChange = { v -> vm.edit { copy(prompt = v) } },
                placeholder = { Text(stringResource(R.string.library_create_idea_hint)) },
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().heightIn(min = 112.dp),
            )

            Row(Modifier.padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.library_create_illustrate), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.library_create_illustrate_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = s.illustrate, onCheckedChange = { v -> vm.edit { copy(illustrate = v) } })
            }
            Text(
                stringResource(if (s.format == "short_story") R.string.library_create_cost_short else R.string.library_create_cost_long),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 16.dp, bottom = 16.dp),
            )
            ErrorNote(s.error)
        }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Button(
                onClick = vm::create,
                enabled = !s.busy,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp).heightIn(min = 54.dp),
            ) {
                if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = androidx.compose.material3.LocalContentColor.current)
                else Text(stringResource(FORMATS.first { it.key == s.format }.go))
            }
        }
    }
}
