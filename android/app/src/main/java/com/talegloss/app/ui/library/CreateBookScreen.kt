package com.talegloss.app.ui.library

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.SavedStateHandle
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.GenerateRequestDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.Dock
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.PickOne
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.dismissKeyboardOnTap
import com.talegloss.app.ui.components.levelHint
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.theme.LocalCandy
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private data class Format(val key: String, @StringRes val label: Int, @StringRes val about: Int, @StringRes val go: Int)

private val FORMATS = listOf(
    Format("short_story", R.string.library_format_short_story, R.string.create_short_story_about, R.string.library_create_go_short_story),
    Format("collection", R.string.library_format_collection, R.string.create_collection_about, R.string.library_create_go_collection),
    Format("novella", R.string.library_format_novella, R.string.create_novella_about, R.string.library_create_go_novella),
    Format("novel", R.string.library_format_novel, R.string.create_novel_about, R.string.library_create_go_novel),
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
    /** The title of the book this one continues, if it does. */
    val sequelTitle: String? = null,
    val busy: Boolean = false,
    val createdId: String? = null,
    val error: String? = null,
)

@HiltViewModel
class CreateBookViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val books: BooksRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val sequelOf: String? = savedState.get<String>("sequelOf")?.ifBlank { null }
    private val _state = MutableStateFlow(CreateState(sequelTitle = savedState.get<String>("title")?.takeIf { sequelOf != null }))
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
                        sequelOf = sequelOf,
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

/** One length to pick. */
@Composable
private fun FormatCard(label: String, about: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Tile(onClick = onClick, selected = selected, modifier = modifier) {
        Column(Modifier.fillMaxHeight().heightIn(min = 90.dp).padding(13.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(about, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun CreateBookScreen(onBack: () -> Unit, onCreated: (String) -> Unit, vm: CreateBookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(s.createdId) { s.createdId?.let { vm.opened(); onCreated(it) } }
    val side = PaddingValues(horizontal = 20.dp)
    fun pick(f: Format) = vm.edit { copy(format = f.key, chapters = CHAPTER_RANGE[f.key]?.let { chapters.coerceIn(it) } ?: 1) }

    Column(Modifier.fillMaxSize().imePadding().dismissKeyboardOnTap()) {
        BackHeader(stringResource(if (s.sequelTitle == null) R.string.library_write_story else R.string.create_sequel), onBack)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            Column(Modifier.padding(side)) {
                s.sequelTitle?.let {
                    Text(
                        stringResource(R.string.create_sequel_of, it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }
                Text(
                    stringResource(if (s.sequelTitle == null) R.string.create_about else R.string.create_sequel_about),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.semantics { heading() },
                )
                val (prompt, setPrompt) = rememberFieldText(s.prompt) { v -> vm.edit { copy(prompt = v) } }
                OutlinedTextField(
                    value = prompt,
                    onValueChange = setPrompt,
                    placeholder = { Text(stringResource(R.string.create_about_hint)) },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 104.dp),
                )
                SectionHeader(stringResource(R.string.library_create_genre))
            }
            LazyRow(contentPadding = side, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(GENRES) { (g, label) -> ChoiceChip(selected = s.genre == g, onClick = { vm.edit { copy(genre = g) } }, label = { Text(stringResource(label)) }) }
            }
            Column(Modifier.padding(side)) {
                SectionHeader(stringResource(R.string.library_create_length))
                val card: @Composable (Format, Modifier) -> Unit = { f, m ->
                    FormatCard(stringResource(f.label), stringResource(f.about), s.format == f.key, { pick(f) }, m)
                }
                val lengths = FORMATS.filter { it.key != "collection" }
                // A third of the width is too narrow for large text, so the cards stack.
                if (LocalDensity.current.fontScale > 1.3f) {
                    Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        lengths.forEach { card(it, Modifier.fillMaxWidth()) }
                    }
                } else {
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        lengths.forEach { card(it, Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
                val collection = FORMATS.first { it.key == "collection" }
                val picked = s.format == "collection"
                TextButton(onClick = { pick(if (picked) FORMATS.first() else collection) }, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 0.dp)) {
                    if (picked) Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.create_chosen), tint = LocalCandy.current.accentText, modifier = Modifier.padding(end = 6.dp).size(20.dp))
                    Text(stringResource(if (picked) R.string.create_collection_on else R.string.create_collection), color = LocalCandy.current.accentText)
                }
                CHAPTER_RANGE[s.format]?.let { range ->
                    val label = stringResource(if (picked) R.string.create_stories else R.string.create_chapters)
                    ListRow(label, end = { PickOne("${s.chapters}", range.map { it to "$it" }, { n -> vm.edit { copy(chapters = n) } }, description = "$label: ${s.chapters}") })
                }
                val level = stringResource(R.string.library_create_level)
                ListRow(
                    level,
                    sub = levelHint(s.level),
                    end = { PickOne(s.level, CEFR.map { it to "$it, ${levelHint(it).replaceFirstChar { c -> c.lowercase() }}" }, { l -> vm.edit { copy(level = l) } }, description = "$level: ${s.level}") },
                )
                SettingSwitch(stringResource(R.string.create_pictures), s.illustrate, { v -> vm.edit { copy(illustrate = v) } }, sub = stringResource(R.string.create_pictures_hint))
            }
        }
        Dock(Modifier.navigationBarsPadding(), line = true) {
            ErrorNote(s.error, Modifier.padding(bottom = 10.dp))
            Text(
                stringResource(if (s.format == "short_story") R.string.library_create_cost_short else R.string.library_create_cost_long),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            Button(onClick = vm::create, enabled = !s.busy, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                if (s.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else Text(stringResource(FORMATS.first { it.key == s.format }.go))
            }
        }
    }
}
