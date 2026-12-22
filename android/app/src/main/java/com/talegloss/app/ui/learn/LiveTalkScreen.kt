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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.talegloss.app.R
import com.talegloss.app.audio.Speed
import com.talegloss.app.audio.TalkVoice
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.ListRow
import com.talegloss.app.ui.components.Segments
import com.talegloss.app.ui.components.SettingSwitch
import com.talegloss.app.ui.theme.LanguageLook
import com.talegloss.app.ui.theme.Languages
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import com.talegloss.app.ui.theme.mix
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
    val voice: TalkVoice? = vm.voice
    val empty = remember { MutableStateFlow(0f) }
    val emptyText = remember { MutableStateFlow("") }
    val level by (voice?.level ?: empty).collectAsStateWithLifecycle()
    val partial by (voice?.partial ?: emptyText).collectAsStateWithLifecycle()
    val context = LocalContext.current

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // After two refusals Android stops asking, and only the phone's settings help.
        if (granted) vm.tap() else vm.micDenied(forGood = context.activity()?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECORD_AUDIO) } == true)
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

    /** Tries again what failed; [listen] opens the mic when that is all there is to do. */
    fun retry(listen: () -> Unit) = listen()
    fun dismissFix() = Unit
    fun retryLookup() = Unit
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
    CompositionLocalProvider(LocalLanguage provides look) {
        val listening = s.phase == TalkPhase.Listening || s.phase == TalkPhase.Hearing
        val showPartial = listening && partial.isNotBlank()
        val waiting = s.phase == TalkPhase.Thinking && s.turns.lastOrNull()?.let { it.pieces.isEmpty() && it.tutor.isBlank() } == true
        var options by rememberSaveable { mutableStateOf(false) }
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            TalkHeader(s) { vm.pause(); onEnd() }
            ErrorNote(
                s.error,
                Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
                onRetry = { vm.retry(onTap) },
            )
            s.fix?.let { PhoneFix(it, s, vm, onTap) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (s.turns.isEmpty() && !showPartial) Welcome(look) else Conversation(s, partial.takeIf { showPartial }, waiting, vm)
            }
            // What happens next, in one short line.
            AnimatedContent(
                targetState = s.notice ?: stringResource(phaseText(s.phase, s.handsFree, s.interruptByTalking, s.askInEnglish)),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "status",
            ) { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.titleSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            if (s.typing) Composer(s, vm) else Controls(s, level, vm, onTap) { options = true }
        }
        if (options) TalkOptions(s, vm, onDismiss = { options = false }, onType = s.conversationId?.let { id -> { vm.pause(); onType(id) } })
        s.lookup?.let { l -> LookupSheet(l, l.word.lowercase() in s.saved, vm::closeLookup, { slow -> vm.replay(l.word, slow) }, vm::saveLookup, vm::retryLookup) }
    }
}

/** What the phone is missing for a spoken conversation, and how to get it. */
@Composable
private fun PhoneFix(fix: TalkFix, s: TalkState, vm: LiveTalkActions, onTap: () -> Unit) {
    val context = LocalContext.current
    val typing = stringResource(R.string.talk_type_instead) to { vm.dismissFix(); vm.setTyping(true) }
    val (message, actions) = when (fix) {
        TalkFix.AllowMic -> stringResource(R.string.talk_mic_denied) to listOf(stringResource(R.string.talk_mic_allow) to onTap, typing)
        TalkFix.MicInSettings -> stringResource(R.string.talk_mic_denied) to listOf(stringResource(R.string.talk_open_settings) to { vm.dismissFix(); context.openAppSettings() }, typing)
        TalkFix.GetVoice -> stringResource(R.string.voice_missing, LocalLanguage.current.englishName) to
            listOf(stringResource(R.string.voice_get) to { context.openVoiceSettings() }, stringResource(R.string.voice_read_instead) to vm::dismissFix)
    }
    HelpNote(message, if (s.typing) actions - typing else actions, Modifier.padding(horizontal = 20.dp, vertical = 4.dp))
}

