package app.shixu.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.InMemoryTokenStore
import app.shixu.core.network.SessionEventBus
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.apis.AuthApi
import app.shixu.core.network.generated.apis.SystemApi
import app.shixu.core.network.generated.models.AuthSessionListResponse
import app.shixu.core.network.generated.models.AuthTokensResponse
import app.shixu.core.network.generated.models.HealthResponse
import app.shixu.core.network.generated.models.LoginRequest
import app.shixu.core.network.generated.models.LogoutRequest
import app.shixu.core.network.generated.models.RefreshTokenRequest
import app.shixu.core.network.generated.models.RegisterRequest
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.UpdateMeRequest
import app.shixu.core.network.generated.models.UserProfile
import app.shixu.core.network.generated.models.WsTicketResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.time.OffsetDateTime
import java.util.UUID

class AuthOfflineBootstrapTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setup() {
        ShixuJson.install()
    }

    @Test
    fun startupWithoutTokensGoesToLoginWithoutNetwork() = runTest {
        val (prefs, scope) = createPrefsStore("startup_login")
        try {
            val api = FakeAuthApi()
            val repo = AuthRepository(
                authApi = api, systemApi = FakeSystemApi(), tokenStore = InMemoryTokenStore(),
                syncPreferencesStore = prefs, sessionEventBus = SessionEventBus(),
                connectivityObserver = FakeConnectivityObserver(initialOnline = true),
            )
            repo.bootstrap()
            assertTrue(repo.sessionState.value is AppSessionState.Unauthenticated)
            assertEquals(0, api.getCurrentUserCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun startupWithOnlineSessionRestoresAccount() = runTest {
        val (prefs, scope) = createPrefsStore("startup_online")
        try {
            val user = sampleUser()
            val api = FakeAuthApi().apply { meResponse = { Response.success(user) } }
            val tokens = InMemoryTokenStore().apply { saveTokens("acc-1", "ref-1") }
            val repo = AuthRepository(
                authApi = api, systemApi = FakeSystemApi(), tokenStore = tokens,
                syncPreferencesStore = prefs, sessionEventBus = SessionEventBus(),
                connectivityObserver = FakeConnectivityObserver(initialOnline = true),
            )
            repo.bootstrap()
            val session = repo.sessionState.value as AppSessionState.Authenticated
            assertEquals(user.id, session.user.id)
            assertTrue(!session.isOfflineMode)
            assertEquals(1, api.getCurrentUserCalls)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun offlineBootstrapWithTokensAndCachedUserEntersOfflineModeWithoutNetworkCall() = runTest {
        val (prefs, dsScope) = createPrefsStore("offline_bootstrap")
        try {
            val user = sampleUser()
            prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))
            val tokenStore = InMemoryTokenStore().apply { saveTokens("acc-1", "ref-1") }
            val connectivity = FakeConnectivityObserver(initialOnline = false)
            val authApi = FakeAuthApi()

            val repo = AuthRepository(
                authApi = authApi,
                systemApi = FakeSystemApi(),
                tokenStore = tokenStore,
                syncPreferencesStore = prefs,
                sessionEventBus = SessionEventBus(),
                connectivityObserver = connectivity,
            )

            repo.bootstrap()

            val state = repo.sessionState.value
            assertTrue(state is AppSessionState.Authenticated)
            state as AppSessionState.Authenticated
            assertEquals(user.id, state.user.id)
            assertTrue(state.isOfflineMode)
            assertEquals(0, authApi.getCurrentUserCalls)
            assertEquals("acc-1", tokenStore.accessToken())
            assertEquals("ref-1", tokenStore.refreshToken())
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun online401WithIntactRefreshTokenEntersOfflineModeWithoutWipingSession() = runTest {
        val (prefs, dsScope) = createPrefsStore("401_keep_refresh")
        try {
            val user = sampleUser()
            prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))
            val tokenStore = InMemoryTokenStore().apply { saveTokens("expired-acc", "valid-ref") }
            val connectivity = FakeConnectivityObserver(initialOnline = true)
            val authApi = FakeAuthApi().apply {
                meResponse = {
                    Response.error(
                        401,
                        """{"type":"https://shixu.app/errors/UNAUTHORIZED","title":"Unauthorized","status":401,"detail":"expired","code":"UNAUTHORIZED"}"""
                            .toResponseBody("application/problem+json".toMediaType()),
                    )
                }
            }

            val repo = AuthRepository(
                authApi = authApi,
                systemApi = FakeSystemApi(),
                tokenStore = tokenStore,
                syncPreferencesStore = prefs,
                sessionEventBus = SessionEventBus(),
                connectivityObserver = connectivity,
            )

            repo.bootstrap()

            val state = repo.sessionState.value
            assertTrue(state is AppSessionState.Authenticated)
            state as AppSessionState.Authenticated
            assertEquals(user.id, state.user.id)
            assertTrue(state.isOfflineMode)
            assertEquals("valid-ref", tokenStore.refreshToken())
            assertTrue(prefs.readMetadata().cachedUserJson != null)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun online401WhenRefreshTokenRevokedTransitionsToUnauthenticated() = runTest {
        val (prefs, dsScope) = createPrefsStore("401_revoked")
        try {
            val user = sampleUser()
            prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))
            val tokenStore = InMemoryTokenStore().apply { saveTokens("expired-acc", "revoked-ref") }
            val connectivity = FakeConnectivityObserver(initialOnline = true)
            val authApi = FakeAuthApi().apply {
                meResponse = {
                    // Simulate TokenAuthenticator clearing refresh token after server rejection
                    tokenStore.clear()
                    Response.error(
                        401,
                        """{"type":"https://shixu.app/errors/INVALID_REFRESH_TOKEN","title":"Unauthorized","status":401,"detail":"revoked","code":"INVALID_REFRESH_TOKEN"}"""
                            .toResponseBody("application/problem+json".toMediaType()),
                    )
                }
            }

            val repo = AuthRepository(
                authApi = authApi,
                systemApi = FakeSystemApi(),
                tokenStore = tokenStore,
                syncPreferencesStore = prefs,
                sessionEventBus = SessionEventBus(),
                connectivityObserver = connectivity,
            )

            repo.bootstrap()

            assertTrue(repo.sessionState.value is AppSessionState.Unauthenticated)
            assertNull(tokenStore.accessToken())
            assertNull(tokenStore.refreshToken())
            assertNull(prefs.readMetadata().cachedUserJson)
        } finally {
            dsScope.cancel()
        }
    }

    @Test
    fun offlineLogoutClearsTokensAndPrefsImmediatelyEvenIfNetworkHangs() = runTest {
        val (prefs, dsScope) = createPrefsStore("logout_hang")
        try {
            val user = sampleUser()
            prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))
            prefs.updateScheduleBaseline("2026-12-09", "v1")
            val tokenStore = InMemoryTokenStore().apply { saveTokens("acc-1", "ref-1") }
            val connectivity = FakeConnectivityObserver(initialOnline = false)
            val hangingLogout = CompletableDeferred<Response<Unit>>()
            val authApi = FakeAuthApi().apply {
                logoutResponse = { hangingLogout.await() }
            }

            val repo = AuthRepository(
                authApi = authApi,
                systemApi = FakeSystemApi(),
                tokenStore = tokenStore,
                syncPreferencesStore = prefs,
                sessionEventBus = SessionEventBus(),
                connectivityObserver = connectivity,
            )

            repo.bootstrap()
            assertTrue(repo.sessionState.value is AppSessionState.Authenticated)

            // Must return immediately without waiting for hangingLogout
            repo.logout()

            assertTrue(repo.sessionState.value is AppSessionState.Unauthenticated)
            assertNull(tokenStore.accessToken())
            assertNull(tokenStore.refreshToken())
            assertNull(prefs.readMetadata().cachedUserJson)
            assertNull(prefs.readMetadata().baselineVersion)
            hangingLogout.cancel()
        } finally {
            dsScope.cancel()
        }
    }

    private fun createPrefsStore(name: String): Pair<SyncPreferencesStore, CoroutineScope> {
        val file = tempFolder.newFile("$name.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        return SyncPreferencesStore(ds) to scope
    }

    private fun sampleUser(): UserProfile = UserProfile(
        createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
        displayName = "Tester",
        email = "tester@shixu.app",
        id = UUID.fromString("11111111-1111-1111-1111-111111111111"),
        themeMode = ThemeMode.system,
        timezone = "Asia/Shanghai",
        updatedAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
    )

    private class FakeConnectivityObserver(initialOnline: Boolean) : ConnectivityObserver {
        private val _isOnline = MutableStateFlow(initialOnline)
        override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

        private val _restored = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override val onlineRestoredSignal: SharedFlow<Unit> = _restored.asSharedFlow()
    }

    private class FakeAuthApi : AuthApi {
        var getCurrentUserCalls = 0
        var meResponse: suspend () -> Response<UserProfile> = { error("meResponse not configured") }
        var logoutResponse: suspend (LogoutRequest?) -> Response<Unit> = { Response.success(Unit) }

        override suspend fun getCurrentUser(): Response<UserProfile> {
            getCurrentUserCalls++
            return meResponse()
        }

        override suspend fun logoutUser(logoutRequest: LogoutRequest?): Response<Unit> =
            logoutResponse(logoutRequest)

        override suspend fun issueWsTicket(): Response<WsTicketResponse> = error("unused")
        override suspend fun listAuthSessions(): Response<AuthSessionListResponse> = error("unused")
        override suspend fun loginUser(loginRequest: LoginRequest): Response<AuthTokensResponse> = error("unused")
        override suspend fun refreshTokens(refreshTokenRequest: RefreshTokenRequest?): Response<AuthTokensResponse> = error("unused")
        override suspend fun sendResetCode(registrationCodeRequest: app.shixu.core.network.generated.models.RegistrationCodeRequest): Response<app.shixu.core.network.generated.models.RegistrationCodeReceipt> = error("unused")
        override suspend fun resetPassword(passwordResetRequest: app.shixu.core.network.generated.models.PasswordResetRequest): Response<app.shixu.core.network.generated.models.PasswordResetReceipt> = error("unused")
        override suspend fun sendRegistrationCode(registrationCodeRequest: app.shixu.core.network.generated.models.RegistrationCodeRequest): Response<app.shixu.core.network.generated.models.RegistrationCodeReceipt> = error("unused")
        override suspend fun registerUser(registerRequest: RegisterRequest): Response<AuthTokensResponse> = error("unused")
        override suspend fun revokeAuthSession(familyId: UUID): Response<Unit> = error("unused")
        override suspend fun updateCurrentUser(updateMeRequest: UpdateMeRequest): Response<UserProfile> = error("unused")
    }

    private class FakeSystemApi : SystemApi {
        override suspend fun getHealth(): Response<HealthResponse> = error("unused")
    }
}
