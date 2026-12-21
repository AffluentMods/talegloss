package com.talegloss.app.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** How fast the tutor's target-language words are spoken. English explanations stay natural. */
enum class Speed(val rate: Float) {
    Normal(1.0f),
    Slow(0.85f),
    Slower(0.7f);

    val wire: String get() = name.lowercase()

    companion object {
        fun of(wire: String?): Speed? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * One piece of the tutor's speech. [target] picks the target-language voice; otherwise the
 * English voice says it. [pace] is null, "slow", "slower", "words" or "syllables".
 */
data class Speech(val text: String, val target: Boolean, val pace: String? = null)

/**
 * The ears and voices of a live conversation.
 *
 * Hearing: the phone's speech recognizer, with patience for learners. When the recognizer
 * decides the learner stopped, LiveVoice keeps listening a little longer (more at low levels, much
 * more after "hold on" or a sentence that trails off on "and" or "de") and joins what comes next
 * into the same turn.
 *
 * Speaking: two text-to-speech voices, English and the target language, so explanations and
 * examples are each pronounced properly. Target words follow the session [speed]; paced phrases
 * are said word by word or syllable by syllable with real pauses.
 *
 * Interrupting: while the tutor talks, a light voice detector (echo-cancelled) listens for the
 * learner talking over it, and reports it so the tutor can stop and listen.
 *
 * Create on the main thread; call [release] when done.
 */
class LiveVoice(context: Context, private val targetTag: String, private val nativeTag: String = "en-US") {

    interface Listener {
        /** The learner finished a turn; [text] is what was heard (empty if nothing). */
        fun onHeard(text: String, confidence: Float?)

        /** The learner started talking (a turn, or more of one). */
        fun onSpeechStart() {}

        /** The learner asked for a moment ("hold on"); LiveVoice keeps waiting for them. */
        fun onHoldOn() {}

        /** Everything queued has been spoken. */
        fun onSpokenAll()

        /** The learner talked over the tutor. Speech has already stopped. */
        fun onBargeIn() {}
    }

    var listener: Listener? = null

    /** Speed for target-language speech. */
    var speed: Speed = Speed.Normal

    /** Extra time to wait after the learner seems to stop, before the turn ends. */
    var patienceMs: Long = 1200L

    /** Whether talking over the tutor interrupts it. */
    var bargeInEnabled: Boolean = true

    /** Listen in the native language (English) instead of the target language for this turn. */
    var listenInEnglish: Boolean = false

    private val main = Handler(Looper.getMainLooper())
    private val appContext = context.applicationContext

    private val _partial = MutableStateFlow("")
    /** What has been heard so far in the current turn. */
    val partial: StateFlow<String> = _partial.asStateFlow()

    private val _level = MutableStateFlow(0f)
    /** Microphone loudness, 0 to 1, while listening. */
    val level: StateFlow<Float> = _level.asStateFlow()

    private val _listening = MutableStateFlow(false)
    val listening: StateFlow<Boolean> = _listening.asStateFlow()

    private val _speaking = MutableStateFlow(false)
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    /** False when the phone has no speech recognizer at all. */
    val canListen: Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    // -- speaking ---------------------------------------------------------------------------------

    internal sealed interface Step {
        data class Utter(val target: Boolean, val text: String, val rate: Float) : Step
        data class Pause(val ms: Long) : Step
    }

    private val queue = ArrayDeque<Step>()
    private var playing = false
    private var generation = 0
    private var utteranceCount = 0
    private var targetReady = false
    private var nativeReady = false
    // Whether each engine has finished starting, successfully or not.
    private var targetInitDone = false
    private var nativeInitDone = false
    private var nativeUsable = false
    private var speechStartedAt = 0L
    @Volatile private var released = false

    private val targetTts: TextToSpeech = TextToSpeech(appContext) { status ->
        main.post {
            if (released) return@post
            targetInitDone = true
            targetReady = status == TextToSpeech.SUCCESS
            if (targetReady) {
                targetTts.language = Locale.forLanguageTag(targetTag)
                targetTts.setOnUtteranceProgressListener(progress)
            } else {
                Log.w(TAG, "target voice failed to start ($status)")
            }
            // Either way, move the queue on: a failed engine's lines are skipped, not waited for.
            if (!playing) playNext()
        }
    }

    private val nativeTts: TextToSpeech = TextToSpeech(appContext) { status ->
        main.post {
            if (released) return@post
            nativeInitDone = true
            nativeReady = status == TextToSpeech.SUCCESS
            if (nativeReady) {
                val locale = Locale.forLanguageTag(nativeTag)
                nativeUsable = nativeTts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE
                nativeTts.language = locale
                nativeTts.setOnUtteranceProgressListener(progress)
            }
            if (!playing) playNext()
        }
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post {
                if (!released && isCurrent(utteranceId)) {
                    _speaking.value = true
                    if (speechStartedAt == 0L) speechStartedAt = SystemClock.elapsedRealtime()
                    val hasMic = androidx.core.content.ContextCompat.checkSelfPermission(
                        appContext,
                        android.Manifest.permission.RECORD_AUDIO,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    if (bargeInEnabled && hasMic) bargeIn.start()
                }
            }
        }

        override fun onDone(utteranceId: String?) = finished(utteranceId)

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finished(utteranceId)

        override fun onStop(utteranceId: String?, interrupted: Boolean) = Unit // stopSpeaking() handles it

        private fun finished(utteranceId: String?) {
            main.post { if (!released && isCurrent(utteranceId)) { playing = false; playNext() } }
        }
    }

    private fun isCurrent(id: String?) = id?.substringBefore('-') == "g$generation"

    /** True when the device has a voice installed for the target language. */
    fun hasVoice(): Boolean =
        targetReady && targetTts.isLanguageAvailable(Locale.forLanguageTag(targetTag)) >= TextToSpeech.LANG_AVAILABLE

    /** Queues speech after anything already queued, and starts if idle. */
    fun say(speech: Speech) {
        val steps = expand(speech)
        if (steps.isEmpty()) return
        queue.addAll(steps)
        _speaking.value = true
        if (!playing) playNext()
    }

    /** Stops speaking at once and drops everything queued. */
    fun stopSpeaking() {
        generation++
        queue.clear()
        playing = false
        targetTts.stop()
        nativeTts.stop()
        main.removeCallbacksAndMessages(PAUSE_TOKEN)
        _speaking.value = false
        speechStartedAt = 0L
        bargeIn.stop()
    }

    /** Time from the first word of this reply starting, for latency logging. */
    fun speechStartedAt(): Long = speechStartedAt

    private fun expand(s: Speech): List<Step> = expandSpeech(s, speed)

    private fun playNext() {
        if (playing) return
        val step = queue.firstOrNull()
        if (step == null) {
            _speaking.value = false
            bargeIn.stop()
            listener?.onSpokenAll()
            return
        }
        when (step) {
            is Step.Pause -> {
                queue.removeFirst()
                playing = true
                val gen = generation
                main.postAtTime({ if (gen == generation) { playing = false; playNext() } }, PAUSE_TOKEN, SystemClock.uptimeMillis() + step.ms)
            }
            is Step.Utter -> {
                // English goes to the English voice when the phone has one; otherwise the target voice reads it.
                val useNative = !step.target && nativeUsable
                val engineReady = if (useNative) nativeReady else targetReady
                val initDone = if (useNative) nativeInitDone else targetInitDone
                if (!engineReady) {
                    if (!initDone) return // the engine's init callback calls playNext()
                    // The voice never started: drop the line so the turn can still end.
                    queue.removeFirst()
                    playNext()
                    return
                }
                queue.removeFirst()
                playing = true
                val engine = if (useNative) nativeTts else targetTts
                engine.setSpeechRate(step.rate)
                val id = "g$generation-${utteranceCount++}"
                if (engine.speak(step.text, TextToSpeech.QUEUE_FLUSH, Bundle(), id) == TextToSpeech.ERROR) {
                    // No progress callback will come for this line: move on without it.
                    Log.w(TAG, "speak() failed, skipping a line")
                    playing = false
                    val gen = generation
                    main.post { if (gen == generation && !playing) playNext() }
                }
            }
        }
    }

    // -- hearing ----------------------------------------------------------------------------------

    private var recognizer: SpeechRecognizer? = null
    private val heard = StringBuilder()
    private var confidence: Float? = null
    private var continuing = false // listening on after the learner seemed to stop
    private var deadline = false // a turn-ending timer is pending
    private val endTurn = Runnable { deadline = false; deliver() }

    private fun setDeadline(ms: Long) {
        main.removeCallbacks(endTurn)
        main.postDelayed(endTurn, ms)
        deadline = true
    }

    private fun clearDeadline() {
        main.removeCallbacks(endTurn)
        deadline = false
    }

    /** Starts a new turn; [Listener.onHeard] fires once the learner has finished it. */
    fun listen() {
        if (!canListen) return
        stopSpeaking()
        heard.clear()
        confidence = null
        continuing = false
        _partial.value = ""
        startRecognizer()
    }

    private fun startRecognizer() {
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
            it.setRecognitionListener(recognition)
            recognizer = it
        }
        val listenTag = if (listenInEnglish) nativeTag else targetTag
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, listenTag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Ask for patience too (some recognizers honour it; LiveVoice adds its own on top).
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        _listening.value = true
        r.startListening(intent)
    }

    /** Ends the turn now with what was heard so far. */
    fun stopListening() {
        if (continuing) deliver() else recognizer?.stopListening()
    }

    /** Abandons the turn without delivering it. */
    fun cancelListening() {
        clearDeadline()
        continuing = false
        recognizer?.cancel()
        _listening.value = false
        _level.value = 0f
    }

    private fun deliver() {
        clearDeadline()
        if (continuing) recognizer?.cancel()
        continuing = false
        _listening.value = false
        _level.value = 0f
        val text = heard.toString().trim()
        _partial.value = text
        listener?.onHeard(text, confidence)
    }

    /** After a piece of speech: end the turn, or wait a little in case more is coming. */
    private fun afterPiece(text: String, pieceConfidence: Float?) {
        val (piece, holdOn) = stripHoldOn(text)
        if (holdOn) {
            listener?.onHoldOn()
        }
        if (piece.isNotEmpty()) {
            if (heard.isNotEmpty()) heard.append(' ')
            heard.append(piece)
            if (pieceConfidence != null) confidence = minOf(confidence ?: 1f, pieceConfidence)
        }
        _partial.value = heard.toString()
        val wait = when {
            holdOn -> HOLD_ON_MS
            heard.isEmpty() -> 0L
            trailsOff(heard.toString()) -> patienceMs * 2
            else -> patienceMs
        }
        if (wait <= 0L || (heard.isEmpty() && !holdOn)) {
            deliver()
            return
        }
        continuing = true
        setDeadline(wait)
        startRecognizer()
    }

    private val recognition = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onBeginningOfSpeech() {
            clearDeadline() // they're talking again: no deadline while they do
            listener?.onSpeechStart()
        }

        override fun onRmsChanged(rmsdB: Float) {
            // Roughly -2 (silence) to 10 (loud speech).
            _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            best(partialResults)?.let { p ->
                _partial.value = if (heard.isEmpty()) p else "$heard $p"
            }
        }

        override fun onEndOfSpeech() {
            _level.value = 0f
        }

        override fun onResults(results: Bundle?) {
            val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
            val score = scores?.firstOrNull()?.takeIf { it > 0f }
            afterPiece(best(results) ?: "", score)
        }

        override fun onError(error: Int) {
            val fatal = error in setOf(
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY,
                SpeechRecognizer.ERROR_CLIENT,
            )
            if (continuing && !fatal) {
                // Silence while we wait for more: keep the recognizer open until the deadline.
                if (deadline) startRecognizer() else deliver()
                return
            }
            if (!continuing && heard.isEmpty() && _partial.value.isNotBlank() && !fatal) {
                heard.append(_partial.value) // a recognizer that errors after partial results
            }
            deliver()
        }

        private fun best(b: Bundle?): String? =
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }

