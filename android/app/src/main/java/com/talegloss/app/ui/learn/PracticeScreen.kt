package com.talegloss.app.ui.learn

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import com.talegloss.app.ui.components.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import androidx.compose.ui.res.stringResource
import com.talegloss.app.R
import com.talegloss.app.audio.Recorder
import com.talegloss.app.audio.Speaker
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.api.AssessmentResultDto
import com.talegloss.app.ui.PracticeRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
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
)

@HiltViewModel
class PracticeViewModel @Inject constructor(
    savedState: SavedStateHandle,
    private val repo: LearningRepository,
    private val recorder: Recorder,
    private val speaker: Speaker,
) : ViewModel() {
    private val route = savedState.toRoute<PracticeRoute>()
    // Bound once so the text shown, spoken, and sent to /api/speech/assess (max 500 chars) are identical.
    private val targetText = route.text.trim().take(LearningRepository.MAX_SPEECH_ASSESS_CHARS)
    private val _state = MutableStateFlow(PracticeState(targetText, route.language))
    val state: StateFlow<PracticeState> = _state

    fun listen(slow: Boolean = false) = speaker.speak(targetText, route.language, slow)
    fun playMine() = recorder.play()

    fun startRecording() {
        try {
            recorder.start()
            _state.update { it.copy(stage = PracticeStage.Recording, error = null, result = null) }
        } catch (e: Exception) {
            _state.update { it.copy(error = "Couldn't start the microphone.") }
        }
    }

    fun stopAndAssess() {
        val ms = recorder.stop()
        if (ms < 500) {
            _state.update { it.copy(stage = PracticeStage.Ready, error = "That was too short. Hold on a little longer.") }
            return
        }
        _state.update { it.copy(stage = PracticeStage.Assessing, status = "Uploading…") }
        viewModelScope.launch {
            try {
                var a = repo.assess(recorder.file, targetText, route.language)
                var waited = 0
                while (a.status == "queued" || a.status == "running") {
                    _state.update { it.copy(status = a.message) }
                    delay(1500)
                    waited += 1500
                    if (waited > 120_000) throw UserFacingException("Your PC's speech assessor didn't answer. Is the GPU worker running?")
                    a = repo.assessment(a.jobId)
                }
                if (a.status != "succeeded" || a.result == null) throw UserFacingException(a.message.ifBlank { "The assessment failed." })
                _state.update { it.copy(stage = PracticeStage.Done, result = a.result) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(stage = PracticeStage.Ready, error = e.message) }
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
    }
    fun record() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize()) {
        val look = com.talegloss.app.ui.theme.LocalLanguage.current
        val dark = com.talegloss.app.ui.theme.LocalDark.current
        val sayStyle = com.talegloss.app.ui.theme.TaleType.studyLarge.copy(localeList = look.locale)
        val candy = com.talegloss.app.ui.theme.LocalCandy.current
        com.talegloss.app.ui.components.BackHeader(stringResource(R.string.learn_practice_title), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                stringResource(R.string.learn_practice_intro),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val result = s.result
            if (result == null) {
                Text(s.text, style = sayStyle)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.words.forEach { w ->
                        val score = w.score
                        val colour = when {
                            score == null -> MaterialTheme.colorScheme.onSurface
                            score >= 0.85 -> if (dark) com.talegloss.app.ui.theme.WordState.KnownDark else com.talegloss.app.ui.theme.WordState.KnownLight
                            score >= 0.6 -> if (dark) com.talegloss.app.ui.theme.WordState.LearningDark else com.talegloss.app.ui.theme.WordState.LearningLight
                            else -> MaterialTheme.colorScheme.error
                        }
                        Text(w.word, style = sayStyle, color = colour)
                    }
                }
                // Colour alone shouldn't carry the result: name the words that need work.
                val weak = result.words.filter { (it.score ?: 1.0) < 0.6 }.map { it.word }
                val close = result.words.filter { (it.score ?: 1.0) in 0.6..0.849 }.map { it.word }
                Text(
                    when {
                        weak.isEmpty() && close.isEmpty() -> stringResource(R.string.learn_practice_all_right)
                        weak.isEmpty() -> stringResource(R.string.learn_practice_close_only, close.joinToString(", "))
                        close.isEmpty() -> stringResource(R.string.learn_practice_needs_work, weak.joinToString(", "))
                        else -> stringResource(R.string.learn_practice_needs_work_and_close, weak.joinToString(", "), close.joinToString(", "))
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(R.string.learn_practice_legend),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.talegloss.app.ui.components.FilledTonalButton(onClick = { vm.listen() }) { Text(stringResource(R.string.learn_practice_listen)) }
                OutlinedButton(onClick = { vm.listen(slow = true) }) { Text(stringResource(R.string.learn_practice_listen_slowly)) }
            }
            if (s.stage == PracticeStage.Done) {
                OutlinedButton(onClick = vm::playMine) { Text(stringResource(R.string.learn_practice_play_mine)) }
            }
            com.talegloss.app.ui.components.ErrorNote(s.error)
            if (s.stage == PracticeStage.Assessing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(s.status.ifBlank { stringResource(R.string.learn_practice_listening) }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            result?.let { r ->
                Text(stringResource(R.string.learn_practice_score, (r.score * 100).toInt()), style = MaterialTheme.typography.headlineSmall)
                r.coaching?.let { c ->
                    Text(c.summary, style = MaterialTheme.typography.bodyLarge)
                    c.tips.forEach { tip ->
                        com.talegloss.app.ui.components.Tile(onClick = null, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tip.word, style = com.talegloss.app.ui.theme.TaleType.study.copy(localeList = look.locale))
                                Text(tip.issue, style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(R.string.learn_practice_try_this, tip.howToFix), style = MaterialTheme.typography.bodyMedium, color = candy.accentText)
                            }
                        }
                    }
                    if (c.uncertainNote.isNotBlank()) Text(c.uncertainNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (r.transcript.isNotBlank()) {
                    Text(stringResource(R.string.learn_practice_heard, r.transcript), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when (s.stage) {
                PracticeStage.Recording -> {
                    RoundKey(
                        Icons.Filled.Stop,
                        stringResource(R.string.learn_practice_stop),
                        onClick = vm::stopAndAssess,
                        face = candy.wrong,
                        edge = candy.wrongEdge,
                        tint = onCandy(),
                    )
                    Text(stringResource(R.string.learn_practice_recording), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 10.dp))
                }
                PracticeStage.Assessing -> Unit
                else -> {
                    RoundKey(Icons.Filled.Mic, stringResource(R.string.learn_practice_record), onClick = ::record)
                    Text(
                        stringResource(if (s.stage == PracticeStage.Done) R.string.learn_practice_record_again else R.string.learn_practice_tap_to_record),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
    }
}
