package com.talegloss.app.ui.learn

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.R
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.Outbox
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.CompleteInDto
import com.talegloss.app.data.api.ExerciseDto
import com.talegloss.app.data.api.LessonDto
import com.talegloss.app.data.api.LessonSummaryDto
import com.talegloss.app.data.notOnThisServer
import com.talegloss.app.ui.LessonRoute
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.Button
import com.talegloss.app.ui.components.CloseHeader
import com.talegloss.app.ui.components.Confetti
import com.talegloss.app.ui.components.Dock
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossChip
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.OverflowMenu
import com.talegloss.app.ui.components.PopIn
import com.talegloss.app.ui.components.SectionHeader
import com.talegloss.app.ui.components.SpeakButton
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.components.rememberArt
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
    /** The learner judged this one, because the server couldn't be asked. */
    val selfMarked: Boolean = false,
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
    /** Where the course goes next, once this lesson counts as done. */
    val nextLesson: LessonSummaryDto? = null,
    val error: String? = null,
    /** An answer the server couldn't be asked about: neither right nor wrong yet. */
    val unchecked: String? = null,
    /** Listening exercises left out because the learner can't listen now; they don't count. */
    val skipped: Int = 0,
    val quiet: Boolean = false,
    /** The phone has no voice for the language, so nothing can be listened to. */
    val noVoice: Boolean = false,
    /** Finished on the phone, still on its way to the server. */
    val notSaved: Boolean = false,
    val saving: Boolean = false,
    val regenerating: Boolean = false,
    /** The server is too old to write a lesson again. */
    val canRegenerate: Boolean = true,
) {
    /** The exercises that count towards the result. */
    val counted: Int get() = total - skipped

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
    fun load() = Unit

    /** Asks the server about the unchecked answer again. */
    fun recheck() = Unit

    /** The learner says whether the unchecked answer was right. */
    fun markMyself(right: Boolean) = Unit

    /** Leaves out this and every later listening exercise of the lesson. */
    fun cantListen() = Unit
    fun regenerate() = Unit
}

