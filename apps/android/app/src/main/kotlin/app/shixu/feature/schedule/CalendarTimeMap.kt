package app.shixu.feature.schedule

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.HourlyEnergyPoint
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.SchedulePresentation.AttributeTag
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

private val hourLabel = DateTimeFormatter.ofPattern("HH:mm")
private const val HOUR_HEIGHT = 60

internal data class TimeMapBlock(
    val item: ScheduleItemDTO,
    val startMinute: Float,
    val endMinute: Float,
    val lane: Int = 0,
    val laneCount: Int = 1,
)

private fun minutesBetween(start: Instant, end: Instant): Float =
    Duration.between(start, end).toMillis() / 60_000f

internal fun projectTimeMap(items: List<ScheduleItemDTO>, day: LocalDate, zone: ZoneId): List<TimeMapBlock> {
    val start = day.atStartOfDay(zone).toInstant()
    val end = day.plusDays(1).atStartOfDay(zone).toInstant()
    val ordered = items.mapNotNull { item ->
        val from = maxOf(start, item.startAt.toInstant())
        val to = minOf(end, item.endAt.toInstant())
        if (from >= to) null else TimeMapBlock(item, minutesBetween(start, from), minutesBetween(start, to))
    }.sortedWith(compareBy<TimeMapBlock> { it.startMinute }.thenByDescending { it.endMinute })

    val layout = mutableListOf<TimeMapBlock>()
    val cluster = mutableListOf<TimeMapBlock>()
    val laneEnds = mutableListOf<Float>()
    fun flushCluster() {
        layout.addAll(cluster.map { it.copy(laneCount = laneEnds.size) })
        cluster.clear()
        laneEnds.clear()
    }
    for (block in ordered) {
        if (laneEnds.all { it <= block.startMinute }) flushCluster()
        val freeLane = laneEnds.indexOfFirst { it <= block.startMinute }
        val lane = if (freeLane >= 0) freeLane else laneEnds.size
        if (freeLane >= 0) laneEnds[lane] = block.endMinute else laneEnds.add(block.endMinute)
        cluster.add(block.copy(lane = lane))
    }
    flushCluster()
    return layout
}

