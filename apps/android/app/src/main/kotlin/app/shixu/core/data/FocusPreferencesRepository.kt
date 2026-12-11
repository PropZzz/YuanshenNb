package app.shixu.core.data

import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.apis.FocusApi
import app.shixu.core.network.generated.models.UpdateUserPreferencesRequest
import app.shixu.core.network.generated.models.UserPreferencesDTO
import app.shixu.core.network.safeApiCall
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

fun defaultFocusPreferences() = UpdateUserPreferencesRequest(
 autoStartNextFocus = false, autoStartScheduledFocus = true, browserNotificationsEnabled = false,
 defaultFocusMinutes = 25, focusLeadNoticeMinutes = 5, longBreakInterval = 4,
 longBreakMinutes = 15, quietDuringFocus = false, shortBreakMinutes = 5,
)

data class FocusPreferencesState(
 val ownerId: UUID? = null, val epoch: Long = -1,
 val value: UpdateUserPreferencesRequest = defaultFocusPreferences(),
 val loaded: Boolean = false, val saving: Boolean = false, val error: String? = null,
)

@Singleton
class FocusPreferencesRepository @Inject constructor(
 private val api: FocusApi, private val auth: AuthRepository,
) {
 private val ioMutex = Mutex()
 private val operations = java.util.concurrent.atomic.AtomicLong()
 private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
 private val mutableState = MutableStateFlow(FocusPreferencesState())
 val state = mutableState.asStateFlow()
 private fun identity() = ((auth.sessionState.value as? AppSessionState.Authenticated)?.user?.id to auth.sessionEpoch.value)
 init { scope.launch {
  combine(auth.sessionState, auth.sessionEpoch) { session, epoch -> (session as? AppSessionState.Authenticated)?.user?.id to epoch }
   .distinctUntilChanged().collectLatest { (owner, epoch) ->
    operations.incrementAndGet()
    mutableState.value = FocusPreferencesState(ownerId = owner, epoch = epoch)
    if (owner != null) refresh()
   }
 } }
 suspend fun refresh() {
  val requested = identity()
  ioMutex.withLock { if (identity() == requested) refreshCurrent() }
 }
 private suspend fun refreshCurrent() {
  val identity = identity(); val owner = identity.first ?: return
  if (state.value.saving) return
  val request = operations.incrementAndGet()
  val result = safeApiCall { api.getUserPreferences() }
  if (identity() != identity || operations.get() != request) return
  val old = state.value.takeIf { it.ownerId == owner && it.epoch == identity.second } ?: FocusPreferencesState(ownerId = owner, epoch = identity.second)
  mutableState.value = when (result) {
   is ApiResult.Success -> if (result.data.userId == owner && result.data.focusLeadNoticeMinutes in 1..30) old.copy(value = result.data.toInput(), loaded = true, error = null) else old.copy(error = "偏好响应无效，请重新加载")
   is ApiResult.HttpError -> old.copy(error = ErrorMessageMapper.messageFor(result))
   is ApiResult.NetworkError -> old.copy(error = ErrorMessageMapper.messageFor(result))
  }
 }
 suspend fun save(value: UpdateUserPreferencesRequest) {
  val requested = identity()
  ioMutex.withLock { if (identity() == requested) saveCurrent(value) }
 }
 private suspend fun saveCurrent(value: UpdateUserPreferencesRequest) {
  val identity = identity(); val old = state.value
  if (identity.first == null || old.ownerId != identity.first || old.epoch != identity.second || !old.loaded || old.saving) return
  if (value.focusLeadNoticeMinutes !in 1..30) { mutableState.value = old.copy(error = "提前提示须为 1–30 分钟"); return }
  val request = operations.incrementAndGet()
  mutableState.value = old.copy(saving = true, error = null)
  val result = safeApiCall { api.updateUserPreferences(value) }
  if (identity() != identity || operations.get() != request) return
  mutableState.value = when (result) {
   is ApiResult.Success -> if (result.data.userId == identity.first) old.copy(value = result.data.toInput(), saving = false, error = null) else old.copy(error = "偏好响应不属于当前账户")
   is ApiResult.HttpError -> old.copy(error = ErrorMessageMapper.messageFor(result))
   is ApiResult.NetworkError -> old.copy(error = ErrorMessageMapper.messageFor(result))
  }
 }
}

private fun UserPreferencesDTO.toInput() = UpdateUserPreferencesRequest(
 autoStartNextFocus, autoStartScheduledFocus, browserNotificationsEnabled, defaultFocusMinutes,
 focusLeadNoticeMinutes, longBreakInterval, longBreakMinutes, quietDuringFocus, shortBreakMinutes,
)
