package app.shixu.feature.focus

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.CloudOff
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.OverloadAlert
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassOrb
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchEasing
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

private val FOCUS_PRESET_MINUTES = listOf(25, 45, 60, 90)

@Composable
fun FocusScreen(
    onOpenEnergy: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenRescueFromOverload: () -> Unit,
    viewModel: FocusViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val energy = state.energy
    val semantic = LocalShixuSemanticColors.current
    val boundTask = state.todayItems.firstOrNull { it.id == state.timer.selectedTaskId }
        ?: state.todayItems.firstOrNull { it.status == ScheduleStatus.in_progress }
        ?: state.todayItems.firstOrNull { it.status == ScheduleStatus.planned }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.isOfflineEnergy || state.isOfflineSchedule) {
            item {
                val msg = buildString {
                    append("离线模式，更改将在联网后自动同步。")
                    if (state.pendingSyncCount > 0) {
                        append(" 待同步 ${state.pendingSyncCount} 项。")
                    }
                }
                FocusLightBanner(
                    icon = Icons.Outlined.CloudOff,
                    accent = semantic.warning,
                    title = "离线工作模式",
                    message = msg,
                    actionLabel = "重试",
                    onAction = viewModel::refreshAll,
                )
            }
        } else if (state.pendingSyncCount > 0) {
            item {
                FocusLightBanner(
                    icon = Icons.Outlined.CloudUpload,
                    accent = semantic.steady,
                    title = "有 ${state.pendingSyncCount} 项更改待同步",
                    message = "已连接网络，可点击立即同步上传。",
                    actionLabel = "同步",
                    onAction = viewModel::refreshAll,
                )
            }
        }

        state.feedbackMessage?.let { msg ->
            item {
                FocusLightBanner(
                    icon = Icons.Outlined.Timer,
                    accent = MaterialTheme.colorScheme.secondary,
                    title = "专注状态",
                    message = msg,
                    actionLabel = "关闭",
                    onAction = viewModel::clearFeedback,
                )
            }
        }

        energy?.overloadAlert?.let { alert ->
            item {
                FocusOverloadBanner(
                    alert = alert,
                    onOpenRescue = onOpenRescueFromOverload,
                )
            }
        }

        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                LiquidFocusLens(
                    timer = state.timer,
                    energy = energy,
                    selectedTask = boundTask,
                    onToggleStartPause = viewModel::toggleStartPause,
                    onOpenEnergy = onOpenEnergy,
                )

                val shields = energy?.focusShields.orEmpty()
                if (shields.isNotEmpty()) {
                    val shieldText = shields.joinToString(" · ") {
                        ShixuFormatters.formatTimeRange(it.startAt, it.endAt, state.userZoneId)
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "专注保护盾 $shieldText",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                FocusControlsRow(
                    timer = state.timer,
                    onToggleStartPause = viewModel::toggleStartPause,
                    onSelectMode = viewModel::selectMode,
                    onSelectPreset = viewModel::selectPresetMinutes,
                    onReset = viewModel::resetTimer,
                )
            }
        }

        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "今日待办",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (state.todayItems.isNotEmpty()) {
                        Text(
                            text = "${state.todayItems.size}",
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onOpenCalendar,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "全部日程",
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        if (state.todayItems.isEmpty()) {
            item {
                EmptyStateCard(
                    icon = Icons.Outlined.CalendarMonth,
                    title = "今日暂无待办安排",
                    description = "可先点击镜片直接自由专注，或前往日历规划今日专注时间块。",
                    actionLabel = "前往日历",
                    onAction = onOpenCalendar,
                )
            }
        } else {
            itemsIndexed(state.todayItems, key = { _, item -> item.id.toString() }) { index, item ->
                FocusHairlineTaskRow(
                    item = item,
                    syncState = state.syncStatesByItemId[item.id],
                    selected = item.id == state.timer.selectedTaskId,
                    isMutating = state.isMutatingTask,
                    zoneId = state.userZoneId,
                    showDivider = index < state.todayItems.lastIndex,
                    onSelect = { viewModel.selectTask(item.id) },
                    onStart = {
                        viewModel.selectTask(item.id)
                        viewModel.updateTaskStatus(item, ScheduleStatus.in_progress)
                    },
                    onToggleComplete = {
                        val nextStatus = if (item.status == ScheduleStatus.completed) {
                            ScheduleStatus.planned
                        } else {
                            ScheduleStatus.completed
                        }
                        viewModel.updateTaskStatus(item, nextStatus)
                    },
                )
            }
        }

        item {
            Spacer(modifier = Modifier.height(LocalShixuDockBottomPadding.current))
        }
    }
}

