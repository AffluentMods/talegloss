package com.talegloss.app.ui.learn

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.audio.LiveVoice
import com.talegloss.app.audio.Speech
import com.talegloss.app.audio.Speed
import com.talegloss.app.data.AccountRepository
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Where a live conversation is. The microphone and the voice are separate: the learner can talk
 * over the tutor, and the screen shows exactly what is happening.
 */
enum class TalkPhase {
    /** Opening the conversation. */
    Starting,

    /** Waiting for a tap (hands-free is off, or the mic is muted). */
    Ready,

    /** The mic is open, waiting for the learner. */
    Listening,

    /** The learner is talking. */
    Hearing,

    /** The tutor is writing its reply. */
    Thinking,

    /** The tutor is talking. */
    Speaking,
}

data class TalkTurn(
    val you: String,
    val tutor: String = "",
    /** The reply as spoken, with the target-language parts marked, for captions. */
    val parts: List<Speech> = emptyList(),
    val corrections: List<CorrectionDto> = emptyList(),
    val vocabulary: List<VocabItemDto> = emptyList(),
    val cardsAdded: List<String> = emptyList(),
    val interrupted: Boolean = false,
)

data class TalkState(
    val phase: TalkPhase = TalkPhase.Starting,
    val conversationId: String? = null,
    val language: String = "es-MX",
    val level: String = "A1",
    val scenario: String = "free",
    val turns: List<TalkTurn> = emptyList(),
    /** Turns happen by themselves: after the tutor speaks, the mic opens again. */
    val handsFree: Boolean = true,
    /** The mic stays closed until it's unmuted. */
    val muted: Boolean = false,
    /** Talking over the tutor stops it and hands the turn to the learner. */
    val interruptByTalking: Boolean = true,
    /** Wait longer before deciding the learner has finished. */
    val extraTime: Boolean = false,
    val captions: Boolean = true,
    val speed: Speed = Speed.Normal,
    /** Typing a line instead of saying it (noisy places); the reply is still spoken. */
    val typing: Boolean = false,
    /** Listen in English for the next turn (for questions and help), then switch back. */
    val askInEnglish: Boolean = false,
    val notice: String? = null,
    val error: String? = null,
)

