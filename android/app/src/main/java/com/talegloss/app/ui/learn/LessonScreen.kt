package com.talegloss.app.ui.learn

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.R
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.ExerciseDto
import com.talegloss.app.data.api.LessonDto
import com.talegloss.app.ui.LessonRoute
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.Chunky
import com.talegloss.app.ui.components.ChunkyProgress
import com.talegloss.app.ui.components.Confetti
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.OutlinedButton
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * How an answer went. The screen words it: [answer] is the expected answer to show, [note] the
 * explanation, [accentsOnly] a right answer missing accents, [mistakes] the wrong tries in a
 * matching exercise.
 */
data class Feedback(
    val correct: Boolean,
    val note: String = "",
    val answer: String? = null,
    val accentsOnly: Boolean = false,
    val mistakes: Int? = null,
)

data class LessonState(
    val lesson: LessonDto? = null,
    val loading: Boolean = true,
    val started: Boolean = false,
    val index: Int = 0,
    val correct: Int = 0,
    /** The option picked in a multiple choice exercise, to light it up. */
    val chosen: String? = null,
    val feedback: Feedback? = null,
    val checking: Boolean = false,
    val finished: Boolean = false,
    val xp: Int = 0,
    val error: String? = null,
) {
    val exercise: ExerciseDto? get() = lesson?.content?.exercises?.getOrNull(index)
    val total: Int get() = lesson?.content?.exercises?.size ?: 0

    /** Leaving now would lose answers already given. */
    val inProgress: Boolean get() = started && !finished && (index > 0 || feedback != null)
}

/** What the lesson screen can ask for. The view model does it; previews and tests can fake it. */
interface LessonActions {
    fun start()
    fun speak(text: String, slow: Boolean = false)
    fun submit(answer: String)
    fun gradeMatch(mistakes: Int)
    fun next()
}

