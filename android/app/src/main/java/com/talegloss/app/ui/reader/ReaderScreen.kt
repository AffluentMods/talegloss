package com.talegloss.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import com.talegloss.app.ui.player.PlayKey
import com.talegloss.app.ui.player.PlayerSheet
import com.talegloss.app.ui.player.PositionSlider
import com.talegloss.app.ui.player.SpeedKey
import com.talegloss.app.ui.player.playerTime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.SubcomposeAsyncImage
import com.talegloss.app.R
import com.talegloss.app.audio.Narration
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.data.ReaderPrefs
import com.talegloss.app.data.ReaderTheme
import com.talegloss.app.data.api.ChapterDto
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.QuestionDto
import com.talegloss.app.data.api.StudyVocabDto
import com.talegloss.app.data.api.findActivity
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.IconWell
import com.talegloss.app.ui.components.Segments
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.Wash
import com.talegloss.app.ui.components.upToScale
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalDark
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.PageStyle
import com.talegloss.app.ui.theme.PageTheme
import com.talegloss.app.ui.theme.TaleType
import kotlin.math.roundToInt

@Composable
fun ReaderScreen(onBack: () -> Unit, onPractice: (String, String) -> Unit = { _, _ -> }, vm: ReaderViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    var player by rememberSaveable { mutableStateOf(false) }
    ReaderContent(s, prefs, ps, vm, onBack, onPractice, onPlayer = { player = true })
    if (player) PlayerSheet(onDismiss = { player = false }, onRead = null)
}

private fun ReaderTheme.page(): PageTheme? = when (this) {
    ReaderTheme.System -> null
    ReaderTheme.Light -> PageTheme.Light
    ReaderTheme.Sepia -> PageTheme.Sepia
    ReaderTheme.Grey -> PageTheme.Grey
    ReaderTheme.Night -> PageTheme.Night
}

