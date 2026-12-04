package app.shixu.feature.schedule

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.WorkbenchSegments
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
    WorkbenchCard {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth()) {
                monthWeekdays.forEach { label ->
                    Text(label, Modifier.weight(1f), textAlign = TextAlign.Center, color = palette.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
            days.chunked(7).forEach { week ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    week.forEach { day ->
                        val selected = day == state.selectedDay
                        val inMonth = day.month == state.selectedDay.month
                        val isToday = day == state.today
                        val count = counts.getValue(day)
                        val cellColor = when {
                            selected -> palette.primary
                            isToday -> palette.secondaryContainer
                            inMonth -> palette.surfaceContainerLow
                            else -> palette.surfaceContainerLowest
                        }
                        val background by animateColorAsState(cellColor, tween(165), label = "Month date background")
                        val foreground = when {
                            selected -> palette.onPrimary
                            isToday -> palette.onSecondaryContainer
                            inMonth -> palette.onSurface
                            else -> palette.outline
                        }
                        Column(
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp)
                                .clip(MaterialTheme.shapes.extraSmall).background(background)
                                .selectable(selected, role = Role.Tab, onClick = { onSelectDay(day) })
                                .semantics {
                                    contentDescription = buildString {
                                        append(chineseDay.format(day))
                                        if (isToday) append("，今天")
                                        if (state.hasCompleteRange) append("，$count 项日程")
                                        else if (count > 0) append("，已缓存 $count 项")
                                    }
                                }.padding(vertical = 5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(day.dayOfMonth.toString(), color = foreground, style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle))
                            if (count > 0) {
                                Text(count.toString(), color = if (selected) foreground else palette.primary, style = MaterialTheme.typography.labelSmall, maxLines = 1)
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
        modifier = Modifier.fillMaxWidth().padding(start = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(Modifier.weight(1f)) {
            Text(chineseDay.format(state.selectedDay), style = MaterialTheme.typography.titleMedium)
            val count = state.dayItems.size
            Text(if (state.hasCompleteRange) "$count 项安排" else "已缓存 $count 项", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = { onOpenDay(state.selectedDay) }) { Text("查看日视图") }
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
    val grid = palette.outlineVariant.copy(alpha = 0.56f)
    val horizontal = rememberScrollState()
    val widthPixels = with(LocalDensity.current) { chartWidth.toPx() }
    LaunchedEffect(range, scale, widthPixels) {
        val anchor = if (scale == GanttScale.DAY) nowFraction ?: bars.firstOrNull()?.start ?: 0.30f
        else timeFraction(from, to, state.selectedDay.atStartOfDay(zone).toInstant())
        val tickWidth = widthPixels / ticks.size.coerceAtLeast(1)
        horizontal.scrollTo((anchor * widthPixels - tickWidth).roundToInt().coerceAtLeast(0))
    }
    WorkbenchCard {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("甘特时间轴", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            WorkbenchSegments(ganttScales, scale, onSelectScale, Modifier.widthIn(max = 132.dp))
        }
        HorizontalDivider(color = grid)
        Row(Modifier.fillMaxWidth().background(palette.surfaceContainerLow), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (state.hasCompleteRange) "${bars.size} 项日程" else "已缓存 ${bars.size} 项",
                Modifier.width(108.dp).padding(start = 10.dp),
                style = MaterialTheme.typography.labelMedium,
            )
            Box(Modifier.weight(1f).horizontalScroll(horizontal)) {
                Box(Modifier.width(chartWidth).height(46.dp)) {
                    ticks.forEachIndexed { index, tick ->
                        val nextFraction = ticks.getOrNull(index + 1)?.fraction ?: 1f
                        val offset = chartWidth * tick.fraction
                        val width = chartWidth * (nextFraction - tick.fraction)
                        val selected = tick.day == state.selectedDay
                        val dayAction = if (tick.day == null) Modifier else Modifier.selectable(selected, role = Role.Tab, onClick = { onSelectDay(tick.day) })
                        Box(
                            Modifier.offset(x = offset).width(width).height(46.dp)
                                .background(if (selected) palette.secondaryContainer else Color.Transparent).then(dayAction),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(tick.label, style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        if (bars.isEmpty()) {
            Text(
                if (state.hasCompleteRange) "当前时段暂无日程" else "当前时段没有可显示的缓存日程",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = palette.onSurfaceVariant,
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                items(bars, key = { it.item.id.toString() }) { bar ->
                    HorizontalDivider(color = grid)
                    Row(Modifier.fillMaxWidth().height(58.dp), verticalAlignment = Alignment.CenterVertically) {
                        val accent = scheduleAccent(bar.item)
                        val time = ShixuFormatters.formatTimeRange(bar.item.startAt, bar.item.endAt, zone)
                        Column(
                            Modifier.width(108.dp).height(58.dp).clickable(role = Role.Button, onClickLabel = "查看日程") { onOpenItem(bar.item) }
                                .padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Text(bar.item.title, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(time, style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle), maxLines = 1, overflow = TextOverflow.Ellipsis, color = palette.onSurfaceVariant)
                        }
                        Box(Modifier.weight(1f).horizontalScroll(horizontal)) {
                            Box(Modifier.width(chartWidth).height(58.dp), contentAlignment = Alignment.CenterStart) {
                                Canvas(Modifier.fillMaxSize()) {
                                    ticks.forEach { tick ->
                                        val x = tick.fraction * size.width
                                        drawLine(grid, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                                    }
                                    nowFraction?.let { fraction ->
                                        val x = fraction * size.width
                                        drawLine(palette.error, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.dp.toPx())
                                    }
                                }
                                Box(
                                    Modifier.offset(x = chartWidth * bar.start)
                                        .width((chartWidth * (bar.end - bar.start)).coerceAtLeast(1.dp)).height(22.dp)
                                        .clip(MaterialTheme.shapes.extraSmall).background(accent)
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
