package com.talegloss.app.audio

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The ears and voice of a live conversation: the phone's speech recognizer hears the learner
 * (with a live transcript and end-of-speech detection), and text-to-speech says the tutor's reply
 * one sentence at a time as it streams in. Create on the main thread; call [release] when done.
 */
class LiveVoice(context: Context, private val languageTag: String) {

    interface Listener {
        /** The learner stopped talking; [text] is what was heard (empty if nothing was). */
        fun onHeard(text: String)

        /** Everything queued has been spoken. */
        fun onSpokenAll()
    }

    var listener: Listener? = null

    private val main = Handler(Looper.getMainLooper())
    private val appContext = context.applicationContext

    private val _partial = MutableStateFlow("")
    /** What the recognizer has heard so far in the current utterance. */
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

    private var recognizer: SpeechRecognizer? = null
    private val pending = AtomicInteger(0)
    private var ttsReady = false
    private val waiting = mutableListOf<String>()
    private var rate = 0.95f

    private val tts: TextToSpeech = TextToSpeech(appContext) { status ->
        main.post {
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts.language = Locale.forLanguageTag(languageTag)
                tts.setOnUtteranceProgressListener(progress)
                waiting.forEach(::say)
                waiting.clear()
            }
        }
    }

    private val progress = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            main.post { _speaking.value = true }
        }

        override fun onDone(utteranceId: String?) = finished()

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) = finished()

        override fun onStop(utteranceId: String?, interrupted: Boolean) = finished()

        private fun finished() {
            if (pending.decrementAndGet() <= 0) {
                pending.set(0)
                main.post {
                    _speaking.value = false
                    listener?.onSpokenAll()
                }
            }
        }
    }

    /** True when the device has a voice installed for the language. */
    fun hasVoice(): Boolean =
        ttsReady && tts.isLanguageAvailable(Locale.forLanguageTag(languageTag)) >= TextToSpeech.LANG_AVAILABLE

    fun setSlow(slow: Boolean) {
        rate = if (slow) 0.75f else 0.95f
    }

    /** Queues a sentence to be spoken after anything already queued. */
    fun say(sentence: String) {
        val text = sentence.replace("́", "").trim() // stress marks are for reading only
        if (text.isEmpty()) return
        if (!ttsReady) {
            waiting += text
            return
        }
        pending.incrementAndGet()
        _speaking.value = true
        tts.setSpeechRate(rate)
        tts.speak(text, TextToSpeech.QUEUE_ADD, Bundle(), "u${System.nanoTime()}")
    }

    /** Stops speaking at once and drops anything queued. */
    fun stopSpeaking() {
        waiting.clear()
        pending.set(0)
        tts.stop()
        _speaking.value = false
    }

    /** Starts listening for one utterance; [Listener.onHeard] fires when the learner stops. */
    fun listen() {
        if (!canListen) return
        stopSpeaking()
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(appContext).also {
            it.setRecognitionListener(recognition)
            recognizer = it
        }
        _partial.value = ""
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            // Learners pause to think; give them a moment before ending the turn.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1600L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1200L)
        _listening.value = true
        r.startListening(intent)
    }

    /** Ends the utterance now; what was heard so far is delivered. */
    fun stopListening() {
        recognizer?.stopListening()
    }

    /** Abandons the utterance without delivering it. */
    fun cancelListening() {
        recognizer?.cancel()
        _listening.value = false
        _level.value = 0f
    }

    fun release() {
        listener = null
        recognizer?.destroy()
        recognizer = null
        tts.stop()
        tts.shutdown()
    }

    private val recognition = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) {
            // Roughly -2 (silence) to 10 (loud speech).
            _level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            best(partialResults)?.let { _partial.value = it }
        }

        override fun onEndOfSpeech() {
            _level.value = 0f
        }

        override fun onResults(results: Bundle?) {
            val text = best(results) ?: _partial.value
            done(text)
        }

        override fun onError(error: Int) {
            // No match and timeouts mean nothing was said: deliver whatever was heard (maybe nothing).
            done(_partial.value)
        }

        private fun done(text: String) {
            _listening.value = false
            _level.value = 0f
            _partial.value = text
            listener?.onHeard(text.trim())
        }

        private fun best(b: Bundle?): String? =
            b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }
    }
}

/**
 * Cuts streamed text into sentences as soon as each one is complete, so speech can start before
 * the whole reply has arrived. Handles Latin and CJK sentence punctuation.
 */
class SentenceBuffer {
    private val buffer = StringBuilder()
    private val enders = setOf('.', '!', '?', '…', '。', '！', '？')

    /** Adds text and returns the sentences it completed. */
    fun add(text: String): List<String> {
        buffer.append(text)
        val out = mutableListOf<String>()
        var start = 0
        var i = 0
        while (i < buffer.length) {
            val c = buffer[i]
            if (c in enders) {
                var end = i + 1
                while (end < buffer.length && (buffer[end] in enders || buffer[end] in "\"'”»)")) end++
                // Latin sentences end at punctuation followed by a space; CJK ones at the mark itself.
                val cjk = c in "。！？"
                if (cjk || (end < buffer.length && buffer[end].isWhitespace())) {
                    out += buffer.substring(start, end).trim()
                    start = end
                    i = end
                    continue
                }
            }
            i++
        }
        buffer.delete(0, start)
        return out.filter { it.isNotEmpty() }
    }

    /** Whatever is left once the reply is complete. */
    fun flush(): String = buffer.toString().trim().also { buffer.clear() }
}