/** The reader for a given state, without a view model or player (also used by the screenshot tests). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderContent(
    s: ReaderState,
    prefs: ReaderPrefs,
    ps: PlayerState,
    vm: ReaderActions,
    onBack: () -> Unit,
    onPractice: (String, String) -> Unit = { _, _ -> },
    onPlayer: () -> Unit = {},
) {
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    PageStyle(prefs.theme.page(), s.book?.language) { Reader(s, prefs, ps, vm, onBack, onPractice, onPlayer) { settingsOpen = true } }
    if (settingsOpen) {
        ModalBottomSheet(
            onDismissRequest = { settingsOpen = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            // No dimming: the page behind is the preview.
            scrimColor = Color.Transparent,
        ) {
            ReadingSettings(prefs, hasTranslations = s.book?.hasTranslations == true, onChange = vm::updatePrefs)
        }
    }
}

@Composable
private fun Reader(
    s: ReaderState,
    prefs: ReaderPrefs,
    ps: PlayerState,
    vm: ReaderActions,
    onBack: () -> Unit,
    onPractice: (String, String) -> Unit,
    onPlayer: () -> Unit,
    onSettings: () -> Unit,
) {
    val look = LocalLanguage.current
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val language = s.book?.language ?: "es-MX"
    val ch = s.chapter
    val narrating: String? = ch?.let { c ->
        if (ps.itemId == vm.itemId(c.index)) Narration.sentenceAt(c.audio.segments, ps.positionMs)?.id else null
    }
    StatusBarIcons(scheme.background.luminance() > 0.5f)

    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var scrolledChapter by rememberSaveable { mutableIntStateOf(-1) }
    // Chrome hides while reading forward and comes back on any scroll up, at the ends, or on a tap beside the text.
    // Only the reader's own finger hides it: a page that opens where you stopped still shows the way back.
    var chrome by remember { mutableStateOf(true) }
    var dragged by remember { mutableStateOf(false) }
    LaunchedEffect(list) { list.interactionSource.interactions.collect { if (it is DragInteraction.Start) dragged = true } }
    var lastIndex by remember { mutableIntStateOf(0) }
    var lastOffset by remember { mutableIntStateOf(0) }
    val panelOpen by rememberUpdatedState(s.panel != null)

    LaunchedEffect(list, ch?.index) {
        val chapter = ch?.index ?: return@LaunchedEffect
        // Item 0 is the chapter title: scroll to initialParagraph once per chapter, preserving scroll across rotation.
        if (scrolledChapter != chapter) {
            list.scrollToItem(if (s.initialParagraph <= 0) 0 else s.initialParagraph + 1)
            scrolledChapter = chapter
            chrome = true
            dragged = false
        }
        // Only now: until the scroll above, the list still stands where the last chapter was left.
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (i, off) ->
            vm.onVisible((i - 1).coerceAtLeast(0))
            val forward = i > lastIndex || (i == lastIndex && off > lastOffset + 24)
            val back = i < lastIndex || (i == lastIndex && off < lastOffset - 24)
            if (forward && dragged && !panelOpen) chrome = false
            if (back || !list.canScrollForward || i == 0) chrome = true
            if (forward || back) { lastIndex = i; lastOffset = off }
            val info = list.layoutInfo
            if (info.totalItemsCount > 0 && !list.canScrollForward && info.visibleItemsInfo.lastOrNull()?.index == info.totalItemsCount - 1) vm.onChapterEnd()
        }
    }

    // Back closes the lookup first, so a stray swipe doesn't leave the book.
    BackHandler(enabled = s.panel != null) { vm.closePanel() }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }
    // Read and listen: keep the sentence being narrated on screen.
    LaunchedEffect(narrating) {
        val c = ch ?: return@LaunchedEffect
        if (narrating == null || !ps.playing) return@LaunchedEffect
        val idx = c.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == narrating } }
        if (idx < 0) return@LaunchedEffect
        val item = idx + 1 // the chapter title is item 0
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
        if (item !in visible.dropLast(1)) list.animateScrollToItem(item)
    }

    // The panel must never cover the word it explains: lift the page if the touch was that low.
    var touchY by remember { mutableFloatStateOf(0f) }
    var panelHeight by remember { mutableIntStateOf(0) }
    var pageHeight by remember { mutableIntStateOf(0) }
    val room = with(LocalDensity.current) { 84.dp.toPx() }
    LaunchedEffect(s.panel?.sentence?.id, s.selectedWord, panelHeight) {
        if (s.panel == null || panelHeight == 0 || touchY == 0f) return@LaunchedEffect
        val hidden = touchY + room - (pageHeight - panelHeight)
        if (hidden > 0f) {
            // The panel grows when the answer arrives and restarts this, so count only what has really moved.
            list.scroll {
                var moved = 0f
                animate(0f, hidden) { to, _ ->
                    val step = scrollBy(to - moved)
                    moved = to
                    touchY -= step
                }
            }
        }
    }

    val hasAudio = ch?.audio?.available == true
    var choosing by remember(ch?.index) { mutableStateOf<ParagraphDto?>(null) }
    val density = LocalDensity.current
    // Long lines are hard to follow, so on a wide screen the text keeps to a column in the middle.
    var pageWidth by remember { mutableIntStateOf(0) }
    val side = with(density) { maxOf(24.dp, (pageWidth.toDp() - PAGE_WIDTH) / 2 + 24.dp) }
    Box(
        Modifier.fillMaxSize().background(scheme.background).onSizeChanged { pageHeight = it.height; pageWidth = it.width }.pointerInput(Unit) {
            awaitEachGesture { touchY = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position.y }
        }.pointerInput(Unit) {
            detectTapGestures { if (panelOpen) vm.closePanel() else chrome = !chrome }
        },
    ) {
        if (ch != null) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(
                    start = side,
                    end = side,
                    top = 64.dp,
                    bottom = if (s.panel != null) with(LocalDensity.current) { panelHeight.toDp() } + 40.dp else if (hasAudio) 148.dp else 40.dp,
                ),
                modifier = Modifier.fillMaxSize().statusBarsPadding(),
            ) {
                item(key = "title") {
                    Column {
                        ChapterTitle(ch, s.book?.chapterCount ?: 0, prefs.fontScale)
                        s.placeInChapter?.let { LookingBack(it, vm) }
                    }
                }
                itemsIndexed(ch.content.paragraphs, key = { _, p -> p.id }) { _, p ->
                    when (p.kind) {
                        "image" -> if (prefs.showImages) Picture(vm.imageUrl(p.imageKey), p.caption)
                        "heading" -> Text(
                            p.sentences.joinToString(" ") { it.text },
                            style = TaleType.bookTitle.copy(fontSize = (21 * prefs.fontScale).sp, lineHeight = (28 * prefs.fontScale).sp, localeList = look.locale),
                            modifier = Modifier.padding(top = 20.dp, bottom = 8.dp).semantics { heading() },
                        )
                        else -> Paragraph(s, p, prefs, narrating, vm) { choosing = p }
                    }
                }
                item(key = "end") { ChapterEnd(s, ch, vm) }
            }
        }

        AnimatedVisibility(
            chrome || ch == null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) { TopBar(s, prefs, vm, onBack, onSettings) }

        s.error?.let { ErrorNote(it, Modifier.align(Alignment.Center).padding(24.dp), onRetry = vm::retry) }

        if (ch != null && hasAudio) {
            AnimatedVisibility(
                (chrome || ps.playing || ps.error != null) && s.panel == null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                val here = ps.itemId == vm.itemId(ch.index)
                AudioBar(
                    error = ps.error.takeIf { here },
                    loading = ps.loading && here,
                    playing = ps.playing && here,
                    positionMs = if (here) ps.positionMs else 0,
                    durationMs = (ch.audio.duration * 1000).toLong(),
                    speed = ps.speed,
                    onToggle = vm::togglePlay,
                    onPrevious = { vm.skipSentence(-1) },
                    onNext = { vm.skipSentence(1) },
                    onSpeed = vm::setSpeed,
                    onSeek = vm::seekTo,
                    onMore = onPlayer.takeIf { here },
                )
            }
        }

        // The last panel stays in view while it slides away.
        var shown by remember { mutableStateOf<Panel?>(null) }
        if (s.panel != null) shown = s.panel
        AnimatedVisibility(
            visible = s.panel != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter).onSizeChanged { panelHeight = it.height },
        ) {
            shown?.let { panel ->
                val name = when (panel) {
                    is Panel.Word -> stringResource(R.string.reader_panel_word, panel.word)
                    // The page shows the translation under the text, so here it is only said.
                    is Panel.Translation -> if (panel.translation.isBlank()) stringResource(R.string.reader_panel_sentence) else stringResource(R.string.reader_panel_translated, panel.translation)
                }
                PanelSheet(name, with(density) { (pageHeight * 0.78f).toDp() }, vm::closePanel) {
                    val bookmarked = panel.sentence.id in s.bookmarked
                    when (panel) {
                        is Panel.Word -> WordPanel(panel, hasAudio, isSaved(panel, s.savedWords), bookmarked, vm)
                        is Panel.Translation -> SentencePanel(panel, hasAudio, bookmarked, vm) { onPractice(panel.sentence.text, language) }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }
    choosing?.let { p -> WordChooser(p, { choosing = null }) { w -> choosing = null; vm.tapWord(p, w.sentence, w.word, w.range) } }
}

/** The widest the page's text gets. */
private val PAGE_WIDTH = 720.dp

