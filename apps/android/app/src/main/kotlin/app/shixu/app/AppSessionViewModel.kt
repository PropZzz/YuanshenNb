package app.shixu.app

import app.shixu.widget.ensureBootstrapped
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.RealtimeSyncCoordinator
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.WsEnergyOverloadAlertPayload
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AppRootUiState(
    val session: AppSessionState = AppSessionState.Bootstrapping,
    val todayEnergy: EnergyTodayResponse? = null,
    val isOfflineEnergy: Boolean = false,
    val overloadBanner: WsEnergyOverloadAlertPayload? = null,
    val isOnline: Boolean = true,
    val pendingScheduleSyncCount: Int = 0,
    val conflictScheduleCount: Int = 0,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class AppSessionViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val energyRepository: EnergyRepository,
    private val scheduleRepository: ScheduleRepository,
    private val realtimeSyncCoordinator: RealtimeSyncCoordinator,
    private val connectivityObserver: ConnectivityObserver,
    wsManager: ShixuWebSocketManager,
) : ViewModel() {

    val connectionState = wsManager.connectionState

    private val userIdFlow = authRepository.sessionState
        .map { (it as? AppSessionState.Authenticated)?.user?.id }
        .distinctUntilChanged()

    private val scheduleSyncSummaryFlow = combine(
        connectivityObserver.isOnline,
        userIdFlow.flatMapLatest { userId ->
            if (userId == null) flowOf(0) else scheduleRepository.observePendingMutationCount(userId)
        },
        userIdFlow.flatMapLatest { userId ->
            if (userId == null) flowOf(0) else scheduleRepository.observeConflictMutations(userId).map { it.size }
        },
    ) { isOnline, pendingCount, conflictCount ->
        Triple(isOnline, pendingCount, conflictCount)
    }

    val uiState: StateFlow<AppRootUiState> = combine(
        authRepository.sessionState,
        energyRepository.todayEnergy,
        energyRepository.isOfflineSnapshot,
        realtimeSyncCoordinator.activeOverloadBanner,
        scheduleSyncSummaryFlow,
    ) { session, energy, offlineEnergy, overload, syncSummary ->
        AppRootUiState(
            session = session,
            todayEnergy = energy,
            isOfflineEnergy = offlineEnergy,
            overloadBanner = overload,
            isOnline = syncSummary.first,
            pendingScheduleSyncCount = syncSummary.second,
            conflictScheduleCount = syncSummary.third,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = AppRootUiState(session = authRepository.sessionState.value),
    )

    init {
        viewModelScope.launch {
            authRepository.ensureBootstrapped()
        }
    }

    fun onAppForegrounded() {
        realtimeSyncCoordinator.onAppForegrounded()
    }

    fun dismissSessionAlert() {
        authRepository.dismissAlertMessage()
    }

    fun dismissOverloadBanner() {
        realtimeSyncCoordinator.dismissOverloadBanner()
    }
}
