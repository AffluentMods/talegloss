package com.talegloss.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.imageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import com.talegloss.app.data.AccountRepository
import com.talegloss.app.widget.TodayWidgetUpdater
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import okhttp3.Call
import okhttp3.OkHttpClient

@HiltAndroidApp
class TaleGlossApp : Application(), SingletonImageLoader.Factory {
    @Inject lateinit var account: AccountRepository
    @Inject lateinit var widget: TodayWidgetUpdater

    override fun onCreate() {
        super.onCreate()
        account.onSignOut {
            // Covers and pictures of the account that just left.
            imageLoader.memoryCache?.clear()
            imageLoader.diskCache?.clear()
            widget.refresh()
        }
    }

    private val fallback by lazy { OkHttpClient() }

    /** Images load through the signed-in client, so book covers and illustrations carry the token. */
    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context)
            .components {
                add(
                    OkHttpNetworkFetcherFactory(
                        callFactory = {
                            // Resolve per request so sign-in, server switches, and client-cert changes take effect.
                            Call.Factory { request ->
                                (account.filesBlocking()?.http ?: fallback).newCall(request)
                            }
                        },
                    ),
                )
            }
            .crossfade(true)
            .build()
}
