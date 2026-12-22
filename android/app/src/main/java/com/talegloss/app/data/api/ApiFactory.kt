package com.talegloss.app.data.api

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

/** Said when an address starts with http://: the app never sends a password or a token unencrypted. */
const val plainHttpMessage = "That address starts with http://, which isn't encrypted. TaleGloss only connects over https. Use your server's https:// address."

/** Why [address] can't be used, or null. Debug builds may reach the computer an emulator runs on. */
internal fun plainHttpProblem(address: String): String? {
    val url = normalizeServerUrl(address).toHttpUrlOrNull() ?: return null
    return if (url.isHttps || url.host in setOf("10.0.2.2", "localhost")) null else plainHttpMessage
}

data class ApiHandle(
    val baseUrl: String,
    val api: TaleGlossApi,
    val http: OkHttpClient,
    val clientCertAlias: String? = null,
    val keyManager: SingleAliasKeyManager? = null,
)

object ApiFactory {
    fun client(
        tokens: TokenSource,
        refreshApi: () -> RefreshApi,
        clientCertAlias: String? = null,
        certProvider: ClientCertProvider? = null,
    ): OkHttpClient = clientWithKeyManager(tokens, refreshApi, clientCertAlias, certProvider).first

    internal fun clientWithKeyManager(
        tokens: TokenSource,
        refreshApi: () -> RefreshApi,
        clientCertAlias: String? = null,
        certProvider: ClientCertProvider? = null,
        configuredTls: ClientTls.ConfiguredTls? = null,
    ): Pair<OkHttpClient, SingleAliasKeyManager?> {
        val builder = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS) // book generation and tutoring can be slow
            .writeTimeout(120, TimeUnit.SECONDS) // book uploads
            .addInterceptor(AuthInterceptor(tokens))
            .addInterceptor { chain ->
                // Streaks and the daily goal follow the phone's local day.
                chain.proceed(chain.request().newBuilder().header("X-Timezone", java.util.TimeZone.getDefault().id).build())
            }
            .authenticator(TokenAuthenticator(tokens, refreshApi))
        val tls = configuredTls ?: ClientTls.create(clientCertAlias, certProvider)
        if (tls != null) builder.sslSocketFactory(tls.socketFactory, tls.trustManager)
        return builder.build() to tls?.keyManager
    }

    fun retrofit(baseUrl: String, client: OkHttpClient): Retrofit =
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
            .build()

    /** An API for one server address, with token handling wired in. */
    fun create(
        baseUrl: String,
        tokens: TokenSource,
        clientCertAlias: String? = null,
        certProvider: ClientCertProvider? = null,
    ): TaleGlossApi = handle(baseUrl, tokens, clientCertAlias, certProvider).api

    /** The API plus its authenticated HTTP client, which also loads book images and audio. */
    fun handle(
        baseUrl: String,
        tokens: TokenSource,
        clientCertAlias: String? = null,
        certProvider: ClientCertProvider? = null,
    ): ApiHandle {
        // Share one SingleAliasKeyManager across both RefreshApi and the main client so cert load errors stay visible.
        val tls = ClientTls.create(clientCertAlias, certProvider)
        val plainBuilder = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS)
        if (tls != null) plainBuilder.sslSocketFactory(tls.socketFactory, tls.trustManager)
        val plain = retrofit(baseUrl, plainBuilder.build())
        val refreshApi = plain.create(RefreshApi::class.java)
        val (http, keyManager) = clientWithKeyManager(tokens, { refreshApi }, clientCertAlias, certProvider, tls)
        return ApiHandle(
            baseUrl = baseUrl,
            api = retrofit(baseUrl, http).create(TaleGlossApi::class.java),
            http = http,
            clientCertAlias = clientCertAlias,
            keyManager = keyManager,
        )
    }
}