/** Said at the top of an earlier chapter: the place is safe, and how to move it if that is what was meant. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookingBack(placeChapter: Int, vm: ReaderActions) {
    val candy = LocalCandy.current
    Column(
        Modifier.fillMaxWidth().padding(bottom = 18.dp).clip(RoundedCornerShape(18.dp)).background(candy.accentTint).padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(stringResource(R.string.reader_looking_back, placeChapter + 1), style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
            Link(stringResource(R.string.reader_back_to_place), onClick = vm::backToPlace)
            Link(stringResource(R.string.reader_read_from_here), onClick = vm::readFromHere)
        }
    }
}

/** The words of a paragraph as buttons, for looking one up without having to touch it in the text. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun WordChooser(p: ParagraphDto, onDismiss: () -> Unit, onPick: (ParagraphWord) -> Unit) {
    val words = remember(p) { ParagraphLayout(p).words() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 20.dp).navigationBarsPadding()) {
            Text(stringResource(R.string.reader_choose_word), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            Text(stringResource(R.string.reader_choose_word_how), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                words.forEach { w ->
                    TextButton(onClick = { onPick(w) }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Text(w.word, style = TaleType.study.copy(localeList = LocalLanguage.current.locale), color = MaterialTheme.colorScheme.onSurface)
                    }
                }
            }
        }
    }
}

private fun isSaved(panel: Panel.Word, saved: Set<String>): Boolean {
    val lemma = panel.explanation?.lemma ?: panel.gloss?.lemma
    return panel.word.lowercase() in saved || (!lemma.isNullOrBlank() && lemma.lowercase() in saved)
}

@Composable
private fun TopBar(s: ReaderState, prefs: ReaderPrefs, vm: ReaderActions, onBack: () -> Unit, onSettings: () -> Unit) {
    val candy = LocalCandy.current
    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        Column(Modifier.statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back_to_book)) }
                Text(
                    s.book?.title ?: "",
                    style = TaleType.bookTitleSmall.copy(fontSize = 18.sp, lineHeight = 24.sp, localeList = LocalLanguage.current.locale),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                )
                // Only books that come with translations can show English under the text.
                if (s.book?.hasTranslations == true) {
                    IconButton(onClick = { vm.updatePrefs { it.copy(showTranslations = !it.showTranslations) } }) {
                        Icon(
                            Icons.Outlined.Translate,
                            contentDescription = stringResource(if (prefs.showTranslations) R.string.reader_hide_english else R.string.reader_show_english),
                            tint = if (prefs.showTranslations) candy.accentText else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                val label = stringResource(R.string.reader_settings)
                TextButton(onClick = onSettings, modifier = Modifier.semantics { contentDescription = label }) {
                    Text(stringResource(R.string.reader_settings_glyph), style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium), color = MaterialTheme.colorScheme.onSurface)
                }
            }
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = candy.accent, trackColor = Color.Transparent)
        }
    }
}

@Composable
private fun ChapterTitle(ch: ChapterDto, total: Int, scale: Float) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    // A chapter the book gave no name is stored under its number.
    val named = ch.title != "${ch.index + 1}"
    Column(Modifier.padding(top = 14.dp, bottom = 16.dp)) {
        if (named) Text(
            if (total > 0) stringResource(R.string.reader_chapter_of, ch.index + 1, total) else stringResource(R.string.reader_chapter, ch.index + 1),
            style = MaterialTheme.typography.bodyMedium,
            color = soft,
        )
        Text(
            if (named) ch.title else stringResource(R.string.reader_chapter, ch.index + 1),
            style = TaleType.bookTitle.copy(fontSize = (30 * scale).sp, lineHeight = (37 * scale).sp, localeList = LocalLanguage.current.locale),
            modifier = Modifier.padding(top = 2.dp).semantics { heading() },
        )
        if (ch.index == 0) Text(stringResource(R.string.reader_how), style = MaterialTheme.typography.bodyMedium, color = soft, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun Picture(url: String?, caption: String) {
    val fill = LocalCandy.current.fill
    // Illustrations are generated at 4:3; reserving the space stops the text jumping.
    SubcomposeAsyncImage(
        model = url,
        contentDescription = caption.ifBlank { null },
        contentScale = ContentScale.Crop,
        loading = { Box(Modifier.fillMaxSize().background(fill)) },
        error = { Box(Modifier.fillMaxSize().background(fill)) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp).clip(RoundedCornerShape(20.dp)).aspectRatio(4f / 3f),
    )
}

@Composable
private fun Paragraph(s: ReaderState, p: ParagraphDto, prefs: ReaderPrefs, narrating: String?, vm: ReaderActions, onChoose: () -> Unit) {
    val candy = LocalCandy.current
    val look = LocalLanguage.current
    val layout = remember(p) { ParagraphLayout(p) }
    val panel = s.panel?.takeIf { it.paragraph.id == p.id }
    val marks = mutableListOf<GlossMark>()
    val washes = mutableListOf<Wash>()
    when (panel) {
        is Panel.Word -> s.selectedWord?.second?.let { r ->
            marks += GlossMark(r, shortMeaning(panel.gloss?.meaning ?: panel.explanation?.meaningInContext.orEmpty()))
        }
        is Panel.Translation -> if (panel.wholeParagraph) {
            layout.ranges.forEach { washes += Wash(it.second, candy.highlight) }
        } else {
            layout.rangeOf(panel.sentence.id)?.let { marks += GlossMark(it, panel.translation, wide = true) }
        }
        null -> if (s.panel == null) layout.rangeOf(narrating)?.let { washes += Wash(it, candy.highlight) }
    }
    val saved = remember(layout, s.savedWords) { layout.savedRanges(s.savedWords) }
    // The dotted lines and the moving highlight, in words.
    val spoken = p.sentences.firstOrNull { it.id == narrating }?.let { stringResource(R.string.reader_now_reading, it.text) }
    val known = saved.map { layout.text.substring(it.first, it.last + 1) }.distinct().takeIf { it.isNotEmpty() }
        ?.let { stringResource(R.string.reader_has_saved, it.joinToString(", ")) }
    Column(Modifier.padding(bottom = 18.dp)) {
        TappableParagraph(
            layout = layout,
            style = TaleType.reading(20 * prefs.fontScale, prefs.lineSpacing, prefs.serif).copy(localeList = look.locale),
            marks = marks,
            washes = washes,
            dotted = saved,
            onWord = { sentence, word, range -> vm.tapWord(p, sentence, word, range) },
            onSentence = { sentence -> vm.translateSentence(p, sentence) },
            state = listOfNotNull(spoken, known).joinToString(". "),
            onChoose = onChoose,
        )
        val whole = (panel as? Panel.Translation)?.takeIf { it.wholeParagraph }?.translation.orEmpty()
        val under = whole.ifBlank { if (prefs.showTranslations) p.sentences.joinToString(" ") { it.translation }.trim() else "" }
        if (under.isNotBlank()) {
            Text(
                under,
                color = if (whole.isNotBlank()) candy.accentText else MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = (15 * prefs.fontScale).sp, lineHeight = (22 * prefs.fontScale).sp),
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** The first sense of a dictionary meaning, short enough to sit under one word. */
internal fun shortMeaning(meaning: String): String {
    val plain = meaning.replace(Regex("\\s*\\([^)]*\\)"), "").trim()
    val first = plain.split(';', '/').first().trim()
    return (if (first.length > 26) first.substringBefore(',') else first).trim().ifEmpty { meaning.trim() }.take(48)
}

