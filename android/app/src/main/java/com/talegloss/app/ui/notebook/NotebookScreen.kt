package com.talegloss.app.ui.notebook

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Draw
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookDraft
import com.talegloss.app.data.NotebookDrafts
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.EntrySummaryDto
import com.talegloss.app.data.api.TagCountDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Fix
import com.talegloss.app.ui.components.OutlinedButton
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.markInline
import com.talegloss.app.ui.components.rememberFieldText
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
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
    /** The language everything below belongs to. */
    val language: String? = null,
    /** Null until loaded, so a list that failed to load is never taken for an empty notebook. */
    val entries: List<EntrySummaryDto>? = null,
    val tags: List<TagCountDto> = emptyList(),
    /** Writing in this language that is only on this phone. */
    val drafts: List<NotebookDraft> = emptyList(),
    /** The drafts being sent to the server right now, by key. */
    val saving: Set<String> = emptySet(),
    val kind: String? = null,
    val tag: String? = null,
    val query: String = "",
    val loading: Boolean = true,
    val error: String? = null,
) {
    /** New entries the server doesn't have yet that fit what is being looked for. */
    val unsent: List<NotebookDraft> get() = drafts.filter {
        it.entryId == null && tag == null && (kind == null || it.kind == kind) &&
            (query.isBlank() || it.title.contains(query.trim(), true) || it.body.contains(query.trim(), true))
    }

    /** Entries with changes that are only on this phone. */
    val changed: Set<String> get() = drafts.mapNotNull { it.entryId }.toSet()
}

