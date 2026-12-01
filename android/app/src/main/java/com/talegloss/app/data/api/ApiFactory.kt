package com.talegloss.app.data.api

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

val ApiJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Normalises what the user typed into a base URL Retrofit accepts. */
fun normalizeServerUrl(input: String): String {
    var url = input.trim()
    if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
    return url.trimEnd('/') + "/"
}

object ApiFactory {
    fun client(tokens: TokenSource, refreshApi: () -> RefreshApi): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS) // book generation and tutoring can be slow
            .addInterceptor(AuthInterceptor(tokens))
            .authenticator(TokenAuthenticator(tokens, refreshApi))
            .build()

    fun retrofit(baseUrl: String, client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
            .build()

    /** An API for one server address, with token handling wired in. */
    fun create(baseUrl: String, tokens: TokenSource): TaleGlossApi {
        val plain = retrofit(baseUrl, OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).build())
        val refreshApi = plain.create(RefreshApi::class.java)
        return retrofit(baseUrl, client(tokens) { refreshApi }).create(TaleGlossApi::class.java)
    }
}
