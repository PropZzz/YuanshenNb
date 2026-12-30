package app.shixu.feature.energy

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.ble.SystemBluetoothMonitor
import app.shixu.core.ble.SystemBluetoothState
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.datastore.SyncMetadata
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.health.BiometricUploadQueue
import app.shixu.core.health.HealthSyncCoordinator
import app.shixu.core.health.HealthSyncReport
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.ReplayScenario
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId
import javax.inject.Inject

data class EnergyUiState(
    val energy: EnergyTodayResponse? = null,
    val loadError: String? = null,
    val refreshing: Boolean = false,
    val isOfflineSnapshot: Boolean = false,
    val healthReport: HealthSyncReport? = null,
    val syncMetadata: SyncMetadata = SyncMetadata(),
    val pendingQueueCount: Int = 0,
    val phoneBluetooth: SystemBluetoothState = SystemBluetoothState(),
    val isSyncingHealth: Boolean = false,
    val isSeedingReplay: Boolean = false,
    val userZoneId: ZoneId = ZoneId.systemDefault(),
    val feedbackMessage: String? = null,
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class EnergyViewModel @Inject constructor(
    private val energyRepository: EnergyRepository,
    private val healthSyncCoordinator: HealthSyncCoordinator,
    private val uploadQueue: BiometricUploadQueue,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val systemBluetoothMonitor: SystemBluetoothMonitor,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val syncingHealth = MutableStateFlow(false)
    private val seedingReplay = MutableStateFlow(false)
    private val feedback = MutableStateFlow<String?>(null)
    private val error = MutableStateFlow<String?>(null)

    private val bluetoothRefresh = MutableStateFlow(0)
    private val phoneBluetooth = bluetoothRefresh.flatMapLatest { systemBluetoothMonitor.observe() }

    val uiState: StateFlow<EnergyUiState> = combine(
        energyRepository.todayEnergy,
        energyRepository.isOfflineSnapshot,
        healthSyncCoordinator.lastSyncReport,
        syncPreferencesStore.metadataFlow,
        uploadQueue.pendingCountFlow,
        phoneBluetooth,
        syncingHealth,
        seedingReplay,
        feedback,
        error,
        authRepository.sessionState,
        energyRepository.lastError,
        energyRepository.refreshing,
    ) { values ->
        val energy = values[0] as EnergyTodayResponse?
        val offline = values[1] as Boolean
        val report = values[2] as HealthSyncReport?
        val meta = values[3] as SyncMetadata
        val pending = values[4] as Int
        val bluetooth = values[5] as SystemBluetoothState
        val isSyncing = values[6] as Boolean
        val isSeeding = values[7] as Boolean
        val msg = values[8] as String?
        val err = values[9] as String?
        val session = values[10]

        val zone = (session as? AppSessionState.Authenticated)
            ?.let { runCatching { ZoneId.of(it.user.timezone) }.getOrNull() }
            ?: ZoneId.systemDefault()

        EnergyUiState(
            energy = energy?.takeIf { it.localDay == java.time.LocalDate.now(zone) && it.timezone == zone.id },
            loadError = values[11] as String?,
            refreshing = values[12] as Boolean,
            isOfflineSnapshot = offline,
            healthReport = report,
            syncMetadata = meta,
            pendingQueueCount = pending,
            phoneBluetooth = bluetooth,
            isSyncingHealth = isSyncing,
            isSeedingReplay = isSeeding,
            userZoneId = zone,
            feedbackMessage = msg,
            errorMessage = err,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = EnergyUiState(),
    )

    init {
        viewModelScope.launch {
            healthSyncCoordinator.refreshStatusOnly()
        }
    }

    fun refreshIfMissing() {
        val owner = energyRepository.currentScope() ?: return
        if (energyRepository.todayEnergy.value?.let(owner::accepts) != true) refreshEnergy()
    }

    fun refreshEnergy() {
        if (energyRepository.refreshing.value) return
        viewModelScope.launch {
            energyRepository.fetchTodayEnergy()
            healthSyncCoordinator.refreshStatusOnly()
        }
    }

    fun onHealthPermissionsResult() {
        viewModelScope.launch {
            healthSyncCoordinator.onPermissionsUpdated()
            syncHealthConnectNow()
        }
    }

    fun syncHealthConnectNow() {
        viewModelScope.launch {
            syncingHealth.value = true
            error.value = null
            val report = healthSyncCoordinator.syncNow()
            feedback.value = report.summary
            energyRepository.fetchTodayEnergy()
            syncingHealth.value = false
        }
    }

    fun refreshBluetoothDevices() {
        bluetoothRefresh.update { it + 1 }
    }

    fun seedReplayScenario(scenario: ReplayScenario) {
        viewModelScope.launch {
            seedingReplay.value = true
            error.value = null
            when (val res = energyRepository.seedReplay(scenario)) {
                is ApiResult.Success -> {
                    val label = when (scenario) {
                        ReplayScenario.well_rested -> "精力充沛"
                        ReplayScenario.sleep_deprived -> "睡眠不足"
                        ReplayScenario.high_stress -> "压力偏高"
                    }
                    feedback.value = "已切换为「$label」示例数据"
                }

                is ApiResult.HttpError -> error.value = ErrorMessageMapper.messageFor(res)
                is ApiResult.NetworkError -> error.value = ErrorMessageMapper.messageFor(res)
            }
            seedingReplay.value = false
        }
    }

    fun clearFeedback() {
        feedback.value = null
        error.value = null
    }
}
