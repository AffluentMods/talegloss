package com.talegloss.app.ui.learn

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.talegloss.app.R
import com.talegloss.app.audio.ListenProblem
import com.talegloss.app.audio.LiveVoice
import com.talegloss.app.audio.Speech
import com.talegloss.app.audio.Speed
import com.talegloss.app.audio.TalkVoice
import com.talegloss.app.audio.TalkVoices
import com.talegloss.app.audio.VoiceFocus
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.data.LearningRepository
import com.talegloss.app.data.UserFacingException
import com.talegloss.app.data.VoiceEvent
import com.talegloss.app.data.VoiceTurns
import com.talegloss.app.data.api.CorrectionDto
import com.talegloss.app.data.api.VocabItemDto
import com.talegloss.app.ui.LiveTalkRoute
import com.talegloss.app.ui.theme.Languages
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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

/** What a piece of the tutor's reply is: a spoken target-language line, its English, or a note. */
enum class PieceKind { Target, Translation, Note }

data class Piece(val text: String, val kind: PieceKind, val pace: String? = null)

/**
 * The pieces of a reply as the tutor wrote it: <t> lines, their <en> translations, and the
 * English in between. Private notes and controls are dropped.
 */
fun piecesFromMarkup(marked: String): List<Piece> {
    val clean = marked.replace(Regex("(?is)<\\s*exercise\\s*>.*?<\\s*/\\s*exercise\\s*>"), " ")
    val tag = Regex("<\\s*(/?)\\s*([a-zA-Z]+)[^>]*>")
    val out = mutableListOf<Piece>()
    var kind = PieceKind.Note
    var last = 0
    fun add(text: String) {
        val t = text.replace(Regex("\\s+"), " ").trim()
        if (t.any { it.isLetterOrDigit() }) out += Piece(t, kind)
    }
    for (m in tag.findAll(clean)) {
        val name = m.groupValues[2].lowercase()
        if (name != "t" && name != "en") { add(clean.substring(last, m.range.first)); last = m.range.last + 1; continue }
        add(clean.substring(last, m.range.first))
        last = m.range.last + 1
        val closing = m.groupValues[1] == "/"
        kind = when {
            closing -> PieceKind.Note
            name == "t" -> PieceKind.Target
            else -> PieceKind.Translation
        }
    }
    add(clean.substring(last))
    return out
}

data class TalkTurn(
    val you: String,
    val tutor: String = "",
    /** The reply in pieces: spoken target-language lines, their translations, and notes. */
    val pieces: List<Piece> = emptyList(),
    val corrections: List<CorrectionDto> = emptyList(),
    val vocabulary: List<VocabItemDto> = emptyList(),
    val cardsAdded: List<String> = emptyList(),
    val interrupted: Boolean = false,
)

/** Something the learner can put right on the phone itself. */
enum class TalkFix {
    /** The microphone was refused; asking again is possible. */
    AllowMic,

    /** The microphone was refused for good; only the phone's settings can allow it. */
    MicInSettings,

    /** There is no voice for the language. */
    GetVoice,
}

data class TalkState(
    val phase: TalkPhase = TalkPhase.Starting,
    val conversationId: String? = null,
    val language: String = "es-MX",
    val level: String = "A1",
    val scenario: String = "free",
    val correctionMode: String = "important",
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
    /** The last thing said didn't get through; trying again sends it again. */
    val unsent: Boolean = false,
    val fix: TalkFix? = null,
    /** The word sheet, when a word in the conversation was tapped. */
    val lookup: WordLookup? = null,
    /** Words saved to flashcards from this conversation (lowercased). */
    val saved: Set<String> = emptySet(),
)