    // -- interrupting -----------------------------------------------------------------------------

    private val bargeIn = BargeInDetector {
        if (_speaking.value) {
            Log.i(TAG, "barge-in: learner talked over the tutor")
            stopSpeaking()
            listener?.onBargeIn()
        }
    }

    fun release() {
        released = true
        generation++
        listener = null
        main.removeCallbacksAndMessages(null)
        bargeIn.stop()
        recognizer?.destroy()
        recognizer = null
        targetTts.stop()
        targetTts.shutdown()
        nativeTts.stop()
        nativeTts.shutdown()
    }

    companion object {
        private const val TAG = "TaleGlossVoice"
        private val PAUSE_TOKEN = Any()
        private const val WORD_PAUSE_MS = 450L
        private const val SYLLABLE_PAUSE_MS = 300L
        private const val HOLD_ON_MS = 8000L

        /** Splits one piece of speech into lines and pauses; target words follow [speed]. */
        internal fun expandSpeech(s: Speech, speed: Speed): List<Step> {
            val text = s.text.replace("\u0301", "").trim() // stress marks are for reading only
            if (text.isEmpty()) return emptyList()
            if (!s.target) return listOf(Step.Utter(false, text, 1.0f))
            val base = speed.rate
            return when (s.pace) {
                "slow" -> listOf(Step.Utter(true, text, minOf(base, 0.8f)))
                "slower" -> listOf(Step.Utter(true, text, minOf(base, 0.65f)))
                "words" -> text.split(Regex("\\s+")).filter { it.isNotBlank() }.flatMap {
                    listOf(Step.Utter(true, it, minOf(base, 0.85f)), Step.Pause(WORD_PAUSE_MS))
                }
                "syllables" -> {
                    val parts = text.split(Regex("[·•‧\\-]+")).map { it.trim() }.filter { it.isNotEmpty() }
                    when (parts.size) {
                        0 -> emptyList() // only separators: nothing to say
                        1 -> listOf(Step.Utter(true, parts[0], minOf(base, 0.8f)))
                        else -> parts.flatMap { listOf(Step.Utter(true, it, 0.8f), Step.Pause(SYLLABLE_PAUSE_MS)) } +
                            Step.Pause(WORD_PAUSE_MS) + Step.Utter(true, parts.joinToString(""), minOf(base, 0.8f))
                    }
                }
                else -> listOf(Step.Utter(true, text, base))
            }
        }

        private val HOLD_ON = setOf(
            "hold on", "wait", "one second", "one sec", "just a second", "give me a second", "let me think",
            "im thinking", "un momento", "momento", "espera", "esperame", "dejame pensar", "estoy pensando",
            "dame un segundo", "moment", "einen moment", "warte", "attends", "aspetta", "um momento",
        )

        // Words a sentence doesn't end on: if the learner stops here, they're probably still going.
        private val TRAILING = setOf(
            "and", "but", "so", "the", "a", "an", "to", "of", "um", "uh", "er", "like", "because", "or", "my", "with",
            "y", "pero", "que", "de", "del", "la", "el", "los", "las", "un", "una", "mi", "eh", "este", "o", "porque",
            "con", "en", "para", "por", "und", "aber", "der", "die", "das", "ein", "eine", "äh", "ähm", "oder", "weil",
            "mit", "zu", "et", "mais", "le", "les", "euh", "ou", "parce", "e", "ma", "il", "lo", "uno", "di",
        )

        private fun normalize(s: String): String =
            java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
                .replace(Regex("\\p{Mn}+"), "")
                .replace(Regex("['’]"), "")
                .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
                .trim().replace(Regex("\\s+"), " ")

        private fun trailsOff(s: String): Boolean =
            normalize(s).substringAfterLast(' ') in TRAILING || s.trimEnd().endsWith(",")

        /**
         * Detects a trailing "hold on" cue and strips only that cue so any words spoken before it
         * are kept in the learner's turn.
         */
        internal fun stripHoldOn(text: String): Pair<String, Boolean> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return "" to false
            val norm = normalize(trimmed)
            val matched = HOLD_ON
                .filter { norm == it || norm.endsWith(" $it") }
                .maxByOrNull { it.length }
                ?: return trimmed to false
            if (norm == matched) return "" to true
            val dropWords = matched.split(' ').size
            val wordRuns = Regex("[\\p{L}\\p{N}]+(?:['’][\\p{L}\\p{N}]+)*").findAll(trimmed).toList()
            if (wordRuns.size <= dropWords) return "" to true
            val cutAt = wordRuns[wordRuns.size - dropWords].range.first
            val kept = trimmed.substring(0, cutAt).trimEnd { !it.isLetterOrDigit() }
            return kept to true
        }
    }
}

