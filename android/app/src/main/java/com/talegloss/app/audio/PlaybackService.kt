package com.talegloss.app.audio

import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.talegloss.app.MainActivity
import com.talegloss.app.R
import com.talegloss.app.data.AccountRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import okhttp3.Call
import okhttp3.OkHttpClient

/** Keeps narration playing in the background, with lock-screen and notification controls. */
@AndroidEntryPoint
class PlaybackService : MediaSessionService() {
    @Inject lateinit var account: AccountRepository
    private var session: MediaSession? = null

    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    override fun onCreate() {
        super.onCreate()
        // Audio files are private to the account, so they load through the signed-in client.
        val fallback = OkHttpClient()
        val callFactory = Call.Factory { request ->
            (account.filesBlocking()?.http ?: fallback).newCall(request)
        }
        // Downloaded chapters play from the phone, the rest from the server.
        val sources = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(callFactory))
        val player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(sources))
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_SPEECH).build(),
                true, // pause for calls and other apps' audio
            )
            .setHandleAudioBecomingNoisy(true) // pause when headphones are unplugged
            .setWakeMode(C.WAKE_MODE_NETWORK) // keep streaming with the screen off
            .build()
        val open = android.app.PendingIntent.getActivity(
            this,
            0,
            MainActivity.openPlaying(this),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
        )
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_notification) })
        session = MediaSession.Builder(this, player)
            .setSessionActivity(open)
            .setBitmapLoader(CacheBitmapLoader(DataSourceBitmapLoader.Builder(this).setDataSourceFactory(sources).build()))
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
