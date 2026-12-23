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
import androidx.compose.foundation.layout.wrapContentWidth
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
import android.text.format.Formatter
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.DownloadForOffline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.ui.platform.LocalContext
import com.talegloss.app.data.api.BookmarkDto
import com.talegloss.app.data.api.WorkerStatusDto
import com.talegloss.app.offline.Download
import com.talegloss.app.ui.ReaderRoute
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.OfflineNote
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
import com.talegloss.app.ui.components.pageWidth
import com.talegloss.app.ui.components.upToScale
import com.talegloss.app.ui.home.minutesFor
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType

@Composable
fun BookScreen(
    onBack: () -> Unit,
    onRead: (ReaderRoute) -> Unit,
    onSequel: (BookDetailDto) -> Unit,
    vm: BookViewModel = hiltViewModel(),
) {
    val s by vm.state.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) {
        vm.setVisible(true)
        onPauseOrDispose { vm.setVisible(false) }
    }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmStop by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }
    val b = s.book
    val list = rememberLazyListState()
    // Once the coloured top has scrolled away, a plain bar with the title takes its place.
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    val candy = LocalCandy.current
    WhiteStatusBarIcons(b != null && !scrolled)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = list, horizontalAlignment = Alignment.CenterHorizontally) {
            if (b == null) {
                item {
                    Column(Modifier.pageWidth().statusBarsPadding()) {
                        BackHeader("", onBack)
                        if (s.error != null) ErrorNote(s.error, Modifier.padding(20.dp), onRetry = { vm.load() })
                        else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                    }
                }
            } else {
                item(key = "top") { Top(b, vm.coverUrl(), onBack, onRead) { confirmDelete = true } }
                item(key = "about") { About(b, s, vm, onStop = { confirmStop = true }) { onSequel(b) } }
                items(b.chapters, key = { it.index }) { ch -> ChapterRow(b, ch) { onRead(ReaderRoute(b.id, ch.index)) } }
                item(key = "end") { Bookmarks(b, onRead, vm::removeBookmark) }
                item(key = "inset") { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
            }
        }
        // Keeps the clock readable while the coloured top scrolls under it.
        if (b != null && !scrolled) Spacer(Modifier.fillMaxWidth().background(candy.hero).statusBarsPadding())
        if (b != null && scrolled) {
            Surface(color = MaterialTheme.colorScheme.background) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BackHeader(b.title, onBack, Modifier.pageWidth().statusBarsPadding()) { BookMenu(b.title) { confirmDelete = true } }
                    HorizontalDivider(color = candy.line)
                }
            }
        }
    }

    if (confirmStop && b != null) {
        val writing = b.generation.active
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(if (writing) R.string.library_stop_title else R.string.library_stop_narrating)) },
            text = { Text(stringResource(if (writing) R.string.library_stop_body else R.string.library_stop_narrating_body)) },
            confirmButton = {
                TextButton(onClick = { confirmStop = false; vm.stop() }) { Text(stringResource(R.string.library_stop_confirm), color = candy.onWrongTint) }
            },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.library_keep_going), color = candy.accentText) } },
        )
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
private fun BookMenu(title: String, onDelete: () -> Unit) = OverflowMenu(listOf(stringResource(R.string.library_delete_book) to onDelete), name = title)