@HiltViewModel
class LiveTalkViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: LearningRepository,
    private val account: AccountRepository,
    private val voiceTurns: VoiceTurns,
) : ViewModel(), LiveVoice.Listener, LiveTalkActions {
    private val route = savedState.toRoute<LiveTalkRoute>()
    private val _state = MutableStateFlow(TalkState(scenario = route.scenario))
    val state: StateFlow<TalkState> = _state.asStateFlow()

    var voice: LiveVoice? = null
        private set

    private var turnJob: Job? = null
    private var lastReply: CompletableDeferred<Unit>? = null
    private var replyEnded = true
    private var silentRounds = 0
    private var heardAt = 0L
    private val micOffNotice = context.getString(com.talegloss.app.R.string.learn_talk_notice_mic_off)
    private val holdOnNotice = context.getString(com.talegloss.app.R.string.learn_talk_notice_hold_on)
    /** The last "saved to flashcards" notice, which survives the mic opening again. */
    private var savedNotice: String? = null

    init {
        viewModelScope.launch {
            try {
                val id = if (route.id == "new") repo.newConversation(route.scenario, route.correctionMode).id else route.id
                val c = repo.conversation(id)
                val level = account.profile.value?.languages?.firstOrNull { it.language == c.language }?.cefrLevel ?: "A1"
                // Show the last exchange of an earlier conversation, so a resumed talk has context.
                val earlier = c.messages.chunked(2).filter { it.size == 2 && it[0].role == "user" }.takeLast(1)
                    .map { (u, a) -> TalkTurn(u.content, a.content, emptyList(), a.corrections, a.newVocabulary) }
                _state.update { it.copy(conversationId = id, language = c.language, level = level, scenario = c.scenario, turns = earlier) }
                voice = LiveVoice(context, c.language).also {
                    it.listener = this@LiveTalkViewModel
                    applySettings(it)
                }
                _state.update { it.copy(phase = TalkPhase.Ready) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, phase = TalkPhase.Ready) }
            }
        }
    }

    private fun applySettings(v: LiveVoice) {
        val s = _state.value
        v.speed = s.speed
        v.bargeInEnabled = s.interruptByTalking && !s.muted
        v.listenInEnglish = s.askInEnglish
        // Beginners pause to think and look for words: wait longer before ending their turn.
        v.patienceMs = when {
            s.extraTime -> 2600L
            s.level.startsWith("A") -> 1200L
            s.level == "B1" -> 700L
            else -> 450L
        }
    }

    /** The big button: talk, finish now, or interrupt, depending on what is happening. */
    fun tap() {
        val v = voice ?: return
        when (_state.value.phase) {
            TalkPhase.Ready -> {
                if (_state.value.muted) setMuted(false)
                listen()
            }
            TalkPhase.Listening, TalkPhase.Hearing -> v.stopListening()
            TalkPhase.Speaking, TalkPhase.Thinking -> interrupt()
            TalkPhase.Starting -> Unit
        }
    }

    /** Stops the tutor (speech and the reply being written) and hands the turn to the learner. */
    private fun interrupt() {
        voice?.stopSpeaking()
        if (!replyEnded) {
            turnJob?.cancel() // the server keeps what was written so far
            replyEnded = true
            updateLast { it.copy(interrupted = true) }
        }
        if (_state.value.muted) _state.update { it.copy(phase = TalkPhase.Ready) } else listen()
    }

    private fun listen() {
        val v = voice ?: return
        if (!v.canListen) {
            _state.update { it.copy(error = context.getString(com.talegloss.app.R.string.learn_talk_error_no_recognizer), phase = TalkPhase.Ready) }
            return
        }
        _state.update { it.copy(phase = TalkPhase.Listening, error = null, notice = it.notice?.takeIf { n -> n == savedNotice }) }
        v.listen()
    }

    override fun onSpeechStart() {
        if (_state.value.phase == TalkPhase.Listening) _state.update { it.copy(phase = TalkPhase.Hearing, notice = null) }
    }

    override fun onHoldOn() {
        _state.update { it.copy(phase = TalkPhase.Listening, notice = holdOnNotice) }
    }

    override fun onBargeIn() {
        if (_state.value.phase == TalkPhase.Speaking || _state.value.phase == TalkPhase.Thinking) interrupt()
    }

    override fun onHeard(text: String, confidence: Float?) {
        val phase = _state.value.phase
        if (phase != TalkPhase.Listening && phase != TalkPhase.Hearing) return
        if (text.isBlank()) {
            silentRounds++
            // Hands-free keeps the mic open through a few silences (they may be thinking), then rests.
            if (_state.value.handsFree && !_state.value.muted && silentRounds < 3) {
                voice?.listen()
                _state.update { it.copy(phase = TalkPhase.Listening) }
            } else {
                _state.update { it.copy(phase = TalkPhase.Ready, notice = context.getString(com.talegloss.app.R.string.learn_talk_notice_ready)) }
            }
            return
        }
        silentRounds = 0
        if (_state.value.askInEnglish) {
            _state.update { it.copy(askInEnglish = false) }
            voice?.let(::applySettings)
        }
        heardAt = SystemClock.elapsedRealtime()
        send(text, confidence)
    }

    private fun send(text: String, confidence: Float? = null) {
        val id = _state.value.conversationId ?: return
        val v = voice ?: return
        val previous = lastReply
        val stored = CompletableDeferred<Unit>().also { lastReply = it }
        replyEnded = false
        var timed = false
        var gotSpeech = false
        _state.update { it.copy(phase = TalkPhase.Thinking, turns = it.turns + TalkTurn(text), notice = null) }
        val index = _state.value.turns.lastIndex
        // Feedback for this turn can arrive after the next turn has started: update this one.
        val updateLast: ((TalkTurn) -> TalkTurn) -> Unit = { f -> updateAt(index, f) }
        turnJob = viewModelScope.launch {
            // The server needs the previous turn stored first. It's stored before its feedback
            // check, so this waits for the previous reply, not for the check.
            previous?.await()
            try {
                voiceTurns.turn(id, text, confidence, _state.value.speed.wire).collect { e ->
                    when (e) {
                        is VoiceEvent.Say -> {
                            gotSpeech = true
                            val speech = Speech(e.text, e.target, e.pace)
                            updateLast { it.copy(parts = it.parts + speech) }
                            v.say(speech)
                            if (_state.value.phase == TalkPhase.Thinking) _state.update { it.copy(phase = TalkPhase.Speaking) }
                            if (!timed && heardAt > 0) {
                                timed = true
                                Log.i("TaleGlossVoice", "first speech queued ${SystemClock.elapsedRealtime() - heardAt} ms after the learner finished")
                            }
                        }
                        is VoiceEvent.Control -> control(e)
                        is VoiceEvent.Delta -> updateLast { it.copy(tutor = it.tutor + e.text) }
                        is VoiceEvent.Reply -> {
                            updateLast { it.copy(tutor = e.text) }
                            // A server from before 1.5 sends no speech pieces: say the reply as a whole.
                            if (!gotSpeech && e.text.isNotBlank() && lastReply === stored) {
                                v.say(Speech(e.text, target = true))
                                _state.update { it.copy(phase = TalkPhase.Speaking) }
                            }
                            stored.complete(Unit)
                            if (lastReply === stored) {
                                replyEnded = true
                                if (!v.speaking.value) onSpokenAll()
                            }
                        }
                        is VoiceEvent.Feedback -> updateLast { it.copy(corrections = e.corrections, vocabulary = e.vocabulary, cardsAdded = e.cardsAdded) }
                        is VoiceEvent.Done -> Unit
                    }
                }
            } catch (e: UserFacingException) {
                if (lastReply === stored) {
                    replyEnded = true
                    v.stopSpeaking()
                    _state.update { it.copy(phase = TalkPhase.Ready, error = e.message) }
                }
            } finally {
                stored.complete(Unit)
            }
        }
    }

    private fun updateAt(index: Int, f: (TalkTurn) -> TalkTurn) =
        _state.update { s -> if (index !in s.turns.indices) s else s.copy(turns = s.turns.toMutableList().also { it[index] = f(it[index]) }) }

    private fun control(e: VoiceEvent.Control) {
        when (e.kind) {
            "speed" -> Speed.of(e.value)?.let { setSpeed(it) }
            "save" -> {
                val notice = context.getString(com.talegloss.app.R.string.learn_talk_notice_saved, e.value)
                savedNotice = notice
                _state.update { it.copy(notice = notice) }
            }
            "wait" -> _state.update { s ->
                // "Hold on" isn't a turn: drop it and keep listening.
                s.copy(turns = if (s.turns.lastOrNull()?.tutor.isNullOrEmpty()) s.turns.dropLast(1) else s.turns, notice = holdOnNotice)
            }
        }
    }

    override fun onSpokenAll() {
        // Speech can catch up with the stream between sentences; only a finished reply ends the turn.
        if (!replyEnded) return
        val s = _state.value
        if (s.phase != TalkPhase.Speaking && s.phase != TalkPhase.Thinking) return
        // While typing lines or muted, the mic stays closed.
        if (s.handsFree && !s.typing && !s.muted) listen() else _state.update { it.copy(phase = TalkPhase.Ready) }
    }

    private fun updateLast(f: (TalkTurn) -> TalkTurn) =
        _state.update { s -> if (s.turns.isEmpty()) s else s.copy(turns = s.turns.dropLast(1) + f(s.turns.last())) }

    override fun setTyping(on: Boolean) {
        if (on) pause()
        _state.update { it.copy(typing = on) }
    }

    /** Sends a typed line as if it had been said. */
    override fun sendTyped(text: String) {
        if (text.isBlank() || _state.value.phase == TalkPhase.Thinking) return
        voice?.cancelListening()
        voice?.stopSpeaking()
        silentRounds = 0
        heardAt = SystemClock.elapsedRealtime()
        send(text.trim())
    }

    override fun setHandsFree(on: Boolean) = _state.update { it.copy(handsFree = on) }

    override fun setCaptions(on: Boolean) = _state.update { it.copy(captions = on) }

    override fun setSpeed(speed: Speed) {
        _state.update { it.copy(speed = speed) }
        voice?.let(::applySettings)
    }

    override fun setInterruptByTalking(on: Boolean) {
        _state.update { it.copy(interruptByTalking = on) }
        voice?.let(::applySettings)
    }

    override fun setExtraTime(on: Boolean) {
        _state.update { it.copy(extraTime = on) }
        voice?.let(::applySettings)
    }

    /** Switches the microphone to English for the next turn, restarting listening if idle. */
    override fun setAskInEnglish(on: Boolean) {
        _state.update { it.copy(askInEnglish = on, muted = if (on) false else it.muted) }
        voice?.let(::applySettings)
        val p = _state.value.phase
        if (p == TalkPhase.Listening) {
            voice?.cancelListening()
            listen()
        } else if (on && p == TalkPhase.Ready) {
            listen()
        }
    }

    /** Mutes the mic: nothing is heard until it is unmuted (the tutor can still finish talking). */
    override fun setMuted(on: Boolean) {
        _state.update { it.copy(muted = on) }
        voice?.let(::applySettings)
        if (on) {
            voice?.cancelListening()
            val p = _state.value.phase
            if (p == TalkPhase.Listening || p == TalkPhase.Hearing) _state.update { it.copy(phase = TalkPhase.Ready, notice = micOffNotice) }
        } else {
            // The "Mic off" hint no longer applies once the mic is back on.
            _state.update { if (it.notice == micOffNotice) it.copy(notice = null) else it }
        }
    }

    /** Leaving the screen or the app: stop the mic and the voice, wait for a tap to carry on. */
    override fun pause() {
        voice?.cancelListening()
        voice?.stopSpeaking()
        val p = _state.value.phase
        if (p == TalkPhase.Listening || p == TalkPhase.Hearing || p == TalkPhase.Speaking) _state.update { it.copy(phase = TalkPhase.Ready) }
    }

    override fun dismissError() = _state.update { it.copy(error = null) }

    override fun onCleared() {
        voice?.release()
        voice = null
    }
}
