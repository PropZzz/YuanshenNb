package app.shixu.feature.focus


import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.*
import app.shixu.core.ui.theme.*
import java.time.ZoneId
import java.util.UUID
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.sin
import app.shixu.core.ui.components.GlacierDropdownMenu

@Composable
internal fun FocusHeroCard(
    timer: FocusTimerState,
    energy: EnergyTodayResponse?,
    boundTask: ScheduleItemDTO?,
    todayItems: List<ScheduleItemDTO>,
    zoneId: ZoneId,
    onSelectMode: (FocusTimerMode) -> Unit,
    onSelectPreset: (Int) -> Unit,
    onSelectTask: (UUID?) -> Unit,
    onOpenEnergy: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val reducedMotion = rememberReducedMotion()
    val active = timer.hasSession || timer.finished
    val start by
        animateColorAsState(
            if (active) glass.heroGradientStart else glass.glassFill,
            tween(if (reducedMotion) 0 else 360),
            label = "Focus surface",
        )
    val end by
        animateColorAsState(
            if (active) glass.heroGradientEnd else glass.glassFill,
            tween(if (reducedMotion) 0 else 360),
            label = "Focus surface depth",
        )
    val fg by
        animateColorAsState(
            if (active) glass.heroOnSurface else colors.onSurface,
            tween(if (reducedMotion) 0 else 360),
            label = "Focus foreground",
        )
    val muted = if (active) glass.heroOnSurfaceMuted else colors.onSurfaceVariant
    val accent = if (active) glass.heroAccent else colors.primary
    var taskMenu by remember { mutableStateOf(false) }
    var presetMenu by remember { mutableStateOf(false) }
    var customDuration by rememberSaveable(active, timer.mode) { mutableStateOf(false) }
    val shape = RoundedCornerShape(28.dp)
    CompositionLocalProvider(LocalContentColor provides fg) {
        Box(
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(Brush.linearGradient(listOf(start, end)))
                .border(
                    0.85.dp,
                    if (active) Color.White.copy(alpha = 0.16f) else glass.glassBorderTop,
                    shape,
                )
        ) {
            if (active)
                FocusWaveStrip(
                    timer.isRunning,
                    energy?.tier,
                    Modifier.align(Alignment.BottomCenter),
                )
            Column(
                Modifier.fillMaxWidth().padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                val stackControls = LocalDensity.current.fontScale > 1.15f ||
                    androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 360
                if (!active) {
                    val modes: @Composable (Modifier) -> Unit = { modifier ->
                        WorkbenchSegments(
                            options =
                                listOf(
                                    FocusTimerMode.POMODORO to "番茄钟",
                                    FocusTimerMode.FLOW to "正计时",
                                ),
                            selection = timer.mode,
                            onSelect = { customDuration = false; onSelectMode(it) },
                            modifier = modifier,
                        )
                    }
                    val durationSelector: @Composable () -> Unit = {
                        if (timer.mode == FocusTimerMode.POMODORO) {
                            Box {
                                OutlinedButton(
                                    onClick = { presetMenu = true },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 10.dp),
                                    modifier = Modifier.heightIn(min = 48.dp).then(
                                        if (stackControls) Modifier.fillMaxWidth() else Modifier
                                    ),
                                ) {
                                    Text(
                                        "${timer.presetMinutes} 分钟",
                                        style =
                                            MaterialTheme.typography.labelMedium.merge(
                                                TabularNumeralStyle
                                            ),
                                    )
                                    Icon(
                                        Icons.Outlined.KeyboardArrowDown,
                                        null,
                                        Modifier.size(16.dp),
                                    )
                                }
                                GlacierDropdownMenu(presetMenu, { presetMenu = false }) {
                                    DropdownMenuItem(
                                        text = { Text("自定义时间") },
                                        leadingIcon = { Icon(Icons.Outlined.Edit, null) },
                                        onClick = { presetMenu = false; customDuration = true },
                                    )
                                    listOf(25, 45, 60, 90).forEach { minutes ->
                                        DropdownMenuItem(
                                            text = { Text("$minutes 分钟") },
                                            onClick = {
                                                customDuration = false
                                                onSelectPreset(minutes)
                                                presetMenu = false
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (stackControls) {
                        modes(Modifier.fillMaxWidth())
                        durationSelector()
                    } else {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            modes(Modifier.weight(1f))
                            durationSelector()
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val pulse =
                            if (timer.isRunning && !reducedMotion) {
                                val transition = rememberInfiniteTransition(label = "Focus status")
                                val alpha by
                                    transition.animateFloat(
                                        0.45f,
                                        1f,
                                        infiniteRepeatable(tween(1400), RepeatMode.Reverse),
                                        label = "Focus status pulse",
                                    )
                                alpha
                            } else 1f
                        Row(
                            Modifier.clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.10f))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(
                                Modifier.size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        (if (timer.isRunning) accent else semantic.strained).copy(
                                            alpha = pulse
                                        )
                                    )
                            )
                            Text(
                                when { timer.isRunning -> "专注中"; timer.finished -> "计时结束"; else -> "已暂停" },
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        Text(
                            if (timer.mode == FocusTimerMode.POMODORO)
                                "番茄钟 · ${timer.presetMinutes} 分钟"
                            else "正计时",
                            color = muted,
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        )
                    }
                }
                if (customDuration && !active && timer.mode == FocusTimerMode.POMODORO) {
                    CustomDurationInput("自定义倒计时", timer.presetMinutes, { customDuration = false }) {
                        customDuration = false
                        onSelectPreset(it)
                    }
                }
                Column {
                    Text("当前任务", color = muted, style = MaterialTheme.typography.labelMedium)
                    Box {
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 44.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { taskMenu = true }
                                .semantics { role = Role.DropdownList },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                boundTask?.title ?: "自由专注",
                                modifier = Modifier.weight(1f),
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                Icons.Outlined.KeyboardArrowDown,
                                "切换当前任务",
                                Modifier.size(22.dp),
                                tint = muted,
                            )
                        }
                        GlacierDropdownMenu(taskMenu, { taskMenu = false }, modifier = Modifier.widthIn(min = 232.dp)) {
                            app.shixu.core.ui.components.SecondaryChoice("自由专注", "不关联日程", boundTask == null) {
                                onSelectTask(null)
                                taskMenu = false
                            }
                            todayItems.filter {
                                it.status != ScheduleStatus.cancelled && it.status != ScheduleStatus.completed
                            }.forEach { task ->
                                app.shixu.core.ui.components.SecondaryChoice(
                                    task.title, ShixuFormatters.formatTimeRange(task.startAt, task.endAt, zoneId) +
                                        " · " + ShixuFormatters.cognitiveLoadLabel(task.cognitiveLoad),
                                    boundTask?.id == task.id,
                                ) {
                                    onSelectTask(task.id)
                                    taskMenu = false
                                }
                            }
                        }
                    }
                    boundTask?.let {
                        Text(
                            "${ShixuFormatters.formatTimeRange(it.startAt, it.endAt, zoneId)} · ${ShixuFormatters.cognitiveLoadLabel(it.cognitiveLoad)}",
                            color = muted,
                            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                        )
                    }
                }
                Column {
                    Text(
                        if (timer.mode == FocusTimerMode.POMODORO) "剩余时间" else "已专注",
                        color = muted,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    FocusTimerDigits(timer.displaySeconds, fg)
                    FocusTickRuler(timer, active, accent, muted)
                    if (!active) {
                        Text(
                            if (timer.mode == FocusTimerMode.FLOW)
                                "从零开始累计，适合不预设结束时间的任务。"
                            else "专注 ${timer.presetMinutes} 分钟，途中可以暂停。点上方时长可自定义。",
                            color = muted,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = if (active) Color.White.copy(alpha = 0.14f) else glass.hairline,
                )
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (active) {
                        val elapsed =
                            if (timer.mode == FocusTimerMode.FLOW) timer.displaySeconds
                            else (timer.targetSeconds - timer.displaySeconds).coerceAtLeast(0)
                        Text(
                            "已专注 ${elapsed / 60} 分 ${elapsed % 60} 秒",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                            color = muted,
                            modifier = Modifier.weight(1f),
                        )
                    } else {
                        TextButton(
                            onClick = onOpenEnergy,
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Box(
                                Modifier.size(6.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when (energy?.tier) {
                                            EnergyTier.peak -> semantic.peak
                                            EnergyTier.strained -> semantic.strained
                                            EnergyTier.depleted -> semantic.depleted
                                            else -> semantic.steady
                                        }
                                    )
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                energy?.let {
                                    "精力 ${it.score} · ${ShixuFormatters.tierShortLabel(it.tier)}"
                                } ?: "查看精力状态",
                                style =
                                    MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                maxLines = 2,
                            )
                        }
                    }
                    energy?.focusShields?.firstOrNull()?.let { shield ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(Icons.Outlined.Shield, null, Modifier.size(14.dp), tint = muted)
                            Text(
                                "保护盾至 ${shield.endAt.atZoneSameInstant(zoneId).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))}",
                                color = muted,
                                style =
                                    MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FocusTimerDigits(seconds: Long, color: Color) {
    val reducedMotion = rememberReducedMotion()
    val text = "%02d:%02d".format(seconds / 60, seconds % 60)
    BoxWithConstraints(
        Modifier.fillMaxWidth().clearAndSetSemantics {
            contentDescription = "${seconds / 60} 分 ${seconds % 60} 秒"
        }
    ) {
        val fontScale = LocalDensity.current.fontScale
        val fontSize = minOf(88f, maxWidth.value / (fontScale * text.length * 0.56f)).sp
        Row {
            text.forEach { char ->
                AnimatedContent(
                    targetState = char,
                    transitionSpec = {
                        if (reducedMotion) (fadeIn(tween(0)) togetherWith fadeOut(tween(0)))
                        else
                            (slideInVertically(tween(260)) { it / 3 } +
                                fadeIn(tween(180))) togetherWith
                                (slideOutVertically(tween(220)) { -it / 3 } + fadeOut(tween(140)))
                    },
                    label = "Timer digit",
                ) { digit ->
                    Text(
                        digit.toString(),
                        color = color,
                        style =
                            TabularNumeralStyle.copy(
                                fontSize = fontSize,
                                lineHeight = fontSize * 1.12f,
                                fontWeight = FontWeight.ExtraLight,
                                letterSpacing = (-3).sp,
                            ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun FocusTickRuler(timer: FocusTimerState, active: Boolean, accent: Color, muted: Color) {
    val totalMinutes =
        if (timer.mode == FocusTimerMode.POMODORO) timer.presetMinutes.coerceAtLeast(1) else 60
    val step = ceil(totalMinutes / 30f).toInt().coerceAtLeast(1)
    val ticks =
        (0..totalMinutes step step).toList().let {
            if (it.last() == totalMinutes) it else it + totalMinutes
        }
    // The visible hour advances while the labels and spoken duration stay cumulative.
    val startMinute = if (timer.mode == FocusTimerMode.POMODORO) 0 else timer.displaySeconds / 3600 * 60
    val elapsedMinutes =
        if (timer.mode == FocusTimerMode.POMODORO)
            (timer.targetSeconds - timer.displaySeconds).coerceAtLeast(0) / 60f
        else timer.displaySeconds / 60f - startMinute
    val measurer = rememberTextMeasurer()
    val style =
        MaterialTheme.typography.labelSmall
            .merge(TabularNumeralStyle)
            .copy(fontSize = 11.sp, color = muted)
    Canvas(
        Modifier.fillMaxWidth().height(34.dp + with(LocalDensity.current) { 16.sp.toDp() }).clearAndSetSemantics {
            contentDescription = "分钟标尺，已专注 ${startMinute + elapsedMinutes.toInt()} 分钟"
        }
    ) {
        val inset = 5.dp.toPx()
        val width = size.width - 2 * inset
        val current = ticks.minByOrNull { kotlin.math.abs(it - elapsedMinutes) }
        val lastLabelWidth = measurer.measure((startMinute + totalMinutes).toString(), style).size.width
        var labelEnd = -8.dp.toPx()
        ticks.forEachIndexed { i, minute ->
            val x = inset + width * minute / totalMinutes
            val major = i % 5 == 0 || i == ticks.lastIndex
            val isCurrent = active && minute == current
            val height = (if (isCurrent) 26 else if (major) 22 else 14).dp.toPx()
            if (isCurrent)
                drawLine(
                    accent.copy(alpha = 0.12f),
                    Offset(x, 0f),
                    Offset(x, height),
                    9.dp.toPx(),
                    StrokeCap.Round,
                )
            drawLine(
                if (active && minute <= elapsedMinutes) accent else muted.copy(alpha = 0.36f),
                Offset(x, 2.dp.toPx()),
                Offset(x, height),
                1.6.dp.toPx(),
                StrokeCap.Round,
            )
            if (major) {
                val label = measurer.measure((startMinute + minute).toString(), style)
                val left = (x - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                val gap = 8.dp.toPx()
                if (i == ticks.lastIndex || (left >= labelEnd + gap && left + label.size.width + gap <= size.width - lastLabelWidth)) {
                    drawText(label, topLeft = Offset(left, 29.dp.toPx()))
                    labelEnd = left + label.size.width
                }
            }
        }
    }
}

@Composable
private fun FocusWaveStrip(running: Boolean, tier: EnergyTier?, modifier: Modifier) {
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val reducedMotion = rememberReducedMotion()
    val tint by
        animateColorAsState(
            when (tier) {
                EnergyTier.strained -> semantic.strained
                EnergyTier.depleted -> semantic.depleted
                else -> glass.heroAccent
            },
            tween(if (reducedMotion) 0 else 360),
            label = "Focus wave semantic color",
        )
    val phases = remember { floatArrayOf(0f, 1.6f) }
    val p1: Float
    val p2: Float
    if (running && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "Focus tide")
        val first by
            transition.animateFloat(
                phases[0],
                phases[0] + (2 * PI).toFloat(),
                infiniteRepeatable(tween(5600, easing = LinearEasing)),
                label = "Front wave",
            )
        val second by
            transition.animateFloat(
                phases[1],
                phases[1] + (2 * PI).toFloat(),
                infiniteRepeatable(tween(8200, easing = LinearEasing)),
                label = "Back wave",
            )
        p1 = first
        p2 = second
        SideEffect {
            phases[0] = first
            phases[1] = second
        }
    } else {
        p1 = phases[0]
        p2 = phases[1]
    }
    Canvas(modifier.fillMaxWidth().height(48.dp)) {
        listOf(p1 to 0.10f, p2 to 0.06f).forEachIndexed { layer, (phase, alpha) ->
            val path = Path()
            path.moveTo(0f, size.height)
            for (i in 0..80) {
                val x = size.width * i / 80f
                val y =
                    size.height * (0.38f + layer * 0.13f) +
                        sin(x / size.width * 2f * PI + phase).toFloat() * 3.dp.toPx()
                path.lineTo(x, y)
            }
            path.lineTo(size.width, size.height)
            path.close()
            drawPath(path, tint.copy(alpha = alpha))
        }
    }
}

@Composable
internal fun FocusActionRow(
    timer: FocusTimerState,
    mutating: Boolean,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onComplete: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val active = timer.hasSession || timer.finished
    if (active) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).liquidPressScale(),
                shape = CircleShape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = glass.glassFillStrong,
                        contentColor = colors.onSurface,
                    ),
            ) {
                Icon(
                    if (timer.isRunning) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    null,
                    Modifier.size(20.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    when { timer.isRunning -> "暂停"; timer.finished -> "重新开始"; else -> "继续" },
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Button(
                onClick = onComplete,
                enabled = !mutating,
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).liquidPressScale(),
                shape = CircleShape,
            ) {
                Icon(Icons.Outlined.CheckCircle, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (mutating) "正在保存…" else "完成本轮", fontWeight = FontWeight.SemiBold)
            }
        }
    } else {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(
                onClick = onToggle,
                modifier = Modifier.weight(1f).height(56.dp).liquidPressScale(),
                shape = CircleShape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
            ) {
                Icon(Icons.Outlined.PlayArrow, null, Modifier.size(20.dp))
                Spacer(Modifier.width(7.dp))
                Text("开始专注", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
            }
            LiquidGlassOrb(onReset, "重置计时", size = 56.dp) {
                Icon(Icons.Outlined.RestartAlt, null, tint = colors.primary)
            }
        }
    }
}
