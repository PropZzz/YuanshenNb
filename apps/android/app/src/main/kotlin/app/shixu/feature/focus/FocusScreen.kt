package app.shixu.feature.focus

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.network.generated.models.OverloadAlert
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.ZoneId

@Composable
fun FocusScreen(
    onOpenEnergy: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenRescueFromOverload: () -> Unit,
    viewModel: FocusViewModel = activityHiltViewModel(),
    showAutoStartPrompt: Boolean = true,
    accountKey: String? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val semantic = LocalShixuSemanticColors.current
    val reducedMotion = rememberReducedMotion()
    var freeFocus by rememberSaveable(accountKey) { mutableStateOf(false) }
    LaunchedEffect(state.timer.selectedTaskId) {
        if (state.timer.selectedTaskId != null) freeFocus = false
    }
    var now by remember { mutableStateOf(java.time.Instant.now()) }
    LaunchedEffect(accountKey) {
        while (true) {
            now = java.time.Instant.now()
            kotlinx.coroutines.delay(15_000)
        }
    }
    val boundTask = resolveFocusTask(state.timer, state.todayItems, freeFocus, now)
    val (nextItems, overdue) =
        state.todayItems.filter {
            it.id != boundTask?.id &&
                it.status != ScheduleStatus.completed &&
                it.status != ScheduleStatus.cancelled
        }.partition { it.endAt.toInstant().isAfter(now) }
    val nextAlpha by
        animateFloatAsState(
            if (state.timer.isRunning) 0.70f else 1f,
            tween(if (reducedMotion) 0 else 300),
            label = "Upcoming tasks emphasis",
        )
    if (showAutoStartPrompt)
        FocusAutoStartPrompt(
            state.upcomingAutoStartPrompt,
            state.autoStartScheduledFocus,
            boundTask?.title,
            state.userZoneId,
            viewModel::startUpcomingFocus,
            viewModel::skipUpcomingAutoStart,
            paused = state.timer.paused,
        )
    LazyColumn(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.isOfflineEnergy || state.isOfflineSchedule)
            item {
                FocusLightBanner(
                    Icons.Outlined.CloudOff,
                    semantic.warning,
                    "离线工作模式",
                    "更改将在联网后自动同步。待同步 ${state.pendingSyncCount} 项。",
                    "重试",
                    viewModel::refreshAll,
                )
            }
        else if (state.pendingSyncCount > 0)
            item {
                FocusLightBanner(
                    Icons.Outlined.CloudUpload,
                    semantic.steady,
                    "有 ${state.pendingSyncCount} 项更改待同步",
                    "联网后自动同步上传。",
                    "同步",
                    viewModel::refreshAll,
                )
            }
        state.feedbackMessage?.let { msg ->
            item {
                FocusLightBanner(
                    Icons.Outlined.Timer,
                    MaterialTheme.colorScheme.secondary,
                    "专注状态",
                    msg,
                    "关闭",
                    viewModel::clearFeedback,
                )
            }
        }
        state.energy?.overloadAlert?.let { alert ->
            item { FocusOverloadBanner(alert, onOpenRescueFromOverload) }
        }
        item {
            FocusHeroCard(
                state.timer,
                state.energy,
                boundTask,
                state.todayItems,
                state.userZoneId,
                viewModel::selectMode,
                viewModel::selectPresetMinutes,
                { id ->
                    freeFocus = id == null
                    viewModel.selectTask(id)
                },
                onOpenEnergy,
            )
        }
        item {
            FocusActionRow(
                state.timer,
                state.isMutatingTask,
                {
                    if (!state.timer.hasSession && !state.timer.finished) viewModel.selectTask(boundTask?.id)
                    viewModel.toggleStartPause()
                },
                viewModel::resetTimer,
            ) {
                if (boundTask == null) viewModel.resetTimer()
                else {
                    viewModel.updateTaskStatus(boundTask, ScheduleStatus.completed, finishRound = true)
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    "接下来  ${nextItems.size}",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                )
                TextButton(onClick = onOpenCalendar) {
                    Text("全部日程")
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp))
                }
            }
            if (nextItems.isEmpty() && overdue.isEmpty()) {
                EmptyStateCard(
                    icon = Icons.Outlined.CalendarMonth,
                    title = "接下来暂无待办安排",
                    description = "可以自由专注，或前往日历规划下一件事。",
                    actionLabel = "前往日历",
                    onAction = onOpenCalendar,
                )
            } else if (nextItems.isNotEmpty()) {
                WorkbenchCard(Modifier.graphicsLayer { alpha = nextAlpha }) {
                    nextItems.forEachIndexed { index, item ->
                        FocusHairlineTaskRow(
                            item,
                            state.syncStatesByItemId[item.id],
                            item.id == state.timer.selectedTaskId,
                            state.isMutatingTask,
                            state.userZoneId,
                            index < nextItems.lastIndex,
                            onSelect = {
                                freeFocus = false
                                viewModel.selectTask(item.id)
                            },
                            onStart = {
                                freeFocus = false
                                viewModel.selectTask(item.id)
                                viewModel.updateTaskStatus(item, ScheduleStatus.in_progress)
                            },
                            onToggleComplete = {
                                viewModel.updateTaskStatus(item, ScheduleStatus.completed)
                            },
                        )
                    }
                }
            }
        }
        if (overdue.isNotEmpty()) {
            item(key = "elapsed-schedules") {
                OverdueTasks(overdue, state.userZoneId, state.isMutatingTask, onOpenCalendar) {
                    viewModel.updateTaskStatus(it, ScheduleStatus.completed)
                }
            }
        }
    }
}