/**
 * Listens for the learner talking while the tutor speaks. Uses the voice-call microphone with
 * echo cancellation and noise suppression, learns how loud the tutor's own voice comes back
 * through the mic, and fires when something clearly louder lasts about a quarter of a second.
 */
private class BargeInDetector(private val onVoice: () -> Unit) {
    @Volatile private var activeToken: java.util.concurrent.atomic.AtomicBoolean? = null
    @Volatile private var currentRecord: AudioRecord? = null
    private var thread: Thread? = null
    private val main = Handler(Looper.getMainLooper())

    @SuppressLint("MissingPermission") // guarded by RECORD_AUDIO permission check in LiveVoice
    fun start() {
        if (activeToken?.get() == true) return
        val token = java.util.concurrent.atomic.AtomicBoolean(true)
        activeToken = token
        val previous = thread
        thread = Thread {
            // Wait for any stopping detector off the main thread so AudioRecord never overlaps.
            runCatching { previous?.join(250) }
            if (!token.get()) return@Thread
            val rate = 16_000
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, rate / 5 * 2))
            } catch (e: Exception) {
                token.set(false)
                return@Thread
            }
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                token.set(false)
                return@Thread
            }
            currentRecord = rec
            val aec = if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null
            val ns = if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null
            try {
                rec.startRecording()
                val frame = ShortArray(rate / 50) // 20 ms
                var frames = 0
                var loud = 0
                var echo = 0.0 // how loud the tutor's voice is through the mic
                while (token.get()) {
                    val n = rec.read(frame, 0, frame.size)
                    if (n <= 0) continue
                    var sum = 0.0
                    for (i in 0 until n) sum += frame[i].toDouble() * frame[i]
                    val rms = sqrt(sum / n)
                    frames++
                    if (frames <= CALIBRATION_FRAMES) {
                        echo = max(echo, rms)
                        continue
                    }
                    val threshold = max(FLOOR, echo * RATIO)
                    if (rms > threshold) loud++ else {
                        loud = max(0, loud - 1)
                        echo = max(echo * 0.995, rms) // follow the tutor's level, slowly
                    }
                    if (loud >= TRIGGER_FRAMES) {
                        token.set(false)
                        main.post(onVoice)
                    }
                }
            } catch (e: Exception) {
                token.set(false)
            } finally {
                if (currentRecord === rec) currentRecord = null
                runCatching { rec.stop() }
                rec.release()
                aec?.release()
                ns?.release()
            }
        }.apply {
            isDaemon = true
            name = "barge-in"
            start()
        }
    }

    /** Stops and frees the microphone without blocking the main thread. */
    fun stop() {
        activeToken?.set(false)
        activeToken = null
        runCatching { currentRecord?.stop() }
    }

    private companion object {
        const val CALIBRATION_FRAMES = 25 // 500 ms of the tutor speaking
        const val TRIGGER_FRAMES = 14 // about 300 ms of the learner's voice
        const val FLOOR = 1100.0
        const val RATIO = 3.5
    }
}
