package app.shixu.feature.assistant

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.feature.capture.QuickCaptureActivity

@Composable
fun AssistantSettingsCard(embedded: Boolean = false) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val content: @Composable () -> Unit = {
        Column(
            modifier = if (embedded) Modifier.fillMaxWidth() else Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("智能助手设置", style = MaterialTheme.typography.titleSmall)
            Text(
                "选择或管理智能助手服务。",
                style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant,
            )
            Button(
                onClick = {
                    context.startActivity(
                        Intent(context, QuickCaptureActivity::class.java)
                            .putExtra(QuickCaptureActivity.EXTRA_OPEN_PROVIDERS, true),
                    )
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.primary,
                    contentColor = colors.onPrimary,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("配置助手")
            }
        }
    }
    if (embedded) {
        content()
    } else {
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            strong = false,
            elevation = 3.dp,
        ) {
            content()
        }
    }
}
