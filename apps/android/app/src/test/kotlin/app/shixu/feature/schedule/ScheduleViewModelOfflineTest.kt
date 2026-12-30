package app.shixu.feature.schedule

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.shixu.core.data.AuthRepository
import app.shixu.core.data.EnergyRepository
import app.shixu.core.data.ScheduleRepository
import app.shixu.core.database.CachedScheduleDao
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.database.PendingScheduleMutationDao
import app.shixu.core.database.PendingScheduleMutationEntity
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.InMemoryTokenStore
import app.shixu.core.network.SessionEventBus
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.generated.apis.AuthApi
import app.shixu.core.network.generated.apis.BiometricsApi
import app.shixu.core.network.generated.apis.EnergyApi
import app.shixu.core.network.generated.apis.ScheduleApi
import app.shixu.core.network.generated.apis.SystemApi
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.CreateScheduleItemRequest
import app.shixu.core.network.generated.models.EnergyProfileDTO
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.RescueOptionPlan
import app.shixu.core.network.generated.models.RescueStrategy
import app.shixu.core.network.generated.models.RescueSnapshotRecord
import app.shixu.core.network.generated.models.RescueSnapshotStatus
import app.shixu.core.network.generated.models.RescueTriggerReason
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
import app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse
import app.shixu.core.network.generated.models.AICaptureParseRequest
import app.shixu.core.network.generated.models.AICaptureParseResponse
import app.shixu.core.network.generated.models.Chronotype
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.EnergyDrivers
import app.shixu.core.network.generated.models.EnergySourceDiagnostics
import app.shixu.core.network.generated.models.EnergyTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.lang.reflect.Proxy
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ScheduleViewModelOfflineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dispatcher = StandardTestDispatcher()
    private val userId: UUID = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val fixedInstant = Instant.parse("2026-12-09T03:00:00Z")
    private val user = UserProfile(
        createdAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
        displayName = "OfflineTester",
        email = "offline@shixu.app",
        id = userId,
        themeMode = ThemeMode.system,
        timezone = "Asia/Shanghai",
        updatedAt = OffsetDateTime.parse("2026-12-01T00:00:00Z"),
    )

    @Before
    fun setup() {
        ShixuJson.install()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun datedEnergyFailureIsNotAnEmptyDay() = runTest(dispatcher) {
        var attempts = 0
        val h = createHarness(true, "energy_failure", dated = { requested ->
            when (++attempts) {
                1 -> requested.minusDays(1)
                3 -> throw java.io.IOException("offline")
                else -> requested
            }
        })
        val job = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            val day = LocalDate.parse("2026-12-10")
            h.vm.openDay(day)
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.energyError != null)
            assertTrue(h.vm.uiState.value.energy == null)
            h.vm.retrySelectedEnergy()
            advanceUntilIdle()
            assertEquals(day, h.vm.uiState.value.energy?.localDay)
            assertTrue(h.vm.uiState.value.energyError == null)
            h.vm.retrySelectedEnergy()
            advanceUntilIdle()
            assertEquals(day, h.vm.uiState.value.energy?.localDay)
            assertTrue(h.vm.uiState.value.energyError != null)
            h.vm.openDay(day.plusDays(1))
            advanceUntilIdle()
            assertEquals(day.plusDays(1), h.vm.uiState.value.energy?.localDay)
            assertTrue(h.vm.uiState.value.energyError == null)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun historyIgnoresLateReadsAndSerializesUndo() = runTest(dispatcher) {
        val h = createHarness(true, "history")
        val job = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            val id = UUID.randomUUID()
            val snapshot = RescueSnapshotRecord(emptyList(), OffsetDateTime.parse("2026-12-09T10:00+08:00"),
                "v1", emptyList(), id, LocalDate.parse("2026-12-09"), "hash",
                RescueSnapshotStatus.applied, RescueStrategy.protect_deadline, RescueTriggerReason.urgent_task, userId)
            var calls = 0
            h.scheduleApi.history = {
                if (++calls == 1) {
                    kotlinx.coroutines.delay(500)
                    emptyList()
                } else listOf(snapshot)
            }
            h.vm.openRescueSheet()
            kotlinx.coroutines.yield()
            h.vm.setRescueTab(true)
            advanceUntilIdle()
            assertEquals(listOf(snapshot), h.vm.uiState.value.rescue.historySnapshots)
            h.vm.undoSnapshot(id)
            h.vm.undoSnapshot(id)
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.rescue.historyError != null)
            assertEquals(1, h.scheduleApi.undoCalls)
            assertEquals(RescueSnapshotStatus.reverted, h.vm.uiState.value.rescue.historySnapshots.single().status)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun rescueBindsEditsAndRetriesToOnePreview() = runTest(dispatcher) {
        val h = createHarness(true, "rescue_retry")
        val collectJob = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            h.vm.openRescueSheet()
            h.vm.updateRescueState { it.copy(urgentTitle = "紧急报告") }
            h.vm.previewRescueOptions()
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.rescue.options.isNotEmpty())
            assertTrue(h.scheduleApi.applyKeys.isEmpty())
            h.vm.applySelectedRescueOption()
            h.vm.applySelectedRescueOption()
            advanceUntilIdle()
            assertEquals(1, h.scheduleApi.applyKeys.size)
            h.vm.applySelectedRescueOption()
            advanceUntilIdle()
            assertEquals(2, h.scheduleApi.applyKeys.size)
            assertEquals(1, h.scheduleApi.applyKeys.toSet().size)
            h.vm.updateRescueState { it.copy(urgentTitle = "改过的报告") }
            h.vm.applySelectedRescueOption()
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.rescue.options.isEmpty())
            assertEquals(2, h.scheduleApi.applyKeys.size)
            h.vm.previewRescueOptions()
            advanceUntilIdle()
            h.vm.openDay(LocalDate.parse("2026-12-10"))
            h.vm.applySelectedRescueOption()
            advanceUntilIdle()
            assertEquals(2, h.scheduleApi.applyKeys.size)
            assertTrue(h.vm.uiState.value.rescue.options.isEmpty())
            h.vm.previewRescueOptions()
            h.vm.closeRescueSheet()
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.rescue.options.isEmpty())
        } finally {
            collectJob.cancel()
        }
    }

    @Test
    fun conflictKeepsTheDraftButChangingTimeRequiresFreshApproval() = runTest(dispatcher) {
        val h = createHarness(initialOnline = false, name = "vm_conflict")
        val collectJob = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            var attempts = 0
            h.connectivity.setOnline(true)
            h.scheduleApi.onCreate = { _, _ ->
                attempts++
                Response.error(409, """{"type":"about:blank","title":"Conflict","status":409,"detail":"时间重叠","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                    .toResponseBody("application/problem+json".toMediaType()))
            }
            h.vm.openCreateEditor(LocalDate.of(2026, 12, 9))
            h.vm.updateEditor { it.copy(title = "评审", notes = "保留备注") }
            h.vm.saveEditor()
            advanceUntilIdle()
            val draft = requireNotNull(h.vm.uiState.value.editor)
            assertTrue(draft.overlapConflictDetail != null && !draft.isSaving)
            assertEquals("保留备注", draft.notes)
            h.vm.updateEditor { it.copy(startMinuteOfDay = 920) }
            h.vm.saveEditor(allowOverlap = true)
            advanceUntilIdle()
            assertNull(h.vm.uiState.value.editor?.overlapConflictDetail)
            assertEquals(1, attempts)
            h.vm.saveEditor()
            advanceUntilIdle()
            assertEquals(2, attempts)
        } finally {
            collectJob.cancel()
            h.close()
        }
    }

    @Test
    fun doubleSaveAndDismissBeforeDispatchCreateOnlyOneItem() = runTest(dispatcher) {
        val h = createHarness(initialOnline = false, name = "vm_double")
        val collectJob = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            h.vm.openCreateEditor(LocalDate.of(2026, 12, 9))
            h.vm.updateEditor { it.copy(title = "只提交一次") }
            repeat(2) { h.vm.saveEditor() }
            h.vm.dismissEditor()
            h.vm.updateEditor { it.copy(title = "迟到修改") }
            advanceUntilIdle()
            assertEquals(1, h.vm.uiState.value.pendingSyncCount)
            assertEquals("只提交一次", h.vm.uiState.value.dayItems.single().title)
        } finally {
            collectJob.cancel()
            h.close()
        }
    }

    @Test
    fun roomSingleSourceOfTruthReflectsOfflineCreateEditDeleteAndClearsOfflineOnRefresh() = runTest(dispatcher) {
        val h = createHarness(initialOnline = false, name = "vm_ssot")
        val collectJob = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.isOffline)

            // 1. Offline create reflects immediately from Room with PENDING_CREATE state
            h.vm.openCreateEditor(LocalDate.of(2026, 12, 9))
            h.vm.updateEditor { it.copy(title = "离线新增日程", startMinuteOfDay = 10 * 60, durationMinutes = 77) }
            h.vm.saveEditor(allowOverlap = false)
            advanceUntilIdle()

            assertNull(h.vm.uiState.value.editor)
            assertEquals(1, h.vm.uiState.value.dayItems.size)
            val created = h.vm.uiState.value.dayItems.single()
            assertEquals("离线新增日程", created.title)
            assertEquals(77L, created.durationMinutes)
            assertEquals(created.startAt.plusMinutes(77), created.endAt)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE, h.vm.uiState.value.syncStatesByItemId[created.id])
            assertEquals(1, h.vm.uiState.value.pendingSyncCount)

            // 2. Offline edit updates Room & UI immediately
            h.vm.openEditEditor(created)
            h.vm.updateEditor { it.copy(title = "离线改名日程") }
            h.vm.saveEditor(allowOverlap = false)
            advanceUntilIdle()

            assertEquals("离线改名日程", h.vm.uiState.value.dayItems.single().title)
            assertEquals(1, h.vm.uiState.value.pendingSyncCount)

            // 3. Reconnect and hit conflict -> conflictMutations exposed to UI -> force retry clears conflict
            h.connectivity.setOnline(true)
            h.scheduleApi.onCreate = { req, _ ->
                if (req.allowOverlap != true) {
                    Response.error(
                        409,
                        """{"type":"https://shixu.app/errors/CONFLICT_SCHEDULE_OVERLAP","title":"Conflict","status":409,"detail":"时间重叠","code":"CONFLICT_SCHEDULE_OVERLAP"}"""
                            .toResponseBody("application/problem+json".toMediaType()),
                    )
                } else {
                    Response.success(
                        ScheduleMutationResponse(
                            baselineLocalDay = LocalDate.of(2026, 12, 9),
                            baselineVersion = "v2",
                            item = sampleDto(id = UUID.fromString("99999999-9999-9999-9999-999999999999"), title = req.title),
                        ),
                    )
                }
            }
            val serverCreatedId = UUID.fromString("99999999-9999-9999-9999-999999999999")
            var currentServerItems = listOf<ScheduleItemDTO>()
            h.scheduleApi.onList = { _, _, _ ->
                Response.success(ScheduleItemListResponse(LocalDate.of(2026, 12, 9), "v2", currentServerItems))
            }

            h.vm.refresh()
            awaitState(h.vm.uiState) { !it.isOffline && it.conflictMutations.size == 1 }

            assertFalse(h.vm.uiState.value.isOffline)
            assertEquals(1, h.vm.uiState.value.conflictMutations.size)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_CONFLICT, h.vm.uiState.value.syncStatesByItemId[created.id])

            currentServerItems = listOf(sampleDto(id = serverCreatedId, title = "离线改名日程"))
            val conflictId = h.vm.uiState.value.conflictMutations.single().id
            h.vm.retryConflict(conflictId, forceAllowOverlap = true)
            awaitState(h.vm.uiState) {
                it.conflictMutations.isEmpty() &&
                    it.pendingSyncCount == 0 &&
                    it.dayItems.any { item -> item.id == serverCreatedId }
            }

            assertTrue(h.vm.uiState.value.conflictMutations.isEmpty())
            assertEquals(0, h.vm.uiState.value.pendingSyncCount)
            assertEquals(serverCreatedId, h.vm.uiState.value.dayItems.single().id)
            assertEquals(CachedScheduleItemEntity.SYNC_STATE_SYNCED, h.vm.uiState.value.syncStatesByItemId[serverCreatedId])

            // 4. Offline delete hides item immediately in UI
            h.connectivity.setOnline(false)
            advanceUntilIdle()
            assertTrue(h.vm.uiState.value.isOffline)
            h.vm.openEditEditor(h.vm.uiState.value.dayItems.single())
            h.vm.deleteEditingItem()
            advanceUntilIdle()

            assertTrue(h.vm.uiState.value.dayItems.isEmpty())
            assertEquals(1, h.vm.uiState.value.pendingSyncCount)
        } finally {
            collectJob.cancel()
            h.close()
        }
    }

    @Test
    fun teamMeetingEditOfflineShowsPromptAndRefreshClearsOfflineReadOnly() = runTest(dispatcher) {
        val h = createHarness(initialOnline = false, name = "vm_team_guard")
        val collectJob = launch { h.vm.uiState.collect() }
        try {
            advanceUntilIdle()
            val teamMeeting = sampleDto(
                id = UUID.fromString("33333333-3333-3333-3333-333333333333"),
                title = "团队同步会",
                meetingProposalId = UUID.fromString("44444444-4444-4444-4444-444444444444"),
            )
            h.vm.openEditEditor(teamMeeting)
            advanceUntilIdle()
            assertNull(h.vm.uiState.value.editor)
            assertEquals("团队会议需联网同步", h.vm.uiState.value.feedback?.message)

            h.connectivity.setOnline(true)
            h.scheduleApi.onList = { _, _, _ ->
                Response.success(ScheduleItemListResponse(LocalDate.of(2026, 12, 9), "v1", listOf(teamMeeting)))
            }
            h.vm.refresh()
            awaitState(h.vm.uiState) { !it.isOffline && it.hasCompleteRange && it.dayItems.size == 1 }

            assertFalse(h.vm.uiState.value.isOffline)
            assertTrue(h.vm.uiState.value.hasCompleteRange)
            assertEquals(1, h.vm.uiState.value.dayItems.size)
        } finally {
            collectJob.cancel()
            h.close()
        }
    }

    private suspend fun awaitState(
        flow: StateFlow<CalendarUiState>,
        predicate: (CalendarUiState) -> Boolean,
    ) {
        val deadline = System.currentTimeMillis() + 5_000L
        while (!predicate(flow.value)) {
            if (System.currentTimeMillis() > deadline) {
                error("Timed out waiting for CalendarUiState predicate; current=${flow.value}")
            }
            dispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }
    }

    private class TestDisplay : CalendarDisplayPreferences {
        override var timeline = false
        override var showEnergy = true
    }

    @Test
    fun dayModeAndEnergySurviveRecreationAndTemporaryNavigation() = runTest(dispatcher) {
        val prefs = TestDisplay()
        val first = createHarness(false, "display_first", prefs)
        try {
            assertEquals(CalendarView.LIST, first.vm.uiState.value.view)
            assertTrue(first.vm.uiState.value.showEnergyOverlay)
            first.vm.toggleEnergyOverlay()
            first.vm.selectView(CalendarView.DAY)
            first.vm.selectView(CalendarView.MONTH)
        } finally { first.close() }
        val second = createHarness(false, "display_second", prefs)
        val job = launch { second.vm.uiState.collect() }
        try {
            assertEquals(CalendarView.DAY, second.vm.uiState.value.view)
            assertFalse(second.vm.uiState.value.showEnergyOverlay)
            advanceUntilIdle()
            assertEquals(CalendarView.DAY, second.vm.uiState.value.view)
            assertFalse(second.vm.uiState.value.showEnergyOverlay)
            second.vm.selectView(CalendarView.LIST)
            second.vm.toggleEnergyOverlay()
            second.vm.openFromWidget(LocalDate.of(2026, 12, 9), null)
        } finally { job.cancel(); second.close() }
        val third = createHarness(false, "display_third", prefs)
        try {
            assertEquals(CalendarView.LIST, third.vm.uiState.value.view)
            assertTrue(third.vm.uiState.value.showEnergyOverlay)
        } finally { third.close() }
    }

    private suspend fun createHarness(initialOnline: Boolean, name: String, display: CalendarDisplayPreferences = TestDisplay(), dated: ((LocalDate) -> LocalDate)? = null): VmHarness {
        val file = tempFolder.newFile("$name.preferences_pb")
        val scope = CoroutineScope(dispatcher + SupervisorJob())
        val ds = PreferenceDataStoreFactory.create(scope = scope, produceFile = { file })
        val prefs = SyncPreferencesStore(ds)
        prefs.saveCachedUserJson(ShixuJson.json.encodeToString(user))

        val tokenStore = InMemoryTokenStore().apply { saveTokens("acc-1", "ref-1") }
        val connectivity = FakeConnectivityObserver(initialOnline = false)
        val authApi = Proxy.newProxyInstance(AuthApi::class.java.classLoader, arrayOf(AuthApi::class.java)) { _, method, _ ->
            if (method.name == "getCurrentUser") Response.success(user) else error("unused ${method.name}")
        } as AuthApi
        val systemApi = Proxy.newProxyInstance(SystemApi::class.java.classLoader, arrayOf(SystemApi::class.java)) { _, _, _ ->
            error("unused")
        } as SystemApi
        val authRepo = AuthRepository(
            authApi = authApi,
            systemApi = systemApi,
            tokenStore = tokenStore,
            syncPreferencesStore = prefs,
            sessionEventBus = SessionEventBus(),
            connectivityObserver = connectivity,
        )
        authRepo.bootstrap()
        connectivity.setOnline(initialOnline)

        val energyApi = Proxy.newProxyInstance(EnergyApi::class.java.classLoader, arrayOf(EnergyApi::class.java)) { _, method, args ->
            when (method.name) {
                "getTodayEnergy" -> Response.success(sampleEnergy(
                    (args?.firstOrNull() as? LocalDate)?.let { dated?.invoke(it) } ?: LocalDate.of(2026, 12, 9)
                ))
                "getEnergyProfile" -> Response.success(
                    EnergyProfileDTO(
                        chronotype = Chronotype.balanced,
                        minRecoveryBufferMin = 15L,
                        preferredFocusWindows = emptyList(),
                        updatedAt = OffsetDateTime.parse("2026-12-09T02:00:00Z"),
                        userId = userId,
                        workEndMinute = 1080L,
                        workStartMinute = 540L,
                    ),
                )
                else -> error("unused ${method.name}")
            }
        } as EnergyApi
        val biometricsApi = Proxy.newProxyInstance(BiometricsApi::class.java.classLoader, arrayOf(BiometricsApi::class.java)) { _, _, _ ->
            error("unused")
        } as BiometricsApi
        val energyRepo = EnergyRepository(energyApi, biometricsApi, prefs) {
            app.shixu.core.data.EnergyScope(userId.toString(), authRepo.sessionEpoch.value,
                LocalDate.parse("2026-12-09"), user.timezone)
        }

        val cachedDao = FakeCachedScheduleDao()
        val mutationDao = FakePendingScheduleMutationDao()
        val scheduleApi = FakeScheduleApi()
        val scheduleRepo = ScheduleRepository(
            scheduleApi = scheduleApi,
            cachedScheduleDao = cachedDao,
            pendingMutationDao = mutationDao,
            syncPreferencesStore = prefs,
            authRepository = authRepo,
            connectivityObserver = connectivity,
            clock = { fixedInstant },
            reconcileAlarms = { _, _ -> },
            cancelAllAlarms = {},
            scheduleOnlineSync = {},
            cancelOnlineSync = {},
        )
        val wsManager = ShixuWebSocketManager(authApi, OkHttpClient(), tokenStore)
        val vm = ScheduleViewModel(
            scheduleRepository = scheduleRepo,
            display = display,
            energyRepository = energyRepo,
            authRepository = authRepo,
            wsManager = wsManager,
            connectivityObserver = connectivity,
            clock = { fixedInstant },
        )
        return VmHarness(vm, connectivity, scheduleApi, scope)
    }

    private class VmHarness(
        val vm: ScheduleViewModel,
        val connectivity: FakeConnectivityObserver,
        val scheduleApi: FakeScheduleApi,
        private val dsScope: CoroutineScope,
    ) {
        fun close() {
            dsScope.cancel()
        }
    }

    private fun sampleEnergy(day: LocalDate) = EnergyTodayResponse(
        computedAt = OffsetDateTime.parse("2026-12-09T03:00:00Z"),
        dataFreshness = DataFreshness.live_wearable,
        diagnostics = EnergySourceDiagnostics(baselineReadyDays = 14L),
        drivers = EnergyDrivers(
            autonomicDeltaScore = 5.0,
            circadianScore = 20.0,
            cognitiveLoadDrainScore = -5.0,
            recoveryBufferBonusScore = 5.0,
            sleepRecoveryScore = 55.0,
            summary = "精力充沛",
        ),
        focusShields = emptyList(),
        hourlyCurve = emptyList(),
        localDay = day,
        score = 80L,
        tier = EnergyTier.peak,
        timezone = "Asia/Shanghai",
    )

    private fun sampleDto(
        id: UUID = UUID.randomUUID(),
        title: String = "日程",
        meetingProposalId: UUID? = null,
    ) = ScheduleItemDTO(
        category = ScheduleCategory.deep_work,
        cognitiveLoad = CognitiveLoad.high,
        createdAt = OffsetDateTime.parse("2026-12-09T01:00:00Z"),
        durationMinutes = 60L,
        endAt = OffsetDateTime.parse("2026-12-09T11:00:00+08:00"),
        flexibility = Flexibility.flexible,
        id = id,
        meetingProposalId = meetingProposalId,
        notes = "",
        reminderMinutes = 10L,
        startAt = OffsetDateTime.parse("2026-12-09T10:00:00+08:00"),
        status = ScheduleStatus.planned,
        title = title,
        updatedAt = OffsetDateTime.parse("2026-12-09T02:00:00Z"),
        userId = userId,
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

        override suspend fun getActiveItems(): List<CachedScheduleItemEntity> = observeActiveItems().first()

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
                list.count { it.userId == userId && it.status == PendingScheduleMutationEntity.STATUS_PENDING }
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

        override suspend fun getById(id: Long): PendingScheduleMutationEntity? = rows.value.firstOrNull { it.id == id }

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
            { _, _, _ ->
                Response.success(ScheduleItemListResponse(LocalDate.of(2026, 12, 9), "v1", emptyList()))
            }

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

        var history: suspend () -> List<RescueSnapshotRecord> = { emptyList() }
        var undoCalls = 0
        val applyKeys = mutableListOf<String>()
        override suspend fun applyRescueOption(rescueApplyRequest: RescueApplyRequest, idempotencyKey: String?): Response<RescueApplyResponse> {
            applyKeys.add(requireNotNull(idempotencyKey))
            throw java.io.IOException("lost response")
        }
        override suspend fun getCaptureCapabilities(): Response<AICaptureCapabilitiesResponse> = error("unused")
        override suspend fun listRescueHistory(limit: Long?, cursor: String?): Response<RescueHistoryResponse> = Response.success(RescueHistoryResponse(history()))
        override suspend fun parseCapture(aiCaptureParseRequest: AICaptureParseRequest): Response<AICaptureParseResponse> = error("unused")
        override suspend fun previewRescueOptions(rescueOptionsRequest: RescueOptionsRequest): Response<RescueOptionsResponse> =
            Response.success(RescueOptionsResponse("v1", rescueOptionsRequest.day, listOf(
                RescueOptionPlan(0, emptyList(), 75, emptyList(), RescueOptionPlan.FatigueRiskLevel.low,
                    true, 0, "hash", 0, true, 0, RescueStrategy.protect_recovery, "推荐")
            )))
        override suspend fun undoRescueSnapshot(rescueUndoRequest: RescueUndoRequest): Response<RescueUndoResponse> {
            undoCalls++
            history = { throw java.io.IOException("offline after undo") }
            return Response.success(RescueUndoResponse(LocalDate.parse("2026-12-09"), "v2", emptyList(),
                rescueUndoRequest.snapshotId, RescueSnapshotStatus.reverted))
        }
    }
}