@HiltViewModel
class LiveTalkViewModel internal constructor(
    private val kept: SavedStateHandle,
    private val route: LiveTalkRoute,
    private val words: (Int, Array<out Any>) -> String,
    private val repo: LearningRepository,
    private val account: AccountRepository,
    private val voiceTurns: VoiceTurns,
    private val voices: TalkVoices,
    private val focus: VoiceFocus,
    private val settings: TalkSettings,
) : ViewModel(), LiveVoice.Listener, LiveTalkActions {
    @Inject constructor(
        kept: SavedStateHandle,
        @ApplicationContext context: Context,
        repo: LearningRepository,
        account: AccountRepository,
        voiceTurns: VoiceTurns,
        voices: TalkVoices,
        focus: VoiceFocus,
        settings: TalkSettings,
    ) : this(kept, kept.toRoute<LiveTalkRoute>(), { id, args -> context.getString(id, *args) }, repo, account, voiceTurns, voices, focus, settings)

    private val _state = MutableStateFlow(
        // A conversation already started isn't started again when Android brings the app back.
        TalkState(scenario = route.scenario, correctionMode = route.correctionMode, conversationId = kept[CONVERSATION]),
    )
    val state: StateFlow<TalkState> = _state.asStateFlow()

    var voice: TalkVoice? = null
        private set

    private var turnJob: Job? = null
    private var startJob: Job? = null
    private var lastReply: CompletableDeferred<Unit>? = null
    private var replyEnded = true
    private var silentRounds = 0
    private var hasVoice = true
    private val micOffNotice = text(R.string.learn_talk_notice_mic_off)
    private val holdOnNotice = text(R.string.learn_talk_notice_hold_on)
    /** The last "saved to flashcards" notice, which survives the mic opening again. */
    private var savedNotice: String? = null
    private val lookups = WordLookups(viewModelScope, repo, "voice", { _state.value.language }, { _state.value.conversationId })

    private fun text(id: Int, vararg args: Any): String = words(id, args)

    init {
        viewModelScope.launch { lookups.state.collect { l -> _state.update { it.copy(lookup = l.open, saved = l.saved) } } }
        retryInit()
    }

    override fun retryInit() {
        if (voice != null || startJob?.isActive == true) return
        _state.update { it.copy(phase = TalkPhase.Starting, error = null) }
        startJob = viewModelScope.launch {
            try {
                val p = settings.prefs.first()
                _state.update {
                    it.copy(speed = p.speed, handsFree = p.handsFree, extraTime = p.extraTime, captions = p.captions, interruptByTalking = p.interruptByTalking)
                }
                val id = _state.value.conversationId
                    ?: if (route.id == "new") repo.newConversation(route.scenario, route.correctionMode).id else route.id
                kept[CONVERSATION] = id
                _state.update { it.copy(conversationId = id) }
                val c = repo.conversation(id)
                val level = account.profile.value?.languages?.firstOrNull { it.language == c.language }?.cefrLevel ?: "A1"
                // A resumed talk shows the conversation so far, like any chat.
                val earlier = c.messages.takeLast(60).zipWithNext().filter { (u, a) -> u.role == "user" && a.role == "assistant" }
                    .map { (u, a) ->
                        val pieces = if (a.marked.isNotBlank()) piecesFromMarkup(a.marked) else emptyList()
                        TalkTurn(u.content, a.content, pieces, a.corrections, a.newVocabulary, a.cardsAdded)
                    }
                _state.update { it.copy(conversationId = id, language = c.language, level = level, scenario = c.scenario, correctionMode = c.correctionMode, turns = earlier) }
                voice = voices.open(c.language).also {
                    it.listener = this@LiveTalkViewModel
                    applySettings(it)
                }
                _state.update { it.copy(phase = TalkPhase.Ready) }
            } catch (e: UserFacingException) {
                _state.update { it.copy(error = e.message, phase = TalkPhase.Ready) }
            }
        }
    }

    private fun applySettings(v: TalkVoice) {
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
        lastReply?.complete(Unit) // the next turn doesn't wait for a reply nobody wants
        if (_state.value.muted) _state.update { it.copy(phase = TalkPhase.Ready) } else listen()
    }

    private fun listen() {
        val v = voice ?: return
        if (!v.canListen) {
            _state.update { it.copy(error = text(R.string.learn_talk_error_no_recognizer), phase = TalkPhase.Ready) }
            return
        }
        _state.update {
            it.copy(
                phase = TalkPhase.Listening,
                error = null,
                unsent = false,
                fix = it.fix?.takeIf { f -> f == TalkFix.GetVoice },
                notice = it.notice?.takeIf { n -> n == savedNotice || n == holdOnNotice },
            )
        }
        focus.take(::soundLost)
        v.listen()
    }

    override fun onSpeechStart() {
        if (_state.value.phase == TalkPhase.Listening) _state.update { it.copy(phase = TalkPhase.Hearing, notice = null) }
    }

    override fun onHoldOn() {
        _state.update { it.copy(phase = TalkPhase.Listening, notice = holdOnNotice) }
    }

    /**
     * A call or an alarm started, so the tutor stops talking. While the mic is open it is the
     * speech recognizer itself that took the sound, and that is as it should be.
     */
    private fun soundLost() {
        if (_state.value.phase == TalkPhase.Speaking || _state.value.phase == TalkPhase.Thinking) pause()
    }

    override fun onListenError(problem: ListenProblem) {
        val s = _state.value
        if (s.phase != TalkPhase.Listening && s.phase != TalkPhase.Hearing) return
        if (problem == ListenProblem.Permission) {
            micDenied(forGood = false)
            return
        }
        val name = if (s.askInEnglish) "English" else Languages.look(s.language).englishName
        val message = when (problem) {
            ListenProblem.Network -> text(R.string.talk_hear_network)
            ListenProblem.NotDownloaded -> text(R.string.talk_hear_download, name)
            ListenProblem.Unsupported -> text(R.string.talk_hear_unsupported, name)
            ListenProblem.Busy -> text(R.string.talk_hear_busy)
            else -> text(R.string.talk_hear_failed)
        }
        _state.update { it.copy(phase = TalkPhase.Ready, error = message, notice = null) }
    }

    override fun onNoVoice() {
        hasVoice = false
        _state.update { it.copy(fix = it.fix ?: TalkFix.GetVoice) }
    }

    /** The learner said no to the microphone. [forGood]: Android won't ask again. */
    fun micDenied(forGood: Boolean) = _state.update {
        it.copy(phase = if (it.phase == TalkPhase.Starting) it.phase else TalkPhase.Ready, fix = if (forGood) TalkFix.MicInSettings else TalkFix.AllowMic)
    }

    override fun dismissFix() = _state.update { it.copy(fix = null) }

    override fun onBargeIn() {
        if (_state.value.muted) return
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
                _state.update { it.copy(phase = TalkPhase.Ready, notice = text(R.string.learn_talk_notice_ready)) }
            }
            return
        }
        silentRounds = 0
        if (_state.value.askInEnglish) {
            _state.update { it.copy(askInEnglish = false) }
            voice?.let(::applySettings)
        }
        send(text, confidence)
    }

    private fun send(text: String, confidence: Float? = null) {
        val id = _state.value.conversationId ?: return
        val v = voice ?: return
        val previous = lastReply
        val stored = CompletableDeferred<Unit>().also { lastReply = it }
        replyEnded = false
        var dropped = false
        var gotSpeech = false
        _state.update { it.copy(phase = TalkPhase.Thinking, turns = it.turns + TalkTurn(text), notice = null, error = null, unsent = false) }
        val index = _state.value.turns.lastIndex
        // Feedback for this turn can arrive after the next turn has started: update this one.
        val updateLast: ((TalkTurn) -> TalkTurn) -> Unit = { f -> if (!dropped) updateAt(index, f) }
        turnJob = viewModelScope.launch {
            try {
                // The server needs the previous turn stored first. It's stored before its feedback
                // check, so this waits for the previous reply, not for the check.
                previous?.await()
                focus.take(::soundLost)
                voiceTurns.turn(id, text, confidence, _state.value.speed.wire).collect { e ->
                    when (e) {
                        is VoiceEvent.Say -> {
                            gotSpeech = true
                            val kind = when (e.lang) {
                                "target" -> PieceKind.Target
                                "translation" -> PieceKind.Translation
                                else -> PieceKind.Note
                            }
                            updateLast { it.copy(pieces = it.pieces + Piece(e.text, kind, e.pace)) }
                            // Only the language being learned is heard; English is read on screen.
                            if (kind != PieceKind.Target) return@collect
                            v.say(Speech(e.text, true, e.pace))
                            if (_state.value.phase == TalkPhase.Thinking) _state.update { it.copy(phase = TalkPhase.Speaking) }
                        }
                        is VoiceEvent.Control -> {
                            control(e, index)
                            if (e.kind == "wait") dropped = true
                        }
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
                if (lastReply === stored && !replyEnded) {
                    if (dropped) {
                        // "Hold on" gets no reply: go back to listening.
                        replyEnded = true
                        onSpokenAll()
                    } else {
                        // The connection closed without an answer, or part way through one.
                        failed(v, text(R.string.talk_no_answer), !gotSpeech)
                    }
                }
            } catch (e: UserFacingException) {
                // Once the reply is complete only its marking can be missing, which isn't worth stopping for.
                if (lastReply === stored && !replyEnded) failed(v, e.message, !gotSpeech)
            } finally {
                stored.complete(Unit)
            }
        }
    }

    private fun failed(v: TalkVoice, message: String?, unsent: Boolean) {
        replyEnded = true
        v.stopSpeaking()
        _state.update { it.copy(phase = TalkPhase.Ready, error = message, unsent = unsent) }
    }

    /** After an error: opens the conversation, sends the last line again, or [listen]s again. */
    override fun retry(listen: () -> Unit) {
        val s = _state.value
        val last = s.turns.lastOrNull()?.you
        dismissError()
        when {
            voice == null -> retryInit()
            s.unsent && last != null -> {
                _state.update { it.copy(turns = it.turns.dropLast(1)) }
                send(last)
            }
            else -> listen()
        }
    }

    private fun updateAt(index: Int, f: (TalkTurn) -> TalkTurn) =
        _state.update { s -> if (index !in s.turns.indices) s else s.copy(turns = s.turns.toMutableList().also { it[index] = f(it[index]) }) }

    private fun control(e: VoiceEvent.Control, turn: Int) {
        when (e.kind) {
            // Slower for now, because the learner asked aloud. The setting itself stays as chosen.
            "speed" -> Speed.of(e.value)?.let(::useSpeed)
            "corrections" -> if (CORRECTION_MODES.any { it.first == e.value }) _state.update { it.copy(correctionMode = e.value) }
            "save" -> {
                val notice = text(R.string.learn_talk_notice_saved, e.value)
                savedNotice = notice
                _state.update { it.copy(notice = notice) }
            }
            "wait" -> _state.update { s ->
                // "Hold on" isn't a turn: drop it and keep listening.
                s.copy(turns = s.turns.filterIndexed { i, _ -> i != turn }, notice = holdOnNotice)
            }
        }
    }

    override fun onSpokenAll() {
        // Speech can catch up with the stream between sentences; only a finished reply ends the turn.
        if (!replyEnded) return
        val s = _state.value
        if (s.phase != TalkPhase.Speaking && s.phase != TalkPhase.Thinking) return
        // While typing lines or muted, the mic stays closed.
        // Without a voice the reply still has to be read, so the learner says when.
        if (s.handsFree && !s.typing && !s.muted && hasVoice) listen() else _state.update { it.copy(phase = TalkPhase.Ready) }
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
        send(text.trim())
    }

    private fun remember(change: (TalkPrefs) -> TalkPrefs) {
        viewModelScope.launch { settings.update(change) }
    }

    override fun setHandsFree(on: Boolean) {
        _state.update { it.copy(handsFree = on) }
        remember { it.copy(handsFree = on) }
    }

    override fun setCaptions(on: Boolean) {
        _state.update { it.copy(captions = on) }
        remember { it.copy(captions = on) }
    }

    override fun setSpeed(speed: Speed) {
        useSpeed(speed)
        remember { it.copy(speed = speed) }
    }

    private fun useSpeed(speed: Speed) {
        _state.update { it.copy(speed = speed) }
        voice?.let(::applySettings)
    }

    override fun setInterruptByTalking(on: Boolean) {
        _state.update { it.copy(interruptByTalking = on) }
        remember { it.copy(interruptByTalking = on) }
        voice?.let(::applySettings)
    }

    override fun setExtraTime(on: Boolean) {
        _state.update { it.copy(extraTime = on) }
        remember { it.copy(extraTime = on) }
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

    /** Leaving the screen or the app: stop the mic, voice, and any streaming turn so nothing starts in the background. */
    override fun pause() {
        turnJob?.cancel()
        turnJob = null
        replyEnded = true
        voice?.cancelListening()
        voice?.stopSpeaking()
        focus.release()
        val p = _state.value.phase
        if (p == TalkPhase.Listening || p == TalkPhase.Hearing || p == TalkPhase.Speaking || p == TalkPhase.Thinking) {
            _state.update { it.copy(phase = TalkPhase.Ready) }
        }
    }

    override fun dismissError() = _state.update { it.copy(error = null, unsent = false) }

    /** A tapped word: stop talking and listening, and ask the tutor what it means here. */
    override fun lookUp(word: String, line: String) {
        pause()
        lookups.lookUp(word, line)
    }

    override fun retryLookup() = lookups.retry()

    override fun closeLookup() = lookups.close()

    /** Says a word or line again in the target voice (the mic stays closed meanwhile). */
    override fun replay(text: String, slow: Boolean) {
        val v = voice ?: return
        if (_state.value.phase == TalkPhase.Listening || _state.value.phase == TalkPhase.Hearing) pause()
        v.say(Speech(text, true, if (slow) "slower" else null))
    }

    override fun saveLookup() = lookups.save()

    override fun onCleared() {
        voice?.release()
        voice = null
        focus.release()
    }

    private companion object {
        const val CONVERSATION = "conversation"
    }
}
