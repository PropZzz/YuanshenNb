package app.shixu.feature.assistant

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.phoneAudioMime

/** The same content runs in the app Activity and the WindowManager overlay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantSheetContent(
    state: AssistantState,
    viewModel: AssistantViewModel,
    onPickImage: () -> Unit,
    onRecord: () -> Unit,
    onManual: () -> Unit,
    onClose: () -> Unit,
    recording: Boolean = false,
    initiallyProviders: Boolean = false,
) {
    var providers by remember { mutableStateOf(initiallyProviders) }
    var sessionMenu by remember { mutableStateOf(false) }
    var deleteConversation by remember { mutableStateOf(false) }
    val busy = state.sending || state.executing != null || state.batch?.running == true || recording || state.recording
    val account = state.account
    val caps = state.capabilities
    val motion = rememberAssistantMotionEnabled()
    val listState = rememberLazyListState()
    LaunchedEffect(state.messages.size, state.pendingTurn?.id, state.streamingContent, state.streamingTranscript, state.liveTools, motion) {
        val count = state.messages.size + if (state.pendingTurn != null) 2 else if (state.messages.isEmpty()) 1 else 0
        if (count > 0) {
            if (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index != count - 1) {
                if (motion) listState.animateScrollToItem(count - 1) else listState.scrollToItem(count - 1)
            }
            withFrameNanos { }
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            val overflow = last?.let { (it.offset + it.size - listState.layoutInfo.viewportEndOffset).coerceAtLeast(0) } ?: 0
            if (overflow > 0) { if (motion) listState.animateScrollBy(overflow.toFloat()) else listState.scrollBy(overflow.toFloat()) }
        }
    }
    DisposableEffect(Unit) { onDispose { viewModel.clearProviderSecrets() } }
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().padding(12.dp).imePadding(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (providers) "模型与 API" else "调度助手", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1)
                if (providers) IconButton(onClick = { providers = false; viewModel.clearProviderSecrets() }, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回对话") }
                else Surface(onClick = { providers = true }, enabled = !busy, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                    Row(Modifier.heightIn(min = 40.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(6.dp).clip(CircleShape).background(if (caps?.enabled == true) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error))
                        Text((caps?.activeProfileName ?: if (caps?.enabled == true) "系统默认" else "未配置 API"), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 100.dp))
                    }
                }
                IconButton(onClick = onClose, enabled = recording || !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Close, "关闭助手") }
            }
            if (account == null) { Text("请先在主界面登录。", color = MaterialTheme.colorScheme.error); return@Column }
            state.error?.let { Text("提示：$it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            state.feedback?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
            if (state.conversationId != null && (state.error?.contains("历史") == true || state.feedback?.contains("历史") == true)) {
                TextButton(onClick = viewModel::reconcileHistory, enabled = !busy && !state.loading) { Text("核对对话历史") }
            }
            if (providers) {
                AssistantProviderContent(state, viewModel, Modifier.weight(1f))
                return@Column
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    OutlinedButton(onClick = { sessionMenu = true }, enabled = !busy, modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(state.conversations.firstOrNull { it.id == state.conversationId }?.title ?: "选择对话", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    }
                    DropdownMenu(sessionMenu, { sessionMenu = false }) {
                        state.conversations.forEach { session -> DropdownMenuItem(text = { Text(session.title) }, onClick = { sessionMenu = false; viewModel.selectConversation(session.id) }) }
                        if (state.conversations.isEmpty()) DropdownMenuItem(text = { Text("暂无历史对话") }, onClick = {}, enabled = false)
                    }
                }
                IconButton(onClick = viewModel::newConversation, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Add, "新建对话") }
                IconButton(onClick = viewModel::refresh, enabled = !busy, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.Refresh, "刷新对话") }
                IconButton(onClick = { deleteConversation = true }, enabled = !busy && state.conversationId != null, modifier = Modifier.size(48.dp)) { Icon(Icons.Outlined.DeleteOutline, "删除对话") }
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (caps?.enabled != true && !state.loading) {
                Text("配置自己的模型 API 后，可查询日程、精力与团队窗口。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { providers = true }) { Text("配置模型 API") }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.messages.isEmpty() && state.pendingTurn == null) item {
                    Text("调度工具只读查询并生成提案。新增、修改、取消、救援和团队会议均需你确认。", style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("把高优微任务排进今天精力高峰", "复盘我最近 7 天专注与排程表现", "今天突发两小时任务，帮我重排", "帮团队找明天开会空档").forEach { prompt ->
                            SuggestionChip(onClick = { viewModel.sendPrompt(prompt) }, label = { Text(prompt) }, enabled = !busy && !state.loading && caps?.enabled == true)
                        }
                    }
                }
                items(state.messages, key = { it.id }) { message ->
                    var traces by remember(message.id) { mutableStateOf(false) }
                    Card(colors = CardDefaults.cardColors(containerColor = if (message.role == AssistantMessageDTO.Role.user) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(if (message.role == AssistantMessageDTO.Role.user) "你" else "调度助手", style = MaterialTheme.typography.labelLarge)
                            if (message.content.isNotBlank()) AssistantMarkdown(message.content)
                            if (message.transcript.isNotBlank()) Text("转写：${message.transcript}", style = MaterialTheme.typography.bodySmall)
                            message.attachmentsMeta.forEach { Text("${if (it.kind == AssistantAttachmentMeta.Kind.image) "图片" else "语音"} · ${it.mimeType} · ${it.sizeBytes} 字节", style = MaterialTheme.typography.bodySmall) }
                            if (message.toolTraces.isNotEmpty()) {
                                TextButton(onClick = { traces = !traces }) { Text("${if (traces) "收起" else "查看"}工具溯源 · ${message.toolTraces.size}") }
                                if (traces) message.toolTraces.forEach { trace -> Text("${if (trace.ok) "已完成" else "未完成"} ${assistantToolLabel(trace.name)} · ${trace.durationMs} ms\n${trace.summary}", style = MaterialTheme.typography.bodySmall) }
                            }
                            val safe = message.actionProposals.filter { state.isBatchSafe(message, it) }
                            val batch = state.batch?.takeIf { it.messageId == message.id }
                            if (safe.size >= 2 || batch != null) Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                                Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
                                    val skipped = message.actionProposals.count { it.status == AssistantActionProposal.Status.pending } - safe.size
                                    if (batch?.running == true) {
                                        Text("正在确认 ${minOf(batch.completed + 1, batch.total)} / ${batch.total}…", style = MaterialTheme.typography.labelLarge)
                                        LinearProgressIndicator(progress = { batch.completed.toFloat() / batch.total }, modifier = Modifier.fillMaxWidth())
                                    } else if (safe.size >= 2) TextButton(onClick = { viewModel.confirmBatch(message.id, safe) }, enabled = !busy && !state.loading) { Text("一键确认 ${safe.size} 项无冲突提案") }
                                    if (skipped > 0 && batch == null) Text("已跳过 $skipped 项需单独核对", style = MaterialTheme.typography.labelSmall)
                                    if (batch != null && !batch.running) Text("成功 ${batch.succeeded} · 失败 ${batch.failed} · 跳过 ${batch.skipped}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                            message.actionProposals.forEach { proposal ->
                                val stale = message.createdAt.toInstant().isBefore(java.time.Instant.now().minusSeconds(300)) && state.receipts[proposal.id]?.canMarkApplied != true
                                AssistantProposalCard(proposal, state.receipts[proposal.id], state.edits[proposal.id], busy, stale, account.zone, state.workspaceNames, motion,
                                    onEdit = { update -> viewModel.editProposal(proposal, update) }, onRevise = { viewModel.requestRevision(proposal) },
                                    onRefresh = { viewModel.refreshProposal(proposal) },
                                    onConfirm = { overlap, strategy -> viewModel.confirm(message.id, proposal, overlap, strategy) },
                                    onDismiss = { viewModel.dismiss(message.id, proposal) },
                                    onRevert = { viewModel.revert(message.id, proposal) }, error = state.proposalErrors[proposal.id])
                            }
                        }
                    }
                }
                state.pendingTurn?.let { pending ->
                    item(key = "pending-user-${pending.id}") {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("你 · 发送中", style = MaterialTheme.typography.labelLarge)
                                if (pending.text.isNotBlank()) AssistantMarkdown(pending.text)
                                if (state.streamingTranscript.isNotBlank()) Text("转写：${state.streamingTranscript}", style = MaterialTheme.typography.bodySmall)
                                pending.media.forEachIndexed { idx, media -> AssistantMediaPreview(media, if (media.kind == "image") "图片 ${idx + 1}" else "语音 ${idx + 1}") }
                            }
                        }
                    }
                    item(key = "pending-assistant-${pending.id}") { AssistantStreamingContent(state, motion) }
                }
            }
            state.media.forEachIndexed { idx, media -> AssistantMediaPreview(media, if (media.kind == "image") "待发送图片 ${idx + 1}" else "待发送语音 ${idx + 1}", { viewModel.removeMedia(idx) }, !busy) }
            state.uiContext?.let { context ->
                InputChip(selected = true, onClick = viewModel::clearContext, enabled = !busy,
                    label = { Text(assistantContextLabel(context, state.workspaceNames), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingIcon = { Icon(Icons.Outlined.Close, contentDescription = "清除当前上下文", modifier = Modifier.size(16.dp)) })
            }
            if (recording || state.recording) AssistantRecordingIndicator(motion)
            OutlinedTextField(state.text, viewModel::setText, enabled = !busy, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 4,
                label = { Text("对话指令或补充说明") }, keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { viewModel.send() }))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onPickImage, enabled = !busy && caps?.enabled == true && caps.supportsImage) { Text("图片") }
                OutlinedButton(onClick = onRecord, enabled = recording || (!busy && caps?.phoneAudioMime() != null)) { Text(if (recording) "结束录音" else "语音 · 60秒") }
                Button(onClick = { if (state.sending) viewModel.stopGeneration() else viewModel.send() }, enabled = state.sending || (!busy && !state.loading && caps?.enabled == true && (state.text.isNotBlank() || state.media.isNotEmpty()))) { Text(if (state.sending) "停止" else "发送") }
                TextButton(onClick = onManual, enabled = !busy && !recording) { Text("手动录入") }
            }
            if (caps?.enabled == true && caps.supportsAudio && caps.phoneAudioMime() == null) Text("当前模型需配置独立语音转写以接收手机录音", style = MaterialTheme.typography.bodySmall)
        }
    }
    if (deleteConversation) AlertDialog(onDismissRequest = { deleteConversation = false }, title = { Text("删除这段对话？") },
        text = { Text("对话与提案记录会删除，已确认的业务日程会保留。") },
        confirmButton = { TextButton(onClick = { deleteConversation = false; viewModel.deleteConversation() }) { Text("删除对话") } }, dismissButton = { TextButton(onClick = { deleteConversation = false }) { Text("保留") } })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantStreamingContent(state: AssistantState, motion: Boolean) {
    if (state.liveTools.isEmpty() && state.streamingContent.isBlank()) { AssistantThinking(motion); return }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("调度助手 · 正在生成", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                state.liveTools.forEach { tool ->
                    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Row(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (tool.trace == null && motion) CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                            else Text(if (tool.trace?.ok == true) "✓" else if (tool.trace == null) "●" else "!", style = MaterialTheme.typography.labelSmall)
                            val label = assistantToolLabel(tool.name, tool.label)
                            Text(if (tool.trace == null) label else "$label (${tool.trace.durationMs} ms)", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            if (state.streamingContent.isNotBlank()) AssistantMarkdown(state.streamingContent)
        }
    }
}

internal fun assistantContextLabel(context: AssistantUIContext, workspaces: Map<java.util.UUID, String>): String {
    val parts = listOfNotNull(context.focusedDay?.format(java.time.format.DateTimeFormatter.ofPattern("M月d日")), context.selectedItemTitle?.takeIf { it.isNotBlank() }, context.activeWorkspaceId?.let { workspaces[it] })
    return "上下文：" + parts.ifEmpty { listOf(when (context.activeRoute) { "calendar" -> "日历"; "energy" -> "精力"; "team" -> "团队"; else -> "当前页面" }) }.joinToString(" · ")
}


internal fun assistantToolLabel(name: String, fallback: String = name): String = when (name) {
    "list_planning_backlog" -> "读取目标与微任务"
    "get_review_summary" -> "读取复盘统计"
    "list_schedules" -> "读取日程"
    "get_energy_context" -> "读取精力状态"
    "get_rescue_options" -> "计算救援方案"
    "recommend_team_windows" -> "查询团队窗口"
    else -> fallback.ifBlank { name }
}
