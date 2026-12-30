package app.shixu.feature.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.LocalScheduleRecord
import app.shixu.core.data.ScheduleFlushResult
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.data.ScheduleWriteResult
import app.shixu.core.database.PendingScheduleMutationEntity
import app.shixu.core.data.ScheduleRemoval
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.WsEvent
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.RescueAIAnalysisDTO
import app.shixu.core.network.generated.models.ErrorCode
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.RescueOptionPlan
import app.shixu.core.network.generated.models.RescueSnapshotRecord
import app.shixu.core.network.generated.models.RescueSnapshotStatus
import app.shixu.core.network.generated.models.RescueStrategy
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.SchedulePresentation
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import app.shixu.core.network.generated.models.UrgentTaskDTO
import app.shixu.core.ui.components.ShixuFormatters
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

data class ScheduleEditorState(
    val editingItem: ScheduleItemDTO? = null,
    val title: String = "",
    val notes: String = "",
    val category: ScheduleCategory = ScheduleCategory.deep_work,
    val cognitiveLoad: CognitiveLoad = CognitiveLoad.high,
    val flexibility: Flexibility = Flexibility.flexible,
    val attributeTag: SchedulePresentation.AttributeTag? = null,
    val status: ScheduleStatus = ScheduleStatus.planned,
    val startMinuteOfDay: Int = 9 * 60,
    val durationMinutes: Int = 60,
    val reminderMinutes: Int = 10,
    val hasDeadline: Boolean = false,
    val deadlineMinuteOfDay: Int = 18 * 60,
    val overlapConflictDetail: String? = null,
    val errorMessage: String? = null,
    val isSaving: Boolean = false,
    val isDeleting: Boolean = false,
) {
    val isTeamManagedMeeting: Boolean
        get() = editingItem?.meetingProposalId != null
}

data class RescueSheetState(
    val isOpen: Boolean = false,
    val showHistoryTab: Boolean = false,
    val triggerReason: RescueTriggerReason = RescueTriggerReason.urgent_task,
    val urgentTitle: String = "",
    val urgentNotes: String = "",
    val urgentDurationMinutes: Int = 60,
    val urgentCognitiveLoad: CognitiveLoad = CognitiveLoad.high,
    val urgentDeadlineMinuteOfDay: Int = 20 * 60,
    val urgentDeadlineDayOffset: Int = 0,
    val includeAiAnalysis: Boolean = true,
    val currentEnergyScore: Int? = null,
    val currentEnergyTier: EnergyTier? = null,
    val aiAnalysis: RescueAIAnalysisDTO? = null,
    val isPreviewLoading: Boolean = false,
    val isApplying: Boolean = false,
    val previewId: UUID? = null,
    val previewDay: LocalDate? = null,
    val previewZone: ZoneId? = null,
    val previewEpoch: Long? = null,
    val previewBaselineVersion: String? = null,
    val options: List<RescueOptionPlan> = emptyList(),
    val selectedStrategy: RescueStrategy = RescueStrategy.protect_recovery,
    val historyLoading: Boolean = false,
    val historyError: String? = null,
    val blockedUndoId: UUID? = null,
    val historySnapshots: List<RescueSnapshotRecord> = emptyList(),
    val undoingSnapshotId: UUID? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
)

data class CalendarFeedback(val message: String, val isError: Boolean = false)