@HiltViewModel
class NotebookViewModel @Inject constructor(
    private val repo: NotebookRepository,
    private val drafts: NotebookDrafts,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(NotebookState())
    val state: StateFlow<NotebookState> = _state
    private var search: Job? = null
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                // Nothing of the old language stays, not even an answer still on its way.
                _state.update { NotebookState(language = code, kind = it.kind, query = it.query, saving = it.saving) }
                refresh()
                showDrafts()
            }
        }
        // An entry saved after its screen closed (a slow connection) still shows up here.
        viewModelScope.launch { repo.changes.collect { refresh() } }
        viewModelScope.launch { drafts.changes.collect { showDrafts() } }
        viewModelScope.launch { drafts.saving.collect { keys -> _state.update { it.copy(saving = keys) } } }
    }

    private suspend fun showDrafts() {
        val language = _state.value.language
        // One without a language was started before it was known, so it goes with this one.
        val all = drafts.all(account.profile.value?.username).filter { language == null || it.language == null || it.language == language }
        _state.update { if (it.language == language) it.copy(drafts = all) else it }
    }

    fun refresh() {
        loading?.cancel()
        loading = viewModelScope.launch {
            val s = _state.value
            try {
                val language = s.language
                if (language == null) {
                    // Knowing the learner sets the language, which comes back here.
                    if (account.profile.value == null) account.me()
                    return@launch
                }
                _state.update { it.copy(loading = true) }
                val entries = repo.entries(language, s.kind, s.tag, s.query)
                _state.update { it.copy(entries = entries, error = null) }
                val tags = repo.tags(language)
                _state.update { it.copy(tags = tags) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    fun setKind(kind: String?) {
        _state.update { it.copy(kind = kind, entries = null) }
        refresh()
    }

    fun setTag(tag: String?) {
        _state.update { it.copy(tag = if (it.tag == tag) null else tag) }
        refresh()
    }

    fun clearSearch() {
        search?.cancel()
        _state.update { it.copy(query = "", tag = null) }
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
    var choosing by rememberSaveable { mutableStateOf(false) }
    var searching by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.refresh() }
    BackHandler(enabled = searching) { searching = false; vm.clearSearch() }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 96.dp)) {
            item(key = "header") {
                ScreenHeader(stringResource(R.string.tab_notebook), trailing = {
                    IconButton(onClick = {
                        searching = !searching
                        if (!searching) vm.clearSearch()
                    }) {
                        if (searching) Icon(Icons.Filled.Close, stringResource(R.string.notebook_close_search)) else Icon(Icons.Filled.Search, stringResource(R.string.notebook_search))
                    }
                })
            }
            if (searching) item(key = "search") { SearchField(s, vm) }
            item(key = "kinds") {
                // A scrolling row of chips: four segments squeezed "Study sheets" at 360dp.
                LazyRow(contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(KINDS, key = { it.first ?: "all" }) { (k, label) ->
                        ChoiceChip(selected = s.kind == k, onClick = { vm.setKind(k) }, label = { Text(stringResource(label), maxLines = 1) })
                    }
                }
            }
            item(key = "error") { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh() }) }
            val entries = s.entries
            items(s.unsent, key = { "draft-" + it.key }) { d ->
                DraftCard(d, saving = d.key in s.saving, onClick = { onOpen(EntryViewModel.DRAFT_ROUTE + d.key) }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 5.dp))
            }
            when {
                entries == null -> if (s.loading) item(key = "loading") {
                    Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp)) { repeat(3) { SkeletonLines(3) } }
                }
                entries.isEmpty() -> if (s.unsent.isEmpty() && s.error == null) item(key = "empty") {
                    Box(Modifier.padding(horizontal = 20.dp)) {
                        val filtered = s.query.isNotBlank() || s.tag != null || s.kind != null
                        EmptyState(
                            stringResource(if (filtered) R.string.notebook_no_match else R.string.notebook_empty),
                            stringResource(if (filtered) R.string.notebook_no_match_body else R.string.notebook_empty_body),
                            art = "mascot_write",
                        )
                    }
                }
                else -> items(entries, key = { it.id }) { e -> EntryCard(e, unsaved = e.id in s.changed, onClick = { onOpen(e.id) }, modifier = Modifier.padding(horizontal = 20.dp, vertical = 5.dp)) }
            }
        }
        Button(onClick = { choosing = true }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).heightIn(min = 54.dp)) {
            Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(20.dp))
            Text(stringResource(R.string.notebook_write), modifier = Modifier.padding(start = 8.dp))
        }
    }

    if (choosing) {
        ModalBottomSheet(onDismissRequest = { choosing = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.notebook_what), style = MaterialTheme.typography.titleLarge)
                val open: (String, Boolean) -> Unit = { kind, hand -> choosing = false; onNew(kind, hand) }
                NewOption("mascot_write", stringResource(R.string.notebook_kind_journal), stringResource(R.string.notebook_journal_about), main = true) { open("journal", it) }
                NewOption("mascot_think", stringResource(R.string.notebook_kind_notes), stringResource(R.string.notebook_notes_about), main = false) { open("note", it) }
            }
        }
    }
}

/** Words to look for, and the topics entries have been filed under. */
@Composable
private fun SearchField(s: NotebookState, vm: NotebookViewModel) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val (query, setQuery) = rememberFieldText(s.query, vm::setQuery)
    Column(Modifier.padding(bottom = 8.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = setQuery,
            placeholder = { Text(stringResource(R.string.notebook_search), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).focusRequester(focus),
        )
        if (s.tags.isNotEmpty()) {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(s.tags, key = { it.tag }) { t ->
                    ChoiceChip(selected = s.tag == t.tag, onClick = { vm.setTag(t.tag) }, label = { Text(stringResource(R.string.notebook_tag_count, t.tag, t.count), maxLines = 1) })
                }
            }
        }
    }
}

