package com.talegloss.app.audio

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** Records short practice clips as AAC/M4A and plays them back. Clips live in the cache only. */
@Singleton
class Recorder @Inject constructor(@ApplicationContext private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var player: MediaPlayer? = null
    private var startedAt = 0L
    val file: File get() = File(context.cacheDir, "practice.m4a")

    /** Starts a new clip. [onFull] runs if it reaches the longest a clip can be, a minute. */
    fun start(onFull: () -> Unit = {}) {
        stop()
        stopPlayback()
        file.delete()
        // MediaRecorder(Context) is Android 12+; older versions only have the deprecated constructor.
        val fresh = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        try {
            fresh.apply {
                setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44100)
                setAudioEncodingBitRate(96_000)
                setAudioChannels(1)
                setMaxDuration(60_000)
                setOnInfoListener { _, what, _ -> if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onFull() }
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = fresh
            startedAt = System.currentTimeMillis()
        } catch (e: Exception) {
            runCatching { fresh.release() }
            file.delete()
            throw e
        }
    }

    /** Stops recording. Returns the clip length in milliseconds, or 0 if nothing usable was recorded. */
    fun stop(): Long {
        val r = recorder ?: return 0
        recorder = null
        return try {
            r.stop()
            System.currentTimeMillis() - startedAt
        } catch (e: RuntimeException) {
            file.delete() // stop() throws when no audio was captured
            0
        } finally {
            r.release()
        }
    }

    fun play() {
        if (!file.exists()) return
        stopPlayback()
        val mp = MediaPlayer()
        try {
            mp.apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stopPlayback() }
                setOnErrorListener { _, _, _ ->
                    stopPlayback()
                    true
                }
                prepare()
                start()
            }
            player = mp
        } catch (e: Exception) {
            runCatching { mp.release() }
            throw e
        }
    }

    fun stopPlayback() {
        player?.release()
        player = null
    }

    fun discard() {
        stop()
        stopPlayback()
        file.delete()
    }
}