@HiltViewModel
class LessonViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: LearningRepository,
    private val speaker: Speaker,
) : ViewModel(), LessonActions {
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

    override fun start() = _state.update { it.copy(started = true) }
    override fun speak(text: String, slow: Boolean) = speaker.speak(text, language, slow)

    /** Grades locally; typed answers that don't match are double-checked by the server. */
    override fun submit(answer: String) {
        val ex = _state.value.exercise ?: return
        if (_state.value.feedback != null || _state.value.checking) return
        _state.update { it.copy(chosen = answer) }
        val expected = listOf(ex.answer) + ex.accepted
        when (Answers.check(answer, expected)) {
            Match.Exact -> grade(Feedback(true, note = ex.explanation))
            Match.AccentsOnly -> grade(Feedback(true, answer = ex.answer, accentsOnly = true))
            Match.Wrong -> if (ex.type in setOf("type_translation", "listen_type") && answer.isNotBlank()) {
                _state.update { it.copy(checking = true) }
                viewModelScope.launch {
                    val ok = runCatching { repo.checkAnswer(_state.value.lesson!!.id, _state.value.index, answer) }.getOrNull()
                    _state.update { it.copy(checking = false) }
                    if (ok?.correct == true) grade(Feedback(true, note = ok.feedback.ifBlank { ex.explanation }))
                    else grade(Feedback(false, answer = ex.answer, note = ok?.feedback ?: ex.explanation))
                }
            } else {
                grade(Feedback(false, answer = ex.answer, note = ex.explanation))
            }
        }
    }

    /** match_pairs reports its own result. */
    override fun gradeMatch(mistakes: Int) = grade(Feedback(mistakes == 0, mistakes = mistakes))

    private fun grade(f: Feedback) {
        val ex = _state.value.exercise ?: return
        _state.update { it.copy(feedback = f, correct = it.correct + if (f.correct) 1 else 0) }
        if (ex.type != "listen_type") speak(ex.target.replace("___", ex.answer))
    }

    override fun next() {
        val s = _state.value
        if (s.index + 1 < s.total) {
            _state.update { it.copy(index = it.index + 1, feedback = null, chosen = null) }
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
    LessonContent(s, vm, onClose)
}

/** The lesson for a given state, without a view model (also used by the screenshot tests). */
@Composable
fun LessonContent(s: LessonState, vm: LessonActions, onClose: () -> Unit) {
    var confirmQuit by rememberSaveable { mutableStateOf(false) }
    fun close() {
        if (s.inProgress) confirmQuit = true else onClose()
    }
    BackHandler(enabled = s.inProgress) { confirmQuit = true }

    Column(Modifier.fillMaxSize().imePadding()) {
        Row(Modifier.padding(4.dp).height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::close) { Icon(Icons.Filled.Close, stringResource(R.string.learn_lesson_close)) }
            if (s.started && s.total > 0) {
                ChunkyProgress(
                    (s.index + if (s.feedback != null) 1 else 0).toFloat() / s.total,
                    Modifier.weight(1f).padding(end = 20.dp),
                    color = LocalCandy.current.correct,
                )
            }
        }
        if (s.loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
            Text(stringResource(R.string.learn_lesson_preparing), modifier = Modifier.padding(20.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        ErrorNote(s.error, Modifier.padding(20.dp))
        val lesson = s.lesson
        if (lesson != null) {
            when {
                s.finished -> Finished(s.correct, s.total, s.xp, onClose)
                !s.started -> Intro(lesson, vm)
                else -> s.exercise?.let { ex -> ExerciseView(ex, s, vm) }
            }
        }
    }

    if (confirmQuit) {
        val candy = LocalCandy.current
        AlertDialog(
            onDismissRequest = { confirmQuit = false },
            icon = if (rememberArt("mascot_sad") != null) {
                { Art("mascot_sad", Modifier.size(96.dp)) }
            } else null,
            title = { Text(stringResource(R.string.learn_quit_title)) },
            text = { Text(stringResource(R.string.learn_quit_body)) },
            confirmButton = {
                Button(onClick = { confirmQuit = false }) { Text(stringResource(R.string.learn_quit_keep_going)) }
            },
            dismissButton = {
                OutlinedButton(onClick = { confirmQuit = false; onClose() }) { Text(stringResource(R.string.learn_quit_leave), color = candy.onWrongTint) }
            },
        )
    }
}

@Composable
private fun Intro(lesson: LessonDto, vm: LessonActions) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val look = LocalLanguage.current
        // The title beside the reading mascot; without the art it is just the two lines.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.learn_lesson_position, lesson.unitIndex + 1, lesson.lessonIndex + 1),
                    style = MaterialTheme.typography.labelLarge,
                    color = LocalCandy.current.accentText,
                )
                Text(lesson.content.title, style = MaterialTheme.typography.headlineMedium)
            }
            Art("mascot_read", Modifier.size(104.dp))
        }
        Text(lesson.content.intro, style = MaterialTheme.typography.bodyLarge)
        if (lesson.content.vocabulary.isNotEmpty()) {
            Text(stringResource(R.string.learn_lesson_new_words), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 6.dp)) {
                    lesson.content.vocabulary.forEach { v ->
                        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(v.target, style = TaleType.study.copy(localeList = look.locale))
                                Text(v.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            SpeakButton({ vm.speak(v.target) })
                        }
                    }
                }
            }
        }
        val count = lesson.content.exercises.size
        Button(onClick = vm::start, modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 54.dp)) {
            Text(pluralStringResource(R.plurals.learn_lesson_start, count, count))
        }
    }
}

