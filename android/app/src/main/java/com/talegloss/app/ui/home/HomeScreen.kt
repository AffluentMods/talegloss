package com.talegloss.app.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.School
import androidx.compose.material.icons.outlined.Style
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.talegloss.app.data.OfflineStore
import com.talegloss.app.data.Outbox
import com.talegloss.app.ui.components.OfflineNote
import com.talegloss.app.widget.TodayWidgetUpdater
import dagger.Lazy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.BooksRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.BookDto
import com.talegloss.app.data.api.ConversationDto
import com.talegloss.app.data.api.CourseDto
import com.talegloss.app.data.api.ExcerptDto
import com.talegloss.app.data.api.LearningProgressDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.language
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.CEFR
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.Hero
import com.talegloss.app.ui.components.HeroButton
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.ScreenHeader
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Skeleton
import com.talegloss.app.ui.library.BookCover
import com.talegloss.app.ui.theme.LocalCandy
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
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch

data class HomeState(
    val me: MeDto? = null,
    val language: String? = null,
    val progress: LearningProgressDto? = null,
    val reading: List<BookDto> = emptyList(),
    val unread: List<BookDto> = emptyList(),
    val writing: List<BookDto> = emptyList(),
    val course: CourseDto? = null,
    /** The passage to show for [featured], and the book it belongs to. */
    val excerpt: ExcerptDto? = null,
    val excerptOf: String? = null,
    /** A few of the words waiting for review. */
    val dueWords: List<String> = emptyList(),
    val lastChat: ConversationDto? = null,
    val loaded: Boolean = false,
    /** The book list couldn't be fetched, so an empty shelf means "unknown", not "no books yet". */
    val booksFailed: Boolean = false,
    val refreshing: Boolean = false,
    val error: String? = null,
    val offline: Boolean = false,
    /** Finished work not sent yet. */
    val waiting: Int = 0,
) {
    val level: String? get() = me?.languages?.firstOrNull { it.language == language }?.cefrLevel

    /** The book at the top of Today: the one being read, else the best one to start. */
    val featured: BookDto? get() = reading.firstOrNull() ?: bookForLevel(unread, level)
}

