package com.talegloss.app.ui.profile

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.NotebookRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.MemoryDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalLanguage
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MemoryState(
    val items: List<MemoryDto> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class MemoryViewModel @Inject constructor(
    private val repo: NotebookRepository,
    private val account: AccountRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(MemoryState())
    val state: StateFlow<MemoryState> = _state
    val me: StateFlow<MeDto?> = account.profile

    fun load() = run { _state.update { it.copy(items = repo.memories()) } }

    fun forget(item: MemoryDto) {
        _state.update { s -> s.copy(items = s.items - item) }
        run { repo.forget(item.id) }
    }

    fun forgetAll() = run { repo.forgetAll(); _state.update { it.copy(items = emptyList()) } }

    fun setRemember(on: Boolean) = run { account.setMemorySettings(remember = on) }

    fun setAutoCards(on: Boolean) = run { account.setMemorySettings(autoCards = on) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                _state.update { it.copy(error = null) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }
}

private val GROUPS = listOf(
    setOf("fact", "interest") to "About you",
    setOf("mistake") to "Mistakes you're working on",
    setOf("word") to "Words you've met",
    setOf("grammar") to "Grammar you've studied",
)

/** Everything TaleGloss remembers about the learner in the current language, and the switches for it. */
@Composable
fun MemoryScreen(onBack: () -> Unit, vm: MemoryViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val me by vm.me.collectAsStateWithLifecycle()
    val look = LocalLanguage.current
    var confirm by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }

    Column(Modifier.fillMaxSize()) {
        BackHeader("What TaleGloss remembers", onBack)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
            item {
                Text(
                    "Your tutor uses this to talk about your life, reuse words you're learning and help you past old mistakes. It comes from your conversations and your notebook.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
            }
            item {
                Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp)) {
                    Column {
                        SwitchRow("Remember things from conversations and the notebook", me?.remember ?: true, vm::setRemember)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        SwitchRow("Turn corrections and new words into flashcards automatically", me?.autoCards ?: true, vm::setAutoCards)
                    }
                }
            }
            item { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp)) }
            when {
                s.loading -> item { SkeletonLines(4, Modifier.padding(20.dp)) }
                s.items.isEmpty() -> item {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        EmptyState(
                            "Nothing yet in ${look.englishName}",
                            "Talk with the tutor or check a journal entry, and what TaleGloss learns about you shows up here.",
                            art = "mascot_think",
                        )
                    }
                }
                else -> {
                    GROUPS.forEach { (kinds, title) ->
                        val group = s.items.filter { it.kind in kinds }
                        if (group.isEmpty()) return@forEach
                        item { SectionHeader(title, Modifier.padding(horizontal = 20.dp)) }
                        items(group, key = { it.id }) { m ->
                            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(m.text, style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale))
                                    val sub = listOfNotNull(
                                        m.detail.takeIf { it.isNotBlank() },
                                        "${m.times} times".takeIf { m.times > 1 },
                                    ).joinToString(" · ")
                                    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { vm.forget(m) }) {
                                    Icon(Icons.Outlined.Close, contentDescription = "Forget ${m.text}", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                    item {
                        OutlinedButton(onClick = { confirm = true }, modifier = Modifier.padding(20.dp).heightIn(min = 48.dp)) {
                            Text("Forget everything about my ${look.englishName}")
                        }
                    }
                }
            }
        }
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Forget everything in ${look.englishName}?") },
            text = { Text("TaleGloss forgets what it learned about you in ${look.englishName}. Your flashcards, books and notebook stay.") },
            confirmButton = { TextButton(onClick = { confirm = false; vm.forgetAll() }) { Text("Forget everything") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep it") } },
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
