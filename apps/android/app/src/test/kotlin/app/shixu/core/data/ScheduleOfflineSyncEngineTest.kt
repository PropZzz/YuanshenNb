package app.shixu.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.shixu.core.database.CachedScheduleDao
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.database.PendingScheduleMutationDao
import app.shixu.core.database.PendingScheduleMutationEntity
import app.shixu.core.database.toEntity
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.InMemoryTokenStore
import app.shixu.core.network.SessionEventBus
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.apis.AuthApi
import app.shixu.core.network.generated.apis.ScheduleApi
import app.shixu.core.network.generated.apis.SystemApi
import app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse
import app.shixu.core.network.generated.models.AICaptureParseRequest
import app.shixu.core.network.generated.models.AICaptureParseResponse
import app.shixu.core.network.generated.models.AuthTokensResponse
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.RescueApplyRequest
import app.shixu.core.network.generated.models.RescueApplyResponse
import app.shixu.core.network.generated.models.RescueHistoryResponse
import app.shixu.core.network.generated.models.RescueOptionsRequest
import app.shixu.core.network.generated.models.RescueOptionsResponse
import app.shixu.core.network.generated.models.RescueUndoRequest
import app.shixu.core.network.generated.models.RescueUndoResponse
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleItemListResponse
import app.shixu.core.network.generated.models.ScheduleMutationResponse
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import app.shixu.core.network.generated.models.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.io.IOException
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

class ScheduleOfflineSyncEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val userId: UUID = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val user = UserProfile(
        createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
        displayName = "Tester",
        email = "tester@shixu.app",
        id = userId,
        themeMode = ThemeMode.system,
        timezone = "Asia/Shanghai",
        updatedAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
    )

    @Before
    fun setup() {
        ShixuJson.install()
    }

    @Test
    fun offlineCreateShowsImmediatelyAndFlushesWithStableIdempotencyKeyToServerUuid() = runTest {
        val h = createHarness(initialOnline = false, name = "offline_create")
        try {
            val writeResult = h.repo.createItemOfflineFirst(createReq("离线任务"))
            assertTrue(writeResult is ScheduleWriteResult.QueuedOffline)
            val localItem = (writeResult as ScheduleWriteResult.QueuedOffline).localItem!!

            val recordsBefore = h.repo.observeCachedRecordsForUser(userId).first()
            assertEquals(1, recordsBefore.size)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE, recordsBefore[0].syncState)
            assertEquals(1, h.repo.observePendingMutationCount(userId).first())
            assertEquals(1, h.syncScheduledCount)

            val serverId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa")
            h.connectivity.setOnline(true)
            h.api.onCreate = { req, key ->
                assertEquals("offline-create-${localItem.id}", key)
                Response.success(mutationResponse(sampleDto(id = serverId, title = req.title)))
            }

            val flushResult = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 1, conflictCount = 0), flushResult)

            val recordsAfter = h.repo.observeCachedRecordsForUser(userId).first()
            assertEquals(1, recordsAfter.size)
            assertEquals(serverId, recordsAfter[0].item.id)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_SYNCED, recordsAfter[0].syncState)
            assertEquals(0, h.repo.observePendingMutationCount(userId).first())
            assertNull(h.cachedDao.getById(localItem.id.toString()))
        } finally {
            h.close()
        }
    }

    @Test
    fun coalescesCreatePlusUpdateAndCreatePlusDelete() = runTest {
        val h = createHarness(initialOnline = false, name = "coalesce_create")
        try {
            // 1. CREATE + UPDATE -> single CREATE mutation with merged fields
            val created = (h.repo.createItemOfflineFirst(createReq("初版标题")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.updateItemOfflineFirst(created, UpdateScheduleItemRequest(title = "修改后标题", notes = "补充备注"))

            val pendingAfterUpdate = h.mutationDao.getPendingForUser(userId.toString())
            assertEquals(1, pendingAfterUpdate.size)
            assertEquals(PendingScheduleMutationEntity.OP_CREATE, pendingAfterUpdate[0].opType)

            var createCalls = 0
            h.connectivity.setOnline(true)
            h.api.onCreate = { req, _ ->
                createCalls++
                assertEquals("修改后标题", req.title)
                assertEquals("补充备注", req.notes)
                Response.success(mutationResponse(sampleDto(title = req.title, notes = req.notes.orEmpty())))
            }
            h.repo.flushPendingMutations()
            assertEquals(1, createCalls)

            // 2. CREATE + DELETE -> cancels out, zero network calls
            h.connectivity.setOnline(false)
            val tempItem = (h.repo.createItemOfflineFirst(createReq("临时创建")) as ScheduleWriteResult.QueuedOffline).localItem!!
            val deleteRes = h.repo.deleteItemOfflineFirst(tempItem)
            assertTrue(deleteRes is ScheduleWriteResult.QueuedOffline)
            assertEquals(0, h.mutationDao.getPendingForUser(userId.toString()).size)
            assertNull(h.cachedDao.getById(tempItem.id.toString()))

            h.connectivity.setOnline(true)
            createCalls = 0
            var deleteCalls = 0
            h.api.onDelete = { _, _ -> deleteCalls++; Response.success(Unit) }
            val flushRes = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Empty, flushRes)
            assertEquals(0, createCalls)
            assertEquals(0, deleteCalls)
        } finally {
            h.close()
        }
    }

    @Test
    fun coalescesUpdatePlusUpdateAndUpdatePlusDeletePreservingExpectedVersion() = runTest {
        val h = createHarness(initialOnline = false, name = "coalesce_update")
        try {
            val itemId1 = UUID.fromString("bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb")
            val v1 = OffsetDateTime.parse("2026-12-09T01:00:00Z")
            val existing1 = sampleDto(id = itemId1, title = "原标题", notes = "原备注", updatedAt = v1)
            h.cachedDao.upsert(existing1.toEntity())

            // UPDATE + UPDATE
            val afterFirst = (h.repo.updateItemOfflineFirst(existing1, UpdateScheduleItemRequest(title = "新标题")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.updateItemOfflineFirst(afterFirst, UpdateScheduleItemRequest(notes = "新备注"))

            val pending1 = h.mutationDao.getPendingForItem(userId.toString(), itemId1.toString())
            assertEquals(1, pending1.size)
            assertEquals(PendingScheduleMutationEntity.OP_UPDATE, pending1[0].opType)
            assertEquals("2026-12-09T01:00:00Z", pending1[0].expectedUpdatedAtIso)

            // UPDATE + DELETE on item 2
            val itemId2 = UUID.fromString("cccccccc-cccc-cccc-cccc-cccccccccccc")
            val v2 = OffsetDateTime.parse("2026-12-09T02:00:00Z")
            val existing2 = sampleDto(id = itemId2, title = "待删日程", updatedAt = v2)
            h.cachedDao.upsert(existing2.toEntity())

            val afterUpdate2 = (h.repo.updateItemOfflineFirst(existing2, UpdateScheduleItemRequest(title = "改过再删")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.deleteItemOfflineFirst(afterUpdate2)

            val pending2 = h.mutationDao.getPendingForItem(userId.toString(), itemId2.toString())
            assertEquals(1, pending2.size)
            assertEquals(PendingScheduleMutationEntity.OP_DELETE, pending2[0].opType)
            assertEquals("2026-12-09T02:00:00Z", pending2[0].expectedUpdatedAtIso)
            // Hidden from active items while pending delete
            assertTrue(h.repo.observeCachedItems().first().none { it.id == itemId2 })

            h.connectivity.setOnline(true)
            h.api.onUpdate = onUpdate@{ id, req, expected ->
                if (id == itemId2) {
                    assertEquals(ScheduleStatus.cancelled, req.status)
                    assertEquals("2026-12-09T02:00:00Z", expected)
                    return@onUpdate Response.success(mutationResponse(existing2.copy(
                        status = ScheduleStatus.cancelled, updatedAt = v2.plusMinutes(2))))
                }
                assertEquals(itemId1, id)
                assertEquals("新标题", req.title)
                assertEquals("新备注", req.notes)
                assertEquals("2026-12-09T01:00:00Z", expected)
                Response.success(mutationResponse(existing1.copy(title = "新标题", notes = "新备注")))
            }


            val flushRes = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 2, conflictCount = 0), flushRes)
            assertNull(h.cachedDao.getById(itemId2.toString()))
        } finally {
            h.close()
        }
    }

    @Test
    fun createFollowedByStatusUpdateRewritesFollowUpLocalIdToServerUuid() = runTest {
        val h = createHarness(initialOnline = false, name = "create_then_status")
        try {
            val local = (h.repo.createItemOfflineFirst(createReq("专注任务")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.updateItemOfflineFirst(local, UpdateScheduleItemRequest(status = ScheduleStatus.completed))

            val pending = h.mutationDao.getPendingForUser(userId.toString())
            assertEquals(2, pending.size)
            assertEquals(PendingScheduleMutationEntity.OP_CREATE, pending[0].opType)
            assertEquals(PendingScheduleMutationEntity.OP_UPDATE, pending[1].opType)

            val serverId = UUID.fromString("dddddddd-dddd-dddd-dddd-dddddddddddd")
            val serverCreatedUpdatedAt = OffsetDateTime.parse("2026-12-09T05:00:00Z")
            h.connectivity.setOnline(true)
            h.api.onCreate = { req, _ ->
                Response.success(mutationResponse(sampleDto(id = serverId, title = req.title, updatedAt = serverCreatedUpdatedAt)))
            }
            var capturedUpdateId: UUID? = null
            var capturedExpected: String? = null
            var capturedStatus: ScheduleStatus? = null
            h.api.onUpdate = { id, req, expected ->
                capturedUpdateId = id
                capturedExpected = expected
                capturedStatus = req.status
                Response.success(mutationResponse(sampleDto(id = serverId, title = "专注任务", status = ScheduleStatus.completed)))
            }

            val res = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 2, conflictCount = 0), res)
            assertEquals(serverId, capturedUpdateId)
            assertEquals("2026-12-09T05:00:00Z", capturedExpected)
            assertEquals(ScheduleStatus.completed, capturedStatus)
            assertNotEquals(local.id, serverId)
        } finally {
            h.close()
        }
    }

    @Test
    fun mergeFetchedRangePreservesOutsideWeeksAndLocalPendingOrConflictItems() = runTest {
        val h = createHarness(initialOnline = true, name = "range_merge")
        try {
            val outsideWeekId = UUID.fromString("10000000-0000-0000-0000-000000000001")
            val staleInRangeId = UUID.fromString("10000000-0000-0000-0000-000000000002")
            val pendingUpdateInRangeId = UUID.fromString("10000000-0000-0000-0000-000000000003")
            val conflictInRangeId = UUID.fromString("10000000-0000-0000-0000-000000000004")
            val freshServerId = UUID.fromString("10000000-0000-0000-0000-000000000005")

            h.cachedDao.upsertAll(
                listOf(
                    sampleDto(
                        id = outsideWeekId,
                        title = "上周日程",
                        startAt = OffsetDateTime.parse("2026-12-01T09:00:00+08:00"),
                        endAt = OffsetDateTime.parse("2026-12-01T10:00:00+08:00"),
                    ).toEntity(syncState = CachedScheduleItemEntity.SYNC_STATE_SYNCED),
                    sampleDto(
                        id = staleInRangeId,
                        title = "云端已删",
                        startAt = OffsetDateTime.parse("2026-12-09T09:00:00+08:00"),
                        endAt = OffsetDateTime.parse("2026-12-09T10:00:00+08:00"),
                    ).toEntity(syncState = CachedScheduleItemEntity.SYNC_STATE_SYNCED),
                    sampleDto(
                        id = pendingUpdateInRangeId,
                        title = "本地待上传修改",
                        startAt = OffsetDateTime.parse("2026-12-09T11:00:00+08:00"),
                        endAt = OffsetDateTime.parse("2026-12-09T12:00:00+08:00"),
                    ).toEntity(syncState = CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE),
                    sampleDto(
                        id = conflictInRangeId,
                        title = "本地冲突版本",
                        startAt = OffsetDateTime.parse("2026-12-09T13:00:00+08:00"),
                        endAt = OffsetDateTime.parse("2026-12-09T14:00:00+08:00"),
                    ).toEntity(syncState = CachedScheduleItemEntity.SYNC_STATE_CONFLICT),
                ),
            )

            val from = OffsetDateTime.parse("2026-12-08T00:00:00+08:00")
            val to = OffsetDateTime.parse("2026-12-15T00:00:00+08:00")
            h.api.onList = { _, _, _ ->
                Response.success(
                    ScheduleItemListResponse(
                        baselineLocalDay = LocalDate.of(2026, 12, 9),
                        baselineVersion = "v2",
                        items = listOf(
                            sampleDto(
                                id = pendingUpdateInRangeId,
                                title = "云端旧标题不应覆盖",
                                startAt = OffsetDateTime.parse("2026-12-09T11:00:00+08:00"),
                                endAt = OffsetDateTime.parse("2026-12-09T12:00:00+08:00"),
                            ),
                            sampleDto(
                                id = conflictInRangeId,
                                title = "云端版本不应覆盖冲突",
                                startAt = OffsetDateTime.parse("2026-12-09T13:00:00+08:00"),
                                endAt = OffsetDateTime.parse("2026-12-09T14:00:00+08:00"),
                            ),
                            sampleDto(
                                id = freshServerId,
                                title = "云端新增日程",
                                startAt = OffsetDateTime.parse("2026-12-09T15:00:00+08:00"),
                                endAt = OffsetDateTime.parse("2026-12-09T16:00:00+08:00"),
                            ),
                        ),
                    ),
                )
            }

            h.repo.listCalendarItems(from, to)

            val all = h.cachedDao.getAllForUser(userId.toString()).associateBy { UUID.fromString(it.id) }
            assertEquals("上周日程", all[outsideWeekId]?.title)
            assertNull(all[staleInRangeId])
            assertEquals("本地待上传修改", all[pendingUpdateInRangeId]?.title)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE, all[pendingUpdateInRangeId]?.syncState)
            assertEquals("本地冲突版本", all[conflictInRangeId]?.title)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_CONFLICT, all[conflictInRangeId]?.syncState)
            assertEquals("云端新增日程", all[freshServerId]?.title)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_SYNCED, all[freshServerId]?.syncState)
        } finally {
            h.close()
        }
    }

    @Test
    fun conflictDoesNotBlockSubsequentQueueItemsAndSupportsRetryOrDiscard() = runTest {
        val h = createHarness(initialOnline = false, name = "conflict_isolation")
        try {
            val conflictLocal = (h.repo.createItemOfflineFirst(createReq("重叠冲突项")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.createItemOfflineFirst(createReq("正常后续项"))

            h.connectivity.setOnline(true)
            h.api.onCreate = { req, _ ->
                if (req.title == "重叠冲突项" && req.allowOverlap != true) {
                    Response.error(
                        409,
                        """{"type":"https://shixu.app/errors/CONFLICT_SCHEDULE_OVERLAP","title":"Conflict","status":409,"detail":"时段重叠","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                            .toResponseBody("application/problem+json".toMediaType()),
                    )
                } else {
                    Response.success(mutationResponse(sampleDto(title = req.title)))
                }
            }

            val flushRes = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 1, conflictCount = 1), flushRes)

            val conflicts = h.repo.observeConflictMutations(userId).first()
            assertEquals(1, conflicts.size)
            assertEquals("时段重叠", conflicts[0].lastError)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_CONFLICT, h.cachedDao.getById(conflictLocal.id.toString())?.syncState)

            // Retry with forceAllowOverlap = true succeeds
            val retryRes = h.repo.retryConflictMutation(conflicts[0].id, forceAllowOverlap = true)
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 1, conflictCount = 0), retryRes)
            assertTrue(h.repo.observeConflictMutations(userId).first().isEmpty())

            // Test DELETE 409 conflict restores visibility as CONFLICT, and discard restores SYNCED
            h.connectivity.setOnline(false)
            val existing = sampleDto(title = "远端已锁定")
            h.cachedDao.upsert(existing.toEntity())
            h.repo.deleteItemOfflineFirst(existing)
            assertTrue(h.repo.observeCachedItems().first().none { it.id == existing.id })

            h.connectivity.setOnline(true)
            h.api.onUpdate = { _, req, _ ->
                assertEquals(ScheduleStatus.cancelled, req.status)
                Response.error(
                    409,
                    """{"type":"https://shixu.app/errors/CONFLICT","title":"Conflict","status":409,"detail":"版本已变更","code":"CONFLICT"}"""
                        .toResponseBody("application/problem+json".toMediaType()),
                )
            }
            h.repo.flushPendingMutations()
            val delConflicts = h.repo.observeConflictMutations(userId).first()
            assertEquals(1, delConflicts.size)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_CONFLICT, h.cachedDao.getById(existing.id.toString())?.syncState)
            assertTrue(h.repo.observeCachedItems().first().any { it.id == existing.id })

            h.api.onList = { _, _, _ ->
                Response.success(ScheduleItemListResponse(LocalDate.of(2026, 12, 9), "v3", listOf(existing)))
            }
            h.repo.discardConflictMutation(delConflicts[0].id)
            assertTrue(h.repo.observeConflictMutations(userId).first().isEmpty())
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_SYNCED, h.cachedDao.getById(existing.id.toString())?.syncState)
        } finally {
            h.close()
        }
    }

    @Test
    fun lostOnlineCreateResponseKeepsTheOriginalOperationAcrossEdits() = runTest {
        val h = createHarness(initialOnline = true, name = "lost_create_edit")
        try {
            val created = mutableMapOf<String, ScheduleItemDTO>()
            val original = createReq("原日程")
            val sends = mutableListOf<CreateScheduleItemRequest>()
            h.api.onCreate = { request, key ->
                sends.add(request)
                val item = created.getOrPut(requireNotNull(key)) {
                    sampleDto(title = request.title, updatedAt = OffsetDateTime.parse("2026-12-09T01:00:00Z"))
                }
                if (sends.size == 1) throw IOException("response lost after commit")
                Response.success(mutationResponse(item))
            }
            val local = (h.repo.createItemOfflineFirst(original) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.updateItemOfflineFirst(local, UpdateScheduleItemRequest(title = "改后日程"))
            val updates = mutableListOf<UUID>()
            h.api.onUpdate = { id, request, version ->
                updates.add(id)
                assertEquals("2026-12-09T01:00:00Z", version)
                Response.success(mutationResponse(sampleDto(id = id, title = request.title!!)))
            }
            h.repo.flushPendingMutations()
            assertEquals(1, created.size)
            assertEquals(listOf(original, original), sends)
            assertEquals(listOf(created.values.single().id), updates)
            assertEquals("改后日程", h.repo.observeCachedRecordsForUser(userId).first().single().item.title)
        } finally { h.close() }
    }

    @Test
    fun replayWithNewerServerEditKeepsTheOriginalVersionGuard() = runTest {
        val h = createHarness(initialOnline = false, name = "lost_create_remote_edit")
        try {
            val local = (h.repo.createItemOfflineFirst(createReq("原日程")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.connectivity.setOnline(true)
            val server = sampleDto(title = "另一端改名")
            var firstKey: String? = null
            h.api.onCreate = { _, key ->
                firstKey = key
                Response.error(503, "busy".toResponseBody("text/plain".toMediaType()))
            }
            h.repo.flushPendingMutations()
            h.repo.updateItemOfflineFirst(local, UpdateScheduleItemRequest(title = "离线修改"))
            var replayKey: String? = null
            h.api.onCreate = { _, key ->
                replayKey = key
                Response.success(mutationResponse(server))
            }
            var sentVersion: String? = null
            h.api.onUpdate = { _, _, version ->
                sentVersion = version
                Response.error(409, "stale".toResponseBody("text/plain".toMediaType()))
            }
            val result = h.repo.flushPendingMutations()
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 1, conflictCount = 1), result)
            assertTrue(firstKey != null && replayKey == firstKey)
            assertEquals("2026-12-09T01:00:00Z", sentVersion)
            assertEquals(server.id.toString(), h.repo.observeConflictMutations(userId).first().single().localItemId)
        } finally { h.close() }
    }

    @Test
    fun uncertainQueuedCreateCannotBeSilentlyDropped() = runTest {
        val h = createHarness(initialOnline = false, name = "lost_create_delete")
        try {
            val local = (h.repo.createItemOfflineFirst(createReq("待确认")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.connectivity.setOnline(true)
            h.api.onCreate = { _, _ -> throw IOException("response lost after commit") }
            h.repo.flushPendingMutations()
            val before = h.mutationDao.getPendingForUser(userId.toString()).single()
            val result = h.repo.deleteItemOfflineFirst(local)
            assertTrue(result is ScheduleWriteResult.UnexpectedFailure)
            assertEquals(before, h.mutationDao.getPendingForUser(userId.toString()).single())
            assertTrue(h.cachedDao.getById(local.id.toString()) != null)
        } finally { h.close() }
    }

    @Test
    fun retryable5xxOrIoExceptionRetainsQueueAndIncrementsRetryCount() = runTest {
        val h = createHarness(initialOnline = false, name = "retryable_5xx")
        try {
            h.repo.createItemOfflineFirst(createReq("弱网任务"))

            h.connectivity.setOnline(true)
            h.api.onCreate = { _, _ ->
                Response.error(
                    503,
                    """{"type":"https://shixu.app/errors/SERVICE_UNAVAILABLE","title":"Unavailable","status":503,"detail":"busy","code":"SERVICE_UNAVAILABLE"}"""
                        .toResponseBody("application/problem+json".toMediaType()),
                )
            }
            val res503 = h.repo.flushPendingMutations()
            assertTrue(res503 is ScheduleFlushResult.RetryableFailure)
            assertEquals(1, h.mutationDao.getPendingForUser(userId.toString()).single().retryCount)

            h.api.onCreate = { _, _ -> throw IOException("timeout") }
            val resIo = h.repo.flushPendingMutations()
            assertTrue(resIo is ScheduleFlushResult.RetryableFailure)
            assertEquals(2, h.mutationDao.getPendingForUser(userId.toString()).single().retryCount)
        } finally {
            h.close()
        }
    }

    @Test
    fun retryConflictForceAllowOverlapRefreshesCreateIdempotencyKey() = runTest {
        val h = createHarness(initialOnline = false, name = "force_retry_key")
        try {
            val local = (h.repo.createItemOfflineFirst(createReq("重叠日程")) as ScheduleWriteResult.QueuedOffline).localItem!!
            val seenKeys = mutableListOf<String?>()

            h.connectivity.setOnline(true)
            h.api.onCreate = { req, key ->
                seenKeys.add(key)
                if (req.allowOverlap != true) {
                    Response.error(
                        409,
                        """{"type":"https://shixu.app/errors/CONFLICT_SCHEDULE_OVERLAP","title":"Conflict","status":409,"detail":"硬冲突","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                            .toResponseBody("application/problem+json".toMediaType()),
                    )
                } else {
                    Response.success(mutationResponse(sampleDto(title = req.title)))
                }
            }

            h.repo.flushPendingMutations()
            val conflict = h.repo.observeConflictMutations(userId).first().single()
            assertEquals("offline-create-${local.id}", conflict.idempotencyKey)

            val retryRes = h.repo.retryConflictMutation(conflict.id, forceAllowOverlap = true)
            assertEquals(ScheduleFlushResult.Completed(syncedCount = 1, conflictCount = 0), retryRes)
            assertEquals(2, seenKeys.size)
            assertEquals("offline-create-${local.id}", seenKeys[0])
            assertTrue(seenKeys[1]!!.startsWith("offline-create-${local.id}-force-"))
            assertNotEquals(seenKeys[0], seenKeys[1])
        } finally {
            h.close()
        }
    }

    @Test
    fun editingOrDeletingFailedConflictCreateDoesNotSendInvalidRemotePatchOrDelete() = runTest {
        val h = createHarness(initialOnline = false, name = "conflict_create_edit_delete")
        try {
            // 1. Conflicted OP_CREATE -> edit merges into OP_CREATE, refreshes idempotency key, flushes via POST (no PATCH)
            val localA = (h.repo.createItemOfflineFirst(createReq("冲突新建A")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.connectivity.setOnline(true)
            h.api.onCreate = { _, _ ->
                Response.error(
                    409,
                    """{"type":"https://shixu.app/errors/CONFLICT_SCHEDULE_OVERLAP","title":"Conflict","status":409,"detail":"冲突","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                        .toResponseBody("application/problem+json".toMediaType()),
                )
            }
            h.repo.flushPendingMutations()
            val conflictedItemA = h.repo.observeCachedRecordsForUser(userId).first().single { it.item.id == localA.id }.item

            var patchCalls = 0
            var deleteCalls = 0
            h.api.onUpdate = { _, _, _ -> patchCalls++; error("must not PATCH local-only create") }
            h.api.onDelete = { _, _ -> deleteCalls++; error("must not DELETE local-only create") }

            val serverIdA = UUID.fromString("eeeeeeee-eeee-eeee-eeee-eeeeeeeeeeee")
            var postKeyAfterEdit: String? = null
            h.api.onCreate = { req, key ->
                postKeyAfterEdit = key
                Response.success(mutationResponse(sampleDto(id = serverIdA, title = req.title)))
            }

            val editRes = h.repo.updateItemOfflineFirst(conflictedItemA, UpdateScheduleItemRequest(title = "改期后A"))
            assertTrue(editRes is ScheduleWriteResult.Synced)
            assertEquals(0, patchCalls)
            assertTrue(postKeyAfterEdit!!.startsWith("offline-create-${localA.id}-edit-"))
            assertTrue(h.repo.observeConflictMutations(userId).first().isEmpty())
            assertTrue(h.repo.observeCachedRecordsForUser(userId).first().any { it.item.id == serverIdA && it.item.title == "改期后A" })

            // 2. Conflicted OP_CREATE -> delete cancels out locally with zero network DELETE/POST
            h.connectivity.setOnline(false)
            val localB = (h.repo.createItemOfflineFirst(createReq("冲突新建B")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.connectivity.setOnline(true)
            h.api.onCreate = { _, _ ->
                Response.error(
                    409,
                    """{"type":"https://shixu.app/errors/CONFLICT_SCHEDULE_OVERLAP","title":"Conflict","status":409,"detail":"冲突","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                        .toResponseBody("application/problem+json".toMediaType()),
                )
            }
            h.repo.flushPendingMutations()
            val conflictedItemB = h.repo.observeCachedRecordsForUser(userId).first().single { it.item.id == localB.id }.item

            val delRes = h.repo.deleteItemOfflineFirst(conflictedItemB)
            assertTrue(delRes is ScheduleWriteResult.QueuedOffline)
            assertNull((delRes as ScheduleWriteResult.QueuedOffline).localItem)
            assertEquals(0, deleteCalls)
            assertTrue(h.repo.observeConflictMutations(userId).first().isEmpty())
            assertNull(h.cachedDao.getById(localB.id.toString()))
        } finally {
            h.close()
        }
    }

    @Test
    fun editingOrDeletingFailedConflictUpdateClearsOldConflictAndResyncs() = runTest {
        val h = createHarness(initialOnline = false, name = "conflict_update_edit_delete")
        try {
            val serverId = UUID.fromString("ffffffff-ffff-ffff-ffff-ffffffffffff")
            val existing = sampleDto(id = serverId, title = "服务端日程")
            h.cachedDao.upsert(existing.toEntity())

            val queued = (h.repo.updateItemOfflineFirst(existing, UpdateScheduleItemRequest(title = "冲突修改")) as ScheduleWriteResult.QueuedOffline).localItem!!
            h.connectivity.setOnline(true)
            h.api.onUpdate = { _, _, _ ->
                Response.error(
                    409,
                    """{"type":"https://shixu.app/errors/CONFLICT","title":"Conflict","status":409,"detail":"版本冲突","code":"CONFLICT"}"""
                        .toResponseBody("application/problem+json".toMediaType()),
                )
            }
            h.repo.flushPendingMutations()
            assertEquals(1, h.repo.observeConflictMutations(userId).first().size)

            h.api.onUpdate = { id, req, expected ->
                assertEquals(serverId, id)
                assertEquals("重新编辑后", req.title)
                assertNull(expected)
                Response.success(mutationResponse(existing.copy(title = "重新编辑后")))
            }
            val editRes = h.repo.updateItemOfflineFirst(queued, UpdateScheduleItemRequest(title = "重新编辑后"))
            assertTrue(editRes is ScheduleWriteResult.Synced)
            assertTrue(h.repo.observeConflictMutations(userId).first().isEmpty())
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_SYNCED, h.cachedDao.getById(serverId.toString())?.syncState)
        } finally {
            h.close()
        }
    }

    @Test
    fun offlineReminderRefreshUsesCachedAccountSchedule() = runTest {
        val reconciled = mutableListOf<Pair<List<ScheduleItemDTO>, ZoneId>>()
        val h = createHarness(false, "reminder_refresh", alarmSink = { items, zone -> reconciled.add(items to zone) })
        try {
            val request = createReq("跨日提醒").copy(
                startAt = OffsetDateTime.parse("2026-12-09T16:05:00Z"),
                endAt = OffsetDateTime.parse("2026-12-09T16:35:00Z"),
                reminderMinutes = 10L,
            )
            val local = (h.repo.createItemOfflineFirst(request) as ScheduleWriteResult.QueuedOffline).localItem!!
            reconciled.clear()
            h.api.onList = { _, _, _ -> throw java.io.IOException("offline") }
            h.repo.refreshRollingWindow()
            val (items, zone) = reconciled.single()
            assertEquals(ZoneId.of("Asia/Shanghai"), zone)
            assertEquals(local.id, items.single().id)
            val trigger = items.single().startAt.atZoneSameInstant(zone).minusMinutes(items.single().reminderMinutes)
            assertEquals("2026-12-09T23:55", trigger.toLocalDateTime().toString())
        } finally {
            h.close()
        }
    }

    private suspend fun createHarness(
        initialOnline: Boolean, name: String, failUndoWrite: Boolean = false,
        alarmSink: (List<ScheduleItemDTO>, ZoneId) -> Unit = { _, _ -> },
        now: () -> Instant = { Instant.parse("2026-12-09T03:00:00Z") },
    ): TestHarness {
        val file = tempFolder.newFile("$name.preferences_pb")
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val prefs = SyncPreferencesStore(if (!failUndoWrite) ds else object : DataStore<Preferences> by ds {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                ds.updateData { current ->
                    val next = transform(current)
                    if (next.asMap().keys.any { it.name == "schedule_undo_v1" }) throw IOException("disk full")
                    next
                }
        })
        prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))

        val tokenStore = InMemoryTokenStore().apply { saveTokens("acc-1", "ref-1") }
        val connectivity = FakeConnectivityObserver(initialOnline = false)
        val authRepo = AuthRepository(
            authApi = Proxy.newProxyInstance(AuthApi::class.java.classLoader, arrayOf(AuthApi::class.java)) { _, _, _ ->
                error("unused")
            } as AuthApi,
            systemApi = Proxy.newProxyInstance(SystemApi::class.java.classLoader, arrayOf(SystemApi::class.java)) { _, _, _ ->
                error("unused")
            } as SystemApi,
            tokenStore = tokenStore,
            syncPreferencesStore = prefs,
            sessionEventBus = SessionEventBus(),
            connectivityObserver = connectivity,
        )
        authRepo.bootstrap()
        connectivity.setOnline(initialOnline)

        val cachedDao = FakeCachedScheduleDao()
        val mutationDao = FakePendingScheduleMutationDao()
        val api = FakeScheduleApi()
        var syncScheduled = 0
        val repo = ScheduleRepository(
            scheduleApi = api,
            cachedScheduleDao = cachedDao,
            pendingMutationDao = mutationDao,
            syncPreferencesStore = prefs,
            authRepository = authRepo,
            connectivityObserver = connectivity,
            clock = now,
            reconcileAlarms = alarmSink,
            cancelAllAlarms = {},
            scheduleOnlineSync = { syncScheduled++ },
            cancelOnlineSync = {},
        )
        return TestHarness(repo, cachedDao, mutationDao, api, connectivity, scope, authRepo) { syncScheduled }
    }

    private class TestHarness(
        val repo: ScheduleRepository,
        val cachedDao: FakeCachedScheduleDao,
        val mutationDao: FakePendingScheduleMutationDao,
        val api: FakeScheduleApi,
        val connectivity: FakeConnectivityObserver,
        private val dsScope: CoroutineScope,
        val auth: AuthRepository,
        private val syncScheduledProvider: () -> Int,
    ) {
        val syncScheduledCount: Int get() = syncScheduledProvider()
        fun close() {
            dsScope.cancel()
        }
    }

    private fun createReq(title: String) = CreateScheduleItemRequest(
        category = ScheduleCategory.deep_work,
        cognitiveLoad = CognitiveLoad.high,
        endAt = OffsetDateTime.parse("2026-12-09T11:00:00+08:00"),
        flexibility = Flexibility.flexible,
        startAt = OffsetDateTime.parse("2026-12-09T10:00:00+08:00"),
        title = title,
    )

    @Test
    fun withdrawalIsScopedAndReinstatesCoalescedEdit() = runTest {
        val h = createHarness(initialOnline = false, name = "withdraw")
        try {
            val item = sampleDto(title = "旧标题")
            h.cachedDao.upsert(item.toEntity())
            val changed = (h.repo.updateItemOfflineFirst(item, UpdateScheduleItemRequest(title = "新标题"))
                as ScheduleWriteResult.QueuedOffline).localItem!!
            h.repo.deleteItemOfflineFirst(changed)
            val entry = h.repo.observeRemovals(userId).first().single()
            assertTrue(!h.repo.undoQueuedRemoval(entry.copy(pendingId = -1)))
            assertTrue(!h.repo.undoQueuedRemoval(entry.copy(item = entry.item.copy(userId = UUID.randomUUID()))))
            assertTrue(h.repo.undoQueuedRemoval(entry))
            assertTrue(!h.repo.undoQueuedRemoval(entry))
            assertEquals(PendingScheduleMutationEntity.OP_UPDATE, h.mutationDao.getPendingForUser(userId.toString()).single().opType)
            assertEquals("新标题", h.repo.observeCachedItems().first().single().title)
        } finally { h.close() }
    }

    @Test
    fun receiptIsScopedAndExpiresExactlyAtThirtyMinutes() = runTest {
        val h = createHarness(initialOnline = true, name = "receipt")
        try {
            val item = sampleDto(title = "项目评审", notes = "不应暂存")
            val version = item.updatedAt.plusNanos(1000)
            h.api.onUpdate = { _, req, _ ->
                assertEquals(ScheduleStatus.cancelled, req.status)
                Response.success(mutationResponse(item.copy(status = ScheduleStatus.cancelled, updatedAt = version)))
            }
            assertTrue(h.repo.deleteItemOfflineFirst(item) is ScheduleWriteResult.Synced)
            val receipt = h.repo.observeRemovals(userId).first().single()
            assertTrue(receipt.item.updatedAt.isEqual(version))
            assertEquals("", receipt.item.notes)
            val serialized = encodeRemovals(listOf(receipt))
            assertTrue(readRemovals(serialized, UUID.randomUUID(), receipt.savedAt).isEmpty())
            assertTrue(readRemovals(serialized, userId, receipt.savedAt - 1).isEmpty())
            assertEquals(1, readRemovals(serialized, userId, receipt.savedAt + UNDO_WINDOW_MS - 1).size)
            assertTrue(readRemovals(serialized, userId, receipt.savedAt + UNDO_WINDOW_MS).isEmpty())
            h.repo.forgetRemoval(receipt)
            assertTrue(!h.repo.hasReceipt(receipt))
        } finally { h.close() }
    }

    @Test
    fun refusesWithdrawalWhileSendingAndExposesServerReceiptAfterSync() = runTest {
        val h = createHarness(initialOnline = false, name = "sending")
        try {
            val item = sampleDto(title = "同步期间")
            h.cachedDao.upsert(item.toEntity())
            h.repo.deleteItemOfflineFirst(item)
            val local = h.repo.observeRemovals(userId).first().single()
            h.connectivity.setOnline(true)
            h.api.onUpdate = { _, _, _ ->
                assertTrue(!h.repo.undoQueuedRemoval(local))
                Response.success(mutationResponse(item.copy(status = ScheduleStatus.cancelled,
                    updatedAt = item.updatedAt.plusMinutes(1))))
            }
            assertEquals(ScheduleFlushResult.Completed(1, 0), h.repo.flushPendingMutations())
            val synced = h.repo.observeRemovals(userId).first().single()
            assertNull(synced.pendingId)
            assertTrue(h.repo.hasReceipt(synced))
            assertTrue(!h.repo.undoQueuedRemoval(local))
        } finally { h.close() }
    }

    @Test
    fun storageFailureDoesNotRepeatCloudCancellationOrLeakWarningAcrossLogout() = runTest {
        for (online in listOf(true, false)) {
            val h = createHarness(online, "disk-$online", failUndoWrite = true)
            try {
                val item = sampleDto(title = "存储故障验收")
                var writes = 0
                h.cachedDao.upsert(item.toEntity())
                h.api.onUpdate = { _, req, _ ->
                    writes++
                    assertEquals(ScheduleStatus.cancelled, req.status)
                    Response.success(mutationResponse(item.copy(status = ScheduleStatus.cancelled,
                        updatedAt = item.updatedAt.plusMinutes(1))))
                }
                val res = h.repo.deleteItemOfflineFirst(item)
                if (online) assertTrue(res is ScheduleWriteResult.Synced) else {
                    assertTrue(res is ScheduleWriteResult.QueuedOffline)
                    h.connectivity.setOnline(true)
                    assertEquals(ScheduleFlushResult.Completed(1, 0), h.repo.flushPendingMutations())
                }
                assertTrue(h.repo.undoStorageWarning.first())
                assertTrue(h.repo.observeRemovals(userId).first().isEmpty())
                h.repo.flushPendingMutations()
                assertEquals(1, writes)
                if (online) h.repo.dismissUndoStorageWarning() else h.auth.logout()
                assertTrue(!h.repo.undoStorageWarning.first())
            } finally { h.close() }
        }
    }

    @Test
    fun retryAfterTimeoutKeepsVersionAndExpiresAfterResumeOrClockRollback() = runTest {
        for (shift in listOf(-1L, UNDO_WINDOW_MS)) {
            var now = Instant.parse("2026-12-09T03:00:00Z")
            val h = createHarness(false, "clock-$shift", now = { now })
            try {
                val item = sampleDto(title = "弱网验收")
                h.cachedDao.upsert(item.toEntity())
                h.repo.deleteItemOfflineFirst(item)
                h.connectivity.setOnline(true)
                val versions = mutableListOf<String?>()
                h.api.onUpdate = { _, _, version ->
                    versions.add(version)
                    if (versions.size == 1) throw java.net.SocketTimeoutException("test timeout")
                    Response.success(mutationResponse(item.copy(status = ScheduleStatus.cancelled,
                        updatedAt = item.updatedAt.plusMinutes(1))))
                }
                assertTrue(h.repo.flushPendingMutations() is ScheduleFlushResult.RetryableFailure)
                assertTrue(h.repo.observeRemovals(userId).first().single().pendingId != null)
                assertEquals(ScheduleFlushResult.Completed(1, 0), h.repo.flushPendingMutations())
                assertEquals(listOf("2026-12-09T02:00:00Z", "2026-12-09T02:00:00Z"), versions)
                val entry = h.repo.observeRemovals(userId).first().single()
                assertTrue(h.repo.hasReceipt(entry))
                now = now.plusMillis(shift)
                h.repo.forgetRemoval()
                now = now.minusMillis(shift)
                assertTrue(!h.repo.hasReceipt(entry))
            } finally { h.close() }
        }
    }

    private fun sampleDto(
        id: UUID = UUID.randomUUID(),
        title: String = "日程",
        notes: String = "",
        status: ScheduleStatus = ScheduleStatus.planned,
        startAt: OffsetDateTime = OffsetDateTime.parse("2026-12-09T10:00:00+08:00"),
        endAt: OffsetDateTime = OffsetDateTime.parse("2026-12-09T11:00:00+08:00"),
        updatedAt: OffsetDateTime = OffsetDateTime.parse("2026-12-09T02:00:00Z"),
    ) = ScheduleItemDTO(
        category = ScheduleCategory.deep_work,
        cognitiveLoad = CognitiveLoad.high,
        createdAt = OffsetDateTime.parse("2026-12-09T01:00:00Z"),
        durationMinutes = 60L,
        endAt = endAt,
        flexibility = Flexibility.flexible,
        id = id,
        notes = notes,
        reminderMinutes = 10L,
        startAt = startAt,
        status = status,
        title = title,
        updatedAt = updatedAt,
        userId = userId,
    )

    private fun mutationResponse(item: ScheduleItemDTO) = ScheduleMutationResponse(
        baselineLocalDay = LocalDate.of(2026, 12, 9),
        baselineVersion = "v-next",
        item = item,
    )

    private class FakeConnectivityObserver(initialOnline: Boolean) : ConnectivityObserver {
        private val _isOnline = MutableStateFlow(initialOnline)
        override val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

        private val _restored = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
        override val onlineRestoredSignal: SharedFlow<Unit> = _restored.asSharedFlow()

        fun setOnline(online: Boolean) {
            val prev = _isOnline.value
            _isOnline.value = online
            if (!prev && online) _restored.tryEmit(Unit)
        }
    }

    private class FakeCachedScheduleDao : CachedScheduleDao {
        private val rows = MutableStateFlow<Map<String, CachedScheduleItemEntity>>(emptyMap())

        override fun observeActiveItems(): Flow<List<CachedScheduleItemEntity>> =
            rows.map { map ->
                map.values
                    .filter {
                        it.status != ScheduleStatus.cancelled.value &&
                            it.syncState != CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE
                    }
                    .sortedBy { it.startAtIso }
            }

        override fun observeActiveItemsForUser(userId: String): Flow<List<CachedScheduleItemEntity>> =
            observeActiveItems().map { list -> list.filter { it.userId == userId } }

        override suspend fun getActiveItems(): List<CachedScheduleItemEntity> =
            observeActiveItems().first()

        override suspend fun getAllForUser(userId: String): List<CachedScheduleItemEntity> =
            rows.value.values.filter { it.userId == userId }.sortedBy { it.startAtIso }

        override suspend fun getById(id: String): CachedScheduleItemEntity? = rows.value[id]

        override suspend fun upsert(item: CachedScheduleItemEntity) {
            rows.value = rows.value + (item.id to item)
        }

        override suspend fun upsertAll(items: List<CachedScheduleItemEntity>) {
            val next = rows.value.toMutableMap()
            items.forEach { next[it.id] = it }
            rows.value = next
        }

        override suspend fun deleteByIds(ids: List<String>) {
            rows.value = rows.value - ids.toSet()
        }

        override suspend fun clearForUser(userId: String) {
            rows.value = rows.value.filterValues { it.userId != userId }
        }

        override suspend fun clearAll() {
            rows.value = emptyMap()
        }
    }

    private class FakePendingScheduleMutationDao : PendingScheduleMutationDao {
        private var nextId = 1L
        private val rows = MutableStateFlow<List<PendingScheduleMutationEntity>>(emptyList())

        override fun observePendingCount(userId: String): Flow<Int> =
            rows.map { list ->
                list.count {
                    it.userId == userId && it.status == PendingScheduleMutationEntity.STATUS_PENDING
                }
            }

        override fun observeConflicts(userId: String): Flow<List<PendingScheduleMutationEntity>> =
            rows.map { list ->
                list.filter {
                    it.userId == userId &&
                        (it.status == PendingScheduleMutationEntity.STATUS_FAILED_CONFLICT ||
                            it.status == PendingScheduleMutationEntity.STATUS_FAILED_PERMANENT)
                }.sortedWith(compareBy({ it.createdAtEpochMs }, { it.id }))
            }

        override suspend fun getPendingForUser(userId: String): List<PendingScheduleMutationEntity> =
            rows.value
                .filter { it.userId == userId && it.status == PendingScheduleMutationEntity.STATUS_PENDING }
                .sortedWith(compareBy({ it.createdAtEpochMs }, { it.id }))

        override suspend fun getPendingForItem(userId: String, localItemId: String): List<PendingScheduleMutationEntity> =
            getPendingForUser(userId).filter { it.localItemId == localItemId }

        override suspend fun getAllForItem(userId: String, localItemId: String): List<PendingScheduleMutationEntity> =
            rows.value
                .filter { it.userId == userId && it.localItemId == localItemId }
                .sortedWith(compareBy({ it.createdAtEpochMs }, { it.id }))

        override suspend fun getById(id: Long): PendingScheduleMutationEntity? =
            rows.value.firstOrNull { it.id == id }

        override suspend fun countAllPending(): Int =
            rows.value.count { it.status == PendingScheduleMutationEntity.STATUS_PENDING }

        override suspend fun insert(entity: PendingScheduleMutationEntity): Long {
            val assignedId = if (entity.id == 0L) nextId++ else entity.id
            val stored = entity.copy(id = assignedId)
            rows.value = rows.value.filterNot { it.id == assignedId } + stored
            return assignedId
        }

        override suspend fun update(entity: PendingScheduleMutationEntity) {
            rows.value = rows.value.map { if (it.id == entity.id) entity else it }
        }

        override suspend fun deleteById(id: Long) {
            rows.value = rows.value.filterNot { it.id == id }
        }

        override suspend fun deleteByIds(ids: List<Long>) {
            val set = ids.toSet()
            rows.value = rows.value.filterNot { it.id in set }
        }

        override suspend fun rewriteLocalItemId(
            userId: String,
            oldLocalItemId: String,
            newLocalItemId: String,
            expectedUpdatedAtIso: String?,
        ) {
            rows.value = rows.value.map { row ->
                if (row.userId == userId && row.localItemId == oldLocalItemId) {
                    val nextExpected = if (row.opType != PendingScheduleMutationEntity.OP_CREATE) {
                        row.expectedUpdatedAtIso ?: expectedUpdatedAtIso
                    } else {
                        row.expectedUpdatedAtIso
                    }
                    row.copy(localItemId = newLocalItemId, expectedUpdatedAtIso = nextExpected)
                } else {
                    row
                }
            }
        }

        override suspend fun clearForUser(userId: String) {
            rows.value = rows.value.filterNot { it.userId == userId }
        }

        override suspend fun clearAll() {
            rows.value = emptyList()
        }
    }

    private class FakeScheduleApi : ScheduleApi {
        var onCreate: suspend (CreateScheduleItemRequest, String?) -> Response<ScheduleMutationResponse> =
            { _, _ -> error("onCreate not configured") }
        var onUpdate: suspend (UUID, UpdateScheduleItemRequest, String?) -> Response<ScheduleMutationResponse> =
            { _, _, _ -> error("onUpdate not configured") }
        var onDelete: suspend (UUID, String?) -> Response<Unit> =
            { _, _ -> error("onDelete not configured") }
        var onList: suspend (OffsetDateTime, OffsetDateTime, Boolean?) -> Response<ScheduleItemListResponse> =
            { _, _, _ -> error("onList not configured") }

        override suspend fun createScheduleItem(
            createScheduleItemRequest: CreateScheduleItemRequest,
            idempotencyKey: String?,
            xRequireConflictFree: Boolean?,
        ): Response<ScheduleMutationResponse> = onCreate(createScheduleItemRequest, idempotencyKey)

        override suspend fun updateScheduleItem(
            id: UUID,
            updateScheduleItemRequest: UpdateScheduleItemRequest,
            xExpectedUpdatedAt: String?,
            xRequireConflictFree: Boolean?,
        ): Response<ScheduleMutationResponse> = onUpdate(id, updateScheduleItemRequest, xExpectedUpdatedAt)

        override suspend fun deleteScheduleItem(
            id: UUID,
            xExpectedUpdatedAt: String?,
        ): Response<Unit> = onDelete(id, xExpectedUpdatedAt)

        override suspend fun listScheduleItems(
            from: OffsetDateTime,
            to: OffsetDateTime,
            includeCancelled: Boolean?,
        ): Response<ScheduleItemListResponse> = onList(from, to, includeCancelled)

        override suspend fun applyRescueOption(rescueApplyRequest: RescueApplyRequest, idempotencyKey: String?): Response<RescueApplyResponse> = error("unused")
        override suspend fun getCaptureCapabilities(): Response<AICaptureCapabilitiesResponse> = error("unused")
        override suspend fun listRescueHistory(limit: Long?, cursor: String?): Response<RescueHistoryResponse> = error("unused")
        override suspend fun parseCapture(aiCaptureParseRequest: AICaptureParseRequest): Response<AICaptureParseResponse> = error("unused")
        override suspend fun previewRescueOptions(rescueOptionsRequest: RescueOptionsRequest): Response<RescueOptionsResponse> = error("unused")
        override suspend fun undoRescueSnapshot(rescueUndoRequest: RescueUndoRequest): Response<RescueUndoResponse> = error("unused")
    }
}