@Composable
private fun FocusLightBanner(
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
                verticalArrangement = Arrangement.spacedBy(1.dp),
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
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TextButton(onClick = onAction) {
                Text(text = actionLabel, color = accent, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun FocusOverloadBanner(alert: OverloadAlert, onOpenRescue: () -> Unit) {
    val semantic = LocalShixuSemanticColors.current
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = true,
        prismEdge = false,
        elevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.BatteryAlert,
                contentDescription = "精力过载预警",
                tint = semantic.depleted,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "精力保护预警",
                    style = MaterialTheme.typography.labelLarge,
                    color = semantic.depleted,
                )
                Text(
                    text = alert.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Button(
                onClick = onOpenRescue,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
            ) {
                Text("去调整", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
private fun FocusHairlineTaskRow(
    item: ScheduleItemDTO,
    syncState: String?,
    selected: Boolean,
    isMutating: Boolean,
    zoneId: ZoneId,
    showDivider: Boolean,
    onSelect: () -> Unit,
    onStart: () -> Unit,
    onToggleComplete: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val rowInteraction = remember { MutableInteractionSource() }
    val checkInteraction = remember { MutableInteractionSource() }
    val isCompleted = item.status == ScheduleStatus.completed
    val isInProgress = item.status == ScheduleStatus.in_progress

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .liquidPressScale(interactionSource = rowInteraction, pressedScale = 0.985f)
                    .clickable(
                        interactionSource = rowInteraction,
                        indication = null,
                        onClick = onSelect,
                    )
                    .padding(vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 24.dp circular check interactive button
            Box(
                modifier =
                    Modifier.size(44.dp)
                        .liquidPressScale(
                            enabled = !isMutating,
                            interactionSource = checkInteraction,
                            pressedScale = 0.88f,
                        )
                        .clip(CircleShape)
                        .clickable(
                            interactionSource = checkInteraction,
                            indication = null,
                            enabled = !isMutating,
                            role = Role.Checkbox,
                            onClick = onToggleComplete,
                        )
                        .semantics {
                            contentDescription =
                                if (isCompleted) "标为未完成：${item.title}" else "完成：${item.title}"
                        },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isCompleted -> {
                        Box(
                            modifier =
                                Modifier.size(22.dp).clip(CircleShape).background(colors.primary),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = colors.onPrimary,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }

                    isInProgress -> {
                        Box(
                            modifier =
                                Modifier.size(22.dp)
                                    .clip(CircleShape)
                                    .border(1.75.dp, semantic.steady, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(10.dp)
                                        .clip(CircleShape)
                                        .background(semantic.steady)
                            )
                        }
                    }

                    else -> {
                        Box(
                            modifier =
                                Modifier.size(22.dp)
                                    .clip(CircleShape)
                                    .border(1.5.dp, colors.outline, CircleShape)
                        )
                    }
                }
            }

            if (selected) {
                Box(
                    modifier =
                        Modifier.width(3.dp)
                            .height(32.dp)
                            .clip(CircleShape)
                            .background(colors.secondary)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (isCompleted) colors.onSurfaceVariant else colors.onSurface,
                    textDecoration = if (isCompleted) TextDecoration.LineThrough else null,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text =
                            "${ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zoneId)} · ${ShixuFormatters.categoryLabel(item.category)}",
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when (syncState) {
                        CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE,
                        CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE ->
                            Text(
                                text = "待同步",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.warning,
                            )

                        CachedScheduleItemEntity.SYNC_STATE_CONFLICT ->
                            Text(
                                text = "冲突",
                                style = MaterialTheme.typography.labelSmall,
                                color = semantic.depleted,
                            )
                    }
                }
            }

            when {
                item.status == ScheduleStatus.planned -> {
                    GlacierChoicePill(
                        label = "专注",
                        selected = selected,
                        enabled = !isMutating,
                        onClick = onStart,
                    )
                }

                isInProgress -> {
                    GlacierChoicePill(label = "专注中", selected = true, enabled = false, onClick = {})
                }
            }
        }
        if (showDivider) {
            HairlineDivider()
        }
    }
}


@Composable
internal fun OverdueTasks(
    overdue: List<ScheduleItemDTO>, zone: java.time.ZoneId, busy: Boolean,
    onOpenCalendar: () -> Unit, complete: (ScheduleItemDTO) -> Unit,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    WorkbenchCard {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("已过时段 · ${overdue.size} 项未标记完成", style = MaterialTheme.typography.titleMedium)
            Text("核对实际进度，尚未做完的事项可以去日历改期。", style = MaterialTheme.typography.bodyMedium)
            overdue.take(if (expanded) overdue.size else 3).forEach { task ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(task.title, style = MaterialTheme.typography.titleSmall)
                        Text(ShixuFormatters.formatTimeRange(task.startAt, task.endAt, zone),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(
                        enabled = !busy,
                        onClick = { complete(task) },
                    ) { Text("标记完成") }
                }
            }
            if (overdue.size > 3) TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "收起为前三项" else "展开其余 ${overdue.size - 3} 项")
            }
            TextButton(onClick = onOpenCalendar) { Text("回顾今日安排") }
        }
    }
}

internal fun resolveFocusTask(
    timer: FocusTimerState,
    items: List<ScheduleItemDTO>,
    freeFocus: Boolean,
    now: java.time.Instant,
): ScheduleItemDTO? {
    if (freeFocus) return null
    val selected = items.firstOrNull { it.id == timer.selectedTaskId &&
        it.status != ScheduleStatus.cancelled && it.status != ScheduleStatus.completed }
    // Suggestions are for an idle timer only. A vanished task must never
    // redirect the completion action to an unrelated day or schedule.
    if (timer.hasSession || timer.finished) return selected
    return selected
        ?: items.firstOrNull { it.status == ScheduleStatus.in_progress }
        ?: items.firstOrNull { it.status == ScheduleStatus.planned && it.endAt.toInstant().isAfter(now) }
}
