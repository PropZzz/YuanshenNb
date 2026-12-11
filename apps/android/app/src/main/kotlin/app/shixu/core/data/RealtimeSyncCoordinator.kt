package app.shixu.core.data

import app.shixu.core.ble.BleHeartRateManager
import app.shixu.core.health.BiometricUploadQueue
import app.shixu.core.health.HealthSyncCoordinator
import app.shixu.core.health.HealthSyncScheduler
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.TokenStore
import app.shixu.core.network.WsEvent
import app.shixu.core.network.generated.models.WsAssistantUpdatedPayload
import app.shixu.core.network.generated.models.WsEnergyOverloadAlertPayload
import app.shixu.core.notifications.ShixuNotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Only an invalidation hint; messages and provider secrets never travel on this bus. */
data class AssistantInvalidation(val accountKey: String, val payload: WsAssistantUpdatedPayload)

internal fun WsEvent.AssistantUpdated.forAccount(userId: UUID, epoch: Long, generation: Long): AssistantInvalidation? =
    if (payload.userId == userId && socketGeneration == generation) AssistantInvalidation("$userId:$epoch", payload) else null

/**
 * 全局实时协调器：
 * - 响应会话状态自动启停 WebSocket、15 分钟 Health Connect 周期 Worker、BLE 穿戴与本地闹钟；
 * - 监听系统网络恢复信号，统一触发资料刷新、离线日程队列补传、窗口拉取与 WS 秒级重连；
 * - 消费 7 类 WS 实时事件并驱动精力、Room 日程快照、AlarmManager 闹钟与团队工作区同步对齐。
 */