/** The rest of Today, kept so it opens the same without a connection. */
@Serializable
internal data class SavedToday(val course: CourseDto? = null, val dueWords: List<String> = emptyList(), val lastChat: ConversationDto? = null)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val account: AccountRepository,
    private val books: BooksRepository,
    private val learning: LearningRepository,
    private val store: OfflineStore,
    private val outbox: Outbox,
    private val widget: Lazy<TodayWidgetUpdater>,
) : ViewModel() {
    private val _state = MutableStateFlow(HomeState())
    val state: StateFlow<HomeState> = _state
    private var job: Job? = null
    private var loading: String? = null

    init {
        // Reload whenever the learner switches language, unless that language is what is loading.
        viewModelScope.launch {
            account.profile.filterNotNull().map { it.language }.distinctUntilChanged().collect { code ->
                if (job?.isActive != true || loading != null && loading != code) refresh()
            }
        }
        viewModelScope.launch { books.offline.collect { off -> _state.update { it.copy(offline = off) } } }
        viewModelScope.launch { outbox.pending.collect { n -> _state.update { it.copy(waiting = n) } } }
    }

    /** Called each time Today comes on screen. At launch the first load is already going. */
    fun shown() {
        if (job?.isActive != true) refresh()
    }

    fun refresh(pulled: Boolean = false): Job {
        // The newest load wins: a slow answer for the last language never lands under the new one.
        job?.cancel()
        loading = null
        return viewModelScope.launch { load(pulled) }.also { job = it }
    }

    private suspend fun load(pulled: Boolean) {
        if (pulled) _state.update { it.copy(refreshing = true) }
        try {
            val me = account.profile.value ?: account.me()
            val lang = me.language
            loading = lang
            _state.update {
                // Another language: nothing of the old one may stay on screen while the new one loads.
                if (it.language != null && it.language != lang) HomeState(me = me, language = lang, refreshing = it.refreshing, offline = it.offline, waiting = it.waiting)
                else it.copy(me = me, language = lang, error = null)
            }
            val saved = withContext(Dispatchers.IO) { store.load("today-$lang", SavedToday.serializer()) }
            coroutineScope {
                val all = async { runCatching { books.books() } }
                val progress = async { quiet { books.learningProgress(lang) } }
                val course = async { quiet { learning.course(lang) } }
                val due = async { quiet { learning.reviewQueue(lang) } }
                val chats = async { quiet { learning.conversations() } }
                val fetched = all.await()
                val failure = fetched.exceptionOrNull()
                if (failure != null && failure !is UserFacingException) throw failure
                val list = fetched.getOrNull()
                val points = progress.await()
                val recent = chats.await()
                val today = SavedToday(
                    course = course.await() ?: saved?.course,
                    dueWords = due.await()?.cards?.take(3)?.map { it.term } ?: saved?.dueWords.orEmpty(),
                    lastChat = if (recent != null) recent.filter { c -> c.language == lang }.maxByOrNull { c -> c.updatedAt } else saved?.lastChat,
                )
                _state.update {
                    val shelf = list?.let { l -> shelves(l, lang) }
                    it.copy(
                        // On failure keep what was showing rather than an empty shelf.
                        reading = shelf?.reading ?: it.reading,
                        unread = shelf?.unread ?: it.unread,
                        writing = shelf?.writing ?: it.writing,
                        booksFailed = list == null,
                        error = failure?.message ?: it.error,
                        progress = points ?: it.progress,
                        course = today.course,
                        dueWords = today.dueWords,
                        lastChat = today.lastChat,
                        loaded = true,
                    )
                }
                withContext(Dispatchers.IO) { store.save("today-$lang", SavedToday.serializer(), today) }
            }
            widget.get().refresh()
            // The book's own words arrive last; the panel shows its title until then.
            _state.value.featured?.let { b ->
                quiet { books.excerpt(b.id) }?.let { x -> _state.update { it.copy(excerpt = x, excerptOf = b.id) } }
            }
        } catch (e: UserFacingException) {
            _state.update { it.copy(error = e.message, loaded = true) }
        } finally {
            // Replaced by a newer load: the spinner is that one's to stop.
            if (currentCoroutineContext().isActive) _state.update { it.copy(refreshing = false) }
        }
    }

    /** Parts Today can do without. */
    private suspend fun <T> quiet(call: suspend () -> T): T? = try {
        call()
    } catch (_: UserFacingException) {
        null
    }

    fun coverUrl(b: BookDto): String? = books.coverUrl(b.id, b.hasCover, b.coverPath)
}

internal data class Shelves(val reading: List<BookDto>, val unread: List<BookDto>, val writing: List<BookDto>)

internal fun shelves(all: List<BookDto>, language: String?): Shelves {
    val mine = all.filter { language == null || it.language == language }
    val ready = mine.filter { it.status == "ready" }
    return Shelves(
        reading = ready.filter { b -> b.progress != null && !b.progress.atEnd }.sortedByDescending { it.progress?.updatedAt.orEmpty() },
        unread = ready.filter { b -> b.progress == null },
        writing = mine.filter { b -> b.status == "processing" || b.generation.active },
    )
}

/** The "first book" card is only true when the list loaded and really is empty. */
internal fun showStartCard(s: HomeState): Boolean =
    s.loaded && s.me != null && !s.booksFailed && s.reading.isEmpty() && s.unread.isEmpty() && s.writing.isEmpty()

/** The unread book closest to [level], never harder when an easier or equal one exists. */
internal fun bookForLevel(books: List<BookDto>, level: String?): BookDto? {
    val mine = CEFR.indexOf(level).coerceAtLeast(0)
    fun rank(b: BookDto): Int {
        val at = CEFR.indexOf(b.level.take(2))
        return when {
            at < 0 -> 50
            at <= mine -> mine - at
            else -> 10 + at - mine
        }
    }
    return books.minByOrNull(::rank)
}