@Composable
private fun StatusBarIcons(lightBackground: Boolean) {
    val view = LocalView.current
    DisposableEffect(lightBackground) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        val before = controller?.isAppearanceLightStatusBars
        controller?.isAppearanceLightStatusBars = lightBackground
        controller?.isAppearanceLightNavigationBars = lightBackground
        onDispose {
            if (before != null) {
                controller.isAppearanceLightStatusBars = before
                controller.isAppearanceLightNavigationBars = before
            }
        }
    }
}

/** The word or sentence lookup, docked at the bottom so the text it explains stays visible above. */
@Composable
private fun PanelSheet(name: String, tallest: Dp, onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val dark = LocalDark.current
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = if (dark) LocalCandy.current.card else MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 20.dp,
        // Named as a pane, so a screen reader says it has opened and what it is about.
        modifier = Modifier.widthIn(max = PAGE_WIDTH).fillMaxWidth().semantics { paneTitle = name },
    ) {
        Column(Modifier.navigationBarsPadding().heightIn(max = minOf(440.dp, tallest)).padding(start = 20.dp, end = 20.dp, bottom = 10.dp)) {
            // Drag it down, or tap it, to go back to the page.
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .pointerInput(Unit) {
                        var pulled = 0f
                        detectVerticalDragGestures(onDragStart = { pulled = 0f }, onDragEnd = { if (pulled > 24.dp.toPx()) onClose() }) { _, d -> pulled += d }
                    }
                    .clickable(onClickLabel = stringResource(R.string.reader_close), role = Role.Button, onClick = onClose)
                    .padding(horizontal = 40.dp, vertical = 10.dp),
            ) { Box(Modifier.size(width = 36.dp, height = 4.dp).clip(CircleShape).background(MaterialTheme.colorScheme.outline)) }
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.WordPanel(panel: Panel.Word, hasAudio: Boolean, saved: Boolean, bookmarked: Boolean, vm: ReaderActions) {
    val candy = LocalCandy.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(panel.word, style = TaleType.studyLarge.copy(fontSize = 26.sp, lineHeight = 33.sp, localeList = LocalLanguage.current.locale))
            val sub = listOfNotNull(
                panel.gloss?.reading?.takeIf { it.isNotBlank() } ?: panel.explanation?.pronunciation?.takeIf { it.isNotBlank() },
                (panel.explanation?.partOfSpeech ?: panel.gloss?.pos)?.takeIf { it.isNotBlank() },
                panel.explanation?.gender?.takeIf { it.isNotBlank() },
                (panel.explanation?.lemma ?: panel.gloss?.lemma)?.takeIf { it.isNotBlank() && !it.equals(panel.word, ignoreCase = true) }?.let { stringResource(R.string.reader_from_lemma, it) },
            ).joinToString(", ")
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { vm.speak(panel.word) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.reader_say_it), tint = candy.accentText) }
        IconButton(onClick = { vm.speak(panel.word, slow = true) }) { Icon(Icons.Outlined.Schedule, stringResource(R.string.reader_say_slowly), tint = candy.accentText) }
        IconButton(onClick = vm::closePanel) { Icon(Icons.Filled.Close, stringResource(R.string.reader_close)) }
    }
    Column(
        Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(top = 4.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) { WordBody(panel, vm::retryPanel) }
    val canExplain = panel.explanation == null && panel.gloss != null
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val wide = Modifier.weight(1f).heightIn(min = 50.dp)
        if (saved) {
            val remove = stringResource(R.string.reader_unsave_word)
            val on = stringResource(R.string.reader_saved_word)
            FilledTonalButton(onClick = vm::unsaveWord, modifier = wide.semantics { stateDescription = on; onClick(remove, null) }) {
                Icon(Icons.Filled.Check, contentDescription = null, tint = candy.accentText, modifier = Modifier.padding(end = 6.dp).size(18.dp))
                Text(on, textAlign = TextAlign.Center)
            }
        } else {
            Button(onClick = vm::saveWord, enabled = panel.meaning.isNotEmpty(), modifier = wide) { Text(stringResource(R.string.reader_save_word)) }
        }
        if (canExplain) FilledTonalButton(onClick = vm::explainCurrent, enabled = !panel.loading, modifier = wide) { Text(stringResource(R.string.reader_explain_more), textAlign = TextAlign.Center) }
    }
    HorizontalDivider(Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Link(stringResource(R.string.reader_whole_sentence)) { vm.translateSentence(panel.paragraph, panel.sentence) }
        if (hasAudio) Link(stringResource(R.string.reader_play_from_here)) { vm.closePanel(); vm.playFrom(panel.sentence.id) }
        Link(stringResource(if (bookmarked) R.string.reader_bookmark_remove else R.string.reader_bookmark)) { vm.bookmark(panel.sentence) }
    }
}

