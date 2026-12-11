package app.shixu.feature.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.database.PendingScheduleMutationEntity
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.AssistantUIContext
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.HourlyEnergyPoint
import app.shixu.core.network.generated.models.OverloadAlert
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LoadingSkeletonCard
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.components.workbenchSlideIn
import app.shixu.core.ui.components.workbenchSlideOut
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantLaunchRequest
import app.shixu.feature.schedule.importing.ScheduleImportSheet
import app.shixu.feature.schedule.importing.ScheduleImportViewModel
import java.time.LocalDate
import java.time.ZoneId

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
    val semantic = LocalShixuSemanticColors.current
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
        if (state.view == CalendarView.DAY && !state.showRangeLoading) {
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CalendarToolbar(
                    state = state,
                    onSelectView = viewModel::selectView,
                    onSelectDay = viewModel::selectDay,
                    onStepPeriod = viewModel::shiftPeriod,
                    onRefresh = viewModel::refresh,
                    onToggleEnergy = viewModel::toggleEnergyOverlay,
                    onImport = { showImport = true },
                    onRescue = { viewModel.openRescueSheet() },
                    onOpenAssistant =
                        onOpenAssistant?.let { launch ->
                            {
                                launch(
                                    AssistantLaunchRequest(
                                        AssistantUIContext(
                                            activeRoute = "calendar",
                                            focusedDay = state.selectedDay,
                                        )
                                    )
                                )
                            }
                        },
                )
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (state.isOffline)
                        CalendarGlassBanner(
                            Icons.Outlined.CloudOff,
                            semantic.warning,
                            "离线工作模式",
                            "更改将在联网后同步，待同步 ${state.pendingSyncCount} 项。",
                            "重试",
                            viewModel::refresh,
                        )
                    else if (state.pendingSyncCount > 0)
                        CalendarGlassBanner(
                            Icons.Outlined.CloudUpload,
                            semantic.steady,
                            "有 ${state.pendingSyncCount} 项待同步",
                            "本地更改已保存。",
                            if (state.isSyncingQueue) "同步中" else "同步",
                            { if (!state.isSyncingQueue) viewModel.syncPendingNow() },
                        )
                    else
                        state.rangeError?.let {
                            CalendarGlassBanner(
                                Icons.Outlined.WarningAmber,
                                semantic.warning,
                                "日程暂未同步",
                                it,
                                "重试",
                                viewModel::refresh,
                            )
                        }
                    if (state.conflictMutations.isNotEmpty())
                        ConflictMutationsBanner(
                            state.conflictMutations,
                            state.rangeItems,
                            state.isSyncingQueue,
                            viewModel::retryConflict,
                            viewModel::discardConflict,
                        )
                    feedback
                        ?.takeIf { it.isError }
                        ?.let {
                            CalendarGlassBanner(
                                Icons.Outlined.WarningAmber,
                                semantic.warning,
                                "日程同步提示",
                                it.message,
                                "关闭",
                                viewModel::clearFeedback,
                            )
                        }
                    state.energy
                        ?.overloadAlert
                        ?.takeIf { state.selectedDay == state.today }
                        ?.let { alert ->
                            CalendarOverloadGlassBanner(
                                alert,
                                { viewModel.openRescueSheet(alert.triggerReason) },
                                null,
                            )
                        }
                }
                CalendarTimeMap(
                    state.selectedDay,
                    state.userZoneId,
                    state.dayItems,
                    if (state.showEnergyOverlay) state.energy?.hourlyCurve.orEmpty()
                    else emptyList(),
                    state.hasCompleteRange,
                    openItem,
                    modifier =
                        Modifier.weight(1f)
                            .padding(bottom = LocalShixuDockBottomPadding.current + 8.dp),
                    showEnergy = state.showEnergyOverlay,
                    onToggleEnergy = viewModel::toggleEnergyOverlay,
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                contentPadding =
                    PaddingValues(top = 4.dp, bottom = LocalShixuDockBottomPadding.current),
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
                        onImport = { showImport = true },
                        onRescue = { viewModel.openRescueSheet() },
                        onOpenAssistant =
                            onOpenAssistant?.let { launch ->
                                {
                                    launch(
                                        AssistantLaunchRequest(
                                            AssistantUIContext(
                                                activeRoute = "calendar",
                                                focusedDay = state.selectedDay,
                                            )
                                        )
                                    )
                                }
                            },
                    )
                }

                if (state.isOffline) {
                    item {
                        val offlineMessage = buildString {
                            append("离线模式，新增或修改的日程将在联网后自动同步。")
                            if (state.pendingSyncCount > 0) {
                                append(" 当前有 ${state.pendingSyncCount} 项待同步。")
                            }
                        }
                        CalendarGlassBanner(
                            icon = Icons.Outlined.CloudOff,
                            accent = semantic.warning,
                            title = "离线工作模式",
                            message = offlineMessage,
                            actionLabel = "立即重试",
                            onAction = viewModel::refresh,
                        )
                    }
                } else if (state.pendingSyncCount > 0) {
                    item {
                        CalendarGlassBanner(
                            icon = Icons.Outlined.CloudUpload,
                            accent = semantic.steady,
                            title = "有 ${state.pendingSyncCount} 项本地日程待同步",
                            message = "已检测到网络连接，可点击立即同步上传本地修改。",
                            actionLabel = if (state.isSyncingQueue) "同步中..." else "立即同步",
                            onAction = { if (!state.isSyncingQueue) viewModel.syncPendingNow() },
                        )
                    }
                } else if (state.rangeError != null) {
                    item {
                        CalendarGlassBanner(
                            icon = Icons.Outlined.WarningAmber,
                            accent = semantic.warning,
                            title = "日程暂未同步",
                            message = state.rangeError.orEmpty(),
                            actionLabel = "重试",
                            onAction = viewModel::refresh,
                        )
                    }
                }

                if (state.conflictMutations.isNotEmpty()) {
                    item {
                        ConflictMutationsBanner(
                            conflicts = state.conflictMutations,
                            rangeItems = state.rangeItems,
                            isSyncing = state.isSyncingQueue,
                            onRetry = viewModel::retryConflict,
                            onDiscard = viewModel::discardConflict,
                        )
                    }
                }

                feedback
                    ?.takeIf { it.isError }
                    ?.let { error ->
                        item {
                            CalendarGlassBanner(
                                icon = Icons.Outlined.WarningAmber,
                                accent = semantic.warning,
                                title = "日程同步提示",
                                message = error.message,
                                actionLabel = "关闭",
                                onAction = viewModel::clearFeedback,
                            )
                        }
                    }

                state.energy
                    ?.overloadAlert
                    ?.takeIf { state.selectedDay == state.today }
                    ?.let { alert ->
                        item {
                            CalendarOverloadGlassBanner(
                                alert = alert,
                                onOpenRescue = { viewModel.openRescueSheet(alert.triggerReason) },
                                onOpenAssistant =
                                    onOpenAssistant?.let { launch ->
                                        {
                                            launch(
                                                AssistantLaunchRequest(
                                                    AssistantUIContext(
                                                        activeRoute = "calendar",
                                                        focusedDay = state.selectedDay,
                                                    ),
                                                    "今天精力过载，请核对我的日程和精力，帮我减负重排并给出待确认方案。",
                                                    true,
                                                )
                                            )
                                        }
                                    },
                            )
                        }
                    }

                item(key = "calendar-pane") {
                    CalendarDiagram(
                        state,
                        viewModel::selectDay,
                        viewModel::selectGanttScale,
                        openItem,
                    )
                }

                if (
                    !state.showRangeLoading &&
                        (state.view == CalendarView.LIST ||
                            state.view == CalendarView.MONTH ||
                            state.view == CalendarView.WEEK)
                ) {
                    if (state.view != CalendarView.LIST) {
                        item { SelectedDayAgendaHeader(state, onOpenDay = viewModel::openDay) }
                    }
                    if (state.dayItems.isEmpty()) {
                        item {
                            EmptyStateCard(
                                icon = Icons.Outlined.CalendarToday,
                                title = "暂无日程",
                                description =
                                    if (state.hasCompleteRange) "点击右下角 + 安排一件想完成的事。"
                                    else "可先新建日程，联网后将自动同步。",
                                actionLabel = "新增当天日程",
                                onAction = { viewModel.openCreateEditor(day = state.selectedDay) },
                            )
                        }
                    } else {
                        items(state.dayItems, key = { it.id.toString() }) { item ->
                            ScheduleItemCard(
                                item = item,
                                syncState = state.syncStatesByItemId[item.id],
                                zoneId = state.userZoneId,
                                onClick = { openItem(item) },
                            )
                        }
                    }
                }
            }
        }
        SnackbarHost(
            snackbar,
            Modifier.align(Alignment.BottomCenter)
                .padding(start = 16.dp, end = 16.dp, bottom = LocalShixuDockBottomPadding.current),
        )
    }

    state.rangeItems
        .firstOrNull { it.id.toString() == detailId }
        ?.let { item ->
            ScheduleDetailSheet(
                item = item,
                zone = state.userZoneId,
                syncState = state.syncStatesByItemId[item.id],
                isOffline = state.isOffline,
                canEdit = true,
                onDismiss = { detailId = null },
                onEdit = {
                    detailId = null
                    viewModel.openEditEditor(item)
                },
                onAdjustWithAI =
                    onOpenAssistant?.let { launch ->
                        {
                            detailId = null
                            launch(
                                AssistantLaunchRequest(
                                    AssistantUIContext(
                                        activeRoute = "calendar",
                                        focusedDay = state.selectedDay,
                                        selectedItemId = item.id,
                                        selectedItemTitle = item.title,
                                    ),
                                    "请核对并帮我调整这个日程：${item.title}",
                                )
                            )
                        }
                    },
            )
        }

    state.editor?.let { editorState ->
        ScheduleEditorSheet(
            state = editorState,
            isOffline = state.isOffline,
            onUpdate = viewModel::updateEditor,
            onSave = viewModel::saveEditor,
            onDelete = viewModel::deleteEditingItem,
            onDismiss = viewModel::dismissEditor,
            onAdjustWithAI =
                editorState.editingItem?.let { item ->
                    onOpenAssistant?.let { launch ->
                        {
                            viewModel.dismissEditor()
                            launch(
                                AssistantLaunchRequest(
                                    AssistantUIContext(
                                        activeRoute = "calendar",
                                        focusedDay = state.selectedDay,
                                        selectedItemId = item.id,
                                        selectedItemTitle = item.title,
                                    ),
                                    "请核对并帮我调整这个日程：${item.title}",
                                )
                            )
                        }
                    }
                },
        )
    }

    if (showImport) {
        ScheduleImportSheet(
            importViewModel,
            state.isOffline,
            onDismiss = { showImport = false },
            onChanged = viewModel::refresh,
        )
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
    val reducedMotion = rememberReducedMotion()
    AnimatedContent(
        targetState = state,
        contentKey = { it.view to it.range },
        transitionSpec = {
            val direction =
                when {
                    initialState.view != targetState.view ->
                        if (targetState.view > initialState.view) 1 else -1
                    targetState.range.start < initialState.range.start -> -1
                    else -> 1
                }
            if (reducedMotion)
                (androidx.compose.animation.EnterTransition.None togetherWith
                        androidx.compose.animation.ExitTransition.None)
                    .using(null)
            else
                (workbenchSlideIn(direction, distance = 0.08f) togetherWith
                        workbenchSlideOut(direction, distance = 0.04f))
                    .using(null)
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
                CalendarView.DAY ->
                    CalendarTimeMap(
                        day = pane.selectedDay,
                        zone = pane.userZoneId,
                        items = pane.dayItems,
                        energyPoints =
                            if (pane.showEnergyOverlay) pane.energy?.hourlyCurve.orEmpty()
                            else emptyList(),
                        complete = pane.hasCompleteRange,
                        onOpenItem = openItem,
                    )
                CalendarView.WEEK ->
                    CalendarWeekMap(pane, onSelectDay = selectDay, onOpenItem = openItem)
                CalendarView.MONTH -> CalendarMonthMap(pane, onSelectDay = selectDay)
                CalendarView.GANTT ->
                    CalendarGanttMap(pane, { if (isCurrent) onGanttScale(it) }, selectDay, openItem)
                CalendarView.LIST -> {
                    val points = pane.energy?.hourlyCurve.orEmpty()
                    if (pane.showEnergyOverlay && points.isNotEmpty())
                        HourlyEnergyHeatRibbon(points, pane.userZoneId)
                }
            }
        }
    }
}

