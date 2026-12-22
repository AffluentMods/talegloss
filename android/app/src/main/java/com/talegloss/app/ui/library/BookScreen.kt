package com.talegloss.app.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.ChapterInfoDto
import com.talegloss.app.data.api.NarratorDto
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.HeroButton
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.OverflowMenu
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.WhiteStatusBarIcons
import com.talegloss.app.ui.home.minutesFor
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

@Composable
fun BookScreen(onBack: () -> Unit, onRead: (String, Int) -> Unit, onListen: (String, Int) -> Unit, vm: BookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.setVisible(true)
        onPauseOrDispose { vm.setVisible(false) }
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }
    val b = s.book
    val list = rememberLazyListState()
    // Once the coloured top has scrolled away, a plain bar with the title takes its place.
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val candy = LocalCandy.current
    WhiteStatusBarIcons(b != null && !scrolled)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list) {
            if (b == null) {
                item {
                    Column(Modifier.statusBarsPadding()) {
                        BackHeader("", onBack)
                        if (s.error != null) ErrorNote(s.error, Modifier.padding(20.dp), onRetry = { vm.load() })
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                    }
                }
            } else {
                item(key = "top") { Top(b, vm.coverUrl(), onBack, onRead, onListen) { confirmDelete = true } }
                item(key = "about") { About(b, s.error, s.narrators, vm) }
                items(b.chapters, key = { it.index }) { ch -> ChapterRow(b, ch) { onRead(b.id, ch.index) } }
                item(key = "end") { Bookmarks(b, onRead) }
                item(key = "inset") { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
            }
        }
        // Keeps the clock readable while the coloured top scrolls under it.
        if (b != null && !scrolled) Spacer(Modifier.fillMaxWidth().background(candy.hero).statusBarsPadding())
        if (b != null && scrolled) {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column {
                    BackHeader(b.title, onBack, Modifier.statusBarsPadding()) { BookMenu { confirmDelete = true } }
                    HorizontalDivider(color = candy.line)
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.library_delete_title)) },
            text = { Text(stringResource(R.string.library_delete_body)) },
            confirmButton = {
                TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(stringResource(R.string.library_delete_confirm), color = candy.onWrongTint) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_keep_it), color = candy.accentText) } },
        )
    }
}

@Composable
private fun BookMenu(onDelete: () -> Unit) = OverflowMenu(listOf(stringResource(R.string.library_delete_book) to onDelete))

