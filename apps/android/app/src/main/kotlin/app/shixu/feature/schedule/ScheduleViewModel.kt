package app.shixu.feature.schedule

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.WsEvent
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.ErrorCode
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.RescueOptionPlan
import app.shixu.core.network.generated.models.RescueSnapshotRecord
import app.shixu.core.network.generated.models.RescueStrategy
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.SchedulePresentation
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import app.shixu.core.network.generated.models.UrgentTaskDTO
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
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
    val isPreviewLoading: Boolean = false,
    val isApplying: Boolean = false,
    val previewBaselineVersion: String? = null,
    val options: List<RescueOptionPlan> = emptyList(),
    val selectedStrategy: RescueStrategy = RescueStrategy.protect_recovery,
    val historyLoading: Boolean = false,
    val historySnapshots: List<RescueSnapshotRecord> = emptyList(),
    val undoingSnapshotId: UUID? = null,
    val errorMessage: String? = null,
    val successMessage: String? = null,
)

data class CalendarFeedback(val message: String, val isError: Boolean = false)

data class CalendarUiState(
    val selectedDay: LocalDate = LocalDate.now(),
    val today: LocalDate = selectedDay,
    val view: CalendarView = CalendarView.DAY,
    val ganttScale: GanttScale = GanttScale.WEEK,
    val range: CalendarRange = CalendarRange.day(selectedDay),
    val showEnergyOverlay: Boolean = true,
    val dayItems: List<ScheduleItemDTO> = emptyList(),
    val rangeItems: List<ScheduleItemDTO> = emptyList(),
    val energy: EnergyTodayResponse? = null,
    val isLoading: Boolean = false,
    val hasCompleteRange: Boolean = false,
    val rangeError: String? = null,
    val isOfflineReadOnly: Boolean = false,
    val baselineVersion: String? = null,
    val userZoneId: ZoneId = ZoneId.systemDefault(),
    val feedback: CalendarFeedback? = null,
    val editor: ScheduleEditorState? = null,
    val rescue: RescueSheetState = RescueSheetState(),
)

