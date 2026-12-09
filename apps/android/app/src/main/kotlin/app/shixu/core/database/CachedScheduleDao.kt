package app.shixu.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

@Dao
interface CachedScheduleDao {
    @Query("SELECT * FROM cached_schedule_items WHERE status != 'cancelled' AND syncState != 'PENDING_DELETE' ORDER BY startAtIso ASC")
    fun observeActiveItems(): Flow<List<CachedScheduleItemEntity>>

    @Query("SELECT * FROM cached_schedule_items WHERE userId = :userId AND status != 'cancelled' AND syncState != 'PENDING_DELETE' ORDER BY startAtIso ASC")
    fun observeActiveItemsForUser(userId: String): Flow<List<CachedScheduleItemEntity>>

    @Query("SELECT * FROM cached_schedule_items WHERE status != 'cancelled' AND syncState != 'PENDING_DELETE' ORDER BY startAtIso ASC")
    suspend fun getActiveItems(): List<CachedScheduleItemEntity>

    @Query("SELECT * FROM cached_schedule_items WHERE userId = :userId ORDER BY startAtIso ASC")
    suspend fun getAllForUser(userId: String): List<CachedScheduleItemEntity>

    @Query("SELECT * FROM cached_schedule_items WHERE id = :id LIMIT 1")
    suspend fun getById(id: String): CachedScheduleItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: CachedScheduleItemEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CachedScheduleItemEntity>)

    @Query("DELETE FROM cached_schedule_items WHERE id IN (:ids)")
    suspend fun deleteByIds(ids: List<String>)

    @Query("DELETE FROM cached_schedule_items WHERE userId = :userId")
    suspend fun clearForUser(userId: String)

    @Query("DELETE FROM cached_schedule_items")
    suspend fun clearAll()

    @Transaction
    suspend fun replaceAll(items: List<CachedScheduleItemEntity>) {
        clearAll()
        if (items.isNotEmpty()) {
            upsertAll(items)
        }
    }

    @Transaction
    suspend fun mergeFetchedRange(
        userId: String,
        rangeFrom: Instant,
        rangeTo: Instant,
        serverEntities: List<CachedScheduleItemEntity>,
    ) {
        val existing = getAllForUser(userId)
        val protectedIds = existing
            .filter { it.syncState != CachedScheduleItemEntity.SYNC_STATE_SYNCED }
            .mapTo(HashSet()) { it.id }

        val serverIds = serverEntities.mapTo(HashSet()) { it.id }

        val idsToDelete = existing
            .filter { row ->
                row.syncState == CachedScheduleItemEntity.SYNC_STATE_SYNCED &&
                    row.id !in serverIds &&
                    row.overlapsRange(rangeFrom, rangeTo)
            }
            .map { it.id }

        val entitiesToUpsert = serverEntities.filter { it.id !in protectedIds }

        if (idsToDelete.isNotEmpty()) {
            deleteByIds(idsToDelete)
        }
        if (entitiesToUpsert.isNotEmpty()) {
            upsertAll(entitiesToUpsert)
        }
    }
}

private fun CachedScheduleItemEntity.overlapsRange(rangeFrom: Instant, rangeTo: Instant): Boolean {
    val start = runCatching { OffsetDateTime.parse(startAtIso, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant() }.getOrNull()
        ?: return false
    val end = runCatching { OffsetDateTime.parse(endAtIso, DateTimeFormatter.ISO_OFFSET_DATE_TIME).toInstant() }.getOrNull()
        ?: return false
    return start.isBefore(rangeTo) && (end.isAfter(rangeFrom) || (start == end && !start.isBefore(rangeFrom)))
}
