package app.shixu.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.BuildConfig
import app.shixu.core.network.WsConnectionState
import app.shixu.core.network.generated.models.Chronotype
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.theme.TabularNumeralStyle

@Composable
private fun ThemeChoice(mode: ThemeMode, title: String, selected: Boolean, onSelect: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val shape = MaterialTheme.shapes.small
    Surface(
        modifier = Modifier.fillMaxWidth().clip(shape).selectable(selected, role = Role.RadioButton, onClick = onSelect),
        shape = shape,
        color = colors.surfaceContainerLow,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.size(width = 56.dp, height = 28.dp).clip(MaterialTheme.shapes.extraSmall)) {
                val dark = Color(0xFF111C1F)
                val light = Color(0xFFE5EDEF)
                Box(Modifier.weight(1f).size(height = 28.dp, width = 28.dp).background(if (mode == ThemeMode.dark) dark else light))
                Box(Modifier.weight(1f).size(height = 28.dp, width = 28.dp).background(if (mode == ThemeMode.light) Color.White else dark))
            }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            RadioButton(selected, onClick = null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val draft = state.draft

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { app.shixu.feature.capture.CaptureSettingsCard() }
        item { app.shixu.feature.assistant.AssistantSettingsCard() }
        draft.feedbackMessage?.let { msg ->
            item {
                StateBanner(
                    tone = TagTone.positive,
                    icon = Icons.Outlined.CheckCircleOutline,
                    title = "保存成功",
                    message = msg,
                    actionLabel = "关闭",
                    onAction = viewModel::clearMessages,
                )
            }
        }

        draft.errorMessage?.let { err ->
            item {
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "设置校验提示",
                    message = err,
                    actionLabel = "关闭",
                    onAction = viewModel::clearMessages,
                )
            }
        }

        item {
            WorkbenchCard(modifier = Modifier.padding(top = 12.dp)) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Surface(color = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary, shape = CircleShape) {
                            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                                Text(state.user?.displayName?.trim()?.take(1).orEmpty().ifEmpty { "时" }, style = MaterialTheme.typography.titleLarge)
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text("个人账户通行证", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(state.user?.displayName.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                            Text(state.user?.email.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = viewModel::refreshAllSettings) { Icon(Icons.Outlined.Refresh, "刷新配置") }
                    }
                    OutlinedTextField(
                        value = draft.displayName,
                        onValueChange = { txt -> viewModel.updateDraft { it.copy(displayName = txt) } },
                        label = { Text("显示名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = draft.timezone,
                        onValueChange = { txt -> viewModel.updateDraft { it.copy(timezone = txt) } },
                        label = { Text("所在时区") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        onClick = viewModel::saveUserProfile,
                        enabled = !draft.isSavingProfile,
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(if (draft.isSavingProfile) "保存中…" else "保存账户信息")
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Text("工作台外观", style = MaterialTheme.typography.titleMedium)
                    listOf(
                        ThemeMode.light to "浅色",
                        ThemeMode.dark to "深色",
                        ThemeMode.system to "跟随系统",
                    ).forEach { (mode, label) ->
                        ThemeChoice(mode, label, draft.themeMode == mode) { viewModel.selectThemeMode(mode) }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("昼夜节律与个人工作窗", style = MaterialTheme.typography.titleMedium)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "工作开始：${ShixuFormatters.formatMinuteOfDay(draft.workStartMinute)}",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateDraft {
                                        it.copy(workStartMinute = (it.workStartMinute - 30L).coerceAtLeast(0L))
                                    }
                                },
                            ) { Text("-30m") }
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateDraft {
                                        it.copy(workStartMinute = (it.workStartMinute + 30L).coerceAtMost(1410L))
                                    }
                                },
                            ) { Text("+30m") }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "工作结束：${ShixuFormatters.formatMinuteOfDay(draft.workEndMinute)}",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateDraft {
                                        it.copy(workEndMinute = (it.workEndMinute - 30L).coerceAtLeast(60L))
                                    }
                                },
                            ) { Text("-30m") }
                            OutlinedButton(
                                onClick = {
                                    viewModel.updateDraft {
                                        it.copy(workEndMinute = (it.workEndMinute + 30L).coerceAtMost(1440L))
                                    }
                                },
                            ) { Text("+30m") }
                        }
                    }

                    Text("节律类型 (Chronotype)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Chronotype.entries.forEach { ct ->
                            FilterChip(
                                selected = draft.chronotype == ct,
                                onClick = { viewModel.updateDraft { it.copy(chronotype = ct) } },
                                label = { Text(ShixuFormatters.chronotypeLabel(ct)) },
                            )
                        }
                    }

                    Text("高负荷后最少恢复缓冲 (分钟)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(10L, 15L, 20L, 30L, 45L).forEach { buf ->
                            FilterChip(
                                selected = draft.minRecoveryBufferMin == buf,
                                onClick = { viewModel.updateDraft { it.copy(minRecoveryBufferMin = buf) } },
                                label = { Text("${buf}m") },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("偏好心流窗口 (${draft.preferredFocusWindows.size})", style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = viewModel::addDefaultFocusWindow) {
                            Icon(Icons.Outlined.Add, contentDescription = null)
                            Text("添加 09:00-12:00")
                        }
                    }

                    draft.preferredFocusWindows.forEachIndexed { idx, win ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "${ShixuFormatters.formatMinuteOfDay(win.startMinute)} ~ ${
                                    ShixuFormatters.formatMinuteOfDay(win.endMinute)
                                }",
                                style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                            )
                            IconButton(onClick = { viewModel.removeFocusWindowAt(idx) }) {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除心流窗")
                            }
                        }
                    }

                    state.energyProfile?.let { ep ->
                        Text(
                            text = "14 日个人基线（仅本人可见）：HRV ${
                                ep.hrvBaselineMs?.let { "%.1f ms".format(it) } ?: "未就绪"
                            } · RHR ${ep.rhrBaselineBpm?.let { "%.0f bpm".format(it) } ?: "未就绪"}",
                            style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Button(
                        onClick = viewModel::saveEnergyProfile,
                        enabled = !draft.isSavingEnergyProfile,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (draft.isSavingEnergyProfile) "更新节律模型中..." else "保存节律配置并重算当日精力")
                    }
                }
            }
        }

        if (state.workspaces.isNotEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("团队隐私脱敏颗粒度开关", style = MaterialTheme.typography.titleMedium)
                        state.workspaces.forEach { ws ->
                            HorizontalDivider()
                            Text(ws.name, style = MaterialTheme.typography.titleSmall)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                PrivacyLevel.entries.forEach { level ->
                                    FilterChip(
                                        selected = ws.myPrivacyLevel == level,
                                        onClick = { viewModel.updateWorkspacePrivacy(ws.id, level) },
                                        label = { Text(ShixuFormatters.privacyLevelLabel(level)) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("连接诊断", style = MaterialTheme.typography.titleMedium)
                    Text(BuildConfig.API_BASE_URL, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val wsLabel = when (state.wsState) {
                        WsConnectionState.Connected -> "实时通道已连接"
                        WsConnectionState.Connecting -> "正在连接实时通道"
                        is WsConnectionState.Reconnecting -> "实时通道重连中"
                        WsConnectionState.Disconnected -> "实时通道已断开"
                    }
                    Text(wsLabel, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = "待上传穿戴样本 ${state.pendingQueueCount} 条",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                    )
                    state.syncMetadata.lastHealthSyncSummary?.let { summary ->
                        Text(summary, style = MaterialTheme.typography.bodySmall)
                    }
                    draft.healthProbeResult?.let { probe ->
                        if (probe.healthy) {
                            Text(probe.message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        } else {
                            StateBanner(TagTone.warning, Icons.Outlined.WarningAmber, title = "服务检查未通过", message = probe.message)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = viewModel::probeHealth,
                            enabled = !draft.isCheckingHealth,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (draft.isCheckingHealth) "检查中…" else "检查服务")
                        }
                        OutlinedButton(
                            onClick = viewModel::flushPendingBiometrics,
                            enabled = !draft.isFlushingQueue,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(if (draft.isFlushingQueue) "补传中…" else "补传样本")
                        }
                    }
                }
            }
        }

        item {
            OutlinedButton(
                onClick = viewModel::logout,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.AutoMirrored.Outlined.Logout, contentDescription = null)
                Text("退出当前账号并清空本地密钥", modifier = Modifier.padding(start = 8.dp))
            }
        }

        item { Box(modifier = Modifier.height(16.dp)) }
    }
}
