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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
class SessionStore @Inject constructor(@ApplicationContext context: Context) {
    private val store = context.sessionDataStore
    @Volatile private var cached: Session? = null

    val session: Flow<Session> = store.data.map {
        Session(it[SERVER_URL], it[ACCESS_TOKEN], it[REFRESH_TOKEN], it[CLIENT_CERT_ALIAS]).also { s -> cached = s }
    }

    suspend fun current(): Session = session.first()

    /** For OkHttp's interceptor/authenticator and synchronous URL builders. Avoids DataStore I/O once loaded. */
    fun currentBlocking(): Session = cached ?: runBlocking { current() }

    suspend fun setServer(url: String) {
        val prefs = store.edit { it[SERVER_URL] = url }
        cached = Session(prefs[SERVER_URL], prefs[ACCESS_TOKEN], prefs[REFRESH_TOKEN], prefs[CLIENT_CERT_ALIAS])
    }

    suspend fun setClientCertAlias(alias: String?) {
        val prefs = store.edit {
            val cleaned = alias?.trim()?.takeIf { value -> value.isNotEmpty() }
            if (cleaned == null) it.remove(CLIENT_CERT_ALIAS) else it[CLIENT_CERT_ALIAS] = cleaned
        }
        cached = Session(prefs[SERVER_URL], prefs[ACCESS_TOKEN], prefs[REFRESH_TOKEN], prefs[CLIENT_CERT_ALIAS])
    }

    suspend fun setTokens(access: String, refresh: String) {
        val prefs = store.edit {
            it[ACCESS_TOKEN] = access
            it[REFRESH_TOKEN] = refresh
        }
        cached = Session(prefs[SERVER_URL], prefs[ACCESS_TOKEN], prefs[REFRESH_TOKEN], prefs[CLIENT_CERT_ALIAS])
    }

    fun setTokensBlocking(access: String, refresh: String) = runBlocking { setTokens(access, refresh) }

    suspend fun clearTokens() {
        val prefs = store.edit {
            it.remove(ACCESS_TOKEN)
            it.remove(REFRESH_TOKEN)
        }
        cached = Session(prefs[SERVER_URL], prefs[ACCESS_TOKEN], prefs[REFRESH_TOKEN], prefs[CLIENT_CERT_ALIAS])
    }

    fun clearTokensBlocking() = runBlocking { clearTokens() }

    private companion object {
        val SERVER_URL = stringPreferencesKey("server_url")
        val ACCESS_TOKEN = stringPreferencesKey("access_token")
        val REFRESH_TOKEN = stringPreferencesKey("refresh_token")
        val CLIENT_CERT_ALIAS = stringPreferencesKey("client_cert_alias")
    }
}
