package app.shixu.feature.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.FocusPreferencesRepository
import app.shixu.core.data.defaultFocusPreferences
import app.shixu.core.data.FocusPreferencesState
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.data.ScheduleWriteResult
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

enum class FocusTimerMode {
    POMODORO,
    FLOW,
}

data class FocusTimerState(
    val mode: FocusTimerMode = FocusTimerMode.POMODORO,
    val presetMinutes: Int = 25,
    val targetSeconds: Long = 25 * 60L,
    val isRunning: Boolean = false,
    val startedAtEpochMs: Long? = null,
    val deadlineAtEpochMs: Long? = null,
    val pausedSeconds: Long = 25 * 60L,
    val displaySeconds: Long = 25 * 60L,
    val progress: Float = 0f,
    val selectedTaskId: UUID? = null,
)

data class FocusUiState(
    val upcomingAutoStartPrompt: UpcomingAutoStartPrompt? = null,
    val autoStartScheduledFocus: Boolean = false,
    val energy: EnergyTodayResponse? = null,
    val isOfflineEnergy: Boolean = false,
    val isOfflineSchedule: Boolean = false,
    val isOnline: Boolean = true,
    val pendingSyncCount: Int = 0,
    val todayItems: List<ScheduleItemDTO> = emptyList(),
    val syncStatesByItemId: Map<UUID, String> = emptyMap(),
    val timer: FocusTimerState = FocusTimerState(),
    val isMutatingTask: Boolean = false,
    val feedbackMessage: String? = null,
    val today: LocalDate = LocalDate.now(),
    val userZoneId: ZoneId = ZoneId.systemDefault(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FocusViewModel @Inject constructor(
    private val energyRepository: EnergyRepository,
    private val scheduleRepository: ScheduleRepository,
    private val authRepository: AuthRepository,
    private val connectivityObserver: ConnectivityObserver,
    private val clock: () -> Instant,
    private val focusPreferences: FocusPreferencesRepository,
    private val sharedTimer: SharedFocusTimer = SharedFocusTimer(),
) : ViewModel() {

    private data class ScheduleSnapshot(
        val records: List<app.shixu.core.data.LocalScheduleRecord>,
        val pendingCount: Int,
        val repoOffline: Boolean,
        val isOnline: Boolean,
    )

    private data class Controls(val timer: FocusTimerState, val mutating: Boolean, val message: String?, val prompt: UpcomingAutoStartPrompt?, val preferences: FocusPreferencesState)
    private val autoStart = ScheduledFocusAutoStart(clock)
    private val promptInternal = MutableStateFlow<UpcomingAutoStartPrompt?>(null)
    private val wallClock = MutableStateFlow(clock())
    private var autoItems = emptyList<ScheduleItemDTO>()
    private var autoIdentity: Pair<UUID?, Long>? = null
    private var timerVersion = 0L
    private var notificationSelection: Pair<UUID, UUID>? = null
    private val timerInternal = sharedTimer.state
    private val mutationBusy = sharedTimer.busy
    private val feedback = MutableStateFlow<String?>(null)

    private val userIdFlow = authRepository.sessionState
        .map { (it as? AppSessionState.Authenticated)?.user?.id }
        .distinctUntilChanged()

    private val scheduleSnapshotFlow = combine(
        userIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else scheduleRepository.observeCachedRecordsForUser(id)
        },
        userIdFlow.flatMapLatest { id ->
            if (id == null) flowOf(0) else scheduleRepository.observePendingMutationCount(id)
        },
        scheduleRepository.isOfflineReadOnly,
        connectivityObserver.isOnline,
    ) { records, pendingCount, repoOffline, isOnline ->
        ScheduleSnapshot(
            records = records,
            pendingCount = pendingCount,
            repoOffline = repoOffline,
            isOnline = isOnline,
        )
    }

    val uiState: StateFlow<FocusUiState> = combine(
        energyRepository.todayEnergy,
        energyRepository.isOfflineSnapshot,
        scheduleSnapshotFlow,
        combine(timerInternal, mutationBusy, feedback, promptInternal, focusPreferences.state) { timer, mutating, msg, prompt, prefs ->
            Controls(timer, mutating, msg, prompt, prefs)
        },
        combine(authRepository.sessionState, wallClock) { session, _ -> session },
    ) { energy, offlineEnergy, scheduleSnap, uiControls, sessionState ->
        val session = sessionState as? AppSessionState.Authenticated
        val zone = session?.let { runCatching { ZoneId.of(it.user.timezone) }.getOrNull() }
            ?: ZoneId.systemDefault()
        val today = clock().atZone(zone).toLocalDate()
        val dayStart = today.atStartOfDay(zone).toInstant()
        val dayEnd = today.plusDays(1).atStartOfDay(zone).toInstant()
        val todayRecords = scheduleSnap.records
            .filter { record ->
                record.item.userId == session?.user?.id &&
                    record.item.startAt.toInstant().isBefore(dayEnd) &&
                    record.item.endAt.toInstant().isAfter(dayStart) &&
                    record.item.status != ScheduleStatus.cancelled
            }
            .sortedBy { it.item.startAt }

        FocusUiState(
            energy = energy,
            isOfflineEnergy = offlineEnergy,
            isOfflineSchedule = !scheduleSnap.isOnline || scheduleSnap.repoOffline,
            isOnline = scheduleSnap.isOnline,
            pendingSyncCount = scheduleSnap.pendingCount,
            todayItems = todayRecords.map { it.item },
            syncStatesByItemId = todayRecords.associate { it.item.id to it.syncState },
            timer = uiControls.timer,
            upcomingAutoStartPrompt = uiControls.prompt,
            autoStartScheduledFocus = uiControls.preferences.loaded && uiControls.preferences.value.autoStartScheduledFocus,
            isMutatingTask = uiControls.mutating,
            feedbackMessage = uiControls.message,
            today = today,
            userZoneId = zone,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FocusUiState(),
    )

    init {
        viewModelScope.launch {
            combine(authRepository.sessionState, authRepository.sessionEpoch) { session, epoch ->
                (session as? AppSessionState.Authenticated)?.user?.id to epoch
            }.distinctUntilChanged().flatMapLatest { (owner, _) ->
                reconcileAutoStart()
                if (owner == null) flowOf(emptyList()) else scheduleRepository.observeCachedRecordsForUser(owner).map { records -> records.map { it.item } }
            }.collect { items -> autoItems = items; reconcileAutoStart() }
        }
        viewModelScope.launch { focusPreferences.state.collect { reconcileAutoStart() } }
        viewModelScope.launch {
            while (isActive) {
                wallClock.value = clock()
                reconcileAutoStart()
                if (sharedTimer.tick(clock().toEpochMilli())) {
                    feedback.value = "专注计时完成，建议进入恢复缓冲并记录状态"
                }
                val timestamp = clock().toEpochMilli()
                val nextBoundary = autoItems.flatMap { item ->
                    val lead = if (item.reminderMinutes > 0) item.reminderMinutes else focusPreferences.state.value.value.focusLeadNoticeMinutes
                    listOf(item.startAt.toInstant().minusSeconds(lead * 60).toEpochMilli(), item.startAt.toInstant().toEpochMilli(), item.endAt.toInstant().toEpochMilli())
                }.filter { it > timestamp }.minOrNull()
                delay(minOf(1000L, (nextBoundary ?: (timestamp + 1000)) - timestamp).coerceAtLeast(1))
            }
        }
    }

    fun selectMode(mode: FocusTimerMode) {
        if (mutationBusy.value) return
        timerVersion++
        val defaultSec = if (mode == FocusTimerMode.POMODORO) timerInternal.value.presetMinutes * 60L else 0L
        timerInternal.update {
            it.copy(
                mode = mode,
                isRunning = false,
                startedAtEpochMs = null,
                deadlineAtEpochMs = null,
                pausedSeconds = defaultSec,
                displaySeconds = defaultSec,
                progress = 0f,
            )
        }
    }

    fun selectPresetMinutes(minutes: Int) {
        if (mutationBusy.value) return
        timerVersion++
        val sec = minutes * 60L
        timerInternal.update {
            it.copy(
                mode = FocusTimerMode.POMODORO,
                presetMinutes = minutes,
                targetSeconds = sec,
                isRunning = false,
                startedAtEpochMs = null,
                deadlineAtEpochMs = null,
                pausedSeconds = sec,
                displaySeconds = sec,
                progress = 0f,
            )
        }
    }

    fun toggleStartPause() {
        if (mutationBusy.value) return
        timerVersion++
        val nowMs = clock().toEpochMilli()
        if (!timerInternal.value.isRunning) autoItems.firstOrNull { it.id == timerInternal.value.selectedTaskId }?.let(autoStart::started)
        sharedTimer.toggle(nowMs)
    }

    fun resetTimer() {
        if (mutationBusy.value) return
        timerVersion++
        sharedTimer.reset()
    }

    fun selectTask(taskId: UUID?) {
        if (mutationBusy.value) return
        timerVersion++
        timerInternal.update { it.copy(selectedTaskId = taskId) }
    }

    fun updateTaskStatus(item: ScheduleItemDTO, targetStatus: ScheduleStatus, finishRound: Boolean = false) {
        if (mutationBusy.value) return
        val identity = currentIdentity()
        if (identity.first != item.userId || (finishRound && item.id != timerInternal.value.selectedTaskId)) return
        if (item.meetingProposalId != null && !connectivityObserver.isOnline.value) {
            feedback.value = "团队会议需联网同步"
            return
        }
        if (targetStatus == ScheduleStatus.in_progress || targetStatus == ScheduleStatus.completed) autoStart.started(item)
        mutationBusy.value = true
        viewModelScope.launch {
            feedback.value = null
            val res = try {
                scheduleRepository.updateItemOfflineFirst(item, UpdateScheduleItemRequest(status = targetStatus))
            } finally {
                if (currentIdentity() == identity) mutationBusy.value = false
            }
            if (currentIdentity() != identity) return@launch
            when (res) {
                is ScheduleWriteResult.Synced -> {
                    feedback.value = when (targetStatus) {
                        ScheduleStatus.in_progress -> "已进入专注执行：${item.title}"
                        ScheduleStatus.completed -> "已完成：${item.title}"
                        else -> "已更新日程状态"
                    }
                }

                is ScheduleWriteResult.QueuedOffline -> {
                    feedback.value = "已本地更新状态，联网后自动同步"
                }

                is ScheduleWriteResult.HttpFailure -> feedback.value = ErrorMessageMapper.messageFor(res.error)
                is ScheduleWriteResult.UnexpectedFailure -> feedback.value = res.message
            }
            val confirmed = when (res) {
                is ScheduleWriteResult.Synced -> res.item
                is ScheduleWriteResult.QueuedOffline -> res.localItem
                else -> null
            }
            if (finishRound && confirmed?.id == item.id && confirmed.userId == item.userId &&
                confirmed.status == ScheduleStatus.completed && timerInternal.value.selectedTaskId == item.id
            ) {
                resetTimer()
                selectTask(null)
            }
        }
    }

    private fun currentIdentity() = ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.user?.id to authRepository.sessionEpoch.value)

    private fun reconcileAutoStart() {
        val identity = currentIdentity()
        if (autoIdentity != identity) {
            autoIdentity = identity; notificationSelection = null; autoStart.reset(); promptInternal.value = null
            sharedTimer.bind(identity.first, clock().toEpochMilli()); mutationBusy.value = false; feedback.value = null; timerVersion++
        }
        notificationSelection?.let { (itemId, owner) ->
            if (identity.first == owner && !timerInternal.value.hasSession && autoItems.any { it.id == itemId && it.userId == owner }) {
                selectTask(itemId); notificationSelection = null
            }
        }
        val preferenceState = focusPreferences.state.value.takeIf { it.ownerId == identity.first && it.epoch == identity.second }
        val prefs = preferenceState?.value ?: defaultFocusPreferences()
        val automatic = preferenceState?.loaded == true && prefs.autoStartScheduledFocus
        val decision = autoStart.reconcile(identity.first, identity.second, autoItems, automatic, prefs.focusLeadNoticeMinutes, timerInternal.value.hasSession || mutationBusy.value)
        promptInternal.value = decision.prompt
        if (decision.autoStart != null) startUpcoming(decision.autoStart, automatic = true)
    }

    fun skipUpcomingAutoStart() { promptInternal.value?.item?.let(autoStart::skip); promptInternal.value = null }
    fun startUpcomingFocus() { promptInternal.value?.let { startUpcoming(it.item, switchCurrent = it.conflict) } }

    private fun startUpcoming(item: ScheduleItemDTO, automatic: Boolean = false, switchCurrent: Boolean = false) {
        val identity = currentIdentity()
        if (identity.first != item.userId || mutationBusy.value || (timerInternal.value.hasSession && !switchCurrent)) return
        if (!automatic && !autoStart.claim(item)) return
        val version = timerVersion
        mutationBusy.value = true; promptInternal.value = null
        viewModelScope.launch {
            val result = scheduleRepository.updateItemOfflineFirst(item, UpdateScheduleItemRequest(status = ScheduleStatus.in_progress))
            if (currentIdentity() != identity) return@launch
            mutationBusy.value = false
            val updated = when (result) {
                is ScheduleWriteResult.Synced -> result.item
                is ScheduleWriteResult.QueuedOffline -> result.localItem
                else -> null
            }
            val now = clock()
            if (updated != null && updated.userId == identity.first && updated.id == item.id && updated.startAt.toInstant() == item.startAt.toInstant() && updated.endAt.toInstant().isAfter(now) && timerVersion == version) {
                val deadline = updated.endAt.toInstant().toEpochMilli()
                val remaining = ((deadline - now.toEpochMilli() + 999) / 1000).coerceAtLeast(1)
                timerVersion++
                timerInternal.value = FocusTimerState(mode = FocusTimerMode.POMODORO, presetMinutes = ((remaining + 59) / 60).toInt(), targetSeconds = remaining, isRunning = true, startedAtEpochMs = now.toEpochMilli(), deadlineAtEpochMs = deadline, pausedSeconds = remaining, displaySeconds = remaining, selectedTaskId = item.id)
                autoStart.started(item)
                feedback.value = if (result is ScheduleWriteResult.QueuedOffline) "已本地开始专注，状态将在联网后同步" else if (automatic) "已到点，自动开始专注《" + item.title + "》" else "已开始专注《" + item.title + "》"
            } else {
                val error = when (result) {
                    is ScheduleWriteResult.HttpFailure -> ErrorMessageMapper.messageFor(result.error)
                    is ScheduleWriteResult.UnexpectedFailure -> result.message
                    else -> "日程或当前计时已变更，请重新确认"
                }
                autoStart.failed(item, error); feedback.value = "自动开始失败：" + error
            }
            reconcileAutoStart()
        }
    }

    fun onForegrounded() {
        val now = clock()
        wallClock.value = now
        if (sharedTimer.tick(now.toEpochMilli())) feedback.value = "专注计时完成，建议休息一下"
        reconcileAutoStart()
    }

    fun selectNotificationTask(itemId: UUID, ownerId: UUID?, epoch: Long?) {
        val identity = currentIdentity()
        if (identity.first != ownerId || (epoch != null && identity.second != epoch) || timerInternal.value.hasSession || ownerId == null) return
        notificationSelection = itemId to ownerId
        reconcileAutoStart()
    }

    fun refreshAll() {
        viewModelScope.launch {
            focusPreferences.refresh()
            if ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.isOfflineMode == true) {
                authRepository.refreshProfile()
            }
            scheduleRepository.flushPendingMutations()
            scheduleRepository.refreshRollingWindow(uiState.value.userZoneId)
            energyRepository.fetchTodayEnergy()
        }
    }

    fun clearFeedback() {
        feedback.value = null
    }
}