/** The cover, what the book is, and the two ways into it, on the language's colour. */
@Composable
private fun Top(
    b: BookDetailDto,
    coverUrl: String?,
    onBack: () -> Unit,
    onRead: (String, Int) -> Unit,
    onListen: (String, Int) -> Unit,
    onDelete: () -> Unit,
) {
    val candy = LocalCandy.current
    val p = b.progress
    Surface(color = candy.hero, contentColor = candy.onHero, shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                Spacer(Modifier.weight(1f))
                BookMenu(onDelete)
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                BookCover(b.title, b.author, coverUrl, Modifier.width(124.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(b.title, style = TaleType.bookTitle.copy(fontSize = 25.sp, lineHeight = 31.sp, localeList = LocalLanguage.current.locale), modifier = Modifier.semantics { heading() })
                    if (b.author.isNotBlank() && b.kind != "original") Text(readableAuthor(b.author), style = MaterialTheme.typography.bodyMedium)
                    val facts = listOfNotNull(
                        b.level.takeIf { it.isNotBlank() }?.let { stringResource(R.string.library_level, it) },
                        words(b.wordCount).takeIf { b.wordCount > 0 },
                    )
                    val small = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold)
                    if (facts.isNotEmpty()) Text(facts.joinToString(", "), style = small)
                    if (b.hasAudio) Text(stringResource(if (b.narration.mode == "dialogue") R.string.book_narrated_voices else R.string.library_narrated), style = small)
                }
            }
            // Nothing to read until the first chapter exists.
            if (b.chapters.isNotEmpty()) {
                Row(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val at = p?.chapterIndex ?: 0
                    HeroButton(onClick = { onRead(b.id, at) }, modifier = Modifier.weight(1f)) {
                        Text(if (p == null) stringResource(R.string.home_start_reading) else stringResource(R.string.library_continue_chapter, at + 1), textAlign = TextAlign.Center)
                    }
                    if (b.hasAudio) {
                        HeroButton(onClick = { onListen(b.id, at) }, main = false) {
                            Icon(Icons.Outlined.Headphones, contentDescription = null, modifier = Modifier.size(20.dp))
                            Text(stringResource(R.string.home_listen), modifier = Modifier.padding(start = 8.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun About(b: BookDetailDto, error: String?, narrators: List<NarratorDto>, vm: BookViewModel) {
    val candy = LocalCandy.current
    Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        generationStatus(b.generation)?.let { status ->
            Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val stopped = b.generation.stage == "stopped"
                    Text(stringResource(if (stopped) R.string.library_writing_stopped else R.string.library_writing_book), style = MaterialTheme.typography.titleMedium)
                    if (b.generation.active) {
                        val total = b.generation.chaptersTotal
                        if (total > 0) ChunkyProgress(b.generation.chaptersWritten.toFloat() / total) else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    if (b.generation.active) Text(stringResource(R.string.library_writing_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (stopped) Button(onClick = vm::resume) { Text(stringResource(R.string.library_resume_writing)) }
                }
            }
        }
        ErrorNote(error)
        if (b.description.isNotBlank()) {
            var full by rememberSaveable { mutableStateOf(false) }
            var cut by remember { mutableStateOf(false) }
            Column {
                Text(
                    b.description,
                    style = TaleType.study.copy(fontSize = 17.sp, lineHeight = 25.sp),
                    maxLines = if (full) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!full) cut = it.hasVisualOverflow },
                )
                if (cut && !full) {
                    TextButton(onClick = { full = true }, contentPadding = PaddingValues(horizontal = 0.dp)) { Text(stringResource(R.string.book_read_more), color = candy.accentText) }
                }
            }
        }
        if (b.chapters.isNotEmpty()) Narration(b, narrators, onNarrate = vm::narrate)
    }
}

/** How a book gets its narration. Once it has one, the Listen button at the top is enough. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Narration(b: BookDetailDto, narrators: List<NarratorDto>, onNarrate: (String, String) -> Unit) {
    var narrator by remember(narrators) { mutableStateOf(narrators.firstOrNull()?.id) }
    var voices by remember { mutableStateOf(b.kind == "original") }
    var open by rememberSaveable { mutableStateOf(false) }
    val n = b.narration
    val narrating = n.status == "queued" || n.status == "narrating"
    if (narrating) {
        Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.library_narrating), style = MaterialTheme.typography.titleSmall)
                ChunkyProgress(if (b.chapterCount > 0) n.chaptersDone.size.toFloat() / b.chapterCount else 0f)
                Text(
                    pluralStringResource(R.plurals.library_narration_progress, b.chapterCount, n.chaptersDone.size, b.chapterCount),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        return
    }
    if (b.hasAudio || narrators.isEmpty()) return
    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            ListRow(
                stringResource(R.string.library_make_audiobook),
                sub = stringResource(R.string.library_audiobook_hint),
                onClick = { open = !open },
                divider = false,
                start = { IconWell(Icons.Outlined.Headphones) },
                end = { Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null) },
            )
            AnimatedVisibility(open) {
                Column(Modifier.padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        narrators.forEach { v -> ChoiceChip(selected = narrator == v.id, onClick = { narrator = v.id }, label = { Text(v.label) }) }
                    }
                    if (b.kind == "original") SettingSwitch(stringResource(R.string.library_voice_per_character), voices, { voices = it })
                    Button(onClick = { narrator?.let { onNarrate(it, if (voices) "dialogue" else "narrator") } }, enabled = narrator != null, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.library_narrate))
                    }
                }
            }
        }
    }
}

@Composable
private fun ChapterRow(b: BookDetailDto, ch: ChapterInfoDto, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val at = b.progress?.chapterIndex
    val current = ch.index == at
    val finished = (b.progress?.percent ?: 0f) >= 0.98f
    val left = if (current) wordsLeft(b, ch) else 0
    val done = finished || (at != null && ch.index < at)
    val marks = b.bookmarks.count { it.chapterIndex == ch.index }
    val minutes = stringResource(R.string.book_minutes, minutesFor(ch.wordCount))
    val state = when {
        done -> stringResource(R.string.book_chapter_read)
        left in 1 until ch.wordCount -> stringResource(R.string.book_minutes_left, minutesFor(left))
        else -> minutes
    }
    val note = if (marks > 0) "$state, " + pluralStringResource(R.plurals.book_bookmarks, marks, marks) else state
    Column(Modifier.padding(horizontal = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (current && !finished) candy.accentTint else Color.Transparent)
                .clickable(role = Role.Button, onClick = onClick)
                .heightIn(min = 58.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "${ch.index + 1}",
                style = MaterialTheme.typography.titleSmall,
                color = if (current) candy.accentText else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.widthIn(min = 36.dp).padding(end = 8.dp),
            )
            Text(if (ch.title == "${ch.index + 1}") stringResource(R.string.reader_chapter, ch.index + 1) else ch.title, style = TaleType.study.copy(fontSize = 18.sp, lineHeight = 24.sp, localeList = LocalLanguage.current.locale), modifier = Modifier.weight(1f))
            Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End, modifier = Modifier.padding(start = 10.dp).widthIn(max = 130.dp))
        }
        if (!current && ch.index + 1 != at) HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun Bookmarks(b: BookDetailDto, onRead: (String, Int) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        if (b.bookmarks.isNotEmpty()) {
            SectionHeader(stringResource(R.string.library_bookmarks))
            b.bookmarks.forEachIndexed { i, m ->
                ListRow(
                    m.excerpt,
                    sub = stringResource(R.string.reader_chapter, m.chapterIndex + 1),
                    onClick = { onRead(b.id, m.chapterIndex) },
                    titleStyle = TaleType.study.copy(fontSize = 17.sp, lineHeight = 24.sp),
                    divider = i < b.bookmarks.lastIndex,
                )
            }
        }
        if (b.license.isNotBlank()) {
            Text(b.license, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp))
        }
    }
}

/** "1,234 words", with the count grouped for the reader's locale. */
@Composable
private fun words(count: Int): String =
    pluralStringResource(R.plurals.library_words, count, java.text.NumberFormat.getIntegerInstance().format(count))

/** Words left in the chapter the reader is in. Progress counts chapters as equal shares of the book. */
internal fun wordsLeft(b: BookDetailDto, ch: ChapterInfoDto): Int {
    val into = (b.progress?.percent ?: 0f) * b.chapterCount - ch.index
    return ((1f - into.coerceIn(0f, 1f)) * ch.wordCount).toInt()
}
