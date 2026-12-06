package app.shixu.feature.assistant

import android.content.Intent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.shixu.feature.capture.QuickCaptureActivity
import app.shixu.core.ui.components.WorkbenchCard

@Composable
fun AssistantSettingsCard() {
    val context = LocalContext.current
    WorkbenchCard {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("AI 模型与 API 调配", style = MaterialTheme.typography.titleMedium)
            Text("管理个人 Gemini、OpenAI、通义千问等配置，测试连接并选择当前模型。", style = MaterialTheme.typography.bodySmall)
            Button(onClick = { context.startActivity(Intent(context, QuickCaptureActivity::class.java).putExtra(QuickCaptureActivity.EXTRA_OPEN_PROVIDERS, true)) }, modifier = Modifier.fillMaxWidth()) { Text("管理模型 API") }
        }
    }
}
