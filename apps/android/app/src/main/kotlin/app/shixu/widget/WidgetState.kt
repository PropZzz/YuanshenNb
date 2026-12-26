package app.shixu.widget

import android.content.Context
import androidx.core.content.edit
import app.shixu.core.data.LocalScheduleRecord
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleStatus
import java.time.*
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal enum class Kind(val title: String, val size: String) {
    Overview("今日概览", "2×2"), Today("今日日程", "3×2"),
    Timeline("时间轴日程", "4×4"), Month("月历日程", "4×4 / 4×5"),
    Energy("今日精力", "2×2"), Focus("专注计时", "2×2"), Spotlight("日程焦点", "3×2")
}

@Serializable
internal data class Options(
    val theme: Int = 1,
    val opacity: Int = 100,
    val accent: Int = 0,
    val compact: Boolean = false,
    val completed: Boolean = true,
    val overdue: Boolean = true,
    val colors: Boolean = true,
    val progress: Boolean = true,
    val add: Boolean = true,
    val countdown: Boolean = true,
    val privateTitles: Boolean = false,
    val categories: Set<String> = ScheduleCategory.entries.map { it.value }.toSet(),
    val selected: String? = null,
) {
    fun day(today: LocalDate): LocalDate = selected?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: today
}

internal class WidgetPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("schedule_widgets_v1", Context.MODE_PRIVATE)
    fun read(id: Int): Options = runCatching {
        Json.decodeFromString<Options>(prefs.getString(id.toString(), null) ?: return Options())
    }.getOrDefault(Options())
    fun save(id: Int, options: Options) = prefs.edit { putString(id.toString(), Json.encodeToString(options)) }
    fun remove(id: Int) = prefs.edit { remove(id.toString()) }
    fun resetDays() {
        prefs.all.keys.mapNotNull { it.toIntOrNull() }.forEach { id ->
            save(id, read(id).copy(selected = null))
        }
    }
}

internal val clockFormat = DateTimeFormatter.ofPattern("HH:mm", java.util.Locale.ROOT)
internal fun LocalDate.label() = "${monthValue}月${dayOfMonth}日  星期${"一二三四五六日"[dayOfWeek.value - 1]}"
internal fun monthCells(day: LocalDate): List<LocalDate?> {
    val first = day.withDayOfMonth(1)
    val offset = first.dayOfWeek.value - 1
    val slots = maxOf(35, ((day.lengthOfMonth() + offset + 6) / 7) * 7)
    return List(slots) { index ->
        (index - offset + 1).takeIf { it in 1..day.lengthOfMonth() }?.let(first::withDayOfMonth)
    }
}

internal data class Entry(
    val record: LocalScheduleRecord,
    val start: ZonedDateTime,
    val end: ZonedDateTime,
    val now: Instant,
) {
    val item get() = record.item
    val done get() = item.status == ScheduleStatus.completed
    val live get() = !done && !now.isBefore(start.toInstant()) && now.isBefore(end.toInstant())
    val overdue get() = !done && !live && !now.isBefore(end.toInstant())
    val lastDay get() = (if (end.isAfter(start)) end.minusNanos(1) else start).toLocalDate()
    fun covers(date: LocalDate) = date >= start.toLocalDate() && date <= lastDay
    fun time(date: LocalDate): String {
        val midnight = date.atStartOfDay(start.zone)
        return when {
            start <= midnight && end >= date.plusDays(1).atStartOfDay(start.zone) -> "全天"
            start < midnight -> "跨天"
            else -> start.format(clockFormat)
        }
    }
    fun relative(): String {
        if (done) return "已完成"
        if (overdue) return "已逾期"
        val minutes = (Duration.between(now, (if (live) end else start).toInstant()).seconds + 59).div(60).coerceAtLeast(1)
        val duration = if (minutes < 60) "${minutes}分" else "${minutes / 60}时" + if (minutes % 60 == 0L) "" else "${minutes % 60}分"
        return if (live) "剩 $duration" else "${duration}后"
    }
}

internal data class DayState(
    val date: LocalDate,
    val today: LocalDate,
    val total: Int,
    val finished: Int,
    val rows: List<Entry>,
    val next: Entry?,
    val marked: Set<LocalDate>,
    val tomorrow: Entry? = null,
) {
    val remaining get() = total - finished
    val progress get() = if (total == 0) 0 else finished * 100 / total
    val message get() = when {
        total == 0 -> if (date == today) "今天暂无安排" else "当天暂无安排"
        remaining == 0 -> if (date == today) "今日安排已完成" else "当天安排已完成"
        else -> ""
    }
}

internal fun project(
    kind: Kind, options: Options, owner: UUID, records: List<LocalScheduleRecord>, now: Instant, zone: ZoneId,
): DayState {
    val today = now.atZone(zone).toLocalDate()
    val date = if (kind == Kind.Month) options.day(today) else today
    val entries = records.asSequence()
        .filter { it.item.userId == owner && it.item.status != ScheduleStatus.cancelled && it.item.category.value in options.categories }
        .map { Entry(it, it.item.startAt.atZoneSameInstant(zone), it.item.endAt.atZoneSameInstant(zone), now) }
        .filter { options.overdue || !it.overdue }
        .toList()
    val marked = if (kind == Kind.Month) monthCells(date).filterNotNull().filterTo(mutableSetOf()) { d ->
        entries.any { it.covers(d) && (!it.done || options.completed) }
    } else emptySet()
    val daily = entries.filter { it.covers(date) }.sortedBy { it.start.toInstant() }
    val visible = daily.filter { options.completed || !it.done }
    val rows = if (kind == Kind.Today) visible.sortedBy { it.done } else visible
    val next = daily.firstOrNull { it.live } ?: daily.firstOrNull { !it.done && !it.overdue } ?: daily.firstOrNull { !it.done }
    val tomorrow = if (kind == Kind.Spotlight && next == null && daily.isNotEmpty())
        entries.filter { !it.done && it.start.toLocalDate() == today.plusDays(1) }
            .minByOrNull { it.start.toInstant() }
    else null
    return DayState(date, today, daily.size, daily.count { it.done }, rows, next, marked, tomorrow)
}

internal fun Entry.elapsedFraction(): Float {
    if (!live) return 0f
    val elapsed = Duration.between(start.toInstant(), now).toMillis()
    val length = Duration.between(start.toInstant(), end.toInstant()).toMillis()
    return (elapsed.toDouble() / length.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)
}

internal fun SpotlightSlots.gapMinutes(): Long? {
    val event = main ?: return null
    if (previous == null || event.record.isConflict || event.live || event.overdue) return null
    return Duration.between(event.now, event.start.toInstant()).toMinutes().takeIf { it >= 30 }
}

internal data class SpotlightSlots(val previous: Entry?, val main: Entry?, val following: Entry?) {
    val pinMainToTop get() = main != null && previous == null
}

internal fun DayState.spotlight(): SpotlightSlots {
    val previous = rows.filter { it.done }.maxByOrNull { it.item.updatedAt.toInstant() }
    val following = rows.firstOrNull { !it.done && !it.overdue && it != next }
    return SpotlightSlots(previous, next, following)
}
