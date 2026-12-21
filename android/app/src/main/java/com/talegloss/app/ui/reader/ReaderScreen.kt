package com.talegloss.app.ui.reader

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Translate
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.graphics.compositeOver
import com.talegloss.app.audio.PlayerState
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.Lip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import com.talegloss.app.ui.components.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.audio.Narration
import com.talegloss.app.data.api.findActivity
import kotlin.math.roundToInt
import com.talegloss.app.data.ReaderPrefs
import com.talegloss.app.data.ReaderTheme
import com.talegloss.app.data.api.StudyDto
import com.talegloss.app.ui.theme.LocalDark
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.PageTheme
import com.talegloss.app.ui.theme.TaleType

/**
 * Colours of the page. The accent is always the learning language's. Everything drawn on the
 * page (the lookup panel, buttons, errors) takes its colours from here, never from the app theme,
 * so a night page inside a light app stays readable.
 */
private data class Page(
    val ground: Color,
    val ink: Color,
    val soft: Color,
    val accent: Color,
    val raised: Color,
    val accentEdge: Color,
    val error: Color,
)

@Composable
private fun page(theme: ReaderTheme, language: String?): Page {
    val look = Languages.look(language)
    val appDark = LocalDark.current
    val t = when (theme) {
        ReaderTheme.System -> if (appDark) PageTheme.Grey.copyGround(MaterialTheme.colorScheme.background) else PageTheme.Light.copyGround(MaterialTheme.colorScheme.background)
        ReaderTheme.Light -> PageTheme.Light.asTriple()
        ReaderTheme.Sepia -> PageTheme.Sepia.asTriple()
        ReaderTheme.Grey -> PageTheme.Grey.asTriple()
        ReaderTheme.Night -> PageTheme.Night.asTriple()
    }
    val dark = t.first.luminance() < 0.5f
    val raised = if (dark) androidx.compose.ui.graphics.lerp(t.first, Color.White, 0.08f) else androidx.compose.ui.graphics.lerp(t.first, Color.Black, 0.045f)
    return Page(
        ground = t.first,
        ink = t.second,
        soft = t.third,
        accent = if (dark) look.dark else look.light,
        raised = raised,
        accentEdge = if (dark) look.darkEdge else look.lightEdge,
        // Same reds the app uses for errors, picked by how light the page is, not the app.
        error = if (dark) Color(0xFFFF8A80) else Color(0xFFB3261E),
    )
}

