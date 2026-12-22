package com.talegloss.app.data

import android.os.Build
import com.talegloss.app.data.api.ApiFactory
import com.talegloss.app.data.api.ApiHandle
import com.talegloss.app.data.api.ApiJson
import com.talegloss.app.data.api.ClientCertException
import com.talegloss.app.data.api.ClientCertProvider
import com.talegloss.app.data.api.ErrorDto
import com.talegloss.app.data.api.LanguageInfoDto
import com.talegloss.app.data.api.LoginRequestDto
import com.talegloss.app.data.api.MeDto
import com.talegloss.app.data.api.PreferencesUpdateDto
import com.talegloss.app.data.api.ProfileUpdateDto
import com.talegloss.app.data.api.RefreshRequestDto
import com.talegloss.app.data.api.SetupRequestDto
import com.talegloss.app.data.api.TaleGlossApi
import com.talegloss.app.data.api.TokenSource
import com.talegloss.app.data.api.TokensDto
import com.talegloss.app.data.api.UsageDto
import com.talegloss.app.data.api.classifySslError
import com.talegloss.app.data.api.language
import com.talegloss.app.data.api.normalizeServerUrl
import com.talegloss.app.data.session.Session
import com.talegloss.app.data.session.SessionStore
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException

/** A failure worth showing to the user, already phrased for them. */
class UserFacingException(message: String, cause: Throwable? = null) : Exception(message, cause)

