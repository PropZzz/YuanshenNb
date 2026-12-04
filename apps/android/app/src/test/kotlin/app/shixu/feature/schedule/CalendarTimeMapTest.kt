package app.shixu.feature.schedule

import app.shixu.core.database.toDto
import app.shixu.core.database.toEntity
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.SchedulePresentation
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class CalendarTimeMapTest {
    @Test
    fun clipsCrossDayItemsAndSeparatesOnlyOverlappingBlocks() {
        val day = LocalDate.parse("2026-12-02")
        val zone = ZoneId.of("Asia/Shanghai")
        val crossDay = item("2026-12-01T15:30:00Z", "2026-12-01T17:15:00Z")
        val overlapping = item("2026-12-01T17:00:00Z", "2026-12-01T18:00:00Z")
        val adjacent = item("2026-12-01T18:00:00Z", "2026-12-01T18:30:00Z")
        val outside = item("2026-12-01T14:00:00Z", "2026-12-01T16:00:00Z")

        val blocks = projectTimeMap(listOf(adjacent, outside, crossDay, overlapping), day, zone)

        assertEquals(listOf(crossDay.id, overlapping.id, adjacent.id), blocks.map { it.item.id })
        assertEquals(listOf(0f, 60f, 120f), blocks.map { it.startMinute })
        assertEquals(listOf(75f, 120f, 150f), blocks.map { it.endMinute })
        assertEquals(listOf(0, 1, 0), blocks.map { it.lane })
        assertEquals(listOf(2, 2, 1), blocks.map { it.laneCount })
    }

    @Test
    fun distinguishesTheRepeatedHourDuringFallBack() {
        val day = LocalDate.parse("2026-11-01")
        val zone = ZoneId.of("America/New_York")
        val first = item("2026-11-01T01:15:00-04:00", "2026-11-01T01:45:00-04:00")
        val second = item("2026-11-01T01:15:00-05:00", "2026-11-01T01:45:00-05:00")

        val blocks = projectTimeMap(listOf(first, second), day, zone)

        assertEquals(listOf(75f, 135f), blocks.map { it.startMinute })
        assertEquals(listOf(1, 1), blocks.map { it.laneCount })
    }

    @Test
    fun monthRangeIncludesAdjacentDatesAndNavigationClampsToLeapDay() {
        val november = LocalDate.parse("2026-11-01")
        val grid = CalendarView.MONTH.range(november, GanttScale.WEEK)

        assertEquals(LocalDate.parse("2026-10-26"), grid.start)
        assertEquals(LocalDate.parse("2026-12-07"), grid.endExclusive)
        assertEquals(42, grid.days.size)
        assertEquals(LocalDate.parse("2028-02-29"), CalendarView.MONTH.shift(LocalDate.parse("2028-01-31"), GanttScale.WEEK, 1))
        assertEquals(LocalDate.parse("2026-12-31"), CalendarView.GANTT.shift(LocalDate.parse("2027-01-01"), GanttScale.DAY, -1))
        assertEquals(LocalDate.parse("2026-12-25"), CalendarView.GANTT.shift(LocalDate.parse("2027-01-01"), GanttScale.WEEK, -1))
    }

    @Test
    fun weekAndSelectedDayUseHalfOpenLocalDateWindows() {
        val zone = ZoneId.of("Asia/Shanghai")
        val monday = LocalDate.parse("2026-11-30")
        val week = CalendarView.WEEK.range(monday.plusDays(2), GanttScale.WEEK)
        val endsAtBoundary = item("2026-11-29T15:00:00Z", "2026-11-29T16:00:00Z")
        val crossesBoundary = item("2026-11-29T15:30:00Z", "2026-11-29T16:30:00Z")
        val laterInWeek = item("2026-12-03T02:00:00Z", "2026-12-03T03:00:00Z")
        val cancelled = laterInWeek.copy(id = UUID.randomUUID(), status = ScheduleStatus.cancelled)

        assertEquals(monday, week.start)
        assertEquals(monday.plusDays(7), week.endExclusive)
        val weekItems = week.itemsInRange(listOf(laterInWeek, endsAtBoundary, cancelled, crossesBoundary), zone)
        assertEquals(listOf(crossesBoundary.id, laterInWeek.id), weekItems.map { it.id })
        assertEquals(listOf(crossesBoundary.id), CalendarRange.day(monday).itemsInRange(weekItems, zone).map { it.id })
    }

    @Test
    fun ganttClipsToActualDayLengthOnSpringForward() {
        val zone = ZoneId.of("America/New_York")
        val day = LocalDate.parse("2026-03-08")
        val range = CalendarView.GANTT.range(day, GanttScale.DAY)
        val beginsBeforeDay = item("2026-03-07T23:30:00-05:00", "2026-03-08T03:00:00-04:00")
        val endsAfterDay = item("2026-03-08T23:00:00-04:00", "2026-03-09T00:30:00-04:00")
        val bars = range.ganttBars(listOf(beginsBeforeDay, endsAfterDay), zone)

        assertEquals(23, Duration.between(range.startAt(zone), range.endAt(zone)).toHours())
        assertEquals(0f, bars[0].start, 0.0001f)
        assertEquals(2f / 23, bars[0].end, 0.0001f)
        assertEquals(22f / 23, bars[1].start, 0.0001f)
        assertEquals(1f, bars[1].end, 0.0001f)
    }

    @Test
    fun cachesPresentationAndSerializesPatchOmissionAndClearDifferently() {
        val item = item("2026-12-02T08:15:00Z", "2026-12-02T09:00:00Z")
        val presentation = SchedulePresentation(SchedulePresentation.AttributeTag.coding, "goal-id", "Design")
        val cached = item.copy(presentation = presentation).toEntity()

        assertEquals(presentation, cached.toDto().presentation)
        assertNull(cached.copy(presentationJson = null).toDto().presentation)
        assertEquals("{}", ShixuJson.json.encodeToString(UpdateScheduleItemRequest()))
        assertEquals("""{"presentation":{}}""", ShixuJson.json.encodeToString(UpdateScheduleItemRequest(presentation = SchedulePresentation())))
    }

    private fun item(from: String, to: String): ScheduleItemDTO {
        val start = OffsetDateTime.parse(from)
        val end = OffsetDateTime.parse(to)
        return ScheduleItemDTO(
            category = ScheduleCategory.deep_work,
            cognitiveLoad = CognitiveLoad.medium,
            createdAt = start,
            durationMinutes = Duration.between(start, end).toMinutes(),
            endAt = end,
            flexibility = Flexibility.flexible,
            id = UUID.randomUUID(),
            notes = "",
            reminderMinutes = 0,
            startAt = start,
            status = ScheduleStatus.planned,
            title = "专注任务",
            updatedAt = start,
            userId = UUID.randomUUID(),
        )
    }
}
