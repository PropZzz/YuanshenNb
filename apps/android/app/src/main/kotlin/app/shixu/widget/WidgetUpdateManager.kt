package app.shixu.widget

import android.appwidget.*
import android.app.AlarmManager
import android.app.PendingIntent
import app.shixu.feature.focus.SharedFocusTimer
import android.content.*
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.edit
import androidx.room.InvalidationTracker
import app.shixu.core.network.ShixuWebSocketManager
import app.shixu.core.network.WsEvent
import androidx.work.*
import app.shixu.R
import app.shixu.core.data.*
import app.shixu.core.database.ShixuDatabase
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.ErrorCode
import app.shixu.core.network.ConnectivityObserver
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.UpdateScheduleItemRequest
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.*
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WidgetDependencies {
    fun widgets(): WidgetUpdateManager
}

internal fun Context.widgets() = EntryPointAccessors.fromApplication(applicationContext, WidgetDependencies::class.java).widgets()
internal val Kind.provider: Class<out WidgetProvider> get() = when (this) {
    Kind.Overview -> OverviewWidget::class.java
    Kind.Today -> TodayWidget::class.java
    Kind.Spotlight -> SpotlightWidget::class.java
    Kind.Timeline -> TimelineWidget::class.java
    Kind.Energy -> EnergyWidget::class.java
    Kind.Focus -> FocusWidget::class.java
    Kind.Month -> MonthWidget::class.java
}

