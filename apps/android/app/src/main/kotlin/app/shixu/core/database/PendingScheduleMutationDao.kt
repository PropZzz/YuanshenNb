package app.shixu.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface PendingScheduleMutationDao {
    @Query("SELECT COUNT(*) FROM pending_schedule_mutations WHERE userId = :userId AND status = 'PENDING'")
    fun observePendingCount(userId: String): Flow<Int>

    @Query("SELECT * FROM pending_schedule_mutations WHERE userId = :userId AND status IN ('FAILED_CONFLICT', 'FAILED_PERMANENT') ORDER BY createdAtEpochMs ASC, id ASC")
    fun observeConflicts(userId: String): Flow<List<PendingScheduleMutationEntity>>

    @Query("SELECT * FROM pending_schedule_mutations WHERE userId = :userId AND status = 'PENDING' ORDER BY createdAtEpochMs ASC, id ASC")
    suspend fun getPendingForUser(userId: String): List<PendingScheduleMutationEntity>

    @Query("SELECT * FROM pending_schedule_mutations WHERE userId = :userId AND localItemId = :localItemId AND status = 'PENDING' ORDER BY createdAtEpochMs ASC, id ASC")
    suspend fun getPendingForItem(userId: String, localItemId: String): List<PendingScheduleMutationEntity>

    @Query("SELECT * FROM pending_schedule_mutations WHERE userId = :userId AND localItemId = :localItemId ORDER BY createdAtEpochMs ASC, id ASC")
    suspend fun getAllForItem(userId: String, localItemId: String): List<PendingScheduleMutationEntity>

    @Query("SELECT * FROM pending_schedule_mutations WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): PendingScheduleMutationEntity?

    @Query("SELECT COUNT(*) FROM pending_schedule_mutations WHERE status = 'PENDING'")
    suspend fun countAllPending(): Int

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: PendingScheduleMutationEntity): Long

    @Update
    suspend fun update(entity: PendingScheduleMutationEntity)

    @Query("DELETE FROM pending_schedule_mutations WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM pending_schedule_mutations WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<Long>)

    @Query(
        "UPDATE pending_schedule_mutations " +
            "SET localItemId = :newLocalItemId, " +
            "expectedUpdatedAtIso = CASE WHEN opType != 'CREATE' THEN COALESCE(expectedUpdatedAtIso, :expectedUpdatedAtIso) ELSE expectedUpdatedAtIso END " +
            "WHERE userId = :userId AND localItemId = :oldLocalItemId",
    )
    suspend fun rewriteLocalItemId(
        userId: String,
        oldLocalItemId: String,
        newLocalItemId: String,
        expectedUpdatedAtIso: String?,
    )

    @Query("DELETE FROM pending_schedule_mutations WHERE userId = :userId")
    suspend fun clearForUser(userId: String)

    @Query("DELETE FROM pending_schedule_mutations")
    suspend fun clearAll()
}
