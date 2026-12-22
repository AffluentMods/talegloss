package com.talegloss.app.ui.learn

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.VolumeUp
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.SlowMotionVideo
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.R
import com.talegloss.app.audio.Recorder
import com.talegloss.app.audio.Speaker
import com.talegloss.app.audio.VoiceFocus
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.AssessmentResultDto
import com.talegloss.app.data.api.WordScoreDto
import com.talegloss.app.data.httpCode
import com.talegloss.app.ui.PracticeRoute
import com.talegloss.app.ui.components.Art
import com.talegloss.app.ui.components.BackHeader
import com.talegloss.app.ui.components.ErrorNote
import com.talegloss.app.ui.components.FilledTonalButton
import com.talegloss.app.ui.components.GlossMark
import com.talegloss.app.ui.components.GlossText
import com.talegloss.app.ui.components.Tile
import com.talegloss.app.ui.theme.LocalCandy
import com.talegloss.app.ui.theme.LocalLanguage
import com.talegloss.app.ui.theme.TaleType
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.IOException
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class PracticeStage { Ready, Recording, Assessing, Done }

data class PracticeState(
    val text: String,
    val language: String,
    val stage: PracticeStage = PracticeStage.Ready,
    val status: String = "",
    val result: AssessmentResultDto? = null,
    val error: String? = null,
    /** The recording is still here and can be sent again. */
    val canResend: Boolean = false,
    val micDenied: Boolean = false,
    /** Android won't ask for the microphone again; only its settings can allow it. */
    val micInSettings: Boolean = false,
)

