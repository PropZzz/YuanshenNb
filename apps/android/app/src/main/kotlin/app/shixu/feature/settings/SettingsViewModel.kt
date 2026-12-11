package app.shixu.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.ScheduleFlushResult
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.data.WorkspaceRepository
import app.shixu.core.datastore.SyncMetadata
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.health.BiometricFlushResult
import app.shixu.core.health.BiometricUploadQueue
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.WsConnectionState
import app.shixu.core.network.generated.models.Chronotype
import app.shixu.core.network.generated.models.DailyMinuteWindow
import app.shixu.core.network.generated.models.EnergyProfileDTO
import app.shixu.core.network.generated.models.HealthDBStatus
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.UpdateEnergyProfileRequest
import app.shixu.core.network.generated.models.UserProfile
import app.shixu.core.network.generated.models.WorkspaceDTO
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

data class BackendProbeResult(val healthy: Boolean, val message: String)

data class SettingsDraftState(
    val displayName: String = "",
    val timezone: String = "Asia/Shanghai",
    val themeMode: ThemeMode = ThemeMode.system,
    val workStartMinute: Long = 540L,
    val workEndMinute: Long = 1080L,
    val chronotype: Chronotype = Chronotype.balanced,
    val minRecoveryBufferMin: Long = 15L,
    val preferredFocusWindows: List<DailyMinuteWindow> = emptyList(),
    val isSavingProfile: Boolean = false,
    val isSavingEnergyProfile: Boolean = false,
    val isFlushingQueue: Boolean = false,
    val isFlushingSchedules: Boolean = false,
    val isSyncing: Boolean = false,
    val isCheckingHealth: Boolean = false,
    val healthProbeResult: BackendProbeResult? = null,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
    val initializedFromServer: Boolean = false,
)