/** Reading time at a learner's pace, never less than a minute. */
internal fun minutesFor(words: Int): Int = ((words + 119) / 120).coerceAtLeast(1)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onOpenBook: (String, Int) -> Unit,
    onListen: (String, Int) -> Unit,
    onBookDetails: (String) -> Unit,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    onLibrary: () -> Unit,
    onCreate: () -> Unit,
    onTalk: () -> Unit,
    onOpenChat: (String) -> Unit,
    vm: HomeViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.shown() }
    val look = LocalLanguage.current
    val name = s.me?.displayName?.trim()?.substringBefore(' ').orEmpty()
    val book = s.featured
    val started = book?.progress != null
    PullToRefreshBox(isRefreshing = s.refreshing, onRefresh = { vm.refresh(pulled = true) }, modifier = Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
            item(key = "header") {
                ScreenHeader(
                    if (name.isNotEmpty() && look.greeting.isNotEmpty()) stringResource(if (look.unspaced) R.string.home_greeting_name_cjk else R.string.home_greeting_name, look.greeting, name)
                    else stringResource(R.string.tab_home),
                    // The mascot looks over the top of the panel below, which is drawn after it.
                    trailing = {
                        Box(Modifier.width(104.dp).height(60.dp).offset(y = 6.dp).wrapContentHeight(Alignment.Top, unbounded = true)) {
                            Art(if (started) "mascot_read" else "mascot_wave", Modifier.size(104.dp))
                        }
                    },
                )
            }
            item(key = "hero") {
                Box(Modifier.padding(horizontal = 12.dp)) {
                    when {
                        !s.loaded && book == null -> Skeleton(Modifier.fillMaxWidth().height(280.dp), RoundedCornerShape(28.dp))
                        book != null -> BookHero(
                            book,
                            s.excerpt?.takeIf { s.excerptOf == book.id },
                            vm.coverUrl(book),
                            onRead = { onOpenBook(book.id, book.progress?.chapterIndex ?: 0) },
                            onListen = { onListen(book.id, book.progress?.chapterIndex ?: 0) },
                            onDetails = { onBookDetails(book.id) },
                            onOthers = onLibrary,
                        )
                        s.booksFailed -> Unit
                        else -> StartHero(look.englishName, first = showStartCard(s), onCreate = onCreate, onLibrary = onLibrary)
                    }
                }
            }
            item(key = "error") {
                Column(Modifier.padding(horizontal = 20.dp)) {
                    if (s.offline) OfflineNote(Modifier.padding(top = 12.dp))
                    if (s.offline && s.waiting > 0) {
                        Text(stringResource(R.string.offline_waiting), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                    }
                    ErrorNote(s.error, Modifier.padding(top = 12.dp), onRetry = { vm.refresh() })
                }
            }
            items(s.writing, key = { "w-" + it.id }) { b ->
                ListRow(
                    b.title,
                    Modifier.padding(horizontal = 20.dp),
                    sub = b.generation.describe() ?: stringResource(R.string.home_preparing),
                    onClick = { onBookDetails(b.id) },
                    divider = false,
                    start = { CircularProgressIndicator(Modifier.padding(horizontal = 10.dp).size(26.dp), strokeWidth = 3.dp) },
                )
            }
            if (s.loaded) {
                item(key = "practice") {
                    Practice(s, started, onReview, onLesson, onTalk, onOpenChat, onCreate, Modifier.padding(horizontal = 20.dp))
                }
            }
        }
    }
}

/** The book to read now, showing the very sentence the reader stopped at, or the story's opening. */
@Composable
private fun BookHero(
    book: BookDto,
    excerpt: ExcerptDto?,
    coverUrl: String?,
    onRead: () -> Unit,
    onListen: () -> Unit,
    onDetails: () -> Unit,
    onOthers: () -> Unit,
) {
    val candy = LocalCandy.current
    val look = LocalLanguage.current
    val p = book.progress
    Hero(onClick = onDetails) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (p != null) R.string.home_stopped_here else R.string.home_at_your_level),
                    style = MaterialTheme.typography.labelLarge,
                )
                Text(
                    excerpt?.text?.ifBlank { null } ?: book.title,
                    style = TaleType.study.copy(fontSize = 21.sp, lineHeight = 29.sp, localeList = look.locale),
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BookCover(book.title, book.author, coverUrl, Modifier.width(96.dp))
        }
        Spacer(Modifier.height(16.dp))
        if (p != null) {
            ChunkyProgress(p.percent, color = Color.White, track = candy.heroWell)
            Spacer(Modifier.height(8.dp))
        }
        val chapter = stringResource(R.string.home_chapter_of, (p?.chapterIndex ?: 0) + 1, book.chapterCount)
        val left = excerpt?.wordsLeft?.takeIf { it > 0 }?.let { minutesFor(it) }
        Text(
            when {
                p == null -> listOf(book.level, pluralStringResource(R.plurals.home_chapters, book.chapterCount, book.chapterCount))
                    .filter { it.isNotBlank() }.joinToString(", ")
                left != null -> pluralStringResource(R.plurals.home_chapter_left, left, chapter, left)
                else -> chapter
            },
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold),
        )
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroButton(onClick = onRead, modifier = Modifier.weight(1f)) {
                Text(stringResource(if (p != null) R.string.home_keep_reading else R.string.home_start_reading), textAlign = TextAlign.Center)
            }
            if (p == null) {
                HeroButton(onClick = onOthers, main = false) { Text(stringResource(R.string.home_others)) }
            } else if (book.hasAudio) {
                HeroButton(onClick = onListen, main = false) {
                    Icon(Icons.Outlined.Headphones, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.home_listen), maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}

/** No book to open: a story can be written, or a classic picked. */
@Composable
private fun StartHero(language: String, first: Boolean, onCreate: () -> Unit, onLibrary: () -> Unit) {
    Hero {
        Text(
            stringResource(if (first) R.string.home_first_book_title else R.string.home_next_book_title, language),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(stringResource(R.string.home_first_book_body), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HeroButton(onClick = onCreate, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.home_write_story), textAlign = TextAlign.Center) }
            HeroButton(onClick = onLibrary, main = false) { Text(stringResource(if (first) R.string.home_free_classics else R.string.tab_library)) }
        }
    }
}

