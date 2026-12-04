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

    fun start() {
        stopPlayback()
        file.delete()
        // MediaRecorder(Context) is Android 12+; older versions only have the deprecated constructor.
        val fresh = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        recorder = fresh.apply {
            setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioSamplingRate(44100)
            setAudioEncodingBitRate(96_000)
            setAudioChannels(1)
            setMaxDuration(60_000)
            setOutputFile(file.absolutePath)
            prepare()
            start()
        }
        startedAt = System.currentTimeMillis()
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
        player = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopPlayback() }
            prepare()
            start()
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
