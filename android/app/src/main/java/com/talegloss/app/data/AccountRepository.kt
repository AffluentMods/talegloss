package com.talegloss.app.data

import android.os.Build
import com.talegloss.app.data.api.ApiFactory
import com.talegloss.app.data.api.ApiHandle
import com.talegloss.app.data.api.ApiJson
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
import com.talegloss.app.data.api.normalizeServerUrl
import com.talegloss.app.data.session.Session
import com.talegloss.app.data.session.SessionStore
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLException
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.HttpException

/** A failure worth showing to the user, already phrased for them. */
class UserFacingException(message: String, cause: Throwable? = null) : Exception(message, cause)

@Singleton
class AccountRepository @Inject constructor(private val store: SessionStore) {

    private val tokens = object : TokenSource {
        override fun accessToken() = store.currentBlocking().accessToken
        override fun refreshToken() = store.currentBlocking().refreshToken
        override fun save(access: String, refresh: String) = store.setTokensBlocking(access, refresh)
        override fun clear() = store.clearTokensBlocking()
    }

    @Volatile private var cached: ApiHandle? = null

    val session: Flow<Session> = store.session

    private fun handleFor(url: String): ApiHandle {
        cached?.let { if (it.baseUrl == url) return it }
        return ApiFactory.handle(url, tokens).also { cached = it }
    }

    private fun apiFor(url: String): TaleGlossApi = handleFor(url).api

    /** Authenticated client and base URL for loading files (covers, illustrations, audio). */
    suspend fun files(): ApiHandle? = store.current().serverUrl?.let(::handleFor)

    fun filesBlocking(): ApiHandle? = store.currentBlocking().serverUrl?.let(::handleFor)

    private suspend fun api(): TaleGlossApi {
        val url = store.current().serverUrl ?: throw UserFacingException("No server set")
        return apiFor(url)
    }

    /** Checks the address and reports whether the server still needs its owner account. */
    suspend fun connect(rawUrl: String): Boolean {
        val url = normalizeServerUrl(rawUrl)
        val api = apiFor(url)
        val status = call { api.setupStatus() }
        store.setServer(url)
        return status.setupRequired
    }

    suspend fun setup(username: String, displayName: String, password: String) {
        val t = call { api().setup(SetupRequestDto(username, password, displayName, deviceName())) }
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
    }

    suspend fun me(): MeDto = call { api().me() }
    suspend fun languages(): List<LanguageInfoDto> = call { api().languages() }
    suspend fun usage(): UsageDto = call { api().usage() }

    suspend fun setLevel(code: String, level: String): MeDto =
        call { api().updateLanguage(code, ProfileUpdateDto(cefrLevel = level)) }

    suspend fun setCurrentLanguage(code: String): MeDto =
        call { api().updatePreferences(PreferencesUpdateDto(currentLanguage = code)) }

    /** Runs a call against the signed-in server with the same error handling as everything else. */
    suspend fun <T> request(block: suspend TaleGlossApi.() -> T): T = call { api().block() }

    suspend fun currentLanguage(): String? = runCatching { me().currentLanguage }.getOrNull()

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
    } catch (e: SSLException) {
        throw UserFacingException(
            "The server's certificate isn't trusted. Install your home CA certificate on this phone.", e,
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