@Composable
private fun LiquidFocusLens(
    timer: FocusTimerState,
    energy: EnergyTodayResponse?,
    selectedTask: ScheduleItemDTO?,
    onToggleStartPause: () -> Unit,
    onOpenEnergy: () -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()

    val waveTint = when (energy?.tier) {
        EnergyTier.peak -> semantic.peak
        EnergyTier.steady -> semantic.steady
        EnergyTier.strained -> semantic.strained
        EnergyTier.depleted -> semantic.depleted
        null -> semantic.steady
    }
    val animatedTint by animateColorAsState(
        targetValue = waveTint,
        animationSpec = tween(if (reducedMotion) 0 else 420),
        label = "Focus lens semantic tint",
    )

    val lensScale by animateFloatAsState(
        targetValue = if (timer.isRunning && !reducedMotion) 1.045f else 1f,
        animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.72f, stiffness = 260f),
        label = "Focus lens expansion",
    )
    val runningGlowAlpha by animateFloatAsState(
        targetValue = if (timer.isRunning) 1f else 0f,
        animationSpec = tween(if (reducedMotion) 0 else 420, easing = WorkbenchEasing),
        label = "Focus lens halo",
    )
    val animatedProgress by animateFloatAsState(
        targetValue = timer.progress.coerceIn(0f, 1f),
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else if (timer.isRunning) 620 else 280,
            easing = WorkbenchEasing,
        ),
        label = "Focus lens progress",
    )

    val wavePhase1: Float
    val wavePhase2: Float
    if (reducedMotion) {
        wavePhase1 = 0f
        wavePhase2 = 1.6f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "Liquid tide transition")
        val p1 by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 5600, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "Tide wave phase 1",
        )
        val p2 by infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 8200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "Tide wave phase 2",
        )
        wavePhase1 = p1
        wavePhase2 = p2
    }

    val scoreFraction = ((energy?.score ?: 55L).coerceIn(15L, 100L) / 100f)
    val liquidHeightFraction = 0.24f + 0.44f * scoreFraction

    val lensInteraction = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(252.dp),
        contentAlignment = Alignment.Center,
    ) {
        if (runningGlowAlpha > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            animatedTint.copy(alpha = 0.22f * runningGlowAlpha),
                            colors.secondary.copy(alpha = 0.12f * runningGlowAlpha),
                            Color.Transparent,
                        ),
                        radius = size.minDimension * 0.50f,
                    ),
                )
            }
        }

        Box(
            modifier = Modifier
                .size(224.dp)
                .scale(lensScale)
                .liquidPressScale(interactionSource = lensInteraction, pressedScale = 0.97f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = lensInteraction,
                    indication = null,
                    role = Role.Button,
                    onClick = onToggleStartPause,
                )
                .semantics {
                    contentDescription = if (timer.isRunning) "暂停专注计时" else "开始专注计时"
                },
            contentAlignment = Alignment.Center,
        ) {
            // Translucent radial glass sphere + dual Bezier liquid tide + top crescent specular + progress arc
            Canvas(modifier = Modifier.fillMaxSize()) {
                val diameter = size.minDimension
                val radius = diameter / 2f

                // Radial frosted glass core
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            glass.glassFillStrong,
                            glass.glassFill,
                            glass.glassFill.copy(alpha = 0.78f),
                        ),
                        center = Offset(radius * 0.85f, radius * 0.72f),
                        radius = radius * 1.15f,
                    ),
                )

                // Back liquid wave
                val backPath = buildTidalWavePath(
                    width = size.width,
                    height = size.height,
                    baseFractionFromBottom = liquidHeightFraction + 0.025f,
                    amplitudePx = 5.5.dp.toPx(),
                    phase = wavePhase2 + 1.4f,
                    cycles = 1.35f,
                )
                drawPath(path = backPath, color = animatedTint.copy(alpha = 0.14f))

                // Front liquid wave
                val frontPath = buildTidalWavePath(
                    width = size.width,
                    height = size.height,
                    baseFractionFromBottom = liquidHeightFraction,
                    amplitudePx = 4.5.dp.toPx(),
                    phase = wavePhase1,
                    cycles = 1.65f,
                )
                drawPath(path = frontPath, color = animatedTint.copy(alpha = 0.21f))

                // Top soft crescent specular highlight arc
                val specularInset = 6.dp.toPx()
                drawArc(
                    brush = Brush.verticalGradient(
                        colors = listOf(
                            glass.glassBorderTop.copy(alpha = 0.92f),
                            Color.Transparent,
                        ),
                        startY = specularInset,
                        endY = size.height * 0.44f,
                    ),
                    startAngle = -148f,
                    sweepAngle = 116f,
                    useCenter = false,
                    topLeft = Offset(specularInset, specularInset),
                    size = Size(size.width - specularInset * 2f, size.height - specularInset * 2f),
                    style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round),
                )

                // Inner ultra-thin progress ring
                val ringInset = 11.dp.toPx()
                val ringSize = Size(size.width - ringInset * 2f, size.height - ringInset * 2f)
                val ringStroke = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = glass.hairline,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(ringInset, ringInset),
                    size = ringSize,
                    style = ringStroke,
                )
                if (animatedProgress > 0.002f) {
                    drawArc(
                        color = animatedTint,
                        startAngle = -90f,
                        sweepAngle = 360f * animatedProgress,
                        useCenter = false,
                        topLeft = Offset(ringInset, ringInset),
                        size = ringSize,
                        style = ringStroke,
                    )
                }

                // Outer 2.5.dp prism chromatic dispersion halo ring
                val prismStops = glass.prismStops + glass.prismStops.first()
                val prismStroke = Stroke(width = 2.5.dp.toPx())
                drawCircle(
                    brush = Brush.sweepGradient(colors = prismStops),
                    radius = radius - prismStroke.width / 2f,
                    style = prismStroke,
                )
            }

            Column(
                modifier = Modifier.padding(horizontal = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                val mins = timer.displaySeconds / 60L
                val secs = timer.displaySeconds % 60L
                Text(
                    text = "%02d:%02d".format(mins, secs),
                    style = MaterialTheme.typography.displayLarge.merge(TabularNumeralStyle),
                    color = colors.onSurface,
                )
                Text(
                    text = selectedTask?.title ?: "自由专注",
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(modifier = Modifier.height(2.dp))
                LensEnergyPill(
                    energy = energy,
                    accentColor = animatedTint,
                    onClick = onOpenEnergy,
                )
            }
        }
    }
}

