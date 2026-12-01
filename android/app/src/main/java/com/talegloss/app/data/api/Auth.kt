package com.talegloss.app.data.api

import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route

/** Reads and writes tokens. Implemented by SessionStore in the app and by fakes in tests. */
interface TokenSource {
    fun accessToken(): String?
    fun refreshToken(): String?
    fun save(access: String, refresh: String)
    fun clear()
}

private const val AUTH = "Authorization"

class AuthInterceptor(private val tokens: TokenSource) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = tokens.accessToken()
        val request = if (token != null && chain.request().header(AUTH) == null) {
            chain.request().newBuilder().header(AUTH, "Bearer $token").build()
        } else {
            chain.request()
        }
        return chain.proceed(request)
    }
}

/**
 * On a 401, trades the refresh token for a new pair once and retries. If the refresh fails the
 * session is cleared and the 401 reaches the caller, which sends the user back to sign-in.
 */
class TokenAuthenticator(
    private val tokens: TokenSource,
    private val refreshApi: () -> RefreshApi,
) : Authenticator {
    private val lock = Any()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.url.encodedPath.endsWith("/api/auth/refresh")) return null
        if (priorResponses(response) >= 2) return null
        val sentWith = response.request.header(AUTH)?.removePrefix("Bearer ")

        synchronized(lock) {
            // Another request may already have refreshed while this one waited.
            val current = tokens.accessToken()
            if (current != null && current != sentWith) return withToken(response.request, current)

            val refresh = tokens.refreshToken() ?: return null
            val result = runCatching { refreshApi().refresh(RefreshRequestDto(refresh)).execute() }.getOrNull()
            val body = result?.body()
            if (result == null || !result.isSuccessful || body == null) {
                if (result != null && result.code() == 401) tokens.clear()
                return null
            }
            tokens.save(body.accessToken, body.refreshToken)
            return withToken(response.request, body.accessToken)
        }
    }

    private fun withToken(request: Request, token: String) =
        request.newBuilder().header(AUTH, "Bearer $token").build()

    private fun priorResponses(response: Response): Int {
        var count = 0
        var r = response.priorResponse
        while (r != null) {
            count++
            r = r.priorResponse
        }
        return count
    }
}
