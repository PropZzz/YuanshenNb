package app.shixu.feature.assistant


import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.GlacierDropdownMenu

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantProviderContent(state: AssistantState, viewModel: AssistantViewModel, modifier: Modifier = Modifier) {
    val form = state.form
    val busy = state.providerBusy || state.sending || state.executing != null || state.recording
    val profiles = state.providers?.items.orEmpty()
    val colors = MaterialTheme.colorScheme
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
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("助手配置", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = when (state.providers?.configSource) {
                            AIProviderListResponse.ConfigSource.user_profile -> "当前使用你的专属配置"
                            AIProviderListResponse.ConfigSource.system_default -> "当前使用默认服务"
                            else -> "尚未启用助手服务"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                    OutlinedButton(
                        onClick = { viewModel.activateProvider(null) },
                        enabled = !busy && state.providers?.systemDefaultAvailable == true,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (state.providers?.systemDefaultAvailable == true) "切回默认服务" else "使用默认服务（未配置）",
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
            }
        }
        if (profiles.isEmpty() && state.providers != null && !showForm) item {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Box(Modifier.padding(14.dp)) {
                    AssistantQuickSetup(state, viewModel) { editing = true }
                }
            }
        }
        item {
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Box(Modifier.padding(14.dp)) {
                    AssistantPreferencesContent(state, viewModel)
                }
            }
        }
        if (profiles.isNotEmpty()) {
            item { Text("已保存服务", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(horizontal = 2.dp)) }
        }
        profiles.forEach { profile ->
            item(key = profile.id) {
                var moreMenuOpen by remember(profile.id) { mutableStateOf(false) }
                LiquidGlassSurface(
                    shape = RoundedCornerShape(20.dp),
                    strong = profile.isActive,
                    prismEdge = profile.isActive,
                    elevation = 2.dp,
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(profile.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            val capsText = listOfNotNull(
                                "图文".takeIf { profile.supportsVision },
                                "语音".takeIf { profile.supportsAudio || (profile.asrBaseUrl.isNotBlank() && profile.asrModel.isNotBlank()) },
                            ).joinToString(" · ").ifBlank { "文字" }
                            ProviderCapability(capsText)
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { viewModel.activateProvider(profile.id) },
                                enabled = !busy && !profile.isActive,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                            ) { Text(if (profile.isActive) "使用中" else "启用", maxLines = 1, softWrap = false) }
                            OutlinedButton(
                                onClick = { viewModel.editProvider(profile); editing = true; showKey = false; showAsrKey = false; showAsr = false },
                                enabled = !busy,
                                shape = CircleShape,
                            ) { Text("编辑", maxLines = 1, softWrap = false) }
                            Box {
                                OutlinedButton(
                                    onClick = { moreMenuOpen = true },
                                    enabled = !busy,
                                    shape = CircleShape,
                                ) { Text("更多", maxLines = 1, softWrap = false) }
                                GlacierDropdownMenu(expanded = moreMenuOpen, onDismissRequest = { moreMenuOpen = false }) {
                                    DropdownMenuItem(
                                        text = { Text("测试连接") },
                                        onClick = { moreMenuOpen = false; viewModel.testProvider(profile.id) },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("删除", color = colors.error) },
                                        onClick = { moreMenuOpen = false; deleting = profile },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = { viewModel.editProvider(null); editing = true; showKey = false; showAsrKey = false; showAsr = false }, enabled = !busy, shape = CircleShape, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Outlined.Add, contentDescription = null); Spacer(Modifier.width(6.dp)); Text("添加服务配置")
            }
        }
        if (showForm) {
            item {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    strong = false,
                    elevation = 2.dp,
                ) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(if (form.editingId == null) "添加服务配置" else "编辑服务配置", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            if (profiles.isNotEmpty()) TextButton(onClick = { editing = false; viewModel.clearProviderSecrets(); showKey = false; showAsrKey = false }, enabled = !busy) { Text("收起") }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProviderPreset.entries.forEach { preset ->
                                GlacierChoicePill(
                                    label = preset.label,
                                    selected = form.name == preset.label && form.baseUrl == preset.base,
                                    enabled = !busy,
                                    onClick = { viewModel.updateForm { it.withPreset(preset) }; showKey = false; showAsrKey = false; showAsr = false },
                                )
                            }
                        }
                        ProviderField("配置名称", form.name, busy) { text -> viewModel.updateForm { it.copy(name = text) } }
                        ProviderField("服务地址", form.baseUrl, busy) { text -> viewModel.updateForm { it.copy(baseUrl = text) } }
                        ProviderField("模型名称", form.model, busy) { text -> viewModel.updateForm { it.copy(model = text) } }
                        ProviderSecretField(
                            if (form.editingId == null) "访问密钥" else "访问密钥（留空保留现有密钥）",
                            form.apiKey, busy, showKey, { showKey = !showKey },
                        ) { text -> viewModel.updateForm { it.copy(apiKey = text) } }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("支持图片", Modifier.weight(1f)); Switch(form.supportsVision, { enabled -> viewModel.updateForm { it.copy(supportsVision = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "支持图片" }) }
                        Row(verticalAlignment = Alignment.CenterVertically) { Text("支持语音输入", Modifier.weight(1f)); Switch(form.supportsAudio, { enabled -> viewModel.updateForm { it.copy(supportsAudio = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "支持语音输入" }) }
                        TextButton(onClick = { showAsr = !showAsr; showAsrKey = false }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                            Text("语音识别设置", Modifier.weight(1f), maxLines = 1, softWrap = false)
                            Icon(if (showAsr) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, contentDescription = null)
                        }
                        if (!showAsr && form.asrBaseUrl.isNotBlank()) Text("已配置语音识别补充设置，展开可修改。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                        if (showAsr) {
                            ProviderField("语音识别服务地址", form.asrBaseUrl, busy) { text -> viewModel.updateForm { it.copy(asrBaseUrl = text) } }
                            ProviderField("语音识别模型", form.asrModel, busy) { text -> viewModel.updateForm { it.copy(asrModel = text) } }
                            ProviderSecretField(
                                if (form.asrKeyMask.isBlank()) "语音识别密钥" else "语音识别密钥（留空保留现有密钥）",
                                form.asrApiKey, busy, showAsrKey, { showAsrKey = !showAsrKey },
                            ) { text -> viewModel.updateForm { it.copy(asrApiKey = text) } }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(form.activate, { enabled -> viewModel.updateForm { it.copy(activate = enabled) } }, enabled = !busy, modifier = Modifier.semantics { contentDescription = "保存后启用此配置" })
                            Text("保存后启用此配置")
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { showKey = false; showAsrKey = false; viewModel.saveProvider() },
                                enabled = !busy,
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                            ) { Text(if (state.providerBusy) "正在处理…" else if (form.activate) "测试并应用" else "仅保存配置") }
                            OutlinedButton(onClick = { viewModel.testProvider() }, enabled = !busy, shape = CircleShape) { Text("测试连接") }
                        }
                    }
                }
            }
        }
        item {
            if (state.providerBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.testResult?.let { result ->
                Text(
                    text = if (result.ok) "连接成功" else "连接失败：${result.errorMessage}",
                    color = if (result.ok) colors.primary else colors.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
    deleting?.let { profile ->
        GlacierAlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除 ${profile.name}？") },
            text = { Text("此配置将被移除；若当前正在使用，将切回默认服务。") },
            confirmButton = { TextButton(onClick = { deleting = null; viewModel.deleteProvider(profile.id) }) { Text("删除") } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("保留") } },
        )
    }
}

@Composable
private fun ProviderCapability(label: String) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, contentColor = MaterialTheme.colorScheme.onSecondaryContainer, shape = CircleShape) {
        Text(label, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun ProviderField(label: String, value: String, busy: Boolean, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(label) }, enabled = !busy, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth(), singleLine = true)
}

@Composable
private fun ProviderSecretField(label: String, value: String, busy: Boolean, visible: Boolean, onToggle: () -> Unit, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        onChange,
        label = { Text(label) },
        enabled = !busy,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
        singleLine = true,
        visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { IconButton(onClick = onToggle, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (visible) "隐藏密钥" else "显示密钥") } },
    )
}