data class CalendarUiState(
    val selectedDay: LocalDate = LocalDate.now(),
    val today: LocalDate = selectedDay,
    val view: CalendarView = CalendarView.LIST,
    val ganttScale: GanttScale = GanttScale.WEEK,
    val range: CalendarRange = CalendarRange.day(selectedDay),
    val showEnergyOverlay: Boolean = true,
    val preferredDayView: CalendarView = CalendarView.LIST,
    val dayItems: List<ScheduleItemDTO> = emptyList(),
    val markedWeekDays: Set<LocalDate> = emptySet(),
    val rangeItems: List<ScheduleItemDTO> = emptyList(),
    val syncStatesByItemId: Map<UUID, String> = emptyMap(),
    val energy: EnergyTodayResponse? = null,
    val isLoading: Boolean = false,
    val hasCompleteRange: Boolean = false,
    val rangeError: String? = null,
    val energyError: String? = null,
    val energyLoading: Boolean = false,
    val isOffline: Boolean = false,
    val pendingSyncCount: Int = 0,
    val conflictMutations: List<PendingScheduleMutationEntity> = emptyList(),
    val isSyncingQueue: Boolean = false,
    val baselineVersion: String? = null,
    val userZoneId: ZoneId = ZoneId.systemDefault(),
    val feedback: CalendarFeedback? = null,
    val editor: ScheduleEditorState? = null,
    val rescue: RescueSheetState = RescueSheetState(),
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ScheduleViewModel @Inject constructor(
    private val scheduleRepository: ScheduleRepository,
    private val energyRepository: EnergyRepository,
    private val authRepository: AuthRepository,
    private val wsManager: ShixuWebSocketManager,
    private val connectivityObserver: ConnectivityObserver,
    private val clock: () -> Instant,
    private val display: CalendarDisplayPreferences,
) : ViewModel() {

    private data class Selection(
        val day: LocalDate? = null,
        val view: CalendarView = CalendarView.LIST,
        val scale: GanttScale = GanttScale.WEEK,
    )

    private data class WindowKey(val accountId: UUID, val zone: ZoneId, val range: CalendarRange)

    private data class Window(
        val key: WindowKey,
        val hasFetched: Boolean = false,
        val isLoading: Boolean = false,
        val error: String? = null,
        val isOffline: Boolean = false,
    )

    private data class DatedEnergy(
        val accountId: UUID,
        val zone: ZoneId,
        val day: LocalDate,
        val response: EnergyTodayResponse? = null,
        val error: String? = null,
        val loading: Boolean = false,
    )

    private data class SyncStatusSnapshot(
        val repoOffline: Boolean,
        val baseline: String?,
        val isOnline: Boolean,
        val pendingCount: Int,
        val conflicts: List<PendingScheduleMutationEntity>,
    )

    private fun preferredDayView() = if (display.timeline) CalendarView.DAY else CalendarView.LIST

    private val selectionFlow = MutableStateFlow(Selection(view = preferredDayView()))
    private val showEnergyOverlayFlow = MutableStateFlow(display.showEnergy)
    private val restoring = MutableStateFlow<UUID?>(null)
    val restoringItem = restoring.asStateFlow()

    private val feedbackFlow = MutableStateFlow<CalendarFeedback?>(null)
    private val editorFlow = MutableStateFlow<ScheduleEditorState?>(null)
    private val rescueFlow = MutableStateFlow(RescueSheetState())
    private val windowFlow = MutableStateFlow<Window?>(null)
    private val datedEnergyFlow = MutableStateFlow<DatedEnergy?>(null)
    private val syncingQueueFlow = MutableStateFlow(false)
    private var refreshJob: Job? = null
    private var energyRefreshJob: Job? = null

    private val userIdFlow = authRepository.sessionState
        .map { (it as? AppSessionState.Authenticated)?.user?.id }
        .distinctUntilChanged()

    val recentlyRemoved = userIdFlow.flatMapLatest { owner ->
        if (owner == null) flowOf(emptyList()) else scheduleRepository.observeRemovals(owner)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), emptyList())

    val undoStorageWarning = scheduleRepository.undoStorageWarning
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(0, 0), false)

    fun dismissUndoStorageWarning() = scheduleRepository.dismissUndoStorageWarning()

    suspend fun pruneRemovals() = scheduleRepository.forgetRemoval()

    fun undoClockMillis() = clock().toEpochMilli()

    private val cachedRecordsFlow = userIdFlow.flatMapLatest { userId ->
        if (userId == null) flowOf(emptyList()) else scheduleRepository.observeCachedRecordsForUser(userId)
    }

    private val pendingSyncCountFlow = userIdFlow.flatMapLatest { userId ->
        if (userId == null) flowOf(0) else scheduleRepository.observePendingMutationCount(userId)
    }

    private val conflictMutationsFlow = userIdFlow.flatMapLatest { userId ->
        if (userId == null) flowOf(emptyList()) else scheduleRepository.observeConflictMutations(userId)
    }

    private val calendarContent = combine(
        selectionFlow,
        windowFlow,
        datedEnergyFlow,
        authRepository.sessionState,
        cachedRecordsFlow,
    ) { selection, window, datedEnergy, session, cachedRecords ->
        val zone = zoneFor(session)
        val today = clock().atZone(zone).toLocalDate()
        val day = selection.day ?: today
        val range = selection.view.range(day, selection.scale)
        val accountId = (session as? AppSessionState.Authenticated)?.user?.id
        val activeWindow = window?.takeIf { it.key == accountId?.let { id -> WindowKey(id, zone, range) } }
        val selectedEnergy = datedEnergy?.takeIf {
            it.accountId == accountId && it.day == day && day != today && it.zone == zone
        }
        val cachedItems = cachedRecords.map { it.item }
        val rangeItems = range.itemsInRange(cachedItems, zone)
        // Day and list have a one-day range. Use only this account's cached week for markers.
        val week = CalendarRange.week(day)
        val weekItems = week.itemsInRange(cachedItems, zone)
        val marked = week.days.filterTo(mutableSetOf()) { date ->
            CalendarRange.day(date).itemsInRange(weekItems, zone).isNotEmpty()
        }
        val syncStatesByItemId = cachedRecords.associate { it.item.id to it.syncState }

        CalendarUiState(
            selectedDay = day,
            markedWeekDays = marked,
            today = today,
            view = selection.view,
            preferredDayView = preferredDayView(),
            ganttScale = selection.scale,
            range = range,
            dayItems = CalendarRange.day(day).itemsInRange(rangeItems, zone),
            rangeItems = rangeItems,
            syncStatesByItemId = syncStatesByItemId,
            energy = selectedEnergy?.response,
            energyError = selectedEnergy?.error,
            energyLoading = selectedEnergy?.loading == true,
            isLoading = accountId != null && (activeWindow == null || activeWindow.isLoading),
            hasCompleteRange = activeWindow?.hasFetched == true && activeWindow.error == null,
            rangeError = activeWindow?.error,
            isOffline = activeWindow?.isOffline == true,
            userZoneId = zone,
        )
    }

    private val syncStatusFlow = combine(
        scheduleRepository.isOfflineReadOnly,
        scheduleRepository.baselineVersion,
        connectivityObserver.isOnline,
        pendingSyncCountFlow,
        conflictMutationsFlow,
    ) { repoOffline, baseline, isOnline, pendingCount, conflicts ->
        SyncStatusSnapshot(
            repoOffline = repoOffline,
            baseline = baseline,
            isOnline = isOnline,
            pendingCount = pendingCount,
            conflicts = conflicts,
        )
    }

    private val calendarStatus = combine(
        calendarContent,
        showEnergyOverlayFlow,
        energyRepository.todayEnergy,
        syncStatusFlow,
        syncingQueueFlow,
    ) { calendar, showEnergy, todayEnergy, syncStatus, isSyncingQueue ->
        val effectiveOffline = !syncStatus.isOnline || calendar.isOffline || syncStatus.repoOffline
        calendar.copy(
            showEnergyOverlay = showEnergy,
            energy = calendar.energy ?: todayEnergy?.takeIf {
                calendar.selectedDay == calendar.today && it.localDay == calendar.today && it.timezone == calendar.userZoneId.id
            },
            isOffline = effectiveOffline,
            pendingSyncCount = syncStatus.pendingCount,
            conflictMutations = syncStatus.conflicts,
            isSyncingQueue = isSyncingQueue,
            baselineVersion = syncStatus.baseline,
        )
    }

    val uiState: StateFlow<CalendarUiState> = combine(
        calendarStatus, feedbackFlow, editorFlow, rescueFlow,
    ) { calendar, feedback, editor, rescue ->
        calendar.copy(feedback = feedback, editor = editor, rescue = rescue)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = CalendarUiState(
            view = selectionFlow.value.view,
            preferredDayView = selectionFlow.value.view,
            showEnergyOverlay = showEnergyOverlayFlow.value,
        ),
    )

    init {
        viewModelScope.launch {
            combine(authRepository.sessionState, authRepository.sessionEpoch) { session, epoch ->
                (session as? AppSessionState.Authenticated)?.user?.id to epoch
            }.distinctUntilChanged().drop(1).collect {
                    refreshJob?.cancel()
                    energyRefreshJob?.cancel()
                    windowFlow.value = null
                    datedEnergyFlow.value = null
                    selectionFlow.value = Selection(view = preferredDayView())
                    feedbackFlow.value = null
                    editorFlow.value = null
                    restoring.value = null
                    widgetSelection.value = null
                    rescueFlow.value = RescueSheetState()
                }
        }
    }

    fun selectDay(day: LocalDate) {
        selectionFlow.update { it.copy(day = day) }
        refreshWindow(forceSchedule = false)
    }

    private val widgetSelection = MutableStateFlow<Pair<UUID, String?>?>(null)
    internal val widgetDetail = widgetSelection.asStateFlow()

    fun openFromWidget(day: LocalDate, id: String?) {
        openDay(day)
        widgetSelection.value = UUID.randomUUID() to id
    }

    fun consumeWidgetDetail(key: UUID) {
        widgetSelection.update { if (it?.first == key) null else it }
    }

    fun openDay(day: LocalDate) {
        selectionFlow.update { it.copy(day = day, view = CalendarView.DAY) }
        refreshWindow(forceSchedule = false)
    }

    fun shiftPeriod(direction: Long) {
        val selection = selectionFlow.value
        selectDay(selection.view.shift(currentDay(), selection.scale, direction))
    }

    fun selectView(view: CalendarView) {
        // Opening a date from a widget or inspecting a month should not change this preference.
        if (view == CalendarView.DAY || view == CalendarView.LIST) {
            display.timeline = view == CalendarView.DAY
        }
        selectionFlow.update { it.copy(view = view) }
        refreshWindow(forceSchedule = false)
    }

    fun selectGanttScale(scale: GanttScale) {
        selectionFlow.update { it.copy(scale = scale) }
        refreshWindow(forceSchedule = false)
    }

    private val completing = mutableSetOf<UUID>()

    fun completeFromList(item: ScheduleItemDTO) {
        val current = uiState.value
        if (current.dayItems.none { it == item } || item.status == ScheduleStatus.completed ||
            item.status == ScheduleStatus.cancelled || current.syncStatesByItemId[item.id] ==
            app.shixu.core.database.CachedScheduleItemEntity.SYNC_STATE_CONFLICT) return
        val owner = (authRepository.sessionState.value as? AppSessionState.Authenticated)?.user?.id
        if (owner != item.userId || !completing.add(item.id)) return
        viewModelScope.launch {
            try {
                if (item.meetingProposalId != null && current.isOffline) {
                    feedbackFlow.value = CalendarFeedback("团队会议需联网操作", true)
                    return@launch
                }
                val result = scheduleRepository.updateItemOfflineFirst(item,
                    app.shixu.core.network.generated.models.UpdateScheduleItemRequest(status = ScheduleStatus.completed))
                if ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.user?.id != owner) return@launch
                feedbackFlow.value = when (result) {
                    is ScheduleWriteResult.Synced -> CalendarFeedback("已完成")
                    is ScheduleWriteResult.QueuedOffline -> CalendarFeedback("已保存到本机，联网后自动同步")
                    is ScheduleWriteResult.HttpFailure -> CalendarFeedback("未完成，请打开详情核对最新状态", true)
                    is ScheduleWriteResult.UnexpectedFailure -> CalendarFeedback(result.message, true)
                }
            } finally { completing.remove(item.id) }
        }
    }

    fun toggleEnergyOverlay() {
        val visible = !showEnergyOverlayFlow.value
        display.showEnergy = visible
        showEnergyOverlayFlow.value = visible
    }

    fun refresh() {
        refreshWindow(forceSchedule = true, syncPendingFirst = true)
    }

    fun syncPendingNow() {
        if (syncingQueueFlow.value) return
        viewModelScope.launch {
            syncingQueueFlow.value = true
            try {
                if ((authRepository.sessionState.value as? AppSessionState.Authenticated)?.isOfflineMode == true) {
                    authRepository.refreshProfile()
                }
                when (val result = scheduleRepository.flushPendingMutations()) {
                    ScheduleFlushResult.Empty -> {
                        feedbackFlow.value = CalendarFeedback("当前没有待同步的本地日程")
                    }

                    ScheduleFlushResult.Unauthenticated -> {
                        feedbackFlow.value = CalendarFeedback("请先登录后再同步", isError = true)
                    }

                    is ScheduleFlushResult.Completed -> {
                        refreshWindow(forceSchedule = true)
                        feedbackFlow.value = if (result.conflictCount > 0) {
                            CalendarFeedback(
                                "已同步 ${result.syncedCount} 项，${result.conflictCount} 项存在同步冲突需处理",
                                isError = true,
                            )
                        } else {
                            CalendarFeedback("已同步 ${result.syncedCount} 项本地日程")
                        }
                    }

                    is ScheduleFlushResult.RetryableFailure -> {
                        feedbackFlow.value = CalendarFeedback("同步暂缓：${result.reason}", isError = true)
                    }
                }
            } finally {
                syncingQueueFlow.value = false
            }
        }
    }

    fun retryConflict(mutationId: Long, forceAllowOverlap: Boolean = false) {
        if (syncingQueueFlow.value) return
        viewModelScope.launch {
            syncingQueueFlow.value = true
            try {
                when (val result = scheduleRepository.retryConflictMutation(mutationId, forceAllowOverlap)) {
                    ScheduleFlushResult.Empty -> {
                        feedbackFlow.value = CalendarFeedback("冲突项已不存在")
                    }

                    ScheduleFlushResult.Unauthenticated -> {
                        feedbackFlow.value = CalendarFeedback("请先登录后再重试", isError = true)
                    }

                    is ScheduleFlushResult.Completed -> {
                        refreshWindow(forceSchedule = true)
                        feedbackFlow.value = if (result.conflictCount > 0) {
                            CalendarFeedback("仍有 ${result.conflictCount} 项冲突，请检查冲突说明", isError = true)
                        } else {
                            CalendarFeedback("冲突日程已同步")
                        }
                    }

                    is ScheduleFlushResult.RetryableFailure -> {
                        feedbackFlow.value = CalendarFeedback("同步暂缓：${result.reason}", isError = true)
                    }
                }
            } finally {
                syncingQueueFlow.value = false
            }
        }
    }

    fun discardConflict(mutationId: Long) {
        viewModelScope.launch {
            scheduleRepository.discardConflictMutation(mutationId)
            feedbackFlow.value = CalendarFeedback("已放弃该本地冲突修改")
        }
    }

    suspend fun observeRealtimeUpdates() = coroutineScope {
        launch { wsManager.connectedSignal.collect { refresh() } }
        launch {
            wsManager.events.collect { event ->
                when (event) {
                    is WsEvent.ScheduleUpdated, is WsEvent.WorkspaceMeetingConfirmed,
                    is WsEvent.WorkspaceMeetingCancelled, is WsEvent.WorkspaceMeetingResponded -> refresh()
                    is WsEvent.EnergyUpdated -> if (event.payload.localDay == currentDay()) refreshWindow(forceSchedule = false)
                    else -> Unit
                }
            }
        }
    }

    private fun refreshWindow(forceSchedule: Boolean, syncPendingFirst: Boolean = false) {
        val account = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
        val zone = zoneFor(account)
        val today = clock().atZone(zone).toLocalDate()
        val selection = selectionFlow.value
        val day = selection.day ?: today
        val range = selection.view.range(day, selection.scale)
        val key = WindowKey(account.user.id, zone, range)
        val previous = windowFlow.value?.takeIf { it.key == key }
        if (forceSchedule || previous?.isLoading != true && (previous?.hasFetched != true || previous.error != null)) {
            refreshJob?.cancel()
            windowFlow.value = Window(
                key = key,
                hasFetched = previous?.hasFetched == true,
                isLoading = true,
                isOffline = previous?.isOffline == true,
            )
            refreshJob = viewModelScope.launch {
                if (syncPendingFirst) {
                    if (account.isOfflineMode) {
                        authRepository.refreshProfile()
                    }
                    scheduleRepository.flushPendingMutations()
                }
                val result = scheduleRepository.listCalendarItems(range.startAt(zone), range.endAt(zone))
                windowFlow.value = when (result) {
                    is ApiResult.Success -> Window(key = key, hasFetched = true, isLoading = false, error = null, isOffline = false)
                    is ApiResult.HttpError -> Window(
                        key = key,
                        hasFetched = previous?.hasFetched == true,
                        isLoading = false,
                        error = ErrorMessageMapper.messageFor(result),
                        isOffline = false,
                    )
                    is ApiResult.NetworkError -> Window(
                        key = key,
                        hasFetched = previous?.hasFetched == true,
                        isLoading = false,
                        error = ErrorMessageMapper.messageFor(result),
                        isOffline = result.isOffline,
                    )
                }
                if (syncPendingFirst && result is ApiResult.Success) {
                    scheduleRepository.refreshRollingWindow(zone)
                }
            }
        }
        refreshSelectedEnergy(syncPendingFirst)
    }

    fun retrySelectedEnergy() = refreshSelectedEnergy(true)

    private fun refreshSelectedEnergy(force: Boolean) {
        val account = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
        val zone = zoneFor(account)
        val today = clock().atZone(zone).toLocalDate()
        val selection = selectionFlow.value
        val day = selection.day ?: today
        energyRefreshJob?.cancel()
        if (day == today) {
            if (force || energyRepository.todayEnergy.value?.localDay != today) {
                energyRefreshJob = viewModelScope.launch { energyRepository.fetchTodayEnergy() }
            }
            return
        }
        if (selection.view == CalendarView.MONTH || selection.view == CalendarView.GANTT) return
        val previous = datedEnergyFlow.value?.takeIf {
            it.accountId == account.user.id && it.day == day && it.zone == zone
        }
        val request = DatedEnergy(account.user.id, zone, day, previous?.response, loading = true)
        datedEnergyFlow.value = request
        energyRefreshJob = viewModelScope.launch {
            val result = energyRepository.fetchEnergyForDay(day)
            if (!isActive || datedEnergyFlow.value != request) return@launch
            datedEnergyFlow.value = when (result) {
                is ApiResult.Success -> request.copy(response = result.data, loading = false)
                is ApiResult.HttpError -> request.copy(error = ErrorMessageMapper.messageFor(result), loading = false)
                is ApiResult.NetworkError -> request.copy(
                    error = if (result.isOffline) "当前未联网，请检查网络后重试。" else "暂时无法核对当天的精力数据。",
                    loading = false,
                )
            }
        }
    }

    private fun zoneFor(session: AppSessionState): ZoneId = (session as? AppSessionState.Authenticated)
        ?.let { runCatching { ZoneId.of(it.user.timezone) }.getOrNull() }
        ?: ZoneId.systemDefault()

    private fun currentDay() = selectionFlow.value.day ?: clock().atZone(zoneFor(authRepository.sessionState.value)).toLocalDate()

    fun openCreateEditor(day: LocalDate = currentDay()) {
        if (day != currentDay()) selectDay(day)
        editorFlow.value = ScheduleEditorState(
            startMinuteOfDay = 10 * 60,
            durationMinutes = 60,
        )
    }

    fun openEditEditor(item: ScheduleItemDTO) {
        if (item.meetingProposalId != null && uiState.value.isOffline) {
            feedbackFlow.value = CalendarFeedback("团队会议需联网同步", isError = true)
            return
        }
        val zone = uiState.value.userZoneId
        val localStart = item.startAt.atZoneSameInstant(zone).toLocalTime()
        val startMin = localStart.hour * 60 + localStart.minute
        val deadlineMin = item.deadlineAt?.atZoneSameInstant(zone)?.toLocalTime()?.let { it.hour * 60 + it.minute } ?: (18 * 60)
        editorFlow.value = ScheduleEditorState(
            editingItem = item,
            title = item.title,
            notes = item.notes,
            category = item.category,
            cognitiveLoad = item.cognitiveLoad,
            flexibility = item.flexibility,
            attributeTag = item.presentation?.attributeTag,
            status = item.status,
            startMinuteOfDay = startMin,
            durationMinutes = item.durationMinutes.toInt(),
            reminderMinutes = item.reminderMinutes.toInt().coerceAtLeast(0),
            hasDeadline = item.deadlineAt != null,
            deadlineMinuteOfDay = deadlineMin,
        )
    }

    fun dismissEditor() {
        if (editorFlow.value?.isSaving != true) editorFlow.value = null
    }

    fun updateEditor(transform: (ScheduleEditorState) -> ScheduleEditorState) {
        editorFlow.update { current ->
            if (current == null || current.isSaving) current
            else transform(current).copy(errorMessage = null, overlapConflictDetail = null)
        }
    }

    fun saveEditor(allowOverlap: Boolean = false) {
        val current = editorFlow.value?.takeUnless { it.isSaving } ?: return
        if (allowOverlap && current.overlapConflictDetail == null) return
        val day = currentDay()
        val zone = uiState.value.userZoneId
        val existing = current.editingItem

        if (!current.isTeamManagedMeeting && current.title.trim().isEmpty()) {
            editorFlow.value = current.copy(errorMessage = "请输入日程标题")
            return
        }

        val previousStart = existing?.startAt?.atZoneSameInstant(zone)
        val startTime = LocalTime.of(current.startMinuteOfDay / 60, current.startMinuteOfDay % 60)
        val startAt = if (previousStart?.toLocalTime()?.withSecond(0)?.withNano(0) == startTime) {
            existing.startAt
        } else {
            (previousStart?.toLocalDate() ?: day).atTime(startTime).atZone(zone).toOffsetDateTime()
        }
        val endAt = startAt.plusMinutes(current.durationMinutes.toLong())
        val deadlineAt: OffsetDateTime? = if (current.hasDeadline) {
            val previousDeadline = existing?.deadlineAt?.atZoneSameInstant(zone)
            val deadline = LocalTime.of(current.deadlineMinuteOfDay / 60, current.deadlineMinuteOfDay % 60)
            if (previousDeadline?.toLocalTime()?.withSecond(0)?.withNano(0) == deadline) {
                existing.deadlineAt
            } else {
                (previousDeadline?.toLocalDate() ?: startAt.atZoneSameInstant(zone).toLocalDate())
                    .atTime(deadline).atZone(zone).toOffsetDateTime()
            }
        } else {
            null
        }
        val previousPresentation = existing?.presentation
        val presentation = if (current.attributeTag != previousPresentation?.attributeTag) {
            (previousPresentation ?: SchedulePresentation()).copy(attributeTag = current.attributeTag)
        } else {
            null
        }

        val saving = current.copy(isSaving = true, errorMessage = null, overlapConflictDetail = null)
        if (!editorFlow.compareAndSet(current, saving)) return
        val epoch = authRepository.sessionEpoch.value
        fun active() = authRepository.sessionEpoch.value == epoch && editorFlow.value === saving
        viewModelScope.launch {
            if (!active()) return@launch
            if (existing == null) {
                val writeResult = scheduleRepository.createItemOfflineFirst(
                    CreateScheduleItemRequest(
                        title = current.title.trim(),
                        notes = current.notes.trim().ifEmpty { null },
                        category = current.category,
                        cognitiveLoad = current.cognitiveLoad,
                        flexibility = current.flexibility,
                        startAt = startAt,
                        endAt = endAt,
                        deadlineAt = deadlineAt,
                        reminderMinutes = current.reminderMinutes.toLong(),
                        presentation = presentation,
                        allowOverlap = allowOverlap,
                    ),
                )
                if (!active()) return@launch
                handleWriteResult(writeResult, syncedMsg = "已创建并同步", queuedMsg = "已保存到本地，联网后自动同步")
            } else if (current.isTeamManagedMeeting) {
                if (uiState.value.isOffline) {
                    editorFlow.update { it?.copy(isSaving = false, errorMessage = "团队会议需联网同步") }
                    return@launch
                }
                // 团队关联会议仅允许更新备注、提前提醒或标为已完成
                val result = scheduleRepository.updateItem(
                    existing.id,
                    UpdateScheduleItemRequest(
                        notes = current.notes.trim(),
                        reminderMinutes = current.reminderMinutes.toLong(),
                        status = if (current.status == ScheduleStatus.completed) ScheduleStatus.completed else null,
                    ),
                    expectedUpdatedAt = existing.updatedAt,
                )
                if (!active()) return@launch
                when (result) {
                    is ApiResult.Success -> {
                        editorFlow.value = null
                        feedbackFlow.value = CalendarFeedback("日程已更新并同步")
                        refreshAfterMutation()
                    }
                    is ApiResult.HttpError -> {
                        editorFlow.update { it?.copy(isSaving = false, errorMessage = ErrorMessageMapper.messageFor(result)) }
                    }
                    is ApiResult.NetworkError -> {
                        editorFlow.update { it?.copy(isSaving = false, errorMessage = ErrorMessageMapper.messageFor(result)) }
                    }
                }
            } else {
                val writeResult = scheduleRepository.updateItemOfflineFirst(
                    existing = existing,
                    request = UpdateScheduleItemRequest(
                        title = current.title.trim(),
                        notes = current.notes.trim(),
                        category = current.category,
                        cognitiveLoad = current.cognitiveLoad,
                        flexibility = current.flexibility,
                        status = current.status,
                        startAt = startAt,
                        endAt = existing.endAt.takeIf {
                            startAt == existing.startAt && current.durationMinutes.toLong() == existing.durationMinutes
                        } ?: endAt,
                        deadlineAt = deadlineAt,
                        clearDeadline = !current.hasDeadline && existing.deadlineAt != null,
                        reminderMinutes = current.reminderMinutes.toLong(),
                        presentation = presentation,
                        allowOverlap = allowOverlap,
                    ),
                )
                if (!active()) return@launch
                handleWriteResult(writeResult, syncedMsg = "日程已更新并同步", queuedMsg = "已保存到本地，联网后自动同步")
            }
        }
    }

    private suspend fun handleWriteResult(
        result: ScheduleWriteResult,
        syncedMsg: String,
        queuedMsg: String,
    ) {
        when (result) {
            is ScheduleWriteResult.Synced -> {
                editorFlow.value = null
                feedbackFlow.value = CalendarFeedback(syncedMsg)
                energyRepository.fetchTodayEnergy()
            }

            is ScheduleWriteResult.QueuedOffline -> {
                editorFlow.value = null
                feedbackFlow.value = CalendarFeedback(queuedMsg)
            }

            is ScheduleWriteResult.HttpFailure -> {
                val code = result.error.problem?.code
                val msg = ErrorMessageMapper.messageFor(result.error)
                if (code == ErrorCode.CONFLICT_SCHEDULE_OVERLAP) {
                    editorFlow.update { it?.copy(isSaving = false, overlapConflictDetail = msg, errorMessage = null) }
                } else {
                    editorFlow.update { it?.copy(isSaving = false, errorMessage = msg) }
                }
            }

            is ScheduleWriteResult.UnexpectedFailure -> {
                editorFlow.update { it?.copy(isSaving = false, errorMessage = result.message) }
            }
        }
    }

    fun deleteEditingItem() {
        val current = editorFlow.value?.takeUnless { it.isSaving } ?: return
        val existing = current.editingItem ?: return
        if (existing.meetingProposalId != null) {
            editorFlow.update { it?.copy(errorMessage = "团队会议需在「团队」页取消或拒绝") }
            return
        }
        val saving = current.copy(isSaving = true, isDeleting = true, errorMessage = null, overlapConflictDetail = null)
        if (!editorFlow.compareAndSet(current, saving)) return
        val epoch = authRepository.sessionEpoch.value
        fun active() = authRepository.sessionEpoch.value == epoch && editorFlow.value === saving
        viewModelScope.launch {
            if (!active()) return@launch
            val res = scheduleRepository.deleteItemOfflineFirst(existing)
            if (!active()) return@launch
            when (res) {
                is ScheduleWriteResult.Synced -> {
                    editorFlow.value = null
                    if (owns(existing)) {
                        feedbackFlow.value = CalendarFeedback("删除已同步")
                    }
                    energyRepository.fetchTodayEnergy()
                }

                is ScheduleWriteResult.QueuedOffline -> {
                    editorFlow.value = null
                    feedbackFlow.value = CalendarFeedback(if (res.localItem == null) "已撤回尚未上传的新日程" else "删除待同步，可在最近删除中撤销")
                }

                is ScheduleWriteResult.HttpFailure -> {
                    editorFlow.update { it?.copy(isSaving = false, isDeleting = false, errorMessage = ErrorMessageMapper.messageFor(res.error)) }
                }

                is ScheduleWriteResult.UnexpectedFailure -> {
                    editorFlow.update { it?.copy(isSaving = false, isDeleting = false, errorMessage = res.message) }
                }
            }
        }
    }

    private fun owns(item: ScheduleItemDTO) =
        (authRepository.sessionState.value as? AppSessionState.Authenticated)?.user?.id == item.userId

    fun forgetRemoval(entry: ScheduleRemoval) {
        if (owns(entry.item) && entry.pendingId == null) viewModelScope.launch { scheduleRepository.forgetRemoval(entry) }
    }

    fun restoreRemoval(entry: ScheduleRemoval) {
        val item = entry.item
        if (!owns(item) || entry !in recentlyRemoved.value || !restoring.compareAndSet(null, item.id)) return
        viewModelScope.launch {
            try {
                if (entry.pendingId != null) {
                    val restored = scheduleRepository.undoQueuedRemoval(entry)
                    if (owns(item)) feedbackFlow.value = if (restored) CalendarFeedback("已撤销本机删除")
                        else CalendarFeedback("同步状态已变化，请核对最近删除记录后重试。", true)
                    return@launch
                }
                if (!scheduleRepository.hasReceipt(entry)) {
                    feedbackFlow.value = CalendarFeedback("记录已过期或失效，未更改日程。", true)
                    pruneRemovals()
                    return@launch
                }
                val result = scheduleRepository.listCalendarItems(
                    item.startAt, item.startAt.plusMinutes(1), includeCancelled = true,
                )
                if (!owns(item) || !scheduleRepository.hasReceipt(entry)) {
                    if (owns(item)) feedbackFlow.value = CalendarFeedback("撤销期限已过，未更改日程。", true)
                    pruneRemovals()
                    return@launch
                }
                if (result !is ApiResult.Success) {
                    feedbackFlow.value = CalendarFeedback("暂时无法核对云端日程。联网后可再次撤销删除。", true)
                    return@launch
                }
                val current = result.data.items.firstOrNull { it.id == item.id }
                if (current != null && owns(current) && current.meetingProposalId == null && current.status != ScheduleStatus.cancelled) {
                    forgetRemoval(entry)
                    feedbackFlow.value = CalendarFeedback("日程已在其他设备恢复，正在刷新")
                    refresh()
                    return@launch
                }
                if (current == null || !canRestoreRemoval(item, current)) {
                    feedbackFlow.value = CalendarFeedback("原日程已变化，未覆盖云端内容。请刷新日历核对。", true)
                    return@launch
                }
                val saved = scheduleRepository.updateItem(
                    item.id, UpdateScheduleItemRequest(status = item.status),
                    expectedUpdatedAt = current.updatedAt, requireConflictFree = true,
                )
                if (!owns(item)) return@launch
                when (saved) {
                    is ApiResult.Success -> {
                        forgetRemoval(entry)
                        feedbackFlow.value = CalendarFeedback("已恢复「${item.title}」及原来的完成状态")
                        refresh()
                    }
                    is ApiResult.HttpError -> feedbackFlow.value = CalendarFeedback(
                        ErrorMessageMapper.messageFor(saved) + "。请核对原时段后重试。", true,
                    )
                    is ApiResult.NetworkError -> feedbackFlow.value = CalendarFeedback(
                        "恢复结果尚未确认。联网后再次撤销会先核对云端状态。", true,
                    )
                }
            } finally {
                restoring.compareAndSet(item.id, null)
            }
        }
    }

    private suspend fun refreshAfterMutation() {
        energyRepository.fetchTodayEnergy()
        refresh()
    }

    private fun RescueSheetState.clearPreview() = copy(
        previewId = null, previewDay = null, previewZone = null, previewEpoch = null,
        previewBaselineVersion = null, isPreviewLoading = false, options = emptyList(),
        aiAnalysis = null, currentEnergyScore = null, currentEnergyTier = null,
    )

    fun openRescueSheet(reason: RescueTriggerReason? = null) {
        if (uiState.value.isOffline) {
            feedbackFlow.value = CalendarFeedback("紧急救援需要联网分析并同步日程", isError = true)
            return
        }
        if (rescueFlow.value.isApplying || rescueFlow.value.undoingSnapshotId != null) return
        val defaultReason = reason ?: RescueTriggerReason.urgent_task
        if (defaultReason != RescueTriggerReason.urgent_task) {
            val zone = zoneFor(authRepository.sessionState.value)
            val today = clock().atZone(zone).toLocalDate()
            if (currentDay() != today) openDay(today)
        }
        rescueFlow.update {
            it.clearPreview().copy(
                isOpen = true,
                showHistoryTab = false,
                triggerReason = defaultReason,
                errorMessage = null,
                successMessage = null,
            )
        }
        if (defaultReason != RescueTriggerReason.urgent_task) {
            previewRescueOptions()
        }
        loadRescueHistory()
    }

    fun openCaptureRescue(request: app.shixu.core.network.generated.models.RescueOptionsRequest, sessionKey: String) {
        val account = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
        if (sessionKey != "${account.user.id}:${authRepository.sessionEpoch.value}") return
        if (rescueFlow.value.isApplying || rescueFlow.value.undoingSnapshotId != null) return
        val task = request.urgentTask ?: return
        val zone = zoneFor(authRepository.sessionState.value)
        val deadline = task.deadlineAt.atZoneSameInstant(zone)
        openDay(request.day)
        rescueFlow.value = RescueSheetState(
            isOpen = true, triggerReason = request.triggerReason, urgentTitle = task.title,
            urgentNotes = task.notes.orEmpty(), urgentDurationMinutes = task.durationMinutes.toInt(),
            urgentCognitiveLoad = task.cognitiveLoad, urgentDeadlineMinuteOfDay = deadline.hour * 60 + deadline.minute,
            urgentDeadlineDayOffset = java.time.temporal.ChronoUnit.DAYS.between(request.day, deadline.toLocalDate()).toInt(),
        )
        loadRescueHistory()
    }

    fun closeRescueSheet() {
        if (rescueFlow.value.isApplying || rescueFlow.value.undoingSnapshotId != null) return
        historyGeneration++
        rescueFlow.update { it.clearPreview().copy(isOpen = false, blockedUndoId = null, errorMessage = null, successMessage = null) }
    }

    fun setRescueTab(showHistory: Boolean) {
        if (rescueFlow.value.isApplying || rescueFlow.value.undoingSnapshotId != null) return
        rescueFlow.update { it.copy(showHistoryTab = showHistory, errorMessage = null, successMessage = null) }
        if (showHistory) {
            loadRescueHistory()
        }
    }

    fun updateRescueState(transform: (RescueSheetState) -> RescueSheetState) {
        rescueFlow.update { old ->
            if (old.isApplying) return@update old
            val next = transform(old)
            if (old.triggerReason != next.triggerReason || old.includeAiAnalysis != next.includeAiAnalysis ||
                old.urgentTitle != next.urgentTitle || old.urgentNotes != next.urgentNotes ||
                old.urgentDurationMinutes != next.urgentDurationMinutes ||
                old.urgentCognitiveLoad != next.urgentCognitiveLoad ||
                old.urgentDeadlineDayOffset != next.urgentDeadlineDayOffset ||
                old.urgentDeadlineMinuteOfDay != next.urgentDeadlineMinuteOfDay
            ) next.clearPreview().copy(errorMessage = null, successMessage = null) else next
        }
    }

    fun previewRescueOptions() {
        val state = rescueFlow.value
        val day = currentDay()
        val zone = uiState.value.userZoneId
        val urgentTask = buildUrgentTaskOrError(state, day, zone)
        if (state.triggerReason == RescueTriggerReason.urgent_task && urgentTask == null) {
            return
        }

        if (!state.isOpen || state.showHistoryTab || state.isPreviewLoading || state.isApplying) return
        val id = UUID.randomUUID()
        val epoch = authRepository.sessionEpoch.value
        rescueFlow.value = state.clearPreview().copy(
            previewId = id, previewEpoch = epoch, previewDay = day, previewZone = zone,
            isPreviewLoading = true, errorMessage = null, successMessage = null,
        )
        viewModelScope.launch {
            fun active() = rescueFlow.value.previewId == id && authRepository.sessionEpoch.value == epoch
            if (!active()) return@launch
            val res = scheduleRepository.previewRescueOptions(
                day = day,
                triggerReason = state.triggerReason,
                urgentTask = urgentTask,
                includeAiAnalysis = if (state.includeAiAnalysis) null else false,
            )
            if (!active()) return@launch
            if (currentDay() != day || uiState.value.userZoneId != zone ||
                (res is ApiResult.Success && res.data.day != day)
            ) {
                rescueFlow.update { it.clearPreview().copy(errorMessage = "日期或时区已变化，请重新生成方案") }
                return@launch
            }
            when (res) {
                is ApiResult.Success -> {
                    val options = res.data.options
                    val chosen = options.firstOrNull { it.recommended && it.feasible }?.strategy
                        ?: options.firstOrNull { it.feasible }?.strategy
                        ?: options.firstOrNull { it.strategy == state.selectedStrategy }?.strategy
                        ?: options.firstOrNull()?.strategy
                        ?: RescueStrategy.protect_recovery
                    rescueFlow.update {
                        it.copy(
                            isPreviewLoading = false,
                            previewBaselineVersion = res.data.baselineVersion,
                            currentEnergyScore = res.data.currentEnergyScore?.toInt(),
                            currentEnergyTier = res.data.currentEnergyTier,
                            aiAnalysis = res.data.aiAnalysis,
                            options = options,
                            selectedStrategy = chosen,
                        )
                    }
                }

                is ApiResult.HttpError -> {
                    rescueFlow.update { it.copy(isPreviewLoading = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    rescueFlow.update { it.copy(isPreviewLoading = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }
            }
        }
    }

    fun applySelectedRescueOption() {
        val state = rescueFlow.value
        val day = currentDay()
        val zone = uiState.value.userZoneId
        val selectedPlan = state.options.firstOrNull { it.strategy == state.selectedStrategy }
        if (!state.isOpen || state.isApplying || state.isPreviewLoading || state.showHistoryTab) return
        val baseline = state.previewBaselineVersion
        val id = state.previewId
        if (id == null || state.previewDay != day || state.previewZone != zone ||
            state.previewEpoch != authRepository.sessionEpoch.value
        ) {
            rescueFlow.update { it.clearPreview().copy(errorMessage = "预览已失效，请重新生成方案") }
            return
        }
        if (selectedPlan == null || !selectedPlan.feasible || baseline.isNullOrBlank() || selectedPlan.optionHash.isBlank()) {
            rescueFlow.update { it.copy(errorMessage = "请先生成并选择一个救援方案") }
            return
        }

        val urgentTask = buildUrgentTaskOrError(state, day, zone)
        if (state.triggerReason == RescueTriggerReason.urgent_task && urgentTask == null) {
            return
        }

        rescueFlow.value = state.copy(isApplying = true, errorMessage = null, successMessage = null)
        // A failed response can follow a committed write. Retry this exact strategy with the same key.
        val key = UUID.nameUUIDFromBytes("$id:${selectedPlan.strategy}".toByteArray()).toString()
        viewModelScope.launch {
            fun active() = rescueFlow.value.previewId == id && authRepository.sessionEpoch.value == state.previewEpoch
            if (!active()) return@launch
            val result = scheduleRepository.applyRescueOption(
                idempotencyKey = key,
                day = day,
                baselineVersion = baseline,
                strategy = selectedPlan.strategy,
                triggerReason = state.triggerReason,
                urgentTask = urgentTask,
                expectedOptionHash = selectedPlan.optionHash,
            )
            if (!active()) return@launch
            when (result) {
                is ApiResult.Success -> {
                    rescueFlow.update {
                        it.copy(
                            isApplying = false,
                            options = emptyList(),
                            showHistoryTab = true,
                            successMessage = "已采用「${ShixuFormatters.rescueStrategyLabel(selectedPlan.strategy)}」方案，可在下方核对或撤销",
                        )
                    }
                    feedbackFlow.value = CalendarFeedback("已采用调整方案")
                    loadRescueHistory()
                    refreshAfterMutation()
                }

                is ApiResult.HttpError -> {
                    if (result.problem?.code == ErrorCode.STALE_BASELINE_VERSION) {
                        rescueFlow.update {
                            it.clearPreview().copy(
                                isApplying = false,
                                errorMessage = "日程已变化，请重新生成方案并核对时间",
                            )
                        }
                    } else {
                        rescueFlow.update {
                            it.copy(isApplying = false, errorMessage = ErrorMessageMapper.messageFor(result))
                        }
                    }
                }

                is ApiResult.NetworkError -> {
                    rescueFlow.update {
                        it.copy(isApplying = false, errorMessage = ErrorMessageMapper.messageFor(result))
                    }
                }
            }
        }
    }

    private var historyGeneration = 0L

    fun loadRescueHistory() {
        if (!rescueFlow.value.isOpen || rescueFlow.value.undoingSnapshotId != null) return
        val request = ++historyGeneration
        val epoch = authRepository.sessionEpoch.value
        rescueFlow.update { it.copy(historyLoading = true, historyError = null) }
        viewModelScope.launch {
            fun active() = request == historyGeneration && epoch == authRepository.sessionEpoch.value &&
                rescueFlow.value.isOpen
            if (!active()) return@launch
            val result = scheduleRepository.listRescueHistory()
            if (!active()) return@launch
            rescueFlow.update { state ->
                when (result) {
                    is ApiResult.Success -> state.copy(historyLoading = false, historySnapshots = result.data.snapshots)
                    is ApiResult.HttpError -> state.copy(historyLoading = false, historyError = ErrorMessageMapper.messageFor(result))
                    is ApiResult.NetworkError -> state.copy(historyLoading = false, historyError = ErrorMessageMapper.messageFor(result))
                }
            }
        }
    }

    fun undoSnapshot(snapshotId: UUID) {
        val state = rescueFlow.value
        if (!state.isOpen || !state.showHistoryTab || state.isApplying || state.historyLoading ||
            state.undoingSnapshotId != null || state.historyError != null || state.blockedUndoId == snapshotId ||
            state.historySnapshots.none { it.id == snapshotId && it.status == RescueSnapshotStatus.applied }
        ) return
        val epoch = authRepository.sessionEpoch.value
        val generation = ++historyGeneration
        rescueFlow.value = state.copy(undoingSnapshotId = snapshotId, errorMessage = null, successMessage = null)
        viewModelScope.launch {
            fun active() = generation == historyGeneration && epoch == authRepository.sessionEpoch.value
            if (!active()) return@launch
            val result = scheduleRepository.undoRescueSnapshot(snapshotId)
            if (!active()) return@launch
            val code = (result as? ApiResult.HttpError)?.problem?.code
            val reverted = result is ApiResult.Success || code == ErrorCode.ALREADY_REVERTED
            val conflict = code == ErrorCode.SNAPSHOT_RESTORE_CONFLICT
            rescueFlow.update { current ->
                if (reverted) {
                    current.clearPreview().copy(
                        undoingSnapshotId = null,
                        historySnapshots = current.historySnapshots.map {
                            if (it.id == snapshotId) it.copy(status = RescueSnapshotStatus.reverted) else it
                        },
                        successMessage = if (result is ApiResult.Success) "已撤销此次调整并恢复原日程"
                            else "这次调整已撤销，正在刷新日程",
                    )
                } else {
                    current.copy(
                        undoingSnapshotId = null,
                        blockedUndoId = if (conflict) snapshotId else current.blockedUndoId,
                        errorMessage = when (result) {
                            is ApiResult.HttpError -> if (conflict) "日程已有新变动，无法撤销。已保留当前安排。" else ErrorMessageMapper.messageFor(result)
                            is ApiResult.NetworkError -> "未能确认撤销结果，请联网后刷新记录再核对。"
                            is ApiResult.Success -> null
                        },
                    )
                }
            }
            loadRescueHistory()
            if (reverted || conflict || result is ApiResult.NetworkError) refreshAfterMutation()
        }
    }

    fun clearFeedback() {
        feedbackFlow.value = null
    }

    private fun buildUrgentTaskOrError(
        state: RescueSheetState,
        day: LocalDate,
        zone: ZoneId,
    ): UrgentTaskDTO? {
        if (state.triggerReason != RescueTriggerReason.urgent_task) return null
        val trimmedTitle = state.urgentTitle.trim()
        if (trimmedTitle.isEmpty()) {
            rescueFlow.update { it.copy(errorMessage = "请输入突发紧急任务标题") }
            return null
        }
        val deadlineDate = day.plusDays(state.urgentDeadlineDayOffset.toLong())
        val deadlineTime = LocalTime.of(
            (state.urgentDeadlineMinuteOfDay / 60).coerceIn(0, 23),
            (state.urgentDeadlineMinuteOfDay % 60).coerceIn(0, 59),
        )
        val deadlineAt = deadlineDate.atTime(deadlineTime).atZone(zone).toOffsetDateTime()
        if (!deadlineAt.toInstant().isAfter(clock())) {
            rescueFlow.update { it.copy(errorMessage = "紧急任务截止时间必须晚于当前时间") }
            return null
        }
        return UrgentTaskDTO(
            title = trimmedTitle,
            notes = state.urgentNotes.trim().ifEmpty { null },
            durationMinutes = state.urgentDurationMinutes.toLong().coerceIn(15L, 480L),
            cognitiveLoad = state.urgentCognitiveLoad,
            deadlineAt = deadlineAt,
        )
    }
}

// Only the status is restored. A calendar refresh may normalize the UTC offset.
internal fun canRestoreRemoval(before: ScheduleItemDTO, current: ScheduleItemDTO): Boolean =
    before.userId == current.userId && before.id == current.id &&
        before.meetingProposalId == null && current.meetingProposalId == null &&
        before.status != ScheduleStatus.cancelled && current.status == ScheduleStatus.cancelled &&
        before.title == current.title && before.startAt.isEqual(current.startAt) &&
        before.endAt.isEqual(current.endAt) && current.updatedAt.isEqual(before.updatedAt)
