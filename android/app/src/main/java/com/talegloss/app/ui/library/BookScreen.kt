package com.talegloss.app.ui.library

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.data.api.BookDetailDto
import com.talegloss.app.data.api.NarratorDto
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.ProgressTrack
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.Tile
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.TaleType

@Composable
fun BookScreen(onBack: () -> Unit, onRead: (String, Int) -> Unit, vm: BookViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        vm.setVisible(true)
        onPauseOrDispose { vm.setVisible(false) }
    }
    var confirmDelete by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.load() }
    LaunchedEffect(s.deleted) { if (s.deleted) onBack() }

    val b = s.book
    val list = rememberLazyListState()
    // The title joins the pinned header once the cover has scrolled away.
    val scrolled by remember { derivedStateOf { list.firstVisibleItemIndex > 0 } }
    Column(Modifier.fillMaxSize()) {
        BackHeader(if (scrolled) b?.title.orEmpty() else "", onBack) {
            if (b != null) {
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.library_delete_book)) }
            }
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 40.dp)) {
            if (b == null) {
                item {
                    if (s.error != null) ErrorNote(s.error, Modifier.padding(20.dp), onRetry = { vm.load() })
                    else LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
                }
            } else {
                item { Hero(b, vm.coverUrl()) }
                item { Actions(b, s.error, s.narrators, onRead, vm) }
                items(b.chapters, key = { it.index }) { ch ->
                    val current = b.progress?.chapterIndex
                    val done = current != null && ch.index < current
                    Surface(onClick = { onRead(b.id, ch.index) }, color = Color.Transparent) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${ch.index + 1}",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (ch.index == current) LocalCandy.current.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.widthIn(min = 36.dp).padding(end = 8.dp),
                            )
                            Column(Modifier.weight(1f)) {
                                Text(ch.title, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(
                                    words(ch.wordCount).let { words ->
                                        when {
                                            ch.index == current -> stringResource(R.string.library_chapter_reading_now, words)
                                            done -> stringResource(R.string.library_chapter_read, words)
                                            else -> words
                                        }
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (done) Icon(Icons.Filled.Check, contentDescription = null, tint = LocalCandy.current.accentText, modifier = Modifier.size(18.dp))
                        }
                    }
                    HorizontalDivider(Modifier.padding(start = 56.dp, end = 20.dp), color = MaterialTheme.colorScheme.outlineVariant)
                }
                if (b.license.isNotBlank()) {
                    item {
                        Text(
                            b.license,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.library_delete_title)) },
            text = { Text(stringResource(R.string.library_delete_body)) },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.delete() }) { Text(stringResource(R.string.library_delete_confirm)) } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.library_keep_it)) } },
        )
    }
}

