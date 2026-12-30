package app.shixu.feature.schedule

import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.semantics.semantics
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
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantLaunchRequest
import app.shixu.feature.schedule.importing.ScheduleImportSheet
import app.shixu.feature.schedule.importing.ScheduleImportViewModel
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun CalendarScreen(
    onFocusTask: ((ScheduleItemDTO) -> Unit)? = null,
    viewModel: ScheduleViewModel = activityHiltViewModel(),
    onOpenAssistant: ((AssistantLaunchRequest) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val now = if (state.view == CalendarView.DAY || state.view == CalendarView.GANTT) java.time.Instant.EPOCH else calendarNow()
    val importViewModel: ScheduleImportViewModel = activityHiltViewModel()
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    val removed by viewModel.recentlyRemoved.collectAsStateWithLifecycle()
    val undoStorageWarning by viewModel.undoStorageWarning.collectAsStateWithLifecycle()
    val restoring by viewModel.restoringItem.collectAsStateWithLifecycle()
    val widgetDetail by viewModel.widgetDetail.collectAsStateWithLifecycle()
    LaunchedEffect(widgetDetail) {
        widgetDetail?.let { (key, id) ->
            detailId = id
            viewModel.consumeWidgetDetail(key)
        }
    }
    var showImport by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val feedback = state.feedback
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val semantic = LocalShixuSemanticColors.current
    val openItem: (ScheduleItemDTO) -> Unit = { detailId = it.id.toString() }

    RemovalExpiryEffect(removed, viewModel::undoClockMillis, viewModel::pruneRemovals)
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

                if (undoStorageWarning) {
                    item(key = "undo-storage-warning") {
                        UndoStorageNotice(viewModel::dismissUndoStorageWarning)
                    }
                }
                val (deleteConflicts, otherConflicts) = state.conflictMutations.partition {
                    it.opType == PendingScheduleMutationEntity.OP_DELETE
                }
                if (removed.isNotEmpty() || deleteConflicts.isNotEmpty()) {
                    item(key = "recent-removals") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (deleteConflicts.isNotEmpty()) ConflictMutationsBanner(
                                deleteConflicts, state.rangeItems, state.isSyncingQueue,
                                viewModel::retryConflict, viewModel::discardConflict,
                            )
                            if (removed.isNotEmpty()) RemovalPanel(
                                removed, state.userZoneId, state.isOffline, restoring,
                                viewModel::restoreRemoval, viewModel::forgetRemoval,
                            )
                        }
                    }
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

                if (otherConflicts.isNotEmpty()) {
                    item {
                        ConflictMutationsBanner(
                            conflicts = otherConflicts,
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

                if (state.showEnergyOverlay && state.view != CalendarView.MONTH && state.view != CalendarView.GANTT &&
                    (state.energyError != null || state.energyLoading)
                ) {
                    item { DatedEnergyStatus(state, viewModel::retrySelectedEnergy) }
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

                if (state.view == CalendarView.DAY && !state.isLoading && state.rangeError == null &&
                    state.dayItems.isEmpty() && state.hasCompleteRange) {
                    item(key = "empty-day") {
                        EmptyDayAction { viewModel.openCreateEditor(day = state.selectedDay) }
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
                            CalendarEmpty(state) { viewModel.openCreateEditor(day = state.selectedDay) }
                        }
                    } else {
                        items(state.dayItems, key = { it.id.toString() }) { item ->
                            ScheduleItemCard(
                                now = now,
                                onFocus = onFocusTask?.let { launch -> { launch(item) } },
                                onComplete = { viewModel.completeFromList(item) },
                                item = item,
                                syncState = state.syncStatesByItemId[item.id],
                                zoneId = state.userZoneId,
                                onClick = { openItem(item) },
                            )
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
    val contentKey = state.view to state.range
    var previousViewOrdinal by remember { mutableStateOf(state.view.ordinal) }
    val direction = remember(contentKey) {
        if (state.view.ordinal >= previousViewOrdinal) 1f else -1f
    }
    val progress = remember { Animatable(1f) }
    LaunchedEffect(contentKey, reducedMotion) {
        if (reducedMotion) {
            progress.snapTo(1f)
        } else {
            progress.snapTo(0f)
            progress.animateTo(
                1f,
                animationSpec = tween(durationMillis = 180, easing = app.shixu.core.ui.components.WorkbenchEasing),
            )
        }
        previousViewOrdinal = state.view.ordinal
    }
    Box(
        Modifier.graphicsLayer {
            val value = progress.value
            alpha = 0.96f + value * 0.04f
            scaleX = 0.985f + value * 0.015f
            scaleY = 0.985f + value * 0.015f
            translationX = 24.dp.toPx() * (1f - value) * direction
        }
    ) {
        val pane = state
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
                        modifier = Modifier.heightIn(min = 440.dp, max = 720.dp),
                    )
                CalendarView.WEEK ->
                    CalendarWeekMap(pane, onSelectDay = selectDay, onOpenItem = openItem)
                CalendarView.MONTH -> CalendarMonthMap(pane, onSelectDay = selectDay)
                CalendarView.GANTT ->
                    CalendarGanttMap(pane, { if (isCurrent) onGanttScale(it) }, selectDay, openItem)
                CalendarView.LIST -> {
                    val points = pane.energy?.hourlyCurve.orEmpty()
                    if (pane.showEnergyOverlay && (pane.energy != null || (!pane.energyLoading && pane.energyError == null)))
                        CalendarEnergyLine(points, pane.userZoneId, pane.selectedDay, pane.energy?.dataFreshness?.value, pane.energy?.score)
                }
            }
        }
    }
}

@Composable
internal fun DatedEnergyStatus(state: CalendarUiState, retry: () -> Unit) {
    if (state.energyLoading) {
        androidx.compose.material3.LinearProgressIndicator(
            Modifier.fillMaxWidth().semantics { contentDescription = "正在读取所选日期的精力走势" }
        )
    } else if (state.energyError != null) {
        CalendarGlassBanner(
            icon = Icons.Outlined.WarningAmber,
            accent = LocalShixuSemanticColors.current.warning,
            title = if (state.energy == null) "精力走势加载失败" else "刷新失败，显示上次的精力走势",
            message = state.energyError,
            actionLabel = "重试",
            onAction = retry,
        )
    }
}

@Composable
internal fun EmptyDayAction(onCreate: () -> Unit) {
    val palette = MaterialTheme.colorScheme
    androidx.compose.material3.Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = palette.primaryContainer,
        contentColor = palette.onPrimaryContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("当天还没有安排", style = MaterialTheme.typography.titleMedium)
            Text("先选开始时间和时长，再决定这段时间是否允许调整。", style = MaterialTheme.typography.bodyMedium)
            Button(onClick = onCreate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("新增当天日程")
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
internal fun CalendarEmpty(state: CalendarUiState, onCreate: () -> Unit) {
    if (!state.hasCompleteRange || state.isLoading || state.rangeError != null) return
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().background(if (colors.background.luminance() > .5f) Color.White else colors.surface,
        RoundedCornerShape(20.dp)).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(48.dp).background(colors.primaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Outlined.CalendarToday, null, tint = colors.primary)
        }
        Text("暂无日程", style = MaterialTheme.typography.titleMedium)
        Text("点击下方按钮添加日程。", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(onClick = onCreate, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text("新增当天日程")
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
    var pendingDiscard by remember { mutableStateOf<Long?>(null) }
    conflicts.firstOrNull { it.id == pendingDiscard }?.let { mutation ->
        val title = resolveConflictTitle(mutation, rangeItems) ?: "未命名日程"
        val impact = when (mutation.opType) {
            PendingScheduleMutationEntity.OP_CREATE -> "这条新日程及后续离线编辑都将从本机删除，无法恢复。"
            PendingScheduleMutationEntity.OP_DELETE -> "将取消这次离线删除，并重新获取云端日程。"
            else -> "将丢弃这次离线修改，并重新获取云端日程。"
        }
        app.shixu.core.ui.components.GlacierAlertDialog(
            onDismissRequest = { pendingDiscard = null },
            title = { Text("放弃对「$title」的更改？") },
            text = { Text(impact) },
            dismissButton = {
                TextButton(onClick = { pendingDiscard = null }) { Text("返回检查") }
            },
            confirmButton = {
                TextButton(
                    enabled = !isSyncing,
                    onClick = {
                        pendingDiscard = null
                        onDiscard(mutation.id)
                    },
                ) { Text("确认放弃", color = palette.error) }
            },
        )
    }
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
                    text = if (conflicts.all { it.opType == PendingScheduleMutationEntity.OP_DELETE })
                        "最近删除 · ${conflicts.size} 项同步冲突" else "有 ${conflicts.size} 项离线日程同步冲突",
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
                        TextButton(onClick = { pendingDiscard = mutation.id }, enabled = !isSyncing) {
                            Text(if (mutation.opType == PendingScheduleMutationEntity.OP_DELETE) "撤销本机删除" else "放弃更改", color = semantic.depleted)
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

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ScheduleItemCard(
    now: java.time.Instant,
    item: ScheduleItemDTO,
    syncState: String?,
    zoneId: ZoneId,
    onClick: () -> Unit,
    onFocus: (() -> Unit)? = null,
    onComplete: (() -> Unit)? = null,
) {
    val semantic = LocalShixuSemanticColors.current
    val palette = MaterialTheme.colorScheme
    val accent = scheduleAccent(item)
    val interactionSource = remember { MutableInteractionSource() }
    val sliceShape = RoundedCornerShape(18.dp)
    val isCompleted = item.status == ScheduleStatus.completed
    val canFinish = !isCompleted && item.status != ScheduleStatus.cancelled &&
        syncState != CachedScheduleItemEntity.SYNC_STATE_CONFLICT
    val live = canFinish && !now.isBefore(item.startAt.toInstant()) && now.isBefore(item.endAt.toInstant())
    var actions by remember(item.id) { mutableStateOf(false) }

    val (badgeText, badgeColor) =
        when {
            syncState == CachedScheduleItemEntity.SYNC_STATE_CONFLICT -> "同步冲突" to semantic.depleted
            syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE ||
                syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE ->
                (if (isCompleted) "已完成 · 待同步" else "待同步") to semantic.warning
            item.meetingProposalId != null -> (if (isCompleted) "团队 · 已完成" else "团队") to semantic.steady
            isCompleted -> "已完成" to palette.onSurfaceVariant
            item.status == ScheduleStatus.cancelled -> "已取消" to palette.onSurfaceVariant
            live -> "进行中" to palette.primary
            else -> null to Color.Transparent
        }

    val categoryOrAttr =
        item.presentation?.attributeTag?.appearance?.label
            ?: ShixuFormatters.categoryLabel(item.category)

    Box {
        if (actions) app.shixu.core.ui.components.GlacierDropdownMenu(expanded = true, onDismissRequest = { actions = false }) {
            androidx.compose.material3.DropdownMenuItem(text = { Text("查看详情") }, onClick = { actions = false; onClick() })
            if (live && onFocus != null) androidx.compose.material3.DropdownMenuItem(text = { Text("专注") },
                onClick = { actions = false; onFocus() })
            if (canFinish && onComplete != null) androidx.compose.material3.DropdownMenuItem(text = { Text("标为完成") },
                onClick = { actions = false; onComplete() })
        }
        LiquidGlassSurface(
            modifier =
                Modifier.fillMaxWidth()
                    .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.98f)
                    .clip(sliceShape)
                    .combinedClickable(
                        onLongClickLabel = "日程操作",
                        onLongClick = { actions = true },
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
}

@Composable
internal fun RemovalPanel(
    entries: List<app.shixu.core.data.ScheduleRemoval>, zone: java.time.ZoneId,
    offline: Boolean, restoring: java.util.UUID?,
    restore: (app.shixu.core.data.ScheduleRemoval) -> Unit,
    forget: (app.shixu.core.data.ScheduleRemoval) -> Unit,
) {
    var expanded by remember(entries.firstOrNull()?.item?.userId) { mutableStateOf(false) }
    LiquidGlassSurface(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), strong = true, elevation = 2.dp) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("最近删除 · ${entries.size}", style = MaterialTheme.typography.titleMedium)
            Text("待同步可离线撤销。已同步保留最近 5 条，30 分钟内可恢复，退出账号后清空。",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            entries.take(if (expanded) entries.size else 1).forEach { entry ->
                val item = entry.item
                val local = entry.pendingId != null
                val until = java.time.Instant.ofEpochMilli(entry.savedAt + app.shixu.core.data.UNDO_WINDOW_MS)
                    .atZone(zone).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                androidx.compose.material3.HorizontalDivider()
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                Text("${item.startAt.atZoneSameInstant(zone).toLocalDate()}  " +
                    ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zone), style = MaterialTheme.typography.bodyMedium)
                Text(if (local) "待同步 · 仅本机删除" else "已同步 · $until 前可恢复",
                    color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                @OptIn(ExperimentalLayoutApi::class)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { restore(entry) }, enabled = restoring == null && (local || !offline)) {
                        Text(when {
                            restoring == item.id -> "核对中…"
                            local -> "撤销本机删除"
                            offline -> "联网后恢复"
                            else -> "恢复日程"
                        })
                    }
                    if (!local) TextButton(enabled = restoring == null, onClick = { forget(entry) }) { Text("移除此记录") }
                }
            }
            if (entries.size > 1) TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起记录" else "查看其余 ${entries.size - 1} 条")
            }
        }
    }
}

@Composable
internal fun UndoStorageNotice(onDismiss: () -> Unit) {
    CalendarGlassBanner(
        icon = Icons.Outlined.WarningAmber,
        accent = LocalShixuSemanticColors.current.warning,
        title = "云端已删除，本机未保存撤销记录",
        message = "这次删除无法从最近删除中撤销。请检查设备存储空间，无需重复删除。",
        actionLabel = "知道了",
        onAction = onDismiss,
    )
}

@Composable
internal fun RemovalExpiryEffect(
    removed: List<app.shixu.core.data.ScheduleRemoval>,
    nowMillis: () -> Long,
    prune: suspend () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, removed) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Timers may have been suspended or the wall clock adjusted in the background.
            prune()
            val synced = removed.filter { it.pendingId == null }
            if (synced.isNotEmpty()) {
                val expiry = synced.minOf { it.savedAt } + app.shixu.core.data.UNDO_WINDOW_MS
                while (true) {
                    val now = nowMillis()
                    if (now >= expiry || synced.any { it.savedAt > now }) {
                        prune()
                        break
                    }
                    kotlinx.coroutines.delay(minOf(30_000L, expiry - now))
                }
            }
        }
    }
}
