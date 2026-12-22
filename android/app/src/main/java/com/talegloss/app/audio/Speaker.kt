package com.talegloss.app.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import android.widget.Toast
import com.talegloss.app.R
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Free, offline pronunciation of single words and short phrases through Android's TextToSpeech.
 * Book narration uses generated audio instead. [open] starts the phone's voice and [tell] says
 * that it has none for a language.
 */
@Singleton
open class Speaker internal constructor(
    private val open: (TextToSpeech.OnInitListener) -> TextToSpeech,
    private val tell: (languageTag: String) -> Unit,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        open = { TextToSpeech(context, it) },
        tell = { tag ->
            val name = Locale.forLanguageTag(tag).getDisplayLanguage(Locale.ENGLISH)
            Toast.makeText(context, context.getString(R.string.voice_missing_toast, name), Toast.LENGTH_LONG).show()
        },
    ) {
        tts // starts now, so the first word is said without a wait
    }

    private val lock = Any()
    private var started: Boolean? = null
    private val pending = mutableListOf<Triple<String, String, Boolean>>()
    private val tts: TextToSpeech by lazy {
        open { status ->
            val queued = synchronized(lock) {
                started = status == TextToSpeech.SUCCESS
                pending.toList().also { pending.clear() }
            }
            // Only the latest is worth saying; the ones before it would be cut off anyway.
            queued.lastOrNull()?.let { (t, l, slow) -> speak(t, l, slow) }
        }
    }

    private val _missing = MutableStateFlow<Set<String>>(emptySet())

    /** Languages this phone was asked to say something in and has no voice for. */
    val missing: StateFlow<Set<String>> = _missing.asStateFlow()

    open fun speak(text: String, languageTag: String, slow: Boolean = false) {
        val engine = tts
        val ready = synchronized(lock) {
            if (started == null) pending += Triple(text, languageTag, slow)
            started
        } ?: return
        val locale = Locale.forLanguageTag(languageTag)
        if (!ready || engine.isLanguageAvailable(locale) < TextToSpeech.LANG_AVAILABLE) {
            _missing.value += languageTag
            tell(languageTag)
            return
        }
        _missing.value -= languageTag
        engine.language = locale
        engine.setSpeechRate(if (slow) 0.6f else 0.95f)
        // Stress marks (Russian) are for reading only; some voices spell them out.
        val spoken = text.replace("\u0301", "")
        engine.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
    }

    /** Stops at once, for example before the microphone opens. */
    open fun stop() {
        synchronized(lock) { pending.clear() }
        if (started == true) tts.stop()
    }
}
