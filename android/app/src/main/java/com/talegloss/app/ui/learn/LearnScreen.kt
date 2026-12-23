package com.talegloss.app.ui.learn

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.LessonSummaryDto
import com.talegloss.app.data.api.UnitDto
import com.talegloss.app.data.api.VocabOutDto
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.EmptyState
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.HeroButton
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.Segments
import com.talegloss.app.ui.components.SkeletonLines
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.WordDetails
import com.talegloss.app.ui.components.WordSheet
import com.talegloss.app.ui.components.findSpan
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt


internal enum class WordState { New, Learning, Known }

internal fun wordState(state: String): WordState = when (state) {
    "review" -> WordState.Known
    "learning", "relearning" -> WordState.Learning
    else -> WordState.New
}

/** Whether a saved word is waiting for review at [now]. A date that can't be read is not due. */
internal fun isDue(dueAt: String, now: Instant = Instant.now()): Boolean = runCatching {
    val at = runCatching { OffsetDateTime.parse(dueAt).toInstant() }
        .getOrElse { LocalDateTime.parse(dueAt).toInstant(ZoneOffset.UTC) }
    !at.isAfter(now)
}.getOrDefault(false)

/** The Learn tab: the course on one side, the learner's own words on the other. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LearnScreen(
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    vm: LearnViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf<WordState?>(null) }
    var openWord by remember { mutableStateOf<VocabOutDto?>(null) }
    val course = s.course
    val current = course?.nextLesson?.unitIndex ?: course?.units?.firstOrNull()?.index
    var open by remember(course?.level, current) { mutableStateOf(setOfNotNull(current)) }

    val snackbar = remember { SnackbarHostState() }
    val gone = s.removed
    val message = gone?.let { stringResource(R.string.learn_undo_removed_word, it.term) }
    val undoLabel = stringResource(R.string.learn_undo)
    LaunchedEffect(gone) {
        if (gone != null && message != null && snackbar.showSnackbar(message, undoLabel, duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed) vm.undo()
    }
    // Coming back from a lesson or a review: the counts and lists may have changed.
    LaunchedEffect(Unit) { vm.onShown() }

    // Sorted once per list, not on every letter typed in the search. Due words come first.
    val now = remember(s.words) { Instant.now() }
    val sorted = remember(s.words) { s.words.orEmpty().sortedBy { if (isDue(it.dueAt, now)) 0 else 1 } }
    val counts = remember(s.words) { sorted.groupingBy { wordState(it.state) }.eachCount() }
    val shown = remember(sorted, query, filter) { matching(sorted, query, filter) }

    Box(Modifier.fillMaxSize()) {
        PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = vm::pullRefresh, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item(key = "header") {
                    ScreenHeader(
                        stringResource(R.string.tab_learn),
                        trailing = {
                            if (tab == 1 && !s.words.isNullOrEmpty()) {
                                IconButton(onClick = { searching = !searching; if (!searching) query = "" }) {
                                    Icon(
                                        if (searching) Icons.Filled.Close else Icons.Filled.Search,
                                        stringResource(if (searching) R.string.learn_words_search_clear else R.string.learn_words_search),
                                    )
                                }
                            }
                        },
                    )
                }
                item(key = "tabs") {
                    Segments(
                        listOf(stringResource(R.string.learn_tab_course), stringResource(R.string.learn_your_words)),
                        tab,
                        { tab = it },
                        Modifier.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 14.dp),
                    )
                }
                item(key = "error") {
                    ErrorNote(s.error, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp), onRetry = { vm.refresh(); vm.loadCourse() })
                }
                if (tab == 0) {
                    if (course == null) {
                        if (s.courseLoading) item(key = "loading") { CourseLoading() }
                    } else {
                        items(course.units, key = { "u-" + it.index }) { u ->
                            UnitItem(
                                u,
                                next = course.nextLesson,
                                current = u.index == current,
                                open = u.index in open,
                                onToggle = { open = if (u.index in open) open - u.index else open + u.index },
                                onLesson = { l -> onLesson(course.language, course.level, u.index, l.lessonIndex) },
                            )
                        }
                    }
                } else {
                    words(s, shown, counts, now, searching, query, { query = it }, filter, { filter = it }, onReview, { openWord = it }) { vm.speak(it.term, it.language) }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    openWord?.let { w ->
        WordSheet(
            word = WordDetails(term = w.term, lemma = w.lemma, partOfSpeech = w.partOfSpeech, meaning = w.meaning, notes = w.notes),
            saved = true,
            onDismiss = { openWord = null },
            onSpeak = { slow -> vm.speak(w.term, w.language, slow) },
            onSave = {},
            onRemove = { vm.deleteWord(w.id); openWord = null },
        ) {
            if (w.contextSentence.isNotBlank()) InContext(w.term, w.meaning, w.contextSentence, w.contextTranslation)
        }
    }
}

/** The sentence a word came from, with the word highlighted and its meaning beneath it. */
@Composable
private fun InContext(term: String, meaning: String, sentence: String, translation: String) {
    val span = findSpan(sentence, term)
    Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            GlossText(
                AnnotatedString(sentence),
                listOfNotNull(span?.let { GlossMark(it, meaning) }),
                style = TaleType.study.copy(localeList = LocalLanguage.current.locale),
            )
            if (translation.isNotBlank()) {
                Text(translation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CourseLoading() {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Art("mascot_think", Modifier.size(140.dp))
        Text(
            stringResource(R.string.learn_course_planning, LocalLanguage.current.englishName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        LinearProgressIndicator(Modifier.fillMaxWidth(0.6f))
    }
}

/** One unit: the one in progress as an open tinted panel, the rest as rows that unfold. */
@Composable
private fun UnitItem(
    u: UnitDto,
    next: LessonSummaryDto?,
    current: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    onLesson: (LessonSummaryDto) -> Unit,
) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val done = u.lessons.count { it.completed }
    if (current) {
        Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 8.dp)) {
            Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 14.dp)) {
                Row {
                    Column(Modifier.weight(1f).padding(top = 2.dp, bottom = 8.dp)) {
                        Text(stringResource(R.string.learn_unit_number, u.index + 1), style = MaterialTheme.typography.labelMedium, color = candy.accentText)
                        Text(u.title, style = MaterialTheme.typography.headlineSmall)
                        if (u.grammar.isNotBlank()) Text(u.grammar, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    val art = if (rememberArt("scene_travel") != null) "scene_travel" else "mascot_read"
                    Art(art, Modifier.size(88.dp).offset(x = 8.dp, y = (-4).dp))
                }
                u.lessons.forEach { l -> LessonRow(l, isNext = next != null && next.unitIndex == u.index && next.lessonIndex == l.lessonIndex, onLesson) }
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
        ListRow(
            u.title,
            sub = u.grammar,
            onClick = onToggle,
            divider = false,
            start = {
                if (done == u.lessons.size && done > 0) LessonDot(done = true, next = false)
                else Text(
                    "${u.index + 1}",
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(28.dp),
                )
            },
            end = {
                Text(
                    if (done > 0) stringResource(R.string.learn_unit_progress, done, u.lessons.size)
                    else pluralStringResource(R.plurals.learn_lessons, u.lessons.size, u.lessons.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
                Icon(
                    if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = stringResource(if (open) R.string.learn_hide_lessons else R.string.learn_show_lessons),
                )
            },
        )
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 0.dp, bottom = 10.dp)) { u.lessons.forEach { l -> LessonRow(l, isNext = false, onLesson) } }
        }
        HorizontalDivider(color = scheme.outlineVariant)
    }
}

@Composable
private fun LessonDot(done: Boolean, next: Boolean) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.size(28.dp).clip(CircleShape).then(
            when {
                done -> Modifier.background(candy.correct)
                next -> Modifier.border(9.dp, candy.accent, CircleShape)
                else -> Modifier.border(2.dp, scheme.outline, CircleShape)
            },
        ),
        contentAlignment = Alignment.Center,
    ) { if (done) Icon(Icons.Filled.Check, contentDescription = null, tint = onCandy(), modifier = Modifier.size(18.dp)) }
}

