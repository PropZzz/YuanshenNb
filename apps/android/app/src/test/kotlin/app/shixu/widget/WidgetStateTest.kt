package app.shixu.widget

import app.shixu.core.data.LocalScheduleRecord
import app.shixu.core.network.generated.models.*
import java.time.*
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class WidgetStateTest {
    private val user = UUID.randomUUID()
    private val zone = ZoneId.of("Asia/Shanghai")
    private val now = Instant.parse("2026-12-21T02:00:00Z")
    private val day = LocalDate.of(2026, 12, 21)
    private fun record(start: Int, end: Int, status: ScheduleStatus = ScheduleStatus.planned,
                       owner: UUID = user, category: ScheduleCategory = ScheduleCategory.routine): LocalScheduleRecord {
        val a = day.atStartOfDay(zone).plusHours(start.toLong()).toOffsetDateTime()
        val b = day.atStartOfDay(zone).plusHours(end.toLong()).toOffsetDateTime()
        return LocalScheduleRecord(ScheduleItemDTO(category, CognitiveLoad.low, a,
            Duration.between(a,b).toMinutes(), b, Flexibility.flexible, UUID.randomUUID(),
            "", 0, a, status, "个人日程", a, owner), "SYNCED")
    }

    private fun state(vararg items: LocalScheduleRecord, options: Options = Options(), kind: Kind = Kind.Today) =
        project(kind, options, user, items.toList(), now, zone)

    @Test fun spotlightKeepsLiveBetweenLastCompletionAndNext() {
        val done = record(8,9,ScheduleStatus.completed)
        val main = record(9,11)
        val future = record(12,13)
        val slots = state(record(7,8),future,done,main,record(15,16),kind=Kind.Spotlight).spotlight()
        assertEquals(listOf(done, main, future), listOf(slots.previous,slots.main,slots.following).map { it?.record })
    }

    @Test fun spotlightHandlesHiddenAndMissingNeighbors() {
        val done = record(8,9,ScheduleStatus.completed)
        val next = record(11,12)
        val slots = state(done,next,options=Options(completed=false),kind=Kind.Spotlight).spotlight()
        assertNull(slots.previous)
        assertEquals(next, slots.main?.record)
        assertNull(slots.following)
        assertNull(state(done,kind=Kind.Spotlight).spotlight().main)
        assertEquals(SpotlightSlots(null,null,null), state(kind=Kind.Spotlight).spotlight())
    }

    @Test fun spotlightPinsFirstVisibleTaskAndKeepsFollowing() {
        val first = record(9, 11)
        val later = record(12, 13)
        val done = record(8, 9, ScheduleStatus.completed)
        for (slots in listOf(
            state(first, later, kind = Kind.Spotlight).spotlight(),
            state(done, first, later, options = Options(completed = false), kind = Kind.Spotlight).spotlight()
        )) {
            assertTrue(slots.pinMainToTop)
            assertEquals(first, slots.main?.record)
            assertEquals(later, slots.following?.record)
        }
        assertTrue(state(later, kind = Kind.Spotlight).spotlight().pinMainToTop)
        assertFalse(state(done, first, options = Options(completed = true), kind = Kind.Spotlight).spotlight().pinMainToTop)
        assertFalse(state(done, kind = Kind.Spotlight).spotlight().pinMainToTop)
        assertFalse(state(kind = Kind.Spotlight).spotlight().pinMainToTop)
    }

    @Test fun gapRequiresPreviousAndThirtyMinutes() {
        val previous = record(8,9,ScheduleStatus.completed)
        val future = record(11,12)
        fun gap(seconds: Long) = project(Kind.Spotlight, Options(), user, listOf(previous, future),
            now.plusSeconds(seconds), zone).spotlight().gapMinutes()
        assertEquals(30L, gap(1800))
        assertNull(gap(1801))
        assertNull(gap(3600))
        assertNull(state(future, kind = Kind.Spotlight).spotlight().gapMinutes())
    }

    @Test fun spotlightPreviewUsesFirstEligibleTomorrowOnlyAfterCompletion() {
        val done = record(8,9,ScheduleStatus.completed)
        val first = record(33,34)
        val result = state(done,record(32,33,ScheduleStatus.cancelled),record(29,30,owner=UUID.randomUUID()),
            record(35,36),first,kind=Kind.Spotlight)
        assertEquals(first, result.tomorrow?.record)
        assertEquals(1, result.total)
        assertNull(state(first,kind=Kind.Spotlight).tomorrow)
        assertNull(state(record(23,26),first,kind=Kind.Spotlight).tomorrow)
        assertNull(state(done,record(48,49),kind=Kind.Spotlight).tomorrow)
    }

    @Test fun spotlightProgressUsesActualDuration() {
        assertEquals(.5f, state(record(9,11)).next!!.elapsedFraction(), .001f)
        assertEquals(0f, state(record(8,10)).next!!.elapsedFraction(), .001f)
    }

    @Test fun liveMarkersKeepTheirCategoryColor() {
        val urgent = state(record(9, 11, category = ScheduleCategory.urgent)).rows.single()
        assertTrue(urgent.live)
        assertEquals(0xFFE11D48.toInt(), urgent.markerColor(true, false, 1, 2))
        assertEquals(0xFFFB7185.toInt(), urgent.markerColor(true, true, 1, 2))
        assertEquals(1, urgent.markerColor(false, false, 1, 2))
        val done = state(record(8, 9, ScheduleStatus.completed, category = ScheduleCategory.urgent)).rows.single()
        assertEquals(2, done.markerColor(true, false, 1, 2))
        val meeting = state(record(9, 11, category = ScheduleCategory.meeting)).rows.single()
        assertEquals(0xFF0284C7.toInt(), meeting.markerColor(true, false, 1, 2))
    }

    @Test fun activeBeforeNextAndCompletedLast() {
        val past = record(8,9,ScheduleStatus.completed)
        val active = record(9,11)
        val later = record(15,16)
        val s = state(later, past, active)
        assertEquals(active, s.next?.record)
        assertEquals(listOf(active,later,past), s.rows.map { it.record })
        assertEquals(33, s.progress)
        assertEquals("剩 1时", s.next?.relative())
    }

    @Test fun timeBoundaryAndExpiredFilter() {
        val old = record(9,10)
        val next = record(11,12)
        val s = state(old, next, options = Options(overdue = false))
        assertEquals(listOf(next), s.rows.map { it.record })
        assertEquals("1时后", s.next?.relative())
        assertTrue(state(record(10,11)).next!!.live)
    }

    @Test fun excludesOtherAccountAndCancelled() {
        val s = state(record(9,11,owner = UUID.randomUUID()), record(9,11,ScheduleStatus.cancelled))
        assertTrue(s.rows.isEmpty())
        assertEquals("今天暂无安排", s.message)
    }

    @Test fun completionProgressBeforeVisibilityFilter() {
        val s = state(record(9,11,ScheduleStatus.completed),options = Options(completed = false))
        assertTrue(s.rows.isEmpty())
        assertEquals("今日安排已完成",s.message)
        assertEquals(100,s.progress)
        assertNull(s.next)
    }

    @Test fun midnightIsExclusiveAndZeroDurationBelongsToStartDay() {
        val s = state(record(-2,0),record(0,0),record(0,24),record(-2,1),kind=Kind.Timeline)
        assertEquals(3,s.total)
        assertEquals(listOf("跨天","00:00","全天"),s.rows.map { it.time(day) })
    }

    @Test fun dayAcrossDstIsNotFixedAt24Hours() {
        val z = ZoneId.of("America/New_York")
        val d = LocalDate.of(2026,3,8)
        val start = d.atStartOfDay(z)
        val end = d.plusDays(1).atStartOfDay(z)
        val e = Entry(record(0,24), start, end, start.toInstant())
        assertEquals(23,Duration.between(start,end).toHours())
        assertEquals("全天",e.time(d))
        assertFalse(e.covers(d.plusDays(1)))
    }

    @Test fun monthStartsMondayHasFiveOrSixWeeks() {
        assertEquals(35,monthCells(day).size)
        assertEquals(42,monthCells(LocalDate.of(2026,8,1)).size)
        assertEquals(29,monthCells(LocalDate.of(2028,2,1)).filterNotNull().size)
        assertEquals(day,monthCells(day)[21])
    }

    @Test fun selectedDateAndMarkersAreIndependent() {
        val a = Options(selected = day.plusDays(1).toString())
        val b = Options()
        val s = state(record(23,26),record(48,50,category=ScheduleCategory.urgent),
            options=a.copy(categories=setOf("routine")),kind=Kind.Month)
        assertEquals(setOf(day,day.plusDays(1)),s.marked)
        assertEquals(day.plusDays(1),s.date)
        assertEquals(day,b.day(day))
        assertEquals("跨天",s.rows.single().time(s.date))
    }

    @Test fun preferencesDoNotPersistTitlesOrAccountIds() {
        val opt = Options(privateTitles=true, selected=day.toString(),categories=setOf("meeting"))
        val json = Json.encodeToString(opt)
        assertEquals(opt,Json.decodeFromString<Options>(json))
        assertFalse(json.contains("个人日程"))
        assertFalse(json.contains(user.toString()))
    }
}
