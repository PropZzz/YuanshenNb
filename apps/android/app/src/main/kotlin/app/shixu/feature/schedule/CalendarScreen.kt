package app.shixu.feature.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.HourlyEnergyPoint
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.LoadingSkeletonCard
import app.shixu.core.ui.components.OverloadAlertCard
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.workbenchSlideIn
import app.shixu.core.ui.components.workbenchSlideOut
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.schedule.importing.ScheduleImportSheet
import app.shixu.feature.schedule.importing.ScheduleImportViewModel
import java.time.LocalDate
import java.time.ZoneId
import app.shixu.feature.assistant.AssistantLaunchRequest
import app.shixu.core.network.generated.models.AssistantUIContext
import androidx.compose.material3.TextButton

@Composable
fun CalendarScreen(
    viewModel: ScheduleViewModel = activityHiltViewModel(),
    onOpenAssistant: ((AssistantLaunchRequest) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val importViewModel: ScheduleImportViewModel = activityHiltViewModel()
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var showImport by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val feedback = state.feedback
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val openItem: (ScheduleItemDTO) -> Unit = { detailId = it.id.toString() }
    LaunchedEffect(lifecycle, state.userZoneId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.refresh()
            viewModel.observeRealtimeUpdates()
        }
    }
    LaunchedEffect(feedback) {
        if (feedback != null && !feedback.isError) {
            snackbar.showSnackbar(feedback.message, duration = SnackbarDuration.Short)
            viewModel.clearFeedback()
        }
    }

    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                CalendarToolbar(
                    state = state,
                    onSelectView = viewModel::selectView,
                    onSelectDay = viewModel::selectDay,
                    onStepPeriod = viewModel::shiftPeriod,
                    onRefresh = viewModel::refresh,
                    onToggleEnergy = viewModel::toggleEnergyOverlay,
                    onCreate = { viewModel.openCreateEditor() },
                    onImport = { showImport = true },
                    onRescue = { viewModel.openRescueSheet() },
                )
                if (onOpenAssistant != null) TextButton(onClick = { onOpenAssistant(AssistantLaunchRequest(AssistantUIContext(activeRoute = "calendar", focusedDay = state.selectedDay))) }) { Text("与 AI 讨论这天的安排") }
            }
            if (state.isOfflineReadOnly) {
                item {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.CloudOff,
                        title = "离线只读模式",
                        message = "当前显示上次同步的记录，所选范围可能不完整。恢复联网后可刷新和编辑。",
                        actionLabel = "重试",
                        onAction = viewModel::refresh,
                    )
                }
            } else if (state.rangeError != null) {
                item {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "日程暂未同步",
                        message = state.rangeError.orEmpty(),
                        actionLabel = "重试",
                        onAction = viewModel::refresh,
                    )
                }
            }

            feedback?.takeIf { it.isError }?.let { error ->
                item {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "日程同步提示",
                        message = error.message,
                        actionLabel = "关闭",
                        onAction = viewModel::clearFeedback,
                    )
                }
            }

            state.energy?.overloadAlert?.takeIf { state.selectedDay == state.today }?.let { alert ->
                item {
                    OverloadAlertCard(
                        alert = alert,
                        onOpenRescue = { viewModel.openRescueSheet(alert.triggerReason) },
                    )
                    if (onOpenAssistant != null) TextButton(onClick = { onOpenAssistant(AssistantLaunchRequest(AssistantUIContext(activeRoute = "calendar", focusedDay = state.selectedDay), "今天精力过载，请核对我的日程和精力，帮我减负重排并给出待确认方案。", true)) }) { Text("让 AI 帮我减负重排") }
                }
            }

            item(key = "calendar-pane") {
                CalendarDiagram(state, viewModel::selectDay, viewModel::selectGanttScale, openItem)
            }

            if (!state.showRangeLoading && (state.view == CalendarView.LIST || state.view == CalendarView.MONTH || state.view == CalendarView.WEEK)) {
                if (state.view != CalendarView.LIST) {
                    item { SelectedDayAgendaHeader(state, onOpenDay = viewModel::openDay) }
                }
                if (state.dayItems.isEmpty()) {
                    item {
                        val canCreate = state.hasCompleteRange && !state.isOfflineReadOnly
                        EmptyStateCard(
                            icon = Icons.Outlined.CalendarToday,
                            title = if (state.hasCompleteRange) "所选日期暂无日程" else "所选日期暂无缓存日程",
                            description = if (state.hasCompleteRange) "安排一件想完成的事。" else "联网后刷新，查看完整日程。",
                            actionLabel = if (canCreate) "新增当天日程" else null,
                            onAction = if (canCreate) ({ viewModel.openCreateEditor() }) else null,
                        )
                    }
                } else {
                    items(state.dayItems, key = { it.id.toString() }) { item ->
                        ScheduleItemCard(item = item, zoneId = state.userZoneId, onClick = { openItem(item) })
                    }
                }
            }

            item { Box(modifier = Modifier.height(16.dp)) }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 4.dp))
    }

    state.rangeItems.firstOrNull { it.id.toString() == detailId }?.let { item ->
        ScheduleDetailSheet(
            item = item,
            zone = state.userZoneId,
            canEdit = !state.isOfflineReadOnly,
            onDismiss = { detailId = null },
            onEdit = {
                detailId = null
                viewModel.openEditEditor(item)
            },
            onAdjustWithAI = onOpenAssistant?.let { launch -> { detailId = null; launch(AssistantLaunchRequest(AssistantUIContext(activeRoute = "calendar", focusedDay = state.selectedDay, selectedItemId = item.id, selectedItemTitle = item.title), "请核对并帮我调整这个日程：${item.title}")) } },
        )
    }

    state.editor?.let { editorState ->
        ScheduleEditorSheet(
            state = editorState,
            onUpdate = viewModel::updateEditor,
            onSave = viewModel::saveEditor,
            onDelete = viewModel::deleteEditingItem,
            onDismiss = viewModel::dismissEditor,
            onAdjustWithAI = editorState.editingItem?.let { item -> onOpenAssistant?.let { launch -> { viewModel.dismissEditor(); launch(AssistantLaunchRequest(AssistantUIContext(activeRoute = "calendar", focusedDay = state.selectedDay, selectedItemId = item.id, selectedItemTitle = item.title), "请核对并帮我调整这个日程：${item.title}")) } } },
        )
    }

    if (showImport) {
        ScheduleImportSheet(importViewModel, state.isOfflineReadOnly, onDismiss = { showImport = false }, onChanged = viewModel::refresh)
    }

    if (state.rescue.isOpen) {
        RescueBottomSheet(
            state = state.rescue,
            selectedDay = state.selectedDay,
            zoneId = state.userZoneId,
            onDismiss = viewModel::closeRescueSheet,
            onSelectTab = viewModel::setRescueTab,
            onUpdateState = viewModel::updateRescueState,
            onPreview = viewModel::previewRescueOptions,
            onApply = viewModel::applySelectedRescueOption,
            onUndoSnapshot = viewModel::undoSnapshot,
        )
    }
}

