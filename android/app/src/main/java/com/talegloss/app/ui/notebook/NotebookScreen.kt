package com.talegloss.app.ui.notebook

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.EditNote
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.StickyNote2
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.EntrySummaryDto
import com.talegloss.app.data.api.TagCountDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Pill
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NotebookState(
    val entries: List<EntrySummaryDto> = emptyList(),
    val tags: List<TagCountDto> = emptyList(),
    val kind: String? = null,
    val tag: String? = null,
    val query: String = "",
    val loading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class NotebookViewModel @Inject constructor(
    private val repo: NotebookRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(NotebookState())
    val state: StateFlow<NotebookState> = _state
    private var search: Job? = null

    init {
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect {
                _state.update { s -> s.copy(tag = null) }
                refresh()
            }
        }
    }

    init {
        // An entry saved after its screen closed (a slow connection) still shows up here.
        viewModelScope.launch { repo.changes.collect { refresh() } }
    }

    fun refresh() = viewModelScope.launch {
        val s = _state.value
        try {
            val entries = repo.entries(s.kind, s.tag, s.query)
            val tags = runCatching { repo.tags() }.getOrDefault(s.tags)
            _state.update { it.copy(entries = entries, tags = tags, error = null) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        } finally {
            _state.update { it.copy(loading = false) }
        }
    }

    fun setKind(kind: String?) {
        _state.update { it.copy(kind = kind) }
        refresh()
    }

    fun setTag(tag: String?) {
        _state.update { it.copy(tag = if (it.tag == tag) null else tag) }
        refresh()
    }

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        search?.cancel()
        search = viewModelScope.launch { delay(300); refresh() }
    }
}

private val KINDS = listOf(
    null to R.string.notebook_filter_all,
    "journal" to R.string.notebook_filter_journal,
    "note" to R.string.notebook_filter_notes,
    "study" to R.string.notebook_filter_study,
)

/** The notebook: journal entries, notes and study sheets, sorted by kind and topic. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotebookScreen(onOpen: (String) -> Unit, onNew: (kind: String, handwrite: Boolean) -> Unit, vm: NotebookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val look = LocalLanguage.current
    var choosing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                ScreenHeader(
                    stringResource(R.string.tab_notebook),
                    subtitle = stringResource(R.string.notebook_subtitle, look.englishName),
                )
            }
            item {
                com.talegloss.app.ui.components.Button(
                    onClick = { choosing = true },
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 12.dp),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(stringResource(R.string.notebook_new_entry), modifier = Modifier.padding(start = 8.dp))
                }
            }
            item {
                // A scrolling row of chips: four segments squeezed "Study sheets" at 360dp.
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(KINDS, key = { it.first ?: "all" }) { (k, label) ->
                        ChoiceChip(selected = s.kind == k, onClick = { vm.setKind(k) }, label = { Text(stringResource(label), maxLines = 1) })
                    }
                }
            }
            item {
                TextField(
                    value = s.query,
                    onValueChange = vm::setQuery,
                    placeholder = { Text(stringResource(R.string.notebook_search), maxLines = 1) },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    singleLine = true,
                    shape = CircleShape,
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                )
            }
            if (s.tags.isNotEmpty()) {
                item {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(s.tags, key = { it.tag }) { t ->
                            ChoiceChip(
                                selected = s.tag == t.tag,
                                onClick = { vm.setTag(t.tag) },
                                label = { Text(stringResource(R.string.notebook_tag_count, t.tag, t.count), maxLines = 1) },
                            )
                        }
                    }
                }
            }
            item { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh() }) }
            when {
                s.loading && s.entries.isEmpty() -> item {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                        repeat(3) { SkeletonLines(3) }
                    }
                }
                s.entries.isEmpty() -> item {
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        val filtered = s.query.isNotBlank() || s.tag != null
                        EmptyState(
                            stringResource(if (filtered) R.string.notebook_no_match else R.string.notebook_empty),
                            stringResource(if (filtered) R.string.notebook_no_match_body else R.string.notebook_empty_body),
                            art = "mascot_write",
                        )
                    }
                }
                else -> items(s.entries, key = { it.id }) { e ->
                    EntryCard(e, onClick = { onOpen(e.id) }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
                }
            }
        }
    }

    if (choosing) {
        ModalBottomSheet(
            onDismissRequest = { choosing = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.notebook_new_entry), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                NewOption(
                    Icons.Outlined.Keyboard,
                    stringResource(R.string.notebook_new_journal_typed),
                    stringResource(R.string.notebook_new_journal_typed_body, look.englishName),
                ) { choosing = false; onNew("journal", false) }
                NewOption(
                    Icons.Outlined.Draw,
                    stringResource(R.string.notebook_new_journal_hand),
                    stringResource(R.string.notebook_new_journal_hand_body),
                ) { choosing = false; onNew("journal", true) }
                NewOption(
                    Icons.Outlined.StickyNote2,
                    stringResource(R.string.notebook_new_notes_typed),
                    stringResource(R.string.notebook_new_notes_typed_body),
                ) { choosing = false; onNew("note", false) }
                NewOption(
                    Icons.Outlined.EditNote,
                    stringResource(R.string.notebook_new_notes_hand),
                    stringResource(R.string.notebook_new_notes_hand_body),
                ) { choosing = false; onNew("note", true) }
            }
        }
    }
}

@Composable
private fun NewOption(icon: ImageVector, title: String, sub: String, onClick: () -> Unit) {
    val candy = LocalCandy.current
    Tile(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(candy.accentTint),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = candy.accentText)
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EntryCard(e: EntrySummaryDto, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    Tile(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val kind = stringResource(kindLabel(e.kind))
                val date = friendlyDate(e.updatedAt, stringResource(R.string.notebook_today), stringResource(R.string.notebook_yesterday))
                Text(
                    if (date.isEmpty()) kind else stringResource(R.string.notebook_kind_date, kind, date),
                    style = MaterialTheme.typography.labelMedium,
                    color = LocalCandy.current.accentText,
                    modifier = Modifier.weight(1f),
                )
                if (e.handwritten) {
                    Icon(
                        Icons.Outlined.Draw,
                        contentDescription = stringResource(R.string.notebook_handwritten),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
            Text(e.title.ifBlank { stringResource(R.string.notebook_untitled) }, style = TaleType.bookTitleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (e.excerpt.isNotBlank()) {
                Text(e.excerpt, style = MaterialTheme.typography.bodyMedium.copy(localeList = look.locale), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (e.tags.isNotEmpty() || e.checked) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
                    if (e.checked) Pill(stringResource(R.string.notebook_checked), strong = true)
                    e.tags.take(3).forEach { Pill(it) }
                }
            }
        }
    }
}

/** The label for an entry kind: journal, notes or study sheet. */
internal fun kindLabel(kind: String): Int = when (kind) {
    "note" -> R.string.notebook_kind_notes
    "study" -> R.string.notebook_kind_study
    else -> R.string.notebook_kind_journal
}

internal fun friendlyDate(iso: String, today: String, yesterday: String): String = runCatching {
    // Times come with an offset from Postgres; a bare time (SQLite in development) is UTC.
    val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }
        .getOrElse { java.time.LocalDateTime.parse(iso).toInstant(java.time.ZoneOffset.UTC) }
    val d = instant.atZone(java.time.ZoneId.systemDefault())
    val now = java.time.LocalDate.now()
    when (d.toLocalDate()) {
        now -> today
        now.minusDays(1) -> yesterday
        else -> d.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }
}.getOrDefault("")
