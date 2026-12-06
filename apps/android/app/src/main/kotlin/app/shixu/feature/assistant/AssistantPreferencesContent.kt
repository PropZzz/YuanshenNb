package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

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
        HorizontalDivider()
        Text("我的排程习惯", style = MaterialTheme.typography.titleMedium)
        Text("只作为助手建议时的偏好，冲突和精力仍由服务端核对。", style = MaterialTheme.typography.bodySmall)
        if (preferences == null) {
            Text("暂未加载排程偏好，请刷新后重试。", style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = viewModel::refresh, enabled = !state.loading) { Text("重新加载偏好") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            assistantHabitExamples.filterNot { it in habits }.forEach { example ->
                SuggestionChip(onClick = { viewModel.savePreferences(habits + example, preferences?.voiceAutoSend == true) }, label = { Text(example) }, enabled = !busy && habits.size < 8)
            }
        }
        habits.forEachIndexed { index, text ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                IconButton(onClick = { viewModel.savePreferences(habits.filterIndexed { i, _ -> i != index }, preferences?.voiceAutoSend == true) }, enabled = !busy) { Icon(Icons.Outlined.Close, "删除习惯：$text") }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(habit, { habit = it }, Modifier.weight(1f), label = { Text("添加习惯（${habits.size}/8）") }, enabled = !busy && habits.size < 8, maxLines = 2, supportingText = { Text("每条最多 80 字") })
            TextButton(onClick = {
                val clean = habit.trim()
                if (clean.isNotBlank() && clean.codePointCount(0, clean.length) <= 80) { viewModel.savePreferences(habits + clean, preferences?.voiceAutoSend == true) }
                else viewModel.reportError("每条习惯请填写 1–80 字")
            }, enabled = !busy && habits.size < 8 && habit.isNotBlank()) { Text("添加") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("语音录完自动发送", style = MaterialTheme.typography.titleSmall)
                Text("录音结束后直接发送，日程仍需你确认。", style = MaterialTheme.typography.bodySmall)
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
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("两步开始安排", style = MaterialTheme.typography.titleMedium)
        Text("① 选一个你已有 API Key 的服务商", style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(ProviderPreset.GEMINI, ProviderPreset.DASHSCOPE, ProviderPreset.DEEPSEEK, ProviderPreset.OPENAI).forEach { preset ->
                FilterChip(form.name == preset.label, { viewModel.updateForm { it.withPreset(preset) } }, enabled = !busy, label = { Text(preset.label) })
            }
        }
        Text("② 粘贴 API Key，测试通过后启用", style = MaterialTheme.typography.bodySmall)
        OutlinedTextField(form.apiKey, { value -> viewModel.updateForm { it.copy(apiKey = value) } }, Modifier.fillMaxWidth(), label = { Text("API Key") }, singleLine = true, enabled = !busy, visualTransformation = PasswordVisualTransformation())
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = viewModel::testAndEnableProvider, enabled = !busy && form.name.isNotBlank() && form.apiKey.isNotBlank()) { Text(if (state.providerBusy) "正在测试…" else "测试并启用") }
            TextButton(onClick = onAdvanced, enabled = !busy) { Text("高级设置") }
        }
        Text("密钥加密保存；协议、模型及独立 ASR 可在高级设置中调整。", style = MaterialTheme.typography.labelSmall)
    }
}
