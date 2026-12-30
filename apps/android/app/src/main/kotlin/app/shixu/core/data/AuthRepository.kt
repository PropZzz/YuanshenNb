package app.shixu.core.data

import android.os.Build
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.SessionEvent
import app.shixu.core.network.SessionEventBus
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.TokenStore
import app.shixu.core.network.generated.apis.AuthApi
import app.shixu.core.network.generated.apis.SystemApi
import app.shixu.core.network.generated.models.HealthResponse
import app.shixu.core.network.generated.models.LoginRequest
import app.shixu.core.network.generated.models.LogoutRequest
import app.shixu.core.network.generated.models.RegisterRequest
import app.shixu.core.network.generated.models.RegistrationCodeRequest
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.UpdateMeRequest
import app.shixu.core.network.generated.models.UserProfile
import app.shixu.core.network.safeApiCall
import app.shixu.core.network.safeUnitApiCall
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AppSessionState {
    data object Bootstrapping : AppSessionState
    data class Unauthenticated(val alertMessage: String? = null) : AppSessionState
    data class Authenticated(
        val user: UserProfile,
        val isOfflineMode: Boolean = false,
    ) : AppSessionState
}

@Singleton
class AuthRepository @Inject constructor(
    private val authApi: AuthApi,
    private val systemApi: SystemApi,
    private val tokenStore: TokenStore,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val sessionEventBus: SessionEventBus,
    private val connectivityObserver: ConnectivityObserver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _sessionState = MutableStateFlow<AppSessionState>(AppSessionState.Bootstrapping)
    val sessionState: StateFlow<AppSessionState> = _sessionState.asStateFlow()
    private val sessionInvalidators = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun onSessionInvalidated(listener: () -> Unit) { sessionInvalidators.add(listener) }
    private fun advanceSessionEpoch() {
        sessionInvalidators.forEach { runCatching(it) }
        _sessionEpoch.value += 1
    }
    private val _sessionEpoch = MutableStateFlow(0L)
    val sessionEpoch: StateFlow<Long> = _sessionEpoch.asStateFlow()

    init {
        scope.launch {
            sessionEventBus.events.collect { event ->
                if (tokenStore.snapshot().generation != event.generation) return@collect
                advanceSessionEpoch()
                syncPreferencesStore.clearUserScopedData { tokenStore.snapshot().generation == event.generation }
                if (tokenStore.snapshot().generation != event.generation) return@collect
                _sessionState.value = AppSessionState.Unauthenticated(alertMessage = event.detail)
            }
        }
    }

    suspend fun bootstrap() {
        tokenStore.warmUp()
        val hasRefresh = !tokenStore.refreshToken().isNullOrBlank()
        val hasAccess = !tokenStore.accessToken().isNullOrBlank()
        if (!hasRefresh && !hasAccess) {
            _sessionState.value = AppSessionState.Unauthenticated()
            return
        }

        val cachedUser = syncPreferencesStore.readMetadata().cachedUserJson?.let { raw ->
            runCatching { ShixuJson.json.decodeFromString<UserProfile>(raw) }.getOrNull()
        }

        if (!connectivityObserver.isOnline.value && cachedUser != null) {
            _sessionState.value = AppSessionState.Authenticated(user = cachedUser, isOfflineMode = true)
            return
        }

        when (val meResult = safeApiCall { authApi.getCurrentUser() }) {
            is ApiResult.Success -> {
                syncPreferencesStore.saveCachedUserJson(ShixuJson.json.encodeToString(meResult.data))
                _sessionState.value = AppSessionState.Authenticated(user = meResult.data, isOfflineMode = false)
            }

            is ApiResult.HttpError -> {
                if (meResult.httpCode == 401) {
                    val refreshStillPresent = !tokenStore.refreshToken().isNullOrBlank()
                    if (refreshStillPresent && cachedUser != null) {
                        _sessionState.value = AppSessionState.Authenticated(user = cachedUser, isOfflineMode = true)
                    } else {
                        tokenStore.clear()
                        syncPreferencesStore.clearUserScopedData()
                        val msg = if (_sessionState.value is AppSessionState.Unauthenticated) {
                            (_sessionState.value as AppSessionState.Unauthenticated).alertMessage
                        } else {
                            ErrorMessageMapper.messageFor(meResult)
                        }
                        _sessionState.value = AppSessionState.Unauthenticated(alertMessage = msg)
                    }
                } else if (cachedUser != null) {
                    _sessionState.value = AppSessionState.Authenticated(user = cachedUser, isOfflineMode = true)
                } else {
                    _sessionState.value = AppSessionState.Unauthenticated(ErrorMessageMapper.messageFor(meResult))
                }
            }

            is ApiResult.NetworkError -> {
                if (cachedUser != null) {
                    _sessionState.value = AppSessionState.Authenticated(user = cachedUser, isOfflineMode = true)
                } else {
                    _sessionState.value = AppSessionState.Unauthenticated("当前未联网，首次登录需要连接网络")
                }
            }
        }
    }

    suspend fun login(email: String, password: String): ApiResult<UserProfile> {
        val deviceName = "${Build.MODEL} / Android ${Build.VERSION.RELEASE}"
        val result = safeApiCall {
            authApi.loginUser(
                LoginRequest(
                    email = email.trim(),
                    password = password,
                    deviceName = deviceName,
                ),
            )
        }
        return handleAuthSuccess(result)
    }

    suspend fun sendResetCode(email: String) = safeApiCall {
        authApi.sendResetCode(RegistrationCodeRequest(email = email.trim()))
    }

    suspend fun resetPassword(email: String, code: String, password: String) = safeApiCall {
        authApi.resetPassword(app.shixu.core.network.generated.models.PasswordResetRequest(
            email = email.trim(), verificationCode = code, newPassword = password))
    }

    suspend fun sendRegistrationCode(email: String) = safeApiCall {
        authApi.sendRegistrationCode(RegistrationCodeRequest(email = email.trim()))
    }

    suspend fun register(
        verificationCode: String,
        email: String,
        displayName: String,
        password: String,
        timezone: String = ZoneId.systemDefault().id,
    ): ApiResult<UserProfile> {
        val deviceName = "${Build.MODEL} / Android ${Build.VERSION.RELEASE}"
        val result = safeApiCall {
            authApi.registerUser(
                RegisterRequest(
                    verificationCode = verificationCode,
                    email = email.trim(),
                    displayName = displayName.trim(),
                    password = password,
                    timezone = timezone,
                    deviceName = deviceName,
                ),
            )
        }
        return handleAuthSuccess(result)
    }

    private val profileMutex = Mutex()

    // Serialize profile reads and writes, but never make logout wait for the network.
    private suspend fun profileRequest(
        request: suspend () -> ApiResult<UserProfile>,
    ): ApiResult<UserProfile> {
        val epoch = sessionEpoch.value
        val owner = (sessionState.value as? AppSessionState.Authenticated)?.user?.id
        val expired = ApiResult.HttpError(401, null, "登录状态已变更，请重新确认")
        if (owner == null) return expired
        fun current() = epoch == sessionEpoch.value &&
            (sessionState.value as? AppSessionState.Authenticated)?.user?.id == owner

        return profileMutex.withLock {
            val before = sessionState.value
            if (!current()) return@withLock expired
            val result = request()
            if (!current()) return@withLock expired
            if (result !is ApiResult.Success) return@withLock result
            val user = result.data
            if (user.id != owner || user.timezone.isBlank() || user.displayName.isBlank()) {
                return@withLock ApiResult.HttpError(502, null, "账户资料不完整，请重试")
            }
            syncPreferencesStore.saveCachedUserJson(ShixuJson.json.encodeToString(user), ::current)
            if (!current() || !_sessionState.compareAndSet(before, AppSessionState.Authenticated(user))) expired
            else result
        }
    }

    suspend fun refreshProfile(): ApiResult<UserProfile> =
        profileRequest { safeApiCall { authApi.getCurrentUser() } }

    suspend fun updateProfile(
        displayName: String? = null,
        timezone: String? = null,
        themeMode: ThemeMode? = null,
    ): ApiResult<UserProfile> = profileRequest {
        val body = UpdateMeRequest(
            displayName = displayName?.trim()?.takeIf { it.isNotEmpty() },
            timezone = timezone?.trim()?.takeIf { it.isNotEmpty() },
            themeMode = themeMode,
        )
        val result = safeApiCall { authApi.updateCurrentUser(body) }
        if (result is ApiResult.Success && (
                body.displayName?.let { it != result.data.displayName } == true ||
                body.timezone?.let { it != result.data.timezone } == true ||
                body.themeMode?.let { it != result.data.themeMode } == true
            )
        ) ApiResult.HttpError(502, null, "未能确认保存结果，已保留输入，请重试")
        else result
    }

    suspend fun logout() {
        advanceSessionEpoch()
        val logoutEpoch = _sessionEpoch.value
        _sessionState.value = AppSessionState.Unauthenticated()
        val refresh = tokenStore.refreshToken()
        tokenStore.clear()
        syncPreferencesStore.clearUserScopedData { _sessionEpoch.value == logoutEpoch }
        scope.launch {
            runCatching {
                safeUnitApiCall { authApi.logoutUser(LogoutRequest(refreshToken = refresh)) }
            }
        }
    }

    suspend fun checkHealth(): ApiResult<HealthResponse> = safeApiCall { systemApi.getHealth() }

    fun dismissAlertMessage() {
        val current = _sessionState.value
        if (current is AppSessionState.Unauthenticated && current.alertMessage != null) {
            _sessionState.value = AppSessionState.Unauthenticated(alertMessage = null)
        }
    }

    private suspend fun handleAuthSuccess(result: ApiResult<app.shixu.core.network.generated.models.AuthTokensResponse>): ApiResult<UserProfile> =
        when (result) {
            is ApiResult.Success -> {
                advanceSessionEpoch()
                tokenStore.saveTokens(result.data.accessToken, result.data.refreshToken)
                syncPreferencesStore.saveCachedUserJson(ShixuJson.json.encodeToString(result.data.user))
                _sessionState.value = AppSessionState.Authenticated(user = result.data.user, isOfflineMode = false)
                ApiResult.Success(result.data.user)
            }

            is ApiResult.HttpError -> result
            is ApiResult.NetworkError -> result
        }
}