/** The tutor (its pose shows what it is doing), the scene, and the way out. */
@Composable
private fun TalkHeader(s: TalkState, onFinish: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        val pose = when (s.phase) {
            TalkPhase.Listening, TalkPhase.Hearing -> "mascot_listen"
            TalkPhase.Speaking -> "mascot_talk"
            TalkPhase.Thinking, TalkPhase.Starting -> "mascot_think"
            TalkPhase.Ready -> "mascot_wave"
        }
        AnimatedContent(pose, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "pose") { p -> Art(p, Modifier.size(48.dp)) }
        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
            Text(stringResource(SCENARIOS.firstOrNull { it.key == s.scenario }?.label ?: R.string.learn_scenario_free), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(correctsText(s.correctionMode)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalButton(onClick = onFinish) { Text(stringResource(R.string.talk_finish)) }
    }
}

internal fun correctsText(mode: String): Int = when (mode) {
    "every" -> R.string.talk_corrects_every
    "on_request" -> R.string.talk_corrects_on_request
    "none" -> R.string.talk_corrects_none
    else -> R.string.talk_corrects_important
}

@Composable
private fun Welcome(look: LanguageLook) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 32.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Art("mascot_wave", Modifier.size(132.dp).padding(bottom = 10.dp))
        Text(look.hello.ifBlank { stringResource(R.string.learn_say_hello) }, style = TaleType.studyLarge.copy(localeList = look.locale), textAlign = TextAlign.Center)
        Text(
            stringResource(R.string.learn_talk_empty, look.englishName),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
    }
}

@Composable
private fun Conversation(s: TalkState, partial: String?, waiting: Boolean, vm: LiveTalkActions) {
    val list = rememberLazyListState()
    // Newest at the bottom, like any chat; jump back down when something new arrives.
    LaunchedEffect(s.turns.size, partial != null, waiting) { list.animateScrollToItem(0) }
    val onWord: (String, String) -> Unit = { word, line -> vm.lookUp(word, line) }
    LazyColumn(
        state = list,
        reverseLayout = true,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.Top),
    ) {
        // Reversed: the first item is the newest, at the bottom.
        if (waiting) item(key = "typing") { TypingBubble() }
        if (partial != null) item(key = "partial") { YouBubble(partial, emptyList(), faded = true) }
        s.turns.indices.reversed().forEach { i ->
            val t = s.turns[i]
            if (t.pieces.isNotEmpty() || t.tutor.isNotBlank()) {
                item(key = "t$i") { TutorReply(t, s.captions, onWord = onWord, onReplay = { vm.replay(it, false) }) }
            }
            item(key = "u$i") { YouBubble(t.you, t.corrections, onWord = onWord) }
        }
    }
}

