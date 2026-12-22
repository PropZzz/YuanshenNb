package app.shixu.feature.focus

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import app.shixu.core.data.*
import app.shixu.core.database.*
import app.shixu.core.datastore.SyncPreferencesStore
import app.shixu.core.network.*
import app.shixu.core.network.generated.apis.*
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import kotlinx.serialization.encodeToString
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import retrofit2.Response
import java.lang.reflect.Proxy
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class FocusViewModelIntegrationTest {
 @get:Rule val temporary = TemporaryFolder()
 private val dispatcher = StandardTestDispatcher()
 private val owner = UUID.randomUUID()
 private val start = Instant.parse("2026-12-11T04:00:13Z")
 private var now = start.minusSeconds(301)
 private val profile = UserProfile(id = owner, displayName = "测试", email = "focus@example.com", timezone = "Asia/Shanghai", themeMode = ThemeMode.light, createdAt = OffsetDateTime.ofInstant(start, ZoneOffset.UTC), updatedAt = OffsetDateTime.ofInstant(start, ZoneOffset.UTC))
 private val item = ScheduleItemDTO(category = ScheduleCategory.deep_work, cognitiveLoad = CognitiveLoad.high, createdAt = profile.createdAt, durationMinutes = 30, endAt = profile.createdAt.plusMinutes(30), flexibility = Flexibility.flexible, id = UUID.randomUUID(), notes = "", reminderMinutes = 0, startAt = profile.createdAt, status = ScheduleStatus.planned, title = "集成专注", updatedAt = profile.updatedAt, userId = owner)
 private val viewModels = ViewModelStore()
 private val dataScope = CoroutineScope(dispatcher + SupervisorJob())
 private val rows = MutableStateFlow(listOf(item.toEntity(start.toEpochMilli())))
 private val pending = mutableListOf<PendingScheduleMutationEntity>()
 private lateinit var auth: AuthRepository
 private lateinit var prefs: FocusPreferencesRepository
 private lateinit var vm: FocusViewModel
 private var requests = 0
 private var saved: UpdateUserPreferencesRequest? = null
 @Before fun setup() { Dispatchers.setMain(dispatcher) }
 @After fun close() { viewModels.clear(); dataScope.cancel(); Dispatchers.resetMain() }
 private inline fun <reified T> fake(noinline handler: (String, Array<out Any?>) -> Any?): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args -> handler(method.name, args ?: emptyArray()) } as T
 private suspend fun initialize(readPreferences: (() -> UpdateUserPreferencesRequest)? = null) {
  val store = SyncPreferencesStore(PreferenceDataStoreFactory.create(scope = dataScope, produceFile = { temporary.newFile("focus.preferences_pb") }))
  store.saveCachedUserJson(ShixuJson.json.encodeToString(profile))
  val tokens = InMemoryTokenStore().apply { saveTokens("access", "refresh") }
  val connectivity = object : ConnectivityObserver { override val isOnline = MutableStateFlow(false); override val onlineRestoredSignal = MutableSharedFlow<Unit>() }
  auth = AuthRepository(fake<AuthApi> { _,_ -> error("unused auth API") }, fake<SystemApi> { _,_ -> error("unused health API") }, tokens, store, SessionEventBus(), connectivity)
  auth.bootstrap()
  val cached = fake<CachedScheduleDao> { name, args -> when (name) {
   "observeActiveItemsForUser" -> rows.map { values -> values.filter { it.userId == args[0] } }
   "getById" -> rows.value.find { it.id == args[0] }
   "getAllForUser" -> rows.value.filter { it.userId == args[0] }
   "upsert" -> { val row = args[0] as CachedScheduleItemEntity; rows.value = rows.value.filter { it.id != row.id } + row; Unit }
   else -> error("unused DAO " + name)
  } }
  val mutations = fake<PendingScheduleMutationDao> { name, args -> when (name) {
   "observePendingCount" -> flowOf(pending.size)
   "getAllForItem", "getPendingForItem" -> pending.filter { it.userId == args[0] && it.localItemId == args[1] }
   "insert" -> { val id = pending.size + 1L; pending.add((args[0] as PendingScheduleMutationEntity).copy(id = id)); id }
   else -> error("unused mutations DAO " + name)
  } }
  val schedule = ScheduleRepository(fake<ScheduleApi> { _,_ -> requests++; error("offline must queue") }, cached, mutations, store, auth, connectivity, { now }, { _,_ -> }, {}, {}, {})
  val focusApi = fake<FocusApi> { name,args ->
   if (name == "updateUserPreferences") saved = args[0] as UpdateUserPreferencesRequest
   val value = if (name == "getUserPreferences" && readPreferences != null) readPreferences() else saved ?: defaultFocusPreferences()
   Response.success(UserPreferencesDTO(value.autoStartNextFocus, value.autoStartScheduledFocus, value.browserNotificationsEnabled, value.defaultFocusMinutes, value.focusLeadNoticeMinutes, value.longBreakInterval, value.longBreakMinutes, value.quietDuringFocus, value.shortBreakMinutes, null, owner))
  }
  prefs = FocusPreferencesRepository(focusApi, auth)
  val energy = EnergyRepository(fake<EnergyApi> { _,_ -> error("unused energy") }, fake<BiometricsApi> { _,_ -> error("unused biometrics") }, store)
  vm = FocusViewModel(energy, schedule, auth, connectivity, { now }, prefs)
  viewModels.put("focus", vm)
 }
 private fun withHarness(block: suspend TestScope.() -> Unit) = runTest(dispatcher) { try { block() } finally { viewModels.clear(); dataScope.cancel() } }
 private fun settle(check: () -> Boolean) {
  repeat(100) { dispatcher.scheduler.runCurrent(); if (check()) return; Thread.sleep(5) }
  assertTrue("state did not settle", check())
 }
 @Test fun realViewModelUsesMeasuredClockAndOfflineQueueThenPauseStaysPaused() = withHarness {
  initialize(); val collect = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
  settle { vm.uiState.value.todayItems.isNotEmpty() }
  now = start.minusSeconds(300); vm.onForegrounded(); settle { vm.uiState.value.upcomingAutoStartPrompt != null }
  assertEquals(300L, vm.uiState.value.upcomingAutoStartPrompt?.remainingSeconds)
  now = start.plusMillis(230); vm.onForegrounded(); settle { vm.uiState.value.timer.isRunning }
  assertEquals(item.id, vm.uiState.value.timer.selectedTaskId); assertEquals(now.toEpochMilli(), vm.uiState.value.timer.startedAtEpochMs)
  assertEquals(1799L, vm.uiState.value.timer.targetSeconds); assertEquals(1, pending.size); assertEquals(0, requests)
  vm.toggleStartPause(); now = start.plusSeconds(15); vm.onForegrounded(); dispatcher.scheduler.runCurrent()
  assertFalse(vm.uiState.value.timer.isRunning); assertEquals(1, pending.size); collect.cancel()
 }
 @Test fun customCountdownStartsAndResetsWithExactDuration() = withHarness {
  initialize()
  backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
  settle { vm.uiState.value.todayItems.isNotEmpty() }
  vm.selectPresetMinutes(37)
  settle { vm.uiState.value.timer.displaySeconds == 2220L }
  vm.toggleStartPause()
  settle { vm.uiState.value.timer.isRunning }
  assertEquals(now.toEpochMilli() + 2220000L, vm.uiState.value.timer.deadlineAtEpochMs)
  vm.resetTimer()
  settle { !vm.uiState.value.timer.isRunning }
  assertEquals(2220L, vm.uiState.value.timer.displaySeconds)
 }
 @Test fun realViewModelSkipsAndProtectsAnUnrelatedRunningTimer() = withHarness {
  initialize(); backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }; settle { vm.uiState.value.todayItems.isNotEmpty() }
  vm.toggleStartPause(); now = start; vm.onForegrounded(); settle { vm.uiState.value.upcomingAutoStartPrompt?.conflict == true }
  assertTrue(vm.uiState.value.timer.isRunning); assertNull(vm.uiState.value.timer.selectedTaskId); assertEquals(0, pending.size)
  vm.skipUpcomingAutoStart(); vm.toggleStartPause(); now = start.plusSeconds(10); vm.onForegrounded(); dispatcher.scheduler.runCurrent()
  assertFalse(vm.uiState.value.timer.isRunning); assertNull(vm.uiState.value.upcomingAutoStartPrompt); assertEquals(0, pending.size)
 }
 @Test fun cloudPreferencesPersistBothFieldsAndAccountLogoutClearsTimerAndPrompt() = withHarness {
  initialize(); backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }; settle { prefs.state.value.loaded }
  assertTrue(prefs.state.value.value.autoStartScheduledFocus); assertEquals(5L, prefs.state.value.value.focusLeadNoticeMinutes)
  prefs.save(prefs.state.value.value.copy(autoStartScheduledFocus = false, focusLeadNoticeMinutes = 30))
  assertEquals(false, saved?.autoStartScheduledFocus); assertEquals(30L, saved?.focusLeadNoticeMinutes)
  prefs.save(prefs.state.value.value.copy(focusLeadNoticeMinutes = 31)); assertEquals(30L, saved?.focusLeadNoticeMinutes)
  now = start.minusSeconds(60); vm.onForegrounded(); settle { vm.uiState.value.upcomingAutoStartPrompt != null }
  var invalidations = 0; auth.onSessionInvalidated { invalidations++ }
  auth.logout(); assertEquals(1, invalidations); settle { vm.uiState.value.upcomingAutoStartPrompt == null && !vm.uiState.value.timer.isRunning }
 }
 @Test fun delayedDisabledCloudPreferencesNeverStartWithUnconfirmedDefaults() = withHarness {
  val requested = CountDownLatch(1); val release = CountDownLatch(1)
  try {
   initialize { requested.countDown(); check(release.await(10, TimeUnit.SECONDS)); defaultFocusPreferences().copy(autoStartScheduledFocus = false) }
   backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
   settle { requested.count == 0L && vm.uiState.value.todayItems.isNotEmpty() }
   assertFalse(prefs.state.value.loaded)
   now = start; vm.onForegrounded()
   settle { vm.uiState.value.upcomingAutoStartPrompt != null || vm.uiState.value.timer.isRunning }
   assertFalse("Unconfirmed defaults must not start a timer", vm.uiState.value.timer.isRunning)
   assertEquals(0, pending.size)
   assertFalse(vm.uiState.value.autoStartScheduledFocus)
   release.countDown(); settle { prefs.state.value.loaded }
   vm.onForegrounded(); dispatcher.scheduler.runCurrent()
   assertFalse(vm.uiState.value.timer.isRunning); assertNotNull(vm.uiState.value.upcomingAutoStartPrompt); assertEquals(0, pending.size)
  } finally { release.countDown() }
 }
 @Test fun failedCloudPreferencesKeepManualPromptWithoutMutatingSchedule() = withHarness {
  initialize { throw IOException("Preference service unavailable") }
  backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect() }
  settle { prefs.state.value.error != null && vm.uiState.value.todayItems.isNotEmpty() }
  assertFalse(prefs.state.value.loaded)
  now = start; vm.onForegrounded()
  settle { vm.uiState.value.upcomingAutoStartPrompt != null || vm.uiState.value.timer.isRunning }
  assertFalse("A failed preference read must not enable automatic start", vm.uiState.value.timer.isRunning)
  assertNotNull(vm.uiState.value.upcomingAutoStartPrompt); assertFalse(vm.uiState.value.autoStartScheduledFocus); assertEquals(0, pending.size)
 }
}