@Composable
private fun Finished(correct: Int, total: Int, xp: Int, onClose: () -> Unit) {
    val candy = LocalCandy.current
    val passed = correct * 10 >= total * 6
    BoxWithConstraints(Modifier.fillMaxSize()) {
        // Centred when it fits; scrolls on small phones and large text.
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PopIn { Art(if (passed) "mascot_cheer" else "mascot_think", Modifier.size(200.dp)) }
            Text(
                stringResource(
                    when {
                        correct * 10 >= total * 8 -> R.string.learn_finished_excellent
                        passed -> R.string.learn_finished_well_done
                        else -> R.string.learn_finished_keep_going
                    },
                ),
                style = MaterialTheme.typography.displaySmall,
                color = if (passed) candy.correct else MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 8.dp),
            )
            Row(Modifier.padding(top = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Stat(
                    stringResource(R.string.learn_finished_points),
                    if (xp < 0) "…" else stringResource(R.string.learn_finished_points_value, xp),
                    candy.sun, candy.sunEdge, candy.onSun, Modifier.weight(1f),
                )
                Stat(
                    stringResource(R.string.learn_finished_correct),
                    stringResource(R.string.learn_finished_correct_value, correct, total),
                    candy.correct, candy.correctEdge, onCandy(), Modifier.weight(1f),
                )
            }
            if (!passed) {
                Text(
                    stringResource(R.string.learn_finished_pass_hint),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = 14.dp),
                )
            }
            Text(
                stringResource(R.string.learn_finished_reviews_added),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 14.dp),
            )
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth().padding(top = 24.dp).heightIn(min = 52.dp)) {
                Text(stringResource(R.string.learn_continue))
            }
        }
        if (passed) Confetti()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExerciseView(ex: ExerciseDto, s: LessonState, vm: LessonActions) {
    val answered = s.feedback != null
    val expected = listOf(ex.answer) + ex.accepted
    fun choiceLook(o: String): ChoiceLook = when {
        !answered -> ChoiceLook.Open
        Answers.check(o, expected) != Match.Wrong -> ChoiceLook.Right
        o == s.chosen -> ChoiceLook.Wrong
        else -> ChoiceLook.Faded
    }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(ex.instruction, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when (ex.type) {
                "choose_translation" -> {
                    Prompt(ex.target, onSpeak = { vm.speak(ex.target) })
                    ex.options.forEach { o -> Choice(o, choiceLook(o)) { vm.submit(o) } }
                }
                "fill_gap" -> {
                    Text(ex.target, style = MaterialTheme.typography.headlineMedium)
                    Text(ex.english, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ex.options.forEach { o -> Choice(o, choiceLook(o)) { vm.submit(o) } }
                }
                "build_sentence" -> BuildSentence(ex, answered, onSubmit = vm::submit)
                "type_translation" -> {
                    Text(ex.english, style = MaterialTheme.typography.headlineMedium)
                    TypedAnswer(s.index, answered || s.checking, onSubmit = vm::submit)
                }
                "listen_type" -> {
                    LaunchedEffect(ex) { vm.speak(ex.target) }
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundKey(Icons.AutoMirrored.Filled.VolumeUp, stringResource(R.string.learn_play), onClick = { vm.speak(ex.target) })
                        OutlinedButton(onClick = { vm.speak(ex.target, slow = true) }) { Text(stringResource(R.string.learn_slower)) }
                    }
                    TypedAnswer(s.index, answered || s.checking, onSubmit = vm::submit)
                }
                "match_pairs" -> MatchPairs(ex, answered, onDone = vm::gradeMatch, onSpeak = { vm.speak(it) })
                else -> Text(stringResource(R.string.learn_unknown_exercise, ex.type))
            }
            if (s.checking) LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        val haptics = LocalHapticFeedback.current
        LaunchedEffect(s.feedback) {
            s.feedback?.let { f -> haptics.performHapticFeedback(if (f.correct) HapticFeedbackType.Confirm else HapticFeedbackType.Reject) }
        }
        AnimatedVisibility(
            visible = s.feedback != null,
            enter = slideInVertically(spring(dampingRatio = 0.7f, stiffness = 500f)) { it },
        ) {
            val f = s.feedback ?: return@AnimatedVisibility
            FeedbackPanel(f, onNext = vm::next)
        }
    }
}

@Composable
private fun FeedbackPanel(f: Feedback, onNext: () -> Unit) {
    val candy = LocalCandy.current
    val container = if (f.correct) candy.correctTint else candy.wrongTint
    val content = if (f.correct) candy.onCorrectTint else candy.onWrongTint
    val message = when {
        f.mistakes != null -> if (f.mistakes == 0) stringResource(R.string.learn_match_all) else pluralStringResource(R.plurals.learn_match_mistakes, f.mistakes, f.mistakes)
        f.accentsOnly && f.answer != null -> stringResource(R.string.learn_feedback_accents, f.answer)
        !f.correct && f.answer != null -> listOf(stringResource(R.string.learn_feedback_answer, f.answer), f.note.trim()).filter { it.isNotBlank() }.joinToString(" ")
        else -> f.note
    }
    Surface(color = container, contentColor = content, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (f.correct) candy.correct else candy.wrong),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (f.correct) Icons.Filled.Check else Icons.Filled.Close, contentDescription = null, tint = onCandy(), modifier = Modifier.size(24.dp))
                }
                Text(
                    stringResource(if (f.correct) R.string.learn_feedback_correct else R.string.learn_feedback_wrong),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            if (message.isNotBlank()) Text(message, style = MaterialTheme.typography.bodyMedium)
            Button(
                onClick = onNext,
                colors = ButtonDefaults.buttonColors(containerColor = if (f.correct) candy.correct else candy.wrong, contentColor = onCandy()),
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            ) { Text(stringResource(R.string.learn_continue)) }
        }
    }
}

