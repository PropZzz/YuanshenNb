package app.shixu.core.network

import app.shixu.core.network.generated.models.*
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.util.UUID

class SessionIsolationTest {
    private fun unauthorized(request: Request) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(401).message("Unauthorized")
        .body("""{"type":"https://shixu.app/errors/UNAUTHORIZED","title":"Unauthorized","status":401,"detail":"expired","code":"UNAUTHORIZED"}""".toResponseBody("application/problem+json".toMediaType())).build()

    @Test fun `late unauthorized mutation cannot replay with another login credentials`() {
        val store = InMemoryTokenStore().apply { saveTokens("account-a", "refresh-a") }
        val request = Request.Builder().url("http://localhost/api/v1/schedule/items")
            .header("Authorization", "Bearer account-a")
            .tag(RequestSession::class.java, RequestSession(store.snapshot().generation)).build()
        store.saveTokens("account-b", "refresh-b")
        var refreshCalls = 0
        val authenticator = TokenAuthenticator(store) { refreshCalls++; null }
        assertNull(authenticator.authenticate(null, unauthorized(request)))
        assertEquals(0, refreshCalls)
        assertEquals("account-b", store.accessToken())
    }

    @Test fun `refresh finishing after login cannot overwrite new account tokens`() {
        val store = InMemoryTokenStore().apply { saveTokens("account-a", "refresh-a") }
        val request = Request.Builder().url("http://localhost/api/v1/schedule/items")
            .header("Authorization", "Bearer account-a")
            .tag(RequestSession::class.java, RequestSession(store.snapshot().generation)).build()
        val authenticator = TokenAuthenticator(store) {
            store.saveTokens("account-b", "refresh-b")
            AuthTokensResponse("renewed-a", 900, "renewed-refresh-a", UserProfile(OffsetDateTime.now(), "A", "a@test.app", UUID.randomUUID(), ThemeMode.system, "UTC", OffsetDateTime.now()))
        }
        assertNull(authenticator.authenticate(null, unauthorized(request)))
        assertEquals("account-b", store.accessToken())
        assertEquals("refresh-b", store.refreshToken())
    }

    @Test fun `queued call is bound before interceptor and cancelled after account switch`() {
        val store = InMemoryTokenStore().apply { saveTokens("a", "ra") }
        var transported = 0
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(store)).addInterceptor { chain ->
            transported++
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body("{}".toResponseBody()).build()
        }.build()
        val call = SessionBoundCallFactory(client, store).newCall(Request.Builder().url("http://localhost/api/v1/schedule/items").build())
        store.saveTokens("b", "rb")
        assertThrows(java.io.IOException::class.java) { call.execute() }
        assertEquals(0, transported)
    }

    @Test fun `late invalid refresh after new login emits no session revocation`() {
        val store = InMemoryTokenStore().apply { saveTokens("account-a", "refresh-a") }
        val request = Request.Builder().url("http://localhost/api/v1/schedule/items").header("Authorization", "Bearer account-a")
            .tag(RequestSession::class.java, RequestSession(store.snapshot().generation)).build()
        var revoked = 0
        val authenticator = TokenAuthenticator(store, { revoked++ }) {
            store.saveTokens("account-b", "refresh-b")
            null // Equivalent to invalid/reused refresh response from account A.
        }
        assertNull(authenticator.authenticate(null, unauthorized(request)))
        assertEquals(0, revoked)
        assertEquals("account-b", store.accessToken())
    }
}
