package app.shixu.visual

import android.app.Application
import android.graphics.Bitmap
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.*
import app.shixu.core.ui.theme.*
import app.shixu.feature.assistant.*
import app.shixu.feature.auth.*
import app.shixu.feature.energy.*
import app.shixu.feature.focus.*
import app.shixu.feature.review.*
import app.shixu.feature.schedule.*
import app.shixu.feature.settings.*
import app.shixu.feature.team.*
import java.io.File
import java.time.*
import java.util.UUID
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "zh-rCN-w412dp-h915dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class V2VisualTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()
    private val out =
        File(System.getProperty("shixu.visualOutputDir", "build/reports/v2-ui/screenshots")).apply {
            mkdirs()
        }

    private var scene by mutableStateOf<(@Composable () -> Unit)?>(null)

    private fun render(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        val next: @Composable () -> Unit = { ShixuTheme(dark) { GlacierAuraBackdrop { content() } } }
        if (scene == null) {
            scene = next
            compose.setContent { scene?.invoke() }
        } else {
            compose.runOnIdle { scene = next }
        }
        captureScreen(name)
    }

    private fun captureScreen(name: String) {
        compose.waitForIdle()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            File(out, name + ".png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun startupLight() = startupSequence(false)
    @Test fun startupDark() = startupSequence(true)

    private fun startupSequence(dark: Boolean) {
        val mode = if (dark) "dark" else "light"
        var loading by mutableStateOf(true)
        render("startup-$mode", dark) {
            StartupTransition(loading) { Text("已就绪") }
        }
        compose.onNodeWithContentDescription("时序").assertExists()
        compose.onNodeWithText("正在打开时序").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("正在打开时序").assertExists()
        captureScreen("startup-slow-$mode")
        compose.runOnIdle { loading = false }
        compose.onNodeWithText("已就绪").assertExists()
        compose.onNodeWithContentDescription("时序").assertDoesNotExist()
    }

    @Test fun startupExtraMotion() = checkFirstFrame(true)
    @Test fun startupExtraReduced() = checkFirstFrame(false)

    private fun checkFirstFrame(motion: Boolean) {
        // Set the animator policy inside the Robolectric VM only.
        val scale = if (motion) 1f else 0f
        val setter = android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
        setter.invoke(null, scale)
        check(android.animation.ValueAnimator.areAnimatorsEnabled() == motion)
        Settings.Global.putFloat(compose.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, scale)
        var loading by mutableStateOf(true)
        var destinationComposed = false
        compose.mainClock.autoAdvance = false
        compose.setContent {
            ShixuTheme(false) {
                StartupTransition(loading) {
                    SideEffect { destinationComposed = true }
                    AuthContent(AuthUiState(), null, {}, {}, {}, {}, {}, {})
                }
            }
        }
        compose.mainClock.advanceTimeBy(48)
        compose.onNodeWithContentDescription("时序").assertExists()
        compose.runOnIdle {
            loading = false
            androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
        }
        compose.mainClock.advanceTimeBy(48)
        compose.runOnIdle { check(destinationComposed) { "Destination was delayed" } }
        compose.onNodeWithText("正在打开时序").assertDoesNotExist()
        if (motion) {
            compose.onNodeWithContentDescription("时序").assertExists()
            compose.mainClock.advanceTimeBy(32)
            captureScreen("startup-transition")
            compose.mainClock.advanceTimeBy(160)
        }
        compose.onNodeWithContentDescription("时序").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(700)
        compose.onNodeWithText("正在打开时序").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("登录账号").assertExists()
    }

    @Test fun startupWarm() {
        render("startup-ready") {
            StartupTransition(false) { AuthContent(AuthUiState(), null, {}, {}, {}, {}, {}, {}) }
        }
        compose.onNodeWithContentDescription("时序").assertDoesNotExist()
        compose.onNodeWithText("正在打开时序").assertDoesNotExist()
        compose.onNodeWithText("登录账号").assertExists()
    }

    @Test
    fun focusIdleLight() =
        render("focus-idle-light") {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("专注", style = MaterialTheme.typography.headlineSmall)
                FocusHeroCard(
                    FocusTimerState(),
                    null,
                    null,
                    emptyList(),
                    ZoneId.of("Asia/Shanghai"),
                    {},
                    {},
                    {},
                    {},
                )
                FocusActionRow(FocusTimerState(), false, {}, {}, {})
            }
        }

    @Test
    fun focusRunningDark() =
        render("focus-running-dark", true) {
            val timer = FocusTimerState(isRunning = true, displaySeconds = 1122, progress = .252f)
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("专注", style = MaterialTheme.typography.headlineSmall)
                FocusHeroCard(
                    timer,
                    null,
                    null,
                    emptyList(),
                    ZoneId.of("Asia/Shanghai"),
                    {},
                    {},
                    {},
                    {},
                )
                FocusActionRow(timer, false, {}, {}, {})
            }
        }

    @Test
    fun authLight() =
        render("auth-light") { AuthContent(AuthUiState(), null, {}, {}, {}, {}, {}, {}) }

    @Test
    fun authDark() =
        render("auth-dark", true) { AuthContent(AuthUiState(), null, {}, {}, {}, {}, {}, {}) }

    @Test
    fun calendarEmptyAction() {
        var creates = 0
        compose.setContent { ShixuTheme(false) { EmptyDayAction { creates++ } } }
        compose.onNodeWithText("新增当天日程").performClick()
        compose.runOnIdle { check(creates == 1) }
    }

    @Test
    fun calendarEmpty() =
        render("calendar-empty-light") {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                CalendarToolbar(
                    CalendarUiState(selectedDay = LocalDate.of(2026, 12, 11)),
                    {},
                    {},
                    {},
                    {},
                    {},
                    {},
                    {},
                )
                EmptyDayAction {}
                Spacer(Modifier.height(12.dp))
                CalendarTimeMap(
                    LocalDate.of(2026, 12, 11),
                    ZoneId.of("Asia/Shanghai"),
                    emptyList(),
                    emptyList(),
                    true,
                    {},
                    Modifier.weight(1f),
                    false,
                    {},
                )
            }
        }

    @Test
    fun teamEmpty() =
        render("team-empty-light") {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("团队", style = MaterialTheme.typography.headlineSmall)
                TeamWindowHero(TeamUiState(), {}, {}, {})
            }
        }

    @Test
    fun primaryButtonRowsAtNarrowWidthsAndLargeText() {
        listOf(320, 360, 390).forEach { width ->
            listOf(1f, 2f).forEach { fontScale ->
                val suffix = "${width}dp-${(fontScale * 100).toInt()}pct"
                render("team-buttons-$suffix") {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Column(Modifier.width(width.dp).padding(8.dp)) {
                            TeamWindowHero(TeamUiState(), {}, {}, {})
                        }
                    }
                }
                render("focus-buttons-$suffix") {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Column(Modifier.width(width.dp).padding(8.dp)) {
                            FocusActionRow(
                                FocusTimerState(isRunning = true, displaySeconds = 420, progress = 0.4f),
                                false,
                                {},
                                {},
                                {},
                            )
                        }
                    }
                }
                render("energy-header-buttons-$suffix") {
                    val density = LocalDensity.current
                    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                        Column(Modifier.width(width.dp).padding(8.dp)) {
                            EnergyHeaderStrip(null, false, {})
                        }
                    }
                }
            }
        }
    }

    // Deterministic fixtures live only in this temporary visual test, never in production UI.
    private val zone = ZoneId.of("Asia/Shanghai")
    private val at = OffsetDateTime.parse("2026-12-11T10:00:00+08:00")

    private fun captureOverlay(name: String, dark: Boolean) {
        compose.waitForIdle()
        compose.runOnIdle {
            val views = android.view.inspector.WindowInspector.getGlobalWindowViews()
            val view = views.last { it.width > 0 && it.height > 0 && it !== compose.activity.window.decorView }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            File(out, name + (if (dark) "-dark.png" else "-light.png")).outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun specimenSchedule() {
        val item = task()
        for (dark in listOf(false, true)) {
            render("schedule-host", dark) { ScheduleDetailSheet(item, zone, null, false, true, {}, {}) }
            compose.onNodeWithText(item.title).assertExists()
            captureOverlay("schedule-detail", dark)
        }
    }

    @Test fun specimenEnergy() {
        for (dark in listOf(false, true)) {
            render("energy-host", dark) { EnergyScoreHero(energy(), false, zone, {}) }
            compose.onNodeWithText("查看分数依据与更新时间").performClick()
            compose.onNodeWithText("返回精力页").assertExists()
            captureOverlay("energy-detail", dark)
            compose.onNodeWithText("返回精力页").performClick()
        }
    }

    @Test fun specimenTasks() {
        val item = task()
        val tasks = listOf(item, task().copy(title = "校对调研提纲"), task().copy(title = "整理协作记录"))
        for (dark in listOf(false, true)) {
            var chosen: UUID? = null
            render("tasks-host", dark) {
                FocusHeroCard(FocusTimerState(), null, item, tasks, zone, {}, {}, { chosen = it }, {})
            }
            compose.onNodeWithText(item.title).performClick()
            captureOverlay("task-menu", dark)
            compose.onNodeWithText(tasks.last().title).performClick()
            check(chosen == tasks.last().id)
        }
    }

    private fun task() =
        ScheduleItemDTO(
            category = ScheduleCategory.deep_work,
            cognitiveLoad = CognitiveLoad.high,
            createdAt = at,
            durationMinutes = 90,
            endAt = at.plusMinutes(90),
            flexibility = Flexibility.flexible,
            id = UUID.randomUUID(),
            notes = "",
            reminderMinutes = 5,
            startAt = at,
            status = ScheduleStatus.planned,
            title = "核心架构评审文档",
            updatedAt = at,
            userId = UUID.randomUUID(),
        )

    @Test
    fun offlineRemovalStaysActionable() {
        val local = app.shixu.core.data.ScheduleRemoval(task(), at.toInstant().toEpochMilli(), 12L)
        val synced = local.copy(item = local.item.copy(id = UUID.randomUUID(), title = "复核设计稿"), pendingId = null)
        var picked: Long? = null
        render("removals-offline") {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                app.shixu.feature.schedule.RemovalPanel(listOf(local, synced), zone, true, null, { picked = it.pendingId }, {})
            }
        }
        compose.onNodeWithText("查看其余 1 条").performClick()
        compose.onNodeWithText("联网后恢复").assertIsNotEnabled()
        compose.runOnIdle {
            val view = compose.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            File(out, "removals-expanded.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
        compose.onNodeWithText("撤销本机删除").performClick()
        check(picked == 12L)
    }

    @Test
    fun expandOverdueInPlace() {
        val tasks = (1..5).map { task().copy(title = "待核对任务 $it") }
        var done: UUID? = null
        render("focus-overdue") {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                app.shixu.feature.focus.OverdueTasks(tasks, zone, false, {}) { done = it.id }
            }
        }
        compose.onNodeWithText("展开其余 2 项").performClick()
        compose.onNodeWithText("待核对任务 5").assertExists()
        compose.onAllNodesWithText("标记完成")[4].performClick()
        check(done == tasks.last().id)
    }

    @Test
    fun undoStorageFailureIsExplicit() {
        var dismissed = false
        render("undo-storage-failure") {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                app.shixu.feature.schedule.UndoStorageNotice { dismissed = true }
            }
        }
        compose.onNodeWithText("云端已删除，本机未保存撤销记录").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        check(dismissed)
    }

    @Test
    fun resumeRechecksReceiptDeadline() {
        val scenario = compose.activityRule.scenario
        val saved = at.toInstant().toEpochMilli()
        var now = saved
        val entry = app.shixu.core.data.ScheduleRemoval(task(), saved)
        var visible by mutableStateOf(true)
        compose.setContent {
            app.shixu.feature.schedule.RemovalExpiryEffect(if (visible) listOf(entry) else emptyList(), { now }) {
                visible = entry.validFor(entry.item.userId, now)
            }
            if (visible) androidx.compose.material3.Text("可恢复")
        }
        compose.onNodeWithText("可恢复").assertExists()
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        now += app.shixu.core.data.UNDO_WINDOW_MS
        scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        compose.onNodeWithText("可恢复").assertDoesNotExist()
    }

    private fun energy() =
        EnergyTodayResponse(
            at,
            DataFreshness.replay_demo,
            EnergySourceDiagnostics(14),
            EnergyDrivers(6.4, 24.0, 8.0, 2.0, 28.0, "视觉测试样本", recentHrvRmssdMs = 64.2, recentRestingHrBpm = 58.0, sleepDurationMinutes = 462),
            listOf(
                FocusShieldWindow(
                    84,
                    at.plusMinutes(90),
                    FocusShieldSource.auto_peak,
                    at.minusMinutes(30),
                )
            ),
            (6..22).map { hour ->
                val score =
                    listOf(35L, 48, 62, 77, 84, 80, 70, 62, 56, 55, 58, 64, 68, 65, 54, 40, 28)[
                        hour - 6]
                HourlyEnergyPoint(
                    at.withHour(hour),
                    score,
                    if (score >= 75) EnergyTier.peak
                    else if (score >= 60) EnergyTier.steady
                    else if (score >= 35) EnergyTier.strained else EnergyTier.depleted,
                )
            },
            at.toLocalDate(),
            84,
            EnergyTier.peak,
            zone.id,
        )

    @Test
    fun energyExplanationIsReachable() {
        compose.setContent { ShixuTheme(false) { EnergyScoreHero(energy(), false, zone, {}) } }
        compose.onNodeWithText("查看分数依据与更新时间").performClick()
        compose.onNodeWithText("已有 14 天基线数据", substring = true).assertExists()
        compose.onNodeWithText("返回精力页").performClick()
        compose.onNodeWithText("返回精力页").assertDoesNotExist()
    }

    @Test
    fun energyLight() =
        render("energy-light") {
            val value = energy()
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EnergyHeaderStrip(value, false, {})
                EnergyScoreHero(value, false, zone, {})
                HourlyEnergyCurveCard(value.hourlyCurve, value.focusShields, zone)
            }
        }

    @Test
    fun energyDark() =
        render("energy-dark", true) {
            val value = energy()
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EnergyHeaderStrip(value, false, {})
                EnergyScoreHero(value, false, zone, {})
                HourlyEnergyCurveCard(value.hourlyCurve, value.focusShields, zone)
            }
        }

    @Test
    fun reviewLight() =
        render("review-light") {
            val dates = (0..6).map { at.toLocalDate().minusDays(4).plusDays(it.toLong()) }
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ReviewCompletionCard(
                    ReviewScheduleSummary(emptyList(), 0, 18, 1200, 18.0 / 21, 3, 21, 1470)
                )
                ReviewEnergyCard(
                    ReviewEnergySummary(
                        79.4,
                        dates.mapIndexed { i, d ->
                            ReviewEnergyDailyPoint(
                                at,
                                DataFreshness.replay_demo,
                                d,
                                listOf(76L, 80, 86, 68, 84, 78, 80)[i],
                                EnergyTier.peak,
                            )
                        },
                        null,
                        null,
                        7,
                    ),
                    ReviewWindow(dates.first(), dates.last()),
                )
            }
        }

    @Test
    fun focusBoundLight() =
        render("focus-bound-light") {
            val value = task()
            val timer = FocusTimerState()
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FocusHeroCard(timer, energy(), value, listOf(value), zone, {}, {}, {}, {})
                FocusActionRow(timer, false, {}, {}, {})
            }
        }

    @Test
    fun focusLargeText() =
        render("focus-large-text") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                Column(
                    Modifier.width(360.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FocusHeroCard(FocusTimerState(), null, null, emptyList(), zone, {}, {}, {}, {})
                }
            }
        }

    @Test
    fun focusFlowLargeText() =
        render("focus-flow-large-text") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f)) {
                Column(
                    Modifier.width(360.dp)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    FocusHeroCard(
                        FocusTimerState(
                            mode = FocusTimerMode.FLOW,
                            isRunning = true,
                            displaySeconds = 7242,
                            progress = .2f,
                        ),
                        null,
                        null,
                        emptyList(),
                        zone,
                        {},
                        {},
                        {},
                        {},
                    )
                }
            }
        }

    @Test
    fun settingsAdaptiveControls() {
        for (width in listOf(320, 390)) for (scale in listOf(1f, 2f)) {
            render("settings-controls-$width-$scale") {
                val density = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(density.density, scale)) {
                    Column(Modifier.width(width.dp).padding(16.dp)) {
                        Column(Modifier.padding(16.dp)) { WorkTimeControl("工作开始", 540L) {} }
                        SettingsFocusPreferenceCard(true, 7, true, false, null) { _, _ -> }
                    }
                }
            }
            for (label in listOf("-30m", "+30m", "提前提示时长", "15分")) {
                val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                val node = compose.onNodeWithText(label, useUnmergedTree = true)
                node
                    .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { it(results) }
                val bounds = node.fetchSemanticsNode().boundsInRoot
                val layout = results.single()
                check(layout.run {
                    lineCount == 1 && !isLineEllipsized(0) && getLineEnd(0) == label.length &&
                        getLineRight(0) - getLineLeft(0) <= bounds.width + 1f &&
                        getLineBottom(0) - getLineTop(0) <= bounds.height + 1f
                }) { "$width/$scale $label bounds=$bounds layout=$layout" }
            }
        }
    }

    @Test
    fun settingsLight() =
        render("settings-light") {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("个人设置", style = MaterialTheme.typography.headlineSmall)
                SettingsIdentityCard(
                    "林知夏",
                    "lin@example.test",
                    zone.id,
                    ThemeMode.light,
                    {},
                    false,
                    {},
                ) {}
                SettingsFocusPreferenceCard(true, 5, true, false, null, { _, _ -> })
            }
        }

    @Test
    fun settingsDark() =
        render("settings-dark", true) {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("个人设置", style = MaterialTheme.typography.headlineSmall)
                SettingsIdentityCard(
                    "林知夏",
                    "lin@example.test",
                    zone.id,
                    ThemeMode.dark,
                    {},
                    false,
                    {},
                ) {}
                SettingsFocusPreferenceCard(true, 7, true, false, null, { _, _ -> })
            }
        }

    @Test
    fun rescueLight() =
        render("rescue-light") {
            val change =
                RescueDiffItem(
                    at.plusDays(1).plusMinutes(90),
                    at.plusDays(1).plusMinutes(30),
                    ScheduleCategory.routine,
                    CognitiveLoad.medium,
                    Flexibility.flexible,
                    DiffOp.move,
                    "test",
                    "测试对比条目",
                    "客户反馈整理",
                    beforeEndAt = at.plusHours(6),
                    beforeStartAt = at.plusHours(5),
                )
            val recovery =
                RescueDiffItem(
                    at.plusHours(6),
                    at.plusHours(5).plusMinutes(30),
                    ScheduleCategory.recovery,
                    CognitiveLoad.low,
                    Flexibility.flexible,
                    DiffOp.create,
                    "test",
                    "测试恢复缓冲",
                    "午后恢复缓冲",
                )
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("日程救援", style = MaterialTheme.typography.headlineSmall)
                RescuePlanCard(
                    RescueOptionPlan(
                        0,
                        listOf(change, recovery),
                        86, emptyList(), RescueOptionPlan.FatigueRiskLevel.low,
                        true,
                        1,
                        "fixture",
                        0, true,
                        30,
                        RescueStrategy.protect_recovery,
                        "保护恢复",
                    ),
                    true,
                    true,
                    zone,
                    {},
                )
                RescuePlanCard(
                    RescueOptionPlan(
                        0,
                        listOf(change),
                        78, emptyList(), RescueOptionPlan.FatigueRiskLevel.moderate,
                        true,
                        1,
                        "fixture2",
                        0, false,
                        0,
                        RescueStrategy.protect_deadline,
                        "保持今日任务全部完成",
                    ),
                    false,
                    false,
                    zone,
                    {},
                )
            }
        }

    @Test
    fun assistantDark() =
        render("assistant-proposal-dark", true) {
            val item = task()
            val proposal =
                AssistantActionProposal(
                    emptyList(),
                    UUID.randomUUID(),
                    AssistantActionProposal.Kind.update_schedule,
                    AssistantActionProposal.Status.pending,
                    "已核对日程，确认后更新安排。",
                    item = item,
                    update =
                        UpdateScheduleItemRequest(
                            startAt = item.startAt.plusDays(1),
                            endAt = item.endAt.plusDays(1),
                        ),
                )
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("AI 调度助手", style = MaterialTheme.typography.headlineSmall)
                AssistantProposalCard(
                    proposal,
                    null,
                    null,
                    false,
                    false,
                    zone,
                    emptyMap(),
                    false,
                    {},
                    {},
                    {},
                    { _, _ -> },
                    {},
                )
            }
        }

    @Test
    @OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)
    fun curveScrubbingChangesSelectedData() {
        val value = energy()
        render("curve-interaction") {
            Column(Modifier.fillMaxSize().padding(16.dp)) {
                HourlyEnergyCurveCard(value.hourlyCurve, value.focusShields, zone)
            }
        }
        compose.onNodeWithContentDescription("22 点，精力 28 分").performTouchInput {
            click(androidx.compose.ui.geometry.Offset(8f, center.y))
        }
        compose.onNodeWithText("06:00 · 35 分").assertExists()
        val chart = compose.onNodeWithContentDescription("6 点，精力 35 分")
        chart.performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        chart.performKeyInput { pressKey(androidx.compose.ui.input.key.Key.MoveEnd) }
        compose.onNodeWithText("22:00 · 28 分").assertExists()
    }

    @Test
    fun reminderPillsUseExistingSaveValues() {
        var saved: Long? = null
        compose.setContent {
            ShixuTheme {
                SettingsFocusPreferenceCard(
                    true,
                    7,
                    true,
                    false,
                    null,
                    { _, minutes -> saved = minutes },
                )
            }
        }
        compose.onNodeWithText("10分").performClick()
        org.junit.Assert.assertEquals(10L, saved)
    }

    @Test
    fun selectorCanChooseFreeFocus() {
        val item = task()
        var chosen: UUID? = item.id
        compose.setContent {
            ShixuTheme {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    FocusHeroCard(
                        FocusTimerState(),
                        null,
                        item,
                        listOf(item),
                        zone,
                        {},
                        {},
                        { chosen = it },
                        {},
                    )
                }
            }
        }
        compose.onNodeWithText(item.title).performClick()
        compose.onNodeWithText("自由专注").performClick()
        org.junit.Assert.assertNull(chosen)
    }
}