@Composable
private fun Prompt(text: String, onSpeak: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = TaleType.studyLarge.copy(localeList = LocalLanguage.current.locale), modifier = Modifier.weight(1f))
        SpeakButton(onSpeak)
    }
}

/** How a multiple choice option looks: open to tap, or after answering. */
private enum class ChoiceLook { Open, Right, Wrong, Faded }

@Composable
private fun Choice(text: String, look: ChoiceLook, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val (face, edge, border) = when (look) {
        ChoiceLook.Right -> Triple(candy.correctTint, candy.correct, candy.correct)
        ChoiceLook.Wrong -> Triple(candy.wrongTint, candy.wrong, candy.wrong)
        else -> Triple(candy.card, candy.lineEdge, candy.line)
    }
    val ink = when (look) {
        ChoiceLook.Open -> scheme.onSurface
        ChoiceLook.Right -> candy.onCorrectTint
        ChoiceLook.Wrong -> candy.onWrongTint
        ChoiceLook.Faded -> scheme.onSurfaceVariant
    }
    Chunky(
        face = face,
        edge = edge,
        border = border,
        onClick = onClick,
        enabled = look == ChoiceLook.Open,
        contentAlignment = Alignment.CenterStart,
        modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text,
                style = MaterialTheme.typography.titleMedium.copy(localeList = LocalLanguage.current.locale),
                color = ink,
                modifier = Modifier.weight(1f),
            )
            when (look) {
                ChoiceLook.Right -> Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.learn_choice_right), tint = candy.correct)
                ChoiceLook.Wrong -> Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.learn_choice_wrong), tint = candy.wrong)
                else -> Unit
            }
        }
    }
}