private fun PageTheme.asTriple() = Triple(ground, ink, soft)
private fun PageTheme.copyGround(g: Color) = Triple(g, ink, soft)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(onBack: () -> Unit, onPractice: (String, String) -> Unit = { _, _ -> }, vm: ReaderViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    ReaderContent(s, prefs, ps, vm, onBack, onPractice)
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
) {
    val language = s.book?.language
    val look = Languages.look(language)
    val narrating: String? = s.chapter?.let { c ->
        if (ps.itemId == vm.itemId(c.index)) Narration.sentenceAt(c.audio.segments, ps.positionMs)?.id else null
    }
    val colors = page(prefs.theme, language)
    StatusBarIcons(colors.ground.luminance() > 0.5f)

    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var scrolledChapter by rememberSaveable { mutableIntStateOf(-1) }
    // Chrome hides while reading forward and comes back on any scroll up or at the ends.
    var chrome by remember { mutableStateOf(true) }
    var lastIndex by remember { mutableIntStateOf(0) }
    var lastOffset by remember { mutableIntStateOf(0) }

    val bodyStyle = TaleType.reading(19 * prefs.fontScale, prefs.lineSpacing, prefs.serif).copy(color = colors.ink, localeList = look.locale)

    LaunchedEffect(s.chapter?.index) {
        // Item 0 is the chapter title: scroll to initialParagraph once per chapter, preserving scroll across rotation.
        val chapterIdx = s.chapter?.index
        if (chapterIdx != null && scrolledChapter != chapterIdx) {
            scrolledChapter = chapterIdx
            list.scrollToItem(if (s.initialParagraph <= 0) 0 else s.initialParagraph + 1)
            chrome = true
        }
    }
    LaunchedEffect(list, s.chapter?.index) {
        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }.collect { (i, off) ->
            vm.onVisible((i - 1).coerceAtLeast(0))
            val forward = i > lastIndex || (i == lastIndex && off > lastOffset + 24)
            val back = i < lastIndex || (i == lastIndex && off < lastOffset - 24)
            if (forward && s.panel == null) chrome = false
            if (back || !list.canScrollForward || i == 0) chrome = true
            if (forward || back) { lastIndex = i; lastOffset = off }
        }
    }
    // Back closes the lookup first, so a stray swipe doesn't leave the book.
    BackHandler(enabled = s.panel != null) { vm.closePanel() }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }
    // Read and listen: keep the sentence being narrated on screen.
    LaunchedEffect(narrating) {
        val c = s.chapter ?: return@LaunchedEffect
        if (narrating == null || !ps.playing) return@LaunchedEffect
        val idx = c.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == narrating } }
        if (idx < 0) return@LaunchedEffect
        val item = idx + 1 // the chapter title is item 0
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
        if (item !in visible.dropLast(1)) list.animateScrollToItem(item)
    }

    val ch = s.chapter
    val total = s.book?.chapterCount ?: 0
    val hasAudio = ch?.audio?.available == true

    Box(Modifier.fillMaxSize().background(colors.ground)) {
        if (ch != null) {
            LazyColumn(
                state = list,
                contentPadding = PaddingValues(
                    start = 24.dp,
                    end = 24.dp,
                    top = 72.dp,
                    bottom = if (s.panel != null) 360.dp else if (hasAudio) 140.dp else 64.dp,
                ),
                modifier = Modifier.fillMaxSize().statusBarsPadding().widthIn(max = 720.dp).align(Alignment.TopCenter),
            ) {
                item {
                    Column(Modifier.padding(top = 24.dp, bottom = 28.dp)) {
                        Text(
                            if (total > 0) stringResource(R.string.reader_chapter_of, ch.index + 1, total) else stringResource(R.string.reader_chapter, ch.index + 1),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accent,
                        )
                        Text(
                            ch.title,
                            style = TaleType.bookTitle.copy(fontSize = (28 * prefs.fontScale).sp, lineHeight = (34 * prefs.fontScale).sp, localeList = look.locale),
                            color = colors.ink,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        if (ch.index == 0) {
                            Text(
                                "Tap a word for its meaning. Touch and hold a sentence to translate it.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.soft,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                }
                itemsIndexed(ch.content.paragraphs, key = { _, p -> p.id }) { _, p ->
                    when (p.kind) {
                        "image" -> if (prefs.showImages) {
                            // Illustrations are generated at 4:3; reserving the space stops the text jumping.
                            coil3.compose.SubcomposeAsyncImage(
                                model = vm.imageUrl(p.imageKey),
                                contentDescription = p.caption.ifBlank { null },
                                contentScale = ContentScale.Crop,
                                loading = { Box(Modifier.fillMaxSize().background(colors.raised)) },
                                error = { Box(Modifier.fillMaxSize().background(colors.raised)) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 16.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .aspectRatio(4f / 3f),
                            )
                        }
                        "heading" -> Text(
                            p.sentences.joinToString(" ") { it.text },
                            style = TaleType.bookTitle.copy(fontSize = (21 * prefs.fontScale).sp, localeList = look.locale),
                            color = colors.ink,
                            modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
                        )
                        else -> {
                            val layout = remember(p) { ParagraphLayout(p) }
                            Column(Modifier.padding(bottom = 18.dp)) {
                                TappableParagraph(
                                    layout = layout,
                                    style = bodyStyle,
                                    selectedSentence = s.selectedSentence ?: narrating,
                                    selectedWord = s.selectedWord?.takeIf { (sid, _) -> p.sentences.any { it.id == sid } }?.second,
                                    highlight = colors.accent,
                                    onWord = { sentence, word, range -> vm.tapWord(p, sentence, word, range) },
                                    onSentence = { sentence ->
                                        if (s.selectedSentence == sentence.id && s.panel is Panel.Translation) vm.translateParagraph(p, sentence)
                                        else vm.translateSentence(p, sentence)
                                    },
                                )
                                if (prefs.showTranslations && p.sentences.any { it.translation.isNotBlank() }) {
                                    Text(
                                        p.sentences.joinToString(" ") { it.translation },
                                        color = colors.soft,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = (15 * prefs.fontScale).sp),
                                        modifier = Modifier.padding(top = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                if (!ch.study.isEmpty) {
                    item { StudySection(ch.study, colors, onSpeak = { vm.speak(it) }) }
                }
                item { ChapterEnd(ch.hasNext, ch.index > 0, colors, onNext = vm::next, onPrevious = vm::previous) }
            }
        }

        // Top bar
        AnimatedVisibility(
            chrome || ch == null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(color = colors.ground.copy(alpha = 0.97f), contentColor = colors.ink) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.reader_back_to_book)) }
                        Text(
                            s.book?.title ?: "",
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        // Only books that come with translations can show English under the text.
                        if (s.book?.hasTranslations == true) {
                            IconButton(onClick = { vm.updatePrefs { it.copy(showTranslations = !it.showTranslations) } }) {
                                Icon(
                                    Icons.Outlined.Translate,
                                    contentDescription = stringResource(if (prefs.showTranslations) R.string.reader_hide_english else R.string.reader_show_english),
                                    tint = if (prefs.showTranslations) colors.accent else colors.ink,
                                )
                            }
                        }
                        val settingsLabel = stringResource(R.string.reader_settings)
                        TextButton(onClick = { settingsOpen = true }, modifier = Modifier.semantics { contentDescription = settingsLabel }) {
                            Text(stringResource(R.string.reader_settings_glyph), style = TaleType.bookTitleSmall, color = colors.ink)
                        }
                    }
                    if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth(), color = colors.accent, trackColor = Color.Transparent)
                }
            }
        }

        s.error?.let {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.align(Alignment.Center).padding(32.dp),
            ) {
                Text(it, color = colors.error)
                TextButton(onClick = vm::retry) {
                    Text(stringResource(R.string.common_try_again), color = colors.accent)
                }
            }
        }

        // Audio player, floating above the page
        if (ch != null && hasAudio) {
            AnimatedVisibility(
                (chrome || ps.playing) && s.panel == null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                AudioPill(
                    colors = colors,
                    playing = ps.playing && ps.itemId == vm.itemId(ch.index),
                    positionMs = if (ps.itemId == vm.itemId(ch.index)) ps.positionMs else 0,
                    durationMs = (ch.audio.duration * 1000).toLong(),
                    speed = ps.speed,
                    onToggle = vm::togglePlay,
                    onPrevious = { vm.skipSentence(-1) },
                    onNext = { vm.skipSentence(1) },
                    onSpeed = vm::setSpeed,
                )
            }
        }

        AnimatedVisibility(
            visible = s.panel != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            s.panel?.let { panel ->
                LookupPanel(
                    panel = panel,
                    colors = colors,
                    hasAudio = hasAudio,
                    saved = (panel as? Panel.Word)?.word?.lowercase() in s.savedWords,
                    bookmarked = panel.sentence.id in s.bookmarked,
                    language = language,
                    onPractice = { onPractice(panel.sentence.text, language ?: "es-MX") },
                    vm = vm,
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 56.dp))
    }

    if (settingsOpen) {
        ModalBottomSheet(
            onDismissRequest = { settingsOpen = false },
            sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            ReadingSettings(prefs, hasTranslations = s.book?.hasTranslations == true, onChange = vm::updatePrefs)
        }
    }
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
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LookupPanel(
    panel: Panel,
    colors: Page,
    hasAudio: Boolean,
    saved: Boolean,
    bookmarked: Boolean,
    language: String?,
    onPractice: () -> Unit,
    vm: ReaderActions,
) {
    val look = Languages.look(language)
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = colors.raised,
        contentColor = colors.ink,
        shadowElevation = 12.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            Modifier
                .navigationBarsPadding()
                .heightIn(max = 380.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 22.dp, end = 10.dp, top = 10.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 8.dp)) {
                    when (panel) {
                        is Panel.Word -> {
                            Text(panel.word, style = TaleType.studyLarge.copy(localeList = look.locale), color = colors.ink)
                            val reading = panel.gloss?.reading?.takeIf { it.isNotBlank() } ?: panel.explanation?.pronunciation?.takeIf { it.isNotBlank() }
                            val sub = listOfNotNull(
                                reading,
                                (panel.explanation?.lemma ?: panel.gloss?.lemma)?.takeIf { it.isNotBlank() && !it.equals(panel.word, ignoreCase = true) }?.let { stringResource(R.string.reader_from_lemma, it) },
                                (panel.explanation?.partOfSpeech ?: panel.gloss?.pos)?.takeIf { it.isNotBlank() },
                                panel.explanation?.gender?.takeIf { it.isNotBlank() },
                            ).joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodyMedium, color = colors.soft)
                        }
                        is Panel.Translation -> Text(
                            stringResource(if (panel.wholeParagraph) R.string.reader_panel_paragraph else R.string.reader_panel_sentence),
                            style = MaterialTheme.typography.labelLarge,
                            color = colors.accent,
                        )
                    }
                }
                IconButton(onClick = {
                    when (panel) {
                        is Panel.Word -> vm.speak(panel.word)
                        is Panel.Translation -> vm.speak(if (panel.wholeParagraph) panel.paragraph.sentences.joinToString(" ") { it.text } else panel.sentence.text)
                    }
                }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = stringResource(R.string.reader_say_it), tint = colors.ink) }
                IconButton(onClick = vm::closePanel) { Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.reader_close), tint = colors.ink) }
            }

            Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (panel) {
                    is Panel.Word -> WordBody(panel, colors)
                    is Panel.Translation -> {
                        if (panel.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.accent)
                        panel.error?.let { Text(it, color = colors.error) }
                        if (panel.translation.isNotBlank()) Text(panel.translation, style = TaleType.study, color = colors.ink)
                        if (panel.note.isNotBlank()) Text(panel.note, style = MaterialTheme.typography.bodyMedium, color = colors.soft)
                    }
                }
            }

            FlowRow(
                Modifier.padding(top = 6.dp, end = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (panel is Panel.Word) {
                    // Chunky already gives the tap its haptic tick.
                    PageButton(
                        colors = colors,
                        primary = !saved,
                        onClick = vm::saveWord,
                        enabled = !saved && !panel.loading,
                    ) {
                        if (saved) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp).padding(end = 2.dp))
                        Text(stringResource(if (saved) R.string.reader_saved_word else R.string.reader_save_word))
                    }
                    if (panel.explanation == null && panel.gloss != null && !panel.loading) {
                        PageButton(colors = colors, primary = false, onClick = vm::explainCurrent) { Text(stringResource(R.string.reader_explain_more)) }
                    }
                } else if (panel is Panel.Translation && !panel.wholeParagraph) {
                    PageButton(colors = colors, primary = false, onClick = { vm.translateParagraph(panel.paragraph, panel.sentence) }) {
                        Text(stringResource(R.string.reader_translate_paragraph))
                    }
                }
            }
            HorizontalDivider(color = colors.soft.copy(alpha = 0.2f), modifier = Modifier.padding(top = 4.dp, end = 12.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (panel is Panel.Word) {
                    PanelAction(stringResource(R.string.reader_translate_sentence), Icons.Outlined.Translate, colors) { vm.translateSentence(panel.paragraph, panel.sentence) }
                } else {
                    PanelAction(stringResource(R.string.reader_say_slowly), Icons.AutoMirrored.Filled.VolumeUp, colors) { vm.speak(panel.sentence.text, slow = true) }
                }
                if (hasAudio) PanelAction(stringResource(R.string.reader_play_from_here), Icons.Filled.PlayArrow, colors) { vm.closePanel(); vm.playFrom(panel.sentence.id) }
                PanelAction(stringResource(R.string.reader_practice_saying), Icons.Outlined.Mic, colors, onClick = onPractice)
                PanelAction(stringResource(if (bookmarked) R.string.reader_bookmarked else R.string.reader_bookmark), if (bookmarked) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder, colors, enabled = !bookmarked) {
                    vm.bookmark(panel.sentence)
                }
            }
        }
    }
}