@Singleton
class AccountRepository @Inject constructor(
    private val store: SessionStore,
    private val certProvider: ClientCertProvider,
) {

    private val tokens = object : TokenSource {
        override fun accessToken() = store.currentBlocking().accessToken
        override fun refreshToken() = store.currentBlocking().refreshToken
        override fun save(access: String, refresh: String) = store.setTokensBlocking(access, refresh)
        override fun clear() = store.clearTokensBlocking()
    }

    @Volatile private var cached: ApiHandle? = null
    private val handleLock = Any()

    val session: Flow<Session> = store.session

    private val _me = MutableStateFlow<MeDto?>(null)

    /** The signed-in learner, kept current by every call that changes it. Null until first loaded. */
    val profile: StateFlow<MeDto?> = _me.asStateFlow()

    private val _catalog = MutableStateFlow<List<LanguageInfoDto>>(emptyList())

    /** Every language the server supports. */
    val catalog: StateFlow<List<LanguageInfoDto>> = _catalog.asStateFlow()

    private fun handleFor(url: String, certAlias: String?): ApiHandle {
        cached?.let { if (it.baseUrl == url && it.clientCertAlias == certAlias) return it }
        return synchronized(handleLock) {
            cached?.let { if (it.baseUrl == url && it.clientCertAlias == certAlias) return@synchronized it }
            val old = cached
            ApiFactory.handle(url, tokens, certAlias, certProvider).also {
                cached = it
                old?.http?.connectionPool?.evictAll()
            }
        }
    }

    private fun apiFor(url: String, certAlias: String?): TaleGlossApi = handleFor(url, certAlias).api

    /** Authenticated client and base URL for loading files (covers, illustrations, audio). */
    suspend fun files(): ApiHandle? {
        val s = store.current()
        return s.serverUrl?.let { handleFor(it, s.clientCertAlias) }
    }

    fun filesBlocking(): ApiHandle? {
        val s = store.currentBlocking()
        return s.serverUrl?.let { handleFor(it, s.clientCertAlias) }
    }

    /** Non-blocking base URL from the single-writer session snapshot, for Compose UI URL builders. */
    fun cachedBaseUrl(): String? = store.currentServerUrlNonBlocking() ?: cached?.baseUrl

    /** Saves or clears the optional mTLS client certificate alias and rebuilds the HTTP client. */
    suspend fun setClientCertAlias(alias: String?) {
        store.setClientCertAlias(alias)
        val old = synchronized(handleLock) {
            cached.also { cached = null }
        }
        old?.http?.connectionPool?.evictAll()
    }

    private suspend fun api(): TaleGlossApi {
        val s = store.current()
        val url = s.serverUrl ?: throw UserFacingException("No server set")
        return apiFor(url, s.clientCertAlias)
    }

    /** Checks the address and reports whether the server still needs its owner account. */
    suspend fun connect(rawUrl: String): Boolean {
        if (rawUrl.isBlank()) throw UserFacingException("Enter your server's address.")
        val url = normalizeServerUrl(rawUrl)
        if (url.toHttpUrlOrNull() == null) {
            throw UserFacingException("That doesn't look like a web address. It should be like https://talegloss.example")
        }
        val certAlias = store.current().clientCertAlias
        val api = try {
            apiFor(url, certAlias)
        } catch (e: IllegalArgumentException) {
            throw UserFacingException("That doesn't look like a web address. It should be like https://talegloss.example", e)
        }
        val status = call { api.setupStatus() }
        store.setServer(url)
        return status.setupRequired
    }

    suspend fun setup(username: String, displayName: String, password: String, languages: List<String>, levels: Map<String, String>, setupCode: String) {
        val t = call {
            api().setup(
                SetupRequestDto(username, password, displayName, deviceName(), languages.ifEmpty { listOf("es-MX") }, levels, setupCode.trim()),
            )
        }
        save(t)
    }

    suspend fun login(username: String, password: String) {
        val t = call { api().login(LoginRequestDto(username, password, deviceName())) }
        save(t)
    }

    suspend fun logout() {
        val refresh = store.current().refreshToken
        if (refresh != null) runCatching { api().logout(RefreshRequestDto(refresh)) }
        store.clearTokens()
        _me.value = null
    }

    suspend fun me(): MeDto = call { api().me() }.also { _me.value = it }

    suspend fun languages(): List<LanguageInfoDto> =
        _catalog.value.ifEmpty { call { api().languages() }.also { _catalog.value = it } }

    suspend fun usage(): UsageDto = call { api().usage() }

    suspend fun setLevel(code: String, level: String): MeDto =
        call { api().updateLanguage(code, ProfileUpdateDto(cefrLevel = level)) }.also { _me.value = it }

    suspend fun setCurrentLanguage(code: String): MeDto =
        call { api().updatePreferences(PreferencesUpdateDto(currentLanguage = code)) }.also { _me.value = it }

    /** Starts learning a language (or brings one back) and switches to it. */
    suspend fun addLanguage(code: String, level: String): MeDto {
        call { api().updateLanguage(code, ProfileUpdateDto(cefrLevel = level, active = true)) }
        return setCurrentLanguage(code)
    }

    /** Hides a language from the switcher. Its words, books and progress stay on the server. */
    suspend fun removeLanguage(code: String): MeDto {
        var me = call { api().updateLanguage(code, ProfileUpdateDto(active = false)) }.also { _me.value = it }
        if (me.currentLanguage == code) {
            me.languages.firstOrNull { it.active && it.language != code }?.let { me = setCurrentLanguage(it.language) }
        }
        return me
    }

    /** Undoes [removeLanguage]: shows the language again and, if it was current, switches back. */
    suspend fun restoreLanguage(code: String, makeCurrent: Boolean): MeDto {
        val me = call { api().updateLanguage(code, ProfileUpdateDto(active = true)) }.also { _me.value = it }
        return if (makeCurrent) setCurrentLanguage(code) else me
    }

    suspend fun setMemorySettings(remember: Boolean? = null, autoCards: Boolean? = null): MeDto =
        call { api().updatePreferences(PreferencesUpdateDto(remember = remember, autoCards = autoCards)) }.also { _me.value = it }

    suspend fun setBudget(usd: String): MeDto =
        call { api().updatePreferences(PreferencesUpdateDto(monthlyBudgetUsd = usd)) }.also { _me.value = it }

    /** Runs a call against the signed-in server with the same error handling as everything else. */
    suspend fun <T> request(block: suspend TaleGlossApi.() -> T): T = call { api().block() }

    suspend fun currentLanguage(): String? =
        _me.value?.language ?: runCatching { me().language }.getOrNull()

    private suspend fun save(t: TokensDto) = store.setTokens(t.accessToken, t.refreshToken)

    private fun deviceName() = "${Build.MANUFACTURER} ${Build.MODEL}".take(100)

    private suspend fun <T> call(block: suspend () -> T): T = try {
        block()
    } catch (e: HttpException) {
        if (e.code() == 401) {
            val s = store.current()
            if (s.refreshToken == null || s.accessToken == null) store.clearTokens()
        }
        throw UserFacingException(httpMessage(e), e)
    } catch (e: ClientCertException) {
        throw UserFacingException(
            e.message ?: "The selected client certificate is missing or was removed. Choose it again in settings.",
            e,
        )
    } catch (e: SSLException) {
        val hasClientCert = !store.current().clientCertAlias.isNullOrBlank()
        val keyManager = cached?.keyManager
        val loadError = keyManager?.lastLoadError
        // Drop cached key material so if the cert was replaced under the same alias, the next try reloads it.
        keyManager?.invalidate()
        throw UserFacingException(
            classifySslError(e, hasClientCert, loadError),
            e,
        )
    } catch (e: IOException) {
        throw UserFacingException("Can't reach the server. Check the address and that you're on your home network.", e)
    }

    private fun httpMessage(e: HttpException): String {
        val body = runCatching { e.response()?.errorBody()?.string() }.getOrNull()
        val detail = body?.let { runCatching { ApiJson.decodeFromString<ErrorDto>(it).detail }.getOrNull() }
        val text = (detail as? JsonPrimitive)?.takeIf { it.isString }?.jsonPrimitive?.content
        return when {
            text != null -> text
            e.code() == 422 -> "Please check the fields and try again."
            e.code() == 401 -> "Signed out. Sign in again."
            else -> "Server error (${e.code()})."
        }
    }
}
