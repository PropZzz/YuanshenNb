package app.shixu.core.data

import app.shixu.core.database.CachedScheduleDao
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.database.PendingScheduleMutationDao
import app.shixu.core.database.PendingScheduleMutationEntity
import app.shixu.core.database.toDto
import app.shixu.core.database.toEntity
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.apis.ScheduleApi
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.RescueApplyRequest
import app.shixu.core.network.generated.models.RescueApplyResponse
import app.shixu.core.network.generated.models.RescueHistoryResponse
import app.shixu.core.network.generated.models.RescueOptionsRequest
import app.shixu.core.network.generated.models.RescueOptionsResponse
import app.shixu.core.network.generated.models.RescueStrategy
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.RescueUndoRequest
import app.shixu.core.network.generated.models.RescueUndoResponse
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.network.generated.models.ScheduleItemListResponse
import app.shixu.core.network.generated.models.ScheduleMutationResponse
import app.shixu.core.network.generated.models.SchedulePresentation
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import app.shixu.core.network.generated.models.UrgentTaskDTO
import app.shixu.core.network.safeApiCall
import app.shixu.core.network.safeUnitApiCall
import app.shixu.core.notifications.ScheduleAlarmScheduler
import androidx.room.withTransaction
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class LocalScheduleRecord(
    val item: ScheduleItemDTO,
    val syncState: String,
) {
    val isPendingSync: Boolean
        get() = syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE ||
            syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE

    val isConflict: Boolean
        get() = syncState == CachedScheduleItemEntity.SYNC_STATE_CONFLICT
}

sealed interface ScheduleWriteResult {
    data class Synced(val item: ScheduleItemDTO?) : ScheduleWriteResult
    data class QueuedOffline(val localItem: ScheduleItemDTO?) : ScheduleWriteResult
    data class HttpFailure(val error: ApiResult.HttpError) : ScheduleWriteResult
    data class UnexpectedFailure(val message: String) : ScheduleWriteResult
}

sealed interface ScheduleFlushResult {
    data object Empty : ScheduleFlushResult
    data object Unauthenticated : ScheduleFlushResult
    data class Completed(
        val syncedCount: Int,
        val conflictCount: Int,
    ) : ScheduleFlushResult

    data class RetryableFailure(
        val reason: String,
        val remainingPendingCount: Int,
    ) : ScheduleFlushResult
}

