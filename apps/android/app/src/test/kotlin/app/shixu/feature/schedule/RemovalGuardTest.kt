package app.shixu.feature.schedule

import app.shixu.core.network.generated.models.*
import java.time.OffsetDateTime
import java.util.UUID
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemovalGuardTest {
    private val at = OffsetDateTime.parse("2026-12-11T10:00:00+08:00")
    private val original = ScheduleItemDTO(
        category = ScheduleCategory.deep_work, cognitiveLoad = CognitiveLoad.high,
        createdAt = at, durationMinutes = 90, endAt = at.plusMinutes(90),
        flexibility = Flexibility.flexible, id = UUID.randomUUID(), notes = "",
        reminderMinutes = 5, startAt = at, status = ScheduleStatus.completed,
        title = "项目评审", updatedAt = at, userId = UUID.randomUUID(),
    )
    private val removed = original.copy(status = ScheduleStatus.cancelled, updatedAt = at.plusMinutes(1))

    @Test fun preservesOriginalIdentity() {
        assertTrue(canRestoreRemoval(original.copy(updatedAt = removed.updatedAt), removed))
        assertFalse(canRestoreRemoval(original, removed))
        assertFalse(canRestoreRemoval(original, removed.copy(updatedAt = at.plusNanos(1))))
        assertFalse(canRestoreRemoval(original, removed.copy(userId = UUID.randomUUID())))
        assertFalse(canRestoreRemoval(original, removed.copy(id = UUID.randomUUID())))
        assertFalse(canRestoreRemoval(original, removed.copy(meetingProposalId = UUID.randomUUID())))
    }

    @Test fun rejectsStaleOrAlreadyRestoredItems() {
        assertFalse(canRestoreRemoval(original, original))
        assertFalse(canRestoreRemoval(original, removed.copy(startAt = at.plusMinutes(10))))
        assertFalse(canRestoreRemoval(original, removed.copy(updatedAt = at.minusMinutes(1))))
    }
}
