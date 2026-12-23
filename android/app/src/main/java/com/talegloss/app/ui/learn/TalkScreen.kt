package com.talegloss.app.ui.learn

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Replay
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ConversationDto
import com.talegloss.app.data.api.language
import com.talegloss.app.data.httpCode
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.OverflowMenu
import com.talegloss.app.ui.components.PickOne
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Scenario(val key: String, @StringRes val label: Int, val icon: ImageVector)

val SCENARIOS = listOf(
    Scenario("restaurant", R.string.learn_scenario_restaurant, Icons.Outlined.Restaurant),
    Scenario("shopping", R.string.learn_scenario_shopping, Icons.Outlined.ShoppingBasket),
    Scenario("travel", R.string.learn_scenario_travel, Icons.Outlined.Flight),
    Scenario("work", R.string.learn_scenario_work, Icons.Outlined.Work),
    Scenario("friends", R.string.learn_scenario_friends, Icons.Outlined.Coffee),
    Scenario("dating", R.string.learn_scenario_dating, Icons.Outlined.Favorite),
    Scenario("mistakes", R.string.learn_scenario_mistakes, Icons.Outlined.Replay),
    Scenario("free", R.string.learn_scenario_free, Icons.Outlined.Forum),
)

val CORRECTION_MODES = listOf(
    "every" to R.string.learn_corrections_every,
    "important" to R.string.learn_corrections_important,
    "on_request" to R.string.learn_corrections_on_request,
    "none" to R.string.learn_corrections_none,
)

data class TalkTabState(
    /** The scene and how much to correct, as last chosen. */
    val scenario: String = TalkPrefs().scenario,
    val correctionMode: String = TalkPrefs().correctionMode,
    val conversations: List<ConversationDto> = emptyList(),
    val refreshing: Boolean = false,
    val starting: Boolean = false,
    val error: String? = null,
    /** A conversation just removed, which can still be brought back. */
    val removed: ConversationDto? = null,
)

@HiltViewModel
class TalkViewModel @Inject constructor(
    private val repo: LearningRepository,
    private val account: AccountRepository,
    private val settings: TalkSettings,
) : ViewModel() {
    private val _state = MutableStateFlow(TalkTabState())
    val state: StateFlow<TalkTabState> = _state
    private val undoWindow = UndoWindow(viewModelScope)
    private var loading: Job? = null

    init {
        viewModelScope.launch { settings.prefs.collect { p -> _state.update { it.copy(scenario = p.scenario, correctionMode = p.correctionMode) } } }
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect {
                undoWindow.settle()
                _state.update { s -> s.copy(conversations = emptyList()) }
                refresh()
            }
        }
    }

    fun setScenario(key: String) {
        _state.update { it.copy(scenario = key) }
        viewModelScope.launch { settings.update { it.copy(scenario = key) } }
    }

    fun setCorrectionMode(mode: String) {
        _state.update { it.copy(correctionMode = mode) }
        viewModelScope.launch { settings.update { it.copy(correctionMode = mode) } }
    }

    fun refresh(pulled: Boolean = false) {
        // An answer for a language left behind never lands: its request goes with it.
        loading?.cancel()
        _state.update { it.copy(refreshing = pulled) }
        loading = viewModelScope.launch { load() }
    }

    private suspend fun load() {
        val lang = account.profile.value?.language
        try {
            val all = repo.conversations().filter { (lang == null || it.language == lang) && !undoWindow.hides(it.id) }
            _state.update { it.copy(conversations = all, error = null) }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message) }
        }
        _state.update { it.copy(refreshing = false) }
    }

    fun type(scenario: String, mode: String, onReady: (String) -> Unit) = viewModelScope.launch {
        if (_state.value.starting) return@launch
        _state.update { it.copy(starting = true, error = null) }
        try {
            onReady(repo.newConversation(scenario, mode, account.profile.value?.language).id)
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = if (scenario == "mistakes" && e.httpCode == 422) "Your server needs an update before it can practise your mistakes." else e.message) }
        } finally {
            _state.update { it.copy(starting = false) }
        }
    }

    /** Hides the conversation now and deletes it once the chance to undo has passed. */
    fun remove(c: ConversationDto) {
        val index = _state.value.conversations.indexOfFirst { it.id == c.id }
        if (index < 0) return
        undoWindow.remove(
            c.id,
            restore = {
                _state.update { s ->
                    if (c.language != account.profile.value?.language || s.conversations.any { it.id == c.id }) s
                    else s.copy(conversations = s.conversations.toMutableList().apply { add(index.coerceAtMost(size), c) })
                }
            },
            onSettled = { _state.update { if (it.removed?.id == c.id) it.copy(removed = null) else it } },
            onFailed = { why -> _state.update { it.copy(error = "The conversation wasn't deleted. $why") } },
        ) { repo.deleteConversation(c.id) }
        _state.update { it.copy(removed = c, conversations = it.conversations.filterNot { o -> o.id == c.id }) }
    }

    fun undo() {
        undoWindow.undo()
        _state.update { it.copy(removed = null) }
    }

    override fun onCleared() = undoWindow.settle()
}