data class SettingsUiState(
    val user: UserProfile? = null,
    val energyProfile: EnergyProfileDTO? = null,
    val workspaces: List<WorkspaceDTO> = emptyList(),
    val syncMetadata: SyncMetadata = SyncMetadata(),
    val pendingQueueCount: Int = 0,
    val isOnline: Boolean = true,
    val cachedScheduleCount: Int = 0,
    val pendingScheduleSyncCount: Int = 0,
    val conflictScheduleCount: Int = 0,
    val wsState: WsConnectionState = WsConnectionState.Disconnected,
    val draft: SettingsDraftState = SettingsDraftState(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val focusPreferences: app.shixu.core.data.FocusPreferencesRepository,
    private val energyRepository: EnergyRepository,
    private val scheduleRepository: ScheduleRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val uploadQueue: BiometricUploadQueue,
    private val wsManager: ShixuWebSocketManager,
    private val connectivityObserver: ConnectivityObserver,
) : ViewModel() {

    val focusPreferencesState = focusPreferences.state
    fun saveFocusPreferences(autoStart: Boolean, lead: Long) {
        viewModelScope.launch {
            focusPreferences.save(focusPreferences.state.value.value.copy(autoStartScheduledFocus = autoStart, focusLeadNoticeMinutes = lead))
            scheduleRepository.reconcileAlarmsFromCache()
        }
    }

    private data class ScheduleDiagnostics(
        val isOnline: Boolean,
        val cachedCount: Int,
        val pendingCount: Int,
        val conflictCount: Int,
    )

    private val workspacesFlow = MutableStateFlow<List<WorkspaceDTO>>(emptyList())
    private val draftFlow = MutableStateFlow(SettingsDraftState())

    private val userIdFlow = authRepository.sessionState
        .map { (it as? AppSessionState.Authenticated)?.user?.id }
        .distinctUntilChanged()

    private val scheduleDiagnosticsFlow = combine(
        connectivityObserver.isOnline,
        userIdFlow.flatMapLatest { id -> if (id == null) flowOf(0) else scheduleRepository.observeCachedItemCount(id) },
        userIdFlow.flatMapLatest { id -> if (id == null) flowOf(0) else scheduleRepository.observePendingMutationCount(id) },
        userIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(0) else scheduleRepository.observeConflictMutations(id).map { it.size }
        },
    ) { isOnline, cachedCount, pendingCount, conflictCount ->
        ScheduleDiagnostics(
            isOnline = isOnline,
            cachedCount = cachedCount,
            pendingCount = pendingCount,
            conflictCount = conflictCount,
        )
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        authRepository.sessionState,
        energyRepository.energyProfile,
        workspacesFlow,
        syncPreferencesStore.metadataFlow,
        uploadQueue.pendingCountFlow,
        wsManager.connectionState,
        draftFlow,
        scheduleDiagnosticsFlow,
    ) { values ->
        val session = values[0]
        val energyProfile = values[1] as EnergyProfileDTO?
        @Suppress("UNCHECKED_CAST")
        val workspaces = values[2] as List<WorkspaceDTO>
        val meta = values[3] as SyncMetadata
        val pendingCount = values[4] as Int
        val ws = values[5] as WsConnectionState
        val draft = values[6] as SettingsDraftState
        val schedDiag = values[7] as ScheduleDiagnostics

        val user = (session as? AppSessionState.Authenticated)?.user
        SettingsUiState(
            user = user,
            energyProfile = energyProfile,
            workspaces = workspaces,
            syncMetadata = meta,
            pendingQueueCount = pendingCount,
            isOnline = schedDiag.isOnline,
            cachedScheduleCount = schedDiag.cachedCount,
            pendingScheduleSyncCount = schedDiag.pendingCount,
            conflictScheduleCount = schedDiag.conflictCount,
            wsState = ws,
            draft = draft,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(),
    )

    init {
        viewModelScope.launch {
            authRepository.sessionState.collect { session ->
                if (session is AppSessionState.Authenticated) {
                    draftFlow.update { d ->
                        if (!d.initializedFromServer) {
                            d.copy(
                                displayName = session.user.displayName,
                                timezone = session.user.timezone,
                                themeMode = session.user.themeMode,
                                initializedFromServer = true,
                            )
                        } else {
                            d.copy(themeMode = session.user.themeMode)
                        }
                    }
                    refreshAllSettings()
                } else if (session is AppSessionState.Unauthenticated) {
                    workspacesFlow.value = emptyList()
                    draftFlow.value = SettingsDraftState()
                }
            }
        }

        viewModelScope.launch {
            energyRepository.energyProfile.collect { ep ->
                if (ep != null) {
                    draftFlow.update { d ->
                        d.copy(
                            workStartMinute = ep.workStartMinute,
                            workEndMinute = ep.workEndMinute,
                            chronotype = ep.chronotype,
                            minRecoveryBufferMin = ep.minRecoveryBufferMin,
                            preferredFocusWindows = ep.preferredFocusWindows,
                        )
                    }
                }
            }
        }
    }

    fun refreshAllSettings() {
        viewModelScope.launch {
            focusPreferences.refresh()
            energyRepository.fetchEnergyProfile()
            val wsRes = workspaceRepository.listWorkspaces()
            if (wsRes is ApiResult.Success) {
                workspacesFlow.value = wsRes.data.workspaces
            }
        }
    }

    fun updateDraft(transform: (SettingsDraftState) -> SettingsDraftState) {
        draftFlow.update(transform)
    }

    fun selectThemeMode(mode: ThemeMode) {
        draftFlow.update { it.copy(themeMode = mode, errorMessage = null, feedbackMessage = null) }
        viewModelScope.launch {
            when (val res = authRepository.updateProfile(themeMode = mode)) {
                is ApiResult.Success -> draftFlow.update { it.copy(feedbackMessage = "外观已更新") }
                is ApiResult.HttpError -> draftFlow.update { it.copy(errorMessage = ErrorMessageMapper.messageFor(res)) }
                is ApiResult.NetworkError -> draftFlow.update { it.copy(errorMessage = ErrorMessageMapper.messageFor(res)) }
            }
        }
    }

    fun saveUserProfile() {
        val d = draftFlow.value
        if (d.displayName.trim().isEmpty()) {
            draftFlow.update { it.copy(errorMessage = "昵称不能为空") }
            return
        }
        viewModelScope.launch {
            draftFlow.update { it.copy(isSavingProfile = true, errorMessage = null, feedbackMessage = null) }
            when (val res = authRepository.updateProfile(displayName = d.displayName, timezone = d.timezone, themeMode = d.themeMode)) {
                is ApiResult.Success -> {
                    draftFlow.update { it.copy(isSavingProfile = false, feedbackMessage = "个人资料已保存") }
                    energyRepository.fetchTodayEnergy()
                }

                is ApiResult.HttpError -> {
                    draftFlow.update { it.copy(isSavingProfile = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    draftFlow.update { it.copy(isSavingProfile = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }
            }
        }
    }

    fun saveEnergyProfile() {
        val d = draftFlow.value
        viewModelScope.launch {
            draftFlow.update { it.copy(isSavingEnergyProfile = true, errorMessage = null, feedbackMessage = null) }
            val req = UpdateEnergyProfileRequest(
                workStartMinute = d.workStartMinute,
                workEndMinute = d.workEndMinute,
                chronotype = d.chronotype,
                preferredFocusWindows = d.preferredFocusWindows,
                minRecoveryBufferMin = d.minRecoveryBufferMin,
            )
            when (val res = energyRepository.updateEnergyProfile(req)) {
                is ApiResult.Success -> {
                    draftFlow.update { it.copy(isSavingEnergyProfile = false, feedbackMessage = "作息设置已更新") }
                }

                is ApiResult.HttpError -> {
                    draftFlow.update { it.copy(isSavingEnergyProfile = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    draftFlow.update { it.copy(isSavingEnergyProfile = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }
            }
        }
    }

    fun addDefaultFocusWindow() {
        draftFlow.update { d ->
            val next = d.preferredFocusWindows + DailyMinuteWindow(startMinute = 540L, endMinute = 720L)
            d.copy(preferredFocusWindows = next)
        }
    }

    fun removeFocusWindowAt(index: Int) {
        draftFlow.update { d ->
            val next = d.preferredFocusWindows.filterIndexed { i, _ -> i != index }
            d.copy(preferredFocusWindows = next)
        }
    }

    fun updateWorkspacePrivacy(workspaceId: UUID, level: PrivacyLevel) {
        viewModelScope.launch {
            draftFlow.update { it.copy(errorMessage = null, feedbackMessage = null) }
            when (val res = workspaceRepository.updateMyPrivacy(workspaceId, level)) {
                is ApiResult.Success -> {
                    draftFlow.update { it.copy(feedbackMessage = "可见范围已更新") }
                    refreshAllSettings()
                }

                is ApiResult.HttpError -> {
                    draftFlow.update { it.copy(errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    draftFlow.update { it.copy(errorMessage = ErrorMessageMapper.messageFor(res)) }
                }
            }
        }
    }

    fun probeHealth() {
        if (draftFlow.value.isCheckingHealth) return
        draftFlow.update { it.copy(isCheckingHealth = true, healthProbeResult = null) }
        viewModelScope.launch {
            val result = when (val res = authRepository.checkHealth()) {
                is ApiResult.Success -> {
                    val healthy = res.data.ok && res.data.dbStatus == HealthDBStatus.up
                    BackendProbeResult(
                        healthy,
                        if (healthy) "网络连接正常" else "服务暂不可用，请稍后重试",
                    )
                }

                is ApiResult.HttpError -> BackendProbeResult(false, ErrorMessageMapper.messageFor(res))
                is ApiResult.NetworkError -> BackendProbeResult(false, "请检查网络后重试")
            }
            draftFlow.update { it.copy(isCheckingHealth = false, healthProbeResult = result) }
        }
    }

    fun flushPendingBiometrics() {
        viewModelScope.launch {
            draftFlow.update { it.copy(isFlushingQueue = true, errorMessage = null, feedbackMessage = null) }
            val result = uploadQueue.flushPending()
            val msg = when (result) {
                BiometricFlushResult.Empty -> "已是最新状态"
                BiometricFlushResult.Unauthenticated -> "请先登录后再同步"
                is BiometricFlushResult.Success -> {
                    result.latestEnergy?.let { energyRepository.acceptSyncedEnergy(it) }
                    "已同步完成"
                }

                is BiometricFlushResult.RetryableFailure -> "同步暂缓，请稍后重试"
            }
            draftFlow.update { it.copy(isFlushingQueue = false, feedbackMessage = msg) }
        }
    }

    fun flushPendingSchedules() {
        if (draftFlow.value.isFlushingSchedules) return
        viewModelScope.launch {
            draftFlow.update { it.copy(isFlushingSchedules = true, errorMessage = null, feedbackMessage = null) }
            if ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.isOfflineMode == true) {
                authRepository.refreshProfile()
            }
            val msg = when (val result = scheduleRepository.flushPendingMutations()) {
                ScheduleFlushResult.Empty -> {
                    scheduleRepository.refreshRollingWindow()
                    "已是最新状态"
                }

                ScheduleFlushResult.Unauthenticated -> "请先登录后再同步"
                is ScheduleFlushResult.Completed -> {
                    scheduleRepository.refreshRollingWindow()
                    if (result.conflictCount > 0) {
                        "已同步完成，有 ${result.conflictCount} 项日程冲突请在日程页确认"
                    } else {
                        "已同步完成"
                    }
                }

                is ScheduleFlushResult.RetryableFailure ->
                    "同步暂缓，还有 ${result.remainingPendingCount} 项待同步"
            }
            draftFlow.update { it.copy(isFlushingSchedules = false, feedbackMessage = msg) }
        }
    }

    fun syncNow() {
        if (draftFlow.value.isSyncing) return
        viewModelScope.launch {
            draftFlow.update { it.copy(isSyncing = true, errorMessage = null, feedbackMessage = null) }
            if ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.isOfflineMode == true) {
                authRepository.refreshProfile()
            }
            val schedRes = scheduleRepository.flushPendingMutations()
            scheduleRepository.refreshRollingWindow()
            val bioRes = uploadQueue.flushPending()
            if (bioRes is BiometricFlushResult.Success) {
                bioRes.latestEnergy?.let { energyRepository.acceptSyncedEnergy(it) }
            }
            val msg = when {
                schedRes == ScheduleFlushResult.Unauthenticated || bioRes == BiometricFlushResult.Unauthenticated ->
                    "请先登录后再同步"
                schedRes is ScheduleFlushResult.Completed && schedRes.conflictCount > 0 ->
                    "已同步完成，有 ${schedRes.conflictCount} 项日程冲突请在日程页确认"
                schedRes is ScheduleFlushResult.RetryableFailure ->
                    "同步暂缓，还有 ${schedRes.remainingPendingCount} 项待同步"
                bioRes is BiometricFlushResult.RetryableFailure ->
                    "日程已同步，健康数据将在联网后继续同步"
                schedRes is ScheduleFlushResult.Completed || bioRes is BiometricFlushResult.Success ->
                    "已同步完成"
                else -> "已是最新状态"
            }
            draftFlow.update { it.copy(isSyncing = false, feedbackMessage = msg) }
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
        }
    }

    fun clearMessages() {
        draftFlow.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }
}