@Composable
private fun LessonRow(l: LessonSummaryDto, isNext: Boolean, onLesson: (LessonSummaryDto) -> Unit) {
    val state = stringResource(if (l.completed) R.string.learn_stop_done else if (isNext) R.string.learn_stop_next else R.string.learn_stop_not_started)
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { onLesson(l) }
                .semantics { stateDescription = state }
                .heightIn(min = 50.dp)
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            LessonDot(l.completed, isNext)
            Column(Modifier.weight(1f)) {
                Text(l.title, style = MaterialTheme.typography.titleMedium)
                if (isNext && l.focus.isNotBlank()) {
                    Text(l.focus, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val end = if (l.completed && l.bestScore > 0) stringResource(R.string.learn_percent, (l.bestScore * 100).roundToInt())
            else if (isNext) stringResource(R.string.learn_five_minutes) else null
            if (end != null) Text(end, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (isNext) {
            Button(onClick = { onLesson(l) }, modifier = Modifier.padding(start = 42.dp, top = 4.dp, bottom = 10.dp)) { Text(stringResource(R.string.learn_start_lesson)) }
        }
    }
}

/** The words that fit the search and the chosen state, in the order they came. */
internal fun matching(words: List<VocabOutDto>, query: String, filter: WordState?): List<VocabOutDto> {
    val q = query.trim()
    return words
        .filter { filter == null || wordState(it.state) == filter }
        .filter { q.isEmpty() || it.term.contains(q, true) || it.meaning.contains(q, true) }
}

private fun LazyListScope.words(
    s: LearnState,
    shown: List<VocabOutDto>,
    counts: Map<WordState, Int>,
    now: Instant,
    searching: Boolean,
    query: String,
    onQuery: (String) -> Unit,
    filter: WordState?,
    onFilter: (WordState?) -> Unit,
    onReview: () -> Unit,
    onOpen: (VocabOutDto) -> Unit,
    onSpeak: (VocabOutDto) -> Unit,
) {
    val words = s.words
    if (words.isNullOrEmpty()) {
        // When loading failed, the note above says so; that isn't the same as having no words.
        if (words != null || s.loading) item(key = "no-words") {
            if (words != null) EmptyState(stringResource(R.string.learn_words_none), stringResource(R.string.learn_words_empty), Modifier.padding(horizontal = 20.dp), art = "mascot_read")
            else SkeletonLines(6, Modifier.padding(horizontal = 20.dp, vertical = 12.dp), 22)
        }
        return
    }
    item(key = "review") { ReviewPanel(s.progress?.reviewsDue ?: 0, onReview, Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) }
    if (searching) {
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text(stringResource(R.string.learn_words_search)) },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
            )
        }
    }
    item(key = "filters") {
        LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { ChoiceChip(filter == null, { onFilter(null) }, { Text(stringResource(R.string.learn_filter_all, words.size)) }) }
            WordState.entries.forEach { st ->
                val n = counts[st] ?: 0
                if (n > 0) item { ChoiceChip(filter == st, { onFilter(st) }, { Text(stringResource(st.filterLabel(), n)) }) }
            }
        }
    }
    val q = query.trim()
    if (shown.isEmpty()) {
        item(key = "no-match") {
            Text(
                if (q.isEmpty()) stringResource(R.string.learn_filter_empty) else stringResource(R.string.learn_words_no_match, q),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(20.dp),
            )
        }
    }
    items(shown, key = { "w-" + it.id }) { w -> WordRow(w, isDue(w.dueAt, now), { onOpen(w) }, { onSpeak(w) }, Modifier.animateItem()) }
}

