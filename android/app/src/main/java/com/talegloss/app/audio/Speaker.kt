package com.talegloss.app.audio

import android.content.Context
import android.speech.tts.TextToSpeech
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Free, offline pronunciation of single words and short phrases through Android's TextToSpeech.
 * Book narration uses generated audio instead.
 */
@Singleton
class Speaker @Inject constructor(@ApplicationContext context: Context) {
    private var ready = false
    private val pending = mutableListOf<Pair<String, String>>()
    private val tts: TextToSpeech = TextToSpeech(context) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) pending.forEach { (t, l) -> speak(t, l) }
        pending.clear()
    }

    /** True if the device has a voice for this language. */
    fun supports(languageTag: String): Boolean =
        ready && tts.isLanguageAvailable(Locale.forLanguageTag(languageTag)) >= TextToSpeech.LANG_AVAILABLE

    fun speak(text: String, languageTag: String, slow: Boolean = false) {
        if (!ready) {
            pending += text to languageTag
            return
        }
        tts.language = Locale.forLanguageTag(languageTag)
        tts.setSpeechRate(if (slow) 0.6f else 0.95f)
        // Stress marks (Russian) are for reading only; some voices spell them out.
        val spoken = text.replace("́", "")
        tts.speak(spoken, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
    }
}