@HiltViewModel
class ScheduleViewModel @Inject constructor(
    private val scheduleRepository: ScheduleRepository,
    private val energyRepository: EnergyRepository,
    private val authRepository: AuthRepository,
    private val wsManager: ShixuWebSocketManager,
    private val clock: () -> Instant,
) : ViewModel() {

    private data class Selection(
        val day: LocalDate? = null,
        val view: CalendarView = CalendarView.DAY,
        val scale: GanttScale = GanttScale.WEEK,
    )

    private data class WindowKey(val accountId: UUID, val zone: ZoneId, val range: CalendarRange)

    private data class Window(
        val key: WindowKey,
        val items: List<ScheduleItemDTO>? = null,
        val isLoading: Boolean = false,
        val error: String? = null,
        val isOffline: Boolean = false,
    )

    private data class DatedEnergy(val accountId: UUID, val response: EnergyTodayResponse)

    private val selectionFlow = MutableStateFlow(Selection())
    private val showEnergyOverlayFlow = MutableStateFlow(true)
    private val feedbackFlow = MutableStateFlow<CalendarFeedback?>(null)
    private val editorFlow = MutableStateFlow<ScheduleEditorState?>(null)
    private val rescueFlow = MutableStateFlow(RescueSheetState())
    private val windowFlow = MutableStateFlow<Window?>(null)
    private val datedEnergyFlow = MutableStateFlow<DatedEnergy?>(null)
    private var refreshJob: Job? = null
    private var energyRefreshJob: Job? = null

    private val calendarContent = combine(
        selectionFlow,
        windowFlow,
        datedEnergyFlow,
        authRepository.sessionState,
        scheduleRepository.observeCachedItems(),
    ) { selection, window, datedEnergy, session, cached ->
        val zone = zoneFor(session)
        val today = clock().atZone(zone).toLocalDate()
        val day = selection.day ?: today
        val range = selection.view.range(day, selection.scale)
        val accountId = (session as? AppSessionState.Authenticated)?.user?.id
        val activeWindow = window?.takeIf { it.key == accountId?.let { id -> WindowKey(id, zone, range) } }
        val rangeItems = range.itemsInRange((activeWindow?.items ?: cached).filter { it.userId == accountId }, zone)

        CalendarUiState(
            selectedDay = day,
            today = today,
            view = selection.view,
            ganttScale = selection.scale,
            range = range,
            dayItems = CalendarRange.day(day).itemsInRange(rangeItems, zone),
            rangeItems = rangeItems,
            energy = datedEnergy?.takeIf {
                it.accountId == accountId && it.response.localDay == day && day != today && it.response.timezone == zone.id
            }?.response,
            isLoading = accountId != null && (activeWindow == null || activeWindow.isLoading),
            hasCompleteRange = activeWindow?.items != null && activeWindow.error == null,
            rangeError = activeWindow?.error,
            isOfflineReadOnly = activeWindow?.isOffline == true,
            userZoneId = zone,
        )
    }

    private val calendarStatus = combine(
        calendarContent, showEnergyOverlayFlow, energyRepository.todayEnergy,
        scheduleRepository.isOfflineReadOnly, scheduleRepository.baselineVersion,
    ) { calendar, showEnergy, todayEnergy, offline, baseline ->
        calendar.copy(
            showEnergyOverlay = showEnergy,
            energy = calendar.energy ?: todayEnergy?.takeIf {
                calendar.selectedDay == calendar.today && it.localDay == calendar.today && it.timezone == calendar.userZoneId.id
            },
            isOfflineReadOnly = calendar.isOfflineReadOnly || offline,
            baselineVersion = baseline,
        )
    }

    val uiState: StateFlow<CalendarUiState> = combine(
        calendarStatus, feedbackFlow, editorFlow, rescueFlow,
    ) { calendar, feedback, editor, rescue ->
        calendar.copy(feedback = feedback, editor = editor, rescue = rescue)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = CalendarUiState(),
    )

    init {
        viewModelScope.launch {
            authRepository.sessionState.map { (it as? AppSessionState.Authenticated)?.user?.id }
                .distinctUntilChanged().drop(1).collect {
                    refreshJob?.cancel()
                    energyRefreshJob?.cancel()
                    windowFlow.value = null
                    datedEnergyFlow.value = null
                    selectionFlow.value = Selection()
                    feedbackFlow.value = null
                    editorFlow.value = null
                    rescueFlow.value = RescueSheetState()
                }
        }
    }

    fun selectDay(day: LocalDate) {
        selectionFlow.update { it.copy(day = day) }
        refreshWindow(forceSchedule = false)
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
        selectionFlow.update { it.copy(view = view) }
        refreshWindow(forceSchedule = false)
    }

    fun selectGanttScale(scale: GanttScale) {
        selectionFlow.update { it.copy(scale = scale) }
        refreshWindow(forceSchedule = false)
    }

    fun toggleEnergyOverlay() {
        showEnergyOverlayFlow.update { !it }
    }

    fun refresh() {
        refreshWindow(forceSchedule = true)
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

    private fun refreshWindow(forceSchedule: Boolean) {
        val account = authRepository.sessionState.value as? AppSessionState.Authenticated ?: return
        val zone = zoneFor(account)
        val today = clock().atZone(zone).toLocalDate()
        val selection = selectionFlow.value
        val day = selection.day ?: today
        val range = selection.view.range(day, selection.scale)
        val key = WindowKey(account.user.id, zone, range)
        val previous = windowFlow.value?.takeIf { it.key == key }
        if (forceSchedule || previous?.isLoading != true && (previous?.items == null || previous.error != null)) {
            refreshJob?.cancel()
            windowFlow.value = Window(key, items = previous?.items, isLoading = true, isOffline = previous?.isOffline == true)
            refreshJob = viewModelScope.launch {
                windowFlow.value = when (val result = scheduleRepository.listCalendarItems(range.startAt(zone), range.endAt(zone))) {
                    is ApiResult.Success -> Window(key, items = result.data.items)
                    is ApiResult.HttpError -> Window(key, items = previous?.items, error = ErrorMessageMapper.messageFor(result))
                    is ApiResult.NetworkError -> Window(key, items = previous?.items, error = ErrorMessageMapper.messageFor(result), isOffline = result.isOffline)
                }
            }
        }
        energyRefreshJob?.cancel()
        energyRefreshJob = viewModelScope.launch {
            if (day != today && (selection.view == CalendarView.DAY || selection.view == CalendarView.WEEK || selection.view == CalendarView.LIST)) {
                val response = energyRepository.fetchEnergyForDay(day)
                if (response is ApiResult.Success) datedEnergyFlow.value = DatedEnergy(account.user.id, response.data)
            } else if (day == today && energyRepository.todayEnergy.value?.localDay != day) {
                energyRepository.fetchTodayEnergy()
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
        editorFlow.update { current -> current?.let(transform) }
    }

    fun saveEditor(allowOverlap: Boolean = false) {
        val current = editorFlow.value?.takeUnless { it.isSaving } ?: return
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

        viewModelScope.launch {
            editorFlow.update { it?.copy(isSaving = true, errorMessage = null, overlapConflictDetail = null) }
            val result = if (existing == null) {
                scheduleRepository.createItem(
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
            } else if (current.isTeamManagedMeeting) {
                // 团队关联会议仅允许更新备注、提前提醒或标为已完成
                scheduleRepository.updateItem(
                    existing.id,
                    UpdateScheduleItemRequest(
                        notes = current.notes.trim(),
                        reminderMinutes = current.reminderMinutes.toLong(),
                        status = if (current.status == ScheduleStatus.completed) ScheduleStatus.completed else null,
                    ),
                )
            } else {
                scheduleRepository.updateItem(
                    existing.id,
                    UpdateScheduleItemRequest(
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
            }

            when (result) {
                is ApiResult.Success -> {
                    editorFlow.value = null
                    feedbackFlow.value = CalendarFeedback(if (existing == null) "已创建日程" else "日程已更新")
                    refreshAfterMutation()
                }

                is ApiResult.HttpError -> {
                    val code = result.problem?.code
                    val msg = ErrorMessageMapper.messageFor(result)
                    if (code == ErrorCode.CONFLICT_SCHEDULE_OVERLAP) {
                        editorFlow.update { it?.copy(isSaving = false, overlapConflictDetail = msg, errorMessage = null) }
                    } else {
                        editorFlow.update { it?.copy(isSaving = false, errorMessage = msg) }
                    }
                }

                is ApiResult.NetworkError -> {
                    editorFlow.update { it?.copy(isSaving = false, errorMessage = ErrorMessageMapper.messageFor(result)) }
                }
            }
        }
    }

    fun deleteEditingItem() {
        val existing = editorFlow.value?.takeUnless { it.isSaving }?.editingItem ?: return
        viewModelScope.launch {
            editorFlow.update { it?.copy(isSaving = true, errorMessage = null) }
            when (val res = scheduleRepository.deleteItem(existing.id)) {
                is ApiResult.Success -> {
                    editorFlow.value = null
                    feedbackFlow.value = CalendarFeedback("已取消日程并释放时段")
                    refreshAfterMutation()
                }

                is ApiResult.HttpError -> {
                    editorFlow.update { it?.copy(isSaving = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    editorFlow.update { it?.copy(isSaving = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }
            }
        }
    }

    private suspend fun refreshAfterMutation() {
        energyRepository.fetchTodayEnergy()
        refresh()
    }

    fun openRescueSheet(reason: RescueTriggerReason? = null) {
        val defaultReason = reason ?: RescueTriggerReason.urgent_task
        if (defaultReason != RescueTriggerReason.urgent_task) {
            val zone = zoneFor(authRepository.sessionState.value)
            val today = clock().atZone(zone).toLocalDate()
            if (currentDay() != today) openDay(today)
        }
        rescueFlow.update {
            it.copy(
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
        rescueFlow.update { it.copy(isOpen = false, errorMessage = null, successMessage = null) }
    }

    fun setRescueTab(showHistory: Boolean) {
        rescueFlow.update { it.copy(showHistoryTab = showHistory, errorMessage = null, successMessage = null) }
        if (showHistory) {
            loadRescueHistory()
        }
    }

    fun updateRescueState(transform: (RescueSheetState) -> RescueSheetState) {
        rescueFlow.update(transform)
    }

    fun previewRescueOptions() {
        val state = rescueFlow.value
        val day = currentDay()
        val zone = uiState.value.userZoneId
        val urgentTask = buildUrgentTaskOrError(state, day, zone)
        if (state.triggerReason == RescueTriggerReason.urgent_task && urgentTask == null) {
            return
        }

        viewModelScope.launch {
            rescueFlow.update { it.copy(isPreviewLoading = true, errorMessage = null, successMessage = null) }
            when (val res = scheduleRepository.previewRescueOptions(day, state.triggerReason, urgentTask)) {
                is ApiResult.Success -> {
                    val options = res.data.options
                    val chosen = options.firstOrNull { it.strategy == state.selectedStrategy }?.strategy
                        ?: options.firstOrNull()?.strategy
                        ?: RescueStrategy.protect_recovery
                    rescueFlow.update {
                        it.copy(
                            isPreviewLoading = false,
                            previewBaselineVersion = res.data.baselineVersion,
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
        val baseline = state.previewBaselineVersion ?: uiState.value.baselineVersion
        if (selectedPlan == null || baseline.isNullOrBlank()) {
            rescueFlow.update { it.copy(errorMessage = "请先生成并选择一个救援方案") }
            return
        }

        val urgentTask = buildUrgentTaskOrError(state, day, zone)
        if (state.triggerReason == RescueTriggerReason.urgent_task && urgentTask == null) {
            return
        }

        viewModelScope.launch {
            rescueFlow.update { it.copy(isApplying = true, errorMessage = null, successMessage = null) }
            val result = scheduleRepository.applyRescueOption(
                day = day,
                baselineVersion = baseline,
                strategy = selectedPlan.strategy,
                triggerReason = state.triggerReason,
                urgentTask = urgentTask,
                expectedOptionHash = selectedPlan.optionHash,
            )
            when (result) {
                is ApiResult.Success -> {
                    rescueFlow.update {
                        it.copy(
                            isApplying = false,
                            options = emptyList(),
                            successMessage = "已应用「${selectedPlan.strategy.value}」救援方案并记录快照，可随时撤销",
                        )
                    }
                    feedbackFlow.value = CalendarFeedback("已应用救援方案")
                    refreshAfterMutation()
                    loadRescueHistory()
                }

                is ApiResult.HttpError -> {
                    if (result.problem?.code == ErrorCode.STALE_BASELINE_VERSION) {
                        rescueFlow.update {
                            it.copy(
                                isApplying = false,
                                errorMessage = ErrorMessageMapper.messageFor(result),
                            )
                        }
                        previewRescueOptions()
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

    fun loadRescueHistory() {
        viewModelScope.launch {
            rescueFlow.update { it.copy(historyLoading = true) }
            when (val res = scheduleRepository.listRescueHistory()) {
                is ApiResult.Success -> {
                    rescueFlow.update { it.copy(historyLoading = false, historySnapshots = res.data.snapshots) }
                }

                is ApiResult.HttpError -> {
                    rescueFlow.update { it.copy(historyLoading = false, errorMessage = ErrorMessageMapper.messageFor(res)) }
                }

                is ApiResult.NetworkError -> {
                    rescueFlow.update { it.copy(historyLoading = false) }
                }
            }
        }
    }

    fun undoSnapshot(snapshotId: UUID) {
        viewModelScope.launch {
            rescueFlow.update { it.copy(undoingSnapshotId = snapshotId, errorMessage = null, successMessage = null) }
            when (val res = scheduleRepository.undoRescueSnapshot(snapshotId)) {
                is ApiResult.Success -> {
                    rescueFlow.update {
                        it.copy(
                            undoingSnapshotId = null,
                            successMessage = "已原子撤销该救援方案并还原受影响日程",
                        )
                    }
                    refreshAfterMutation()
                    loadRescueHistory()
                }

                is ApiResult.HttpError -> {
                    rescueFlow.update {
                        it.copy(undoingSnapshotId = null, errorMessage = ErrorMessageMapper.messageFor(res))
                    }
                    loadRescueHistory()
                }

                is ApiResult.NetworkError -> {
                    rescueFlow.update {
                        it.copy(undoingSnapshotId = null, errorMessage = ErrorMessageMapper.messageFor(res))
                    }
                }
            }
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
