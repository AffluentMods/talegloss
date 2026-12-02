package com.talegloss.app.ui.learn

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.LiveVoice
import com.talegloss.app.audio.SentenceBuffer
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.VoiceEvent
import com.talegloss.app.data.VoiceTurns
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.LiveTalkRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TalkPhase { Starting, Ready, Listening, Thinking, Speaking }

data class TalkTurn(
    val you: String,
    val tutor: String = "",
    val corrections: List<CorrectionDto> = emptyList(),
    val vocabulary: List<VocabItemDto> = emptyList(),
    val cardsAdded: List<String> = emptyList(),
)

data class TalkState(
    val phase: TalkPhase = TalkPhase.Starting,
    val conversationId: String? = null,
    val language: String = "es-MX",
    val scenario: String = "free",
    val turns: List<TalkTurn> = emptyList(),
    /** Turns happen by themselves: after the tutor speaks, the mic opens again. */
    val handsFree: Boolean = true,
    val captions: Boolean = true,
    val slow: Boolean = false,
    /** Typing a line instead of saying it (noisy places); the reply is still spoken. */
    val typing: Boolean = false,
    val notice: String? = null,
    val error: String? = null,
)

@HiltViewModel
class LiveTalkViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: LearningRepository,
    private val voiceTurns: VoiceTurns,
) : ViewModel(), LiveVoice.Listener {
    private val route = savedState.toRoute<LiveTalkRoute>()
    private val _state = MutableStateFlow(TalkState(scenario = route.scenario))
    val state: StateFlow<TalkState> = _state.asStateFlow()

    var voice: LiveVoice? = null
        private set

    private var turnJob: Job? = null
    private var replyEnded = false
    private var muted = false
    private var emptyHeard = 0

    init {
        viewModelScope.launch {
            try {
                val id = if (route.id == "new") repo.newConversation(route.scenario, route.correctionMode).id else route.id
                val c = repo.conversation(id)
                // Show the last exchange of an earlier conversation, so a resumed talk has context.
                val earlier = c.messages.chunked(2).filter { it.size == 2 && it[0].role == "user" }.takeLast(1)
                    .map { (u, a) -> TalkTurn(u.content, a.content, a.corrections, a.newVocabulary) }
                _state.update { it.copy(conversationId = id, language = c.language, scenario = c.scenario, turns = earlier) }
                voice = LiveVoice(context, c.language).also { it.listener = this@LiveTalkViewModel }
                _state.update { it.copy(phase = TalkPhase.Ready) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, phase = TalkPhase.Ready) }
            }
        }
    }

    /** The big button: talk, send now, or interrupt, depending on what is happening. */
    fun tap() {
        val v = voice ?: return
        when (_state.value.phase) {
            TalkPhase.Ready -> listen()
            TalkPhase.Listening -> v.stopListening()
            TalkPhase.Speaking -> {
                muted = true // the rest of this reply is still saved, just not spoken
                v.stopSpeaking()
                listen()
            }
            TalkPhase.Thinking, TalkPhase.Starting -> Unit
        }
    }

    private fun listen() {
        val v = voice ?: return
        if (!v.canListen) {
            _state.update { it.copy(error = "This phone has no speech recognition. Install or update the Google app, then try again.") }
            return
        }
        _state.update { it.copy(phase = TalkPhase.Listening, notice = null, error = null) }
        v.listen()
    }

    override fun onHeard(text: String) {
        if (_state.value.phase != TalkPhase.Listening) return
        if (text.isBlank()) {
            emptyHeard++
            // Keep listening through one silence in hands-free mode, then wait for a tap.
            if (_state.value.handsFree && emptyHeard < 2) {
                listen()
            } else {
                _state.update { it.copy(phase = TalkPhase.Ready, notice = "Didn't catch that. Tap and speak when you're ready.") }
            }
            return
        }
        emptyHeard = 0
        send(text)
    }

    private fun send(text: String) {
        val id = _state.value.conversationId ?: return
        val v = voice ?: return
        val previous = turnJob
        replyEnded = false
        muted = false
        val sentences = SentenceBuffer()
        _state.update { it.copy(phase = TalkPhase.Thinking, turns = it.turns + TalkTurn(text), notice = null) }
        turnJob = viewModelScope.launch {
            previous?.join() // the server needs the previous turn stored before this one
            try {
                voiceTurns.turn(id, text).collect { e ->
                    when (e) {
                        is VoiceEvent.Delta -> {
                            updateLast { it.copy(tutor = it.tutor + e.text) }
                            sentences.add(e.text).forEach { speak(v, it) }
                        }
                        is VoiceEvent.Reply -> {
                            updateLast { it.copy(tutor = e.text) }
                            sentences.flush().takeIf { it.isNotEmpty() }?.let { speak(v, it) }
                            replyEnded = true
                            if (!v.speaking.value) onSpokenAll()
                        }
                        is VoiceEvent.Feedback -> updateLast { it.copy(corrections = e.corrections, vocabulary = e.vocabulary, cardsAdded = e.cardsAdded) }
                        is VoiceEvent.Done -> Unit
                    }
                }
            } catch (e: UserFacingException) {
                replyEnded = true
                _state.update { it.copy(phase = TalkPhase.Ready, error = e.message) }
            }
        }
    }

    private fun speak(v: LiveVoice, sentence: String) {
        if (muted) return
        v.say(sentence)
        if (_state.value.phase == TalkPhase.Thinking) _state.update { it.copy(phase = TalkPhase.Speaking) }
    }

    override fun onSpokenAll() {
        // Speech can catch up with the stream between sentences; only a finished reply ends the turn.
        if (!replyEnded) return
        val phase = _state.value.phase
        if (phase != TalkPhase.Speaking && phase != TalkPhase.Thinking) return
        // While typing lines, the mic stays closed.
        if (_state.value.handsFree && !_state.value.typing) listen() else _state.update { it.copy(phase = TalkPhase.Ready) }
    }

    private fun updateLast(f: (TalkTurn) -> TalkTurn) =
        _state.update { s -> if (s.turns.isEmpty()) s else s.copy(turns = s.turns.dropLast(1) + f(s.turns.last())) }

    fun setTyping(on: Boolean) {
        if (on) pause()
        _state.update { it.copy(typing = on) }
    }

    /** Sends a typed line as if it had been said. */
    fun sendTyped(text: String) {
        if (text.isBlank() || _state.value.phase == TalkPhase.Thinking) return
        voice?.cancelListening()
        voice?.stopSpeaking()
        emptyHeard = 0
        send(text.trim())
    }

    fun setHandsFree(on: Boolean) = _state.update { it.copy(handsFree = on) }

    fun setCaptions(on: Boolean) = _state.update { it.copy(captions = on) }

    fun setSlow(on: Boolean) {
        voice?.setSlow(on)
        _state.update { it.copy(slow = on) }
    }

    /** Leaving the screen or the app: stop the mic and the voice, wait for a tap to carry on. */
    fun pause() {
        voice?.cancelListening()
        voice?.stopSpeaking()
        val p = _state.value.phase
        if (p == TalkPhase.Listening || p == TalkPhase.Speaking) _state.update { it.copy(phase = TalkPhase.Ready) }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    override fun onCleared() {
        voice?.release()
        voice = null
    }
}