@Singleton
class RealtimeSyncCoordinator @Inject constructor(
    private val authRepository: AuthRepository,
    private val focusPreferences: FocusPreferencesRepository,
    private val energyRepository: EnergyRepository,
    private val scheduleRepository: ScheduleRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val wsManager: ShixuWebSocketManager,
    private val healthSyncCoordinator: HealthSyncCoordinator,
    private val healthSyncScheduler: HealthSyncScheduler,
    private val scheduleSyncScheduler: ScheduleSyncScheduler,
    private val biometricUploadQueue: BiometricUploadQueue,
    private val bleHeartRateManager: BleHeartRateManager,
    private val notificationHelper: ShixuNotificationHelper,
    private val tokenStore: TokenStore,
    private val connectivityObserver: ConnectivityObserver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _activeOverloadBanner = MutableStateFlow<WsEnergyOverloadAlertPayload?>(null)
    val activeOverloadBanner: StateFlow<WsEnergyOverloadAlertPayload?> = _activeOverloadBanner.asStateFlow()
    private val _assistantInvalidations = MutableSharedFlow<AssistantInvalidation>(extraBufferCapacity = 32)
    val assistantInvalidations = _assistantInvalidations.asSharedFlow()

    @Volatile
    private var bound = false
    private var foregroundSyncJob: Job? = null
    private var lastAuthenticatedSession: Pair<UUID, Long>? = null

    @Synchronized
    fun startObserving() {
        if (bound) return
        bound = true

        scope.launch {
            focusPreferences.state.map { listOf(it.ownerId, it.epoch, it.value.focusLeadNoticeMinutes, it.loaded) }
                .distinctUntilChanged().collect {
                    val prefs = focusPreferences.state.value
                    val session = authRepository.sessionState.value as? AppSessionState.Authenticated
                    if (prefs.loaded && prefs.ownerId == session?.user?.id && prefs.epoch == authRepository.sessionEpoch.value) scheduleRepository.reconcileAlarmsFromCache()
                }
        }

        scope.launch {
            authRepository.sessionState.collect { session ->
                when (session) {
                    is AppSessionState.Authenticated -> {
                        val key = session.user.id to authRepository.sessionEpoch.value
                        if (key != lastAuthenticatedSession) {
                            lastAuthenticatedSession = key
                            onAuthenticated()
                        }
                    }

                    is AppSessionState.Unauthenticated -> {
                        lastAuthenticatedSession = null
                        onUnauthenticated()
                    }

                    AppSessionState.Bootstrapping -> Unit
                }
            }
        }

        scope.launch {
            connectivityObserver.onlineRestoredSignal.collect {
                val session = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return@collect
                if (session.isOfflineMode || connectivityObserver.isOnline.value) {
                    authRepository.refreshProfile()
                }
                focusPreferences.refresh()
            scheduleRepository.flushPendingMutations()
                scheduleRepository.refreshRollingWindow()
                energyRepository.fetchTodayEnergy()
                wsManager.reconnectNow()
                healthSyncScheduler.triggerImmediateSync()
            }
        }

        scope.launch {
            wsManager.connectedSignal.collect {
                val session = authRepository.sessionState.value as? AppSessionState.Authenticated
                if (session?.isOfflineMode == true) {
                    authRepository.refreshProfile()
                }
                focusPreferences.refresh()
                // WS 每次重连成功后先补传本地离线队列，再对齐最新精力电量、今日日程基线与本地提醒闹钟
                scheduleRepository.flushPendingMutations()
                energyRepository.fetchTodayEnergy()
                scheduleRepository.refreshRollingWindow()
            }
        }

        scope.launch {
            wsManager.events.collect { event ->
                handleWsEvent(event)
            }
        }

        scope.launch {
            healthSyncCoordinator.latestSyncedEnergy.collect { energy ->
                energyRepository.acceptSyncedEnergy(energy)
            }
        }

        scope.launch {
            bleHeartRateManager.latestEnergyFromBle.collect { energy ->
                energyRepository.acceptSyncedEnergy(energy)
            }
        }
    }

    fun onAppForegrounded() {
        val session = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
        wsManager.ensureConnected()
        if (foregroundSyncJob?.isActive == true) return
        foregroundSyncJob = scope.launch {
            focusPreferences.refresh()
            if (session.isOfflineMode) {
                authRepository.refreshProfile()
            }
            scheduleRepository.flushPendingMutations()
            healthSyncCoordinator.syncNow()
            energyRepository.fetchTodayEnergy()
            scheduleRepository.refreshRollingWindow()
        }
    }

    fun dismissOverloadBanner() {
        _activeOverloadBanner.value = null
    }

    private suspend fun onAuthenticated() {
        energyRepository.hydrateFromCache()
        scheduleRepository.hydrateBaselineFromPrefs()
        wsManager.start()
        healthSyncScheduler.schedulePeriodicSync()
        if (!connectivityObserver.isOnline.value) {
            scheduleRepository.reconcileAlarmsFromCache()
            return
        }
        scheduleRepository.flushPendingMutations()
        healthSyncScheduler.triggerImmediateSync()
        energyRepository.fetchTodayEnergy()
        energyRepository.fetchEnergyProfile()
        scheduleRepository.refreshRollingWindow()
    }

    private suspend fun onUnauthenticated() {
        workspaceRepository.clearNameCache()
        wsManager.stop()
        healthSyncScheduler.cancelAll()
        scheduleSyncScheduler.cancelAll()
        bleHeartRateManager.disconnect()
        biometricUploadQueue.clear()
        scheduleRepository.clearCache()
        energyRepository.clear()
        _activeOverloadBanner.value = null
    }

    private suspend fun handleWsEvent(event: WsEvent) {
        when (event) {
            is WsEvent.PlanningUpdated -> {
                val session = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
                if (event.appliesToPreferences(session.user.id, tokenStore.snapshot().generation)) focusPreferences.refresh()
            }

            is WsEvent.AssistantUpdated -> {
                val session = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
                val invalidation = event.forAccount(session.user.id, authRepository.sessionEpoch.value, tokenStore.snapshot().generation) ?: return
                _assistantInvalidations.emit(invalidation)
            }

            is WsEvent.EnergyUpdated -> {
                energyRepository.fetchTodayEnergy()
            }

            is WsEvent.EnergyOverloadAlert -> {
                _activeOverloadBanner.value = event.payload
                notificationHelper.showOverloadAlert(event.payload)
                energyRepository.fetchTodayEnergy()
            }

            is WsEvent.ScheduleUpdated -> {
                scheduleRepository.refreshRollingWindow()
            }

            is WsEvent.WorkspaceMeetingConfirmed -> {
                scheduleRepository.refreshRollingWindow()
                notificationHelper.showMeetingConfirmed(event.payload)
                workspaceRepository.notifyWorkspaceChanged(event.payload.workspaceId)
            }

            is WsEvent.WorkspaceMeetingCancelled -> {
                scheduleRepository.refreshRollingWindow()
                notificationHelper.showMeetingCancelled(event.payload)
                workspaceRepository.notifyWorkspaceChanged(event.payload.workspaceId)
            }

            is WsEvent.WorkspaceMeetingResponded -> {
                workspaceRepository.notifyWorkspaceChanged(event.payload.workspaceId)
            }

            is WsEvent.AvailabilityChanged -> {
                workspaceRepository.notifyWorkspaceChanged(event.payload.workspaceId)
            }
        }
    }
}
