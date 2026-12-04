package com.talegloss.app.ui.learn

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Coffee
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Flight
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.ShoppingBasket
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.CourseDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.VocabOutDto
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.OutlinedButton
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.launch

data class Scenario(val key: String, @StringRes val label: Int, val icon: ImageVector)

val SCENARIOS = listOf(
    Scenario("free", R.string.learn_scenario_free, Icons.Outlined.Forum),
    Scenario("restaurant", R.string.learn_scenario_restaurant, Icons.Outlined.Restaurant),
    Scenario("shopping", R.string.learn_scenario_shopping, Icons.Outlined.ShoppingBasket),
    Scenario("travel", R.string.learn_scenario_travel, Icons.Outlined.Flight),
    Scenario("work", R.string.learn_scenario_work, Icons.Outlined.Work),
    Scenario("friends", R.string.learn_scenario_friends, Icons.Outlined.Coffee),
    Scenario("dating", R.string.learn_scenario_dating, Icons.Outlined.Favorite),
)

val CORRECTION_MODES = listOf(
    "every" to R.string.learn_corrections_every,
    "important" to R.string.learn_corrections_important,
    "on_request" to R.string.learn_corrections_on_request,
    "none" to R.string.learn_corrections_none,
)

/** Past this many saved words, the list folds away behind "Show all" and gains a search field. */
private const val WORDS_FOLDED = 12

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnScreen(
    onOpenChat: (String) -> Unit,
    onTalk: (scenario: String, correctionMode: String) -> Unit,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    vm: LearnViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val look = LocalLanguage.current
    var showAllWords by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var openWord by remember { mutableStateOf<VocabOutDto?>(null) }
    val course = s.course
    val lessons = course?.units?.sumOf { it.lessons.size } ?: 0
    val done = course?.units?.sumOf { u -> u.lessons.count { it.completed } } ?: 0
    // The open lesson card on the path; the next lesson starts open.
    var selected by remember(course) { mutableStateOf(course?.nextLesson?.let { it.unitIndex to it.lessonIndex }) }

    val snackbar = remember { SnackbarHostState() }
    val undo = s.undo
    val undoMessage = when (undo?.kind) {
        UndoKind.Conversation -> stringResource(R.string.learn_undo_deleted_chat, undo.name.ifBlank { stringResource(R.string.learn_new_conversation) })
        UndoKind.Word -> stringResource(R.string.learn_undo_removed_word, undo.name)
        null -> ""
    }
    val undoLabel = stringResource(R.string.learn_undo)
    LaunchedEffect(undo) {
        val u = undo ?: return@LaunchedEffect
        val r = snackbar.showSnackbar(undoMessage, actionLabel = undoLabel, duration = SnackbarDuration.Short)
        if (r == SnackbarResult.ActionPerformed) vm.undo(u.key)
    }
    // Coming back from a lesson, a review or a chat: the counts and lists may have changed.
    LaunchedEffect(Unit) { vm.onShown() }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = vm::pullRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
                item(key = "header") {
                    ScreenHeader(
                        stringResource(R.string.tab_learn),
                        subtitle = course?.let { pluralStringResource(R.plurals.learn_course_summary, lessons, look.englishName, it.level, done, lessons) },
                    )
                }
                item(key = "error") {
                    ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh(); vm.loadCourse() })
                }
                item(key = "review") { ReviewCard(s.progress, s.words.size, onReview, Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }

                if (course != null || s.courseLoading) {
                    item(key = "course-header") { SectionHeader(stringResource(R.string.learn_course), Modifier.padding(horizontal = 20.dp)) }
                }
                when {
                    course != null -> coursePath(course, selected, onSelect = { selected = if (selected == it) null else it }, onLesson)
                    s.courseLoading -> item(key = "course-loading") {
                        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                            Text(
                                stringResource(R.string.learn_course_planning, look.englishName),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }

                item(key = "tutor-header") { SectionHeader(stringResource(R.string.learn_tutor_title), Modifier.padding(horizontal = 20.dp)) }
                item(key = "tutor") { TutorStarter(vm, onOpenChat, onTalk) }
                if (s.conversations.isNotEmpty()) {
                    item(key = "recent-header") {
                        Text(
                            stringResource(R.string.learn_recent_conversations),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(start = 20.dp, top = 20.dp, bottom = 4.dp),
                        )
                    }
                    items(s.conversations.take(8), key = { "c-" + it.id }) { c ->
                        val scenario = SCENARIOS.firstOrNull { it.key == c.scenario }
                        val title = c.title.ifBlank { stringResource(R.string.learn_new_conversation) }
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenChat(c.id) }.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(scenario?.icon ?: Icons.Outlined.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    scenario?.let { stringResource(it.label) } ?: c.scenario,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { vm.deleteConversation(c.id) }) {
                                Icon(Icons.Outlined.Close, stringResource(R.string.learn_delete_conversation, title), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }

                item(key = "words-header") { SectionHeader(stringResource(R.string.learn_your_words), Modifier.padding(horizontal = 20.dp)) }
                if (s.words.isEmpty() && !s.loading) {
                    item(key = "words-empty") {
                        Text(
                            stringResource(R.string.learn_words_empty),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                }
                val searchable = s.words.size > WORDS_FOLDED
                if (searchable) {
                    item(key = "words-search") {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text(stringResource(R.string.learn_words_search)) },
                            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) { Icon(Icons.Outlined.Close, stringResource(R.string.learn_words_search_clear)) }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(16.dp),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp),
                        )
                    }
                }
                val q = query.trim()
                val matches = if (searchable && q.isNotEmpty()) {
                    s.words.filter { it.term.contains(q, ignoreCase = true) || it.meaning.contains(q, ignoreCase = true) }
                } else s.words
                val shown = if (showAllWords || (searchable && q.isNotEmpty())) matches else matches.take(WORDS_FOLDED)
                if (searchable && q.isNotEmpty() && matches.isEmpty()) {
                    item(key = "words-no-match") {
                        Text(
                            stringResource(R.string.learn_words_no_match, q),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                        )
                    }
                }
                items(shown, key = { "w-" + it.id }) { w -> WordRow(w, onOpen = { openWord = w }, vm = vm) }
                if (searchable && q.isEmpty()) {
                    item(key = "words-more") {
                        TextButton(onClick = { showAllWords = !showAllWords }, modifier = Modifier.padding(horizontal = 12.dp)) {
                            Text(
                                if (showAllWords) stringResource(R.string.learn_words_fewer)
                                else pluralStringResource(R.plurals.learn_words_all, s.words.size, s.words.size),
                                color = LocalCandy.current.accentText,
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    openWord?.let { w ->
        val inContext = stringResource(R.string.learn_word_in_context)
        val translation = stringResource(R.string.learn_word_context_translation)
        WordSheet(
            word = WordDetails(
                term = w.term,
                lemma = w.lemma,
                partOfSpeech = w.partOfSpeech,
                meaning = w.meaning,
                notes = w.notes,
                extra = listOf(inContext to w.contextSentence, translation to w.contextTranslation),
            ),
            saved = true,
            onDismiss = { openWord = null },
            onSpeak = { slow -> vm.speak(w.term, w.language, slow) },
            onSave = {},
        )
    }
}

@Composable
private fun WordRow(w: VocabOutDto, onOpen: () -> Unit, vm: LearnViewModel) {
    val look = LocalLanguage.current
    Column {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(w.term, style = TaleType.bookTitleSmall.copy(localeList = look.locale), maxLines = 1, overflow = TextOverflow.Ellipsis)
                val state = stateLabel(w.state)?.let { stringResource(it) }.orEmpty()
                Text(
                    listOf(w.meaning, state).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(onClick = { vm.speak(w.term, w.language) }) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.learn_say_word, w.term))
            }
            IconButton(onClick = { vm.deleteWord(w.id) }) {
                Icon(Icons.Outlined.Close, stringResource(R.string.learn_remove_word, w.term), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        HorizontalDivider(Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

private fun stateLabel(state: String): Int? = when (state) {
    "new" -> R.string.learn_word_state_new
    "learning", "relearning" -> R.string.learn_word_state_learning
    "review" -> R.string.learn_word_state_known
    else -> null
}

@Composable
private fun ReviewCard(p: LearningProgressDto?, saved: Int, onReview: () -> Unit, modifier: Modifier = Modifier) {
    val due = p?.reviewsDue ?: 0
    Tile(onClick = null, tonal = due > 0, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (due > 0) pluralStringResource(R.plurals.learn_review_due, due, due) else stringResource(R.string.learn_review_none),
                style = MaterialTheme.typography.titleLarge,
            )
            val known = p?.wordsKnown ?: 0
            val streak = p?.streakDays ?: 0
            val stats = buildList {
                if (saved > 0) add(pluralStringResource(R.plurals.learn_stat_saved, saved, saved))
                if (known > 0) add(pluralStringResource(R.plurals.learn_stat_known, known, known))
                if (streak > 0) add(pluralStringResource(R.plurals.learn_stat_streak, streak, streak))
            }
            Text(
                stats.joinToString(" · ").ifBlank { stringResource(R.string.learn_review_start_hint) },
                style = MaterialTheme.typography.bodyMedium,
                color = if (due > 0) LocalContentColor.current.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // With nothing saved there is nothing to practise, so the action only shows when it works.
            if (due > 0) {
                Button(onClick = onReview, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text(stringResource(R.string.learn_review_now)) }
            } else if (saved > 0) {
                OutlinedButton(onClick = onReview, modifier = Modifier.fillMaxWidth().padding(top = 10.dp)) { Text(stringResource(R.string.learn_practice_anyway)) }
            }
        }
    }
}

private data class UnitColors(val face: Color, val edge: Color, val on: Color, val tint: Color)

/** Each unit gets its own colour, cycling through the language's accent and the candy set. */
@Composable
private fun unitColors(index: Int): UnitColors {
    val c = LocalCandy.current
    val white = onCandy()
    return when (index % 4) {
        0 -> UnitColors(c.accent, c.accentEdge, c.onAccent, c.accentTint)
        1 -> UnitColors(c.gem, c.gemEdge, white, c.gemTint)
        2 -> UnitColors(c.violet, c.violetEdge, white, c.violetTint)
        else -> UnitColors(c.correct, c.correctEdge, white, c.correctTint)
    }
}

// How far each stop sits from the centre line, so the path winds.
private val WIND = listOf(0, 52, 80, 52, 0, -52, -80, -52)

// The height of one stop's row, and the room above the next lesson for its START flag.
private val STOP_ROW = 96.dp
private val FLAG_ROOM = 42.dp

/**
 * The course as a winding path, one lazy item per unit banner and per stop. Each unit is a
 * coloured banner followed by its lessons as big round keys joined by a dotted trail: gold with a
 * tick when done, the unit's colour with a star and a START flag for the next one, grey for later
 * ones. Tapping a stop shows what the lesson is and a start button.
 */
private fun LazyListScope.coursePath(
    course: CourseDto,
    selected: Pair<Int, Int>?,
    onSelect: (Pair<Int, Int>) -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
) {
    val next = course.nextLesson?.let { it.unitIndex to it.lessonIndex }
    var step = 0
    course.units.forEach { u ->
        item(key = "unit-${u.index}") { UnitBanner(u.index, u.title, u.grammar, u.lessons.count { it.completed }, u.lessons.size) }
        u.lessons.forEachIndexed { i, l ->
            val key = u.index to l.lessonIndex
            val shift = WIND[step % WIND.size]
            val prevShift = if (i == 0) null else WIND[(step - 1) % WIND.size]
            val prev = u.lessons.getOrNull(i - 1)
            step++
            item(key = "stop-${u.index}-${l.lessonIndex}") {
                val colors = unitColors(u.index)
                val isNext = key == next
                // No trail from the banner, nor across an open lesson card.
                val trailFrom = prevShift?.takeIf { prev != null && selected != (u.index to prev.lessonIndex) }
                // The trail is drawn behind the whole item, so the START flag sits on top of it.
                Column(
                    Modifier.fillMaxWidth().pathTrail(
                        shift = shift,
                        trailFrom = trailFrom,
                        trailDone = prev?.completed == true,
                        trailGap = if (isNext) FLAG_ROOM else 0.dp,
                    ),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (isNext) StartFlag(shift, colors)
                    StopRow(shift = shift) {
                        Stop(
                            number = l.lessonIndex + 1,
                            done = l.completed,
                            next = isNext,
                            colors = colors,
                            label = stringResource(
                                R.string.learn_stop_label,
                                l.title,
                                stringResource(if (l.completed) R.string.learn_stop_done else if (isNext) R.string.learn_stop_next else R.string.learn_stop_not_started),
                            ),
                            onClick = { onSelect(key) },
                        )
                        // The mascot keeps you company beside the next lesson, once its art exists.
                        if (isNext && rememberArt("mascot_read") != null) {
                            Art("mascot_read", Modifier.size(92.dp).offset(x = if (shift >= 0) (-104).dp else 104.dp))
                        }
                    }
                    AnimatedVisibility(selected == key) {
                        Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 8.dp)) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(l.title, style = MaterialTheme.typography.titleMedium)
                                if (l.focus.isNotBlank()) {
                                    Text(l.focus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (l.completed && l.bestScore > 0) {
                                    Text(
                                        stringResource(R.string.learn_best_score, (l.bestScore * 100).toInt()),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = LocalCandy.current.onCorrectTint,
                                    )
                                }
                                Button(
                                    onClick = { onLesson(course.language, course.level, u.index, l.lessonIndex) },
                                    colors = ButtonDefaults.buttonColors(containerColor = colors.face, contentColor = colors.on),
                                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                ) { Text(stringResource(if (l.completed) R.string.learn_practice_again else R.string.learn_start_lesson)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnitBanner(index: Int, title: String, grammar: String, done: Int, total: Int) {
    val colors = unitColors(index)
    Chunky(
        face = colors.face,
        edge = colors.edge,
        radius = 20.dp,
        contentAlignment = Alignment.TopStart,
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = if (index == 0) 0.dp else 24.dp, bottom = 6.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.learn_unit_number, index + 1), style = MaterialTheme.typography.labelMedium, color = colors.on.copy(alpha = 0.85f))
                Text(title, style = MaterialTheme.typography.titleLarge, color = colors.on)
                if (grammar.isNotBlank()) {
                    Text(grammar, style = MaterialTheme.typography.bodySmall, color = colors.on.copy(alpha = 0.9f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(
                if (done == total && done > 0) stringResource(R.string.learn_unit_done) else stringResource(R.string.learn_unit_progress, done, total),
                style = MaterialTheme.typography.labelLarge,
                color = colors.on,
            )
        }
    }
}

/**
 * The dotted trail from this stop's centre (at [shift], in the bottom [STOP_ROW] of the item) up
 * to the previous stop's centre ([trailFrom] is that stop's shift). [trailGap] is extra room
 * between them, taken by the START flag.
 */
@Composable
private fun Modifier.pathTrail(shift: Int, trailFrom: Int?, trailDone: Boolean, trailGap: Dp): Modifier {
    val candy = LocalCandy.current
    val trail = if (trailDone) candy.sun else MaterialTheme.colorScheme.outlineVariant
    return drawBehind {
        if (trailFrom == null) return@drawBehind
        val here = Offset(size.width / 2 + shift.dp.toPx(), size.height - STOP_ROW.toPx() / 2)
        val there = Offset(size.width / 2 + trailFrom.dp.toPx(), here.y - STOP_ROW.toPx() - trailGap.toPx())
        val d = here - there
        val length = d.getDistance()
        val clear = 46.dp.toPx() // keep the dots off the keys themselves
        if (length <= clear * 2) return@drawBehind
        val unit = d / length
        drawLine(
            color = trail,
            start = there + unit * clear,
            end = here - unit * clear,
            strokeWidth = 7.dp.toPx(),
            cap = StrokeCap.Round,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(0.01f, 15.dp.toPx())),
        )
    }
}

/** One row of the path: the stop at its [shift]. */
@Composable
private fun StopRow(shift: Int, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth().height(STOP_ROW), contentAlignment = Alignment.Center) {
        Box(Modifier.offset(x = shift.dp), contentAlignment = Alignment.Center) { content() }
    }
}

/** A small flag that bobs above the next lesson, so it is obvious where to tap. */
@Composable
private fun StartFlag(shift: Int, colors: UnitColors) {
    val candy = LocalCandy.current
    val bob = rememberInfiniteTransition(label = "flag")
    val lift by bob.animateFloat(0f, -4f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "lift")
    Box(Modifier.fillMaxWidth().height(FLAG_ROOM), contentAlignment = Alignment.BottomCenter) {
        Chunky(
            face = candy.card,
            edge = candy.lineEdge,
            border = candy.line,
            radius = 12.dp,
            lip = 3.dp,
            modifier = Modifier.offset(x = shift.dp, y = lift.dp),
        ) {
            Text(
                stringResource(R.string.learn_path_start),
                style = MaterialTheme.typography.labelLarge,
                color = if (LocalDark.current) colors.face else colors.edge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

/** One lesson on the path: a round key that presses down. */
@Composable
private fun Stop(number: Int, done: Boolean, next: Boolean, colors: UnitColors, label: String, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val face = when { done -> candy.sun; next -> colors.face; else -> scheme.surfaceContainerHigh }
    val edge = when { done -> candy.sunEdge; next -> colors.edge; else -> scheme.surfaceContainerHighest }
    val on = when { done -> candy.onSun; next -> colors.on; else -> scheme.onSurfaceVariant }
    Box(contentAlignment = Alignment.Center) {
        if (next) {
            // The next lesson breathes a little, so the eye lands on it. Only it runs an animation.
            val pulse = rememberInfiniteTransition(label = "next")
            val breath by pulse.animateFloat(1f, 1.07f, infiniteRepeatable(tween(800), RepeatMode.Reverse), label = "breath")
            Box(Modifier.size(94.dp).scale(breath).clip(CircleShape).background(colors.tint))
        }
        Chunky(
            face = face, edge = edge, onClick = onClick, radius = 36.dp, lip = 6.dp,
            modifier = Modifier.size(width = 72.dp, height = 78.dp).semantics { contentDescription = label },
        ) {
            when {
                done -> Icon(Icons.Filled.Check, contentDescription = null, tint = on, modifier = Modifier.size(34.dp))
                next -> Icon(Icons.Filled.Star, contentDescription = null, tint = on, modifier = Modifier.size(36.dp))
                else -> Text("$number", style = MaterialTheme.typography.headlineSmall, color = on)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TutorStarter(vm: LearnViewModel, onOpenChat: (String) -> Unit, onTalk: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var scenario by rememberSaveable { mutableStateOf("free") }
    var mode by rememberSaveable { mutableStateOf("important") }
    var starting by remember { mutableStateOf(false) }
    Column {
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(SCENARIOS, key = { it.key }) { sc -> ScenarioCard(sc, selected = scenario == sc.key, onClick = { scenario = sc.key }) }
        }
        Column(Modifier.padding(horizontal = 20.dp)) {
            Text(stringResource(R.string.learn_corrections), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp, bottom = 8.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CORRECTION_MODES.forEach { (k, label) -> ChoiceChip(selected = mode == k, onClick = { mode = k }, label = { Text(stringResource(label)) }) }
            }
            Button(
                onClick = { onTalk(scenario, mode) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).heightIn(min = 52.dp),
            ) {
                Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.learn_talk_out_loud), modifier = Modifier.padding(start = 8.dp))
            }
            OutlinedButton(
                onClick = {
                    starting = true
                    scope.launch { vm.start(scenario, mode)?.let(onOpenChat); starting = false }
                },
                enabled = !starting,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.learn_chat_by_text)) }
        }
    }
}

/** A situation to talk about, as a chunky card that lights up in the language's colour when picked. */
@Composable
private fun ScenarioCard(sc: Scenario, selected: Boolean, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Chunky(
        face = if (selected) candy.accentTint else candy.card,
        edge = if (selected) candy.accent else candy.lineEdge,
        border = if (selected) candy.accent else candy.line,
        onClick = onClick,
        radius = 18.dp,
        contentAlignment = Alignment.TopStart,
        modifier = Modifier.width(120.dp).height(128.dp).semantics { this.selected = selected },
    ) {
        CompositionLocalProvider(LocalContentColor provides if (selected) scheme.onPrimaryContainer else scheme.onSurface) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
                // A small scene for the situation, once its artwork exists; an icon until then.
                if (rememberArt("scene_" + sc.key) != null) Art("scene_" + sc.key, Modifier.size(60.dp))
                else Icon(sc.icon, contentDescription = null, tint = if (selected) candy.accentText else scheme.onSurfaceVariant)
                Text(stringResource(sc.label), style = MaterialTheme.typography.labelLarge, maxLines = 2)
            }
        }
    }
}
