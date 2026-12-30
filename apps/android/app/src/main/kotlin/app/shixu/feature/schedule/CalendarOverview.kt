package app.shixu.feature.schedule

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val monthWeekdays = listOf("一", "二", "三", "四", "五", "六", "日")

@Composable
internal fun CalendarMonthMap(state: CalendarUiState, onSelectDay: (LocalDate) -> Unit) {
    val days = remember(state.range) { state.range.days }
    val counts = remember(days, state.rangeItems, state.userZoneId) {
        days.associateWith { CalendarRange.day(it).itemsInRange(state.rangeItems, state.userZoneId).size }
    }
    val palette = MaterialTheme.colorScheme
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(Modifier.fillMaxWidth()) {
                monthWeekdays.forEach { label ->
                    Text(
                        text = label,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center,
                        color = palette.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            HairlineDivider()
            days.chunked(7).forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    week.forEach { day ->
                        val selected = day == state.selectedDay
                        val inMonth = day.month == state.selectedDay.month
                        val isToday = day == state.today
                        val count = counts.getValue(day)
                        val cellColor = when {
                            selected -> palette.primary
                            isToday -> palette.secondaryContainer.copy(alpha = 0.68f)
                            else -> Color.Transparent
                        }
                        val background by animateColorAsState(
                            targetValue = cellColor,
                            animationSpec = tween(165),
                            label = "Month date background",
                        )
                        val foreground = when {
                            selected -> palette.onPrimary
                            isToday -> palette.secondary
                            inMonth -> palette.onSurface
                            else -> palette.outline.copy(alpha = 0.7f)
                        }
                        val interaction = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .liquidPressScale(enabled = !selected, interactionSource = interaction, pressedScale = 0.93f)
                                .clip(RoundedCornerShape(14.dp))
                                .background(background)
                                .selectable(
                                    selected = selected,
                                    interactionSource = interaction,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onSelectDay(day) },
                                )
                                .semantics {
                                    contentDescription = buildString {
                                        append(chineseDay.format(day))
                                        if (isToday) append("，今天")
                                        if (count > 0) append("，共 $count 项安排")
                                    }
                                }
                                .padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(
                                text = day.dayOfMonth.toString(),
                                color = foreground,
                                style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                                fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            if (count > 0) {
                                Text(
                                    text = count.toString(),
                                    color = if (selected) foreground.copy(alpha = 0.85f) else palette.secondary,
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                    maxLines = 1,
                                )
                            } else if (isToday && !selected) {
                                Box(
                                    modifier = Modifier
                                        .padding(top = 2.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(palette.secondary),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SelectedDayAgendaHeader(state: CalendarUiState, onOpenDay: (LocalDate) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 2.dp, top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = chineseDay.format(state.selectedDay),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val count = state.dayItems.size
            Text(
                text = when {
                    state.isLoading -> "正在更新日程…"
                    !state.hasCompleteRange || state.rangeError != null ->
                        if (count == 0) "当日安排尚未确认" else "本地显示 $count 项，尚未同步"
                    else -> "共 $count 项安排"
                },
                style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = { onOpenDay(state.selectedDay) },
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text("日视图", style = MaterialTheme.typography.labelLarge)
            Icon(
                imageVector = Icons.Outlined.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

private data class GanttTick(val fraction: Float, val label: String, val day: LocalDate? = null)

private val ganttHour = DateTimeFormatter.ofPattern("HH:mm")
private val ganttScales = listOf(GanttScale.WEEK to "按周", GanttScale.DAY to "按日")

private fun ganttTicks(range: CalendarRange, zone: ZoneId, scale: GanttScale): List<GanttTick> {
    val from = range.startAt(zone).toInstant()
    val to = range.endAt(zone).toInstant()
    return when (scale) {
        GanttScale.WEEK -> range.days.map { day ->
            GanttTick(timeFraction(from, to, day.atStartOfDay(zone).toInstant()), "${day.monthValue}/${day.dayOfMonth}", day)
        }
        GanttScale.DAY -> generateSequence(from) { it.plusSeconds(3600) }.takeWhile { it < to }.map { time ->
            GanttTick(timeFraction(from, to, time), ganttHour.format(time.atZone(zone)))
        }.toList()
    }
}

@Composable
internal fun CalendarGanttMap(
    state: CalendarUiState,
    onSelectScale: (GanttScale) -> Unit,
    onSelectDay: (LocalDate) -> Unit,
    onOpenItem: (ScheduleItemDTO) -> Unit,
) {
    val palette = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val zone = state.userZoneId
    val range = state.range
    val scale = state.ganttScale
    val bars = remember(range, zone, state.rangeItems) { range.ganttBars(state.rangeItems, zone) }
    val ticks = remember(range, zone, scale) { ganttTicks(range, zone, scale) }
    val chartWidth = 66.dp * ticks.size
    val now = calendarNow()
    val from = range.startAt(zone).toInstant()
    val to = range.endAt(zone).toInstant()
    val nowFraction = now.takeIf { it >= from && it < to }?.let { timeFraction(from, to, it) }
    val horizontal = rememberScrollState()
    val widthPixels = with(LocalDensity.current) { chartWidth.toPx() }
    LaunchedEffect(range, scale, widthPixels) {
        val anchor = if (scale == GanttScale.DAY) nowFraction ?: bars.firstOrNull()?.start ?: 0.30f
        else timeFraction(from, to, state.selectedDay.atStartOfDay(zone).toInstant())
        val tickWidth = widthPixels / ticks.size.coerceAtLeast(1)
        horizontal.scrollTo((anchor * widthPixels - tickWidth).roundToInt().coerceAtLeast(0))
    }

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "排期时间轴",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.onSurface,
                )
                WorkbenchSegments(
                    options = ganttScales,
                    selection = scale,
                    onSelect = onSelectScale,
                    modifier = Modifier.widthIn(max = 132.dp),
                    track = glass.glassFill.copy(alpha = 0.62f),
                    indicator = glass.dockIndicatorFill,
                )
            }
            HairlineDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(glass.glassFill.copy(alpha = 0.45f)),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "共 ${bars.size} 项安排",
                    modifier = Modifier
                        .width(108.dp)
                        .padding(start = 12.dp),
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                    color = palette.onSurfaceVariant,
                )
                Box(Modifier.weight(1f).horizontalScroll(horizontal)) {
                    Box(Modifier.width(chartWidth).height(44.dp)) {
                        ticks.forEachIndexed { index, tick ->
                            val nextFraction = ticks.getOrNull(index + 1)?.fraction ?: 1f
                            val offset = chartWidth * tick.fraction
                            val width = chartWidth * (nextFraction - tick.fraction)
                            val selected = tick.day == state.selectedDay
                            val dayAction = if (tick.day == null) {
                                Modifier
                            } else {
                                Modifier.selectable(selected, role = Role.Tab, onClick = { onSelectDay(tick.day) })
                            }
                            Box(
                                modifier = Modifier
                                    .offset(x = offset)
                                    .width(width)
                                    .height(44.dp)
                                    .background(if (selected) palette.secondaryContainer.copy(alpha = 0.65f) else Color.Transparent)
                                    .then(dayAction),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = tick.label,
                                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                                    color = if (selected) palette.secondary else palette.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
            if (bars.isEmpty()) {
                Text(
                    text = "暂无日程",
                    modifier = Modifier.padding(18.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.onSurfaceVariant,
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    items(bars, key = { it.item.id.toString() }) { bar ->
                        HairlineDivider()
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(56.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val accent = scheduleAccent(bar.item)
                            val time = ShixuFormatters.formatTimeRange(bar.item.startAt, bar.item.endAt, zone)
                            Column(
                                modifier = Modifier
                                    .width(108.dp)
                                    .height(56.dp)
                                    .clickable(role = Role.Button, onClickLabel = "查看日程") { onOpenItem(bar.item) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.Center,
                            ) {
                                Text(
                                    text = bar.item.title,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = palette.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = time,
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    color = palette.onSurfaceVariant,
                                )
                            }
                            Box(Modifier.weight(1f).horizontalScroll(horizontal)) {
                                Box(Modifier.width(chartWidth).height(56.dp), contentAlignment = Alignment.CenterStart) {
                                    Canvas(Modifier.fillMaxSize()) {
                                        ticks.forEach { tick ->
                                            val x = tick.fraction * size.width
                                            drawLine(glass.hairline, Offset(x, 0f), Offset(x, size.height), strokeWidth = 0.75.dp.toPx())
                                        }
                                        nowFraction?.let { fraction ->
                                            val x = fraction * size.width
                                            drawLine(semantic.depleted, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.5.dp.toPx())
                                        }
                                    }
                                    Box(
                                        modifier = Modifier
                                            .offset(x = chartWidth * bar.start)
                                            .width((chartWidth * (bar.end - bar.start)).coerceAtLeast(4.dp))
                                            .height(22.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(accent.copy(alpha = 0.85f))
                                            .clickable(role = Role.Button, onClickLabel = "查看日程") { onOpenItem(bar.item) }
                                            .semantics { contentDescription = "${bar.item.title}，$time" },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
