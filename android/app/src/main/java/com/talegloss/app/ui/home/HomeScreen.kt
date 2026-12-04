package com.talegloss.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Style
import androidx.compose.ui.draw.clip
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material.icons.outlined.School
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import android.content.res.Resources
import com.talegloss.app.R
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.CourseDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.library.BookCover
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeState(
    val me: MeDto? = null,
    val language: String? = null,
    val progress: LearningProgressDto? = null,
    val reading: List<BookDto> = emptyList(),
    val unread: List<BookDto> = emptyList(),
    val writing: List<BookDto> = emptyList(),
    val course: CourseDto? = null,
    val loaded: Boolean = false,
    /** The book list couldn't be fetched, so an empty shelf means "unknown", not "no books yet". */
    val booksFailed: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val learning: LearningRepository,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state

    init {
        // Reload whenever the learner switches language.
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { refresh() }
        }
    }

    fun refresh(pulled: Boolean = false) = viewModelScope.launch {
        if (pulled) _state.update { it.copy(refreshing = true) }
        try {
            val me = account.profile.value ?: account.me()
            val lang: String? = me.language
            _state.update { it.copy(me = me, language = lang, error = null) }
            coroutineScope {
                val all = async { runCatching { books.books() } }
                val progress = async { runCatching { learning.progress(lang) }.getOrNull() }
                val course = async { runCatching { learning.course(lang) }.getOrNull() }
                val fetched = all.await()
                val failure = fetched.exceptionOrNull()
                if (failure != null && failure !is UserFacingException) throw failure
                val list = fetched.getOrNull()
                _state.update {
                    val shelf = list?.let { l -> shelves(l, lang) }
                    it.copy(
                        // On failure keep what was showing rather than an empty shelf.
                        reading = shelf?.reading ?: it.reading,
                        unread = shelf?.unread ?: it.unread,
                        writing = shelf?.writing ?: it.writing,
                        booksFailed = list == null,
                        error = failure?.message ?: it.error,
                        progress = progress.await() ?: it.progress,
                        course = course.await() ?: it.course,
                        loaded = true,
                    )
                }
            }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message, loaded = true) }
        } finally {
            _state.update { it.copy(refreshing = false) }
        }
    }

    fun coverUrl(b: BookDto): String? = books.coverUrl(b.id, b.hasCover, b.coverPath)
}

internal data class Shelves(val reading: List<BookDto>, val unread: List<BookDto>, val writing: List<BookDto>)

internal fun shelves(all: List<BookDto>, language: String?): Shelves {
    val mine = all.filter { language == null || it.language == language }
    val ready = mine.filter { it.status == "ready" }
    return Shelves(
        reading = ready.filter { b -> b.progress != null && b.progress.percent < 0.98f },
        unread = ready.filter { b -> b.progress == null },
        writing = mine.filter { b -> b.status == "processing" || b.generation.active },
    )
}