@Composable
private fun NewOption(art: String, title: String, sub: String, main: Boolean, onPick: (byHand: Boolean) -> Unit) {
    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Art(art, Modifier.size(70.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                val wide = Modifier.weight(1f).heightIn(min = 50.dp)
                val typed: @Composable RowScope.() -> Unit = {
                    Icon(Icons.Outlined.Keyboard, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.talk_type), modifier = Modifier.padding(start = 8.dp))
                }
                if (main) Button(onClick = { onPick(false) }, modifier = wide, content = typed) else OutlinedButton(onClick = { onPick(false) }, modifier = wide, content = typed)
                OutlinedButton(onClick = { onPick(true) }, modifier = wide) {
                    Icon(Icons.Outlined.Edit, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.notebook_by_hand), modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** Writing that is only on this phone so far. While it is being sent it can't be opened a second time. */
@Composable
private fun DraftCard(d: NotebookDraft, saving: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Tile(onClick = onClick.takeUnless { saving }, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                stringResource(R.string.notebook_kind_date, stringResource(kindLabel(d.kind)), stringResource(if (saving) R.string.notebook_saving_now else R.string.notebook_not_saved)),
                style = MaterialTheme.typography.labelMedium,
                color = LocalCandy.current.accentText,
            )
            Text(d.title.ifBlank { stringResource(R.string.notebook_untitled) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (d.body.isNotBlank()) {
                Text(
                    d.body,
                    style = TaleType.study.copy(fontSize = 17.sp, lineHeight = 26.sp, localeList = LocalLanguage.current.locale),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun EntryCard(e: EntrySummaryDto, unsaved: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Tile(onClick = onClick, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val kind = stringResource(kindLabel(e.kind))
            val date = friendlyDate(e.updatedAt, stringResource(R.string.notebook_today), stringResource(R.string.notebook_yesterday))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (date.isEmpty()) kind else stringResource(R.string.notebook_kind_date, kind, date),
                    style = MaterialTheme.typography.labelMedium,
                    color = candy.accentText,
                    modifier = Modifier.weight(1f),
                )
                if (e.handwritten) Icon(Icons.Outlined.Draw, contentDescription = stringResource(R.string.notebook_handwritten), tint = soft, modifier = Modifier.size(18.dp))
            }
            Text(e.title.ifBlank { stringResource(R.string.notebook_untitled) }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (e.excerpt.isNotBlank()) {
                if (e.kind == "journal") {
                    Text(
                        teacherMarks(e.excerpt, e.corrections),
                        style = TaleType.study.copy(fontSize = 17.sp, lineHeight = 26.sp, localeList = look.locale),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                } else {
                    Text(e.excerpt, style = MaterialTheme.typography.bodyMedium.copy(localeList = look.locale), color = soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            val facts = listOfNotNull(
                stringResource(R.string.notebook_changes_not_saved).takeIf { unsaved },
                pluralStringResource(R.plurals.notebook_corrections, e.correctionCount, e.correctionCount).takeIf { e.correctionCount > 0 },
                stringResource(R.string.notebook_no_mistakes_short).takeIf { e.checked && e.correctionCount == 0 },
                pluralStringResource(R.plurals.notebook_new_cards, e.cardCount, e.cardCount).takeIf { e.cardCount > 0 },
            )
            if (facts.isNotEmpty()) Text(facts.joinToString(", "), style = MaterialTheme.typography.bodySmall, color = soft, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** Text with its corrections written in: the slip struck out in red, the right form in green. */
@Composable
internal fun teacherMarks(text: String, corrections: List<CorrectionDto>): AnnotatedString {
    val candy = LocalCandy.current
    return remember(text, corrections, candy) {
        markInline(text, corrections.map { Fix(it.original, it.corrected) }, SpanStyle(color = candy.onCorrectTint), wrong = SpanStyle(color = candy.onWrongTint))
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
        .getOrElse { LocalDateTime.parse(iso).toInstant(ZoneOffset.UTC) }
    val d = instant.atZone(ZoneId.systemDefault())
    val now = LocalDate.now()
    when (d.toLocalDate()) {
        now -> today
        now.minusDays(1) -> yesterday
        else -> d.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()))
    }
}.getOrDefault("")