private fun buildTidalWavePath(
    width: Float,
    height: Float,
    baseFractionFromBottom: Float,
    amplitudePx: Float,
    phase: Float,
    cycles: Float,
): Path {
    val path = Path()
    val baseY = height * (1f - baseFractionFromBottom.coerceIn(0.15f, 0.85f))
    val steps = 20
    val stepWidth = width / steps
    fun yAt(x: Float): Float {
        val theta = (x / width) * cycles * (2.0 * PI).toFloat() + phase
        return baseY + sin(theta.toDouble()).toFloat() * amplitudePx
    }

    var prevX = 0f
    var prevY = yAt(0f)
    path.moveTo(0f, height)
    path.lineTo(prevX, prevY)
    for (i in 1..steps) {
        val x = i * stepWidth
        val y = yAt(x)
        val midX = (prevX + x) * 0.5f
        val midY = (prevY + y) * 0.5f
        path.quadraticTo(prevX, prevY, midX, midY)
        prevX = x
        prevY = y
    }
    path.lineTo(width, prevY)
    path.lineTo(width, height)
    path.close()
    return path
}

@Composable
private fun LensEnergyPill(
    energy: EnergyTodayResponse?,
    accentColor: Color,
    onClick: () -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }

    val (label, textColor) = when {
        energy == null -> "精力状态" to colors.onSurfaceVariant
        energy.score < 40L -> "精力 ${energy.score} · 建议休息" to semantic.strained
        else -> "精力 ${energy.score} · ${ShixuFormatters.tierShortLabel(energy.tier)}" to colors.onSurface
    }

    Row(
        modifier = Modifier
            .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.94f)
            .clip(CircleShape)
            .background(glass.glassFillStrong)
            .border(0.75.dp, glass.hairline, CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (energy != null && energy.score < 40L) semantic.strained else accentColor),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FocusControlsRow(
    timer: FocusTimerState,
    onToggleStartPause: () -> Unit,
    onSelectMode: (FocusTimerMode) -> Unit,
    onSelectPreset: (Int) -> Unit,
    onReset: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    var presetMenuExpanded by remember { mutableStateOf(false) }

    val primaryInteraction = remember { MutableInteractionSource() }
    val presetInteraction = remember { MutableInteractionSource() }

    val showReset = timer.isRunning ||
        timer.progress > 0f ||
        (timer.mode == FocusTimerMode.POMODORO && timer.displaySeconds != timer.presetMinutes * 60L) ||
        (timer.mode == FocusTimerMode.FLOW && timer.displaySeconds > 0L)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Button(
            onClick = onToggleStartPause,
            interactionSource = primaryInteraction,
            modifier = Modifier
                .heightIn(min = 48.dp)
                .liquidPressScale(interactionSource = primaryInteraction, pressedScale = 0.96f),
            shape = CircleShape,
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
            ),
        ) {
            AnimatedContent(
                targetState = timer.isRunning,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        (slideInVertically(tween(210, easing = WorkbenchEasing)) { it / 2 } + fadeIn(tween(160))) togetherWith
                            (slideOutVertically(tween(175, easing = WorkbenchEasing)) { -it / 2 } + fadeOut(tween(120)))
                    }
                },
                label = "Focus start pause text",
            ) { running ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = if (running) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = if (running) "暂停专注" else "开始专注",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }

        Box {
            LiquidGlassSurface(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .liquidPressScale(interactionSource = presetInteraction, pressedScale = 0.96f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = presetInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = { presetMenuExpanded = true },
                    ),
                shape = CircleShape,
                strong = true,
                elevation = 4.dp,
            ) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = if (timer.mode == FocusTimerMode.POMODORO) "${timer.presetMinutes}分" else "正向",
                        style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                        color = colors.onSurface,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = "切换专注时长与模式",
                        tint = colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            DropdownMenu(
                expanded = presetMenuExpanded,
                onDismissRequest = { presetMenuExpanded = false },
            ) {
                FOCUS_PRESET_MINUTES.forEach { mins ->
                    val selected = timer.mode == FocusTimerMode.POMODORO && timer.presetMinutes == mins
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = "番茄 $mins 分钟",
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            )
                        },
                        trailingIcon = {
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Outlined.Check,
                                    contentDescription = null,
                                    tint = colors.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        onClick = {
                            presetMenuExpanded = false
                            onSelectPreset(mins)
                        },
                    )
                }
                val isFlow = timer.mode == FocusTimerMode.FLOW
                DropdownMenuItem(
                    text = {
                        Text(
                            text = "正向计时",
                            fontWeight = if (isFlow) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    trailingIcon = {
                        if (isFlow) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                tint = colors.secondary,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    },
                    onClick = {
                        presetMenuExpanded = false
                        onSelectMode(FocusTimerMode.FLOW)
                    },
                )
            }
        }

        AnimatedVisibility(
            visible = showReset,
            enter = if (reducedMotion) {
                fadeIn(tween(0))
            } else {
                fadeIn(tween(180)) + scaleIn(
                    initialScale = 0.8f,
                    animationSpec = spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMedium),
                ) + expandHorizontally()
            },
            exit = if (reducedMotion) {
                fadeOut(tween(0))
            } else {
                fadeOut(tween(140)) + scaleOut(targetScale = 0.8f) + shrinkHorizontally()
            },
        ) {
            LiquidGlassOrb(
                onClick = onReset,
                contentDescription = "重置计时器",
                size = 46.dp,
                contentColor = colors.onSurface,
            ) {
                Icon(
                    imageVector = Icons.Outlined.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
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
            modifier = Modifier
                .fillMaxWidth()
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
                Text(
                    text = actionLabel,
                    color = accent,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

@Composable
private fun FocusOverloadBanner(
    alert: OverloadAlert,
    onOpenRescue: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = true,
        prismEdge = true,
        elevation = 4.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                colors = ButtonDefaults.buttonColors(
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
            modifier = Modifier
                .fillMaxWidth()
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
                modifier = Modifier
                    .size(24.dp)
                    .liquidPressScale(enabled = !isMutating, interactionSource = checkInteraction, pressedScale = 0.88f)
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = checkInteraction,
                        indication = null,
                        enabled = !isMutating,
                        role = Role.Checkbox,
                        onClick = onToggleComplete,
                    )
                    .semantics {
                        contentDescription = if (isCompleted) "标为未完成：${item.title}" else "完成：${item.title}"
                    },
                contentAlignment = Alignment.Center,
            ) {
                when {
                    isCompleted -> {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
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
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .border(1.75.dp, semantic.steady, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(10.dp)
                                    .clip(CircleShape)
                                    .background(semantic.steady),
                            )
                        }
                    }

                    else -> {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .clip(CircleShape)
                                .border(1.5.dp, colors.outline, CircleShape),
                        )
                    }
                }
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(32.dp)
                        .clip(CircleShape)
                        .background(colors.secondary),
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
                        text = "${ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zoneId)} · ${ShixuFormatters.categoryLabel(item.category)}",
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when (syncState) {
                        CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE,
                        CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE,
                        -> Text(
                            text = "待同步",
                            style = MaterialTheme.typography.labelSmall,
                            color = semantic.warning,
                        )

                        CachedScheduleItemEntity.SYNC_STATE_CONFLICT -> Text(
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
                    GlacierChoicePill(
                        label = "专注中",
                        selected = true,
                        enabled = false,
                        onClick = {},
                    )
                }
            }
        }
        if (showDivider) {
            HairlineDivider()
        }
    }
}
