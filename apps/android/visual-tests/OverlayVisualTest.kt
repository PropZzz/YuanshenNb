package app.shixu.visual

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertExists
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.GlacierAuraBackdrop
import app.shixu.core.ui.components.GlacierDropdownMenu
import app.shixu.core.ui.theme.ShixuTheme
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34], qualifiers = "zh-rCN-w412dp-h915dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayVisualTest {
    @get:Rule val compose = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test
    fun glassMenuFitsPhoneWidthsInBothThemesAndLargeText() {
        val output = File(System.getProperty("shixu.visualOutputDir", "build/reports/v2-ui/screenshots"))
        output.mkdirs()
        for (dark in listOf(false, true)) {
            for (width in listOf(320, 360, 412)) {
                for (fontScale in listOf(1f, 1.6f)) {
                    compose.setContent {
                        ShixuTheme(dark) {
                            GlacierAuraBackdrop {
                                val density = LocalDensity.current
                                CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                                    Column(
                                        Modifier.fillMaxSize().padding(20.dp).width(width.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Text("日历操作", style = MaterialTheme.typography.titleMedium)
                                        GlacierDropdownMenu(expanded = true, onDismissRequest = {}) {
                                            listOf("查看日期", "创建日程", "紧急救援").forEach { label ->
                                                DropdownMenuItem(text = { Text(label) }, onClick = {})
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    compose.waitForIdle()
                    compose.onNodeWithText("创建日程").assertExists()
                    compose.runOnIdle {
                        val view = compose.activity.window.decorView
                        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                        view.draw(android.graphics.Canvas(bitmap))
                        val name = "glass-menu-${if (dark) "dark" else "light"}-${width}dp-${fontScale}x.png"
                        File(output, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
            }
        }
    }
}
