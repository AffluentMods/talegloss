package com.talegloss.app.ui.reader

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.talegloss.app.data.ReaderPrefs
import com.talegloss.app.data.ReaderTheme
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tags

private data class Palette(val background: Color, val text: Color, val muted: Color, val accent: Color)

@Composable
private fun palette(theme: ReaderTheme): Palette {
    val system = Palette(
        MaterialTheme.colorScheme.background,
        MaterialTheme.colorScheme.onBackground,
        MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.colorScheme.primary,
    )
    return when (theme) {
        ReaderTheme.Paper -> Palette(Color(0xFFFAF6EF), Color(0xFF1F1B16), Color(0xFF6B6157), Color(0xFFB4532A))
        ReaderTheme.Sepia -> Palette(Color(0xFFF1E4CC), Color(0xFF3B2F22), Color(0xFF75634D), Color(0xFF9A4A22))
        ReaderTheme.Night -> Palette(Color(0xFF121110), Color(0xFFD9D2C6), Color(0xFF948B7F), Color(0xFFFFB693))
        ReaderTheme.System -> system
    }
}

@Composable
fun ReaderScreen(onBack: () -> Unit, onPractice: (String, String) -> Unit = { _, _ -> }, vm: ReaderViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val ps by vm.playerState.collectAsStateWithLifecycle()
    val narrating: String? = s.chapter?.let { c ->
        if (ps.itemId == vm.itemId(c.index)) com.talegloss.app.audio.Narration.sentenceAt(c.audio.segments, ps.positionMs)?.id else null
    }
    val colors = palette(prefs.theme)
    // Status bar icons readable on the reader's background (light icons on night, dark on paper).
    val view = androidx.compose.ui.platform.LocalView.current
    val lightBackground = colors.background.luminance() > 0.5f
    androidx.compose.runtime.DisposableEffect(lightBackground) {
        val window = (view.context as? android.app.Activity)?.window
        val controller = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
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
    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var settingsOpen by remember { mutableStateOf(false) }

    val bodyStyle = TextStyle(
        fontFamily = FontFamily.Serif,
        fontSize = (19 * prefs.fontScale).sp,
        lineHeight = prefs.lineSpacing.em,
        color = colors.text,
    )

    LaunchedEffect(s.chapter?.index) {
        if (s.chapter != null) list.scrollToItem((s.initialParagraph + 1).coerceAtLeast(0))
    }
    LaunchedEffect(list, s.chapter?.index) {
        snapshotFlow { list.firstVisibleItemIndex }.collect { i -> vm.onVisible((i - 1).coerceAtLeast(0)) }
    }
    LaunchedEffect(s.message) { s.message?.let { snackbar.showSnackbar(it); vm.dismissMessage() } }
    // Read + listen: keep the sentence being narrated on screen.
    LaunchedEffect(narrating) {
        val c = s.chapter ?: return@LaunchedEffect
        if (narrating == null || !ps.playing) return@LaunchedEffect
        val idx = c.content.paragraphs.indexOfFirst { p -> p.sentences.any { it.id == narrating } }
        if (idx < 0) return@LaunchedEffect
        val item = idx + 1 // the chapter title is item 0
        val visible = list.layoutInfo.visibleItemsInfo.map { it.index }
        if (item !in visible.dropLast(1)) list.animateScrollToItem(item)
    }

    Box(Modifier.fillMaxSize().background(colors.background)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = colors.text) }
                Column(Modifier.weight(1f)) {
                    Text(s.book?.title ?: "", color = colors.text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    s.chapter?.let {
                        Text("${it.index + 1} / ${s.book?.chapterCount ?: "?"} · ${it.title}", color = colors.muted, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box {
                    IconButton(onClick = { settingsOpen = true }) { Icon(Icons.Filled.FormatSize, "Reading settings", tint = colors.text) }
                    DropdownMenu(expanded = settingsOpen, onDismissRequest = { settingsOpen = false }) {
                        ReaderSettingsMenu(prefs, hasTranslations = s.book?.hasTranslations == true, onChange = vm::updatePrefs)
                    }
                }
            }
            if (s.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(20.dp)) }

            val ch = s.chapter
            if (ch != null) {
                LazyColumn(
                    state = list,
                    contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = if (s.panel != null) 320.dp else 48.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    item {
                        Text(ch.title, color = colors.text, fontFamily = FontFamily.Serif, fontSize = (26 * prefs.fontScale).sp, modifier = Modifier.padding(vertical = 24.dp))
                    }
                    itemsIndexed(ch.content.paragraphs, key = { _, p -> p.id }) { _, p ->
                        when (p.kind) {
                            "image" -> if (prefs.showImages) {
                                AsyncImage(
                                    model = vm.imageUrl(p.imageKey),
                                    contentDescription = p.caption.ifBlank { null },
                                    contentScale = ContentScale.FillWidth,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(max = 520.dp),
                                )
                            }
                            "heading" -> Text(
                                p.sentences.joinToString(" ") { it.text },
                                color = colors.text,
                                fontFamily = FontFamily.Serif,
                                fontSize = (21 * prefs.fontScale).sp,
                                modifier = Modifier.padding(top = 20.dp, bottom = 8.dp),
                            )
                            else -> {
                                val layout = remember(p) { ParagraphLayout(p) }
                                Column(Modifier.padding(bottom = 16.dp)) {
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
                                            color = colors.muted,
                                            fontStyle = FontStyle.Italic,
                                            fontSize = (15 * prefs.fontScale).sp,
                                            lineHeight = 1.4.em,
                                            modifier = Modifier.padding(top = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (!ch.study.isEmpty) {
                        item { StudySection(ch.study, colors.text, colors.muted, colors.accent, onSpeak = { vm.speak(it) }) }
                    }
                    item {
                        Row(Modifier.fillMaxWidth().padding(vertical = 32.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            if (ch.index > 0) TextButton(onClick = vm::previous) { Text("← Previous", color = colors.accent) } else Box(Modifier)
                            if (ch.hasNext) OutlinedButton(onClick = vm::next) { Text("Next chapter →", color = colors.accent) }
                            else Text("The end", color = colors.muted, fontFamily = FontFamily.Serif)
                        }
                    }
                }
                if (ch.audio.available) {
                    AudioBar(
                        background = colors.background,
                        content = colors.text,
                        accent = colors.accent,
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
        }

        AnimatedVisibility(
            visible = s.panel != null,
            enter = slideInVertically { it },
            exit = slideOutVertically { it },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            s.panel?.let { panel ->
                PanelCard(
                    panel = panel,
                    onPractice = { onPractice(panel.sentence.text, s.book?.language ?: "es-MX") },
                    saved = (panel as? Panel.Word)?.word?.lowercase() in s.savedWords,
                    bookmarked = panel.sentence.id in s.bookmarked,
                    vm = vm,
                )
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.TopCenter).statusBarsPadding())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PanelCard(panel: Panel, saved: Boolean, bookmarked: Boolean, vm: ReaderViewModel, onPractice: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(8.dp).navigationBarsPadding(),
        shape = RoundedCornerShape(20.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
    ) {
        Column(
            Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (panel) {
                        is Panel.Word -> panel.word
                        is Panel.Translation -> if (panel.wholeParagraph) "Paragraph" else "Sentence"
                    },
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                when (panel) {
                    is Panel.Word -> {
                        SpeakButton({ vm.speak(panel.word) })
                        SpeakButton({ vm.speak(panel.word, slow = true) }, slow = true)
                    }
                    is Panel.Translation -> SpeakButton({
                        vm.speak(if (panel.wholeParagraph) panel.paragraph.sentences.joinToString(" ") { it.text } else panel.sentence.text)
                    })
                }
                IconButton(onClick = vm::closePanel) { Icon(Icons.Filled.Close, "Close") }
            }
            when (panel) {
                is Panel.Word -> WordBody(panel)
                is Panel.Translation -> {
                    if (panel.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    panel.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (panel.translation.isNotBlank()) Text(panel.translation, style = MaterialTheme.typography.bodyLarge)
                    if (panel.note.isNotBlank()) Text(panel.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (panel is Panel.Word) {
                    AssistChip(onClick = vm::saveWord, enabled = !saved && !panel.loading, label = { Text(if (saved) "Saved ✓" else "Save word") })
                    if (panel.explanation == null && panel.gloss != null && !panel.loading) {
                        AssistChip(onClick = vm::explainCurrent, label = { Text("More detail") })
                    }
                    AssistChip(onClick = { vm.translateSentence(panel.paragraph, panel.sentence) }, label = { Text("Translate sentence") })
                } else if (panel is Panel.Translation && !panel.wholeParagraph) {
                    AssistChip(onClick = { vm.translateParagraph(panel.paragraph, panel.sentence) }, label = { Text("Whole paragraph") })
                    AssistChip(onClick = { vm.speak(panel.sentence.text, slow = true) }, label = { Text("Listen slowly") })
                }
                if (vm.state.value.chapter?.audio?.available == true) {
                    AssistChip(onClick = { vm.closePanel(); vm.playFrom(panel.sentence.id) }, label = { Text("Play from here") })
                }
                AssistChip(onClick = onPractice, label = { Text("Practice saying it") })
                AssistChip(
                    onClick = { vm.bookmark(panel.sentence) },
                    enabled = !bookmarked,
                    leadingIcon = { Icon(Icons.Filled.BookmarkAdd, null, Modifier.size(18.dp)) },
                    label = { Text(if (bookmarked) "Bookmarked" else "Bookmark") },
                )
            }
        }
    }
}

@Composable
private fun WordBody(panel: Panel.Word) {
    if (panel.loading) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    panel.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val e = panel.explanation
    if (e == null) {
        panel.gloss?.let { g ->
            val sub = listOf(g.lemma.takeIf { !it.equals(panel.word, ignoreCase = true) }, g.pos).filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(g.meaning, style = MaterialTheme.typography.titleLarge)
        }
        panel.expression?.let { x -> Text("Part of “${x.text}”: ${x.meaning}", style = MaterialTheme.typography.bodyLarge) }
        if (panel.gloss != null && panel.sentence.translation.isNotBlank()) {
            Text(panel.sentence.translation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
        }
        return
    }
    val sub = listOf(e.lemma.takeIf { !it.equals(panel.word, ignoreCase = true) }, e.partOfSpeech, e.gender, e.pronunciation)
        .filterNotNull().filter { it.isNotBlank() }.joinToString(" · ")
    if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(e.meaningInContext, style = MaterialTheme.typography.titleLarge)
    if (e.grammar.isNotBlank()) Text(e.grammar, style = MaterialTheme.typography.bodyMedium)
    e.expression?.let { x ->
        Text("Part of “${x.text}”: ${x.meaning}", style = MaterialTheme.typography.bodyLarge)
        if (x.usage.isNotBlank()) Text(x.usage, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (e.otherMeanings.isNotEmpty()) {
        Text("Also: ${e.otherMeanings.joinToString("; ")}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Text(e.sentenceTranslation, style = MaterialTheme.typography.bodyMedium, fontStyle = FontStyle.Italic)
    if (e.confidence == "low") Text("The tutor isn't sure about this one.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
    if (e.formality != "neutral") Tags(listOf(e.formality))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderSettingsMenu(prefs: ReaderPrefs, hasTranslations: Boolean, onChange: ((ReaderPrefs) -> ReaderPrefs) -> Unit) {
    Column(Modifier.padding(16.dp).width(280.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Text size", Modifier.weight(1f))
            TextButton(onClick = { onChange { it.copy(fontScale = it.fontScale - 0.1f) } }) { Text("A−") }
            TextButton(onClick = { onChange { it.copy(fontScale = it.fontScale + 0.1f) } }) { Text("A+") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Line spacing", Modifier.weight(1f))
            TextButton(onClick = { onChange { it.copy(lineSpacing = it.lineSpacing - 0.1f) } }) { Text("−") }
            TextButton(onClick = { onChange { it.copy(lineSpacing = it.lineSpacing + 0.1f) } }) { Text("+") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ReaderTheme.entries.forEach { t ->
                FilterChip(selected = prefs.theme == t, onClick = { onChange { it.copy(theme = t) } }, label = { Text(t.name) })
            }
        }
        if (hasTranslations) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Show English under text", Modifier.weight(1f))
                Switch(checked = prefs.showTranslations, onCheckedChange = { v -> onChange { it.copy(showTranslations = v) } })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Show illustrations", Modifier.weight(1f))
            Switch(checked = prefs.showImages, onCheckedChange = { v -> onChange { it.copy(showImages = v) } })
        }
    }
}


@Composable
private fun StudySection(
    study: com.talegloss.app.data.api.StudyDto,
    text: Color,
    muted: Color,
    accent: Color,
    onSpeak: (String) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(top = 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.material3.HorizontalDivider(color = muted.copy(alpha = 0.4f))
        Text("Study this chapter", color = text, fontFamily = FontFamily.Serif, fontSize = 22.sp)
        if (study.vocabulary.isNotEmpty()) {
            Text("WORDS", color = muted, style = MaterialTheme.typography.labelMedium)
            study.vocabulary.forEach { v ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${v.term} — ${v.meaning}", color = text, style = MaterialTheme.typography.bodyLarge)
                        if (v.note.isNotBlank()) Text(v.note, color = muted, style = MaterialTheme.typography.bodyMedium)
                    }
                    SpeakButton({ onSpeak(v.term) })
                }
            }
        }
        if (study.grammarNotes.isNotEmpty()) {
            Text("GRAMMAR", color = muted, style = MaterialTheme.typography.labelMedium)
            study.grammarNotes.forEach { Text("• $it", color = text, style = MaterialTheme.typography.bodyMedium) }
        }
        if (study.questions.isNotEmpty()) {
            Text("QUESTIONS", color = muted, style = MaterialTheme.typography.labelMedium)
            study.questions.forEachIndexed { i, q ->
                var shown by remember(q) { mutableStateOf(false) }
                Column {
                    Text("${i + 1}. ${q.question}", color = text, style = MaterialTheme.typography.bodyLarge)
                    if (shown) Text(q.answer, color = accent, style = MaterialTheme.typography.bodyMedium)
                    else TextButton(onClick = { shown = true }) { Text("Show answer", color = accent) }
                }
            }
        }
    }
}


private val SPEEDS = listOf(0.75f, 0.9f, 1f, 1.1f, 1.25f)

@Composable
private fun AudioBar(
    background: Color,
    content: Color,
    accent: Color,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    speed: Float,
    onToggle: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSpeed: (Float) -> Unit,
) {
    val barColor = if (background.luminance() > 0.5f) androidx.compose.ui.graphics.lerp(background, Color.Black, 0.05f)
    else androidx.compose.ui.graphics.lerp(background, Color.White, 0.07f)
    androidx.compose.material3.Surface(color = barColor, contentColor = content, modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            androidx.compose.material3.LinearProgressIndicator(
                progress = { if (durationMs > 0) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = accent,
                trackColor = content.copy(alpha = 0.15f),
                drawStopIndicator = {},
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${fmt(positionMs)} / ${fmt(durationMs)}",
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onPrevious) { Icon(androidx.compose.material.icons.Icons.Filled.SkipPrevious, "Previous sentence") }
                androidx.compose.material3.FilledIconButton(
                    onClick = onToggle,
                    colors = androidx.compose.material3.IconButtonDefaults.filledIconButtonColors(containerColor = accent, contentColor = background),
                ) {
                    Icon(
                        if (playing) androidx.compose.material.icons.Icons.Filled.Pause else androidx.compose.material.icons.Icons.Filled.PlayArrow,
                        if (playing) "Pause" else "Play",
                    )
                }
                IconButton(onClick = onNext) { Icon(androidx.compose.material.icons.Icons.Filled.SkipNext, "Next sentence") }
                TextButton(
                    onClick = { onSpeed(SPEEDS[(SPEEDS.indexOf(speed).coerceAtLeast(0) + 1) % SPEEDS.size]) },
                    modifier = Modifier.weight(1f),
                ) { Text("${speed}×", color = accent) }
            }
        }
    }
}

private fun fmt(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return "%d:%02d".format(s / 60, s % 60)
}
