package app.shixu.core.data

import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.util.UUID

const val UNDO_WINDOW_MS = 30 * 60 * 1000L

/** For a synced cancellation updatedAt is the exact server receipt, status is the prior state. */
@Serializable
data class ScheduleRemoval(val item: ScheduleItemDTO, val savedAt: Long, val pendingId: Long? = null) {
    fun validFor(owner: UUID, now: Long): Boolean =
        item.userId == owner && item.meetingProposalId == null && item.status != ScheduleStatus.cancelled &&
            savedAt >= 0 && savedAt <= now && (pendingId != null || now - savedAt < UNDO_WINDOW_MS)
}

internal fun readRemovals(raw: String?, owner: UUID, now: Long): List<ScheduleRemoval> =
    runCatching { ShixuJson.json.decodeFromString<List<ScheduleRemoval>>(raw ?: "[]") }
        .getOrDefault(emptyList()).filter { it.pendingId == null && it.validFor(owner, now) }
        .distinctBy { it.item.id }.take(5)

internal fun encodeRemovals(rows: List<ScheduleRemoval>): String? =
    if (rows.isEmpty()) null else ShixuJson.json.encodeToString(rows.take(5))
