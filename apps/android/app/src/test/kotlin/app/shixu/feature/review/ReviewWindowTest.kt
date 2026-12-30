package app.shixu.feature.review

import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.ReviewSummaryResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ReviewWindowTest {
    @Test
    fun weekIsMondayToSundayAcrossYears() {
        val window = ReviewWindow.week(LocalDate.of(2027, 1, 1))
        assertEquals(LocalDate.of(2026, 12, 28), window.from)
        assertEquals(LocalDate.of(2027, 1, 3), window.to)
        assertEquals(7L, window.dayCount)
    }

    @Test
    fun monthAndCustomRangesCountBothEndpoints() {
        val leapMonth = ReviewWindow.month(LocalDate.of(2028, 2, 9))
        assertEquals(LocalDate.of(2028, 2, 29), leapMonth.to)
        assertEquals(29L, leapMonth.dayCount)

        val first = LocalDate.of(2026, 12, 1)
        assertTrue(ReviewWindow(first, first).isValid)
        assertTrue(ReviewWindow(first, first.plusDays(61)).isValid)
        assertFalse(ReviewWindow(first, first.plusDays(62)).isValid)
        assertFalse(ReviewWindow(first, first.minusDays(1)).isValid)
    }

    @Test
    fun generatedResponsePreservesNullsForAnEmptyCycle() {
        val payload = """
            {
              "from":"2026-12-01","to":"2026-12-07","timezone":"Asia/Shanghai",
              "schedule":{"totalItems":0,"completedItems":0,"pendingItems":0,"cancelledItems":0,
                          "completionRate":null,"totalPlannedMinutes":0,"completedPlannedMinutes":0,"byCategory":[]},
              "energy":{"daily":[],"recordedDays":0,"averageScore":null,"peakDay":null,"lowestDay":null},
              "focus":{"accuracyRatio":null,"daily":[],"minutesByGoalId":{},"sessionCount":0,"streakDays":0,"totalFocusMinutes":0},
              "rescue":{"totalCount":0,"appliedCount":0,"revertedCount":0,
                        "byReason":{"urgent_task":0,"team_meeting_overload":0,"wearable_fatigue":0},
                        "byStrategy":{"protect_deadline":0,"protect_recovery":0,"minimize_changes":0}},
              "wearable":{"latestWearableSyncAt":null,"latestWearableRecordedAt":null,"latestReplaySeedAt":null,
                          "primaryWearableSource":"none","periodSampleCounts":{"health_connect":0,"ble_gatt":0,"replay_demo":0}}
            }
        """.trimIndent()
        val result = ShixuJson.json.decodeFromString<ReviewSummaryResponse>(payload)
        assertEquals(LocalDate.of(2026, 12, 1), result.from)
        val window = ReviewWindow(result.from, result.to)
        assertTrue(window.matches(result, "Asia/Shanghai"))
        assertFalse(window.matches(result, "UTC"))
        assertFalse(window.matches(result.copy(to = result.to.plusDays(1)), "Asia/Shanghai"))
        assertNull(result.schedule.completionRate)
        assertNull(result.energy.peakDay)
        assertNull(result.energy.lowestDay)
        assertNull(result.wearable.latestWearableSyncAt)
        assertEquals(0L, result.wearable.periodSampleCounts.replayDemo)
        assertNull(result.focus.accuracyRatio)
        assertTrue(result.focus.daily.isEmpty())
        assertEquals(0.0, result.focus.totalFocusMinutes, 0.0)
    }
}