@HiltViewModel
class LessonViewModel internal constructor(
    private val route: LessonRoute,
    private val repo: LearningRepository,
    private val outbox: Outbox,
    private val speaker: Speaker,
) : ViewModel(), LessonActions {
    @Inject constructor(savedState: SavedStateHandle, repo: LearningRepository, outbox: Outbox, speaker: Speaker) :
        this(savedState.toRoute<LessonRoute>(), repo, outbox, speaker)

    private val _state = MutableStateFlow(LessonState())
    val state: StateFlow<LessonState> = _state

    init {
        load()
        viewModelScope.launch { speaker.missing.collect { tags -> _state.update { it.copy(noVoice = language in tags) } } }
    }

    override fun load() {
        _state.update { it.copy(loading = true, error = null) }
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

    override fun regenerate() {
        val lesson = _state.value.lesson ?: return
        if (_state.value.regenerating) return
        _state.update { it.copy(regenerating = true, error = null) }
        viewModelScope.launch {
            try {
                val fresh = repo.regenerateLesson(lesson.id)
                _state.update { LessonState(lesson = fresh, loading = false, quiet = it.quiet, noVoice = it.noVoice) }
            } catch (e: UserFacingException) {
                _state.update {
                    if (e.notOnThisServer) it.copy(regenerating = false, canRegenerate = false, error = "Your server needs an update before it can write a lesson again.")
                    else it.copy(regenerating = false, error = e.message)
                }
            }
        }
    }

    private val language get() = _state.value.lesson?.language ?: route.language

    override fun start() = _state.update { it.copy(started = true) }
    override fun speak(text: String, slow: Boolean) = speaker.speak(text, language, slow)

    /** Grades locally; typed answers that don't match are double-checked by the server. */
    override fun submit(answer: String) {
        val ex = _state.value.exercise ?: return
        if (_state.value.feedback != null || _state.value.checking || _state.value.unchecked != null) return
        _state.update { it.copy(chosen = answer) }
        val expected = listOf(ex.answer) + ex.accepted
        when (Answers.check(answer, expected)) {
            Match.Exact -> grade(Feedback(true, note = ex.explanation))
            Match.AccentsOnly -> grade(Feedback(true, answer = ex.answer, accentsOnly = true))
            Match.Wrong -> if (ex.type in setOf("type_translation", "listen_type") && answer.isNotBlank()) {
                ask(ex, answer)
            } else {
                // The reason this very option is wrong, when the lesson has one, before the general rule.
                val why = ex.wrongOptionReasons.firstOrNull { it.option.trim() == answer.trim() }?.reason.orEmpty()
                grade(Feedback(false, answer = ex.answer, note = listOf(why, ex.explanation).filter { it.isNotBlank() }.joinToString(" ")))
            }
        }
    }

    /** Another way to say it may be right too, which only the server can tell. */
    private fun ask(ex: ExerciseDto, answer: String) {
        val s = _state.value
        val lesson = s.lesson ?: return
        _state.update { it.copy(checking = true, unchecked = null, error = null) }
        viewModelScope.launch {
            try {
                val r = repo.checkAnswer(lesson.id, s.index, answer)
                _state.update { it.copy(checking = false) }
                if (r.correct) grade(Feedback(true, note = r.feedback.ifBlank { ex.explanation }))
                else grade(Feedback(false, answer = ex.answer, note = r.feedback.ifBlank { ex.explanation }))
            } catch (e: UserFacingException) {
                _state.update { it.copy(checking = false, unchecked = answer) }
            }
        }
    }

    override fun recheck() {
        val s = _state.value
        val ex = s.exercise ?: return
        ask(ex, s.unchecked ?: return)
    }

    override fun markMyself(right: Boolean) {
        val ex = _state.value.exercise ?: return
        if (_state.value.unchecked == null) return
        _state.update { it.copy(unchecked = null) }
        grade(Feedback(right, answer = ex.answer.takeUnless { right }, note = ex.explanation, selfMarked = true))
    }

    override fun cantListen() {
        if (_state.value.feedback != null) return
        _state.update { it.copy(quiet = true, skipped = it.skipped + 1, unchecked = null) }
        next()
    }

    /** match_pairs reports its own result. */
    override fun gradeMatch(mistakes: Int) = grade(Feedback(mistakes == 0, mistakes = mistakes))

    private fun grade(f: Feedback) {
        val ex = _state.value.exercise ?: return
        _state.update { it.copy(feedback = f, correct = it.correct + if (f.correct) 1 else 0) }
        if (ex.type != "listen_type" && !_state.value.quiet) speak(ex.target.replace("___", ex.answer))
    }

    override fun next() {
        val s = _state.value
        val exercises = s.lesson?.content?.exercises.orEmpty()
        var to = s.index + 1
        var skipped = s.skipped
        while (s.quiet && exercises.getOrNull(to)?.type == "listen_type") {
            to++
            skipped++
        }
        if (to < s.total) {
            _state.update { it.copy(index = to, skipped = skipped, feedback = null, chosen = null, unchecked = null) }
            return
        }
        _state.update { it.copy(finished = true, skipped = skipped, feedback = null, saving = true) }
        finish()
    }

    private fun finish() {
        val s = _state.value
        val lesson = s.lesson ?: return
        viewModelScope.launch {
            // Nothing to count when every exercise was a listening one that had to be left out.
            // Handed over whole even if the screen closes in the same moment.
            val r = if (s.counted > 0) withContext(NonCancellable) { outbox.lesson(lesson.id, CompleteInDto(s.correct, s.counted)) } else null
            _state.update { it.copy(saving = false, xp = r?.xp ?: 0, notSaved = r == null && s.counted > 0) }
            val next = try {
                repo.course(lesson.language).nextLesson
            } catch (e: UserFacingException) {
                null // offline: Back to Learn is still there
            }
            _state.update { it.copy(nextLesson = next?.takeUnless { n -> n.unitIndex == lesson.unitIndex && n.lessonIndex == lesson.lessonIndex }) }
        }
    }
}

@Composable
fun LessonScreen(onClose: () -> Unit, onNext: (String, String, Int, Int) -> Unit, vm: LessonViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    LessonContent(s, vm, onClose) { n -> s.lesson?.let { onNext(it.language, it.level, n.unitIndex, n.lessonIndex) } }
}

/** The lesson for a given state, without a view model (also used by the screenshot tests). */
@Composable
fun LessonContent(s: LessonState, vm: LessonActions, onClose: () -> Unit, onNext: (LessonSummaryDto) -> Unit = {}) {
    var confirmQuit by rememberSaveable { mutableStateOf(false) }
    var confirmNew by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = s.inProgress) { confirmQuit = true }
    val lesson = s.lesson

    Column(Modifier.fillMaxSize().imePadding()) {
        if (!s.finished) {
            CloseHeader({ if (s.inProgress) confirmQuit = true else onClose() }, stringResource(R.string.learn_lesson_close)) {
                if (s.started && s.total > 0) Steps(s.index + if (s.feedback != null) 1 else 0, s.total, Modifier.weight(1f).padding(end = 12.dp))
                else Spacer(Modifier.weight(1f))
                if (lesson != null && s.canRegenerate && !s.regenerating) OverflowMenu(listOf(stringResource(R.string.lesson_regenerate) to { confirmNew = true }))
            }
        }
        if (s.loading || s.regenerating) Preparing()
        ErrorNote(s.error, Modifier.padding(20.dp), onRetry = if (lesson == null) vm::load else null)
        if (lesson != null && !s.regenerating) {
            when {
                s.finished -> Finished(lesson, s, vm, onClose, onNext)
                !s.started -> Intro(lesson, vm)
                else -> s.exercise?.let { ex -> key(s.index) { ExerciseView(ex, s, vm) } }
            }
        }
    }

    if (confirmNew) {
        AlertDialog(
            onDismissRequest = { confirmNew = false },
            title = { Text(stringResource(R.string.lesson_regenerate_title)) },
            text = { Text(stringResource(R.string.lesson_regenerate_body)) },
            confirmButton = { Button(onClick = { confirmNew = false; vm.regenerate() }) { Text(stringResource(R.string.lesson_regenerate_yes)) } },
            dismissButton = { TextButton(onClick = { confirmNew = false }) { Text(stringResource(R.string.lesson_regenerate_no), color = LocalCandy.current.accentText) } },
        )
    }
    if (confirmQuit) {
        AlertDialog(
            onDismissRequest = { confirmQuit = false },
            icon = if (rememberArt("mascot_sad") != null) {
                { Art("mascot_sad", Modifier.size(96.dp)) }
            } else null,
            title = { Text(stringResource(R.string.learn_quit_title)) },
            text = { Text(stringResource(R.string.learn_quit_body)) },
            confirmButton = { Button(onClick = { confirmQuit = false }) { Text(stringResource(R.string.learn_quit_keep_going)) } },
            dismissButton = {
                TextButton(onClick = { confirmQuit = false; onClose() }) { Text(stringResource(R.string.learn_quit_leave), color = LocalCandy.current.onWrongTint) }
            },
        )
    }
}

