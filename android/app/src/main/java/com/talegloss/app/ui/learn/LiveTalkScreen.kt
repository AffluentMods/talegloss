package com.talegloss.app.ui.learn

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import com.talegloss.app.data.api.ParagraphDto
import com.talegloss.app.data.api.SentenceDto
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.audio.LiveVoice
import com.talegloss.app.audio.Speed
import com.talegloss.app.ui.theme.LocalCandy
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.imePadding
import com.talegloss.app.ui.components.ChoiceChip
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.TaleType
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * A spoken conversation with the tutor. Speak, it answers out loud, and the mic opens again.
 * Tap the circle to send early while talking, or to interrupt while the tutor is speaking.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LiveTalkScreen(onEnd: () -> Unit, onType: (String) -> Unit, vm: LiveTalkViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val look = Languages.look(s.language)
    val candy = LocalCandy.current
    val voice: LiveVoice? = vm.voice
    val empty = remember { MutableStateFlow(0f) }
    val emptyText = remember { MutableStateFlow("") }
    val level by (voice?.level ?: empty).collectAsStateWithLifecycle()
    val partial by (voice?.partial ?: emptyText).collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.tap()
    }
    // The orb is a chunky key and gives its own tap haptic.
    fun tap() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.tap()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    // A conversation shouldn't be cut short by the screen turning off.
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // Leaving the app stops the mic.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.pause() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    // Start listening as soon as the conversation is ready, if the mic is already allowed.
    LaunchedEffect(s.phase == TalkPhase.Ready && s.turns.isEmpty() && s.conversationId != null) {
        if (s.phase == TalkPhase.Ready && s.turns.isEmpty() && s.conversationId != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        ) vm.tap()
    }

    LiveTalkContent(s, level, partial, vm, onTap = ::tap, onEnd = onEnd, onType = onType)
}

/** What the live talk screen can ask for. The view model does it; tests can fake it. */
interface LiveTalkActions {
    fun pause()
    fun retryInit() = Unit
    fun dismissError()
    fun sendTyped(text: String)
    fun setSpeed(speed: Speed)
    fun setAskInEnglish(on: Boolean)
    fun setMuted(on: Boolean)
    fun setTyping(on: Boolean)
    fun setInterruptByTalking(on: Boolean)
    fun setExtraTime(on: Boolean)
    fun setHandsFree(on: Boolean)
    fun setCaptions(on: Boolean)
    fun lookUp(word: String, line: String)
    fun closeLookup()
    fun saveLookup()
    fun replay(text: String, slow: Boolean)
}

/**
 * The conversation for a given state, without a view model or microphone (also used by the
 * screenshot tests). [level] is the voice level, [partial] what is being heard so far, and
 * [onTap] the mic button (which asks for the microphone permission first when needed).
 *
 * It reads like any messaging app: your lines on the right, the tutor's on the left. The tutor's
 * target-language lines are spoken; their English translations and notes are only shown. Every
 * word can be tapped for its meaning.
 */
