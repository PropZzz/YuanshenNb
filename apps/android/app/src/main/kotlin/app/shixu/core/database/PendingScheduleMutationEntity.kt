package app.shixu.core.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "pending_schedule_mutations",
    indices = [
        Index(value = ["userId"]),
        Index(value = ["localItemId"]),
        Index(value = ["status"]),
    ],
)
data class PendingScheduleMutationEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,
    val userId: String,
    val localItemId: String,
    val opType: String,
    val idempotencyKey: String? = null,
    val expectedUpdatedAtIso: String? = null,
    val payloadJson: String? = null,
    val createdAtEpochMs: Long,
    val retryCount: Int = 0,
    val status: String = STATUS_PENDING,
    val lastError: String? = null,
) {
    companion object {
        const val OP_CREATE = "CREATE"
        const val OP_UPDATE = "UPDATE"
        const val OP_DELETE = "DELETE"

        const val STATUS_PENDING = "PENDING"
        const val STATUS_FAILED_CONFLICT = "FAILED_CONFLICT"
        const val STATUS_FAILED_PERMANENT = "FAILED_PERMANENT"
    }
}
