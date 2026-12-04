package com.talegloss.app.ui.learn

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import com.talegloss.app.ui.components.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import com.talegloss.app.ui.components.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.talegloss.app.ui.theme.LocalCandy
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ExerciseDto
import com.talegloss.app.data.api.LessonDto
import com.talegloss.app.ui.LessonRoute
import com.talegloss.app.ui.components.SpeakButton
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class Feedback(val correct: Boolean, val message: String)

data class LessonState(
    val lesson: LessonDto? = null,
    val loading: Boolean = true,
    val started: Boolean = false,
    val index: Int = 0,
    val correct: Int = 0,
    val feedback: Feedback? = null,
    val checking: Boolean = false,
    val finished: Boolean = false,
    val xp: Int = 0,
    val error: String? = null,
) {
    val exercise: ExerciseDto? get() = lesson?.content?.exercises?.getOrNull(index)
    val total: Int get() = lesson?.content?.exercises?.size ?: 0
}

@HiltViewModel
class LessonViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: LearningRepository,
    private val speaker: Speaker,
) : ViewModel() {
    private val route = savedState.toRoute<LessonRoute>()
    private val _state = MutableStateFlow(LessonState())
    val state: StateFlow<LessonState> = _state

    init {
        viewModelScope.launch {
            try {
                val l = repo.lesson(route.language, route.level, route.unit, route.index)
                _state.update { it.copy(lesson = l) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message) }
            } finally {
                _state.update { it.copy(loading = false) }
            }
        }
    }

    private val language get() = _state.value.lesson?.language ?: route.language

    fun start() = _state.update { it.copy(started = true) }
    fun speak(text: String, slow: Boolean = false) = speaker.speak(text, language, slow)

    /** Grades locally; typed answers that don't match are double-checked by the server. */
    fun submit(answer: String) {
        val ex = _state.value.exercise ?: return
        if (_state.value.feedback != null || _state.value.checking) return
        val expected = listOf(ex.answer) + ex.accepted
        when (Answers.check(answer, expected)) {
            Match.Exact -> grade(true, ex.explanation)
            Match.AccentsOnly -> grade(true, "Watch the accents: ${ex.answer}")
            Match.Wrong -> if (ex.type in setOf("type_translation", "listen_type") && answer.isNotBlank()) {
                _state.update { it.copy(checking = true) }
                viewModelScope.launch {
                    val ok = runCatching { repo.checkAnswer(_state.value.lesson!!.id, _state.value.index, answer) }.getOrNull()
                    _state.update { it.copy(checking = false) }
                    if (ok?.correct == true) grade(true, ok.feedback.ifBlank { ex.explanation })
                    else grade(false, "Correct answer: ${ex.answer}. ${ok?.feedback ?: ex.explanation}".trim())
                }
            } else {
                grade(false, "Correct answer: ${ex.answer}. ${ex.explanation}".trim())
            }
        }
    }

    /** match_pairs reports its own result. */
    fun grade(correct: Boolean, message: String) {
        val ex = _state.value.exercise ?: return
        _state.update { it.copy(feedback = Feedback(correct, message), correct = it.correct + if (correct) 1 else 0) }
        if (ex.type != "listen_type") speak(ex.target.replace("___", ex.answer))
    }

    fun next() {
        val s = _state.value
        if (s.index + 1 < s.total) {
            _state.update { it.copy(index = it.index + 1, feedback = null) }
            return
        }
        _state.update { it.copy(finished = true, xp = -1) }
        viewModelScope.launch {
            val r = runCatching { repo.completeLesson(s.lesson!!.id, s.correct, s.total) }.getOrNull()
            _state.update { it.copy(xp = r?.xp ?: 0) }
        }
    }
}

@Composable
fun LessonScreen(onClose: () -> Unit, vm: LessonViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(4.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, "Close lesson") }
            if (s.started && s.total > 0) {
                com.talegloss.app.ui.components.ChunkyProgress(
                    (s.index + if (s.feedback != null) 1 else 0).toFloat() / s.total,
                    Modifier.weight(1f).padding(end = 20.dp),
                    color = LocalCandy.current.correct,
                )
            }
        }
        if (s.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            Text("Preparing your lesson. The first time takes a few seconds.", modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        com.talegloss.app.ui.components.ErrorNote(s.error, Modifier.padding(20.dp))
        val lesson = s.lesson ?: return
        when {
            s.finished -> Finished(s.correct, s.total, s.xp, onClose)
            !s.started -> Intro(lesson, vm)
            else -> s.exercise?.let { ex -> ExerciseView(ex, s, vm) }
        }
    }
}