@OptIn(ExperimentalLayoutApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun LiveTalkContent(
    s: TalkState,
    level: Float,
    partial: String,
    vm: LiveTalkActions,
    onTap: () -> Unit,
    onEnd: () -> Unit,
    onType: (String) -> Unit,
) {
    val look = Languages.look(s.language)
    val candy = LocalCandy.current
    val listening = s.phase == TalkPhase.Listening || s.phase == TalkPhase.Hearing
    val showPartial = listening && partial.isNotBlank()
    val waiting = s.phase == TalkPhase.Thinking && s.turns.lastOrNull()?.let { it.pieces.isEmpty() && it.tutor.isBlank() } == true
    val list = rememberLazyListState()
    // Newest at the bottom, like any chat; jump back down when something new arrives.
    LaunchedEffect(s.turns.size, showPartial, waiting) { list.animateScrollToItem(0) }
    val onWord: (String, String) -> Unit = { word, line -> vm.lookUp(word, line) }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        // Header: the tutor (the mascot shows what it's doing), the situation, and the way out.
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            val pose = when (s.phase) {
                TalkPhase.Listening, TalkPhase.Hearing -> "mascot_listen"
                TalkPhase.Speaking -> "mascot_talk"
                TalkPhase.Thinking, TalkPhase.Starting -> "mascot_think"
                TalkPhase.Ready -> "mascot_wave"
            }
            Box(Modifier.size(44.dp).clip(CircleShape).background(candy.accentTint), contentAlignment = Alignment.Center) {
                AnimatedContent(pose, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "pose") { p ->
                    com.talegloss.app.ui.components.Art(p, Modifier.size(40.dp))
                }
            }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text(
                    stringResource(SCENARIOS.firstOrNull { it.key == s.scenario }?.label ?: R.string.learn_scenario_free),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    look.englishName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            s.conversationId?.let { id ->
                // Text-only chat (no voice); the composer below already takes typed lines.
                IconButton(onClick = { vm.pause(); onType(id) }) {
                    Icon(Icons.AutoMirrored.Outlined.Chat, stringResource(R.string.learn_talk_type_instead), tint = candy.accentText)
                }
            }
            TextButton(onClick = { vm.pause(); onEnd() }) { Text(stringResource(R.string.learn_talk_end), color = MaterialTheme.colorScheme.error) }
        }
        ErrorNote(
            s.error,
            Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            onRetry = {
                vm.dismissError()
                if (s.conversationId == null) vm.retryInit() else onTap()
            },
        )

        // The conversation.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (s.turns.isEmpty() && !showPartial) {
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    com.talegloss.app.ui.components.Art("mascot_wave", Modifier.size(120.dp).padding(bottom = 12.dp))
                    Text(
                        look.hello.ifBlank { stringResource(R.string.learn_say_hello) },
                        style = TaleType.studyLarge.copy(localeList = look.locale),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        stringResource(R.string.learn_talk_empty, look.englishName),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            } else {
                LazyColumn(
                    state = list,
                    reverseLayout = true,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
                ) {
                    // Reversed: the first item is the newest, at the bottom.
                    if (waiting) item(key = "typing") { TypingBubble() }
                    if (showPartial) item(key = "partial") { YouBubble(partial, look.locale, faded = true, corrections = emptyList(), onWord = null) }
                    s.turns.indices.reversed().forEach { i ->
                        val t = s.turns[i]
                        if (t.pieces.isNotEmpty() || t.tutor.isNotBlank()) {
                            item(key = "t$i") { TutorBubble(t, look, s.captions, onWord = onWord, onReplay = { vm.replay(it, false) }) }
                        }
                        item(key = "u$i") { YouBubble(t.you, look.locale, faded = false, corrections = t.corrections, onWord = onWord) }
                    }
                }
            }
        }

        // What happens next, in one short line.
        AnimatedContent(
            targetState = s.notice ?: stringResource(phaseText(s.phase, s.handsFree, s.interruptByTalking, s.askInEnglish)),
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "status",
        ) { text ->
            Text(
                text,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
            )
        }

        // Quick settings, in one scrollable row.
        var options by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Speed.entries.forEach { sp ->
                ChoiceChip(selected = s.speed == sp, onClick = { vm.setSpeed(sp) }, label = { Text(stringResource(speedLabel(sp))) })
            }
            ChoiceChip(selected = s.askInEnglish, onClick = { vm.setAskInEnglish(!s.askInEnglish) }, label = { Text(stringResource(R.string.learn_talk_ask_english)) })
            ChoiceChip(selected = s.muted, onClick = { vm.setMuted(!s.muted) }, label = { Text(stringResource(R.string.learn_talk_mic_off)) })
            ChoiceChip(selected = false, onClick = { options = true }, label = { Text(stringResource(R.string.learn_talk_options)) })
        }

        // The composer: type a line, or tap the mic.
        var line by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = line,
                onValueChange = { line = it },
                placeholder = { Text(stringResource(R.string.learn_talk_type_hint), maxLines = 1) },
                shape = RoundedCornerShape(26.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
                textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                maxLines = 4,
                // Typing closes the mic, so it doesn't hear the keyboard; the reply is still spoken.
                modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused != s.typing) vm.setTyping(it.isFocused) },
            )
            if (line.isNotBlank()) {
                SendKey(
                    onClick = { vm.sendTyped(line); line = "" },
                    enabled = s.conversationId != null && s.phase != TalkPhase.Thinking && s.phase != TalkPhase.Starting,
                    modifier = Modifier.padding(start = 8.dp),
                )
            } else {
                MicButton(s.phase, level, onTap = onTap, modifier = Modifier.padding(start = 8.dp))
            }
        }

        if (options) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { options = false },
                sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp)
                        .padding(bottom = 28.dp),
                ) {
                    Text(stringResource(R.string.learn_talk_options_title), style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                    OptionRow(stringResource(R.string.learn_talk_opt_talk_over), stringResource(R.string.learn_talk_opt_talk_over_detail), s.interruptByTalking, vm::setInterruptByTalking)
                    OptionRow(stringResource(R.string.learn_talk_opt_more_time), stringResource(R.string.learn_talk_opt_more_time_detail), s.extraTime, vm::setExtraTime)
                    OptionRow(stringResource(R.string.learn_talk_opt_hands_free), stringResource(R.string.learn_talk_opt_hands_free_detail), s.handsFree, vm::setHandsFree)
                    OptionRow(stringResource(R.string.learn_talk_opt_captions), stringResource(R.string.learn_talk_opt_captions_detail, look.englishName), s.captions, vm::setCaptions)
                }
            }
        }
    }

    s.lookup?.let { l -> LookupSheet(l, look, saved = l.word.lowercase() in s.saved, vm) }
}