@Composable
private fun Link(label: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, shape = RoundedCornerShape(6.dp), contentPadding = PaddingValues(horizontal = 0.dp), modifier = Modifier.heightIn(min = 48.dp)) {
        Text(label, color = if (enabled) LocalCandy.current.accentText else MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ColumnScope.SentencePanel(panel: Panel.Translation, hasAudio: Boolean, bookmarked: Boolean, vm: ReaderActions, onPractice: () -> Unit) {
    val whole = panel.wholeParagraph
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
        if (panel.loading) CircularProgressIndicator(Modifier.padding(bottom = 10.dp).size(22.dp), strokeWidth = 2.dp)
        ErrorNote(panel.error, Modifier.padding(bottom = 10.dp), onRetry = vm::retryPanel)
        if (panel.note.isNotBlank()) Text(panel.note, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
    }
    val said = if (whole) panel.paragraph.sentences.joinToString(" ") { it.text } else panel.sentence.text
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        val each = Modifier.weight(1f)
        PanelAction(stringResource(R.string.reader_slowly), Icons.Outlined.Schedule, each) { vm.speak(said, slow = true) }
        if (hasAudio) {
            PanelAction(stringResource(R.string.reader_from_here), Icons.Filled.PlayArrow, each) { vm.closePanel(); vm.playFrom(panel.sentence.id) }
        } else {
            PanelAction(stringResource(R.string.home_listen), Icons.AutoMirrored.Outlined.VolumeUp, each) { vm.speak(said) }
        }
        PanelAction(stringResource(R.string.practice_title), Icons.Outlined.Mic, each, onClick = onPractice)
        PanelAction(
            stringResource(if (bookmarked) R.string.reader_bookmark_remove else R.string.reader_bookmark),
            if (bookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
            each,
        ) { vm.bookmark(panel.sentence) }
    }
    if (!whole && panel.paragraph.sentences.size > 1) {
        HorizontalDivider(Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Link(stringResource(R.string.reader_whole_paragraph)) { vm.translateParagraph(panel.paragraph, panel.sentence) }
        }
    }
}

@Composable
private fun PanelAction(label: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        IconWell(icon)
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun WordBody(panel: Panel.Word, onRetry: () -> Unit) {
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val body = MaterialTheme.typography.bodyMedium
    val meaning = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp, lineHeight = 25.sp)
    val e = panel.explanation
    if (e == null) {
        panel.gloss?.let { g -> Text(g.meaning, style = meaning, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        panel.expression?.let { x -> ExpressionNote(x.text, x.meaning, "") }
        if (panel.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
        ErrorNote(panel.error, onRetry = onRetry)
        return
    }
    Text(e.meaningInContext, style = meaning, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    if (e.grammar.isNotBlank()) Text(e.grammar, style = body)
    e.expression?.let { x -> ExpressionNote(x.text, x.meaning, x.usage) }
    if (e.otherMeanings.isNotEmpty()) Text(stringResource(R.string.reader_also_means, e.otherMeanings.joinToString("; ")), style = body, color = soft)
    if (e.sentenceTranslation.isNotBlank()) Text(e.sentenceTranslation, style = body, color = soft)
    if (e.formality.isNotBlank() && e.formality != "neutral") Text(e.formality.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelLarge, color = candy.accentText)
    if (e.confidence == "low") Text(stringResource(R.string.reader_low_confidence), color = candy.onWrongTint, style = body)
}

@Composable
private fun ExpressionNote(text: String, meaning: String, usage: String) {
    val candy = LocalCandy.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(candy.accentTint).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(R.string.reader_part_of_expression), style = MaterialTheme.typography.labelMedium, color = candy.accentText)
        Text(text, style = TaleType.study.copy(localeList = LocalLanguage.current.locale))
        Text(meaning, style = MaterialTheme.typography.bodyMedium)
        if (usage.isNotBlank()) Text(usage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ReadingSettings(prefs: ReaderPrefs, hasTranslations: Boolean, onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
        Text(stringResource(R.string.reader_settings), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.reader_settings_sub), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        // Equal slots across the sheet: a long label or a large font wraps under its own page.
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).selectableGroup()) {
            ReaderTheme.entries.forEach { t -> PageSwatch(t, prefs.theme == t, Modifier.weight(1f)) { onChange { it.copy(theme = t) } } }
        }
        Segments(
            listOf(stringResource(R.string.reader_typeface_book), stringResource(R.string.reader_typeface_modern)),
            if (prefs.serif) 0 else 1,
            { i -> onChange { it.copy(serif = i == 0) } },
            styles = listOf(TaleType.bookTitleSmall, MaterialTheme.typography.labelLarge),
        )
        Spacer(Modifier.height(8.dp))
        val glyph = stringResource(R.string.reader_size_glyph)
        Stepper(
            stringResource(R.string.reader_text_size),
            stringResource(R.string.reader_percent, (prefs.fontScale * 100).roundToInt()),
            less = { Text(glyph, fontSize = 14.sp) },
            more = { Text(glyph, fontSize = 22.sp) },
            onLess = { onChange { it.copy(fontScale = it.fontScale - 0.1f) } },
            onMore = { onChange { it.copy(fontScale = it.fontScale + 0.1f) } },
        )
        Stepper(
            stringResource(R.string.reader_line_spacing),
            "%.1f".format(prefs.lineSpacing),
            less = { Icon(Icons.Filled.Remove, contentDescription = null) },
            more = { Icon(Icons.Filled.Add, contentDescription = null) },
            onLess = { onChange { it.copy(lineSpacing = it.lineSpacing - 0.1f) } },
            onMore = { onChange { it.copy(lineSpacing = it.lineSpacing + 0.1f) } },
        )
        if (hasTranslations) SettingSwitch(stringResource(R.string.reader_english_under), prefs.showTranslations, { v -> onChange { it.copy(showTranslations = v) } })
        SettingSwitch(stringResource(R.string.create_pictures), prefs.showImages, { v -> onChange { it.copy(showImages = v) } })
    }
}

@Composable
private fun PageSwatch(theme: ReaderTheme, selected: Boolean, modifier: Modifier, onPick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val candy = LocalCandy.current
    val shape = RoundedCornerShape(16.dp)
    val page = theme.page()
    Column(
        modifier.clip(shape).selectable(selected = selected, role = Role.RadioButton, onClick = onPick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier
                .size(width = 54.dp, height = 64.dp)
                .clip(shape)
                .background(page?.ground ?: Color.White)
                .drawBehind {
                    // "Match app" is both: a white page with its lower corner turned dark.
                    if (page == null) drawPath(Path().apply { moveTo(size.width * 0.66f, 0f); lineTo(size.width, 0f); lineTo(size.width, size.height); lineTo(size.width * 0.34f, size.height); close() }, PageTheme.Grey.ground)
                }
                .border(if (selected) 3.dp else 1.dp, if (selected) candy.accent else scheme.outline, shape),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.reader_settings_glyph), color = page?.ink ?: Color(0xFF8A9099), style = TaleType.bookTitleSmall) }
        Text(
            stringResource(
                when (theme) {
                    ReaderTheme.System -> R.string.reader_theme_system
                    ReaderTheme.Light -> R.string.reader_theme_light
                    ReaderTheme.Sepia -> R.string.reader_theme_sepia
                    ReaderTheme.Grey -> R.string.reader_theme_grey
                    ReaderTheme.Night -> R.string.reader_theme_night
                },
            ),
            style = MaterialTheme.typography.labelMedium.upToScale(1.15f),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Stepper(label: String, value: String, less: @Composable () -> Unit, more: @Composable () -> Unit, onLess: () -> Unit, onMore: () -> Unit) {
    Row(Modifier.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        RoundKey(stringResource(R.string.reader_decrease, label), onLess, less)
        Text(value, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 72.dp).padding(horizontal = 4.dp), textAlign = TextAlign.Center)
        RoundKey(stringResource(R.string.reader_increase, label), onMore, more)
    }
}

/** A small round quiet button that holds one sign. */
@Composable
private fun RoundKey(description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Surface(onClick = onClick, shape = CircleShape, color = LocalCandy.current.fill, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

/** What waits after the last line: words worth keeping, a check, and the next chapter. */
@Composable
private fun ChapterEnd(s: ReaderState, ch: ChapterDto, vm: ReaderActions) {
    val candy = LocalCandy.current
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val study = ch.study
    val total = s.book?.chapterCount ?: 0
    Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Art("mascot_cheer", Modifier.size(72.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (ch.hasNext) R.string.reader_chapter_done else R.string.reader_book_done, ch.index + 1), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                val sub = when {
                    study.vocabulary.isNotEmpty() -> stringResource(R.string.reader_words_from_it)
                    !ch.hasNext -> stringResource(R.string.reader_the_end_sub, s.book?.title.orEmpty())
                    else -> null
                }
                if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = soft)
            }
        }
        if (study.vocabulary.isNotEmpty()) Column { study.vocabulary.forEach { v -> KeepWord(v, savedForms(v.term).any { it in s.savedWords }, vm) } }
        if (study.grammarNotes.isNotEmpty()) {
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.reader_study_grammar), style = MaterialTheme.typography.labelLarge, color = candy.accentText)
                    study.grammarNotes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
                }
            }
        }
        if (study.questions.isNotEmpty()) {
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 8.dp)) {
                    Text(stringResource(R.string.reader_study_questions), style = MaterialTheme.typography.labelLarge, color = candy.accentText)
                    study.questions.forEach { q -> Question(q) }
                }
            }
        }
        Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ch.hasNext) {
                val next = s.book?.chapters?.firstOrNull { it.index == ch.index + 1 }?.title.orEmpty()
                if (total > 0) Text(stringResource(R.string.reader_next_of, ch.index + 2, total), style = MaterialTheme.typography.bodySmall, color = soft)
                Button(onClick = vm::next, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                    Text(if (next.isBlank()) stringResource(R.string.reader_next_chapter) else stringResource(R.string.reader_read_next, next), textAlign = TextAlign.Center)
                }
            }
            if (ch.index > 0) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { Link(stringResource(R.string.reader_previous_chapter), onClick = vm::previous) }
        }
        Spacer(Modifier.navigationBarsPadding())
    }
}

