package com.talegloss.app.data.api

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class TokenAuthenticatorTest {
    private lateinit var server: MockWebServer

    private class FakeTokens(var access: String?, var refresh: String?) : TokenSource {
        override fun accessToken() = access
        override fun refreshToken() = refresh
        override fun save(access: String, refresh: String) {
            this.access = access
            this.refresh = refresh
        }
        override fun clear() {
            access = null
            refresh = null
        }
    }

    @Before fun start() {
        server = MockWebServer()
        server.start()
    }

    @After fun stop() = server.close()

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private val tokensJson = """{"access_token":"new-access","refresh_token":"new-refresh","expires_in":900}"""
    private val healthJson = """{"status":"ok","version":"x","database":true,"claude_configured":false}"""

    @Test fun refreshesOnceAndRetriesWithNewToken() = runTest {
        server.enqueue(json(401, """{"detail":"Not signed in"}"""))
        server.enqueue(json(200, tokensJson))
        server.enqueue(json(200, healthJson))
        val tokens = FakeTokens("old-access", "old-refresh")

        val api = ApiFactory.create(server.url("/").toString(), tokens)
        assertEquals("ok", api.health().status)

        assertEquals("Bearer old-access", server.takeRequest().headers["Authorization"])
        val refresh = server.takeRequest()
        assertEquals("/api/auth/refresh", refresh.url.encodedPath)
        assertEquals("Bearer new-access", server.takeRequest().headers["Authorization"])
        assertEquals("new-refresh", tokens.refresh)
    }

    @Test fun failedRefreshClearsSession() = runTest {
        server.enqueue(json(401, """{"detail":"Not signed in"}"""))
        server.enqueue(json(401, """{"detail":"Session expired"}"""))
        val tokens = FakeTokens("old-access", "old-refresh")

        val api = ApiFactory.create(server.url("/").toString(), tokens)
        val result = runCatching { api.health() }

        assertEquals(true, result.isFailure)
        assertNull(tokens.refresh)
        assertNull(tokens.access)
    }

    @Test fun normalizesServerUrls() {
        assertEquals("https://talegloss.home.lan/", normalizeServerUrl(" talegloss.home.lan/ "))
        assertEquals("http://192.168.1.20:8095/", normalizeServerUrl("http://192.168.1.20:8095"))
    }
}