private val YouShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp)
private val TutorShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 6.dp, bottomEnd = 22.dp)

/** Text where every word can be tapped (Japanese and Chinese split with the dictionary breaker). */
@Composable
private fun TappableLine(text: String, style: TextStyle, onWord: (String) -> Unit, modifier: Modifier = Modifier) {
    val layout = remember(text) {
        com.talegloss.app.ui.reader.ParagraphLayout(ParagraphDto(id = "line", sentences = listOf(SentenceDto(id = "line", text = text))))
    }
    com.talegloss.app.ui.reader.TappableParagraph(
        layout = layout,
        style = style,
        selectedSentence = null,
        selectedWord = null,
        highlight = LocalCandy.current.accent,
        onWord = { _, word, _ -> onWord(word) },
        onSentence = {},
        modifier = modifier,
    )
}

@Composable
private fun YouBubble(
    text: String,
    locale: androidx.compose.ui.text.intl.LocaleList,
    faded: Boolean,
    corrections: List<com.talegloss.app.data.api.CorrectionDto>,
    onWord: ((String, String) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalAlignment = Alignment.End) {
        Surface(shape = YouShape, color = if (faded) colors.primary.copy(alpha = 0.45f) else colors.primary, contentColor = colors.onPrimary) {
            val style = MaterialTheme.typography.bodyLarge.copy(localeList = locale, color = colors.onPrimary)
            val pad = Modifier.padding(horizontal = 16.dp, vertical = 11.dp)
            if (onWord == null) Text(text, style = style, modifier = pad)
            else TappableLine(text, style, onWord = { onWord(it, text) }, modifier = pad)
        }
        corrections.forEach { c ->
            Column(
                Modifier.padding(top = 6.dp).clip(RoundedCornerShape(16.dp)).background(colors.tertiaryContainer).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.learn_correction), style = MaterialTheme.typography.labelMedium, color = colors.onTertiaryContainer)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = colors.onSurfaceVariant)) { append(c.original) }
                        append("  ")
                        withStyle(SpanStyle(color = colors.onTertiaryContainer)) { append(c.corrected) }
                    },
                    style = MaterialTheme.typography.bodyLarge.copy(localeList = locale),
                )
                Text(c.explanation, style = MaterialTheme.typography.bodySmall, color = colors.onSurface)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TutorBubble(
    t: TalkTurn,
    look: com.talegloss.app.ui.theme.LanguageLook,
    captions: Boolean,
    onWord: (String, String) -> Unit,
    onReplay: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val candy = LocalCandy.current
    Column(Modifier.fillMaxWidth().padding(end = 36.dp), horizontalAlignment = Alignment.Start) {
        Surface(shape = TutorShape, color = colors.surfaceContainerHigh, contentColor = colors.onSurface) {
            Column(Modifier.padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (t.pieces.isEmpty()) {
                    Text(t.tutor, style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale), modifier = Modifier.padding(end = 10.dp, top = 2.dp))
                }
                t.pieces.forEachIndexed { i, p ->
                    key(i) {
                        when (p.kind) {
                            PieceKind.Target -> {
                                var shown by remember { mutableStateOf(false) }
                                Row(Modifier.padding(top = if (i == 0) 0.dp else 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    if (captions || shown) {
                                        TappableLine(
                                            p.text,
                                            TaleType.study.copy(localeList = look.locale, color = colors.onSurface),
                                            onWord = { onWord(it, p.text) },
                                            modifier = Modifier.weight(1f, fill = false),
                                        )
                                    } else {
                                        Text(
                                            stringResource(R.string.learn_talk_tap_to_show),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = candy.accentText,
                                            modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(8.dp)).clickable { shown = true }.padding(vertical = 4.dp),
                                        )
                                    }
                                    IconButton(onClick = { onReplay(p.text) }, modifier = Modifier.size(36.dp)) {
                                        Icon(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.learn_talk_say_again), modifier = Modifier.size(18.dp), tint = candy.accentText)
                                    }
                                }
                            }
                            PieceKind.Translation -> Text(
                                p.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(end = 10.dp),
                            )
                            PieceKind.Note -> Text(
                                p.text,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 6.dp, end = 10.dp),
                            )
                        }
                    }
                }
                if (t.interrupted) {
                    Text(stringResource(R.string.learn_talk_interrupted), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
        if (t.vocabulary.isNotEmpty()) {
            val firstLine = t.pieces.firstOrNull { it.kind == PieceKind.Target }?.text ?: t.tutor
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                t.vocabulary.forEach { w ->
                    WordTile("${w.text} · ${w.meaning}", onClick = { onWord(w.text, firstLine) }, style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale))
                }
            }
        }
        if (t.cardsAdded.isNotEmpty()) {
            Text(
                stringResource(R.string.learn_added_to_flashcards, t.cardsAdded.joinToString(", ")),
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}

/** Three dots while the tutor writes, like any messaging app. */
@Composable
private fun TypingBubble() {
    val pulse = rememberInfiniteTransition(label = "dots")
    val phase by pulse.animateFloat(0f, 3f, infiniteRepeatable(tween(900)), label = "phase")
    val dot = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterStart) {
        Surface(shape = TutorShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(Modifier.padding(horizontal = 18.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                repeat(3) { i ->
                    val on = phase.toInt() == i
                    Box(Modifier.size(8.dp).clip(CircleShape).background(dot.copy(alpha = if (on) 0.9f else 0.35f)))
                }
            }
        }
    }
}

/** The word sheet: what a tapped word means in its line, explained by the tutor. */
@Composable
private fun LookupSheet(l: WordLookup, look: com.talegloss.app.ui.theme.LanguageLook, saved: Boolean, vm: LiveTalkActions) {
    val e = l.explanation
    androidx.compose.runtime.CompositionLocalProvider(com.talegloss.app.ui.theme.LocalLanguage provides look) {
        com.talegloss.app.ui.components.WordSheet(
            word = com.talegloss.app.ui.components.WordDetails(
                term = l.word,
                lemma = e?.lemma ?: l.word,
                partOfSpeech = e?.partOfSpeech ?: "",
                meaning = e?.meaningInContext ?: if (l.loading) stringResource(R.string.learn_talk_word_loading) else "",
                notes = e?.grammar ?: "",
                extra = if (e == null) emptyList() else listOf(
                    stringResource(R.string.learn_talk_word_line) to e.sentenceTranslation,
                    stringResource(R.string.learn_talk_word_sound) to e.formality,
                    stringResource(R.string.learn_talk_word_say) to e.pronunciation,
                ),
            ),
            saved = saved,
            onDismiss = vm::closeLookup,
            onSpeak = { slow -> vm.replay(l.word, slow) },
            onSave = vm::saveLookup,
        ) {
            if (l.loading) CircularProgressIndicator(Modifier.padding(vertical = 8.dp).size(28.dp), strokeWidth = 3.dp)
            l.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
        }
    }
}

@Composable
private fun OptionRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

private fun phaseText(phase: TalkPhase, handsFree: Boolean, talkOver: Boolean, askInEnglish: Boolean): Int = when (phase) {
    TalkPhase.Starting -> R.string.learn_talk_phase_starting
    TalkPhase.Ready -> R.string.learn_talk_phase_ready
    TalkPhase.Listening -> if (askInEnglish) R.string.learn_talk_phase_listening_english else R.string.learn_talk_phase_listening
    TalkPhase.Hearing -> R.string.learn_talk_phase_hearing
    TalkPhase.Thinking -> R.string.learn_talk_phase_thinking
    TalkPhase.Speaking -> when {
        talkOver -> R.string.learn_talk_phase_speaking_talk_over
        handsFree -> R.string.learn_talk_phase_speaking_hands_free
        else -> R.string.learn_talk_phase_speaking
    }
}

private fun speedLabel(speed: Speed): Int = when (speed) {
    Speed.Normal -> R.string.learn_speed_normal
    Speed.Slow -> R.string.learn_speed_slow
    Speed.Slower -> R.string.learn_speed_slower
}

/**
 * The mic key beside the text field. It swells with your voice while listening, pulses while
 * the tutor speaks (tap to interrupt), and spins while the tutor writes.
 */
@Composable
private fun MicButton(phase: TalkPhase, level: Float, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val size = 56.dp
    val candy = LocalCandy.current
    val pulse = rememberInfiniteTransition(label = "pulse")
    val breath by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "breath")
    val ring by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1600)), label = "ring")
    val voiceScale by animateFloatAsState(1f + level * 0.18f, tween(90), label = "level")
    val live = phase == TalkPhase.Listening || phase == TalkPhase.Hearing
    val scale = when {
        live -> voiceScale
        phase == TalkPhase.Speaking -> breath
        else -> 1f
    }
    val label = stringResource(
        when (phase) {
            TalkPhase.Ready -> R.string.learn_orb_start
            TalkPhase.Listening, TalkPhase.Hearing -> R.string.learn_orb_send
            TalkPhase.Speaking, TalkPhase.Thinking -> R.string.learn_orb_interrupt
            else -> R.string.learn_orb_wait
        },
    )
    Box(modifier.size(size + 16.dp), contentAlignment = Alignment.Center) {
        if (live || phase == TalkPhase.Speaking) {
            // A ring that grows and fades, so the key feels alive even in silence.
            Canvas(Modifier.size(size + 16.dp)) {
                val r = size.toPx() / 2 * (1f + 0.28f * ring)
                drawCircle(candy.accent.copy(alpha = 0.3f * (1f - ring)), radius = r)
            }
        }
        val ink = if (live) candy.onAccent else MaterialTheme.colorScheme.onPrimaryContainer
        com.talegloss.app.ui.components.Chunky(
            face = if (live) candy.accent else candy.accentTint,
            edge = if (live) candy.accentEdge else com.talegloss.app.ui.theme.mix(candy.accentTint, candy.accentEdge, 0.35f),
            onClick = onTap,
            enabled = phase != TalkPhase.Starting,
            radius = size / 2,
            lip = 4.dp,
            modifier = Modifier.size(width = size, height = size + 4.dp).scale(scale).semantics { contentDescription = label },
        ) {
            when (phase) {
                TalkPhase.Starting, TalkPhase.Thinking ->
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = candy.accentText)
                TalkPhase.Speaking -> Icon(Icons.Filled.PanTool, contentDescription = null, tint = ink, modifier = Modifier.size(24.dp))
                else -> Icon(Icons.Filled.Mic, contentDescription = null, tint = ink, modifier = Modifier.size(28.dp))
            }
        }
    }
}
