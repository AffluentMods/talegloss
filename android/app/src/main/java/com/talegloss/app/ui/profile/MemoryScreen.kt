package com.talegloss.app.ui.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.MemoryDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Fix
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.markInline
import com.talegloss.app.ui.learn.UndoBar
import com.talegloss.app.ui.learn.UndoWindow
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MemoryState(
    /** The language everything below belongs to. */
    val language: String? = null,
    /** Null until loaded, so a list that failed to load is never taken for an empty one. */
    val items: List<MemoryDto>? = null,
    val loading: Boolean = true,
    val error: String? = null,
    /** Something just forgotten, which can still be brought back. */
    val removed: MemoryDto? = null,
)

@HiltViewModel
class MemoryViewModel @Inject constructor(
    private val repo: NotebookRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(MemoryState())
    val state: StateFlow<MemoryState> = _state
    val me: StateFlow<MeDto?> = account.profile
    private val undoWindow = UndoWindow(viewModelScope)
    private var loading: Job? = null

    init {
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                undoWindow.settle()
                _state.value = MemoryState(language = code)
                load()
            }
        }
        if (account.profile.value == null) load()
    }

    fun load() {
        loading?.cancel()
        _state.update { it.copy(loading = true, error = null) }
        loading = viewModelScope.launch {
            try {
                val language = _state.value.language
                if (language == null) {
                    account.me() // sets the language, which comes back here
                    return@launch
                }
                val items = repo.memories(language).filterNot { undoWindow.hides(it.id) }
                _state.update { it.copy(items = items) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
            _state.update { it.copy(loading = false) }
        }
    }

    fun forget(item: MemoryDto) {
        val language = _state.value.language
        val index = _state.value.items?.indexOf(item) ?: return
        if (index < 0) return
        undoWindow.remove(
            item.id,
            restore = {
                _state.update { s ->
                    if (s.language != language || s.items == null || item in s.items) s
                    else s.copy(items = s.items.toMutableList().apply { add(index.coerceAtMost(size), item) })
                }
            },
            onSettled = { _state.update { if (it.removed == item) it.copy(removed = null) else it } },
            onFailed = { why -> _state.update { it.copy(error = why) } },
        ) { repo.forget(item.id) }
        _state.update { it.copy(items = it.items?.minus(item), removed = item) }
    }

    fun undo() {
        undoWindow.undo()
        _state.update { it.copy(removed = null) }
    }

    fun forgetAll() {
        val language = _state.value.language ?: return
        change {
            repo.forgetAll(language)
            _state.update { if (it.language == language) it.copy(items = emptyList()) else it }
        }
    }

    fun setRemember(on: Boolean) = change { account.setMemorySettings(remember = on) }

    fun setAutoCards(on: Boolean) = change { account.setMemorySettings(autoCards = on) }

    private fun change(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _state.update { it.copy(error = null) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    override fun onCleared() = undoWindow.settle()
}

private val GROUPS = listOf(
    setOf("fact", "interest") to R.string.profile_memory_about_you,
    setOf("mistake") to R.string.profile_memory_mistakes,
    setOf("word", "grammar") to R.string.profile_memory_words_grammar,
)

/** A remembered mistake is stored as "wrong → right"; null when it is written some other way. */
internal fun mistakeParts(text: String): Fix? {
    val parts = text.split("→", "->").map { it.trim() }
    return if (parts.size == 2 && parts.all { it.isNotEmpty() }) Fix(parts[0], parts[1]) else null
}

/** Everything TaleGloss remembers about the learner in the current language, and the switches for it. */
@Composable
fun MemoryScreen(onBack: () -> Unit, vm: MemoryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    var confirm by rememberSaveable { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            BackHeader(stringResource(R.string.profile_memory_title), onBack)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 32.dp)) {
                item(key = "intro") {
                    Text(stringResource(R.string.profile_memory_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                item(key = "error") { ErrorNote(s.error, Modifier.padding(top = 10.dp), onRetry = if (s.items == null) vm::load else null) }
                val all = s.items
                when {
                    all == null -> if (s.loading) item(key = "loading") { SkeletonLines(4, Modifier.padding(vertical = 20.dp)) }
                    all.isEmpty() -> item(key = "empty") {
                        EmptyState(
                            stringResource(R.string.profile_memory_empty_title, look.englishName),
                            stringResource(R.string.profile_memory_empty_body),
                            art = "mascot_think",
                        )
                    }
                    else -> GROUPS.forEach { (kinds, title) ->
                        val group = all.filter { it.kind in kinds }
                        if (group.isEmpty()) return@forEach
                        item(key = "group-$title") { SectionHeader(stringResource(title)) }
                        itemsIndexed(group, key = { _, m -> m.id }) { i, m -> MemoryRow(m, divider = i < group.lastIndex) { vm.forget(m) } }
                    }
                }
                item(key = "switches") {
                    Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
                        Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
                            SettingSwitch(stringResource(R.string.profile_memory_remember_short), me?.remember ?: true, vm::setRemember)
                            SettingSwitch(stringResource(R.string.profile_memory_cards_short), me?.autoCards ?: true, vm::setAutoCards)
                        }
                    }
                }
                if (!all.isNullOrEmpty()) {
                    item(key = "all") {
                        Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                            TextButton(onClick = { confirm = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(stringResource(R.string.profile_memory_forget_all, look.englishName.substringBefore(" (")), color = candy.onWrongTint, textAlign = TextAlign.Center)
                            }
                        }
                    }
                }
            }
        }
        UndoBar(s.removed, s.removed?.let { stringResource(R.string.profile_memory_forgot, it.text) }.orEmpty(), vm::undo, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.profile_memory_forget_title, look.englishName)) },
            text = { Text(stringResource(R.string.profile_memory_forget_body, look.englishName)) },
            confirmButton = { TextButton(onClick = { confirm = false; vm.forgetAll() }) { Text(stringResource(R.string.profile_memory_forget_confirm), color = candy.onWrongTint) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.profile_keep_it), color = candy.accentText) } },
        )
    }
}

@Composable
private fun MemoryRow(m: MemoryDto, divider: Boolean, onForget: () -> Unit) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val fix = if (m.kind == "mistake") mistakeParts(m.text) else null
                val study = TaleType.study.copy(localeList = look.locale)
                when {
                    fix != null -> Text(markInline(fix.wrong, listOf(fix), SpanStyle(color = candy.onCorrectTint), wrong = SpanStyle(color = candy.onWrongTint)), style = study)
                    m.kind == "word" || m.kind == "mistake" -> Text(m.text, style = study)
                    else -> Text(m.text, style = MaterialTheme.typography.titleSmall.copy(localeList = look.locale))
                }
                if (m.detail.isNotBlank()) Text(m.detail, style = MaterialTheme.typography.bodySmall, color = soft)
                if (m.kind == "mistake" && m.times > 1) Text(pluralStringResource(R.plurals.profile_memory_times, m.times, m.times), style = MaterialTheme.typography.bodySmall, color = soft)
            }
            val label = stringResource(R.string.profile_memory_forget_item, m.text)
            TextButton(onClick = onForget, modifier = Modifier.semantics { contentDescription = label }) { Text(stringResource(R.string.profile_memory_forget), color = soft) }
        }
        if (divider) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    }
}
