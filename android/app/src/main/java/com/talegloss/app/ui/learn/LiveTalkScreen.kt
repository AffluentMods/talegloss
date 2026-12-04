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
import androidx.compose.material.icons.automirrored.filled.Send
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
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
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
import com.talegloss.app.audio.LiveVoice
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
    val voice: LiveVoice? = vm.voice
    val empty = remember { MutableStateFlow(0f) }
    val emptyText = remember { MutableStateFlow("") }
    val level by (voice?.level ?: empty).collectAsStateWithLifecycle()
    val partial by (voice?.partial ?: emptyText).collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.tap()
    }
    fun tap() {
        haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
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

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // Header: who you're talking with, and how to leave.
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    SCENARIOS.firstOrNull { it.key == s.scenario }?.label ?: "Free chat",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    look.englishName,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
            }
            s.conversationId?.let { id -> TextButton(onClick = { vm.pause(); onType(id) }) { Text("Type instead") } }
            TextButton(onClick = { vm.pause(); onEnd() }) { Text("End", color = MaterialTheme.colorScheme.error) }
        }
        ErrorNote(s.error, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), onRetry = { vm.dismissError(); tap() })

        // Captions: the tutor's latest line, and what you said (with corrections).
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState(), reverseScrolling = true).padding(horizontal = 24.dp),
            verticalArrangement = Arrangement.Bottom,
        ) {
            val last = s.turns.lastOrNull()
            if (s.captions) {
                if (last == null) {
                    Text(
                        look.hello.ifBlank { "Say hello to begin." },
                        style = TaleType.studyLarge.copy(localeList = look.locale),
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        "Say hello to begin. Speak ${look.englishName}, or ask in English if you get stuck.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    )
                }
                if (last != null) {
                    Text("You", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(last.you, style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale), modifier = Modifier.padding(top = 2.dp))
                    last.corrections.forEach { c ->
                        Column(
                            Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.tertiaryContainer).padding(12.dp),
                        ) {
                            Text(
                                buildAnnotatedString {
                                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(c.original) }
                                    append("  ")
                                    withStyle(SpanStyle(color = MaterialTheme.colorScheme.onTertiaryContainer)) { append(c.corrected) }
                                },
                                style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                            )
                            Text(c.explanation, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    if (last.cardsAdded.isNotEmpty()) {
                        Text(
                            "Added to your flashcards: ${last.cardsAdded.joinToString(", ")}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (last.tutor.isNotBlank() || last.parts.isNotEmpty()) {
                        Text(
                            if (last.interrupted) "Tutor (interrupted)" else "Tutor",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 20.dp),
                        )
                        val accent = MaterialTheme.colorScheme.primary
                        Text(
                            if (last.parts.isEmpty()) androidx.compose.ui.text.AnnotatedString(last.tutor) else buildAnnotatedString {
                                last.parts.forEachIndexed { i, part ->
                                    if (i > 0) append(' ')
                                    if (part.target) {
                                        withStyle(SpanStyle(color = accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)) { append(part.text) }
                                    } else append(part.text)
                                }
                            },
                            style = TaleType.study.copy(localeList = look.locale),
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    if (last.vocabulary.isNotEmpty()) {
                        FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            last.vocabulary.forEach { w ->
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                                    Text(
                                        "${w.text} · ${w.meaning}",
                                        style = MaterialTheme.typography.labelLarge.copy(localeList = look.locale),
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Text(
                    "Captions are off. Listen and answer.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if ((s.phase == TalkPhase.Listening || s.phase == TalkPhase.Hearing) && partial.isNotBlank()) {
                Text("You", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 20.dp))
                Text(partial, style = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(16.dp))
        }

        // The orb, and what it will do if tapped.
        Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            // The mascot acts out the conversation, once its artwork exists.
            val pose = when (s.phase) {
                TalkPhase.Listening, TalkPhase.Hearing -> "mascot_listen"
                TalkPhase.Speaking -> "mascot_talk"
                TalkPhase.Thinking, TalkPhase.Starting -> "mascot_think"
                TalkPhase.Ready -> "mascot_wave"
            }
            AnimatedContent(pose, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "pose") { p ->
                com.talegloss.app.ui.components.Art(p, Modifier.size(124.dp))
            }
            // With the mascot on screen, the button can be smaller and leave room for captions.
            Orb(s.phase, level, onTap = ::tap, compact = com.talegloss.app.ui.components.rememberArt("mascot_wave") != null)
            AnimatedContent(
                targetState = s.notice ?: phaseText(s.phase, s.handsFree, s.interruptByTalking, s.askInEnglish),
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "status",
            ) { text ->
                Text(
                    text,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp, start = 24.dp, end = 24.dp),
                )
            }
        }

        if (s.typing) {
            var line by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf("") }
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.material3.OutlinedTextField(
                    value = line,
                    onValueChange = { line = it },
                    placeholder = { Text("Type what you'd say") },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = look.locale),
                    singleLine = true,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.weight(1f),
                )
                androidx.compose.material3.FilledIconButton(
                    onClick = { vm.sendTyped(line); line = "" },
                    enabled = line.isNotBlank() && s.phase != TalkPhase.Thinking,
                    modifier = Modifier.padding(start = 8.dp).size(52.dp),
                ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
            }
        }

        // Settings for the call.
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            com.talegloss.app.audio.Speed.entries.forEach { sp ->
                ChoiceChip(selected = s.speed == sp, onClick = { vm.setSpeed(sp) }, label = { Text(sp.label) })
            }
        }
        // The two things you reach for mid-conversation; the rest live in Options.
        var options by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
        FlowRow(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChoiceChip(selected = s.askInEnglish, onClick = { vm.setAskInEnglish(!s.askInEnglish) }, label = { Text("Ask in English") })
            ChoiceChip(selected = s.muted, onClick = { vm.setMuted(!s.muted) }, label = { Text("Mic off") })
            ChoiceChip(selected = s.typing, onClick = { vm.setTyping(!s.typing) }, label = { Text("Type a line") })
            ChoiceChip(selected = false, onClick = { options = true }, label = { Text("Options") })
        }
        if (options) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { options = false },
                sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true),
            ) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
                    Text("Conversation options", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 8.dp))
                    OptionRow("Talk over the tutor", "Start talking while it speaks and it stops to listen. Turn off if it stops by itself in a noisy room.", s.interruptByTalking, vm::setInterruptByTalking)
                    OptionRow("More time to think", "Waits longer after you pause before answering.", s.extraTime, vm::setExtraTime)
                    OptionRow("Hands-free", "The mic opens again by itself after each reply.", s.handsFree, vm::setHandsFree)
                    OptionRow("Captions", "Shows what the tutor says, with the ${look.englishName} parts highlighted.", s.captions, vm::setCaptions)
                }
            }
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