@Singleton
class ScheduleRepository internal constructor(
    private val scheduleApi: ScheduleApi,
    private val cachedScheduleDao: CachedScheduleDao,
    private val pendingMutationDao: PendingScheduleMutationDao,
    private val syncPreferencesStore: SyncPreferencesStore,
    private val authRepository: AuthRepository,
    private val connectivityObserver: ConnectivityObserver,
    private val clock: () -> Instant,
    private val reconcileAlarms: (List<ScheduleItemDTO>, ZoneId) -> Unit,
    private val cancelAllAlarms: () -> Unit,
    private val scheduleOnlineSync: () -> Unit,
    private val cancelOnlineSync: () -> Unit,
    private val transaction: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    @Inject
    constructor(
        scheduleApi: ScheduleApi,
        cachedScheduleDao: CachedScheduleDao,
        pendingMutationDao: PendingScheduleMutationDao,
        syncPreferencesStore: SyncPreferencesStore,
        database: app.shixu.core.database.ShixuDatabase,
        alarmScheduler: ScheduleAlarmScheduler,
        syncScheduler: ScheduleSyncScheduler,
        authRepository: AuthRepository,
        connectivityObserver: ConnectivityObserver,
        clock: () -> Instant,
    ) : this(
        scheduleApi = scheduleApi,
        cachedScheduleDao = cachedScheduleDao,
        pendingMutationDao = pendingMutationDao,
        syncPreferencesStore = syncPreferencesStore,
        authRepository = authRepository,
        connectivityObserver = connectivityObserver,
        clock = clock,
        reconcileAlarms = { items, zone -> alarmScheduler.reconcile(items, zone) },
        cancelAllAlarms = { alarmScheduler.cancelAll() },
        scheduleOnlineSync = { syncScheduler.scheduleSyncWhenOnline() },
        cancelOnlineSync = { syncScheduler.cancelAll() },
        transaction = { block -> database.withTransaction { block() } },
    )

    private val createdVersions = linkedMapOf<UUID, String>()
    fun createdItemVersion(id: UUID): String? = createdVersions[id]

    private val _baselineVersion = MutableStateFlow<String?>(null)
    val baselineVersion: StateFlow<String?> = _baselineVersion.asStateFlow()

    private val _baselineLocalDay = MutableStateFlow<LocalDate?>(null)
    val baselineLocalDay: StateFlow<LocalDate?> = _baselineLocalDay.asStateFlow()

    private val _isOfflineReadOnly = MutableStateFlow(false)
    val isOfflineReadOnly: StateFlow<Boolean> = _isOfflineReadOnly.asStateFlow()

    private val flushMutex = Mutex()
    private val dbMutationMutex = Mutex()

    @Volatile
    private var inFlightMutationId: Long? = null

    fun observeCachedItems(): Flow<List<ScheduleItemDTO>> =
        cachedScheduleDao.observeActiveItems().map { rows -> rows.map { it.toDto() } }

    fun observeCachedRecordsForUser(userId: UUID): Flow<List<LocalScheduleRecord>> =
        cachedScheduleDao.observeActiveItemsForUser(userId.toString()).map { rows ->
            rows.map { LocalScheduleRecord(item = it.toDto(), syncState = it.syncState) }
        }

    fun observeCachedItemCount(userId: UUID): Flow<Int> =
        observeCachedRecordsForUser(userId).map { it.size }

    fun observePendingMutationCount(userId: UUID): Flow<Int> =
        pendingMutationDao.observePendingCount(userId.toString())

    fun observeConflictMutations(userId: UUID): Flow<List<PendingScheduleMutationEntity>> =
        pendingMutationDao.observeConflicts(userId.toString())

    suspend fun hydrateBaselineFromPrefs() {
        val meta = syncPreferencesStore.readMetadata()
        if (_baselineVersion.value == null && meta.baselineVersion != null) {
            _baselineVersion.value = meta.baselineVersion
        }
        if (_baselineLocalDay.value == null && meta.baselineLocalDay != null) {
            _baselineLocalDay.value = runCatching { LocalDate.parse(meta.baselineLocalDay) }.getOrNull()
        }
    }

    suspend fun reconcileAlarmsFromCache(zoneId: ZoneId = accountZoneId()) {
        val session = sessionKey() ?: return
        _isOfflineReadOnly.value = false
        reconcileUserAlarms(session.first, zoneId)
    }

    suspend fun refreshRollingWindow(zoneId: ZoneId = accountZoneId()): ApiResult<ScheduleItemListResponse> {
        val session = sessionKey() ?: return sessionChanged()
        val today = clock().atZone(zoneId).toLocalDate()
        val from = today.minusDays(1).atStartOfDay(zoneId).toOffsetDateTime()
        val to = today.plusDays(8).atStartOfDay(zoneId).toOffsetDateTime()
        val result = listCalendarItems(from, to)
        if (sessionKey() != session) return sessionChanged()
        when (result) {
            is ApiResult.Success -> reconcileUserAlarms(session.first, zoneId)
            is ApiResult.NetworkError -> {
                _isOfflineReadOnly.value = result.isOffline
                // After notification settings change, even an offline return must recheck pending alarms.
                reconcileUserAlarms(session.first, zoneId)
            }
            is ApiResult.HttpError -> Unit
        }
        return result
    }

    private fun accountZoneId(): ZoneId = (authRepository.sessionState.value as? AppSessionState.Authenticated)
        ?.let { runCatching { ZoneId.of(it.user.timezone) }.getOrNull() }
        ?: ZoneId.systemDefault()

    suspend fun listCalendarItems(
        from: OffsetDateTime,
        to: OffsetDateTime,
        includeCancelled: Boolean = false,
    ): ApiResult<ScheduleItemListResponse> {
        val safeTo = if (Duration.between(from, to).toDays() > MAX_QUERY_DAYS) {
            from.plusDays(MAX_QUERY_DAYS)
        } else {
            to
        }

        val session = sessionKey()
        val result = safeApiCall {
            scheduleApi.listScheduleItems(from = from, to = safeTo, includeCancelled = includeCancelled)
        }
        if (result is ApiResult.Success && session != null && sessionKey() == session) {
            _isOfflineReadOnly.value = false
            updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
            if (!includeCancelled) {
                val nowMs = clock().toEpochMilli()
                dbMutationMutex.withLock {
                    cachedScheduleDao.mergeFetchedRange(
                        userId = session.first.toString(),
                        rangeFrom = from.toInstant(),
                        rangeTo = safeTo.toInstant(),
                        serverEntities = result.data.items.map { it.toEntity(nowMs) },
                    )
                }
            }
        }
        return result
    }

    suspend fun createItem(
        request: CreateScheduleItemRequest,
        refreshAfterSave: Boolean = true,
        idempotencyKey: String? = null,
        requireConflictFree: Boolean = false,
    ): ApiResult<ScheduleMutationResponse> {
        val session = sessionKey() ?: return sessionChanged()
        val result = safeApiCall {
            scheduleApi.createScheduleItem(
                createScheduleItemRequest = request,
                idempotencyKey = idempotencyKey,
                xRequireConflictFree = requireConflictFree.takeIf { it },
            )
        }
        if (sessionKey() != session) return sessionChanged()
        if (result is ApiResult.Success) {
            createdVersions[result.data.item.id] = formatIso(result.data.item.updatedAt)
            if (createdVersions.size > 128) createdVersions.remove(createdVersions.keys.first())
            updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
            cachedScheduleDao.upsert(result.data.item.toEntity(clock().toEpochMilli()))
            if (refreshAfterSave) {
                refreshRollingWindow()
            } else {
                reconcileUserAlarms(session.first)
            }
        }
        return result
    }

    suspend fun updateItem(
        id: UUID,
        request: UpdateScheduleItemRequest,
        expectedUpdatedAt: OffsetDateTime? = null,
        refreshAfterSave: Boolean = true,
        requireConflictFree: Boolean = false,
    ): ApiResult<ScheduleMutationResponse> {
        val session = sessionKey() ?: return sessionChanged()
        val result = safeApiCall {
            scheduleApi.updateScheduleItem(
                id = id,
                updateScheduleItemRequest = request,
                xExpectedUpdatedAt = expectedUpdatedAt?.let(::formatIso),
                xRequireConflictFree = requireConflictFree.takeIf { it },
            )
        }
        if (sessionKey() != session) return sessionChanged()
        if (result is ApiResult.Success) {
            updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
            cachedScheduleDao.upsert(result.data.item.toEntity(clock().toEpochMilli()))
            if (refreshAfterSave) {
                refreshRollingWindow()
            } else {
                reconcileUserAlarms(session.first)
            }
        }
        return result
    }

    suspend fun deleteItem(id: UUID, expectedUpdatedAt: OffsetDateTime? = null): ApiResult<Unit> {
        val session = sessionKey() ?: return sessionChanged()
        val result = safeUnitApiCall {
            scheduleApi.deleteScheduleItem(id, expectedUpdatedAt?.let(::formatIso))
        }
        if (sessionKey() != session) return sessionChanged()
        if (result is ApiResult.Success) {
            cachedScheduleDao.deleteByIds(listOf(id.toString()))
            refreshRollingWindow()
        }
        return result
    }

    suspend fun createItemOfflineFirst(request: CreateScheduleItemRequest): ScheduleWriteResult {
        val session = sessionKey() ?: return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新登录")
        val userId = session.first
        val localId = UUID.randomUUID()
        val idempotencyKey = "offline-create-$localId"
        val attempted = connectivityObserver.isOnline.value

        if (attempted) {
            val result = safeApiCall {
                scheduleApi.createScheduleItem(
                    createScheduleItemRequest = request,
                    idempotencyKey = idempotencyKey,
                )
            }
            if (sessionKey() != session) {
                return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新操作")
            }
            when (result) {
                is ApiResult.Success -> {
                    _isOfflineReadOnly.value = false
                    updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
                    cachedScheduleDao.upsert(result.data.item.toEntity(clock().toEpochMilli()))
                    reconcileUserAlarms(userId)
                    return ScheduleWriteResult.Synced(result.data.item)
                }

                is ApiResult.HttpError -> {
                    if (!shouldFallbackToOfflineQueue(result)) {
                        return ScheduleWriteResult.HttpFailure(result)
                    }
                }

                is ApiResult.NetworkError -> {
                    if (!result.isOffline) {
                        return ScheduleWriteResult.UnexpectedFailure(ErrorMessageMapper.messageFor(result))
                    }
                }
            }
        }

        val now = clock()
        val nowOffset = OffsetDateTime.ofInstant(now, accountZoneId())
        val durationMinutes = Duration.between(request.startAt, request.endAt).toMinutes().coerceAtLeast(0L)
        val localDto = ScheduleItemDTO(
            id = localId,
            userId = userId,
            workspaceId = null,
            meetingProposalId = null,
            title = request.title,
            notes = request.notes.orEmpty(),
            category = request.category,
            cognitiveLoad = request.cognitiveLoad,
            flexibility = request.flexibility,
            status = ScheduleStatus.planned,
            startAt = request.startAt,
            endAt = request.endAt,
            durationMinutes = durationMinutes,
            deadlineAt = request.deadlineAt,
            reminderMinutes = request.reminderMinutes ?: 10L,
            createdAt = nowOffset,
            updatedAt = nowOffset,
            presentation = request.presentation,
        )

        dbMutationMutex.withLock {
            cachedScheduleDao.upsert(
                localDto.toEntity(
                    nowEpochMs = now.toEpochMilli(),
                    syncState = CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE,
                ),
            )
            pendingMutationDao.insert(
                PendingScheduleMutationEntity(
                    userId = userId.toString(),
                    localItemId = localId.toString(),
                    opType = PendingScheduleMutationEntity.OP_CREATE,
                    idempotencyKey = idempotencyKey,
                    retryCount = if (attempted) 1 else 0,
                    expectedUpdatedAtIso = null,
                    payloadJson = ShixuJson.json.encodeToString(request),
                    createdAtEpochMs = now.toEpochMilli(),
                    status = PendingScheduleMutationEntity.STATUS_PENDING,
                ),
            )
        }
        scheduleOnlineSync()
        reconcileUserAlarms(userId)
        return ScheduleWriteResult.QueuedOffline(localDto)
    }

    suspend fun updateItemOfflineFirst(
        existing: ScheduleItemDTO,
        request: UpdateScheduleItemRequest,
    ): ScheduleWriteResult {
        val session = sessionKey() ?: return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新登录")
        val userId = session.first
        val userIdStr = userId.toString()
        val itemIdStr = existing.id.toString()

        val canAttemptDirectOnline = dbMutationMutex.withLock {
            pendingMutationDao.getAllForItem(userIdStr, itemIdStr).isEmpty() &&
                cachedScheduleDao.getById(itemIdStr)?.syncState != CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE
        }

        if (canAttemptDirectOnline && connectivityObserver.isOnline.value) {
            val result = safeApiCall {
                scheduleApi.updateScheduleItem(
                    id = existing.id,
                    updateScheduleItemRequest = request,
                    xExpectedUpdatedAt = formatIso(existing.updatedAt),
                )
            }
            if (sessionKey() != session) {
                return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新操作")
            }
            when (result) {
                is ApiResult.Success -> {
                    _isOfflineReadOnly.value = false
                    updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
                    cachedScheduleDao.upsert(result.data.item.toEntity(clock().toEpochMilli()))
                    reconcileUserAlarms(userId)
                    return ScheduleWriteResult.Synced(result.data.item)
                }

                is ApiResult.HttpError -> {
                    if (!shouldFallbackToOfflineQueue(result)) {
                        return ScheduleWriteResult.HttpFailure(result)
                    }
                }

                is ApiResult.NetworkError -> {
                    if (!result.isOffline) {
                        return ScheduleWriteResult.UnexpectedFailure(ErrorMessageMapper.messageFor(result))
                    }
                }
            }
        }

        val now = clock()
        val nowOffset = OffsetDateTime.ofInstant(now, accountZoneId())
        val updatedDto = applyUpdateToDto(existing, request, nowOffset)

        dbMutationMutex.withLock {
            val allForItem = pendingMutationDao.getAllForItem(userIdStr, itemIdStr)
            val coalesceable = allForItem.filter { it.id != inFlightMutationId }
            val createEntry = allForItem.firstOrNull { it.opType == PendingScheduleMutationEntity.OP_CREATE }
            val hasCreateInQueue = createEntry != null ||
                cachedScheduleDao.getById(itemIdStr)?.syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE

            // Once sent, keep CREATE immutable. A later edit must wait for the
            // original server id, including when the response was lost.
            if (createEntry != null && !createEntry.awaitingCreateReceipt()) {
                val deletesToRemove = coalesceable.filter { it.opType == PendingScheduleMutationEntity.OP_DELETE }
                if (deletesToRemove.isNotEmpty()) {
                    pendingMutationDao.deleteByIds(deletesToRemove.map { it.id })
                }
                val prevCreate = decodeCreatePayload(createEntry.payloadJson)
                if (prevCreate != null) {
                    val mergedCreate = mergeUpdateIntoCreate(prevCreate, request)
                    val refreshedKey = "offline-create-${createEntry.localItemId}-edit-${now.toEpochMilli()}-${UUID.randomUUID().toString().take(8)}"
                    pendingMutationDao.update(
                        createEntry.copy(
                            idempotencyKey = refreshedKey,
                            retryCount = 0,
                            payloadJson = ShixuJson.json.encodeToString(mergedCreate),
                            status = PendingScheduleMutationEntity.STATUS_PENDING,
                            lastError = null,
                        ),
                    )
                    val trailingUpdates = coalesceable.filter { it.opType == PendingScheduleMutationEntity.OP_UPDATE }
                    if (trailingUpdates.size > 1) {
                        pendingMutationDao.deleteByIds(trailingUpdates.dropLast(1).map { it.id })
                    }
                    val lastTrailing = trailingUpdates.lastOrNull()
                    if (lastTrailing != null) {
                        val prevStatus = decodeUpdatePayload(lastTrailing.payloadJson)?.status
                        val mergedStatus = request.status ?: prevStatus
                        if (mergedStatus == null || mergedStatus == ScheduleStatus.planned) {
                            pendingMutationDao.deleteById(lastTrailing.id)
                        } else {
                            pendingMutationDao.update(
                                lastTrailing.copy(
                                    expectedUpdatedAtIso = null,
                                    payloadJson = ShixuJson.json.encodeToString(
                                        UpdateScheduleItemRequest(status = mergedStatus),
                                    ),
                                    status = PendingScheduleMutationEntity.STATUS_PENDING,
                                    lastError = null,
                                ),
                            )
                        }
                    } else if (request.status != null && request.status != ScheduleStatus.planned) {
                        pendingMutationDao.insert(
                            PendingScheduleMutationEntity(
                                userId = userIdStr,
                                localItemId = itemIdStr,
                                opType = PendingScheduleMutationEntity.OP_UPDATE,
                                expectedUpdatedAtIso = null,
                                payloadJson = ShixuJson.json.encodeToString(
                                    UpdateScheduleItemRequest(status = request.status),
                                ),
                                createdAtEpochMs = now.toEpochMilli(),
                                status = PendingScheduleMutationEntity.STATUS_PENDING,
                            ),
                        )
                    }
                } else {
                    insertPendingUpdate(userIdStr, itemIdStr, null, request, now.toEpochMilli())
                }
            } else if (createEntry != null) {
                val trailingUpdates = coalesceable.filter { it.opType == PendingScheduleMutationEntity.OP_UPDATE }
                val lastTrailing = trailingUpdates.lastOrNull()
                if (lastTrailing != null) {
                    val prevUpdate = decodeUpdatePayload(lastTrailing.payloadJson)
                    val mergedUpdate = prevUpdate?.let { mergeUpdateRequests(it, request) } ?: request
                    pendingMutationDao.update(
                        lastTrailing.copy(
                            expectedUpdatedAtIso = null,
                            payloadJson = ShixuJson.json.encodeToString(mergedUpdate),
                            status = PendingScheduleMutationEntity.STATUS_PENDING,
                            lastError = null,
                        ),
                    )
                } else {
                    insertPendingUpdate(userIdStr, itemIdStr, null, request, now.toEpochMilli())
                }
            } else {
                val hadFailed = coalesceable.any { it.status != PendingScheduleMutationEntity.STATUS_PENDING }
                val deletesToRemove = coalesceable.filter { it.opType == PendingScheduleMutationEntity.OP_DELETE }
                if (deletesToRemove.isNotEmpty()) {
                    pendingMutationDao.deleteByIds(deletesToRemove.map { it.id })
                }
                val priorUpdates = coalesceable.filter { it.opType == PendingScheduleMutationEntity.OP_UPDATE }
                if (priorUpdates.isNotEmpty()) {
                    if (priorUpdates.size > 1) {
                        pendingMutationDao.deleteByIds(priorUpdates.dropLast(1).map { it.id })
                    }
                    val mergedPrev = priorUpdates
                        .mapNotNull { decodeUpdatePayload(it.payloadJson) }
                        .reduceOrNull { acc, next -> mergeUpdateRequests(acc, next) }
                    val mergedUpdate = mergedPrev?.let { mergeUpdateRequests(it, request) } ?: request
                    val anchor = priorUpdates.last()
                    val preservedExpected = if (hadFailed) null else anchor.expectedUpdatedAtIso
                    pendingMutationDao.update(
                        anchor.copy(
                            expectedUpdatedAtIso = preservedExpected,
                            payloadJson = ShixuJson.json.encodeToString(mergedUpdate),
                            status = PendingScheduleMutationEntity.STATUS_PENDING,
                            lastError = null,
                        ),
                    )
                } else {
                    val expectedIso = if (hadFailed) null else formatIso(existing.updatedAt)
                    insertPendingUpdate(userIdStr, itemIdStr, expectedIso, request, now.toEpochMilli())
                }
            }

            val nextSyncState = if (hasCreateInQueue) {
                CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE
            } else {
                CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE
            }
            cachedScheduleDao.upsert(
                updatedDto.toEntity(nowEpochMs = now.toEpochMilli(), syncState = nextSyncState),
            )
        }

        reconcileUserAlarms(userId)
        if (connectivityObserver.isOnline.value) {
            when (val flushResult = flushPendingMutations()) {
                ScheduleFlushResult.Unauthenticated ->
                    return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新操作")
                is ScheduleFlushResult.RetryableFailure -> {
                    scheduleOnlineSync()
                    return ScheduleWriteResult.QueuedOffline(updatedDto)
                }
                ScheduleFlushResult.Empty,
                is ScheduleFlushResult.Completed,
                -> {
                    val remaining = dbMutationMutex.withLock {
                        pendingMutationDao.getAllForItem(userIdStr, itemIdStr)
                    }
                    val failed = remaining.firstOrNull { it.status != PendingScheduleMutationEntity.STATUS_PENDING }
                    if (failed != null) {
                        return ScheduleWriteResult.UnexpectedFailure(failed.lastError ?: "日程同步冲突")
                    }
                    if (remaining.isNotEmpty()) {
                        scheduleOnlineSync()
                        return ScheduleWriteResult.QueuedOffline(updatedDto)
                    }
                    val refreshed = cachedScheduleDao.getById(itemIdStr)?.toDto() ?: updatedDto
                    return ScheduleWriteResult.Synced(refreshed)
                }
            }
        }

        scheduleOnlineSync()
        return ScheduleWriteResult.QueuedOffline(updatedDto)
    }

    // A committed cloud deletion must never be retried just because DataStore failed.
    private val unsavedUndo = MutableStateFlow<Pair<UUID, Long>?>(null)
    val undoStorageWarning: Flow<Boolean> = combine(
        unsavedUndo, authRepository.sessionState, authRepository.sessionEpoch,
    ) { issue, state, epoch ->
        issue != null && issue.second == epoch && (state as? AppSessionState.Authenticated)?.user?.id == issue.first
    }

    fun dismissUndoStorageWarning() {
        val current = sessionKey() ?: return
        unsavedUndo.compareAndSet(current, null)
    }

    fun observeRemovals(owner: UUID): Flow<List<ScheduleRemoval>> = combine(
        syncPreferencesStore.scheduleUndo, observePendingMutationCount(owner),
    ) { saved, _ ->
        val pending = dbMutationMutex.withLock {
            pendingMutationDao.getPendingForUser(owner.toString()).mapNotNull { op ->
                if (op.opType != PendingScheduleMutationEntity.OP_DELETE) return@mapNotNull null
                val cached = cachedScheduleDao.getById(op.localItemId) ?: return@mapNotNull null
                if (cached.userId != owner.toString() || cached.meetingProposalId != null) return@mapNotNull null
                ScheduleRemoval(cached.toDto(), op.createdAtEpochMs, op.id)
            }
        }
        (pending.asReversed() + readRemovals(saved, owner, clock().toEpochMilli())).distinctBy { it.item.id }
    }

    suspend fun forgetRemoval(entry: ScheduleRemoval? = null) {
        val session = sessionKey() ?: return
        try {
            syncPreferencesStore.editScheduleUndo { raw ->
                if (session != sessionKey()) raw
                else encodeRemovals(readRemovals(raw, session.first, clock().toEpochMilli()).filterNot { it == entry })
            }
        } catch (_: java.io.IOException) { /* Storage failure cannot roll back a server write. */ }
    }

    suspend fun hasReceipt(entry: ScheduleRemoval): Boolean {
        val session = sessionKey() ?: return false
        val raw = syncPreferencesStore.scheduleUndo.first()
        return session == sessionKey() && entry in readRemovals(raw, session.first, clock().toEpochMilli())
    }

    suspend fun undoQueuedRemoval(entry: ScheduleRemoval): Boolean {
        val session = sessionKey() ?: return false
        val id = entry.pendingId ?: return false
        val key = entry.item.id.toString()
        val owner = session.first.toString()
        val restored = dbMutationMutex.withLock {
            if (inFlightMutationId == id || sessionKey() != session) return@withLock false
            val op = pendingMutationDao.getAllForItem(owner, key).singleOrNull() ?: return@withLock false
            val cached = cachedScheduleDao.getById(key) ?: return@withLock false
            if (op.id != id || op.createdAtEpochMs != entry.savedAt || op.userId != owner ||
                op.opType != PendingScheduleMutationEntity.OP_DELETE || op.status != PendingScheduleMutationEntity.STATUS_PENDING ||
                cached.userId != owner || cached.meetingProposalId != null || cached.toDto() != entry.item ||
                cached.syncState != CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE || sessionKey() != session
            ) return@withLock false
            // Restore a coalesced edit instead of claiming its local changes have already synced.
            val previous = op.payloadJson?.let { decodeUpdatePayload(it) ?: return@withLock false }
            transaction {
                if (previous == null) pendingMutationDao.deleteById(id)
                else pendingMutationDao.update(op.copy(opType = PendingScheduleMutationEntity.OP_UPDATE, retryCount = 0, lastError = null))
                cachedScheduleDao.upsert(cached.copy(syncState = if (previous == null)
                    CachedScheduleItemEntity.SYNC_STATE_SYNCED else CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE))
            }
            true
        }
        if (restored && sessionKey() == session) {
            reconcileUserAlarms(session.first)
            scheduleOnlineSync()
        }
        return restored
    }

    private suspend fun cancelWithReceipt(
        before: ScheduleItemDTO, version: String, session: Pair<UUID, Long>,
    ): ApiResult<Unit> {
        if (sessionKey() != session || before.userId != session.first || before.meetingProposalId != null)
            return sessionChanged()
        val result = safeApiCall {
            scheduleApi.updateScheduleItem(
                id = before.id, updateScheduleItemRequest = UpdateScheduleItemRequest(status = ScheduleStatus.cancelled),
                xExpectedUpdatedAt = version,
            )
        }
        if (sessionKey() != session) return sessionChanged()
        when (result) {
            is ApiResult.HttpError -> return result
            is ApiResult.NetworkError -> return result
            is ApiResult.Success -> {
                val row = result.data.item
                if (row.id != before.id || row.userId != session.first || row.meetingProposalId != null ||
                    row.status != ScheduleStatus.cancelled || !row.updatedAt.isAfter(OffsetDateTime.parse(version)))
                    return ApiResult.NetworkError(IllegalStateException("删除版本未确认"), false)
                val now = clock().toEpochMilli()
                val entry = ScheduleRemoval(row.copy(status = before.status, notes = "", presentation = null), now)
                try {
                    syncPreferencesStore.editScheduleUndo { raw ->
                        if (sessionKey() != session) raw
                        else encodeRemovals(listOf(entry) + readRemovals(raw, session.first, now).filterNot { it.item.id == row.id })
                    }
                } catch (_: java.io.IOException) {
                    if (sessionKey() == session) unsavedUndo.value = session
                }
                return ApiResult.Success(Unit)
            }
        }
    }

    private fun PendingScheduleMutationEntity.awaitingCreateReceipt() =
        opType == PendingScheduleMutationEntity.OP_CREATE && status == PendingScheduleMutationEntity.STATUS_PENDING &&
            (id == inFlightMutationId || retryCount > 0)

    suspend fun deleteItemOfflineFirst(existing: ScheduleItemDTO): ScheduleWriteResult {
        val session = sessionKey() ?: return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新登录")
        if (existing.userId != session.first || existing.meetingProposalId != null || existing.status == ScheduleStatus.cancelled)
            return ScheduleWriteResult.UnexpectedFailure("请检查日程归属和状态")
        val userId = session.first
        val userIdStr = userId.toString()
        val itemIdStr = existing.id.toString()

        val canAttemptDirectOnline = dbMutationMutex.withLock {
            pendingMutationDao.getAllForItem(userIdStr, itemIdStr).isEmpty() &&
                cachedScheduleDao.getById(itemIdStr)?.syncState != CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE
        }

        if (canAttemptDirectOnline && connectivityObserver.isOnline.value) {
            val result = cancelWithReceipt(existing, formatIso(existing.updatedAt), session)
            if (sessionKey() != session) {
                return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新操作")
            }
            when (result) {
                is ApiResult.Success -> {
                    _isOfflineReadOnly.value = false
                    cachedScheduleDao.deleteByIds(listOf(itemIdStr))
                    reconcileUserAlarms(userId)
                    return ScheduleWriteResult.Synced(null)
                }

                is ApiResult.HttpError -> {
                    if (result.httpCode == 404) {
                        _isOfflineReadOnly.value = false
                        cachedScheduleDao.deleteByIds(listOf(itemIdStr))
                        reconcileUserAlarms(userId)
                        return ScheduleWriteResult.Synced(null)
                    }
                    if (!shouldFallbackToOfflineQueue(result)) {
                        return ScheduleWriteResult.HttpFailure(result)
                    }
                }

                is ApiResult.NetworkError -> {
                    if (!result.isOffline) {
                        return ScheduleWriteResult.UnexpectedFailure(ErrorMessageMapper.messageFor(result))
                    }
                }
            }
        }

        val now = clock()
        var cancelledOut = false
        dbMutationMutex.withLock {
            val allForItem = pendingMutationDao.getAllForItem(userIdStr, itemIdStr)
            val coalesceable = allForItem.filter { it.id != inFlightMutationId }
            val createEntry = allForItem.firstOrNull { it.opType == PendingScheduleMutationEntity.OP_CREATE }
            if (createEntry?.awaitingCreateReceipt() == true) {
                return ScheduleWriteResult.UnexpectedFailure("新建结果尚未确认，请先同步日程，再删除。")
            }
            val isLocalPendingCreate =
                (createEntry != null && createEntry.id != inFlightMutationId) ||
                    (allForItem.isEmpty() && cachedScheduleDao.getById(itemIdStr)?.syncState == CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE)

            if (isLocalPendingCreate) {
                // CREATE + DELETE -> cancel out completely without any network request
                if (coalesceable.isNotEmpty()) {
                    pendingMutationDao.deleteByIds(coalesceable.map { it.id })
                }
                cachedScheduleDao.deleteByIds(listOf(itemIdStr))
                cancelledOut = true
            } else {
                val hadFailed = coalesceable.any { it.status != PendingScheduleMutationEntity.STATUS_PENDING }
                val preservedExpected = if (hadFailed) {
                    null
                } else {
                    coalesceable.firstNotNullOfOrNull { it.expectedUpdatedAtIso }
                        ?: if (createEntry != null) null else formatIso(existing.updatedAt)
                }
                if (coalesceable.isNotEmpty()) {
                    pendingMutationDao.deleteByIds(coalesceable.map { it.id })
                }
                pendingMutationDao.insert(
                    PendingScheduleMutationEntity(
                        userId = userIdStr,
                        localItemId = itemIdStr,
                        opType = PendingScheduleMutationEntity.OP_DELETE,
                        expectedUpdatedAtIso = preservedExpected,
                        payloadJson = coalesceable.lastOrNull {
                            it.opType == PendingScheduleMutationEntity.OP_UPDATE && !hadFailed
                        }?.payloadJson,
                        createdAtEpochMs = now.toEpochMilli(),
                        status = PendingScheduleMutationEntity.STATUS_PENDING,
                    ),
                )
                val currentEntity = cachedScheduleDao.getById(itemIdStr)
                    ?: existing.toEntity(nowEpochMs = now.toEpochMilli())
                cachedScheduleDao.upsert(
                    currentEntity.copy(
                        cachedAtEpochMs = now.toEpochMilli(),
                        syncState = CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE,
                    ),
                )
            }
        }

        reconcileUserAlarms(userId)
        if (cancelledOut) {
            return ScheduleWriteResult.QueuedOffline(null)
        }

        if (connectivityObserver.isOnline.value) {
            when (flushPendingMutations()) {
                ScheduleFlushResult.Unauthenticated ->
                    return ScheduleWriteResult.UnexpectedFailure("账户会话已切换，请重新操作")
                is ScheduleFlushResult.RetryableFailure -> {
                    scheduleOnlineSync()
                    return ScheduleWriteResult.QueuedOffline(existing)
                }
                ScheduleFlushResult.Empty,
                is ScheduleFlushResult.Completed,
                -> {
                    val remaining = dbMutationMutex.withLock {
                        pendingMutationDao.getAllForItem(userIdStr, itemIdStr)
                    }
                    val failed = remaining.firstOrNull { it.status != PendingScheduleMutationEntity.STATUS_PENDING }
                    if (failed != null) {
                        return ScheduleWriteResult.UnexpectedFailure(failed.lastError ?: "删除日程同步冲突")
                    }
                    if (remaining.isNotEmpty()) {
                        scheduleOnlineSync()
                        return ScheduleWriteResult.QueuedOffline(existing)
                    }
                    return ScheduleWriteResult.Synced(null)
                }
            }
        }

        scheduleOnlineSync()
        return ScheduleWriteResult.QueuedOffline(existing)
    }

    suspend fun flushPendingMutations(): ScheduleFlushResult = flushMutex.withLock {
        val session = sessionKey() ?: return@withLock ScheduleFlushResult.Unauthenticated
        val userId = session.first
        val userIdStr = userId.toString()
        var syncedCount = 0
        var conflictCount = 0

        while (true) {
            if (sessionKey() != session) return@withLock ScheduleFlushResult.Unauthenticated
            val nextMutation = dbMutationMutex.withLock {
                val candidate = pendingMutationDao.getPendingForUser(userIdStr).firstOrNull { op ->
                    // A failed or delayed CREATE still owns its local id. Never PATCH that id.
                    op.opType != PendingScheduleMutationEntity.OP_UPDATE || op.expectedUpdatedAtIso != null ||
                        pendingMutationDao.getAllForItem(userIdStr, op.localItemId).none {
                            it.opType == PendingScheduleMutationEntity.OP_CREATE
                        }
                }
                if (candidate?.opType == PendingScheduleMutationEntity.OP_CREATE) {
                    // Mark before sending so interruption cannot make the row editable as unsent.
                    pendingMutationDao.update(candidate.copy(retryCount = candidate.retryCount + 1))
                }
                inFlightMutationId = candidate?.id
                candidate
            } ?: break

            try {
                when (nextMutation.opType) {
                    PendingScheduleMutationEntity.OP_CREATE -> {
                        val req = decodeCreatePayload(nextMutation.payloadJson)
                        if (req == null) {
                            markPermanentFailure(userIdStr, nextMutation, "本地创建草稿解析失败")
                            conflictCount++
                            continue
                        }
                        when (
                            val res = safeApiCall {
                                scheduleApi.createScheduleItem(
                                    createScheduleItemRequest = req,
                                    idempotencyKey = nextMutation.idempotencyKey,
                                )
                            }
                        ) {
                            is ApiResult.Success -> {
                                val serverItem = res.data.item
                                val serverIdStr = serverItem.id.toString()
                                // A replay may return a newer row edited by another client.
                                // Anchor the queued edit to the original INSERT version.
                                val serverUpdatedIso = formatIso(
                                    if (nextMutation.retryCount > 0) serverItem.createdAt else serverItem.updatedAt,
                                )
                                updateBaseline(res.data.baselineLocalDay, res.data.baselineVersion)
                                dbMutationMutex.withLock {
                                    pendingMutationDao.deleteById(nextMutation.id)
                                    pendingMutationDao.rewriteLocalItemId(
                                        userId = userIdStr,
                                        oldLocalItemId = nextMutation.localItemId,
                                        newLocalItemId = serverIdStr,
                                        expectedUpdatedAtIso = serverUpdatedIso,
                                    )
                                    val remainingForItem = pendingMutationDao.getPendingForItem(userIdStr, serverIdStr)
                                    val oldLocalRow = cachedScheduleDao.getById(nextMutation.localItemId)
                                    cachedScheduleDao.deleteByIds(listOf(nextMutation.localItemId))
                                    if (remainingForItem.isEmpty()) {
                                        cachedScheduleDao.upsert(
                                            serverItem.toEntity(
                                                nowEpochMs = clock().toEpochMilli(),
                                                syncState = CachedScheduleItemEntity.SYNC_STATE_SYNCED,
                                            ),
                                        )
                                    } else {
                                        val hasDelete = remainingForItem.any { it.opType == PendingScheduleMutationEntity.OP_DELETE }
                                        val nextSyncState = if (hasDelete) {
                                            CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE
                                        } else {
                                            CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE
                                        }
                                        val base = oldLocalRow ?: serverItem.toEntity(clock().toEpochMilli())
                                        cachedScheduleDao.upsert(
                                            base.copy(
                                                id = serverIdStr,
                                                createdAtIso = formatIso(serverItem.createdAt),
                                                updatedAtIso = serverUpdatedIso,
                                                syncState = nextSyncState,
                                            ),
                                        )
                                    }
                                }
                                syncedCount++
                            }

                            is ApiResult.HttpError -> {
                                when (handleFlushHttpError(userIdStr, nextMutation, res)) {
                                    FlushErrorAction.ABORT_AUTH -> return@withLock ScheduleFlushResult.Unauthenticated
                                    FlushErrorAction.ABORT_RETRY -> {
                                        return@withLock ScheduleFlushResult.RetryableFailure(
                                            reason = ErrorMessageMapper.messageFor(res),
                                            remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                        )
                                    }
                                    FlushErrorAction.CONTINUE_NEXT -> conflictCount++
                                }
                            }

                            is ApiResult.NetworkError -> {
                                incrementRetry(nextMutation)
                                return@withLock ScheduleFlushResult.RetryableFailure(
                                    reason = ErrorMessageMapper.messageFor(res),
                                    remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                )
                            }
                        }
                    }

                    PendingScheduleMutationEntity.OP_UPDATE -> {
                        val req = decodeUpdatePayload(nextMutation.payloadJson)
                        val itemUuid = runCatching { UUID.fromString(nextMutation.localItemId) }.getOrNull()
                        if (req == null || itemUuid == null) {
                            markPermanentFailure(userIdStr, nextMutation, "本地更新参数无效")
                            conflictCount++
                            continue
                        }
                        when (
                            val res = safeApiCall {
                                scheduleApi.updateScheduleItem(
                                    id = itemUuid,
                                    updateScheduleItemRequest = req,
                                    xExpectedUpdatedAt = nextMutation.expectedUpdatedAtIso,
                                )
                            }
                        ) {
                            is ApiResult.Success -> {
                                updateBaseline(res.data.baselineLocalDay, res.data.baselineVersion)
                                dbMutationMutex.withLock {
                                    pendingMutationDao.deleteById(nextMutation.id)
                                    val remaining = pendingMutationDao.getPendingForItem(userIdStr, nextMutation.localItemId)
                                    if (remaining.isEmpty()) {
                                        cachedScheduleDao.upsert(
                                            res.data.item.toEntity(
                                                nowEpochMs = clock().toEpochMilli(),
                                                syncState = CachedScheduleItemEntity.SYNC_STATE_SYNCED,
                                            ),
                                        )
                                    }
                                }
                                syncedCount++
                            }

                            is ApiResult.HttpError -> {
                                when (handleFlushHttpError(userIdStr, nextMutation, res)) {
                                    FlushErrorAction.ABORT_AUTH -> return@withLock ScheduleFlushResult.Unauthenticated
                                    FlushErrorAction.ABORT_RETRY -> {
                                        return@withLock ScheduleFlushResult.RetryableFailure(
                                            reason = ErrorMessageMapper.messageFor(res),
                                            remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                        )
                                    }
                                    FlushErrorAction.CONTINUE_NEXT -> conflictCount++
                                }
                            }

                            is ApiResult.NetworkError -> {
                                incrementRetry(nextMutation)
                                return@withLock ScheduleFlushResult.RetryableFailure(
                                    reason = ErrorMessageMapper.messageFor(res),
                                    remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                )
                            }
                        }
                    }

                    PendingScheduleMutationEntity.OP_DELETE -> {
                        val itemUuid = runCatching { UUID.fromString(nextMutation.localItemId) }.getOrNull()
                        if (itemUuid == null) {
                            markPermanentFailure(userIdStr, nextMutation, "本地删除目标 ID 无效")
                            conflictCount++
                            continue
                        }
                        val local = cachedScheduleDao.getById(nextMutation.localItemId)
                        val version = nextMutation.expectedUpdatedAtIso
                        if (local == null || local.userId != userIdStr || local.meetingProposalId != null ||
                            version == null || runCatching { OffsetDateTime.parse(version) }.isFailure) {
                            markPermanentFailure(userIdStr, nextMutation, "无法验证原日程版本，请放弃删除并重新核对。")
                            conflictCount++
                            continue
                        }
                        val res = cancelWithReceipt(local.toDto(), version, session)
                        if (sessionKey() != session) return@withLock ScheduleFlushResult.Unauthenticated
                        when (res) {
                            is ApiResult.Success -> {
                                dbMutationMutex.withLock {
                                    pendingMutationDao.deleteById(nextMutation.id)
                                    cachedScheduleDao.deleteByIds(listOf(nextMutation.localItemId))
                                }
                                syncedCount++
                            }

                            is ApiResult.HttpError -> {
                                if (res.httpCode == 404) {
                                    dbMutationMutex.withLock {
                                        pendingMutationDao.deleteById(nextMutation.id)
                                        cachedScheduleDao.deleteByIds(listOf(nextMutation.localItemId))
                                    }
                                    syncedCount++
                                } else {
                                    when (handleFlushHttpError(userIdStr, nextMutation, res)) {
                                        FlushErrorAction.ABORT_AUTH -> return@withLock ScheduleFlushResult.Unauthenticated
                                        FlushErrorAction.ABORT_RETRY -> {
                                            return@withLock ScheduleFlushResult.RetryableFailure(
                                                reason = ErrorMessageMapper.messageFor(res),
                                                remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                            )
                                        }
                                        FlushErrorAction.CONTINUE_NEXT -> conflictCount++
                                    }
                                }
                            }

                            is ApiResult.NetworkError -> {
                                incrementRetry(nextMutation)
                                return@withLock ScheduleFlushResult.RetryableFailure(
                                    reason = ErrorMessageMapper.messageFor(res),
                                    remainingPendingCount = pendingMutationDao.getPendingForUser(userIdStr).size,
                                )
                            }
                        }
                    }
                }
            } finally {
                dbMutationMutex.withLock {
                    if (inFlightMutationId == nextMutation.id) {
                        inFlightMutationId = null
                    }
                }
            }
        }

        if (syncedCount > 0) {
            reconcileUserAlarms(userId)
        }
        return@withLock if (syncedCount == 0 && conflictCount == 0) {
            ScheduleFlushResult.Empty
        } else {
            ScheduleFlushResult.Completed(syncedCount = syncedCount, conflictCount = conflictCount)
        }
    }

    suspend fun retryConflictMutation(
        mutationId: Long,
        forceAllowOverlap: Boolean = false,
    ): ScheduleFlushResult {
        val session = sessionKey() ?: return ScheduleFlushResult.Unauthenticated
        val userIdStr = session.first.toString()
        val updated = dbMutationMutex.withLock {
            val mutation = pendingMutationDao.getById(mutationId) ?: return@withLock false
            if (mutation.userId != userIdStr) return@withLock false
            var nextIdempotencyKey = mutation.idempotencyKey
            val nextPayload = if (forceAllowOverlap) {
                when (mutation.opType) {
                    PendingScheduleMutationEntity.OP_CREATE -> decodeCreatePayload(mutation.payloadJson)
                        ?.copy(allowOverlap = true)
                        ?.let {
                            val candidate = "offline-create-${mutation.localItemId}-force-${clock().toEpochMilli()}"
                            nextIdempotencyKey = if (candidate == mutation.idempotencyKey) {
                                "$candidate-${UUID.randomUUID().toString().take(8)}"
                            } else {
                                candidate
                            }
                            ShixuJson.json.encodeToString(it)
                        }
                        ?: mutation.payloadJson
                    PendingScheduleMutationEntity.OP_UPDATE -> decodeUpdatePayload(mutation.payloadJson)
                        ?.copy(allowOverlap = true)
                        ?.let { ShixuJson.json.encodeToString(it) }
                        ?: mutation.payloadJson
                    else -> mutation.payloadJson
                }
            } else {
                mutation.payloadJson
            }
            val nextExpected = if (forceAllowOverlap) null else mutation.expectedUpdatedAtIso
            pendingMutationDao.update(
                mutation.copy(
                    idempotencyKey = nextIdempotencyKey,
                    retryCount = if (nextIdempotencyKey != mutation.idempotencyKey) 0 else mutation.retryCount,
                    payloadJson = nextPayload,
                    expectedUpdatedAtIso = nextExpected,
                    status = PendingScheduleMutationEntity.STATUS_PENDING,
                    lastError = null,
                ),
            )
            cachedScheduleDao.getById(mutation.localItemId)?.let { localRow ->
                val restoredState = when (mutation.opType) {
                    PendingScheduleMutationEntity.OP_CREATE -> CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE
                    PendingScheduleMutationEntity.OP_UPDATE -> CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE
                    PendingScheduleMutationEntity.OP_DELETE -> CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE
                    else -> CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE
                }
                cachedScheduleDao.upsert(localRow.copy(syncState = restoredState))
            }
            true
        }
        if (!updated) return ScheduleFlushResult.Empty
        return flushPendingMutations()
    }

    suspend fun discardConflictMutation(mutationId: Long) {
        val session = sessionKey() ?: return
        val userIdStr = session.first.toString()
        var needsRefresh = false
        dbMutationMutex.withLock {
            val mutation = pendingMutationDao.getById(mutationId) ?: return
            if (mutation.userId != userIdStr || mutation.id == inFlightMutationId ||
                mutation.status == PendingScheduleMutationEntity.STATUS_PENDING || sessionKey() != session) return
            pendingMutationDao.deleteById(mutationId)
            if (mutation.opType == PendingScheduleMutationEntity.OP_CREATE) {
                val followUps = pendingMutationDao.getAllForItem(userIdStr, mutation.localItemId)
                if (followUps.isNotEmpty()) {
                    pendingMutationDao.deleteByIds(followUps.map { it.id })
                }
                cachedScheduleDao.deleteByIds(listOf(mutation.localItemId))
            } else {
                cachedScheduleDao.getById(mutation.localItemId)?.let { localRow ->
                    cachedScheduleDao.upsert(localRow.copy(syncState = CachedScheduleItemEntity.SYNC_STATE_SYNCED))
                }
                needsRefresh = true
            }
        }
        reconcileUserAlarms(session.first)
        if (needsRefresh) {
            refreshRollingWindow()
        }
    }

    /** A missing range result is not proof of deletion: the item may have moved. */
    suspend fun undoAssistantCreate(id: UUID, start: OffsetDateTime?, end: OffsetDateTime?, exactVersion: String?): ApiResult<Unit> {
        val session = sessionKey() ?: return sessionChanged()
        return undoCreatedAssistantSchedule(
            id,
            session.first,
            start,
            end,
            exactVersion,
            isCurrent = { sessionKey() == session },
            list = { from, to -> listCalendarItems(from, to, includeCancelled = true) },
            delete = { resource, version -> deleteItem(resource, version) },
            refresh = { refreshRollingWindow() },
        )
    }

    suspend fun previewRescueOptions(
        day: LocalDate,
        triggerReason: RescueTriggerReason,
        urgentTask: UrgentTaskDTO? = null,
        includeAiAnalysis: Boolean? = null,
    ): ApiResult<RescueOptionsResponse> =
        safeApiCall {
            scheduleApi.previewRescueOptions(
                RescueOptionsRequest(
                    day = day,
                    triggerReason = triggerReason,
                    includeAiAnalysis = includeAiAnalysis,
                    urgentTask = urgentTask,
                ),
            )
        }

    suspend fun applyRescueOption(
        day: LocalDate,
        baselineVersion: String,
        strategy: RescueStrategy,
        triggerReason: RescueTriggerReason,
        urgentTask: UrgentTaskDTO? = null,
        expectedOptionHash: String? = null,
        idempotencyKey: String = UUID.randomUUID().toString(),
    ): ApiResult<RescueApplyResponse> {
        val session = sessionKey() ?: return sessionChanged()
        val result = safeApiCall {
            scheduleApi.applyRescueOption(
                rescueApplyRequest = RescueApplyRequest(
                    baselineVersion = baselineVersion,
                    day = day,
                    strategy = strategy,
                    triggerReason = triggerReason,
                    expectedOptionHash = expectedOptionHash,
                    urgentTask = urgentTask,
                ),
                idempotencyKey = idempotencyKey,
            )
        }
        if (sessionKey() != session) return sessionChanged()
        if (result is ApiResult.Success) {
            updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
            refreshRollingWindow()
        }
        return result
    }

    suspend fun undoRescueSnapshot(snapshotId: UUID): ApiResult<RescueUndoResponse> {
        val session = sessionKey() ?: return sessionChanged()
        val result = safeApiCall {
            scheduleApi.undoRescueSnapshot(RescueUndoRequest(snapshotId = snapshotId))
        }
        if (sessionKey() != session) return sessionChanged()
        if (result is ApiResult.Success) {
            updateBaseline(result.data.baselineLocalDay, result.data.baselineVersion)
            refreshRollingWindow()
        }
        return result
    }

    suspend fun listRescueHistory(limit: Long = 20L, cursor: String? = null): ApiResult<RescueHistoryResponse> =
        safeApiCall { scheduleApi.listRescueHistory(limit = limit, cursor = cursor) }

    suspend fun clearCache() {
        cancelOnlineSync()
        dbMutationMutex.withLock {
            cachedScheduleDao.clearAll()
            pendingMutationDao.clearAll()
        }
        cancelAllAlarms()
        createdVersions.clear()
        _baselineVersion.value = null
        _baselineLocalDay.value = null
        _isOfflineReadOnly.value = false
    }

    private suspend fun reconcileUserAlarms(userId: UUID, zoneId: ZoneId = accountZoneId()) {
        val activeItems = cachedScheduleDao.getAllForUser(userId.toString())
            .filter {
                it.status != ScheduleStatus.cancelled.value &&
                    it.syncState != CachedScheduleItemEntity.SYNC_STATE_PENDING_DELETE
            }
            .map { it.toDto() }
        reconcileAlarms(activeItems, zoneId)
    }

    private suspend fun insertPendingUpdate(
        userIdStr: String,
        itemIdStr: String,
        expectedUpdatedAtIso: String?,
        request: UpdateScheduleItemRequest,
        createdAtEpochMs: Long,
    ) {
        pendingMutationDao.insert(
            PendingScheduleMutationEntity(
                userId = userIdStr,
                localItemId = itemIdStr,
                opType = PendingScheduleMutationEntity.OP_UPDATE,
                expectedUpdatedAtIso = expectedUpdatedAtIso,
                payloadJson = ShixuJson.json.encodeToString(request),
                createdAtEpochMs = createdAtEpochMs,
                status = PendingScheduleMutationEntity.STATUS_PENDING,
            ),
        )
    }

    private suspend fun incrementRetry(mutation: PendingScheduleMutationEntity) {
        if (mutation.opType == PendingScheduleMutationEntity.OP_CREATE) return // counted before sending
        dbMutationMutex.withLock {
            val current = pendingMutationDao.getById(mutation.id) ?: return
            pendingMutationDao.update(current.copy(retryCount = current.retryCount + 1))
        }
    }

    private suspend fun markPermanentFailure(
        userIdStr: String,
        mutation: PendingScheduleMutationEntity,
        errorMessage: String,
    ) {
        dbMutationMutex.withLock {
            val current = pendingMutationDao.getById(mutation.id) ?: return
            pendingMutationDao.update(
                current.copy(
                    status = PendingScheduleMutationEntity.STATUS_FAILED_PERMANENT,
                    lastError = errorMessage,
                ),
            )
            val localRow = cachedScheduleDao.getById(mutation.localItemId)
            if (localRow != null && localRow.userId == userIdStr) {
                cachedScheduleDao.upsert(localRow.copy(syncState = CachedScheduleItemEntity.SYNC_STATE_CONFLICT))
            }
        }
    }

    private suspend fun handleFlushHttpError(
        userIdStr: String,
        mutation: PendingScheduleMutationEntity,
        error: ApiResult.HttpError,
    ): FlushErrorAction {
        if (error.httpCode == 401) {
            return FlushErrorAction.ABORT_AUTH
        }
        if (error.httpCode >= 500 || error.httpCode == 429) {
            incrementRetry(mutation)
            return FlushErrorAction.ABORT_RETRY
        }
        val mappedMessage = ErrorMessageMapper.messageFor(error)
        dbMutationMutex.withLock {
            val current = pendingMutationDao.getById(mutation.id) ?: return@withLock
            pendingMutationDao.update(
                current.copy(
                    status = PendingScheduleMutationEntity.STATUS_FAILED_CONFLICT,
                    lastError = mappedMessage,
                ),
            )
            val localRow = cachedScheduleDao.getById(mutation.localItemId)
            if (localRow != null && localRow.userId == userIdStr) {
                cachedScheduleDao.upsert(localRow.copy(syncState = CachedScheduleItemEntity.SYNC_STATE_CONFLICT))
            }
        }
        return FlushErrorAction.CONTINUE_NEXT
    }

    private fun shouldFallbackToOfflineQueue(error: ApiResult.HttpError): Boolean =
        error.httpCode >= 500 || error.httpCode == 429

    private fun applyUpdateToDto(
        existing: ScheduleItemDTO,
        request: UpdateScheduleItemRequest,
        nowOffset: OffsetDateTime,
    ): ScheduleItemDTO {
        val nextStart = request.startAt ?: existing.startAt
        val nextEnd = request.endAt ?: existing.endAt
        val nextDeadline = when {
            request.clearDeadline == true -> null
            request.deadlineAt != null -> request.deadlineAt
            else -> existing.deadlineAt
        }
        val nextPresentation = when {
            request.presentation == null -> existing.presentation
            request.presentation == SchedulePresentation() -> null
            else -> request.presentation
        }
        return existing.copy(
            title = request.title ?: existing.title,
            notes = request.notes ?: existing.notes,
            category = request.category ?: existing.category,
            cognitiveLoad = request.cognitiveLoad ?: existing.cognitiveLoad,
            flexibility = request.flexibility ?: existing.flexibility,
            status = request.status ?: existing.status,
            startAt = nextStart,
            endAt = nextEnd,
            durationMinutes = Duration.between(nextStart, nextEnd).toMinutes().coerceAtLeast(0L),
            deadlineAt = nextDeadline,
            reminderMinutes = request.reminderMinutes ?: existing.reminderMinutes,
            presentation = nextPresentation,
            updatedAt = nowOffset,
        )
    }

    private fun mergeUpdateIntoCreate(
        prev: CreateScheduleItemRequest,
        next: UpdateScheduleItemRequest,
    ): CreateScheduleItemRequest {
        val mergedDeadlineAt = when {
            next.clearDeadline == true -> null
            next.deadlineAt != null -> next.deadlineAt
            else -> prev.deadlineAt
        }
        val mergedPresentation = when {
            next.presentation == null -> prev.presentation
            next.presentation == SchedulePresentation() -> null
            else -> next.presentation
        }
        return prev.copy(
            category = next.category ?: prev.category,
            cognitiveLoad = next.cognitiveLoad ?: prev.cognitiveLoad,
            endAt = next.endAt ?: prev.endAt,
            flexibility = next.flexibility ?: prev.flexibility,
            startAt = next.startAt ?: prev.startAt,
            title = next.title ?: prev.title,
            allowOverlap = next.allowOverlap ?: prev.allowOverlap,
            deadlineAt = mergedDeadlineAt,
            notes = next.notes ?: prev.notes,
            presentation = mergedPresentation,
            reminderMinutes = next.reminderMinutes ?: prev.reminderMinutes,
        )
    }

    private fun mergeUpdateRequests(
        prev: UpdateScheduleItemRequest,
        next: UpdateScheduleItemRequest,
    ): UpdateScheduleItemRequest {
        val mergedClearDeadline = when {
            next.clearDeadline == true -> true
            next.deadlineAt != null -> false
            else -> prev.clearDeadline
        }
        val mergedDeadlineAt = when {
            next.clearDeadline == true -> null
            next.deadlineAt != null -> next.deadlineAt
            else -> prev.deadlineAt
        }
        return UpdateScheduleItemRequest(
            allowOverlap = next.allowOverlap ?: prev.allowOverlap,
            category = next.category ?: prev.category,
            clearDeadline = mergedClearDeadline,
            cognitiveLoad = next.cognitiveLoad ?: prev.cognitiveLoad,
            deadlineAt = mergedDeadlineAt,
            endAt = next.endAt ?: prev.endAt,
            flexibility = next.flexibility ?: prev.flexibility,
            notes = next.notes ?: prev.notes,
            presentation = next.presentation ?: prev.presentation,
            reminderMinutes = next.reminderMinutes ?: prev.reminderMinutes,
            startAt = next.startAt ?: prev.startAt,
            status = next.status ?: prev.status,
            title = next.title ?: prev.title,
        )
    }

    private fun isStatusOnly(req: UpdateScheduleItemRequest): Boolean =
        req.allowOverlap == null &&
            req.category == null &&
            req.clearDeadline == null &&
            req.cognitiveLoad == null &&
            req.deadlineAt == null &&
            req.endAt == null &&
            req.flexibility == null &&
            req.notes == null &&
            req.presentation == null &&
            req.reminderMinutes == null &&
            req.startAt == null &&
            req.title == null

    private fun decodeCreatePayload(raw: String?): CreateScheduleItemRequest? = raw?.let {
        runCatching { ShixuJson.json.decodeFromString<CreateScheduleItemRequest>(it) }.getOrNull()
    }

    private fun decodeUpdatePayload(raw: String?): UpdateScheduleItemRequest? = raw?.let {
        runCatching { ShixuJson.json.decodeFromString<UpdateScheduleItemRequest>(it) }.getOrNull()
    }

    private fun formatIso(value: OffsetDateTime): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(value)

    private suspend fun updateBaseline(localDay: LocalDate, version: String) {
        _baselineLocalDay.value = localDay
        _baselineVersion.value = version
        syncPreferencesStore.updateScheduleBaseline(localDay.toString(), version)
    }

    private enum class FlushErrorAction {
        ABORT_AUTH,
        ABORT_RETRY,
        CONTINUE_NEXT,
    }

    private companion object {
        const val MAX_QUERY_DAYS = 62L
    }

    private fun sessionKey(): Pair<UUID, Long>? = (authRepository.sessionState.value as? AppSessionState.Authenticated)
        ?.let { it.user.id to authRepository.sessionEpoch.value }

    private fun sessionChanged() = ApiResult.HttpError(401, null, "账户会话已切换，请重新打开录入窗口")
}
