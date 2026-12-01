package com.talegloss.app.ui.learn

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeFloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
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
    private val _state = MutableStateFlow(PracticeState(route.text, route.language))
    val state: StateFlow<PracticeState> = _state

    fun listen(slow: Boolean = false) = speaker.speak(route.text, route.language, slow)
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
                var a = repo.assess(recorder.file, route.text, route.language)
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

    override fun onCleared() {
        recorder.discard()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PracticeScreen(onBack: () -> Unit, vm: PracticeViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) vm.startRecording()
    }
    fun record() {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) vm.startRecording()
        else permission.launch(Manifest.permission.RECORD_AUDIO)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Say it", style = MaterialTheme.typography.titleLarge)
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            val result = s.result
            if (result == null) {
                Text(s.text, style = MaterialTheme.typography.headlineMedium)
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    result.words.forEach { w ->
                        val score = w.score
                        val colour = when {
                            score == null -> MaterialTheme.colorScheme.onSurface
                            score >= 0.85 -> Color(0xFF2E7D5B)
                            score >= 0.6 -> Color(0xFFB7791F)
                            else -> MaterialTheme.colorScheme.error
                        }
                        Text(w.word, style = MaterialTheme.typography.headlineMedium, color = colour)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.listen() }) { Text("Listen") }
                OutlinedButton(onClick = { vm.listen(slow = true) }) { Text("Slowly") }
                if (s.stage == PracticeStage.Done) OutlinedButton(onClick = vm::playMine) { Text("My recording") }
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (s.stage == PracticeStage.Assessing) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Text(s.status.ifBlank { "Listening…" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            result?.let { r ->
                Text("${(r.score * 100).toInt()}% of sounds matched", style = MaterialTheme.typography.titleLarge)
                r.coaching?.let { c ->
                    Text(c.summary, style = MaterialTheme.typography.bodyLarge)
                    c.tips.forEach { tip ->
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(tip.word, style = MaterialTheme.typography.titleMedium)
                                Text(tip.issue, style = MaterialTheme.typography.bodyMedium)
                                Text(tip.howToFix, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    if (c.uncertainNote.isNotBlank()) Text(c.uncertainNote, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (r.transcript.isNotBlank()) {
                    Text("Heard: “${r.transcript}”", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            when (s.stage) {
                PracticeStage.Recording -> {
                    LargeFloatingActionButton(onClick = vm::stopAndAssess, containerColor = MaterialTheme.colorScheme.error) {
                        Icon(Icons.Filled.Stop, "Stop")
                    }
                    Text("Recording… tap to stop", modifier = Modifier.padding(top = 8.dp))
                }
                PracticeStage.Assessing -> Unit
                else -> {
                    LargeFloatingActionButton(onClick = ::record) { Icon(Icons.Filled.Mic, "Record") }
                    Text(if (s.stage == PracticeStage.Done) "Try again" else "Tap and read the sentence aloud", modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
