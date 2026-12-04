package app.shixu.feature.focus

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.OverloadAlertCard
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.WorkbenchHero
import app.shixu.core.ui.components.WorkbenchHeroAccent
import app.shixu.core.ui.components.WorkbenchHeroMuted
import app.shixu.core.ui.components.WorkbenchHeroText
import app.shixu.core.ui.components.WorkbenchHeroTrack
import app.shixu.core.ui.components.WorkbenchEasing
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.rememberFreshnessBadgeSpec
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun FocusScreen(
    onOpenEnergy: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenRescueFromOverload: () -> Unit,
    viewModel: FocusViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val energy = state.energy

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("今日专注", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        text = (energy?.localDay ?: LocalDate.now(state.userZoneId))
                            .format(DateTimeFormatter.ofPattern("M月d日EEEE", Locale.SIMPLIFIED_CHINESE)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = viewModel::refreshAll) {
                    Icon(Icons.Outlined.Refresh, contentDescription = "刷新今日专注状态")
                }
            }
        }

        if (state.isOfflineEnergy || state.isOfflineSchedule) {
            item {
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.CloudOff,
                    title = "离线只读快照模式",
                    message = "当前网络不可用，展示最近一次同步的本地日程与精力快照，重排和状态修改需联网完成。",
                )
            }
        }

        state.feedbackMessage?.let { msg ->
            item {
                StateBanner(
                    tone = TagTone.neutral,
                    icon = Icons.Outlined.Timer,
                    title = "专注状态",
                    message = msg,
                    actionLabel = "关闭",
                    onAction = viewModel::clearFeedback,
                )
            }
        }

        energy?.overloadAlert?.let { alert ->
            item {
                OverloadAlertCard(
                    alert = alert,
                    onOpenRescue = onOpenRescueFromOverload,
                )
            }
        }

        item {
            FocusTimerCard(
                timer = state.timer,
                energyScore = energy?.score,
                selectedTask = state.todayItems.firstOrNull { it.id == state.timer.selectedTaskId }
                    ?: state.todayItems.firstOrNull { it.status == ScheduleStatus.in_progress }
                    ?: state.todayItems.firstOrNull { it.status == ScheduleStatus.planned },
                onSelectMode = viewModel::selectMode,
                onSelectPreset = viewModel::selectPresetMinutes,
                onToggleStartPause = viewModel::toggleStartPause,
                onReset = viewModel::resetTimer,
            )
        }

        item {
            val freshness = rememberFreshnessBadgeSpec(energy?.dataFreshness, state.isOfflineEnergy)
            WorkbenchCard {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 5.dp, top = 4.dp, bottom = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Outlined.Bolt, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            energy?.let { "今日精力 ${it.score}\u00a0分" } ?: "今日精力",
                            style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                        )
                        Text(if (energy == null) "尚未获取精力数据" else freshness.shortLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = onOpenEnergy) { Text("查看精力") }
                }
            }
        }

        if (!energy?.focusShields.isNullOrEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Outlined.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text("今日深度专注保护盾", style = MaterialTheme.typography.titleMedium)
                        }
                        energy?.focusShields.orEmpty().forEach { shield ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = ShixuFormatters.formatTimeRange(shield.startAt, shield.endAt, state.userZoneId),
                                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                                )
                                Text(
                                    text = "均分 ${shield.avgScore}",
                                    style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("今日任务进程", style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = onOpenCalendar) {
                    Text("查看完整日历")
                }
            }
        }

        if (state.todayItems.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Outlined.CalendarMonth,
                    title = "今日暂无日程安排",
                    description = "前往日历添加深度专注块或突发插单救援，服务端将自动结合你的穿戴生理曲线匹配黄金窗口。",
                    actionLabel = "前往日历",
                    onAction = onOpenCalendar,
                )
            }
        } else {
            items(state.todayItems, key = { it.id.toString() }) { item ->
                FocusScheduleRow(
                    item = item,
                    selected = item.id == state.timer.selectedTaskId,
                    isMutating = state.isMutatingTask || state.isOfflineSchedule,
                    zoneId = state.userZoneId,
                    onSelect = { viewModel.selectTask(item.id) },
                    onStart = { viewModel.updateTaskStatus(item, ScheduleStatus.in_progress) },
                    onComplete = { viewModel.updateTaskStatus(item, ScheduleStatus.completed) },
                )
            }
        }

        item { Box(modifier = Modifier.padding(bottom = 16.dp)) }
    }
}