/** What to do after reading: today's points, then the three kinds of practice as plain rows. */
@Composable
private fun Practice(
    s: HomeState,
    started: Boolean,
    onReview: () -> Unit,
    onLesson: (String, String, Int, Int) -> Unit,
    onTalk: () -> Unit,
    onOpenChat: (String) -> Unit,
    onCreate: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = s.progress
    val course = s.course
    val fresh = p == null || (p.wordsTotal == 0 && p.lessonsCompleted == 0 && !started)
    Column(modifier) {
        SectionHeader(stringResource(if (fresh) R.string.home_start_another_way else R.string.home_then_practice))
        if (p != null && !fresh) {
            val done = p.dailyGoal > 0 && p.todayXp >= p.dailyGoal
            // The bar keeps at least a third of the row; long or large text moves below it.
            FlowRow(Modifier.fillMaxWidth().padding(bottom = 6.dp), itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ChunkyProgress(if (p.dailyGoal > 0) p.todayXp.toFloat() / p.dailyGoal else 0f, Modifier.weight(1f).widthIn(min = 110.dp))
                val points = stringResource(if (done) R.string.home_points_done else R.string.home_points, p.todayXp, p.dailyGoal)
                Text(
                    if (p.streakDays > 0) stringResource(R.string.home_points_day, points, p.streakDays) else points,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (fresh) {
            ListRow(
                stringResource(R.string.home_story_for_you),
                sub = stringResource(R.string.home_story_for_you_sub, s.level.orEmpty()),
                onClick = onCreate,
                start = { IconWell(Icons.Outlined.Edit) },
            )
        } else {
            val due = p?.reviewsDue ?: 0
            if (due > 0) {
                ListRow(
                    pluralStringResource(R.plurals.home_review_count, due, due),
                    sub = s.dueWords.joinToString(", ") + if (due > s.dueWords.size && s.dueWords.isNotEmpty()) "…" else "",
                    onClick = onReview,
                    start = { IconWell(Icons.Outlined.Style) },
                )
            }
        }
        val next = course?.nextLesson
        if (course != null && next != null) {
            val firstLesson = course.units.none { u -> u.lessons.any { it.completed } }
            ListRow(
                if (firstLesson) stringResource(R.string.home_first_lesson) else next.title,
                sub = stringResource(R.string.home_lesson_sub, if (firstLesson) next.title else stringResource(R.string.home_next_lesson)),
                onClick = { onLesson(course.language, course.level, next.unitIndex, next.lessonIndex) },
                start = { IconWell(Icons.Outlined.School) },
            )
        }
        val chat = s.lastChat
        ListRow(
            stringResource(R.string.home_talk_tutor),
            sub = if (chat != null && chat.title.isNotBlank()) stringResource(R.string.home_talk_continue, chat.title) else stringResource(R.string.home_talk_tutor_sub),
            onClick = { if (chat != null && chat.title.isNotBlank()) onOpenChat(chat.id) else onTalk() },
            divider = false,
            start = { IconWell(Icons.Outlined.ChatBubbleOutline) },
        )
    }
}