/** One number from the lesson, as a coloured tile. */
@Composable
private fun Stat(label: String, value: String, face: Color, edge: Color, on: Color, modifier: Modifier = Modifier) {
    Chunky(face = face, edge = edge, radius = 18.dp, modifier = modifier) {
        Column(Modifier.padding(vertical = 14.dp, horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = on.copy(alpha = 0.85f))
            Text(value, style = MaterialTheme.typography.headlineSmall, color = on, maxLines = 1)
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
        placeholder = { Text(stringResource(R.string.learn_type_answer)) },
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(localeList = LocalLanguage.current.locale),
    )
    Button(onClick = { onSubmit(text) }, enabled = !disabled && text.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(stringResource(R.string.learn_check))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuildSentence(ex: ExerciseDto, answered: Boolean, onSubmit: (String) -> Unit) {
    val picked = remember(ex) { mutableStateListOf<Int>() }
    val candy = LocalCandy.current
    val wordStyle = MaterialTheme.typography.titleMedium.copy(localeList = LocalLanguage.current.locale)
    Text(ex.english, style = MaterialTheme.typography.headlineMedium)
    // The answer so far, on a tray; tap a word to send it back.
    Chunky(
        face = MaterialTheme.colorScheme.surfaceContainerLow,
        edge = candy.lineEdge,
        border = candy.line,
        radius = 18.dp,
        lip = 3.dp,
        contentAlignment = Alignment.TopStart,
        modifier = Modifier.fillMaxWidth().heightIn(min = 76.dp),
    ) {
        FlowRow(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            picked.forEach { i -> WordTile(ex.options[i], onClick = { picked.remove(i) }, enabled = !answered, style = wordStyle) }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ex.options.forEachIndexed { i, tile ->
            // A used word leaves its outline behind, so the others stay put.
            WordTile(tile, onClick = { picked.add(i) }, enabled = !answered, ghost = i in picked, style = wordStyle)
        }
    }
    Button(
        onClick = { onSubmit(picked.joinToString(" ") { ex.options[it] }) },
        enabled = !answered && picked.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
    ) { Text(stringResource(R.string.learn_check)) }
}

/** How a tile in a matching exercise looks. */
private enum class PairLook { Open, Picked, Matched, Mismatch }

@Composable
private fun MatchPairs(ex: ExerciseDto, answered: Boolean, onDone: (Int) -> Unit, onSpeak: (String) -> Unit) {
    val left = remember(ex) { ex.pairs.map { it.target }.shuffled() }
    val right = remember(ex) { ex.pairs.map { it.english }.shuffled() }
    val matched = remember(ex) { mutableStateListOf<String>() }
    var pickedLeft by remember(ex) { mutableStateOf<String?>(null) }
    var pickedRight by remember(ex) { mutableStateOf<String?>(null) }
    var mismatch by remember(ex) { mutableStateOf<Pair<String, String>?>(null) }
    var mistakes by remember(ex) { mutableStateOf(0) }
    val haptics = LocalHapticFeedback.current

    // A wrong pair flashes red for a moment, then both let go.
    LaunchedEffect(mismatch) {
        if (mismatch == null) return@LaunchedEffect
        haptics.performHapticFeedback(HapticFeedbackType.Reject)
        delay(650)
        mismatch = null
        pickedLeft = null
        pickedRight = null
    }

    fun tryPair() {
        val t = pickedLeft ?: return
        val e = pickedRight ?: return
        if (ex.pairs.any { it.target == t && it.english == e }) {
            matched.add(t)
            pickedLeft = null
            pickedRight = null
            if (matched.size == ex.pairs.size) onDone(mistakes)
        } else {
            mistakes++
            mismatch = t to e
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            left.forEach { t ->
                val look = when {
                    t in matched -> PairLook.Matched
                    mismatch?.first == t -> PairLook.Mismatch
                    pickedLeft == t -> PairLook.Picked
                    else -> PairLook.Open
                }
                PairTile(t, look, enabled = !answered && mismatch == null, localized = true) {
                    pickedLeft = if (pickedLeft == t) null else t
                    if (pickedLeft != null) onSpeak(t)
                    tryPair()
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            right.forEach { e ->
                val look = when {
                    ex.pairs.any { it.english == e && it.target in matched } -> PairLook.Matched
                    mismatch?.second == e -> PairLook.Mismatch
                    pickedRight == e -> PairLook.Picked
                    else -> PairLook.Open
                }
                PairTile(e, look, enabled = !answered && mismatch == null, localized = false) {
                    pickedRight = if (pickedRight == e) null else e
                    tryPair()
                }
            }
        }
    }
}

@Composable
private fun PairTile(text: String, look: PairLook, enabled: Boolean, localized: Boolean, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val face: Color
    val edge: Color
    val border: Color?
    val ink: Color
    when (look) {
        PairLook.Open -> { face = candy.card; edge = candy.lineEdge; border = candy.line; ink = scheme.onSurface }
        PairLook.Picked -> { face = candy.accentTint; edge = candy.accent; border = candy.accent; ink = scheme.onPrimaryContainer }
        PairLook.Matched -> { face = candy.correctTint; edge = candy.correctTint; border = null; ink = candy.onCorrectTint.copy(alpha = 0.6f) }
        PairLook.Mismatch -> { face = candy.wrongTint; edge = candy.wrong; border = candy.wrong; ink = candy.onWrongTint }
    }
    // A little shake when the pair was wrong.
    val shake = remember { Animatable(0f) }
    LaunchedEffect(look) {
        if (look == PairLook.Mismatch) {
            shake.snapTo(0f)
            shake.animateTo(
                0f,
                keyframes {
                    durationMillis = 360
                    -9f at 50
                    9f at 120
                    -6f at 190
                    6f at 260
                },
            )
        }
    }
    val style = MaterialTheme.typography.titleSmall
    Chunky(
        face = face,
        edge = edge,
        border = border,
        onClick = onClick,
        enabled = enabled && look != PairLook.Matched,
        radius = 14.dp,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).offset(x = shake.value.dp),
    ) {
        Text(
            text,
            style = if (localized) style.copy(localeList = LocalLanguage.current.locale) else style,
            color = ink,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
        )
    }
}