@Composable
private fun Hero(b: BookDetailDto, coverUrl: String?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        BookCover(b.title, b.author, coverUrl, Modifier.width(168.dp))
        Spacer(Modifier.height(12.dp))
        Text(b.title, style = TaleType.bookTitle, textAlign = TextAlign.Center)
        if (b.author.isNotBlank()) {
            Text(b.author, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            listOfNotNull(
                b.level.takeIf { it.isNotBlank() }?.let { stringResource(R.string.library_level, it) },
                pluralStringResource(R.plurals.library_chapters, b.chapterCount, b.chapterCount).takeIf { b.chapterCount > 0 },
                words(b.wordCount).takeIf { b.wordCount > 0 },
                stringResource(R.string.library_narrated).takeIf { b.hasAudio },
            ).joinToString(" · "),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Actions(b: BookDetailDto, error: String?, narrators: List<NarratorDto>, onRead: (String, Int) -> Unit, vm: BookViewModel) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        generationStatus(b.generation)?.let { status ->
            Tile(onClick = null, tonal = true, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(if (b.generation.stage == "stopped") R.string.library_writing_stopped else R.string.library_writing_book), style = MaterialTheme.typography.titleSmall)
                    if (b.generation.active) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(status, style = MaterialTheme.typography.bodyMedium)
                    if (b.generation.active) {
                        Text(
                            stringResource(R.string.library_writing_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (b.generation.stage == "stopped") OutlinedButton(onClick = vm::resume) { Text(stringResource(R.string.library_resume_writing)) }
                }
            }
        }
        ErrorNote(error)
        val p = b.progress
        // Nothing to read or narrate until the first chapter exists.
        if (b.chapters.isNotEmpty()) {
            Button(
                onClick = { onRead(b.id, p?.chapterIndex ?: 0) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(if (p == null) stringResource(R.string.library_start_reading) else stringResource(R.string.library_continue_chapter, p.chapterIndex + 1)) }
        }
        if (p != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ProgressTrack(p.percent, Modifier.weight(1f))
                Text(
                    stringResource(R.string.library_percent_read, (p.percent * 100).toInt()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
        }
        if (b.description.isNotBlank()) {
            Text(b.description, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
        }
        if (b.chapters.isNotEmpty()) ListenSection(b, narrators, onNarrate = vm::narrate)
        if (b.bookmarks.isNotEmpty()) {
            SectionHeader(stringResource(R.string.library_bookmarks))
            b.bookmarks.forEach { m ->
                Tile(onClick = { onRead(b.id, m.chapterIndex) }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(stringResource(R.string.reader_chapter, m.chapterIndex + 1), style = MaterialTheme.typography.labelMedium, color = LocalCandy.current.accentText)
                        Text(m.excerpt, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        if (b.chapters.isNotEmpty()) SectionHeader(stringResource(R.string.library_chapters_header))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListenSection(b: BookDetailDto, narrators: List<NarratorDto>, onNarrate: (String, String) -> Unit) {
    var narrator by remember(narrators) { mutableStateOf(narrators.firstOrNull()?.id) }
    var voices by remember { mutableStateOf(b.kind == "original") }
    val n = b.narration
    val narrating = n.status == "queued" || n.status == "narrating"
    if (!b.hasAudio && narrators.isEmpty() && !narrating) return
    SectionHeader(stringResource(R.string.library_listen))
    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when {
                narrating -> {
                    Text(stringResource(R.string.library_narrating), style = MaterialTheme.typography.titleSmall)
                    ProgressTrack(if (b.chapterCount > 0) n.chaptersDone.size.toFloat() / b.chapterCount else 0f, height = 6)
                    Text(
                        pluralStringResource(R.plurals.library_narration_progress, b.chapterCount, n.chaptersDone.size, b.chapterCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                b.hasAudio -> {
                    Text(
                        narrators.firstOrNull { it.id == n.narrator }?.label.let { by ->
                            when {
                                by != null && n.mode == "dialogue" -> stringResource(R.string.library_narrated_by_voices, by)
                                by != null -> stringResource(R.string.library_narrated_by, by)
                                n.mode == "dialogue" -> stringResource(R.string.library_narrated_voices)
                                else -> stringResource(R.string.library_narrated)
                            }
                        },
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(
                        stringResource(R.string.library_narrated_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                else -> {
                    Text(stringResource(R.string.library_make_audiobook), style = MaterialTheme.typography.titleSmall)
                    Text(
                        stringResource(R.string.library_audiobook_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        narrators.forEach { v -> ChoiceChip(selected = narrator == v.id, onClick = { narrator = v.id }, label = { Text(v.label) }) }
                    }
                    if (b.kind == "original") {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.library_voice_per_character), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                            Switch(checked = voices, onCheckedChange = { voices = it })
                        }
                    }
                    FilledTonalButton(
                        onClick = { narrator?.let { onNarrate(it, if (voices) "dialogue" else "narrator") } },
                        enabled = narrator != null,
                    ) { Text(stringResource(R.string.library_narrate)) }
                }
            }
        }
    }
}

/** "1,234 words", with the count grouped for the reader's locale. */
@Composable
private fun words(count: Int): String =
    pluralStringResource(R.plurals.library_words, count, java.text.NumberFormat.getIntegerInstance().format(count))