/** The cover, what the book is, and the two ways into it, on the language's colour. */
@Composable
private fun Top(
    b: BookDetailDto,
    coverUrl: String?,
    onBack: () -> Unit,
    onRead: (ReaderRoute) -> Unit,
    onDelete: () -> Unit,
) {
    val candy = LocalCandy.current
    val p = b.progress
    Surface(color = candy.hero, contentColor = candy.onHero, shape = RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)) {
        Column(Modifier.fillMaxWidth().wrapContentWidth().pageWidth().statusBarsPadding().padding(bottom = 22.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.common_back)) }
                Spacer(Modifier.weight(1f))
                BookMenu(b.title, onDelete)
            }
            Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.Bottom) {
                BookCover(b.title, b.author, coverUrl, Modifier.width(124.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(b.title, style = TaleType.bookTitle.copy(fontSize = 25.sp, lineHeight = 31.sp, localeList = LocalLanguage.current.locale).upToScale(1.35f), modifier = Modifier.semantics { heading() })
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
                    // The end of the last chapter that exists isn't the end while more is being written.
                    val again = p != null && p.atEnd && !b.generation.active && !b.generation.halted
                    HeroButton(onClick = { onRead(if (again) ReaderRoute(b.id, 0, reread = true) else ReaderRoute(b.id, at)) }, modifier = Modifier.weight(1f)) {
                        val label = when {
                            p == null -> stringResource(R.string.home_start_reading)
                            again -> stringResource(R.string.book_read_again)
                            else -> stringResource(R.string.library_continue_chapter, at + 1)
                        }
                        Text(label, textAlign = TextAlign.Center)
                    }
                    if (b.hasAudio) {
                        HeroButton(onClick = { onRead(ReaderRoute(b.id, at, listen = true)) }, main = false) {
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
private fun About(b: BookDetailDto, s: BookState, vm: BookViewModel, onStop: () -> Unit, onSequel: () -> Unit) {
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.pageWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (s.offline) OfflineNote()
        generationStatus(b.generation)?.let { status ->
            Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val halted = b.generation.halted
                    Text(stringResource(if (halted) R.string.library_writing_stopped else R.string.library_writing_book), style = MaterialTheme.typography.titleMedium)
                    if (b.generation.active) {
                        val total = b.generation.chaptersTotal
                        if (total > 0) ChunkyProgress(b.generation.chaptersWritten.toFloat() / total) else LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    if (b.generation.active) {
                        Text(stringResource(R.string.library_writing_hint), style = MaterialTheme.typography.bodySmall, color = soft)
                        FilledTonalButton(onClick = onStop, enabled = !s.busy) { Text(stringResource(R.string.library_stop_writing)) }
                    }
                    if (halted) Button(onClick = { vm.resume() }, enabled = !s.busy) { Text(stringResource(R.string.library_resume_writing)) }
                }
            }
        }
        ErrorNote(s.error)
        if (b.skippedChapters.isNotEmpty()) {
            val n = b.skippedChapters.size
            Text(pluralStringResource(R.plurals.book_skipped, n, n, b.skippedChapters.take(5).joinToString(", ") + if (n > 5) "…" else ""), style = MaterialTheme.typography.bodySmall, color = soft)
        }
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
                    TextButton(onClick = { full = true }, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 0.dp)) { Text(stringResource(R.string.book_read_more), color = candy.accentText) }
                }
            }
        }
        if (b.chapters.isNotEmpty()) {
            Narration(b, s, onNarrate = { n, mode -> vm.narrate(n, mode) }, onStop = onStop)
            KeepOffline(b, s.download, onDownload = vm::download, onRemove = vm::removeDownload)
        }
        if (b.canSequel) {
            ListRow(
                stringResource(R.string.book_sequel),
                sub = stringResource(R.string.book_sequel_sub),
                onClick = onSequel,
                divider = false,
                start = { IconWell(Icons.Outlined.Edit) },
            )
        }
    }
}

/** Keeps the book on the phone: text, meanings, pictures and sound. */
@Composable
private fun KeepOffline(b: BookDetailDto, d: Download?, onDownload: () -> Unit, onRemove: () -> Unit) {
    val context = LocalContext.current
    val candy = LocalCandy.current
    val outdated = d?.outdated(b) == true
    val sub = when {
        d == null -> stringResource(if (b.hasAudio) R.string.download_start_sub_audio else R.string.download_start_sub)
        d.status == Download.Status.Waiting -> stringResource(R.string.download_waiting)
        d.status == Download.Status.Running -> stringResource(R.string.download_running, d.done, d.total)
        d.status == Download.Status.Failed -> d.error ?: stringResource(R.string.download_failed)
        outdated -> stringResource(R.string.download_outdated)
        else -> Formatter.formatShortFileSize(context, d.bytes)
    }
    val fetch = d == null || outdated || d.status == Download.Status.Failed
    Column {
        ListRow(
            stringResource(if (d?.status == Download.Status.Done) R.string.download_done else R.string.download_start),
            sub = sub,
            onClick = if (d == null) onDownload else null,
            divider = false,
            start = { IconWell(if (d?.status == Download.Status.Done) Icons.Outlined.DownloadDone else Icons.Outlined.DownloadForOffline) },
            end = {
                if (d != null && fetch) TextButton(onClick = onDownload) {
                    Text(stringResource(if (outdated) R.string.download_update else R.string.common_try_again), color = candy.accentText)
                }
                if (d != null) TextButton(onClick = onRemove) {
                    Text(stringResource(if (d.busy) R.string.library_stop_confirm else R.string.downloads_remove), color = candy.accentText)
                }
            },
        )
        if (d?.busy == true && d.total > 0) ChunkyProgress(d.done.toFloat() / d.total)
    }
}

