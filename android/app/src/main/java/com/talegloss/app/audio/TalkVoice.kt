package com.talegloss.app.audio

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/** Why the phone couldn't hear the learner, when it was more than silence. */
enum class ListenProblem {
    /** The recognizer needs the internet and couldn't reach it. */
    Network,

    /** The language can be recognized, but its download is missing. */
    NotDownloaded,

    /** This phone can't recognize the language at all. */
    Unsupported,

    /** The microphone isn't allowed. */
    Permission,

    /** Another app has the microphone or the recognizer. */
    Busy,

    /** Anything else. */
    Failed,
}

/** What a live conversation needs from the ears and voice. [LiveVoice] is the phone's; tests fake it. */
interface TalkVoice {
    var listener: LiveVoice.Listener?
    var speed: Speed
    var patienceMs: Long
    var bargeInEnabled: Boolean
    var listenInEnglish: Boolean
    val partial: StateFlow<String>
    val level: StateFlow<Float>
    val speaking: StateFlow<Boolean>
    val canListen: Boolean
    fun say(speech: Speech)
    fun stopSpeaking()
    fun listen()
    fun stopListening()
    fun cancelListening()
    fun release()
}

/** Opens the ears and voice for a language. */
open class TalkVoices internal constructor(private val open: (String) -> TalkVoice) {
    @Inject constructor(@ApplicationContext context: Context) : this({ LiveVoice(context, it) })

    fun open(language: String): TalkVoice = open.invoke(language)
}