/**
 * A chunky key coloured from the page, for buttons that sit on the reading page or its panel.
 * [primary] is the accent key; otherwise a page-coloured key with an outline. A disabled key
 * fades into the page instead of switching to the app's grey.
 */
@Composable
private fun PageButton(
    colors: Page,
    primary: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    val face = when {
        primary && enabled -> colors.accent
        primary -> colors.accent.copy(alpha = 0.35f).compositeOver(colors.raised)
        else -> colors.ground
    }
    val edge = when {
        primary && enabled -> colors.accentEdge
        primary -> colors.soft.copy(alpha = 0.35f).compositeOver(colors.raised)
        else -> colors.soft.copy(alpha = 0.45f).compositeOver(colors.ground)
    }
    val ink = when {
        primary && enabled -> colors.ground
        !enabled -> colors.soft
        else -> colors.ink
    }
    Chunky(
        face = face,
        edge = edge,
        border = if (primary) null else colors.soft.copy(alpha = 0.45f),
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 44.dp + Lip),
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) {
                Row(
                    Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun PanelAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, colors: Page, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
        Text(label, color = colors.ink, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun WordBody(panel: Panel.Word, colors: Page) {
    if (panel.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = colors.accent)
    panel.error?.let { Text(it, color = colors.error) }
    val e = panel.explanation
    if (e == null) {
        panel.gloss?.let { g -> Text(g.meaning, style = MaterialTheme.typography.headlineSmall, color = colors.ink) }
        panel.expression?.let { x -> ExpressionNote(x.text, x.meaning, "", colors) }
        if (panel.gloss != null && panel.sentence.translation.isNotBlank()) {
            Text(panel.sentence.translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = colors.soft)
        }
        return
    }
    Text(e.meaningInContext, style = MaterialTheme.typography.headlineSmall, color = colors.ink)
    if (e.grammar.isNotBlank()) Text(e.grammar, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
    e.expression?.let { x -> ExpressionNote(x.text, x.meaning, x.usage, colors) }
    if (e.otherMeanings.isNotEmpty()) {
        Text(stringResource(R.string.reader_also_means, e.otherMeanings.joinToString("; ")), style = MaterialTheme.typography.bodyMedium, color = colors.soft)
    }
    Text(e.sentenceTranslation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic, color = colors.soft)
    val tags = listOfNotNull(e.formality.takeIf { it != "neutral" }?.replaceFirstChar { it.uppercase() })
    if (tags.isNotEmpty()) Text(tags.joinToString(" · "), style = MaterialTheme.typography.labelLarge, color = colors.accent)
    if (e.confidence == "low") Text(stringResource(R.string.reader_low_confidence), color = colors.error, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun ExpressionNote(text: String, meaning: String, usage: String, colors: Page) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.accent.copy(alpha = 0.10f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(stringResource(R.string.reader_part_of_expression), style = MaterialTheme.typography.labelMedium, color = colors.accent)
        Text(stringResource(R.string.reader_quoted, text), style = MaterialTheme.typography.titleMedium, color = colors.ink)
        Text(meaning, style = MaterialTheme.typography.bodyMedium, color = colors.ink)
        if (usage.isNotBlank()) Text(usage, style = MaterialTheme.typography.bodySmall, color = colors.soft)
    }
}

@Composable
private fun ReadingSettings(prefs: ReaderPrefs, hasTranslations: Boolean, onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp).navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.reader_settings), style = MaterialTheme.typography.headlineSmall)

        Text(stringResource(R.string.reader_page), style = MaterialTheme.typography.titleSmall)
        // Five equal slots across the sheet: the circles never crowd the edge on a 360dp phone and
        // a long label (or a large font) wraps under its own circle instead of pushing the row.
        Row(Modifier.fillMaxWidth()) {
            ReaderTheme.entries.forEach { t ->
                val swatch = when (t) {
                    ReaderTheme.System -> MaterialTheme.colorScheme.background to MaterialTheme.colorScheme.onBackground
                    ReaderTheme.Light -> PageTheme.Light.ground to PageTheme.Light.ink
                    ReaderTheme.Sepia -> PageTheme.Sepia.ground to PageTheme.Sepia.ink
                    ReaderTheme.Grey -> PageTheme.Grey.ground to PageTheme.Grey.ink
                    ReaderTheme.Night -> PageTheme.Night.ground to PageTheme.Night.ink
                }
                val selected = prefs.theme == t
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Surface(
                        onClick = { onChange { it.copy(theme = t) } },
                        shape = CircleShape,
                        color = swatch.first,
                        modifier = Modifier
                            .semantics { this.selected = selected }
                            .size(48.dp)
                            .border(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, CircleShape),
                    ) { Box(contentAlignment = Alignment.Center) { Text(stringResource(R.string.reader_settings_glyph), color = swatch.second, style = TaleType.bookTitleSmall) } }
                    Text(
                        stringResource(
                            when (t) {
                                ReaderTheme.System -> R.string.reader_theme_system
                                ReaderTheme.Light -> R.string.reader_theme_light
                                ReaderTheme.Sepia -> R.string.reader_theme_sepia
                                ReaderTheme.Grey -> R.string.reader_theme_grey
                                ReaderTheme.Night -> R.string.reader_theme_night
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        maxLines = 2,
                        modifier = Modifier.padding(top = 4.dp, start = 2.dp, end = 2.dp),
                    )
                }
            }
        }

        Text(stringResource(R.string.reader_typeface), style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(selected = prefs.serif, onClick = { onChange { it.copy(serif = true) } }, shape = SegmentedButtonDefaults.itemShape(0, 2), icon = {}) {
                Text(stringResource(R.string.reader_typeface_book), style = TaleType.bookTitleSmall)
            }
            SegmentedButton(selected = !prefs.serif, onClick = { onChange { it.copy(serif = false) } }, shape = SegmentedButtonDefaults.itemShape(1, 2), icon = {}) {
                Text(stringResource(R.string.reader_typeface_modern))
            }
        }

        Stepper(stringResource(R.string.reader_text_size), stringResource(R.string.reader_percent, (prefs.fontScale * 100).roundToInt()), onLess = { onChange { it.copy(fontScale = it.fontScale - 0.1f) } }, onMore = { onChange { it.copy(fontScale = it.fontScale + 0.1f) } })
        Stepper(stringResource(R.string.reader_line_spacing), "%.1f".format(prefs.lineSpacing), onLess = { onChange { it.copy(lineSpacing = it.lineSpacing - 0.1f) } }, onMore = { onChange { it.copy(lineSpacing = it.lineSpacing + 0.1f) } })

        if (hasTranslations) {
            SwitchRow(stringResource(R.string.reader_english_under), prefs.showTranslations) { v -> onChange { it.copy(showTranslations = v) } }
        }
        SwitchRow(stringResource(R.string.reader_illustrations), prefs.showImages) { v -> onChange { it.copy(showImages = v) } }
    }
}

@Composable
private fun Stepper(label: String, value: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        // Icons rather than "-" and "+" glyphs, so a large font can't overflow the small keys.
        FilledTonalButton(onClick = onLess, modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Filled.Remove, contentDescription = stringResource(R.string.reader_decrease, label))
        }
        Text(value, style = MaterialTheme.typography.labelLarge, modifier = Modifier.widthIn(min = 64.dp).padding(horizontal = 4.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        FilledTonalButton(onClick = onMore, modifier = Modifier.size(48.dp), contentPadding = PaddingValues(0.dp)) {
            Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.reader_increase, label))
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ChapterEnd(hasNext: Boolean, hasPrevious: Boolean, colors: Page, onNext: () -> Unit, onPrevious: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(40.dp).height(2.dp).background(colors.soft.copy(alpha = 0.4f)))
        Spacer(Modifier.height(8.dp))
        if (hasNext) {
            PageButton(colors = colors, primary = true, onClick = onNext, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(stringResource(R.string.reader_next_chapter))
            }
        } else {
            Text(stringResource(R.string.reader_the_end), style = TaleType.bookTitle, color = colors.ink)
        }
        if (hasPrevious) TextButton(onClick = onPrevious) { Text(stringResource(R.string.reader_previous_chapter), color = colors.soft) }
    }
}

@Composable
private fun StudySection(study: StudyDto, colors: Page, onSpeak: (String) -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(top = 32.dp).clip(RoundedCornerShape(20.dp)).background(colors.raised).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.reader_study_title), style = TaleType.bookTitle, color = colors.ink)
        if (study.vocabulary.isNotEmpty()) {
            Text(stringResource(R.string.reader_study_words), style = MaterialTheme.typography.titleSmall, color = colors.accent, modifier = Modifier.padding(top = 4.dp))
            study.vocabulary.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(v.term, style = MaterialTheme.typography.titleMedium, color = colors.ink)
                        Text(v.meaning + if (v.note.isNotBlank()) ". ${v.note}" else "", style = MaterialTheme.typography.bodyMedium, color = colors.soft)
                    }
                    IconButton(onClick = { onSpeak(v.term) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.reader_say_term, v.term), tint = colors.ink) }
                }
            }
        }
        if (study.grammarNotes.isNotEmpty()) {
            Text(stringResource(R.string.reader_study_grammar), style = MaterialTheme.typography.titleSmall, color = colors.accent, modifier = Modifier.padding(top = 8.dp))
            study.grammarNotes.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.ink) }
        }
        if (study.questions.isNotEmpty()) {
            Text(stringResource(R.string.reader_study_questions), style = MaterialTheme.typography.titleSmall, color = colors.accent, modifier = Modifier.padding(top = 8.dp))
            study.questions.forEachIndexed { i, q ->
                var shown by remember(q) { mutableStateOf(false) }
                Column {
                    Text(stringResource(R.string.reader_question, i + 1, q.question), style = MaterialTheme.typography.bodyLarge, color = colors.ink)
                    // Test yourself: the answer can be hidden again to try once more.
                    AnimatedVisibility(shown) {
                        Text(q.answer, style = MaterialTheme.typography.bodyMedium, color = colors.ink, modifier = Modifier.padding(top = 4.dp))
                    }
                    TextButton(onClick = { shown = !shown }, contentPadding = PaddingValues(horizontal = 0.dp)) {
                        Text(stringResource(if (shown) R.string.reader_hide_answer else R.string.reader_show_answer), color = colors.accent)
                    }
                }
            }
        }
    }
}

