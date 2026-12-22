package app.shixu.core.network

import okhttp3.Call
import okhttp3.Request

data class RequestSession(val generation: Long)

/** Bind before OkHttp queues the request, so delayed work cannot adopt another account. */
class SessionBoundCallFactory(private val delegate: Call.Factory, private val tokenStore: TokenStore) : Call.Factory {
    override fun newCall(request: Request): Call {
        val bound = if (isPublicAuthPath(request.url.encodedPath)) request else request.newBuilder()
            .tag(RequestSession::class.java, request.tag(RequestSession::class.java) ?: RequestSession(tokenStore.snapshot().generation)).build()
        return delegate.newCall(bound)
    }
}

internal fun isPublicAuthPath(path: String): Boolean = setOf(
    "/api/v1/health", "/api/v1/auth/login", "/api/v1/auth/register", "/api/v1/auth/registration-code", "/api/v1/auth/password-reset-code", "/api/v1/auth/password-reset", "/api/v1/auth/refresh",
).any { path.endsWith(it) }
