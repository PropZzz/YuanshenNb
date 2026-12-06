package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.AIProviderConfigDTO
import app.shixu.core.network.generated.models.AIProviderListResponse

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantProviderContent(state: AssistantState, viewModel: AssistantViewModel, modifier: Modifier = Modifier) {
    val form = state.form
    val busy = state.providerBusy || state.sending || state.executing != null || state.recording
    val profiles = state.providers?.items.orEmpty()
    var deleting by remember(state.account?.key) { mutableStateOf<AIProviderConfigDTO?>(null) }
    var editing by remember(state.account?.key) { mutableStateOf(false) }
    val showForm = editing
    var showKey by remember(state.account?.key, form.editingId, showForm) { mutableStateOf(false) }
    var showAsrKey by remember(state.account?.key, form.editingId, showForm) { mutableStateOf(false) }
    var showAsr by remember(state.account?.key, form.editingId, showForm) { mutableStateOf(false) }
    LaunchedEffect(showForm, state.account?.key) { viewModel.setProviderFormEditing(showForm) }
    DisposableEffect(Unit) { onDispose { viewModel.setProviderFormEditing(false); viewModel.clearProviderSecrets() } }
    LazyColumn(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(when (state.providers?.configSource) {
                AIProviderListResponse.ConfigSource.user_profile -> "当前使用个人配置"
                AIProviderListResponse.ConfigSource.system_default -> "当前使用系统默认"
                else -> "尚未启用模型"
            }, style = MaterialTheme.typography.titleMedium)
            Text("密钥经服务端加密保存，仅返回脱敏掩码。", style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = { viewModel.activateProvider(null) }, enabled = !busy) { Text(if (state.providers?.systemDefaultAvailable == true) "切回系统默认" else "使用系统默认（当前未配置）") }
        }
        if (profiles.isEmpty() && state.providers != null && !showForm) item {
            AssistantQuickSetup(state, viewModel) { editing = true }
        }
        item { AssistantPreferencesContent(state, viewModel) }
        profiles.forEach { profile -> item(key = profile.id) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("${profile.name}${if (profile.isActive) " · 已启用" else ""}", style = MaterialTheme.typography.titleMedium)
                    Text(profile.model, style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val asr = profile.asrBaseUrl.isNotBlank() && profile.asrModel.isNotBlank()
                        if (profile.supportsVision) ProviderCapability("图文")
                        if (profile.supportsAudio) ProviderCapability("语音")
                        if (asr) ProviderCapability("ASR")
                        if (!profile.supportsVision && !profile.supportsAudio && !asr) ProviderCapability("纯文本")
                    }
                    Text("${profile.baseUrl}\nKey ${profile.apiKeyMask}", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Button(onClick = { viewModel.activateProvider(profile.id) }, enabled = !busy && !profile.isActive) { Text("启用") }
                        TextButton(onClick = { viewModel.editProvider(profile); editing = true; showKey = false; showAsrKey = false; showAsr = false }, enabled = !busy) { Text("编辑") }
                        TextButton(onClick = { viewModel.testProvider(profile.id) }, enabled = !busy) { Text("测试") }
                        TextButton(onClick = { deleting = profile }, enabled = !busy) { Text("删除") }
                    }
                }
            }
        } }
        item {
            OutlinedButton(onClick = { viewModel.editProvider(null); editing = true; showKey = false; showAsrKey = false; showAsr = false }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("添加模型配置")
            }
        }
        if (showForm) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (form.editingId == null) "添加模型配置" else "编辑模型配置", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    if (profiles.isNotEmpty()) TextButton(onClick = { editing = false; viewModel.clearProviderSecrets(); showKey = false; showAsrKey = false }, enabled = !busy) { Text("收起表单") }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp)) { ProviderPreset.entries.forEach { preset ->
                    SuggestionChip(onClick = { viewModel.updateForm { it.withPreset(preset) }; showKey = false; showAsrKey = false; showAsr = false }, enabled = !busy, label = { Text(preset.label) })
                } }
                Text("预设是可编辑示例，请填写账户可用模型；火山方舟需填写模型或推理接入点 ID。", style = MaterialTheme.typography.bodySmall)
            }
            item { ProviderField("配置名称", form.name, busy) { text -> viewModel.updateForm { it.copy(name = text) } } }
            item { ProviderField("Base URL", form.baseUrl, busy) { text -> viewModel.updateForm { it.copy(baseUrl = text) } } }
            item { ProviderField("模型 / 接入点 ID", form.model, busy) { text -> viewModel.updateForm { it.copy(model = text) } } }
            item {
                Text("协议：${if (form.providerKind == "gemini") "Gemini 原生" else "OpenAI 兼容"}", style = MaterialTheme.typography.bodySmall)
                ProviderSecretField(if (form.editingId == null) "API Key" else "API Key（留空保留 ${form.keyMask}）", form.apiKey, busy, showKey, { showKey = !showKey }) { text -> viewModel.updateForm { it.copy(apiKey = text) } }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("支持图片", Modifier.weight(1f)); Switch(form.supportsVision, { enabled -> viewModel.updateForm { it.copy(supportsVision = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "支持图片" }) } }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("支持原生音频", Modifier.weight(1f)); Switch(form.supportsAudio, { enabled -> viewModel.updateForm { it.copy(supportsAudio = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "支持原生音频" }) } }
            item {
                TextButton(onClick = { showAsr = !showAsr; showAsrKey = false }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text("${if (showAsr) "收起" else "展开"}独立语音转写 ASR（可选）", Modifier.weight(1f))
                    Icon(if (showAsr) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                }
                if (!showAsr && form.asrBaseUrl.isNotBlank()) Text("已保存独立 ASR，展开可修改。", style = MaterialTheme.typography.bodySmall)
            }
            if (showAsr) {
                item { Text("兼容 OpenAI /audio/transcriptions。手机录音为 M4A，原生模型只收 WAV/MP3 时需要独立 ASR。", style = MaterialTheme.typography.bodySmall) }
                item { ProviderField("ASR Base URL", form.asrBaseUrl, busy) { text -> viewModel.updateForm { it.copy(asrBaseUrl = text) } } }
                item { ProviderField("ASR 模型", form.asrModel, busy) { text -> viewModel.updateForm { it.copy(asrModel = text) } } }
                item { ProviderSecretField("ASR API Key${form.asrKeyMask.takeIf { it.isNotBlank() }?.let { "（留空保留 $it）" }.orEmpty()}", form.asrApiKey, busy, showAsrKey, { showAsrKey = !showAsrKey }) { text -> viewModel.updateForm { it.copy(asrApiKey = text) } } }
            }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(form.activate, { enabled -> viewModel.updateForm { it.copy(activate = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "保存后启用此配置" }); Text("保存后启用此配置") } }
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showKey = false; showAsrKey = false; viewModel.saveProvider() }, enabled = !busy) { Text("保存配置") }
                    OutlinedButton(onClick = { viewModel.testProvider() }, enabled = !busy) { Text("测试此表单") }
                }
                if (form.editingId != null && form.apiKey.isBlank()) Text("测试表单时会在服务端保留已保存的密钥。", style = MaterialTheme.typography.bodySmall)
            }
        }
        item {
            if (state.providerBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.testResult?.let { result -> Text(if (result.ok) "连接成功 · ${result.latencyMs} ms · ${result.resolvedModel}" else "连接失败：${result.errorMessage}", color = if (result.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
        }
    }
    deleting?.let { profile -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("删除 ${profile.name}？") }, text = { Text("此配置及其加密密钥将被删除，已启用时回退系统默认。") }, confirmButton = { TextButton(onClick = { deleting = null; viewModel.deleteProvider(profile.id) }) { Text("删除配置") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("保留") } }) }
}

@Composable
private fun ProviderCapability(label: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, shape = MaterialTheme.shapes.extraLarge) { Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall) }
}

@Composable
private fun ProviderField(label: String, value: String, busy: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, enabled = !busy, modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun ProviderSecretField(label: String, value: String, busy: Boolean, visible: Boolean, onToggle: () -> Unit, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, enabled = !busy, modifier = Modifier.fillMaxWidth(), singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { IconButton(onClick = onToggle, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "隐藏本次输入的密钥" else "显示本次输入的密钥") } })
}
