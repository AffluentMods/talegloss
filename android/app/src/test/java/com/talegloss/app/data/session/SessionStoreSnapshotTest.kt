package com.talegloss.app.data.session

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private class InMemoryPreferencesStore : DataStore<Preferences> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        mutex.withLock {
            val next = transform(state.value)
            state.value = next
            next
        }
}

class SessionStoreSnapshotTest {

    @Test
    fun authoritativeReadAndSingleWriterSnapshotNeverResurrectClearedTokens() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val store = SessionStore(InMemoryPreferencesStore(), scope)

            store.setServer("https://talegloss.home.lan/")
            store.setTokens("access-1", "refresh-1")
            assertEquals("access-1", store.currentBlocking().accessToken)

            // Capture an older emission before rotation/sign-out to ensure no collector can write back stale state.
            val staleEmission = store.session.first()
            assertEquals("access-1", staleEmission.accessToken)

            // Rotate tokens, then sign out; authoritative read and UI snapshot must both stay cleared.
            store.setTokens("access-2", "refresh-2")
            store.clearTokens()

            val blocking = store.currentBlocking()
            assertNull(blocking.accessToken)
            assertNull(blocking.refreshToken)
            assertFalse(blocking.signedIn)
            assertEquals("https://talegloss.home.lan/", blocking.serverUrl)

            val snapshot = store.latest.filterNotNull().first { !it.signedIn }
            assertNull(snapshot.accessToken)
            assertNull(snapshot.refreshToken)
            assertEquals("https://talegloss.home.lan/", store.currentServerUrlNonBlocking())
        } finally {
            scope.cancel()
        }
    }
}