@Composable
private fun CalendarGlassBanner(
    icon: ImageVector,
    accent: Color,
    title: String,
    message: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = title,
                tint = accent,
                modifier = Modifier.size(18.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onAction) {
                Text(text = actionLabel, color = accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun CalendarOverloadGlassBanner(
    alert: OverloadAlert,
    onOpenRescue: () -> Unit,
    onOpenAssistant: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.background.luminance() < .5f
    val amber = Color(0xFFD97706)
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (dark) Color(0xFF2B210E) else Color(0xFFFFFBF2))
            .drawBehind {
                drawRect(
                    amber,
                    size = androidx.compose.ui.geometry.Size(3.5.dp.toPx(), size.height),
                )
            }
            .padding(start = 12.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            Icons.Outlined.Bolt,
            null,
            tint = if (dark) Color(0xFFFBBF24) else amber,
            modifier = Modifier.size(18.dp),
        )
        Text(
            alert.message,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = if (dark) Color(0xFFFBBF24) else Color(0xFF92400E),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Button(
            onClick = onOpenRescue,
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 12.dp),
            modifier = Modifier.heightIn(min = 44.dp),
        ) {
            Text("一键救援", style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun HourlyEnergyHeatRibbon(points: List<HourlyEnergyPoint>, zoneId: ZoneId) {
    val semantic = LocalShixuSemanticColors.current
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("当日精力走势", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = "极佳 · 平稳 · 偏紧 · 需休息",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth().height(14.dp).clip(CircleShape),
                horizontalArrangement = Arrangement.spacedBy(1.5.dp),
            ) {
                points.forEach { pt ->
                    val color =
                        when (pt.tier) {
                            EnergyTier.peak -> semantic.peak
                            EnergyTier.steady -> semantic.steady
                            EnergyTier.strained -> semantic.strained
                            EnergyTier.depleted -> semantic.depleted
                        }
                    Box(
                        modifier =
                            Modifier.weight(1f).fillMaxSize().background(color.copy(alpha = 0.85f))
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val firstHour =
                    points.firstOrNull()?.hourStartAt?.atZoneSameInstant(zoneId)?.hour ?: 0
                val midPoint = points.getOrNull(points.size / 2)
                val lastHour =
                    points.lastOrNull()?.hourStartAt?.atZoneSameInstant(zoneId)?.hour ?: 23
                Text(
                    text = "%02d:00".format(firstHour),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                midPoint?.let {
                    Text(
                        text =
                            "%02d:00 (${it.score})"
                                .format(it.hourStartAt.atZoneSameInstant(zoneId).hour),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "%02d:00".format(lastHour),
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConflictMutationsBanner(
    conflicts: List<PendingScheduleMutationEntity>,
    rangeItems: List<ScheduleItemDTO>,
    isSyncing: Boolean,
    onRetry: (Long, Boolean) -> Unit,
    onDiscard: (Long) -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val palette = MaterialTheme.colorScheme
    LiquidGlassSurface(
        modifier =
            Modifier.fillMaxWidth()
                .border(1.dp, semantic.depleted.copy(alpha = 0.28f), RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        strong = true,
        elevation = 3.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.WarningAmber,
                    contentDescription = null,
                    tint = semantic.depleted,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = "有 ${conflicts.size} 项离线日程同步冲突",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = semantic.depleted,
                )
            }
            conflicts.forEachIndexed { index, mutation ->
                if (index > 0) HairlineDivider()
                val opLabel =
                    when (mutation.opType) {
                        PendingScheduleMutationEntity.OP_CREATE -> "新增"
                        PendingScheduleMutationEntity.OP_UPDATE -> "修改"
                        PendingScheduleMutationEntity.OP_DELETE -> "删除"
                        else -> "同步"
                    }
                val itemTitle = resolveConflictTitle(mutation, rangeItems)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text =
                            if (itemTitle != null) "$opLabel「$itemTitle」" else "$opLabel · 未命名日程",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.onSurface,
                    )
                    Text(
                        text = mutation.lastError ?: "同步时发现冲突，请重试或选择保留版本。",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onSurfaceVariant,
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = { onRetry(mutation.id, false) },
                            enabled = !isSyncing,
                            shape = CircleShape,
                        ) {
                            Text("重试")
                        }
                        if (
                            mutation.opType == PendingScheduleMutationEntity.OP_CREATE ||
                                mutation.opType == PendingScheduleMutationEntity.OP_UPDATE
                        ) {
                            OutlinedButton(
                                onClick = { onRetry(mutation.id, true) },
                                enabled = !isSyncing,
                                shape = CircleShape,
                            ) {
                                Text("保留本地版本")
                            }
                        }
                        TextButton(onClick = { onDiscard(mutation.id) }, enabled = !isSyncing) {
                            Text("放弃更改", color = semantic.depleted)
                        }
                    }
                }
            }
        }
    }
}

private fun resolveConflictTitle(
    mutation: PendingScheduleMutationEntity,
    rangeItems: List<ScheduleItemDTO>,
): String? {
    val fromPayload =
        when (mutation.opType) {
            PendingScheduleMutationEntity.OP_CREATE ->
                mutation.payloadJson?.let { raw ->
                    runCatching {
                            ShixuJson.json.decodeFromString<CreateScheduleItemRequest>(raw).title
                        }
                        .getOrNull()
                }
            PendingScheduleMutationEntity.OP_UPDATE ->
                mutation.payloadJson?.let { raw ->
                    runCatching {
                            ShixuJson.json.decodeFromString<UpdateScheduleItemRequest>(raw).title
                        }
                        .getOrNull()
                }
            else -> null
        }
    return fromPayload?.takeIf { it.isNotBlank() }
        ?: rangeItems.firstOrNull { it.id.toString() == mutation.localItemId }?.title
}

@Composable
private fun ScheduleItemCard(
    item: ScheduleItemDTO,
    syncState: String?,
    zoneId: ZoneId,
    onClick: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val palette = MaterialTheme.colorScheme
    val accent = scheduleAccent(item)
    val interactionSource = remember { MutableInteractionSource() }
    val sliceShape = RoundedCornerShape(18.dp)
    val isCompleted = item.status == ScheduleStatus.completed

    val (badgeText, badgeColor) =
        when {
            syncState == CachedScheduleItemEntity.SYNC_STATE_CONFLICT -> "同步冲突" to semantic.depleted
            syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE ||
                syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE ->
                "待同步" to semantic.warning
            item.meetingProposalId != null -> "团队" to semantic.steady
            isCompleted -> "已完成" to palette.onSurfaceVariant
            else -> null to Color.Transparent
        }

    val categoryOrAttr =
        item.presentation?.attributeTag?.appearance?.label
            ?: ShixuFormatters.categoryLabel(item.category)

    LiquidGlassSurface(
        modifier =
            Modifier.fillMaxWidth()
                .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.98f)
                .clip(sliceShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
        shape = sliceShape,
        strong = false,
        elevation = 1.dp,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .height(IntrinsicSize.Min)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier.width(3.5.dp).fillMaxHeight().clip(CircleShape).background(accent)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isCompleted) palette.onSurfaceVariant else palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (badgeText != null) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelSmall,
                            color = badgeColor,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(
                    text =
                        "${ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zoneId)} · ${item.durationMinutes}分 · $categoryOrAttr",
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                    color = palette.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.notes.isNotBlank()) {
                    Text(
                        text = item.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.onSurfaceVariant.copy(alpha = 0.85f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