/** One bar per exercise, filling as they are answered. */
@Composable
private fun Steps(done: Int, total: Int, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val said = stringResource(R.string.learn_steps, done, total)
    Row(modifier.semantics { contentDescription = said }, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(total) { i ->
            val color by animateColorAsState(if (i < done) candy.accent else candy.fill, label = "step")
            Box(Modifier.weight(1f).height(8.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun Preparing() {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Art("mascot_write", Modifier.size(160.dp))
        Text(stringResource(R.string.learn_lesson_preparing), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
        LinearProgressIndicator(Modifier.fillMaxWidth(0.6f))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ColumnScope.Intro(lesson: LessonDto, vm: LessonActions) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.learn_lesson_position, lesson.unitIndex + 1, lesson.lessonIndex + 1),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(lesson.content.title, style = MaterialTheme.typography.headlineLarge, modifier = Modifier.semantics { heading() })
            }
            Art("mascot_read", Modifier.size(112.dp))
        }
        Text(lesson.content.intro, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 14.dp))
        val words = lesson.content.vocabulary
        if (words.isNotEmpty()) {
            SectionHeader(pluralStringResource(R.plurals.learn_new_words, words.size, words.size))
            Text(
                stringResource(R.string.learn_tap_to_hear),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.offset(y = (-6).dp).padding(bottom = 4.dp),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                words.forEach { v -> GlossChip(v.target, v.english, onClick = { vm.speak(v.target) }) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
    val count = lesson.content.exercises.size
    Dock(Modifier.navigationBarsPadding()) {
        Button(onClick = vm::start, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(pluralStringResource(R.plurals.learn_start_count, count, count)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Finished(lesson: LessonDto, s: LessonState, vm: LessonActions, onClose: () -> Unit, onNext: (LessonSummaryDto) -> Unit) {
    val passed = s.counted > 0 && s.correct * 10 >= s.counted * 6
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).statusBarsPadding().padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PopIn(Modifier.padding(top = 24.dp)) { Art(if (passed) "mascot_cheer" else "mascot_think", Modifier.size(200.dp)) }
                Text(
                    stringResource(if (passed) R.string.learn_done_title else R.string.learn_finished_keep_going),
                    style = MaterialTheme.typography.headlineLarge,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(lesson.content.title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
                val right = stringResource(R.string.learn_done_right, s.correct, s.counted)
                Text(
                    if (s.xp > 0) pluralStringResource(R.plurals.learn_done_points, s.xp, right, s.xp) else right,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp),
                )
                if (s.skipped > 0) {
                    Text(
                        pluralStringResource(R.plurals.lesson_skipped, s.skipped, s.skipped),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }
                if (s.notSaved) HelpNote(stringResource(R.string.lesson_not_saved), emptyList(), Modifier.padding(top = 14.dp))
                if (!passed) {
                    Text(
                        stringResource(R.string.learn_finished_pass_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
                if (lesson.content.vocabulary.isNotEmpty()) {
                    Tile(onClick = null, modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp)) {
                        Column(Modifier.padding(18.dp)) {
                            Text(stringResource(R.string.learn_added_to_reviews), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 10.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                lesson.content.vocabulary.forEach { v -> GlossedWord(v.target, v.english) { vm.speak(v.target) } }
                            }
                        }
                    }
                }
            }
            Dock(Modifier.navigationBarsPadding()) {
                val next = s.nextLesson
                if (next != null) {
                    Button(onClick = { onNext(next) }, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) {
                        Text(stringResource(R.string.learn_next_lesson, next.title), textAlign = TextAlign.Center)
                    }
                    TextButton(onClick = onClose, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp)) {
                        Text(stringResource(R.string.learn_back_to_learn), color = LocalCandy.current.accentText)
                    }
                } else {
                    Button(onClick = onClose, modifier = Modifier.fillMaxWidth().heightIn(min = 54.dp)) { Text(stringResource(R.string.learn_continue)) }
                }
            }
        }
        if (passed) Confetti()
    }
}

/** A highlighted word with its meaning under it, on its own rather than in a sentence. */
@Composable
internal fun GlossedWord(term: String, meaning: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val candy = LocalCandy.current
    Column(modifier.clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            term,
            style = TaleType.study.copy(localeList = LocalLanguage.current.locale),
            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(candy.highlight).padding(horizontal = 5.dp, vertical = 1.dp),
        )
        Text(meaning, style = TaleType.gloss, color = candy.accentText, modifier = Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun ColumnScope.ExerciseView(ex: ExerciseDto, s: LessonState, vm: LessonActions) {
    val answered = s.feedback != null
    val expected = listOf(ex.answer) + ex.accepted
    // What has been typed or built so far, checked from the button at the bottom.
    var typed by rememberSaveable { mutableStateOf("") }
    val picked = remember { mutableStateListOf<Int>() }
    var pairsLeft by remember { mutableIntStateOf(ex.pairs.size) }
    fun choiceLook(o: String): ChoiceLook = when {
        !answered -> ChoiceLook.Open
        Answers.check(o, expected) != Match.Wrong -> ChoiceLook.Right
        o == s.chosen -> ChoiceLook.Wrong
        else -> ChoiceLook.Faded
    }
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(ex.instruction, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (ex.type) {
            "choose_translation" -> {
                Prompt(ex.target, onSpeak = { vm.speak(ex.target) })
                Choices(ex.options, ::choiceLook, study = false, vm::submit)
            }
            "fill_gap" -> {
                Gap(ex, s)
                Text(ex.english, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Choices(ex.options, ::choiceLook, study = true, vm::submit)
            }
            "build_sentence" -> BuildSentence(ex, picked, answered)
            "type_translation" -> {
                Text(ex.english, style = MaterialTheme.typography.headlineMedium)
                TypedAnswer(typed, { typed = it }, answered || s.checking || s.unchecked != null) { vm.submit(typed) }
            }
            "listen_type" -> {
                LaunchedEffect(ex) { vm.speak(ex.target) }
                if (s.noVoice) {
                    val context = LocalContext.current
                    HelpNote(stringResource(R.string.voice_missing_exercise, LocalLanguage.current.englishName), listOf(stringResource(R.string.voice_get) to { context.openVoiceSettings() }))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    RoundKey(Icons.AutoMirrored.Outlined.VolumeUp, stringResource(R.string.learn_play), onClick = { vm.speak(ex.target) })
                    FilledTonalButton(onClick = { vm.speak(ex.target, slow = true) }) {
                        Icon(Icons.Outlined.SlowMotionVideo, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(stringResource(R.string.learn_slower), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                TypedAnswer(typed, { typed = it }, answered || s.checking || s.unchecked != null) { vm.submit(typed) }
            }
            "match_pairs" -> MatchPairs(ex, answered, onLeft = { pairsLeft = it }, onDone = vm::gradeMatch, onSpeak = { vm.speak(it) })
            else -> Text(stringResource(R.string.learn_unknown_exercise, ex.type))
        }
    }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(s.feedback) {
        s.feedback?.let { f -> haptics.performHapticFeedback(if (f.correct) HapticFeedbackType.Confirm else HapticFeedbackType.Reject) }
    }
    // Check and Continue share one place, so the thumb never has to move.
    Dock(Modifier.navigationBarsPadding()) {
        val f = s.feedback
        val wide = Modifier.fillMaxWidth().heightIn(min = 54.dp)
        when {
            f != null -> {
                Verdict(f, Modifier.padding(bottom = 14.dp))
                Button(onClick = vm::next, modifier = wide) { Text(stringResource(R.string.learn_continue)) }
            }
            s.unchecked != null -> Unchecked(ex, vm, wide)
            ex.type == "build_sentence" ->
                Button(onClick = { vm.submit(picked.joinToString(" ") { ex.options[it] }) }, enabled = picked.isNotEmpty(), modifier = wide) { Text(stringResource(R.string.learn_check)) }
            ex.type == "type_translation" || ex.type == "listen_type" ->
                Button(onClick = { vm.submit(typed) }, enabled = typed.isNotBlank() && !s.checking, modifier = wide) {
                    if (s.checking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.learn_check))
                }
            ex.type == "match_pairs" -> Text(
                pluralStringResource(R.plurals.learn_pairs_left, pairsLeft, pairsLeft),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 14.dp),
            )
            ex.type !in CHOICES -> Button(onClick = vm::next, modifier = wide) { Text(stringResource(R.string.learn_continue)) }
        }
        if (ex.type == "listen_type" && f == null && s.unchecked == null && !s.checking) {
            TextButton(onClick = vm::cantListen, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 6.dp).heightIn(min = 48.dp)) {
                Text(stringResource(R.string.lesson_cant_listen), color = LocalCandy.current.accentText)
            }
        }
    }
}

/** The server couldn't be asked. The learner can try again or compare it with the answer themselves. */
@Composable
private fun ColumnScope.Unchecked(ex: ExerciseDto, vm: LessonActions, wide: Modifier) {
    Column(Modifier.padding(bottom = 14.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(stringResource(R.string.lesson_unchecked), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.lesson_unchecked_answer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(ex.answer, style = TaleType.study.copy(localeList = LocalLanguage.current.locale), modifier = Modifier.padding(top = 4.dp))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        FilledTonalButton(onClick = { vm.markMyself(true) }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text(stringResource(R.string.lesson_was_right), textAlign = TextAlign.Center) }
        FilledTonalButton(onClick = { vm.markMyself(false) }, modifier = Modifier.weight(1f).heightIn(min = 50.dp)) { Text(stringResource(R.string.lesson_was_wrong), textAlign = TextAlign.Center) }
    }
    Button(onClick = vm::recheck, modifier = Modifier.padding(top = 10.dp).then(wide)) { Text(stringResource(R.string.common_try_again)) }
}

private val CHOICES = setOf("choose_translation", "fill_gap")

/** One line under the exercise: right or not, and why. */
@Composable
private fun Verdict(f: Feedback, modifier: Modifier = Modifier) {
    val candy = LocalCandy.current
    val ink = if (f.correct) candy.onCorrectTint else candy.onWrongTint
    val message = when {
        f.mistakes != null -> if (f.mistakes == 0) stringResource(R.string.learn_match_all) else pluralStringResource(R.plurals.learn_match_mistakes, f.mistakes, f.mistakes)
        f.accentsOnly && f.answer != null -> stringResource(R.string.learn_feedback_accents, f.answer)
        !f.correct && f.answer != null -> listOf(stringResource(R.string.learn_feedback_answer, f.answer.trim().let { if (it.lastOrNull()?.isLetterOrDigit() == true) "$it." else it }), f.note.trim()).filter { it.isNotBlank() }.joinToString(" ")
        else -> f.note
    }
    val verdict = stringResource(if (f.correct) R.string.learn_verdict_right else R.string.learn_verdict_wrong)
    Row(modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Icon(
            if (f.correct) Icons.Filled.Check else Icons.Filled.Close,
            contentDescription = null,
            tint = ink,
            modifier = Modifier.padding(end = 10.dp).size(24.dp),
        )
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = ink, fontWeight = FontWeight.Black)) { append(verdict) }
                if (message.isNotBlank()) append(" $message")
            },
            style = MaterialTheme.typography.bodyLarge,
            // A very long explanation scrolls instead of pushing the exercise away.
            modifier = Modifier.weight(1f).heightIn(max = 168.dp).verticalScroll(rememberScrollState()),
        )
    }
}

@Composable
private fun Prompt(text: String, onSpeak: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = TaleType.studyLarge.copy(localeList = LocalLanguage.current.locale), modifier = Modifier.weight(1f))
        SpeakButton(onSpeak)
    }
}

/** The sentence with a hole in it; answered, the right word sits in the hole and a wrong try is struck out. */
@Composable
private fun Gap(ex: ExerciseDto, s: LessonState) {
    val candy = LocalCandy.current
    val style = TaleType.studyLarge.copy(localeList = LocalLanguage.current.locale)
    val hole = Regex("_{2,}").find(ex.target)
    val f = s.feedback
    if (f == null || hole == null) {
        Text(if (hole != null) ex.target.replaceRange(hole.range, "_____") else ex.target, style = style)
        return
    }
    val wrong = s.chosen?.takeIf { !f.correct && it != ex.answer }
    val before = ex.target.substring(0, hole.range.first)
    val text = buildAnnotatedString {
        append(before)
        if (wrong != null) {
            withStyle(SpanStyle(color = candy.onWrongTint, textDecoration = TextDecoration.LineThrough)) { append(wrong) }
            append(' ')
        }
        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurface)) { append(ex.answer) }
        append(ex.target.substring(hole.range.last + 1))
    }
    val at = before.length + (wrong?.let { it.length + 1 } ?: 0)
    val meaning = s.lesson?.content?.vocabulary?.firstOrNull { v ->
        v.target.equals(ex.answer, ignoreCase = true) || v.target.substringAfter(' ').equals(ex.answer, ignoreCase = true)
    }?.english.orEmpty()
    GlossText(text, listOf(GlossMark(at until at + ex.answer.length, meaning, wash = candy.correctTint, ink = candy.onCorrectTint)), style = style)
}

/** How a multiple choice option looks: open to tap, or after answering. */
private enum class ChoiceLook { Open, Right, Wrong, Faded }

@Composable
private fun Choices(options: List<String>, look: (String) -> ChoiceLook, study: Boolean, onPick: (String) -> Unit) {
    Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { o -> Choice(o, look(o), study) { onPick(o) } }
    }
}

@Composable
private fun Choice(text: String, look: ChoiceLook, study: Boolean, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val scheme = MaterialTheme.colorScheme
    val ink = when (look) {
        ChoiceLook.Open -> scheme.onSurface
        ChoiceLook.Right -> candy.onCorrectTint
        ChoiceLook.Wrong -> candy.onWrongTint
        ChoiceLook.Faded -> scheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        enabled = look == ChoiceLook.Open,
        shape = RoundedCornerShape(18.dp),
        color = when (look) { ChoiceLook.Right -> candy.correctTint; ChoiceLook.Wrong -> candy.wrongTint; else -> candy.card },
        contentColor = ink,
        border = when (look) {
            ChoiceLook.Right -> BorderStroke(2.dp, candy.correct)
            ChoiceLook.Wrong -> BorderStroke(2.dp, candy.wrong)
            else -> null
        },
        modifier = Modifier.fillMaxWidth().semantics { role = Role.Button },
    ) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            val style = if (study) TaleType.study.copy(localeList = LocalLanguage.current.locale) else MaterialTheme.typography.titleSmall.copy(fontSize = 16.sp, lineHeight = 22.sp)
            Text(text, style = style, modifier = Modifier.weight(1f))
            when (look) {
                ChoiceLook.Right -> Icon(Icons.Filled.Check, contentDescription = stringResource(R.string.learn_choice_right))
                ChoiceLook.Wrong -> Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.learn_choice_wrong))
                else -> Unit
            }
        }
    }
}

@Composable
private fun TypedAnswer(text: String, onText: (String) -> Unit, disabled: Boolean, onDone: () -> Unit) {
    OutlinedTextField(
        value = text,
        onValueChange = onText,
        enabled = !disabled,
        placeholder = { Text(stringResource(R.string.learn_type_answer)) },
        shape = RoundedCornerShape(18.dp),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (text.isNotBlank()) onDone() }),
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        textStyle = TaleType.study.copy(localeList = LocalLanguage.current.locale),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BuildSentence(ex: ExerciseDto, picked: SnapshotStateList<Int>, answered: Boolean) {
    val style = TaleType.study.copy(localeList = LocalLanguage.current.locale)
    Text(ex.english, style = MaterialTheme.typography.headlineMedium)
    // The answer so far; tap a word to send it back.
    Column(Modifier.fillMaxWidth().heightIn(min = 76.dp), verticalArrangement = Arrangement.SpaceBetween) {
        FlowRow(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            picked.forEach { i -> WordTile(ex.options[i], onClick = { picked.remove(i) }, enabled = !answered, style = style) }
        }
        HorizontalDivider(thickness = 2.dp, color = LocalCandy.current.lineEdge)
    }
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ex.options.forEachIndexed { i, tile ->
            // A used word leaves its place behind, so the others stay put.
            WordTile(tile, onClick = { picked.add(i) }, enabled = !answered, ghost = i in picked, style = style)
        }
    }
}