@Composable
private fun TutorReply(t: TalkTurn, captions: Boolean, onWord: (String, String) -> Unit, onReplay: (String) -> Unit) {
    val soft = MaterialTheme.colorScheme.onSurfaceVariant
    val style = TaleType.study.copy(localeList = LocalLanguage.current.locale)
    Column(Modifier.fillMaxWidth().padding(end = 40.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (t.pieces.isEmpty()) TutorSide { TappableLine(AnnotatedString(t.tutor), style, onWord = { onWord(it, t.tutor) }, marks = glossesIn(t.tutor, t.vocabulary)) }
        replyParts(t.pieces).forEachIndexed { n, part ->
            key(n) {
                TutorSide(tinted = part.trying) {
                    part.pieces.forEachIndexed { i, p ->
                        key(i) {
                            when (p.kind) {
                                PieceKind.Target -> SpokenLine(p.text, style, captions, glossesIn(p.text, t.vocabulary), { onWord(it, p.text) }) { onReplay(p.text) }
                                PieceKind.Translation -> Text(p.text, style = MaterialTheme.typography.bodySmall, color = soft)
                                PieceKind.Note -> if (part.trying && i == 0) {
                                    Text(p.text.trimEnd(':', ' '), style = MaterialTheme.typography.labelMedium, color = LocalCandy.current.accentText)
                                } else {
                                    Text(p.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = if (i == 0) 0.dp else 6.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        if (t.interrupted) Text(stringResource(R.string.learn_talk_interrupted), style = MaterialTheme.typography.bodySmall, color = soft)
        if (t.cardsAdded.isNotEmpty()) CardsAdded(t.cardsAdded)
    }
}

/** A line the tutor said out loud. With captions off it stays hidden until tapped. */
@Composable
private fun SpokenLine(text: String, style: TextStyle, captions: Boolean, marks: List<GlossMark>, onWord: (String) -> Unit, onReplay: () -> Unit) {
    val candy = LocalCandy.current
    var shown by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (captions || shown) {
            TappableLine(AnnotatedString(text), style, onWord, Modifier.weight(1f, fill = false), marks)
        } else {
            Text(
                stringResource(R.string.learn_talk_tap_to_show),
                style = MaterialTheme.typography.bodyLarge,
                color = candy.accentText,
                modifier = Modifier.weight(1f, fill = false).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button) { shown = true }.padding(vertical = 8.dp),
            )
        }
        IconButton(onClick = onReplay, modifier = Modifier.offset(x = 10.dp).size(40.dp)) {
            Icon(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.learn_talk_say_again), modifier = Modifier.size(20.dp), tint = candy.accentText)
        }
    }
}

/** The mic in the middle, with typing and a slower voice on either side. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Controls(s: TalkState, level: Float, vm: LiveTalkActions, onTap: () -> Unit, onOptions: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            SideKey(stringResource(R.string.talk_type), Icons.Outlined.Keyboard, false, Modifier.weight(1f)) { vm.setTyping(true) }
            MicButton(s.phase, level, onTap = onTap)
            val slow = s.speed != Speed.Normal
            SideKey(stringResource(if (slow) R.string.talk_normal_speed else R.string.learn_speed_slower), Icons.Outlined.Schedule, slow, Modifier.weight(1f)) {
                vm.setSpeed(if (slow) Speed.Normal else Speed.Slower)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
            Quiet(stringResource(if (s.askInEnglish) R.string.talk_back_to_target else R.string.learn_talk_ask_english, LocalLanguage.current.englishName)) { vm.setAskInEnglish(!s.askInEnglish) }
            Quiet(stringResource(R.string.learn_talk_options), onOptions)
        }
    }
}

@Composable
private fun Quiet(label: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp)) { Text(label, color = LocalCandy.current.accentText) }
}

@Composable
private fun SideKey(label: String, icon: ImageVector, on: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val candy = LocalCandy.current
    Column(
        modifier.clip(RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(56.dp).clip(CircleShape).background(if (on) candy.accentTint else candy.fill), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = if (on) candy.accentText else MaterialTheme.colorScheme.onSurface)
        }
        Text(label, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

/** Typing a line instead of saying it. The mic is closed meanwhile; the reply is still spoken. */
@Composable
private fun Composer(s: TalkState, vm: LiveTalkActions) {
    var line by rememberSaveable { mutableStateOf("") }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 12.dp, top = 6.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { vm.setTyping(false) }) { Icon(Icons.Outlined.Mic, stringResource(R.string.talk_back_to_mic), tint = LocalCandy.current.accentText) }
        MessageField(line, { line = it }, stringResource(R.string.learn_talk_type_hint), Modifier.weight(1f))
        SendKey(
            onClick = { vm.sendTyped(line); line = "" },
            enabled = line.isNotBlank() && s.conversationId != null && s.phase != TalkPhase.Thinking && s.phase != TalkPhase.Starting,
            modifier = Modifier.padding(start = 8.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TalkOptions(s: TalkState, vm: LiveTalkActions, onDismiss: () -> Unit, onType: (() -> Unit)?) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(stringResource(R.string.learn_talk_options_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.talk_voice_speed), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
            Segments(Speed.entries.map { stringResource(speedLabel(it)) }, Speed.entries.indexOf(s.speed), { vm.setSpeed(Speed.entries[it]) }, Modifier.padding(bottom = 8.dp))
            SettingSwitch(stringResource(R.string.learn_talk_opt_hands_free), s.handsFree, vm::setHandsFree, sub = stringResource(R.string.learn_talk_opt_hands_free_detail))
            SettingSwitch(stringResource(R.string.learn_talk_opt_more_time), s.extraTime, vm::setExtraTime, sub = stringResource(R.string.learn_talk_opt_more_time_detail))
            SettingSwitch(stringResource(R.string.learn_talk_opt_talk_over), s.interruptByTalking, vm::setInterruptByTalking, sub = stringResource(R.string.learn_talk_opt_talk_over_detail))
            SettingSwitch(stringResource(R.string.learn_talk_opt_captions), s.captions, vm::setCaptions, sub = stringResource(R.string.learn_talk_opt_captions_detail, LocalLanguage.current.englishName))
            SettingSwitch(stringResource(R.string.learn_talk_mic_off), s.muted, vm::setMuted)
            if (onType != null) ListRow(stringResource(R.string.talk_by_text), sub = stringResource(R.string.talk_by_text_sub), onClick = onType, divider = false)
        }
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
 * The big mic. It swells with your voice while listening, pulses while the tutor speaks (tap to
 * interrupt), and spins while the tutor writes.
 */
@Composable
private fun MicButton(phase: TalkPhase, level: Float, onTap: () -> Unit, modifier: Modifier = Modifier) {
    val size = 92.dp
    val candy = LocalCandy.current
    val pulse = rememberInfiniteTransition(label = "pulse")
    val breath by pulse.animateFloat(1f, 1.05f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "breath")
    val voiceScale by animateFloatAsState(level.coerceIn(0f, 1f), tween(90), label = "level")
    val live = phase == TalkPhase.Listening || phase == TalkPhase.Hearing
    val label = stringResource(
        when (phase) {
            TalkPhase.Ready -> R.string.learn_orb_start
            TalkPhase.Listening, TalkPhase.Hearing -> R.string.learn_orb_send
            TalkPhase.Speaking, TalkPhase.Thinking -> R.string.learn_orb_interrupt
            else -> R.string.learn_orb_wait
        },
    )
    Box(modifier.size(size + 28.dp), contentAlignment = Alignment.Center) {
        // The halo is your voice: it grows as you speak.
        if (live) Canvas(Modifier.size(size + 28.dp)) { drawCircle(candy.accentTint, radius = (size / 2 + 8.dp + 6.dp * voiceScale).toPx()) }
        val busy = phase == TalkPhase.Starting || phase == TalkPhase.Thinking
        val strong = !busy && phase != TalkPhase.Speaking
        Chunky(
            face = if (strong) candy.accent else candy.accentTint,
            edge = if (strong) candy.accentEdge else mix(candy.accentTint, candy.accentEdge, 0.35f),
            onClick = onTap,
            enabled = phase != TalkPhase.Starting,
            radius = size / 2,
            lip = 4.dp,
            modifier = Modifier.size(width = size, height = size + 4.dp).scale(if (phase == TalkPhase.Speaking) breath else 1f).semantics { contentDescription = label },
        ) {
            when {
                busy -> CircularProgressIndicator(Modifier.size(34.dp), strokeWidth = 3.dp, color = candy.accentText)
                phase == TalkPhase.Speaking -> Icon(Icons.Filled.PanTool, contentDescription = null, tint = candy.accentText, modifier = Modifier.size(34.dp))
                else -> Icon(Icons.Outlined.Mic, contentDescription = null, tint = candy.onAccent, modifier = Modifier.size(42.dp))
            }
        }
    }
}