@Composable
private fun Intro(lesson: LessonDto, vm: LessonViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val look = com.talegloss.app.ui.theme.LocalLanguage.current
        // The title beside the reading mascot; without the art it is just the two lines.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Unit ${lesson.unitIndex + 1}, lesson ${lesson.lessonIndex + 1}", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Text(lesson.content.title, style = MaterialTheme.typography.headlineMedium)
            }
            com.talegloss.app.ui.components.Art("mascot_read", Modifier.size(104.dp))
        }
        Text(lesson.content.intro, style = MaterialTheme.typography.bodyLarge)
        if (lesson.content.vocabulary.isNotEmpty()) {
            Text("New words", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            com.talegloss.app.ui.components.Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    lesson.content.vocabulary.forEach { v ->
                        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(v.target, style = com.talegloss.app.ui.theme.TaleType.study.copy(localeList = look.locale))
                                Text(v.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            SpeakButton({ vm.speak(v.target) })
                        }
                    }
                }
            }
        }
        Button(onClick = vm::start, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 54.dp)) {
            Text("Start the lesson: ${lesson.content.exercises.size} exercises")
        }
    }
}

@Composable
private fun Finished(correct: Int, total: Int, xp: Int, onClose: () -> Unit) {
    val candy = LocalCandy.current
    val passed = correct * 10 >= total * 6
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            com.talegloss.app.ui.components.PopIn {
                com.talegloss.app.ui.components.Art(if (passed) "mascot_cheer" else "mascot_think", Modifier.size(200.dp))
            }
            Text(
                if (correct * 10 >= total * 8) "Excellent work!" else if (passed) "Well done!" else "Keep going!",
                style = MaterialTheme.typography.displaySmall,
                color = if (passed) candy.correct else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat("Points", if (xp < 0) "…" else "+$xp", candy.sun, candy.sunEdge, candy.onSun, Modifier.weight(1f))
                Stat("Correct", "$correct of $total", candy.correct, candy.correctEdge, if (com.talegloss.app.ui.theme.LocalDark.current) candy.onAccent else Color.White, Modifier.weight(1f))
            }
            if (!passed) {
                Text("Score 60% or more to complete the lesson.", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
            }
            Text("New words from this lesson were added to your reviews.", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 14.dp))
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) { Text("Continue") }
        }
        if (passed) com.talegloss.app.ui.components.Confetti()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExerciseView(ex: ExerciseDto, s: LessonState, vm: LessonViewModel) {
    val answered = s.feedback != null
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(ex.instruction, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (ex.type) {
                "choose_translation" -> {
                    Prompt(ex.target, onSpeak = { vm.speak(ex.target) })
                    ex.options.forEach { o -> Choice(o, enabled = !answered) { vm.submit(o) } }
                }
                "fill_gap" -> {
                    Text(ex.target, style = MaterialTheme.typography.headlineMedium)
                    Text(ex.english, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ex.options.forEach { o -> Choice(o, enabled = !answered) { vm.submit(o) } }
                }
                "build_sentence" -> BuildSentence(ex, answered, onSubmit = vm::submit)
                "type_translation" -> {
                    Text(ex.english, style = MaterialTheme.typography.headlineMedium)
                    TypedAnswer(s.index, answered || s.checking, onSubmit = vm::submit)
                }
                "listen_type" -> {
                    LaunchedEffect(ex) { vm.speak(ex.target) }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        LargeFloatingActionButton(onClick = { vm.speak(ex.target) }) { Icon(Icons.AutoMirrored.Filled.VolumeUp, "Play") }
                        OutlinedButton(onClick = { vm.speak(ex.target, slow = true) }, modifier = Modifier.align(Alignment.CenterVertically)) { Text("Slower") }
                    }
                    TypedAnswer(s.index, answered || s.checking, onSubmit = vm::submit)
                }
                "match_pairs" -> MatchPairs(ex, answered, onDone = { mistakes ->
                    vm.grade(mistakes == 0, if (mistakes == 0) "All matched." else "$mistakes wrong tries.")
                }, onSpeak = { vm.speak(it) })
                else -> Text("Unknown exercise type: ${ex.type}")
            }
            if (s.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
        LaunchedEffect(s.feedback) {
            s.feedback?.let { f ->
                haptics.performHapticFeedback(
                    if (f.correct) androidx.compose.ui.hapticfeedback.HapticFeedbackType.Confirm
                    else androidx.compose.ui.hapticfeedback.HapticFeedbackType.Reject,
                )
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = s.feedback != null,
            enter = androidx.compose.animation.slideInVertically(androidx.compose.animation.core.spring(dampingRatio = 0.7f, stiffness = 500f)) { it },
        ) {
            val f = s.feedback ?: return@AnimatedVisibility
            val candy = LocalCandy.current
            val container = if (f.correct) candy.correctTint else candy.wrongTint
            val content = if (f.correct) candy.onCorrectTint else candy.onWrongTint
            androidx.compose.material3.Surface(color = container, contentColor = content, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.layout.Box(
                            Modifier.size(36.dp).clip(androidx.compose.foundation.shape.CircleShape).background(if (f.correct) candy.correct else candy.wrong),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                if (f.correct) Icons.Filled.Check else Icons.Filled.Close,
                                contentDescription = null,
                                tint = if (com.talegloss.app.ui.theme.LocalDark.current) candy.onAccent else Color.White,
                                modifier = Modifier.size(24.dp),
                            )
                        }
                        Text(if (f.correct) "Correct!" else "Not quite", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(start = 12.dp))
                    }
                    if (f.message.isNotBlank()) Text(f.message, style = MaterialTheme.typography.bodyMedium)
                    Button(
                        onClick = vm::next,
                        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                            containerColor = if (f.correct) candy.correct else candy.wrong,
                            contentColor = if (com.talegloss.app.ui.theme.LocalDark.current) candy.onAccent else Color.White,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Continue") }
                }
            }
        }
    }
}