private val CalendarUiState.showRangeLoading: Boolean
    get() = isLoading && !hasCompleteRange && rangeItems.isEmpty()

@Composable
private fun CalendarDiagram(
    state: CalendarUiState,
    onSelectDay: (LocalDate) -> Unit,
    onGanttScale: (GanttScale) -> Unit,
    onOpenItem: (ScheduleItemDTO) -> Unit,
) {
    AnimatedContent(
        targetState = state,
        contentKey = { it.view to it.range },
        transitionSpec = {
            val direction = when {
                initialState.view != targetState.view -> if (targetState.view > initialState.view) 1 else -1
                targetState.range.start < initialState.range.start -> -1
                else -> 1
            }
            (workbenchSlideIn(direction, distance = 0.08f) togetherWith workbenchSlideOut(direction, distance = 0.04f)).using(null)
        },
        label = "Calendar view transition",
    ) { pane ->
        if (pane.showRangeLoading) {
            LoadingSkeletonCard(lines = 4)
        } else {
            val isCurrent = pane.view == state.view && pane.range == state.range
            val selectDay: (LocalDate) -> Unit = { if (isCurrent) onSelectDay(it) }
            val openItem: (ScheduleItemDTO) -> Unit = { if (isCurrent) onOpenItem(it) }
            when (pane.view) {
                CalendarView.DAY -> CalendarTimeMap(
                    day = pane.selectedDay,
                    zone = pane.userZoneId,
                    items = pane.dayItems,
                    energyPoints = if (pane.showEnergyOverlay) pane.energy?.hourlyCurve.orEmpty() else emptyList(),
                    complete = pane.hasCompleteRange,
                    onOpenItem = openItem,
                )
                CalendarView.WEEK -> CalendarWeekMap(pane, onSelectDay = selectDay, onOpenItem = openItem)
                CalendarView.MONTH -> CalendarMonthMap(pane, onSelectDay = selectDay)
                CalendarView.GANTT -> CalendarGanttMap(pane, { if (isCurrent) onGanttScale(it) }, selectDay, openItem)
                CalendarView.LIST -> {
                    val points = pane.energy?.hourlyCurve.orEmpty()
                    if (pane.showEnergyOverlay && points.isNotEmpty()) HourlyEnergyHeatRibbon(points, pane.userZoneId)
                }
            }
        }
    }
}