private val SPEEDS = listOf(0.75f, 0.9f, 1f, 1.1f, 1.25f)

@Composable
private fun AudioPill(
    colors: Page,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    speed: Float,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSpeed: (Float) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = colors.raised,
        contentColor = colors.ink,
        shadowElevation = 8.dp,
        modifier = Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp).widthIn(max = 520.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp)) {
            Box(Modifier.fillMaxWidth().padding(end = 8.dp).height(3.dp).clip(CircleShape).background(colors.soft.copy(alpha = 0.25f))) {
                Box(
                    Modifier
                        .fillMaxWidth(if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(colors.accent),
                )
            }
            // The two labels share what the three buttons leave; both stay on one line at 360dp
            // and at large font sizes (they shorten rather than wrap).
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.reader_time, fmt(positionMs), fmt(durationMs)),
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.soft,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onPrevious) { Icon(Icons.Filled.SkipPrevious, stringResource(R.string.reader_previous_sentence)) }
                Surface(onClick = onToggle, shape = CircleShape, color = colors.accent, contentColor = colors.ground, modifier = Modifier.size(48.dp)) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(if (playing) R.string.reader_pause else R.string.reader_play))
                    }
                }
                IconButton(onClick = onNext) { Icon(Icons.Filled.SkipNext, stringResource(R.string.reader_next_sentence)) }
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    val speedText = speedLabel(speed)
                    val speedDescription = stringResource(R.string.reader_speed_description, speedText)
                    TextButton(
                        onClick = { onSpeed(SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]) },
                        contentPadding = PaddingValues(horizontal = 10.dp),
                        modifier = Modifier.semantics { contentDescription = speedDescription },
                    ) {
                        Text(
                            stringResource(R.string.reader_speed, speedText),
                            color = colors.accent,
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
    }
}

/** 1f reads "1", 0.75f reads "0.75": no trailing zeros. */
private fun speedLabel(speed: Float): String = java.math.BigDecimal(speed.toString()).stripTrailingZeros().toPlainString()

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
