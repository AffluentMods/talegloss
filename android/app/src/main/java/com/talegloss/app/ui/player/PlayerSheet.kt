package com.talegloss.app.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.audio.Playback
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.audio.Sleep
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.PickOne
import com.talegloss.app.ui.library.BookCover
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class PlayerViewModel @Inject constructor(val playback: Playback) : ViewModel()

@Composable
private fun chapterName(index: Int, title: String) = if (title.isBlank() || title == "${index + 1}") stringResource(R.string.reader_chapter, index + 1) else title

/** The narration that is going, above the tab bar: what it is, play and pause, and a way to end it. */
@Composable
fun MiniPlayer(ps: PlayerState, onToggle: () -> Unit, onOpen: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    val book = ps.book ?: return
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.background, contentColor = scheme.onSurface, modifier = modifier.fillMaxWidth()) {
        Column {
            Box(Modifier.fillMaxWidth().height(3.dp).background(candy.fill)) {
                val part = if (ps.durationMs > 0) (ps.positionMs.toFloat() / ps.durationMs).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth(part).height(3.dp).background(candy.accent))
            }
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .clickable(onClickLabel = stringResource(R.string.player_open, book.title), role = Role.Button, onClick = onOpen)
                        .heightIn(min = 60.dp)
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    BookCover(book.title, "", book.coverUrl, Modifier.width(32.dp))
                    Column(Modifier.weight(1f)) {
                        Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            ps.error ?: chapterName(ps.chapterIndex, ps.chapterTitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ps.error != null) candy.onWrongTint else scheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                PlayKey(ps.playing, ps.loading, onToggle)
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.player_close)) }
            }
        }
    }
}

private val SLEEP_MINUTES = listOf(10, 20, 30, 45, 60)

/** The whole player: position, speed, sleep timer and the chapters. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerSheet(onDismiss: () -> Unit, onRead: ((bookId: String, chapter: Int) -> Unit)?, vm: PlayerViewModel = hiltViewModel()) {
    val ps by vm.playback.state.collectAsStateWithLifecycle()
    val book = ps.book
    LaunchedEffect(book == null) { if (book == null) onDismiss() }
    if (book == null) return
    val player = vm.playback
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                BookCover(book.title, "", book.coverUrl, Modifier.width(76.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(book.title, style = TaleType.bookTitleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    Text(chapterName(ps.chapterIndex, ps.chapterTitle), style = MaterialTheme.typography.bodyMedium, color = soft, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            ErrorNote(ps.error, Modifier.padding(top = 12.dp), onRetry = player::resume)
            PositionSlider(ps.positionMs, ps.durationMs, player::seekTo, Modifier.padding(top = 14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(playerTime(ps.positionMs), style = MaterialTheme.typography.labelMedium, color = soft)
                Text(playerTime(ps.durationMs), style = MaterialTheme.typography.labelMedium, color = soft)
            }
            Row(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { player.playChapter(ps.chapterIndex - 1) }, enabled = book.canPlay(ps.chapterIndex - 1)) {
                    Icon(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous_chapter))
                }
                IconButton(onClick = { player.seekTo(ps.positionMs - 10_000) }) { Icon(Icons.Outlined.Replay10, stringResource(R.string.player_back)) }
                PlayKey(ps.playing, ps.loading, { if (ps.playing) player.pause() else player.resume() })
                IconButton(onClick = { player.seekTo(ps.positionMs + 10_000) }) { Icon(Icons.Outlined.Forward10, stringResource(R.string.player_forward)) }
                IconButton(onClick = { player.playChapter(ps.chapterIndex + 1) }, enabled = book.canPlay(ps.chapterIndex + 1)) {
                    Icon(Icons.Filled.SkipNext, stringResource(R.string.player_next_chapter))
                }
            }
            ListRow(stringResource(R.string.player_speed), end = { SpeedKey(ps.speed, player::setSpeed) })
            val sleepName = stringResource(R.string.player_sleep)
            val now = when (val s = ps.sleep) {
                Sleep.Off -> stringResource(R.string.player_sleep_off)
                Sleep.EndOfChapter -> stringResource(R.string.player_sleep_chapter)
                is Sleep.After -> pluralStringResource(R.plurals.player_sleep_minutes, s.minutes, s.minutes)
            }
            val choices: List<Pair<Sleep, String>> = listOf<Pair<Sleep, String>>(
                Sleep.Off to stringResource(R.string.player_sleep_off),
                Sleep.EndOfChapter to stringResource(R.string.player_sleep_chapter),
            ) + SLEEP_MINUTES.map { Sleep.After(it) to pluralStringResource(R.plurals.player_sleep_minutes, it, it) }
            ListRow(sleepName, start = { IconWell(Icons.Outlined.Bedtime) }, end = { PickOne(now, choices, player::setSleep, description = "$sleepName: $now") })
            if (onRead != null) {
                Button(onClick = { onDismiss(); onRead(book.bookId, ps.chapterIndex) }, modifier = Modifier.fillMaxWidth().padding(top = 14.dp)) {
                    Text(stringResource(R.string.player_read_along), textAlign = TextAlign.Center)
                }
            }
            if (book.chapters.size > 1) {
                Text(
                    stringResource(R.string.player_chapters),
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.fillMaxWidth().padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
                )
                book.chapters.forEachIndexed { i, ch ->
                    val ready = book.canPlay(ch.index)
                    val here = ch.index == ps.chapterIndex
                    ListRow(
                        chapterName(ch.index, ch.title),
                        sub = if (ready) null else stringResource(R.string.player_not_narrated),
                        onClick = if (ready && !here) ({ player.playChapter(ch.index) }) else null,
                        divider = i < book.chapters.lastIndex,
                        titleStyle = if (here) MaterialTheme.typography.titleMedium.copy(color = LocalCandy.current.accentText) else MaterialTheme.typography.bodyLarge,
                        start = { Text("${ch.index + 1}", style = MaterialTheme.typography.titleSmall, color = soft, modifier = Modifier.widthIn(min = 28.dp)) },
                        end = {},
                    )
                }
            }
        }
    }
}
