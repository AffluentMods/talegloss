package com.talegloss.app.audio

import android.content.ComponentName
import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player as Media3Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlayerState(
    val itemId: String? = null, // "<bookId>/<chapter>"
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    val ended: Boolean = false,
    val error: String? = null,
)

/** Talks to [PlaybackService] through a MediaController and publishes position for highlighting. */
@Singleton
class Player @Inject constructor(@ApplicationContext private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val controllerMutex = Mutex()
    private var controller: MediaController? = null
    private var ticker: Job? = null
    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state

    private suspend fun controller(): MediaController = controllerMutex.withLock {
        controller?.takeIf { it.isConnected }?.let { return@withLock it }
        controller = null
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val c = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(c: MediaController) {
                    if (controller === c) {
                        controller = null
                        ticker?.cancel()
                        _state.update { it.copy(playing = false) }
                    }
                }
            })
            .buildAsync()
            .await()
        c.addListener(object : Media3Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _state.update { it.copy(playing = isPlaying, error = if (isPlaying) null else it.error) }
                if (isPlaying) startTicker() else publish()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                _state.update { it.copy(ended = playbackState == Media3Player.STATE_ENDED) }
                publish()
            }

            override fun onPlayerError(error: PlaybackException) {
                _state.update { it.copy(playing = false, error = "Couldn't play audio. Check your connection and try again.") }
            }
        })
        controller = c
        c
    }

    private fun publish() {
        val c = controller ?: return
        _state.update { it.copy(positionMs = c.currentPosition, durationMs = c.duration.coerceAtLeast(0)) }
    }

    private fun startTicker() {
        if (ticker?.isActive == true) return
        ticker = scope.launch {
            while (isActive) {
                publish()
                if (controller?.isPlaying != true) break
                delay(100)
            }
        }
    }

    /** Loads a chapter's audio (if not already loaded) and starts at [startMs]. */
    fun play(itemId: String, url: String, title: String, subtitle: String, startMs: Long = 0) = scope.launch {
        val c = controller()
        if (c.currentMediaItem?.mediaId != itemId) {
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaId(itemId)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(subtitle).build())
                .build()
            c.setMediaItem(item, startMs)
            c.prepare()
            _state.update { it.copy(itemId = itemId, ended = false, error = null) }
        } else {
            c.seekTo(startMs)
            _state.update { it.copy(error = null) }
        }
        c.playbackParameters = PlaybackParameters(_state.value.speed)
        c.play()
    }

    fun pause() = scope.launch { controller?.pause() }
    fun resume() = scope.launch { controller?.play() }

    fun seekTo(ms: Long) = scope.launch {
        controller?.seekTo(ms.coerceAtLeast(0))
        publish()
    }

    fun setSpeed(speed: Float) = scope.launch {
        _state.update { it.copy(speed = speed) }
        controller?.playbackParameters = PlaybackParameters(speed)
    }

    fun stop() = scope.launch {
        controller?.stop()
        controller?.clearMediaItems()
        _state.update { PlayerState(speed = it.speed) }
    }
}
