package app.shixu.feature.assistant

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import app.shixu.core.ui.components.GlacierChoicePill

internal val assistantHabitExamples = listOf("午休 12:30–14:00 不排会", "21:00 后不排高脑力任务", "任务间至少留 15 分钟缓冲")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantPreferencesContent(state: AssistantState, viewModel: AssistantViewModel) {
    var habit by remember(state.account?.key) { mutableStateOf("") }
    val preferences = state.preferences
    val habits = preferences?.schedulingHabits.orEmpty()
    val busy = state.preferencesBusy || state.loading || preferences == null
    LaunchedEffect(habits) { if (habit.trim().isNotBlank() && habit.trim() in habits) habit = "" }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("偏好设置", style = MaterialTheme.typography.titleMedium)
        Text("助手安排日程时会优先参考这些习惯。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (preferences == null) {
            Text("暂未加载排程偏好，请刷新后重试。", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = viewModel::refresh, enabled = !state.loading) { Text("重新加载") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            assistantHabitExamples.filterNot { it in habits }.forEach { example ->
                GlacierChoicePill(
                    label = example,
                    selected = false,
                    enabled = !busy && habits.size < 8,
                    onClick = { viewModel.savePreferences(habits + example, preferences?.voiceAutoSend == true) },
                )
            }
        }
        habits.forEachIndexed { index, text ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { viewModel.savePreferences(habits.filterIndexed { i, _ -> i != index }, preferences?.voiceAutoSend == true) }, enabled = !busy) { Icon(Icons.Outlined.Close, "删除习惯：$text") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(
                habit,
                { habit = it },
                Modifier.weight(1f),
                label = { Text("添加习惯（${habits.size}/8）") },
                enabled = !busy && habits.size < 8,
                maxLines = 2,
                supportingText = { Text("每条最多 80 字") },
                shape = SecondaryFieldShape,
                colors = secondaryFieldColors(),
            )
            TextButton(onClick = {
                val clean = habit.trim()
                if (clean.isNotBlank() && clean.codePointCount(0, clean.length) <= 80) { viewModel.savePreferences(habits + clean, preferences?.voiceAutoSend == true) }
                else viewModel.reportError("每条习惯请填写 1–80 字")
            }, enabled = !busy && habits.size < 8 && habit.isNotBlank()) { Text("添加") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("语音录完自动发送", style = MaterialTheme.typography.titleSmall)
                Text("录音结束后直接发送，日程仍需你确认。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(preferences?.voiceAutoSend == true, { viewModel.savePreferences(habits, it) }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "语音录完自动发送" })
        }
        if (state.preferencesBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantQuickSetup(state: AssistantState, viewModel: AssistantViewModel, onAdvanced: () -> Unit) {
    val busy = state.providerBusy || state.loading || state.sending || state.recording
    val form = state.form
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("两步开启智能助手", style = MaterialTheme.typography.titleMedium)
        Text("① 选择一个服务商", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(ProviderPreset.GEMINI, ProviderPreset.DASHSCOPE, ProviderPreset.DEEPSEEK, ProviderPreset.OPENAI).forEach { preset ->
                GlacierChoicePill(
                    label = preset.label,
                    selected = form.name == preset.label,
                    enabled = !busy,
                    onClick = { viewModel.updateForm { it.withPreset(preset) } },
                )
            }
        }
        Text("② 填写访问密钥，测试通过后即可使用", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        OutlinedTextField(
            form.apiKey,
            { value -> viewModel.updateForm { it.copy(apiKey = value) } },
            Modifier.fillMaxWidth(),
            label = { Text("访问密钥") },
            singleLine = true,
            enabled = !busy,
            visualTransformation = PasswordVisualTransformation(),
            shape = SecondaryFieldShape,
            colors = secondaryFieldColors(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = viewModel::testAndEnableProvider,
                enabled = !busy && form.name.isNotBlank() && form.apiKey.isNotBlank(),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            ) { Text(if (state.providerBusy) "正在测试…" else "测试并启用") }
            TextButton(onClick = onAdvanced, enabled = !busy) { Text("更多设置") }
        }
        Text("密钥将加密保存，随时可在助手设置中修改。", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
    }
}