/** The "first book" card is only true when the list loaded and really is empty. */
internal fun showStartCard(s: HomeState): Boolean =
    s.loaded && s.me != null && !s.booksFailed && s.reading.isEmpty() && s.unread.isEmpty() && s.writing.isEmpty()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenBook: (String, Int) -> Unit,
    onListen: (String, Int) -> Unit,
    onBookDetails: (String) -> Unit,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    onLibrary: () -> Unit,
    onCreate: () -> Unit,
    onTutor: (String) -> Unit,
    onTranslate: () -> Unit,
    vm: HomeViewModel = hiltViewModel(),
    /** Starts a new journal entry; without it the journal quest is hidden. */
    onJournal: (() -> Unit)? = null,
) {
    val s by vm.state.collectAsStateWithLifecycle()
    val res = LocalContext.current.resources
    LaunchedEffect(Unit) { vm.refresh() }
    val look = LocalLanguage.current
    val hero = s.reading.firstOrNull()

    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = s.refreshing,
        onRefresh = { vm.refresh(pulled = true) },
        modifier = Modifier.fillMaxSize(),
    ) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 32.dp)) {
        item {
            val name = s.me?.displayName?.trim()?.substringBefore(' ').orEmpty()
            val hasMascot = rememberArt("mascot_wave") != null
            val line = summary(s, look.englishName, res)
            ScreenHeader(
                if (name.isNotEmpty() && look.greeting.isNotEmpty()) stringResource(R.string.home_greeting_name, look.greeting, name)
                else stringResource(R.string.tab_home),
                subtitle = if (hasMascot) null else line,
                stacked = name.isNotEmpty(),
            )
            // With the mascot's artwork, it says the day's summary in a speech bubble.
            if (hasMascot && line != null) {
                Row(Modifier.padding(start = 12.dp, end = 20.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    PopIn { Art("mascot_wave", Modifier.size(104.dp)) }
                    Tile(onClick = null, modifier = Modifier.weight(1f).padding(start = 4.dp)) {
                        Text(line, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                    }
                }
            }
        }
        if (!s.loaded) item { TodaySkeleton() }
        item { ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.refresh() }) }

        item {
            Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                if (hero != null) {
                    val chapter = hero.progress?.chapterIndex ?: 0
                    ContinueCard(
                        hero,
                        vm.coverUrl(hero),
                        onRead = { onOpenBook(hero.id, chapter) },
                        onListen = { onListen(hero.id, chapter) },
                        onDetails = { onBookDetails(hero.id) },
                    )
                } else if (showStartCard(s)) {
                    StartCard(look.englishName, onCreate = onCreate, onLibrary = onLibrary)
                }
            }
        }

        s.progress?.let { p -> item { GoalCard(p, Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) } }

        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionHeader(stringResource(R.string.home_practice))
                PlanList(
                    reviewsDue = s.progress?.reviewsDue ?: 0,
                    course = s.course,
                    onReview = onReview,
                    onLesson = { c -> c.nextLesson?.let { onLesson(c.language, c.level, it.unitIndex, it.lessonIndex) } },
                    onTutor = { onTutor("new") },
                    onJournal = onJournal,
                )
            }
        }

        val more = s.reading.drop(1) + s.unread
        if (more.isNotEmpty() || s.writing.isNotEmpty()) {
            item {
                SectionHeader(
                    stringResource(R.string.home_on_your_shelf),
                    Modifier.padding(horizontal = 20.dp),
                    action = stringResource(R.string.tab_library),
                    onAction = onLibrary,
                )
            }
            item {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    items(s.writing, key = { "w" + it.id }) { b ->
                        ShelfBook(b, vm.coverUrl(b), b.generation.describe() ?: stringResource(R.string.home_preparing)) { onBookDetails(b.id) }
                    }
                    items(more, key = { it.id }) { b ->
                        val audio = stringResource(R.string.home_audio)
                        val sub = b.progress?.let { stringResource(R.string.home_percent_read, (it.percent * 100).toInt()) }
                            ?: listOf(b.level, if (b.hasAudio) audio else "").filter { it.isNotBlank() }.joinToString(" · ")
                        ShelfBook(b, vm.coverUrl(b), sub) { onBookDetails(b.id) }
                    }
                    item { NewStoryTile(onCreate) }
                }
            }
        }

        item {
            Column(Modifier.padding(horizontal = 20.dp)) {
                SectionHeader(stringResource(R.string.home_look_up))
                Tile(onClick = onTranslate, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.home_translate_explain), style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.home_translate_explain_body, look.englishName),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    }
}

private fun summary(s: HomeState, language: String, res: Resources): String? {
    if (!s.loaded || s.me == null || language.isBlank()) return null
    val due = s.progress?.reviewsDue ?: 0
    val book = s.reading.firstOrNull()
    return when {
        book != null && due > 0 -> res.getQuantityString(R.plurals.home_summary_due_and_book, due, due, book.title)
        book != null -> res.getString(R.string.home_summary_book, book.title)
        due > 0 -> res.getQuantityString(R.plurals.home_summary_due, due, due)
        s.booksFailed -> null // the shelf didn't load; don't suggest a first book
        else -> res.getString(R.string.home_summary_start, language)
    }
}

@Composable
private fun TodaySkeleton() {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                com.talegloss.app.ui.components.Skeleton(Modifier.width(104.dp).aspectRatio(2f / 3f))
                com.talegloss.app.ui.components.SkeletonLines(4, Modifier.weight(1f).padding(top = 8.dp))
            }
        }
        com.talegloss.app.ui.components.SkeletonLines(2, Modifier.fillMaxWidth(0.7f))
        com.talegloss.app.ui.components.Skeleton(Modifier.fillMaxWidth().height(150.dp), MaterialTheme.shapes.large)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContinueCard(book: BookDto, coverUrl: String?, onRead: () -> Unit, onListen: () -> Unit, onDetails: () -> Unit) {
    val p = book.progress
    Tile(onClick = onDetails, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            BookCover(book.title, book.author, coverUrl, Modifier.width(104.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.home_continue_reading), style = MaterialTheme.typography.labelLarge, color = LocalCandy.current.accentText)
                Text(book.title, style = TaleType.bookTitle, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(R.string.home_chapter_of, (p?.chapterIndex ?: 0) + 1, book.chapterCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ChunkyProgress(p?.percent ?: 0f, Modifier.padding(vertical = 4.dp), height = 12.dp)
                Spacer(Modifier.weight(1f))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRead, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.home_read), maxLines = 1) }
                    if (book.hasAudio) {
                        FilledTonalButton(onClick = onListen, modifier = Modifier.heightIn(min = 44.dp)) {
                            Icon(Icons.Filled.Headphones, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(stringResource(R.string.home_listen), maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StartCard(language: String, onCreate: () -> Unit, onLibrary: () -> Unit) {
    Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.home_first_book_title, language), style = MaterialTheme.typography.headlineSmall)
            Text(
                stringResource(R.string.home_first_book_body),
                style = MaterialTheme.typography.bodyMedium,
            )
            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCreate, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.home_write_story)) }
                OutlinedButton(onClick = onLibrary, modifier = Modifier.heightIn(min = 44.dp)) { Text(stringResource(R.string.home_free_classics)) }
            }
        }
    }
}

