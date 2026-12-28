package app.shixu.feature.assistant


import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.app.MainActivity
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassOrb
import app.shixu.core.ui.components.SecondaryPanel
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.feature.capture.phoneAudioMime
import app.shixu.core.ui.components.GlacierDropdownMenu

private val STARTER_PROMPTS = listOf("帮我排一下今天的日程", "最近一周的专注复盘", "临时有急事，帮我重排")

/** The same content runs in the app Activity and the WindowManager overlay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AssistantSheetContent(
    state: AssistantState,
    viewModel: AssistantViewModel,
    onPickImage: () -> Unit,
    onRecord: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onManual: () -> Unit,
    onClose: () -> Unit,
    recording: Boolean = false,
    initiallyProviders: Boolean = false,
    onCalendarOpened: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onQuickCapture: (() -> Unit)? = null,
    onSettingsClosed: () -> Unit = {},
) {
    var providers by rememberSaveable { mutableStateOf(initiallyProviders) }
    var sessionMenu by remember { mutableStateOf(false) }
    var renaming by remember(state.account?.key) { mutableStateOf<AssistantSessionDTO?>(null) }
    var title by remember(renaming?.id) { mutableStateOf(renaming?.title.orEmpty()) }
    val context = LocalContext.current
    var deletingConversation by
        remember(state.account?.key) { mutableStateOf<AssistantSessionDTO?>(null) }
    val busy =
        state.sending ||
            state.executing != null ||
            state.batch?.running == true ||
            state.providerBusy ||
            recording ||
            state.recording
    val account = state.account
    val caps = viewModel.activeCapabilities(state)
    val motion = rememberAssistantMotionEnabled()
    val listState = rememberLazyListState()
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val userBubbleBg = if (isDark) Color(0xFF1A3334) else Color(0xFF0E4D4A)
    val userBubbleFg = Color(0xFFF4FBFA)
    val sheetShape =
        RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 24.dp, bottomEnd = 24.dp)

    val closeSettings = {
        providers = false
        sessionMenu = false
        viewModel.clearProviderSecrets()
        onSettingsClosed()
    }
    LaunchedEffect(state.providerApplied, state.providerBusy) {
        if (state.providerApplied && !state.providerBusy) {
            viewModel.consumeProviderApplied()
            closeSettings()
        }
    }
    // The shared overlay has no Activity back dispatcher.
    if (LocalOnBackPressedDispatcherOwner.current != null) {
        BackHandler(enabled = providers) { if (!busy) closeSettings() }
    }

    LaunchedEffect(
        state.messages.size,
        state.pendingTurn?.id,
        state.streamingContent,
        state.streamingTranscript,
        state.liveTools,
        motion,
    ) {
        val count =
            state.messages.size +
                if (state.pendingTurn != null) 2 else if (state.messages.isEmpty()) 1 else 0
        if (count > 0) {
            if (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index != count - 1) {
                if (motion) listState.animateScrollToItem(count - 1)
                else listState.scrollToItem(count - 1)
            }
            withFrameNanos {}
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()
            val overflow =
                last?.let {
                    (it.offset + it.size - listState.layoutInfo.viewportEndOffset).coerceAtLeast(0)
                } ?: 0
            if (overflow > 0) {
                if (motion) listState.animateScrollBy(overflow.toFloat())
                else listState.scrollBy(overflow.toFloat())
            }
        }
    }
    DisposableEffect(Unit) { onDispose { viewModel.clearProviderSecrets() } }
    Surface(
        shape = sheetShape,
        color = glass.sheetBackground,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, glass.glassBorderTop),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(16.dp).imePadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlacierSheetHeader(
                title = if (providers) "助手设置" else "AI 调度助手",
                subtitle =
                    if (providers) null
                    else if (state.direct) if (state.scheduling) "本机直连 · 智能调度" else "本机直连"
                    else if (state.loading) "正在连接…"
                    else
                        caps?.let {
                            (it.activeProfileName?.takeIf { name -> name.isNotBlank() }
                                ?: it.provider.value) + if (it.enabled) " · 已就绪" else " · 待配置"
                        } ?: "尚未连接模型",
                leading = {
                    Box(
                        Modifier.size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.secondaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            null,
                            Modifier.size(19.dp),
                            tint = colors.secondary,
                        )
                    }
                },
                onDismiss = { if (recording || !busy) onClose() },
                trailing = {
                    if (providers) {
                        LiquidGlassOrb(
                            onClick = closeSettings,
                            contentDescription = "返回",
                            size = 36.dp,
                            enabled = !busy,
                            contentColor = colors.onSurface,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Outlined.ArrowBack,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else if (!state.direct || state.scheduling) {
                        GlacierChoicePill(
                            label = "新对话",
                            selected = false,
                            enabled = !busy,
                            onClick = viewModel::newConversation,
                        )
                        IconButton(
                            onClick = { providers = true },
                            enabled = !busy,
                            modifier = Modifier.size(44.dp),
                        ) {
                            Icon(Icons.Outlined.Settings, contentDescription = "助手设置")
                        }
                        Box {
                            GlacierChoicePill(
                                label = "历史",
                                selected = sessionMenu,
                                enabled = !busy,
                                onClick = { sessionMenu = true },
                            )
                            GlacierDropdownMenu(sessionMenu, { sessionMenu = false }) {
                                state.conversations.forEach { session ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(
                                                    session.title,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Text(
                                                    assistantRelativeTime(
                                                        session.updatedAt,
                                                        account?.zone
                                                            ?: java.time.ZoneId.systemDefault(),
                                                    ),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = colors.onSurfaceVariant,
                                                )
                                            }
                                        },
                                        trailingIcon = {
                                            Row {
                                                IconButton(
                                                    onClick = {
                                                        sessionMenu = false
                                                        renaming = session
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.Edit,
                                                        "重命名 ${session.title}",
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        sessionMenu = false
                                                        deletingConversation = session
                                                    }
                                                ) {
                                                    Icon(
                                                        Icons.Outlined.DeleteOutline,
                                                        "删除 ${session.title}",
                                                    )
                                                }
                                            }
                                        },
                                        onClick = {
                                            sessionMenu = false
                                            viewModel.selectConversation(session.id)
                                        },
                                    )
                                }
                                if (state.conversations.isEmpty())
                                    DropdownMenuItem(
                                        text = { Text("暂无历史对话") },
                                        onClick = {},
                                        enabled = false,
                                    )
                                HairlineDivider()
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            Icons.Outlined.Settings,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    text = { Text("助手设置") },
                                    onClick = {
                                        sessionMenu = false
                                        providers = true
                                    },
                                )
                            }
                        }
                    }
                },
            )
            if (account == null) {
                Text("请先在主界面登录。", color = colors.error)
                return@Column
            }
            if (!providers) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("服务器", "本机直连").forEachIndexed { index, label ->
                        GlacierChoicePill(label = label, selected = state.direct == (index == 1),
                            enabled = !busy && viewModel.localChat.job == null,
                            onClick = { viewModel.switchConnection(index == 1) })
                    }
                }
                if (state.direct && state.scheduling) {
                    TextButton(onClick = { viewModel.scheduleDirect(false) }, enabled = !busy) { Text("返回直连设置") }
                } else if (state.direct) {
                    key(account.key) { DirectPanel(viewModel.localChat) { viewModel.scheduleDirect(true) } }
                    return@Column
                }
            }
            state.error?.let {
                Text("提示：$it", color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            state.feedback?.let {
                Text(it, color = colors.secondary, style = MaterialTheme.typography.bodySmall)
            }
            if (state.error != null || state.feedback?.contains("历史") == true)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (state.recovery == AssistantRecovery.RETRY)
                        TextButton(
                            onClick = viewModel::retryLastTurn,
                            enabled = !busy && !state.loading,
                        ) {
                            Text("重试这一句")
                        }
                    if (state.recovery == AssistantRecovery.CHECK_API)
                        TextButton(onClick = { if (state.direct) viewModel.scheduleDirect(false) else providers = true }, enabled = !busy) {
                            Text(if (state.direct) "检查直连设置" else "助手设置")
                        }
                    if (state.conversationId != null)
                        TextButton(
                            onClick = viewModel::reconcileHistory,
                            enabled = !busy && !state.loading,
                        ) {
                            Text("同步对话记录")
                        }
                }
            if (providers) {
                AssistantProviderContent(state, viewModel, Modifier.weight(1f))
                return@Column
            }
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            state.uiContext?.let { uiCtx ->
                SecondaryPanel(
                    shape = CircleShape,
                    modifier =
                        Modifier.heightIn(min = 44.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !busy, onClick = viewModel::clearContext),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = assistantContextLabel(uiCtx, state.workspaceNames),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "清除对象",
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.messages.isEmpty() && state.pendingTurn == null)
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (caps?.enabled != true && !state.loading) {
                                AssistantQuickSetup(state, viewModel) { providers = true }
                            } else {
                                Text(
                                    "说说你的安排，也可以直接发图或语音。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                STARTER_PROMPTS.forEach { prompt ->
                                    GlacierChoicePill(
                                        label = prompt,
                                        selected = false,
                                        enabled = !busy && !state.loading && caps?.enabled == true,
                                        onClick = { viewModel.sendPrompt(prompt) },
                                    )
                                }
                            }
                        }
                    }
                items(state.messages, key = { it.id }) { message ->
                    val isUser = message.role == AssistantMessageDTO.Role.user
                    val messageBody: @Composable () -> Unit = {
                        Column(
                            Modifier.fillMaxWidth().padding(13.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                if (isUser) "你" else "智能助手",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            if (message.content.isNotBlank()) {
                                if (isUser) {
                                    AssistantMarkdown(
                                        source = message.content,
                                        textColor = userBubbleFg,
                                        codeColor = userBubbleFg,
                                        codeBackground = userBubbleFg.copy(alpha = 0.14f),
                                    )
                                } else {
                                    AssistantMarkdown(message.content)
                                }
                            }
                            if (message.transcript.isNotBlank())
                                Text(
                                    "转写：${message.transcript}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            message.attachmentsMeta.forEach {
                                Text(
                                    text =
                                        if (it.kind == AssistantAttachmentMeta.Kind.image) "已附图片"
                                        else "已附语音",
                                    style = MaterialTheme.typography.bodySmall,
                                    color =
                                        if (isUser) userBubbleFg.copy(alpha = 0.8f)
                                        else colors.onSurfaceVariant,
                                )
                            }
                            val safe =
                                message.actionProposals.filter { state.isBatchSafe(message, it) }
                            val batch = state.batch?.takeIf { it.messageId == message.id }
                            if (safe.size >= 2 || batch != null) {
                                SecondaryPanel(
                                    shape = RoundedCornerShape(14.dp),
                                    containerColor = colors.secondaryContainer.copy(alpha = 0.72f),
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .padding(horizontal = 10.dp, vertical = 6.dp)
                                    ) {
                                        val skipped =
                                            message.actionProposals.count {
                                                it.status == AssistantActionProposal.Status.pending
                                            } - safe.size
                                        if (batch?.running == true) {
                                            Text(
                                                "正在应用 ${minOf(batch.completed + 1, batch.total)} / ${batch.total}…",
                                                style = MaterialTheme.typography.labelLarge,
                                            )
                                            LinearProgressIndicator(
                                                progress = {
                                                    batch.completed.toFloat() / batch.total
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        } else if (safe.size >= 2)
                                            TextButton(
                                                onClick = {
                                                    viewModel.confirmBatch(message.id, safe)
                                                },
                                                enabled = !busy && !state.loading,
                                            ) {
                                                Text("一键采用 ${safe.size} 项建议")
                                            }
                                        if (skipped > 0 && batch == null)
                                            Text(
                                                "已跳过 $skipped 项需单独核对",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                        if (batch != null && !batch.running)
                                            Text(
                                                "成功 ${batch.succeeded} · 失败 ${batch.failed} · 跳过 ${batch.skipped}",
                                                style = MaterialTheme.typography.labelSmall,
                                            )
                                    }
                                }
                            }
                            message.actionProposals.forEach { proposal ->
                                val stale =
                                    (state.reviewedAt[proposal.id] ?: message.createdAt.toInstant())
                                        .isBefore(java.time.Instant.now().minusSeconds(300)) &&
                                        state.receipts[proposal.id]?.canMarkApplied != true
                                AssistantProposalCard(
                                    proposal,
                                    state.receipts[proposal.id],
                                    state.edits[proposal.id],
                                    busy,
                                    stale,
                                    account.zone,
                                    state.workspaceNames,
                                    motion,
                                    onEdit = { update -> viewModel.editProposal(proposal, update) },
                                    onRevise = { viewModel.requestRevision(proposal) },
                                    onRefresh = { viewModel.refreshProposal(proposal) },
                                    onConfirm = { overlap, strategy ->
                                        viewModel.confirm(message.id, proposal, overlap, strategy)
                                    },
                                    onDismiss = { viewModel.dismiss(message.id, proposal) },
                                    onRevert = { viewModel.revert(message.id, proposal) },
                                    error = state.proposalErrors[proposal.id],
                                    onShift = { minutes, tomorrow ->
                                        viewModel.shiftProposal(proposal, minutes, tomorrow)
                                    },
                                    onViewCalendar = {
                                        viewModel.calendarToken(proposal)?.let { token ->
                                            context.startActivity(
                                                Intent(context, MainActivity::class.java)
                                                    .addFlags(
                                                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                                                    )
                                                    .putExtra(
                                                        AssistantCalendarBridge.EXTRA_TOKEN,
                                                        token,
                                                    )
                                            )
                                            onCalendarOpened()
                                        }
                                    },
                                )
                            }
                        }
                    }
                    if (isUser) {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = userBubbleBg,
                            contentColor = userBubbleFg,
                            border =
                                if (isDark) BorderStroke(1.dp, glass.heroAccent.copy(alpha = .20f))
                                else null,
                        ) {
                            messageBody()
                        }
                    } else {
                        messageBody()
                    }
                }
                state.pendingTurn?.let { pending ->
                    item(key = "pending-user-${pending.id}") {
                        Surface(
                            shape = RoundedCornerShape(20.dp),
                            color = userBubbleBg,
                            contentColor = userBubbleFg,
                            border =
                                if (isDark) BorderStroke(1.dp, glass.heroAccent.copy(alpha = .20f))
                                else null,
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(13.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("你 · 发送中", style = MaterialTheme.typography.labelLarge)
                                if (pending.text.isNotBlank()) {
                                    AssistantMarkdown(
                                        source = pending.text,
                                        textColor = userBubbleFg,
                                        codeColor = userBubbleFg,
                                        codeBackground = userBubbleFg.copy(alpha = 0.14f),
                                    )
                                }
                                if (state.streamingTranscript.isNotBlank())
                                    Text(
                                        "转写：${state.streamingTranscript}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                pending.media.forEachIndexed { idx, media ->
                                    AssistantMediaPreview(
                                        media,
                                        if (media.kind == "image") "图片 ${idx + 1}"
                                        else "语音 ${idx + 1}",
                                    )
                                }
                            }
                        }
                    }
                    item(key = "pending-assistant-${pending.id}") {
                        AssistantStreamingContent(state, motion)
                    }
                }
            }
            state.media.forEachIndexed { idx, media ->
                AssistantMediaPreview(
                    media,
                    if (media.kind == "image") "待发送图片 ${idx + 1}" else "待发送语音 ${idx + 1}",
                    { viewModel.removeMedia(idx) },
                    !busy,
                )
            }
            if (recording || state.recording) AssistantRecordingIndicator(motion)
            OutlinedTextField(
                state.text,
                viewModel::setText,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
                minLines = 1,
                maxLines = 4,
                placeholder = { Text("说说你的安排或重排需求…", style = MaterialTheme.typography.bodyMedium) },
                leadingIcon = {
                    IconButton(
                        onClick = onPickImage,
                        enabled = !busy && caps?.enabled == true && caps.supportsImage,
                    ) {
                        Icon(Icons.Outlined.Add, "添加图片")
                    }
                },
                trailingIcon = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        IconButton(
                            onClick = onRecord,
                            enabled = recording || (!busy && caps?.phoneAudioMime() != null),
                        ) {
                            Icon(
                                if (recording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                                if (recording) "结束录音" else "录制语音",
                            )
                        }
                        val sendEnabled =
                            state.sending ||
                                (!busy &&
                                    !state.loading &&
                                    caps?.enabled == true &&
                                    (state.text.isNotBlank() || state.media.isNotEmpty()))
                        FilledIconButton(
                            onClick = {
                                if (state.sending) viewModel.stopGeneration() else viewModel.send()
                            },
                            enabled = sendEnabled,
                            modifier =
                                Modifier.padding(end = 4.dp)
                                    .size(44.dp)
                                    .liquidPressScale(enabled = sendEnabled),
                            colors =
                                IconButtonDefaults.filledIconButtonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                        ) {
                            Icon(
                                if (state.sending) Icons.Outlined.Stop
                                else Icons.Outlined.ArrowUpward,
                                if (state.sending) "停止生成" else "发送",
                            )
                        }
                    }
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { viewModel.send() }),
                shape = SecondaryFieldShape,
                colors = secondaryFieldColors(),
            )
            if (state.preferences?.voiceAutoSend == true)
                Text(
                    "语音说完即发",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
        }
    }
    renaming?.let { session ->
        GlacierAlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("重命名对话") },
            text = {
                OutlinedTextField(
                    title,
                    { title = it },
                    label = { Text("对话标题") },
                    supportingText = { Text("1–100 字") },
                    singleLine = true,
                    shape = SecondaryFieldShape,
                    colors = secondaryFieldColors(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.renameConversation(session.id, title)
                        renaming = null
                    },
                    enabled = title.isNotBlank() && title.codePointCount(0, title.length) <= 100,
                ) {
                    Text("保存")
                }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消") } },
        )
    }
    deletingConversation?.let { session ->
        GlacierAlertDialog(
            onDismissRequest = { deletingConversation = null },
            title = { Text("删除这段对话？") },
            text = { Text("对话记录将删除，已添加到日程的安排会保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingConversation = null
                        viewModel.deleteConversation(session.id)
                    }
                ) {
                    Text("删除")
                }
            },
            dismissButton = { TextButton(onClick = { deletingConversation = null }) { Text("保留") } },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AssistantStreamingContent(state: AssistantState, motion: Boolean) {
    if (state.liveTools.isEmpty() && state.streamingContent.isBlank()) {
        AssistantThinking(motion)
        return
    }
    SecondaryPanel(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(13.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("智能助手 · 正在生成", style = MaterialTheme.typography.labelLarge)
            state.liveTools.lastOrNull()?.let { tool ->
                Row(
                    Modifier.clip(RoundedCornerShape(10.dp))
                        .background(
                            MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = .5f)
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (motion)
                        LinearProgressIndicator(
                            Modifier.width(24.dp).height(2.dp),
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    Text(
                        assistantProgressLabel(tool.name),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (state.streamingContent.isNotBlank()) AssistantMarkdown(state.streamingContent)
        }
    }
}

internal fun assistantContextLabel(
    context: AssistantUIContext,
    workspaces: Map<java.util.UUID, String>,
): String {
    val parts =
        listOfNotNull(
            context.focusedDay?.format(java.time.format.DateTimeFormatter.ofPattern("M月d日")),
            context.selectedItemTitle?.takeIf { it.isNotBlank() },
            context.activeWorkspaceId?.let { workspaces[it] },
        )
    return "针对：" +
        parts
            .ifEmpty {
                listOf(
                    when (context.activeRoute) {
                        "calendar" -> "日历"
                        "energy" -> "精力"
                        "team" -> "团队"
                        else -> "当前页面"
                    }
                )
            }
            .joinToString(" · ")
}

internal fun assistantToolLabel(name: String, fallback: String = name): String =
    when (name) {
        "list_planning_backlog" -> "读取目标与微任务"
        "get_review_summary" -> "读取复盘统计"
        "list_schedules" -> "读取日程"
        "get_energy_context" -> "读取精力状态"
        "get_rescue_options" -> "规划调整方案"
        "recommend_team_windows" -> "查找合适会议时间"
        else -> fallback.ifBlank { name }
    }

internal fun assistantRelativeTime(
    value: java.time.OffsetDateTime,
    zone: java.time.ZoneId,
    now: java.time.Instant = java.time.Instant.now(),
): String {
    val local = value.atZoneSameInstant(zone)
    val today = now.atZone(zone).toLocalDate()
    return when {
        !value.toInstant().isAfter(now) &&
            java.time.Duration.between(value.toInstant(), now).seconds < 60 -> "刚刚"
        local.toLocalDate() == today ->
            "今天 ${local.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))}"
        local.toLocalDate() == today.minusDays(1) -> "昨天"
        else -> local.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("M月d日"))
    }
}

internal fun assistantProgressLabel(name: String): String =
    when (name) {
        "get_energy_context",
        "get_energy",
        "get_energy_forecast",
        "get_energy_today" -> "正在对照精力状态…"
        "list_schedules",
        "list_schedule",
        "list_schedule_items",
        "get_schedule_context" -> "正在翻看你的日程…"
        "recommend_team_windows",
        "find_meeting_windows",
        "get_team_windows" -> "正在核对团队空档…"
        else -> "${assistantToolLabel(name)}…"
    }