private fun WordState.filterLabel(): Int = when (this) {
    WordState.New -> R.string.learn_filter_new
    WordState.Learning -> R.string.learn_filter_learning
    WordState.Known -> R.string.learn_filter_known
}

@Composable
private fun ReviewPanel(due: Int, onReview: () -> Unit, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val ready = due > 0
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (ready) candy.hero else candy.card,
        contentColor = if (ready) candy.onHero else MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        val words: @Composable (Modifier) -> Unit = { m ->
            Column(m) {
                Text(
                    if (ready) pluralStringResource(R.plurals.learn_to_review, due, due) else stringResource(R.string.learn_review_none),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    // Around fifteen seconds a card.
                    if (ready) ((due + 3) / 4).let { pluralStringResource(R.plurals.learn_about_minutes, it, it) } else stringResource(R.string.learn_practice_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        val button: @Composable () -> Unit = {
            if (ready) HeroButton(onClick = onReview) { Text(stringResource(R.string.learn_review_now)) }
            else FilledTonalButton(onClick = onReview) { Text(stringResource(R.string.learn_practise)) }
        }
        val inside = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
        // Large text needs the whole width, so the button goes under it.
        if (LocalDensity.current.fontScale > 1.3f) {
            Column(inside, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                words(Modifier)
                button()
            }
        } else {
            Row(inside, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                words(Modifier.weight(1f))
                button()
            }
        }
    }
}

@Composable
private fun WordRow(w: VocabOutDto, due: Boolean, onOpen: () -> Unit, onSpeak: () -> Unit, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val state = wordState(w.state)
    ListRow(
        w.term,
        modifier.padding(horizontal = 20.dp),
        sub = w.meaning,
        onClick = onOpen,
        titleStyle = TaleType.study.copy(localeList = LocalLanguage.current.locale),
        end = {
            Text(
                stringResource(
                    when {
                        state == WordState.New -> R.string.learn_state_new
                        due -> R.string.learn_state_due
                        state == WordState.Known -> R.string.learn_state_known
                        else -> R.string.learn_state_learning
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    state == WordState.New -> MaterialTheme.colorScheme.onSurfaceVariant
                    due -> candy.accentText
                    state == WordState.Known -> candy.onCorrectTint
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
            IconButton(onClick = onSpeak) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.learn_say_word, w.term)) }
        },
    )
}