/** What the narrator is waiting for, if anything. */
@Composable
private fun PcNote(w: WorkerStatusDto?) {
    if (w == null) return
    Text(
        when {
            !w.pcOnline -> stringResource(R.string.library_pc_off)
            w.waiting > 0 -> pluralStringResource(R.plurals.library_pc_waiting, w.waiting, w.waiting)
            else -> stringResource(R.string.library_pc_on)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** How a book gets its narration. Once all of it has one, the Listen button at the top is enough. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Narration(b: BookDetailDto, s: BookState, onNarrate: (String, String) -> Unit, onStop: () -> Unit) {
    val narrators = s.narrators
    var narrator by remember(narrators) { mutableStateOf(narrators.firstOrNull()?.id) }
    var voices by remember { mutableStateOf(b.hasCast) }
    var open by rememberSaveable { mutableStateOf(false) }
    val n = b.narration
    val total = maxOf(n.chaptersTotal, if (n.active || b.hasAudio) b.chapterCount else 0)
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    if (n.active) {
        Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.library_narrating), style = MaterialTheme.typography.titleSmall)
                ChunkyProgress(if (total > 0) n.ready.toFloat() / total else 0f)
                Text(pluralStringResource(R.plurals.library_narration_progress, total, n.ready, total), style = MaterialTheme.typography.bodySmall, color = soft)
                PcNote(s.worker)
                FilledTonalButton(onClick = onStop, enabled = !s.busy) { Text(stringResource(R.string.library_stop_narrating)) }
            }
        }
        return
    }
    val failed = n.status == "failed" || n.status == "cancelled"
    val missing = (total - n.ready).coerceAtLeast(0)
    // Part of it has sound, or an attempt ended early: say so and offer the rest, in the same voice.
    if (failed || b.hasAudio && n.ready > 0 && missing > 0 && !b.generation.active) {
        Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (failed) Text(stringResource(if (n.status == "failed") R.string.library_narration_failed else R.string.library_narration_cancelled), style = MaterialTheme.typography.titleSmall)
                if (n.status == "failed" && n.error.isNotBlank()) Text(n.error, style = MaterialTheme.typography.bodyMedium)
                if (missing > 0) Text(pluralStringResource(R.plurals.library_narration_missing, missing, missing), style = MaterialTheme.typography.bodySmall, color = soft)
                val voice = n.narrator?.takeIf { it.isNotBlank() } ?: narrator
                Button(onClick = { voice?.let { onNarrate(it, n.mode?.takeIf { m -> m.isNotBlank() } ?: "narrator") } }, enabled = voice != null && !s.busy) {
                    Text(stringResource(if (n.ready > 0) R.string.library_narrate_rest else R.string.common_try_again))
                }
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
                    if (b.hasCast) SettingSwitch(stringResource(R.string.library_voice_per_character), voices, { voices = it })
                    Button(onClick = { narrator?.let { onNarrate(it, if (voices) "dialogue" else "narrator") } }, enabled = narrator != null && !s.busy, modifier = Modifier.fillMaxWidth()) {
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
    val atEnd = b.progress?.atEnd == true
    val left = if (current) wordsLeft(b, ch) else 0
    val done = atEnd || (at != null && ch.index < at) || (b.progress?.finished == true && !current)
    val marks = b.bookmarks.count { it.chapterIndex == ch.index }
    val minutes = stringResource(R.string.book_minutes, minutesFor(ch.wordCount))
    val state = when {
        done -> stringResource(R.string.book_chapter_read)
        left in 1 until ch.wordCount -> stringResource(R.string.book_minutes_left, minutesFor(left))
        else -> minutes
    }
    val note = if (marks > 0) "$state, " + pluralStringResource(R.plurals.book_bookmarks, marks, marks) else state
    Column(Modifier.pageWidth().padding(horizontal = 8.dp)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(if (current && !atEnd) candy.accentTint else Color.Transparent)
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
private fun Bookmarks(b: BookDetailDto, onRead: (ReaderRoute) -> Unit, onRemove: (BookmarkDto) -> Unit) {
    Column(Modifier.pageWidth().padding(horizontal = 20.dp)) {
        if (b.bookmarks.isNotEmpty()) {
            SectionHeader(stringResource(R.string.library_bookmarks))
            b.bookmarks.forEachIndexed { i, m ->
                ListRow(
                    m.excerpt,
                    sub = stringResource(R.string.reader_chapter, m.chapterIndex + 1),
                    onClick = { onRead(ReaderRoute(b.id, m.chapterIndex, sentence = m.sentenceId)) },
                    titleStyle = TaleType.study.copy(fontSize = 17.sp, lineHeight = 24.sp),
                    divider = i < b.bookmarks.lastIndex,
                    end = { OverflowMenu(listOf(stringResource(R.string.book_bookmark_remove) to { onRemove(m) }), name = m.excerpt.take(40)) },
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
