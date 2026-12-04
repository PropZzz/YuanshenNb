package app.shixu.feature.schedule.importing

import app.shixu.core.network.generated.models.SchedulePresentation.AttributeTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.nio.charset.Charset
import java.time.OffsetDateTime
import java.time.ZoneId

class ScheduleImportParserTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")

    @Test
    fun readsChineseCsvAndKeepsQuotedNotesAndCrossMidnightDates() {
        val csv = "日程名称,日期,开始时间,结束时间,属性标签,备注,地点\r\n" +
            "\"评审,同步\",2026年12月2日,23:30,00:45,方案评审,\"第一行\r\n第二行“备注”\",3楼"
        val request = ScheduleImportParser.parse("日程.csv", csv.toByteArray(Charset.forName("GB18030")), shanghai).single().request!!
        assertEquals("评审,同步", request.title)
        assertEquals(OffsetDateTime.parse("2026-12-02T23:30:00+08:00"), request.startAt)
        assertEquals(OffsetDateTime.parse("2026-12-03T00:45:00+08:00"), request.endAt)
        assertEquals(AttributeTag.review, request.presentation?.attributeTag)
        assertEquals("第一行\r\n第二行“备注”\n地点：3楼", request.notes)
    }

    @Test
    fun leavesBadTableRowsInPreviewAndUsesDefaultDurationForValidRows() {
        val tsv = "\uFEFFtitle\tdate\tstart\nValid\t2026/12/3\t9:15\nInvalid\t2026/2/30\t9:00"
        val rows = ScheduleImportParser.parse("rows.tsv", tsv.toByteArray(), shanghai)
        assertEquals(OffsetDateTime.parse("2026-12-03T10:15:00+08:00"), rows[0].request?.endAt)
        assertNull(rows[1].request)
        assertNotNull(rows[1].error)
        assertThrows(IllegalArgumentException::class.java) {
            ScheduleImportParser.parse("bad.csv", "title,start\n\"unclosed".toByteArray(), shanghai)
        }
    }

    @Test
    fun readsIcsByEventTimeZoneAndLeavesRecurringEventsForReview() {
        val ics = """
            BEGIN:VCALENDAR
            BEGIN:VEVENT
            DTSTART;TZID=Asia/Shanghai:20261202T090000
            DTEND:20261202T020000Z
            SUMMARY:跨端同步\,记录
            DESCRIPTION:折行
             内容
            BEGIN:VALARM
            DESCRIPTION:提醒内容
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261203T010000Z
            DURATION:PT60M
            SUMMARY:重复日程
            RRULE:FREQ=DAILY
            END:VEVENT
            END:VCALENDAR
        """.trimIndent()
        val rows = ScheduleImportParser.parse("calendar.ics", ics.toByteArray(), shanghai)
        assertEquals("跨端同步,记录", rows[0].title)
        assertEquals("折行内容", rows[0].request?.notes)
        assertEquals(OffsetDateTime.parse("2026-12-02T09:00+08:00"), rows[0].request?.startAt)
        assertEquals(OffsetDateTime.parse("2026-12-02T02:00Z"), rows[0].request?.endAt)
        assertEquals("请先展开重复事件", rows[1].error)
    }

    @Test
    fun detectsDuplicatesAcrossOffsetsAndFlagsAmbiguousLocalTime() {
        val json = """
            {"events":[
              {"title":"One","startAt":"2026-11-01T01:15:00-04:00","endAt":"2026-11-01T01:45:00-04:00"},
              {"title":"One","startAt":"2026-11-01T05:15:00Z","endAt":"2026-11-01T05:45:00Z"},
              {"title":"Ambiguous","startAt":"2026-11-01T01:15","duration":30}
            ]}
        """.trimIndent()
        val entries = ScheduleImportParser.parse("events.json", json.toByteArray(), ZoneId.of("America/New_York"))
        val rows = markImportDuplicates(entries.map { ImportRow(it) })
        assertEquals(listOf(ImportStatus.READY, ImportStatus.DUPLICATE, ImportStatus.INVALID), rows.map { it.status })
        val existing = setOf(entries[0].request!!.importKey())
        assertEquals(ImportStatus.DUPLICATE, markImportDuplicates(rows, existing).first().status)
    }
}