@HiltViewModel
class PracticeViewModel internal constructor(
    private val route: PracticeRoute,
    private val repo: LearningRepository,
    private val recorder: Recorder,
    private val speaker: Speaker,
    private val focus: VoiceFocus,
) : ViewModel() {
    @Inject constructor(savedState: SavedStateHandle, repo: LearningRepository, recorder: Recorder, speaker: Speaker, focus: VoiceFocus) :
        this(savedState.toRoute<PracticeRoute>(), repo, recorder, speaker, focus)

    // Bound once so the text shown, spoken, and sent to /api/speech/assess (max 500 chars) are identical.
    private val targetText = route.text.trim().take(LearningRepository.MAX_SPEECH_ASSESS_CHARS)
    private val _state = MutableStateFlow(PracticeState(targetText, route.language))
    val state: StateFlow<PracticeState> = _state

    init {
        // A story playing in the background would end up in the recording.
        focus.take(::cancelRecording)
    }

    fun listen(slow: Boolean = false) = speaker.speak(targetText, route.language, slow)

    fun playMine() {
        try {
            recorder.play()
        } catch (e: Exception) {
            _state.update { it.copy(error = "Couldn't play the recording.") }
        }
    }

    fun micDenied(forGood: Boolean) = _state.update { it.copy(micDenied = true, micInSettings = forGood) }

    fun startRecording() {
        speaker.stop()
        focus.take(::cancelRecording)
        try {
            recorder.start(onFull = ::stopAndAssess)
            _state.update { it.copy(stage = PracticeStage.Recording, error = null, result = null, canResend = false, micDenied = false) }
        } catch (e: Exception) {
            _state.update { it.copy(error = "Couldn't start the microphone. Another app may be using it.") }
        }
    }

    fun stopAndAssess() {
        if (_state.value.stage != PracticeStage.Recording) return
        val ms = recorder.stop()
        if (ms < 500) {
            _state.update { it.copy(stage = PracticeStage.Ready, error = "That was too short. Hold on a little longer.") }
            return
        }
        assess()
    }

    /** Sends the recording, the first time or again after a failure. */
    fun assess() {
        if (_state.value.stage == PracticeStage.Assessing) return
        _state.update { it.copy(stage = PracticeStage.Assessing, status = "Uploading…", error = null, canResend = false) }
        viewModelScope.launch {
            try {
                var a = repo.assess(recorder.file, targetText, route.language)
                var waited = 0
                var lost = 0
                while (a.status == "queued" || a.status == "running") {
                    _state.update { it.copy(status = a.message) }
                    delay(1500)
                    waited += 1500
                    if (waited > 120_000) throw UserFacingException("Your PC didn't answer. Check that it is on, then try again.")
                    a = try {
                        repo.assessment(a.jobId).also { lost = 0 }
                    } catch (e: UserFacingException) {
                        // A moment without a connection doesn't lose the recording.
                        if (e.httpCode != null || ++lost > 3) throw e
                        a
                    }
                }
                val result = a.result
                if (a.status != "succeeded" || result == null) throw UserFacingException(a.message.ifBlank { "The assessment failed." })
                _state.update { it.copy(stage = PracticeStage.Done, result = result) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(stage = PracticeStage.Ready, error = e.message, canResend = true) }
            } catch (e: IOException) {
                _state.update { it.copy(stage = PracticeStage.Ready, error = "The recording is gone. Record it again.") }
            }
        }
    }

    fun cancelRecording() {
        if (_state.value.stage == PracticeStage.Recording) {
            recorder.discard()
            _state.update { it.copy(stage = PracticeStage.Ready) }
        } else {
            recorder.stopPlayback()
        }
    }

    override fun onCleared() {
        recorder.discard()
        focus.release()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PracticeScreen(onBack: () -> Unit, vm: PracticeViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_STOP) vm.cancelRecording()
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording()
        else vm.micDenied(forGood = context.activity()?.let { !ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.RECORD_AUDIO) } == true)
    }
    fun record() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize()) {
        val look = LocalLanguage.current
        val candy = LocalCandy.current
        val soft = MaterialTheme.colorScheme.onSurfaceVariant
        val sayStyle = TaleType.studyLarge.copy(localeList = look.locale)
        BackHeader(stringResource(R.string.practice_title), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val result = s.result
            if (result == null) {
                Text(stringResource(R.string.practice_intro), style = MaterialTheme.typography.bodyMedium, color = soft)
                Text(s.text, style = sayStyle, modifier = Modifier.padding(top = 12.dp))
            } else {
                val weak = result.words.filter { (it.score ?: 1.0) < 0.6 }.map { it.word }
                val close = result.words.filter { (it.score ?: 1.0) in 0.6..0.849 }.map { it.word }
                val tips = result.coaching?.tips.orEmpty().associateBy { Answers.normalize(it.word) }
                // The sentence marked up like a page: words to work on are highlighted, the coach's fix under them.
                val marked = markWords(result.words) { w ->
                    when {
                        (w.score ?: 1.0) < 0.6 -> GlossMark(IntRange.EMPTY, tips[Answers.normalize(w.word)]?.issue?.takeIf { it.length <= 24 }.orEmpty(), wash = candy.wrongTint, ink = candy.onWrongTint)
                        (w.score ?: 1.0) < 0.85 -> GlossMark(IntRange.EMPTY, "")
                        else -> null
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val good = result.score >= 0.85
                    Art(if (good) "mascot_cheer" else "mascot_listen", Modifier.size(84.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.practice_score, (result.score * 100).roundToInt()), style = MaterialTheme.typography.headlineSmall)
                        result.coaching?.summary?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = soft) }
                    }
                }
                GlossText(AnnotatedString(marked.first), marked.second, style = sayStyle)
                // Colour alone shouldn't carry the result: name the words that need work.
                Text(
                    when {
                        weak.isEmpty() && close.isEmpty() -> stringResource(R.string.learn_practice_all_right)
                        weak.isEmpty() -> stringResource(R.string.learn_practice_close_only, close.joinToString(", "))
                        close.isEmpty() -> stringResource(R.string.learn_practice_needs_work, weak.joinToString(", "))
                        else -> stringResource(R.string.learn_practice_needs_work_and_close, weak.joinToString(", "), close.joinToString(", "))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                FilledTonalButton(onClick = { vm.listen() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.AutoMirrored.Outlined.VolumeUp, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.common_listen), modifier = Modifier.padding(start = 8.dp))
                }
                FilledTonalButton(onClick = { vm.listen(slow = true) }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Outlined.SlowMotionVideo, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.practice_slowly), modifier = Modifier.padding(start = 8.dp))
                }
            }
            if (s.stage == PracticeStage.Done) {
                FilledTonalButton(onClick = vm::playMine, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Outlined.Person, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(stringResource(R.string.learn_practice_play_mine), modifier = Modifier.padding(start = 8.dp))
                }
            }
            ErrorNote(s.error, onRetry = if (s.canResend) vm::assess else null)
            if (s.micDenied) {
                HelpNote(
                    stringResource(R.string.practice_mic_denied),
                    listOf(
                        if (s.micInSettings) stringResource(R.string.talk_open_settings) to { context.openAppSettings() }
                        else stringResource(R.string.talk_mic_allow) to ::record,
                    ),
                )
            }
            result?.let { r ->
                if (r.coaching == null) Text(stringResource(R.string.practice_no_coaching), style = MaterialTheme.typography.bodyMedium, color = soft)
                r.coaching?.tips?.forEach { tip ->
                    Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(tip.word, style = TaleType.study.copy(localeList = look.locale))
                            Text(tip.issue, style = MaterialTheme.typography.bodyMedium, color = soft)
                            Text(tip.howToFix, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                r.coaching?.uncertainNote?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = soft) }
                if (r.transcript.isNotBlank()) Text(stringResource(R.string.learn_practice_heard, r.transcript), style = MaterialTheme.typography.bodyMedium, color = soft)
            }
            Spacer(Modifier.height(8.dp))
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val label = when (s.stage) {
                PracticeStage.Recording -> {
                    RoundKey(Icons.Filled.Stop, stringResource(R.string.learn_practice_stop), onClick = vm::stopAndAssess, face = candy.wrong, edge = candy.wrongEdge, tint = onCandy())
                    stringResource(R.string.learn_practice_recording)
                }
                PracticeStage.Assessing -> {
                    CircularProgressIndicator(Modifier.padding(26.dp).size(42.dp))
                    s.status.ifBlank { stringResource(R.string.learn_practice_listening) }
                }
                else -> {
                    RoundKey(Icons.Outlined.Mic, stringResource(R.string.learn_practice_record), onClick = ::record)
                    stringResource(if (s.stage == PracticeStage.Done) R.string.learn_practice_record_again else R.string.practice_tap)
                }
            }
            Text(label, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
        }
    }
}

/** The assessed words joined back into a line of text, with a mark placed on each one [mark] picks. */
internal fun markWords(words: List<WordScoreDto>, mark: (WordScoreDto) -> GlossMark?): Pair<String, List<GlossMark>> {
    val text = StringBuilder()
    val marks = mutableListOf<GlossMark>()
    words.forEach { w ->
        if (text.isNotEmpty()) text.append(' ')
        val from = text.length
        text.append(w.word)
        if (w.word.isNotEmpty()) mark(w)?.let { marks += it.copy(range = from until text.length) }
    }
    return text.toString() to marks
}