@Composable
private fun Prompt(text: String, onSpeak: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text,
            style = com.talegloss.app.ui.theme.TaleType.studyLarge.copy(localeList = com.talegloss.app.ui.theme.LocalLanguage.current.locale),
            modifier = Modifier.weight(1f),
        )
        SpeakButton(onSpeak)
    }
}

@Composable
private fun Choice(text: String, enabled: Boolean, onClick: () -> Unit) {
    val candy = LocalCandy.current
    com.talegloss.app.ui.components.Chunky(
        face = candy.card,
        edge = candy.lineEdge,
        border = candy.line,
        onClick = onClick,
        enabled = enabled,
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.titleMedium.copy(localeList = com.talegloss.app.ui.theme.LocalLanguage.current.locale),
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
        )
    }
}

/** One number from the lesson, as a coloured tile. */
@Composable
private fun Stat(label: String, value: String, face: Color, edge: Color, on: Color, modifier: Modifier = Modifier) {
    com.talegloss.app.ui.components.Chunky(face = face, edge = edge, radius = 18.dp, modifier = modifier) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = on.copy(alpha = 0.85f))
            Text(value, style = MaterialTheme.typography.headlineSmall, color = on)
        }
    }
}

@Composable
private fun TypedAnswer(step: Int, disabled: Boolean, onSubmit: (String) -> Unit) {
    // Keyed on the exercise, so an answer never carries over into the next typing exercise.
    var text by remember(step) { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        enabled = !disabled,
        placeholder = { Text("Type your answer") },
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        textStyle = MaterialTheme.typography.bodyLarge,
    )
    Button(onClick = { onSubmit(text) }, enabled = !disabled && text.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Check") }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuildSentence(ex: ExerciseDto, answered: Boolean, onSubmit: (String) -> Unit) {
    val picked = remember(ex) { mutableStateListOf<Int>() }
    Text(ex.english, style = MaterialTheme.typography.headlineMedium)
    Card(Modifier.fillMaxWidth().heightIn(min = 72.dp)) {
        FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            picked.forEach { i ->
                FilledTonalButton(onClick = { if (!answered) picked.remove(i) }) { Text(ex.options[i]) }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ex.options.forEachIndexed { i, tile ->
            OutlinedButton(onClick = { picked.add(i) }, enabled = !answered && i !in picked) { Text(tile) }
        }
    }
    Button(
        onClick = { onSubmit(picked.joinToString(" ") { ex.options[it] }) },
        enabled = !answered && picked.isNotEmpty(),
        modifier = Modifier.fillMaxWidth(),
    ) { Text("Check") }
}

@Composable
private fun MatchPairs(ex: ExerciseDto, answered: Boolean, onDone: (Int) -> Unit, onSpeak: (String) -> Unit) {
    val left = remember(ex) { ex.pairs.map { it.target }.shuffled() }
    val right = remember(ex) { ex.pairs.map { it.english }.shuffled() }
    val matched = remember(ex) { mutableStateListOf<String>() }
    var selected by remember(ex) { mutableStateOf<String?>(null) }
    var mistakes by remember(ex) { mutableStateOf(0) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            left.forEach { t ->
                val done = t in matched
                val chosen = selected == t
                if (chosen) FilledTonalButton(onClick = { selected = null }, modifier = Modifier.fillMaxWidth()) { Text(t) }
                else OutlinedButton(onClick = { selected = t; onSpeak(t) }, enabled = !done && !answered, modifier = Modifier.fillMaxWidth()) { Text(t) }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            right.forEach { e ->
                val done = ex.pairs.any { it.english == e && it.target in matched }
                OutlinedButton(
                    onClick = {
                        val t = selected ?: return@OutlinedButton
                        if (ex.pairs.any { it.target == t && it.english == e }) {
                            matched.add(t)
                            selected = null
                            if (matched.size == ex.pairs.size) onDone(mistakes)
                        } else {
                            mistakes++
                        }
                    },
                    enabled = !done && !answered,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(e) }
            }
        }
    }
}
