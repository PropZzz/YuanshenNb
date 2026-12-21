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

    private fun render(name: String, dark: Boolean = false, content: @Composable () -> Unit) {
        Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        compose.setContent { ShixuTheme(dark) { GlacierAuraBackdrop { content() } } }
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
                TeamWindowHero(TeamUiState(), {}, {})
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
                            TeamWindowHero(TeamUiState(), {}, {})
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

    private fun energy() =
        EnergyTodayResponse(
            at,
            DataFreshness.replay_demo,
            EnergySourceDiagnostics(14),
            EnergyDrivers(6.4, 24.0, 8.0, 2.0, 28.0, "视觉测试样本", 64.2, 58.0, 462),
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
                    at.plusHours(6),
                    at.plusHours(5),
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
                        true,
                        1,
                        "fixture",
                        0,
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
                        true,
                        1,
                        "fixture2",
                        0,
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