/** Today's goal: a fat glossy bar that fills as points come in, and turns green when it's done. */
@Composable
private fun GoalCard(p: LearningProgressDto, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val done = p.dailyGoal > 0 && p.todayXp >= p.dailyGoal
    val fraction = if (p.dailyGoal > 0) p.todayXp.toFloat() / p.dailyGoal else 0f
    Tile(onClick = null, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(candy.sun), contentAlignment = Alignment.Center) {
                    if (rememberArt("star") != null) Art("star", Modifier.size(28.dp))
                    else Icon(Icons.Filled.Star, contentDescription = null, tint = candy.onSun, modifier = Modifier.size(22.dp))
                }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(
                        stringResource(if (done) R.string.home_goal_reached else R.string.home_goal),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val streak = pluralStringResource(R.plurals.common_streak_days, p.streakDays, p.streakDays)
                    val words = pluralStringResource(R.plurals.home_words_known, p.wordsKnown, p.wordsKnown)
                    val bits = buildList {
                        if (p.streakDays > 0) add(streak)
                        if (p.wordsKnown > 0) add(words)
                    }
                    if (bits.isNotEmpty()) {
                        Text(bits.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(
                    stringResource(R.string.home_goal_progress, p.todayXp, p.dailyGoal),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (done) candy.correct else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ChunkyProgress(fraction, color = if (done) candy.correct else candy.sun)
        }
    }
}

/** The day's practice as quests, each with its own colour so they're easy to tell apart. */
@Composable
private fun PlanList(
    reviewsDue: Int,
    course: CourseDto?,
    onReview: () -> Unit,
    onLesson: (CourseDto) -> Unit,
    onTutor: () -> Unit,
    onJournal: (() -> Unit)?,
) {
    val candy = LocalCandy.current
    // White on the light candy colours, dark ink on their lighter night versions.
    val onCandy = if (LocalDark.current) candy.onAccent else androidx.compose.ui.graphics.Color.White
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val next = course?.nextLesson
        if (course != null && next != null) {
            Quest(
                Icons.Filled.School, candy.accent, candy.accentEdge, candy.onAccent,
                stringResource(R.string.home_next_lesson),
                stringResource(R.string.home_lesson_unit, next.title, next.unitIndex + 1),
                onClick = { onLesson(course) },
            )
        }
        Quest(
            Icons.Filled.Style, candy.sun, candy.sunEdge, candy.onSun,
            stringResource(R.string.home_review_words),
            if (reviewsDue > 0) pluralStringResource(R.plurals.home_ready_now, reviewsDue, reviewsDue)
            else stringResource(R.string.home_nothing_due),
            badge = reviewsDue.takeIf { it > 0 }?.toString(),
            onClick = onReview,
        )
        Quest(
            Icons.Filled.Mic, candy.gem, candy.gemEdge, onCandy,
            stringResource(R.string.home_talk_tutor),
            stringResource(R.string.home_talk_tutor_sub),
            onClick = onTutor,
        )
        if (onJournal != null) {
            Quest(
                Icons.Filled.EditNote, candy.violet, candy.violetEdge, onCandy,
                stringResource(R.string.home_journal),
                stringResource(R.string.home_journal_sub),
                onClick = onJournal,
            )
        }
    }
}

@Composable
private fun Quest(
    icon: ImageVector,
    color: androidx.compose.ui.graphics.Color,
    edge: androidx.compose.ui.graphics.Color,
    onColor: androidx.compose.ui.graphics.Color,
    title: String,
    sub: String,
    onClick: () -> Unit,
    badge: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Tile(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Chunky(face = color, edge = edge, radius = 14.dp, lip = 3.dp, modifier = Modifier.size(width = 48.dp, height = 51.dp)) {
                Icon(icon, contentDescription = null, tint = onColor, modifier = Modifier.size(26.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(sub, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (badge != null) {
                // error/onError track candy.wrong in both themes: white on red by day, dark on the
                // lighter night red (white there is only about 2.3:1).
                Box(Modifier.clip(RoundedCornerShape(10.dp)).background(colors.error).padding(horizontal = 8.dp, vertical = 3.dp)) {
                    Text(badge, style = MaterialTheme.typography.labelMedium, color = colors.onError)
                }
            } else {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ShelfBook(book: BookDto, coverUrl: String?, sub: String, onClick: () -> Unit) {
    Surface(onClick = onClick, color = androidx.compose.ui.graphics.Color.Transparent, modifier = Modifier.width(120.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BookCover(book.title, book.author, coverUrl, Modifier.fillMaxWidth())
            Text(book.title, style = TaleType.bookTitleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (sub.isNotBlank()) {
                Text(sub, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** The last spot on the shelf: a tinted key, the same size as a cover, that starts a new story. */
@Composable
private fun NewStoryTile(onClick: () -> Unit) {
    Tile(onClick = onClick, tonal = true, modifier = Modifier.width(120.dp).aspectRatio(2f / 3f)) {
        Column(
            Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(LocalCandy.current.accent),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Add, contentDescription = null, tint = LocalCandy.current.onAccent)
            }
            Spacer(Modifier.height(10.dp))
            Text(
                stringResource(R.string.home_new_story),
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
}