/** The Talk tab: pick a scene, how much to be corrected, then talk or type. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TalkScreen(
    onOpenChat: (String) -> Unit,
    onTalk: (scenario: String, correctionMode: String) -> Unit,
    vm: TalkViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val scenario = s.scenario
    val mode = s.correctionMode
    var all by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(Unit) { vm.refresh() }
    val gone = s.removed
    val message = gone?.let { stringResource(R.string.learn_undo_deleted_chat, it.title.ifBlank { stringResource(R.string.learn_new_conversation) }) }
    val undo = stringResource(R.string.learn_undo)
    LaunchedEffect(gone) {
        if (message != null && snackbar.showSnackbar(message, undo, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.undo()
    }
    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = { vm.refresh(pulled = true) }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item(key = "header") { ScreenHeader(stringResource(R.string.tab_talk), subtitle = stringResource(R.string.talk_subtitle)) }
                item(key = "error") { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh() }) }
                item(key = "scenes") {
                    Column(
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp).selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        // With very large text half the width breaks the names inside a word.
                        SCENARIOS.chunked(if (LocalDensity.current.fontScale > 1.5f) 1 else 2).forEach { pair ->
                            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                pair.forEach { sc ->
                                    SceneCard(sc, selected = scenario == sc.key, onClick = { vm.setScenario(sc.key) }, modifier = Modifier.weight(1f).fillMaxHeight())
                                }
                            }
                        }
                    }
                }
                item(key = "start") {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        val picked = stringResource(CORRECTION_MODES.first { it.first == mode }.second)
                        val label = stringResource(R.string.talk_correct_me)
                        // Large text puts the choice under its label.
                        FlowRow(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(label, style = MaterialTheme.typography.titleSmall)
                            PickOne(
                                picked,
                                CORRECTION_MODES.map { (k, l) -> k to stringResource(l) },
                                onPick = vm::setCorrectionMode,
                                description = "$label: $picked",
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Button(onClick = { onTalk(scenario, mode) }, modifier = Modifier.weight(1f).heightIn(min = 54.dp)) {
                                Icon(Icons.Outlined.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                                Text(stringResource(R.string.learn_talk_out_loud), modifier = Modifier.padding(start = 8.dp))
                            }
                            FilledTonalButton(onClick = { vm.type(scenario, mode, onOpenChat) }, enabled = !s.starting, modifier = Modifier.heightIn(min = 50.dp)) {
                                Icon(Icons.Outlined.Keyboard, contentDescription = null, modifier = Modifier.size(20.dp))
                                Text(stringResource(R.string.talk_type), modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
                if (s.conversations.isNotEmpty()) {
                    item(key = "recent") {
                        SectionHeader(
                            stringResource(R.string.talk_pick_up),
                            Modifier.padding(horizontal = 20.dp),
                            action = if (s.conversations.size > RECENT && !all) stringResource(R.string.talk_show_all) else null,
                            onAction = { all = true },
                        )
                    }
                    items(if (all) s.conversations else s.conversations.take(RECENT), key = { it.id }) { c ->
                        ListRow(
                            c.title.ifBlank { stringResource(R.string.learn_new_conversation) },
                            Modifier.padding(horizontal = 20.dp).animateItem(),
                            sub = listOfNotNull(SCENARIOS.firstOrNull { it.key == c.scenario }?.let { stringResource(it.label) }, whenLabel(c.updatedAt)).joinToString(", "),
                            onClick = { onOpenChat(c.id) },
                            end = { OverflowMenu(listOf(stringResource(R.string.talk_delete) to { vm.remove(c) }), name = c.title) },
                        )
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }
}

private const val RECENT = 4

/** "Today", "Yesterday", a weekday within the week, then a date. */
@Composable
internal fun whenLabel(iso: String): String? {
    val day = remember(iso) {
        runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(ZoneId.systemDefault()).toLocalDate() }
            .recoverCatching { LocalDateTime.parse(iso.removeSuffix("Z")).toLocalDate() }
            .getOrNull()
    } ?: return null
    val ago = ChronoUnit.DAYS.between(day, LocalDate.now())
    return when {
        ago <= 0L -> stringResource(R.string.when_today)
        ago == 1L -> stringResource(R.string.when_yesterday)
        ago < 7L -> day.format(DateTimeFormatter.ofPattern("EEEE", Locale.ENGLISH))
        day.year == LocalDate.now().year -> day.format(DateTimeFormatter.ofPattern("MMMM d", Locale.ENGLISH))
        else -> day.format(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.ENGLISH))
    }
}

/** A situation to talk in: its name and the mascot dressed for it. */
@Composable
private fun SceneCard(sc: Scenario, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Tile(onClick = onClick, selected = selected, modifier = modifier) {
        val art = "scene_" + sc.key
        val picture: @Composable () -> Unit = {
            if (rememberArt(art) != null) Art(art, Modifier.size(60.dp))
            else Icon(sc.icon, contentDescription = null, tint = LocalCandy.current.accentText, modifier = Modifier.padding(10.dp).size(28.dp))
        }
        val name: @Composable (Modifier) -> Unit = { Text(stringResource(sc.label), style = MaterialTheme.typography.titleSmall, modifier = it) }
        // With large text a long name no longer fits beside the picture, so it goes under it.
        if (LocalDensity.current.fontScale in 1.15f..1.5f) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                picture()
                name(Modifier.padding(top = 4.dp))
            }
        } else {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 74.dp).padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                name(Modifier.weight(1f))
                picture()
            }
        }
    }
}