@Singleton
class WidgetUpdateManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val timer: SharedFocusTimer,
    private val energy: EnergyRepository,
    private val auth: AuthRepository,
    private val schedules: ScheduleRepository,
    private val workspaces: WorkspaceRepository,
    private val database: ShixuDatabase,
    private val network: ConnectivityObserver,
    private val socket: ShixuWebSocketManager,
    private val clock: () -> Instant,
) {
    private val system get() = AppWidgetManager.getInstance(context)
    private val jobs get() = WorkManager.getInstance(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val events = Channel<Unit>(Channel.CONFLATED)
    private val mutex = Mutex()
    private val gate = Any()
    private val prefs by lazy { WidgetPrefs(context) }
    private val generations by lazy { context.getSharedPreferences("widget_identity", Context.MODE_PRIVATE) }
    private val periodic = "shixu.calendar.periodic"
    @Volatile private var revoked: AppSessionState? = null
    private val state get() = (auth.sessionState.value as? AppSessionState.Authenticated)?.takeUnless { it === revoked }
    private val token get() = state?.let { "${it.user.id}:${generations.getString("session", "initial")}" }
    private val canConnect get() = network.isOnline.value && state?.isOfflineMode == false

    internal fun installed() = Kind.entries.flatMap { kind ->
        system.getAppWidgetIds(ComponentName(context, kind.provider)).map { it to kind }
    }.toMap()

    fun observe() {
        timer.storage = context.getSharedPreferences("shared_focus", Context.MODE_PRIVATE)
        scope.launch {
            // The launcher Chronometer draws seconds locally. Persist only control changes.
            timer.state.map { if (it.isRunning) it.copy(displaySeconds = 0, progress = 0f) else it }
                .distinctUntilChanged().collect {
                    timer.save()
                    if (installed().containsValue(Kind.Focus)) changed()
                }
        }
        scope.launch {
            combine(energy.todayEnergy, energy.isOfflineSnapshot) { value, cached -> value to cached }
                .collect { if (installed().containsValue(Kind.Energy)) changed() }
        }
        auth.onSessionInvalidated {
            timer.clear()
            synchronized(gate) {
                revoked = auth.sessionState.value
                generations.edit { putString("session", UUID.randomUUID().toString()) }
                installed().forEach { (id, _) -> system.updateAppWidget(id, WidgetViews.message(context, id, "登录后查看")) }
            }
            scope.launch { mutex.withLock { prefs.resetDays() } }
        }
        database.invalidationTracker.addObserver(object : InvalidationTracker.Observer("cached_schedule_items") {
            override fun onInvalidated(tables: Set<String>) { changed() }
        })
        scope.launch {
            auth.sessionState.collect {
                if (it !is AppSessionState.Bootstrapping) {
                    changed()
                    if (it is AppSessionState.Authenticated) fetchMonths()
                }
            }
        }
        // The normal WebSocket handler covers the rolling window, but a pinned month may be outside it.
        scope.launch { socket.events.collect { if (it is WsEvent.ScheduleUpdated) fetchMonths() } }
        scope.launch { socket.connectedSignal.collect { fetchMonths() } }
        scope.launch { workspaces.workspaceUpdates.collect { changed(); fetchMonths() } }
        scope.launch { widgetWorkspaceChanges.collect { request(true) } }
        scope.launch { network.isOnline.collect { changed() } }
        scope.launch {
            for (event in events) {
                delay(120)
                runCatching { if (installed().isNotEmpty()) refresh() }.onFailure { failure() }
            }
        }
    }

    private fun changed() { events.trySend(Unit) }
    internal fun request(sync: Boolean = false) {
        val ids = installed()
        if (ids.isEmpty()) {
            jobs.cancelUniqueWork(periodic)
            return
        }
        jobs.enqueueUniquePeriodicWork(periodic, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<WidgetWorker>(30, TimeUnit.MINUTES).build())
        jobs.enqueueUniqueWork("shixu.calendar.update", ExistingWorkPolicy.APPEND_OR_REPLACE,
            OneTimeWorkRequestBuilder<WidgetWorker>().setInputData(workDataOf("sync" to sync)).build())
    }

    internal suspend fun restore() {
        if (auth.sessionState.value is AppSessionState.Bootstrapping) auth.ensureBootstrapped()
    }

    internal suspend fun refresh() = mutex.withLock {
        val ids = installed()
        if (ids.isEmpty() || auth.sessionState.value is AppSessionState.Bootstrapping) return@withLock
        val owner = state?.user
        val session = token
        val zone = owner?.let { runCatching { ZoneId.of(it.timezone) }.getOrNull() } ?: ZoneId.systemDefault()
        val records = owner?.let { schedules.observeCachedRecordsForUser(it.id).first() }.orEmpty()
        val now = clock()
        if (owner != null && ids.containsValue(Kind.Focus)) {
            timer.bind(owner.id, now.toEpochMilli())
            timer.tick(now.toEpochMilli())
            scheduleEnd(timer.state.value.deadlineAtEpochMs)
        }
        var nextTick = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant()
        ids.forEach { (id, kind) ->
            val views = if (owner == null || session == null) WidgetViews.message(context, id, "登录后查看")
            else {
                val options = prefs.read(id)
                val data = project(kind, options, owner.id, records, now, zone)
                if (kind == Kind.Spotlight) data.next?.let { entry ->
                    if (!entry.overdue) {
                        val boundary = (if (entry.live) entry.end else entry.start).toInstant()
                        nextTick = minOf(nextTick, boundary)
                        if (options.countdown || (entry.live && options.progress)) {
                            nextTick = minOf(nextTick, now.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plusSeconds(60))
                        }
                    }
                }
                WidgetViews(context, id, kind, options, data, session, system.getAppWidgetOptions(id), canConnect)
                    .render(timer.state.value, energy.todayEnergy.value?.takeIf { it.localDay == data.today },
                        energy.isOfflineSnapshot.value || !canConnect)
            }
            synchronized(gate) {
                if (token == session && installed()[id] == kind) {
                    system.updateAppWidget(id, views)
                    if (kind in listOf(Kind.Today, Kind.Month, Kind.Timeline) && owner != null) {
                        @Suppress("DEPRECATION")
                        system.notifyAppWidgetViewDataChanged(id, R.id.widget_list)
                    }
                }
            }
        }
        if (ids.containsValue(Kind.Spotlight) && owner != null) {
            // Non-wakeup alarm, independent of the focus timer.
            val tick = PendingIntent.getBroadcast(context, 1,
                Intent(context, WidgetEvents::class.java).setAction("app.shixu.widget.SPOT_TICK"),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, nextTick.toEpochMilli(), tick)
        }
    }

    internal fun failure(instance: Int? = null) {
        installed().keys.filter { instance == null || it == instance }.forEach { id ->
            system.updateAppWidget(id, WidgetViews.message(context, id, "加载失败，点此重试", retry = true))
        }
    }

    // Only the active account and selected instance may supply launcher list rows.
    internal suspend fun list(id: Int, expected: String, key: String): WidgetViews? {
        restore()
        val owner = state?.user ?: return null
        val kind = installed()[id] ?: return null
        val options = prefs.read(id)
        if (token != expected || options.hashCode().toString() != key) return null
        val zone = runCatching { ZoneId.of(owner.timezone) }.getOrDefault(ZoneId.systemDefault())
        val records = schedules.observeCachedRecordsForUser(owner.id).first()
        if (token != expected || options != prefs.read(id)) return null
        return WidgetViews(context, id, kind, options, project(kind, options, owner.id, records, clock(), zone),
            expected, system.getAppWidgetOptions(id), canConnect)
    }

    internal fun valid(id: Int, expected: String, options: Options) =
        token == expected && prefs.read(id) == options

    internal suspend fun select(id: Int, expected: String, date: String?) {
        mutex.withLock {
            if (installed()[id] != Kind.Month || token != expected) return
            val day = date?.let { LocalDate.parse(it) }
            prefs.save(id, prefs.read(id).copy(selected = day?.toString()))
        }
        refresh()
        fetchMonths()
    }

    internal suspend fun configure(id: Int, options: Options) {
        mutex.withLock {
            if (installed().containsKey(id)) prefs.save(id, options.copy(selected = prefs.read(id).selected))
        }
        refresh()
    }

    private fun fetchMonths() {
        if (!canConnect || !installed().containsValue(Kind.Month)) return
        jobs.enqueueUniqueWork("shixu.calendar.month", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<WidgetWorker>().setInputData(workDataOf("months" to true))
                .setInitialDelay(700, TimeUnit.MILLISECONDS).build())
    }

    internal suspend fun syncMonths() {
        val owner = state?.user ?: return
        val session = token
        val zone = runCatching { ZoneId.of(owner.timezone) }.getOrDefault(ZoneId.systemDefault())
        val today = clock().atZone(zone).toLocalDate()
        installed().filterValues { it == Kind.Month }.keys.map {
            prefs.read(it).day(today).withDayOfMonth(1)
        }.distinct().forEach { first ->
            if (!canConnect || token != session) return
            schedules.listCalendarItems(first.atStartOfDay(zone).toOffsetDateTime(),
                first.plusMonths(1).atStartOfDay(zone).toOffsetDateTime())
        }
    }

    private fun scheduleEnd(end: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val pending = PendingIntent.getBroadcast(context, 0,
            Intent(context, WidgetEvents::class.java).setAction("app.shixu.widget.END"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (end == null) alarms.cancel(pending)
        else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pending)
    }

    internal suspend fun control(intent: Intent) {
        val id = intent.getIntExtra("id", -1)
        val owner = state?.user ?: return
        withContext(Dispatchers.Main) {
            if (installed()[id] != Kind.Focus || token != intent.getStringExtra("owner") || timer.busy.value) return@withContext
            val now = clock().toEpochMilli()
            timer.bind(owner.id, now)
            timer.tick(now)
            if (intent.getBooleanExtra("reset", false)) timer.reset()
            else if (timer.state.value.isRunning == intent.getBooleanExtra("running", false)) timer.toggle(now)
            timer.save()
        }
        refresh()
    }

    internal suspend fun update(sync: Boolean) {
        if (installed().isEmpty()) return
        restore()
        refresh()
        if (state != null && installed().containsValue(Kind.Energy)) {
            energy.hydrateFromCache()
            if (canConnect) energy.fetchTodayEnergy()
            refresh()
        }
        if (sync && canConnect) {
            schedules.refreshRollingWindow()
            syncMonths()
        }
    }

    internal fun enqueueCompletion(id: Int, session: String, item: String, version: String) {
        jobs.enqueueUniqueWork("widget.done.$session.$item", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<WidgetWorker>().setInputData(workDataOf(
                "id" to id, "owner" to session, "item" to item, "version" to version
            )).build())
    }

    internal suspend fun complete(input: Data) {
        restore()
        val expected = input.getString("owner") ?: return
        val owner = state?.user ?: return
        if (token != expected || !installed().containsKey(input.getInt("id", -1))) return
        val record = schedules.observeCachedRecordsForUser(owner.id).first()
            .firstOrNull { it.item.id.toString() == input.getString("item") && it.item.userId == owner.id }
        if (token != expected) return
        val item = record?.item
        val patch = UpdateScheduleItemRequest(status = ScheduleStatus.completed)
        val feedback = when {
            record == null || item == null -> "日程已移除"
            item.status == ScheduleStatus.completed -> null
            record.isConflict || item.updatedAt.toString() != input.getString("version") -> "日程已变更，请打开日历核对"
            item.meetingProposalId != null -> when {
                !canConnect -> "团队会议需联网操作"
                schedules.updateItem(item.id, patch, item.updatedAt, refreshAfterSave = false) is ApiResult.Success -> null
                else -> "会议未更新，请在日历中核对"
            }
            else -> when (val result = schedules.updateItemOfflineFirst(item, patch)) {
                is ScheduleWriteResult.Synced -> null
                is ScheduleWriteResult.QueuedOffline -> "已保存到本机，联网后自动同步"
                is ScheduleWriteResult.HttpFailure -> {
                    val error = result.error
                    if (error.httpCode == 404 || error.httpCode == 409) request(sync = true)
                    when {
                        error.problem?.code == ErrorCode.STALE_BASELINE_VERSION -> "日程已变更，刷新后请重新勾选"
                        error.problem?.code == ErrorCode.CONFLICT_SCHEDULE_OVERLAP -> "时间与固定日程或会议重叠"
                        error.httpCode == 401 -> "登录已过期，请打开时序重新登录"
                        error.httpCode == 403 -> "当前账号无权修改这条日程"
                        error.httpCode == 404 -> "找不到这条日程，正在刷新"
                        else -> "勾选失败（${error.httpCode} · ${error.problem?.code?.name ?: "请在日历中核对"}）"
                    }
                }
                is ScheduleWriteResult.UnexpectedFailure -> "完成失败，请稍后重试"
            }
        }
        if (feedback != null && token == expected) withContext(Dispatchers.Main) {
            Toast.makeText(context, feedback, Toast.LENGTH_SHORT).show()
        }
        refresh()
    }
}

class WidgetWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val manager = applicationContext.widgets()
        try {
            when {
                inputData.getString("item") != null -> manager.complete(inputData)
                inputData.getBoolean("months", false) -> { manager.restore(); manager.syncMonths() }
                else -> manager.update(inputData.getBoolean("sync", false))
            }
            Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            manager.failure()
            if (runAttemptCount < 2 && inputData.getString("item") == null) Result.retry() else Result.failure()
        }
    }
}

