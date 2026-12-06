package app.shixu.feature.assistant

import app.shixu.feature.capture.CaptureOverlayBridge
import app.shixu.feature.capture.HoldRecordingState
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class AssistantExperienceTest {
    @Test fun `calendar navigation token is single use and bound to account epoch`() {
        val bridge = AssistantCalendarBridge()
        val day = LocalDate.of(2026, 12, 8)
        val token = bridge.request("a:1", day)
        assertNull(bridge.consume(token, "a:2"))
        assertNull(bridge.consume(token, "a:1"))
        val valid = bridge.request("a:2", day)
        assertEquals(day, bridge.consume(valid, "a:2"))
        assertNull(bridge.consume(valid, "a:2"))
    }
    @Test fun `session relative timestamps use account timezone`() {
        val now = Instant.parse("2026-12-06T16:01:00Z")
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals("刚刚", assistantRelativeTime(OffsetDateTime.parse("2026-12-06T16:00:30Z"), zone, now))
        assertEquals("今天 00:00", assistantRelativeTime(OffsetDateTime.parse("2026-12-06T16:00:00Z"), zone, now))
        assertEquals("昨天", assistantRelativeTime(OffsetDateTime.parse("2026-12-06T15:00:00Z"), zone, now))
    }
    @Test fun `hold recording release reaches consumed request and clear cancels outstanding recording`() {
        val bridge = CaptureOverlayBridge()
        val token = bridge.request("record_hold", "a:1") { }
        val request = bridge.consume(token)!!
        assertEquals(HoldRecordingState.HOLDING, request.holdState!!.value)
        bridge.releaseHold(token, false)
        assertEquals(HoldRecordingState.RELEASED, request.holdState!!.value)
        val cancelled = bridge.request("record_hold", "a:1") { }
        val pending = bridge.consume(cancelled)!!
        bridge.clear()
        assertEquals(HoldRecordingState.CANCELLED, pending.holdState!!.value)
    }
}