private fun phaseText(phase: TalkPhase, handsFree: Boolean, talkOver: Boolean, askInEnglish: Boolean): String = when (phase) {
    TalkPhase.Starting -> "Connecting to your tutor…"
    TalkPhase.Ready -> "Tap to talk"
    TalkPhase.Listening -> if (askInEnglish) "Listening in English. Ask your question." else "Listening. Take your time; pauses are fine."
    TalkPhase.Hearing -> "Hearing you…"
    TalkPhase.Thinking -> "Thinking…"
    TalkPhase.Speaking -> when {
        talkOver -> "Just start talking to interrupt."
        handsFree -> "Tap to interrupt. The mic opens when it finishes."
        else -> "Tap to interrupt"
    }
}

/** A circle in the language's colour that breathes with the voice: your volume while listening, a pulse while the tutor speaks. */
@Composable
private fun Orb(phase: TalkPhase, level: Float, onTap: () -> Unit, compact: Boolean = false) {
    val box = if (compact) 150.dp else 220.dp
    val button = if (compact) 96.dp else 136.dp
    val colors = MaterialTheme.colorScheme
    val pulse = rememberInfiniteTransition(label = "pulse")
    val breath by pulse.animateFloat(1f, 1.08f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "breath")
    val ring by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1600)), label = "ring")
    val voiceScale by animateFloatAsState(1f + level * 0.22f, tween(90), label = "level")
    val scale = when (phase) {
        TalkPhase.Listening, TalkPhase.Hearing -> voiceScale
        TalkPhase.Speaking -> breath
        else -> 1f
    }
    val label = when (phase) {
        TalkPhase.Ready -> "Start talking"
        TalkPhase.Listening, TalkPhase.Hearing -> "Send what I said"
        TalkPhase.Speaking, TalkPhase.Thinking -> "Interrupt the tutor"
        else -> "Please wait"
    }
    Box(Modifier.size(box), contentAlignment = Alignment.Center) {
        if (phase == TalkPhase.Listening || phase == TalkPhase.Hearing || phase == TalkPhase.Speaking) {
            // An expanding ring that fades, so the circle feels alive even in silence.
            Canvas(Modifier.size(box)) {
                val r = size.minDimension / 2 * (0.62f + 0.38f * ring)
                drawCircle(colors.primary.copy(alpha = 0.22f * (1f - ring)), radius = r)
            }
        }
        Surface(
            onClick = onTap,
            enabled = phase != TalkPhase.Starting,
            shape = CircleShape,
            color = if (phase == TalkPhase.Listening || phase == TalkPhase.Hearing) colors.primary else colors.primaryContainer,
            contentColor = if (phase == TalkPhase.Listening || phase == TalkPhase.Hearing) colors.onPrimary else colors.onPrimaryContainer,
            shadowElevation = 6.dp,
            modifier = Modifier.size(button).scale(scale).semantics { contentDescription = label },
        ) {
            Box(contentAlignment = Alignment.Center) {
                when (phase) {
                    TalkPhase.Starting, TalkPhase.Thinking ->
                        CircularProgressIndicator(Modifier.size(40.dp), strokeWidth = 3.dp, color = colors.primary)
                    TalkPhase.Speaking -> Icon(Icons.Filled.PanTool, contentDescription = null, modifier = Modifier.size(40.dp))
                    else -> Icon(Icons.Filled.Mic, contentDescription = null, modifier = Modifier.size(48.dp))
                }
            }
        }
    }
}