/** How a tile in a matching exercise looks. */
private enum class PairLook { Open, Picked, Matched, Mismatch }

@Composable
private fun MatchPairs(ex: ExerciseDto, answered: Boolean, onLeft: (Int) -> Unit, onDone: (Int) -> Unit, onSpeak: (String) -> Unit) {
    val left = remember(ex) { ex.pairs.map { it.target }.shuffled() }
    val right = remember(ex) { ex.pairs.map { it.english }.shuffled() }
    val matched = remember(ex) { mutableStateListOf<String>() }
    var pickedLeft by remember(ex) { mutableStateOf<String?>(null) }
    var pickedRight by remember(ex) { mutableStateOf<String?>(null) }
    var mismatch by remember(ex) { mutableStateOf<Pair<String, String>?>(null) }
    var mistakes by remember(ex) { mutableIntStateOf(0) }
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
            onLeft(ex.pairs.size - matched.size)
            if (matched.size == ex.pairs.size) onDone(mistakes)
        } else {
            mistakes++
            mismatch = t to e
        }
    }

    // Rows, so a long meaning makes both tiles beside each other the same height.
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        left.zip(right).forEach { (t, e) ->
            Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                val leftLook = when {
                    t in matched -> PairLook.Matched
                    mismatch?.first == t -> PairLook.Mismatch
                    pickedLeft == t -> PairLook.Picked
                    else -> PairLook.Open
                }
                PairTile(t, leftLook, enabled = !answered && mismatch == null, study = true, cell) {
                    pickedLeft = if (pickedLeft == t) null else t
                    if (pickedLeft != null) onSpeak(t)
                    tryPair()
                }
                val rightLook = when {
                    ex.pairs.any { it.english == e && it.target in matched } -> PairLook.Matched
                    mismatch?.second == e -> PairLook.Mismatch
                    pickedRight == e -> PairLook.Picked
                    else -> PairLook.Open
                }
                PairTile(e, rightLook, enabled = !answered && mismatch == null, study = false, cell) {
                    pickedRight = if (pickedRight == e) null else e
                    tryPair()
                }
            }
        }
    }
}

@Composable
private fun PairTile(text: String, look: PairLook, enabled: Boolean, study: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val candy = LocalCandy.current
    val (face, line, ink) = when (look) {
        PairLook.Open -> Triple(candy.card, null, MaterialTheme.colorScheme.onSurface)
        PairLook.Picked -> Triple(candy.accentTint, candy.accent, MaterialTheme.colorScheme.onSurface)
        PairLook.Matched -> Triple(candy.correctTint, candy.correct, candy.onCorrectTint)
        PairLook.Mismatch -> Triple(candy.wrongTint, candy.wrong, candy.onWrongTint)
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
    Surface(
        onClick = onClick,
        enabled = enabled && look != PairLook.Matched,
        shape = RoundedCornerShape(18.dp),
        color = face,
        contentColor = ink,
        border = line?.let { BorderStroke(2.dp, it) },
        modifier = modifier.offset(x = shake.value.dp).semantics {
            role = Role.Button
            selected = look == PairLook.Picked
        },
    ) {
        Box(Modifier.fillMaxWidth().heightIn(min = 62.dp).padding(horizontal = 16.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
            Text(text, style = if (study) TaleType.study.copy(localeList = LocalLanguage.current.locale) else MaterialTheme.typography.titleSmall)
        }
    }
}