@Composable
private fun FocusTimerCard(
    timer: FocusTimerState,
    energyScore: Long?,
    selectedTask: ScheduleItemDTO?,
    onSelectMode: (FocusTimerMode) -> Unit,
    onSelectPreset: (Int) -> Unit,
    onToggleStartPause: () -> Unit,
    onReset: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val ringProgress by animateFloatAsState(
        targetValue = timer.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = if (timer.isRunning) 680 else 290, easing = WorkbenchEasing),
        label = "Focus ring progress",
    )
    val ringScale by animateFloatAsState(
        targetValue = if (timer.isRunning) 1f else 0.95f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 300f),
        label = "Focus ring activity",
    )

    WorkbenchHero {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            WorkbenchSegments(
                options = listOf(FocusTimerMode.POMODORO to "番茄倒计时", FocusTimerMode.FLOW to "正向计时"),
                selection = timer.mode,
                onSelect = onSelectMode,
                modifier = Modifier.widthIn(max = 350.dp),
                track = WorkbenchHeroText.copy(alpha = 0.10f),
                indicator = WorkbenchHeroTrack,
                activeText = WorkbenchHeroText,
                inactiveText = WorkbenchHeroMuted,
            )
            AnimatedVisibility(
                visible = timer.mode == FocusTimerMode.POMODORO,
                enter = expandVertically(tween(255, easing = WorkbenchEasing)) + fadeIn(tween(205)),
                exit = shrinkVertically(tween(220, easing = WorkbenchEasing)) + fadeOut(tween(135)),
            ) {
                WorkbenchSegments(
                    options = listOf(25, 45, 60, 90).map { it to "$it 分" },
                    selection = timer.presetMinutes,
                    onSelect = onSelectPreset,
                    modifier = Modifier.widthIn(max = 304.dp),
                    track = Color.Transparent,
                    indicator = WorkbenchHeroText.copy(alpha = 0.14f),
                    activeText = WorkbenchHeroAccent,
                    inactiveText = WorkbenchHeroMuted,
                )
            }

            Box(
                modifier = Modifier.size(180.dp),
                contentAlignment = Alignment.Center,
            ) {
                Canvas(modifier = Modifier.fillMaxSize().padding(6.dp).scale(ringScale)) {
                    val stroke = Stroke(width = 7.dp.toPx(), cap = StrokeCap.Round)
                    drawArc(
                        color = WorkbenchHeroTrack,
                        startAngle = -90f,
                        sweepAngle = 360f,
                        useCenter = false,
                        style = stroke,
                    )
                    drawArc(
                        color = WorkbenchHeroAccent,
                        startAngle = -90f,
                        sweepAngle = 360f * ringProgress,
                        useCenter = false,
                        style = stroke,
                    )
                }
                Column(Modifier.padding(horizontal = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    val mins = timer.displaySeconds / 60L
                    val secs = timer.displaySeconds % 60L
                    Text(
                        text = "%02d:%02d".format(mins, secs),
                        style = MaterialTheme.typography.displayLarge.merge(TabularNumeralStyle),
                    )
                    Text(
                        text = selectedTask?.title ?: "自由专注",
                        style = MaterialTheme.typography.bodySmall,
                        color = WorkbenchHeroMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (energyScore != null && energyScore < 40L) {
                Surface(
                    color = semantic.warningContainer,
                    contentColor = semantic.warning,
                    shape = MaterialTheme.shapes.small,
                ) {
                    Text(
                        text = "精力偏低，可休息 15–20 分钟。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Button(
                    onClick = onToggleStartPause,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = WorkbenchHeroAccent, contentColor = Color(0xFF092828)),
                    shape = MaterialTheme.shapes.small,
                ) {
                    AnimatedContent(
                        targetState = timer.isRunning,
                        transitionSpec = {
                            (slideInVertically(tween(220, easing = WorkbenchEasing)) { it / 2 } + fadeIn(tween(165))) togetherWith
                                (slideOutVertically(tween(185, easing = WorkbenchEasing)) { -it / 2 } + fadeOut(tween(130)))
                        },
                        label = "Focus action",
                    ) { running ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(if (running) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, contentDescription = null)
                            Text(if (running) "暂停专注" else "开始专注")
                        }
                    }
                }
                OutlinedButton(
                    onClick = onReset,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = WorkbenchHeroText),
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Icon(Icons.Outlined.RestartAlt, contentDescription = "重置计时器")
                    Text("重置", modifier = Modifier.padding(start = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun FocusScheduleRow(
    item: ScheduleItemDTO,
    selected: Boolean,
    isMutating: Boolean,
    zoneId: java.time.ZoneId,
    onSelect: () -> Unit,
    onStart: () -> Unit,
    onComplete: () -> Unit,
) {
    Card(
        onClick = onSelect,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerLowest
            },
        ),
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
                Text(item.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(
                    text = ShixuFormatters.scheduleStatusLabel(item.status),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text(
                text = "${ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zoneId)} · ${ShixuFormatters.categoryLabel(item.category)} · ${ShixuFormatters.cognitiveLoadLabel(item.cognitiveLoad)}",
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.status != ScheduleStatus.completed) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (item.status == ScheduleStatus.planned) {
                        TextButton(onClick = onStart, enabled = !isMutating) {
                            Text("标为进行中")
                        }
                    }
                    OutlinedButton(onClick = onComplete, enabled = !isMutating) {
                        Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text("完成", modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
        }
    }
}
