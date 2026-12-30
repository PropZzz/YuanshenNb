package app.shixu.visual

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.GlacierAuraBackdrop
import app.shixu.core.ui.theme.ShixuTheme
import app.shixu.feature.schedule.CalendarToolbar
import app.shixu.feature.schedule.CalendarUiState
import java.io.File
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayVisualTest {
    // A popup receives system density from its own window. Configure it before activity launch.
    @get:Rule(order = 0)
    val fontRule = object : org.junit.rules.TestWatcher() {
        override fun starting(description: org.junit.runner.Description) {
            RuntimeEnvironment.setFontScale(if (description.methodName.endsWith("Large")) 1.6f else 1f)
        }
        override fun finished(description: org.junit.runner.Description) {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @get:Rule(order = 1) val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test @Config(qualifiers = "zh-rCN-w320dp-h760dp-320dpi")
    fun compactMenu() = menu(320, 1f)

    @Test @Config(qualifiers = "zh-rCN-w320dp-h760dp-320dpi")
    fun compactMenuLarge() = menu(320, 1.6f)

    @Test @Config(qualifiers = "zh-rCN-w360dp-h800dp-320dpi")
    fun regularMenu() = menu(360, 1f)

    @Test @Config(qualifiers = "zh-rCN-w360dp-h800dp-320dpi")
    fun regularMenuLarge() = menu(360, 1.6f)

    @Test @Config(qualifiers = "zh-rCN-w412dp-h915dp-420dpi")
    fun wideMenu() = menu(412, 1f)

    @Test @Config(qualifiers = "zh-rCN-w412dp-h915dp-420dpi")
    fun wideMenuLarge() = menu(412, 1.6f)

    private fun menu(width: Int, scale: Float) {
        val output = File(System.getProperty("shixu.visualOutputDir") ?: "build/reports/v2-ui/screenshots")
        output.mkdirs()
        val mode = mutableStateOf(false)
        var imports = 0
        val day = LocalDate.of(2026, 12, 11)
        compose.setContent {
            val dark = mode.value
            ShixuTheme(dark) {
                GlacierAuraBackdrop {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale)) {
                        Box(Modifier.fillMaxSize().padding(12.dp)) {
                            CalendarToolbar(
                                CalendarUiState(selectedDay = day, today = day),
                                {}, {}, {}, {}, {}, { imports++ }, {}, {},
                            )
                        }
                    }
                }
            }
        }
        for (dark in listOf(false, true)) {
            compose.runOnIdle { mode.value = dark }
            val before = imports
            compose.onNodeWithContentDescription("更多日程操作").assertIsDisplayed().performClick()
            val label = compose.onNodeWithText("紧急救援", useUnmergedTree = true).assertIsDisplayed()
            val metrics = compose.activity.resources.displayMetrics
            val textWidth = label.fetchSemanticsNode().boundsInWindow.width / metrics.density
            check(if (scale > 1f) textWidth > 68 else textWidth < 68) { "Unexpected menu label width: $textWidth dp" }
            compose.onNodeWithText("导入日程").assertIsDisplayed()
            compose.onNodeWithText("与 AI 讨论当天安排").assertIsDisplayed()
            compose.runOnIdle {
                val root = compose.activity.window.decorView
                val popup = WindowInspector.getGlobalWindowViews().last { it !== root && it.isShown }
                val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                root.draw(canvas)
                val xy = IntArray(2)
                popup.getLocationOnScreen(xy)
                canvas.translate(xy[0].toFloat(), xy[1].toFloat())
                popup.draw(canvas)
                val name = "glass-menu-${if (dark) "dark" else "light"}-${width}dp-${scale}x.png"
                File(output, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            compose.onNodeWithText("导入日程").performClick()
            compose.onNodeWithText("导入日程").assertDoesNotExist()
            compose.runOnIdle { check(imports == before + 1) }
        }
    }
}
