package app.shixu.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 个人日程本地缓存实体，支持离线浏览、离线增删改暂存与冲突标记。
 */
@Entity(tableName = "cached_schedule_items")
data class CachedScheduleItemEntity(
    @PrimaryKey
    val id: String,
    val userId: String,
    val workspaceId: String?,
    val meetingProposalId: String?,
    val title: String,
    val notes: String,
    val category: String,
    val cognitiveLoad: String,
    val flexibility: String,
    val status: String,
    val startAtIso: String,
    val endAtIso: String,
    val durationMinutes: Long,
    val deadlineAtIso: String?,
    val reminderMinutes: Long,
    val createdAtIso: String,
    val updatedAtIso: String,
    val cachedAtEpochMs: Long,
    val presentationJson: String? = null,
    val syncState: String = SYNC_STATE_SYNCED,
) {
    companion object {
        const val SYNC_STATE_SYNCED = "SYNCED"
        const val SYNC_STATE_PENDING_CREATE = "PENDING_CREATE"
        const val SYNC_STATE_PENDING_UPDATE = "PENDING_UPDATE"
        const val SYNC_STATE_PENDING_DELETE = "PENDING_DELETE"
        const val SYNC_STATE_CONFLICT = "CONFLICT"
    }
}