@Composable
private fun HourlyEnergyHeatRibbon(
    points: List<HourlyEnergyPoint>,
    zoneId: ZoneId,
) {
    val semantic = LocalShixuSemanticColors.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("当日精力热区色带（${points.size} 个本地整点）", style = MaterialTheme.typography.labelLarge)
                Text("深绿峰值 · 蓝平稳 · 琥珀偏紧 · 红透支", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .clip(RoundedCornerShape(6.dp)),
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                points.forEach { pt ->
                    val color = when (pt.tier) {
                        EnergyTier.peak -> semantic.peak
                        EnergyTier.steady -> semantic.steady
                        EnergyTier.strained -> semantic.strained
                        EnergyTier.depleted -> semantic.depleted
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .background(color),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val firstHour = points.firstOrNull()?.hourStartAt?.atZoneSameInstant(zoneId)?.hour ?: 0
                val midPoint = points.getOrNull(points.size / 2)
                val lastHour = points.lastOrNull()?.hourStartAt?.atZoneSameInstant(zoneId)?.hour ?: 23
                Text("%02d:00".format(firstHour), style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle))
                midPoint?.let {
                    Text(
                        text = "%02d:00 (${it.score})".format(it.hourStartAt.atZoneSameInstant(zoneId).hour),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    )
                }
                Text("%02d:00".format(lastHour), style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleItemCard(
    item: ScheduleItemDTO,
    zoneId: ZoneId,
    onClick: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val accent = when (item.flexibility) {
        Flexibility.hard_locked -> MaterialTheme.colorScheme.error
        Flexibility.focus_shield -> semantic.peak
        Flexibility.flexible -> MaterialTheme.colorScheme.secondary
    }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zoneId),
                    style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "${item.durationMinutes} min · ${ShixuFormatters.scheduleStatusLabel(item.status)}",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(item.title, style = MaterialTheme.typography.titleMedium)
            if (item.notes.isNotBlank()) {
                Text(
                    text = item.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TagPill(ShixuFormatters.categoryLabel(item.category))
                item.presentation?.attributeTag?.let { TagPill(it.appearance.label) }
                item.presentation?.goalTitle?.let { TagPill(it) }
                TagPill(ShixuFormatters.cognitiveLoadLabel(item.cognitiveLoad))
                TagPill(ShixuFormatters.flexibilityLabel(item.flexibility))
                if (item.reminderMinutes > 0L) {
                    TagPill("提前 ${item.reminderMinutes}m 闹钟")
                }
                if (item.meetingProposalId != null) {
                    TagPill("团队会议托管", icon = Icons.Outlined.Lock)
                } else if (item.flexibility == Flexibility.focus_shield) {
                    TagPill("心流保护", icon = Icons.Outlined.Shield)
                }
            }
        }
    }
}

@Composable
private fun TagPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = RoundedCornerShape(999.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            icon?.let {
                Icon(it, contentDescription = null, modifier = Modifier.padding(end = 1.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall)
        }
    }
}
