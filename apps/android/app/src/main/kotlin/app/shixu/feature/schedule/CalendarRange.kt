package app.shixu.feature.schedule

import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

enum class CalendarView {
    DAY, WEEK, MONTH, GANTT, LIST,
}

enum class GanttScale { WEEK, DAY }

data class CalendarRange(val start: LocalDate, val endExclusive: LocalDate) {
    val days: List<LocalDate>
        get() = generateSequence(start) { it.plusDays(1) }.takeWhile { it < endExclusive }.toList()

    fun startAt(zone: ZoneId) = start.atStartOfDay(zone).toOffsetDateTime()
    fun endAt(zone: ZoneId) = endExclusive.atStartOfDay(zone).toOffsetDateTime()

    fun itemsInRange(items: List<ScheduleItemDTO>, zone: ZoneId): List<ScheduleItemDTO> {
        val from = startAt(zone).toInstant()
        val to = endAt(zone).toInstant()
        return items.filter {
            it.status != ScheduleStatus.cancelled && it.startAt.toInstant() < to && it.endAt.toInstant() > from
        }.sortedWith(compareBy<ScheduleItemDTO> { it.startAt.toInstant() }.thenBy { it.id })
    }

    operator fun contains(day: LocalDate): Boolean = day >= start && day < endExclusive

    companion object {
        fun day(day: LocalDate) = CalendarRange(day, day.plusDays(1))

        fun week(day: LocalDate): CalendarRange {
            val monday = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            return CalendarRange(monday, monday.plusWeeks(1))
        }
    }
}

internal fun CalendarView.range(day: LocalDate, scale: GanttScale): CalendarRange = when (this) {
    CalendarView.DAY, CalendarView.LIST -> CalendarRange.day(day)
    CalendarView.WEEK -> CalendarRange.week(day)
    CalendarView.GANTT -> if (scale == GanttScale.WEEK) CalendarRange.week(day) else CalendarRange.day(day)
    CalendarView.MONTH -> {
        val first = day.withDayOfMonth(1)
        val last = first.plusMonths(1).minusDays(1)
        CalendarRange(
            CalendarRange.week(first).start,
            CalendarRange.week(last).endExclusive,
        )
    }
}

internal fun CalendarView.shift(day: LocalDate, scale: GanttScale, direction: Long): LocalDate = when (this) {
    CalendarView.MONTH -> day.plusMonths(direction)
    CalendarView.WEEK -> day.plusWeeks(direction)
    CalendarView.GANTT -> if (scale == GanttScale.WEEK) day.plusWeeks(direction) else day.plusDays(direction)
    CalendarView.DAY, CalendarView.LIST -> day.plusDays(direction)
}

internal data class GanttBar(
    val item: ScheduleItemDTO,
    val start: Float,
    val end: Float,
)

internal fun CalendarRange.ganttBars(items: List<ScheduleItemDTO>, zone: ZoneId): List<GanttBar> {
    val from = startAt(zone).toInstant()
    val to = endAt(zone).toInstant()
    return itemsInRange(items, zone).map { item ->
        GanttBar(item, timeFraction(from, to, item.startAt.toInstant()), timeFraction(from, to, item.endAt.toInstant()))
    }.filter { it.end > it.start }
}

internal fun timeFraction(from: Instant, to: Instant, instant: Instant): Float {
    val span = to.toEpochMilli() - from.toEpochMilli()
    if (span <= 0L) return 0f
    val elapsed = instant.toEpochMilli() - from.toEpochMilli()
    return (elapsed.toDouble() / span).toFloat().coerceIn(0f, 1f)
}
