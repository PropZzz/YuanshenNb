package app.shixu.feature.assistant

import app.shixu.core.data.undoCreatedAssistantSchedule
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import java.time.OffsetDateTime
import java.util.UUID

class AssistantScheduleUndoTest {
    private val now = OffsetDateTime.parse("2026-12-06T09:10:11.123456789Z")
    private val id = UUID.randomUUID()
    private val owner = UUID.randomUUID()
    @Test fun `already canceled owned item positively reconciles without any delete`() = runTest {
        var deletes = 0
        val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), now.toString(), { true },
            { _, _ -> ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", listOf(item(owner).copy(status = ScheduleStatus.cancelled, updatedAt = now.plusMinutes(1))))) },
            { _, version -> deletes++; assertEquals(now, version); ApiResult.HttpError(409, null, "changed") },
            { ApiResult.Success(Unit) })
        assertTrue(result is ApiResult.Success); assertEquals(0, deletes)
    }
    @Test fun `changed active item cannot replace retained expected version on conflict`() = runTest {
        var deletes = 0
        val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), now.toString(), { true },
            { _, _ -> ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", listOf(item(owner).copy(updatedAt = now.plusMinutes(1))))) },
            { _, version -> deletes++; assertEquals(now, version); ApiResult.HttpError(409, null, "changed") },
            { error("must not refresh as success") })
        assertEquals(409, (result as ApiResult.HttpError).httpCode); assertEquals(1, deletes)
    }

    @Test fun `undo deletion retains exact version and actual 404 means already absent`() = runTest {
        var deleted = false; var refreshed = false
        val result = undoCreatedAssistantSchedule(id, owner, null, null, now.toString(), { true },
            { _, _ -> error("must use retained exact version") },
            { resource, version -> assertEquals(id, resource); assertEquals(now, version); deleted = true; ApiResult.HttpError(404, null, "absent") },
            { refreshed = true; ApiResult.Success(Unit) })
        assertTrue(deleted); assertTrue(refreshed); assertTrue(result is ApiResult.Success)
    }
    @Test fun `legacy range miss and wrong owner cannot become delete success`() = runTest {
        for (items in listOf(emptyList(), listOf(item(UUID.randomUUID())))) {
            val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), null, { true },
                { _, _ -> ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", items)) },
                { _, _ -> error("must not delete without owned current version") }, { error("must not refresh as success") })
            assertEquals(409, (result as ApiResult.HttpError).httpCode)
        }
    }
    @Test fun `missing creation version cannot authorize undo of a later edited schedule`() = runTest {
        var deletes = 0
        val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), null, { true },
            { _, _ -> ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", listOf(item(owner).copy(title = "later edit", updatedAt = now.plusMinutes(1))))) },
            { _, _ -> deletes++; ApiResult.Success(Unit) },
            { ApiResult.Success(Unit) })
        assertTrue(result is ApiResult.HttpError)
        assertEquals(409, (result as ApiResult.HttpError).httpCode)
        assertEquals(0, deletes)
    }
    @Test fun `cancelled owned item still reconciles when creation version is missing`() = runTest {
        var refreshed = false
        val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), null, { true },
            { _, _ -> ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", listOf(item(owner).copy(status = ScheduleStatus.cancelled)))) },
            { _, _ -> error("must not delete an already cancelled item") },
            { refreshed = true; ApiResult.Success(Unit) })
        assertTrue(result is ApiResult.Success); assertTrue(refreshed)
    }
    @Test fun `epoch change during version fetch stops delete`() = runTest {
        var current = true
        val result = undoCreatedAssistantSchedule(id, owner, now, now.plusHours(1), null, { current },
            { _, _ -> current = false; ApiResult.Success(ScheduleItemListResponse(now.toLocalDate(), "baseline", listOf(item(owner)))) },
            { _, _ -> error("old account must not delete") }, { error("old account must not refresh") })
        assertEquals(401, (result as ApiResult.HttpError).httpCode)
    }
    private fun item(user: UUID) = ScheduleItemDTO(ScheduleCategory.routine, CognitiveLoad.low, now, 60, now.plusHours(1), Flexibility.flexible,
        id, "", 10, now, ScheduleStatus.planned, "new", now, user)
}