@Composable
private fun KeepWord(v: StudyVocabDto, saved: Boolean, vm: ReaderActions) {
    val candy = LocalCandy.current
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(v.term, style = TaleType.study.copy(localeList = LocalLanguage.current.locale))
            Text(v.meaning + if (v.note.isNotBlank()) ". ${v.note}" else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { vm.speak(v.term) }) { Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.reader_say_term, v.term)) }
        val label = if (saved) stringResource(R.string.reader_term_unsave, v.term) else stringResource(R.string.reader_term_save, v.term)
        Surface(
            onClick = { if (saved) vm.unsaveStudyWord(v) else vm.saveStudyWord(v) },
            shape = CircleShape,
            color = if (saved) candy.accentTint else candy.fill,
            modifier = Modifier.padding(start = 6.dp).size(48.dp).semantics { contentDescription = label },
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(if (saved) Icons.Filled.Check else Icons.Filled.Add, contentDescription = null, tint = if (saved) candy.accentText else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Question(q: QuestionDto) {
    var shown by remember(q) { mutableStateOf(false) }
    val style = TaleType.study.copy(fontSize = 18.sp, lineHeight = 25.sp, localeList = LocalLanguage.current.locale)
    Column(Modifier.padding(top = 8.dp)) {
        Text(q.question, style = style)
        // Test yourself: the answer can be hidden again to try once more.
        AnimatedVisibility(shown) { Text(q.answer, style = style, color = LocalCandy.current.onCorrectTint, modifier = Modifier.padding(top = 4.dp)) }
        Link(stringResource(if (shown) R.string.reader_hide_answer else R.string.reader_show_answer)) { shown = !shown }
    }
}

@Composable
private fun AudioBar(
    error: String?,
    loading: Boolean,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    speed: Float,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSpeed: (Float) -> Unit,
    onSeek: (Long) -> Unit,
    /** Opens the full player; null until this chapter is the one playing. */
    onMore: (() -> Unit)?,
) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.background, contentColor = scheme.onSurface, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
            HorizontalDivider(color = scheme.outlineVariant)
            ErrorNote(error, Modifier.widthIn(max = PAGE_WIDTH).padding(horizontal = 16.dp, vertical = 6.dp), onRetry = onToggle)
            PositionSlider(positionMs, durationMs, onSeek, Modifier.widthIn(max = PAGE_WIDTH).padding(horizontal = 18.dp))
            // The two sides share what the three buttons leave, so play stays in the middle.
            Row(Modifier.widthIn(max = PAGE_WIDTH).padding(start = 18.dp, end = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.reader_time, playerTime(positionMs), playerTime(durationMs)),
                    style = MaterialTheme.typography.labelMedium.upToScale(1.3f),
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onPrevious) { Icon(Icons.Filled.SkipPrevious, stringResource(R.string.reader_previous_sentence)) }
                PlayKey(playing, loading, onToggle, Modifier.padding(horizontal = 6.dp))
                IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, stringResource(R.string.reader_next_sentence)) }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    SpeedKey(speed, onSpeed)
                    if (onMore != null) {
                        IconButton(onClick = onMore, modifier = Modifier.width(40.dp)) { Icon(Icons.Filled.ExpandLess, stringResource(R.string.player_more), tint = candy.accentText) }
                    }
                }
            }
        }
    }
}