abstract class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = context.widgets().request(true)
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        context.widgets().request()
    override fun onDeleted(context: Context, ids: IntArray) {
        val prefs = WidgetPrefs(context)
        ids.forEach { prefs.remove(it) }
    }
    override fun onDisabled(context: Context) = context.widgets().request()
    override fun onRestored(context: Context, oldIds: IntArray, newIds: IntArray) {
        val prefs = WidgetPrefs(context)
        oldIds.zip(newIds).forEach { (old, new) -> prefs.save(new, prefs.read(old)); if (new != old) prefs.remove(old) }
    }
}
class OverviewWidget : WidgetProvider()
class TodayWidget : WidgetProvider()
class SpotlightWidget : WidgetProvider()
class TimelineWidget : WidgetProvider()
class MonthWidget : WidgetProvider()
class EnergyWidget : WidgetProvider()
class FocusWidget : WidgetProvider()

class WidgetEvents : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val manager = context.widgets()
        if (intent.action !in listOf("app.shixu.widget.SELECT", "app.shixu.widget.CONTROL", "app.shixu.widget.SPOT_TICK", "app.shixu.widget.END")) {
            manager.request(true)
            return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                withTimeout(7000) {
                    manager.restore()
                    if (intent.action == "app.shixu.widget.END" || intent.action == "app.shixu.widget.SPOT_TICK") manager.refresh()
                    else if (intent.action == "app.shixu.widget.CONTROL") manager.control(intent)
                    else manager.select(intent.getIntExtra("id", -1), intent.getStringExtra("owner").orEmpty(),
                        intent.getStringExtra("date"))
                }
            } catch (_: Exception) { manager.request() } finally { pending.finish() }
        }
    }
}

internal val widgetWorkspaceChanges = kotlinx.coroutines.flow.MutableSharedFlow<java.util.UUID>(extraBufferCapacity = 1)
