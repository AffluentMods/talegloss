package com.talegloss.app.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton

/** The phone's sound, taken for talking or recording and given back afterwards. */
interface VoiceFocus {
    /**
     * Pauses the book being narrated and any other app's sound. [onLost] runs when something
     * else takes the sound: a call, an alarm, or the phone's own speech recognizer.
     */
    fun take(onLost: () -> Unit)

    fun release()
}

@Singleton
class PhoneVoiceFocus @Inject constructor(
    @ApplicationContext context: Context,
    private val player: Player,
) : VoiceFocus {
    private val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var held: AudioFocusRequest? = null
    private var lost: () -> Unit = {}

    override fun take(onLost: () -> Unit) {
        lost = onLost
        // Paused outright, so the story doesn't start again by itself when the talk ends.
        player.pause()
        if (held != null) return
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setOnAudioFocusChangeListener(
                { change ->
                    if (change == AudioManager.AUDIOFOCUS_LOSS) release()
                    if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) lost()
                },
                Handler(Looper.getMainLooper()),
            )
            .build()
        if (manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) held = request
    }

    override fun release() {
        held?.let(manager::abandonAudioFocusRequest)
        held = null
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceFocusModule {
    @Binds
    abstract fun bindVoiceFocus(impl: PhoneVoiceFocus): VoiceFocus
}