@Composable
internal fun CalendarTimeMap(
    day: LocalDate,
    zone: ZoneId,
    items: List<ScheduleItemDTO>,
    energyPoints: List<HourlyEnergyPoint>,
    complete: Boolean,
    onOpenItem: (ScheduleItemDTO) -> Unit,
) {
    val now = calendarNow()
    val scroll = rememberCalendarTimeScroll(day, zone, items, now)
    val palette = MaterialTheme.colorScheme

    WorkbenchCard {
        Row(
            modifier = Modifier.fillMaxWidth().background(palette.surfaceContainerLow).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("${day.monthValue}月${day.dayOfMonth}日", style = MaterialTheme.typography.titleMedium)
            Text(if (complete) "${items.size} 项安排" else "已缓存 ${items.size} 项", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text(zone.id, style = MaterialTheme.typography.labelSmall, color = palette.onSurfaceVariant)
        }
        TimeMapTrack(day, zone, items, energyPoints, now, onOpenItem, Modifier.fillMaxWidth().height(404.dp).verticalScroll(scroll))
    }
}

@Composable
internal fun CalendarWeekMap(
    state: CalendarUiState,
    onSelectDay: (LocalDate) -> Unit,
    onOpenItem: (ScheduleItemDTO) -> Unit,
) {
    val now = calendarNow()
    val days = remember(state.range) { state.range.days }
    val itemsByDay = remember(days, state.rangeItems, state.userZoneId) {
        days.associateWith { CalendarRange.day(it).itemsInRange(state.rangeItems, state.userZoneId) }
    }
    val horizontal = rememberScrollState()
    val vertical = rememberCalendarTimeScroll(state.selectedDay, state.userZoneId, state.dayItems, now)
    val columnWidth = 152.dp
    val trackHeight = remember(days, state.userZoneId) {
        days.maxOf { day ->
            val dayRange = CalendarRange.day(day)
            minutesBetween(dayRange.startAt(state.userZoneId).toInstant(), dayRange.endAt(state.userZoneId).toInstant())
        }.dp
    }
    val divider = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val columnPixels = with(LocalDensity.current) { columnWidth.roundToPx() }
    LaunchedEffect(state.range, state.selectedDay, columnPixels) {
        val selectedColumn = days.indexOf(state.selectedDay)
        val offset = (selectedColumn - 1).coerceAtLeast(0) * columnPixels
        horizontal.animateScrollTo(offset, tween(230))
    }
    WorkbenchCard {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("周时间地图", style = MaterialTheme.typography.titleMedium)
            Text("左右滑动查看一周，点日期可选中当天", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.fillMaxWidth().horizontalScroll(horizontal)) {
            Row {
                days.forEach { day ->
                    val selected = day == state.selectedDay
                    val palette = MaterialTheme.colorScheme
                    val background by animateColorAsState(
                        if (selected) palette.secondaryContainer else palette.surfaceContainerLow,
                        tween(165),
                        label = "Week date background",
                    )
                    Column(
                        modifier = Modifier.width(columnWidth)
                            .background(background)
                            .selectable(selected, role = Role.Tab, onClick = { onSelectDay(day) })
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(chineseDay.format(day), style = MaterialTheme.typography.labelLarge)
                        val count = itemsByDay.getValue(day).size
                        Text(if (state.hasCompleteRange) "$count 项安排" else "已缓存 $count 项", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            Row(Modifier.height(390.dp).verticalScroll(vertical)) {
                days.forEach { day ->
                    val energy = state.energy?.hourlyCurve.orEmpty().takeIf {
                        state.showEnergyOverlay && day == state.selectedDay
                    }.orEmpty()
                    TimeMapTrack(day, state.userZoneId, itemsByDay.getValue(day), energy, now, onOpenItem, Modifier.width(columnWidth - 1.dp), gutterWidth = 42.dp)
                    Box(Modifier.width(1.dp).height(trackHeight).background(divider))
                }
            }
        }
    }
}

@Composable
private fun rememberCalendarTimeScroll(day: LocalDate, zone: ZoneId, items: List<ScheduleItemDTO>, now: Instant): androidx.compose.foundation.ScrollState {
    val dayStart = day.atStartOfDay(zone).toInstant()
    val anchor = remember(day, zone) {
        if (day == now.atZone(zone).toLocalDate()) minutesBetween(dayStart, now)
        else items.firstOrNull()?.let { minutesBetween(dayStart, it.startAt.toInstant()) } ?: 9 * 60f
    }
    val pixelsPerMinute = with(LocalDensity.current) { HOUR_HEIGHT.dp.toPx() / 60f }
    val scroll = rememberScrollState()
    LaunchedEffect(day, zone, pixelsPerMinute) {
        scroll.scrollTo(((anchor - 60f).coerceAtLeast(0f) * pixelsPerMinute).roundToInt())
    }
    return scroll
}

@Composable
internal fun calendarNow(): Instant {
    val now by produceState(Instant.now()) {
        while (true) {
            delay(30_000)
            value = Instant.now()
        }
    }
    return now
}

@Composable
private fun TimeMapTrack(
    day: LocalDate,
    zone: ZoneId,
    items: List<ScheduleItemDTO>,
    energyPoints: List<HourlyEnergyPoint>,
    now: Instant,
    onOpenItem: (ScheduleItemDTO) -> Unit,
    modifier: Modifier = Modifier,
    gutterWidth: Dp = 56.dp,
) {
    val start = remember(day, zone) { day.atStartOfDay(zone).toInstant() }
    val end = remember(day, zone) { day.plusDays(1).atStartOfDay(zone).toInstant() }
    val dayMinutes = minutesBetween(start, end)
    val hours = remember(start, end) { generateSequence(start) { it.plusSeconds(3600) }.takeWhile { it < end }.toList() }
    val blocks = remember(items, day, zone) { projectTimeMap(items, day, zone) }
    val nowMinute = now.takeIf { it >= start && it < end }?.let { minutesBetween(start, it) }
    val palette = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current

    BoxWithConstraints(modifier = modifier) {
        val eventWidth = (maxWidth - gutterWidth - 8.dp).coerceAtLeast(0.dp)
        fun minuteOffset(minute: Float) = (minute * HOUR_HEIGHT / 60f).dp
        Box(Modifier.fillMaxWidth().height(minuteOffset(dayMinutes)).clipToBounds()) {
            hours.forEach { hour ->
                val point = energyPoints.firstOrNull { it.hourStartAt.toInstant() == hour }
                val energyColor = when (point?.tier) {
                    EnergyTier.peak -> semantic.peak
                    EnergyTier.steady -> semantic.steady
                    EnergyTier.strained -> semantic.strained
                    EnergyTier.depleted -> semantic.depleted
                    null -> Color.Transparent
                }
                Column(Modifier.fillMaxWidth().offset(y = minuteOffset(minutesBetween(start, hour)))) {
                    HorizontalDivider(color = palette.outlineVariant.copy(alpha = 0.48f))
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            hourLabel.format(hour.atZone(zone)),
                            modifier = Modifier.width(gutterWidth - 6.dp).padding(start = 3.dp, top = 4.dp),
                            color = palette.onSurfaceVariant,
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        )
                        Box(Modifier.width(4.dp).height(HOUR_HEIGHT.dp).background(energyColor))
                    }
                }
            }
            blocks.forEach { block ->
                val width = eventWidth / block.laneCount
                val height = minuteOffset(block.endMinute - block.startMinute)
                val accent = scheduleAccent(block.item)
                val time = ShixuFormatters.formatTimeRange(block.item.startAt, block.item.endAt, zone)
                Box(
                    modifier = Modifier
                        .offset(x = gutterWidth + width * block.lane, y = minuteOffset(block.startMinute))
                        .width(width)
                        .height(height)
                        .padding(end = 3.dp)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(palette.surfaceContainerLow)
                        .background(accent.copy(alpha = 0.20f))
                        .clickable(role = Role.Button, onClickLabel = "查看日程") { onOpenItem(block.item) }
                        .semantics { contentDescription = "$time，${block.item.title}" },
                ) {
                    Box(Modifier.width(3.dp).height(height).background(accent))
                    if (height >= 18.dp && width >= 35.dp) {
                        Text(
                            block.item.title,
                            modifier = Modifier.padding(start = 7.dp, end = 3.dp, top = 2.dp),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            nowMinute?.let { minute ->
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth().offset(x = gutterWidth, y = minuteOffset(minute)),
                    thickness = 2.dp,
                    color = palette.error,
                )
            }
        }
    }
}

@Composable
internal fun scheduleAccent(item: ScheduleItemDTO): Color {
    val semantic = LocalShixuSemanticColors.current
    return item.presentation?.attributeTag?.appearance?.accent ?: when (item.category) {
        ScheduleCategory.recovery -> semantic.positive
        ScheduleCategory.meeting -> semantic.steady
        ScheduleCategory.urgent -> semantic.depleted
        else -> MaterialTheme.colorScheme.primary
    }
}

internal data class ScheduleAttributeAppearance(val label: String, val accent: Color)

internal val AttributeTag.appearance: ScheduleAttributeAppearance
    get() = when (this) {
        AttributeTag.review -> ScheduleAttributeAppearance("方案评审", Color(0xFF7D5689))
        AttributeTag.collaboration -> ScheduleAttributeAppearance("跨部门协同", Color(0xFF3269AA))
        AttributeTag.coding -> ScheduleAttributeAppearance("架构编码", Color(0xFF236B67))
        AttributeTag.research -> ScheduleAttributeAppearance("随笔调研", Color(0xFF7566A7))
        AttributeTag.routine -> ScheduleAttributeAppearance("日常规程", Color(0xFF87653C))
        AttributeTag.study -> ScheduleAttributeAppearance("上课学习", Color(0xFF3F7A4E))
        AttributeTag.homework -> ScheduleAttributeAppearance("作业自习", Color(0xFF25836F))
        AttributeTag.exam -> ScheduleAttributeAppearance("考试复习", Color(0xFFA24D58))
        AttributeTag.meeting -> ScheduleAttributeAppearance("工作会议", Color(0xFF317A9B))
        AttributeTag.project -> ScheduleAttributeAppearance("项目推进", Color(0xFFAD652F))
        AttributeTag.recovery -> ScheduleAttributeAppearance("运动休息", Color(0xFF7B7832))
    }
