package com.talegloss.app.data.session

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.runBlocking

private val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore("session")

data class Session(
    val serverUrl: String?,
    val accessToken: String?,
    val refreshToken: String?,
    val clientCertAlias: String? = null,
) {
    val signedIn: Boolean get() = serverUrl != null && refreshToken != null
}

/**
 * Server address and tokens, in app-private storage (not readable by other apps; excluded from
 * backups by allowBackup=false).
 */
@Singleton
class SessionStore internal constructor(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) {
    @Inject constructor(@ApplicationContext context: Context) : this(
        context.sessionDataStore,
        CoroutineScope(SupervisorJob() + Dispatchers.IO),
    )

    val session: Flow<Session> = store.data.map {
        Session(it[SERVER_URL], it[ACCESS_TOKEN], it[REFRESH_TOKEN], it[CLIENT_CERT_ALIAS])
    }

    /** Single-writer ordered snapshot from DataStore, for non-blocking UI URL resolution. */
    val latest: StateFlow<Session?> = session.stateIn(scope, SharingStarted.Eagerly, null)

    fun currentServerUrlNonBlocking(): String? = latest.value?.serverUrl

    suspend fun current(): Session = session.first()

    /** Authoritative read for OkHttp background threads (interceptor, authenticator, Coil/Media3 Call.Factory). */
    fun currentBlocking(): Session = runBlocking { current() }

    suspend fun setServer(url: String) {
        store.edit { it[SERVER_URL] = url }
    }

    suspend fun setClientCertAlias(alias: String?) {
        store.edit {
            val cleaned = alias?.trim()?.takeIf { value -> value.isNotEmpty() }
            if (cleaned == null) it.remove(CLIENT_CERT_ALIAS) else it[CLIENT_CERT_ALIAS] = cleaned
        }
    }

    suspend fun setTokens(access: String, refresh: String) {
        store.edit {
            it[ACCESS_TOKEN] = access
            it[REFRESH_TOKEN] = refresh
        }
    }

    fun setTokensBlocking(access: String, refresh: String) = runBlocking { setTokens(access, refresh) }

    /** Stores a renewed pair. A renewal that arrives after signing out is dropped, so it can't sign in again. */
    suspend fun rotateTokens(access: String, refresh: String) {
        store.edit {
            if (it[REFRESH_TOKEN] == null) return@edit
            it[ACCESS_TOKEN] = access
            it[REFRESH_TOKEN] = refresh
        }
    }

    fun rotateTokensBlocking(access: String, refresh: String) = runBlocking { rotateTokens(access, refresh) }

    suspend fun clearTokens() {
        store.edit {
            it.remove(ACCESS_TOKEN)
            it.remove(REFRESH_TOKEN)
        }
    }

    fun clearTokensBlocking() = runBlocking { clearTokens() }

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val CLIENT_CERT_ALIAS = stringPreferencesKey("client_cert_alias")
    }
}
