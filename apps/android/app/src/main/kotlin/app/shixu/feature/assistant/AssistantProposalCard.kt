package app.shixu.feature.assistant

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.SecondaryPanel
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.rememberFreshnessBadgeSpec
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.capture.CaptureCard
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantProposalCard(
    proposal: AssistantActionProposal,
    receipt: ActionReceipt?,
    edit: CaptureCard?,
    busy: Boolean,
    stale: Boolean,
    zone: ZoneId,
    workspaceNames: Map<UUID, String>,
    motion: Boolean,
    onEdit: ((CaptureCard) -> CaptureCard) -> Unit,
    onRevise: () -> Unit,
    onRefresh: () -> Unit,
    onConfirm: (Boolean, RescueStrategy?) -> Unit,
    onDismiss: () -> Unit,
    onRevert: () -> Unit = {},
    error: String? = null,
    onShift: (Long, Boolean) -> Unit = { _, _ -> },
    onViewCalendar: () -> Unit = {},
) {
    var overlap by remember(proposal.id) { mutableStateOf(false) }
    var strategy by remember(proposal.id) { mutableStateOf<RescueStrategy?>(null) }
    var confirmingUndo by remember(proposal.id) { mutableStateOf(false) }
    var confirming by remember(proposal.id) { mutableStateOf(false) }
    var expanded by remember(proposal.id) { mutableStateOf(false) }
    var moreOptionsExpanded by remember(proposal.id) { mutableStateOf(false) }
    var editingTime by remember(proposal.id) { mutableStateOf<String?>(null) }
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val color =
        when (proposal.kind) {
            AssistantActionProposal.Kind.create_schedule -> colors.primary
            AssistantActionProposal.Kind.update_schedule -> semantic.steady
            AssistantActionProposal.Kind.cancel_schedule -> colors.error
            AssistantActionProposal.Kind.apply_rescue -> semantic.warning
            AssistantActionProposal.Kind.confirm_meeting -> colors.secondary
        }
    val icon =
        when (proposal.kind) {
            AssistantActionProposal.Kind.create_schedule -> Icons.Outlined.AddCircleOutline
            AssistantActionProposal.Kind.update_schedule -> Icons.Outlined.EditCalendar
            AssistantActionProposal.Kind.cancel_schedule -> Icons.Outlined.EventBusy
            AssistantActionProposal.Kind.apply_rescue -> Icons.Outlined.AutoAwesome
            AssistantActionProposal.Kind.confirm_meeting -> Icons.Outlined.Groups
        }
    val title =
        when (proposal.kind) {
            AssistantActionProposal.Kind.create_schedule -> "新建日程"
            AssistantActionProposal.Kind.update_schedule -> "调整日程"
            AssistantActionProposal.Kind.cancel_schedule -> "取消日程"
            AssistantActionProposal.Kind.apply_rescue -> "日程重排方案"
            AssistantActionProposal.Kind.confirm_meeting -> "团队会议"
        }
    val editable =
        !busy &&
            proposal.status == AssistantActionProposal.Status.pending &&
            (receipt == null || receipt.canExecute)
    val card =
        edit?.takeIf { proposal.status == AssistantActionProposal.Status.pending }
            ?: proposal.createDraft?.let(::CaptureCard)
    val conflicts =
        (if (card != null && !card.requiresReparse) card.draft.conflicts
            else proposal.conflicts + proposal.createDraft?.conflicts.orEmpty())
            .distinctBy { it.itemId }
    LaunchedEffect(card?.draft) { overlap = false }
    val needsOverlap =
        conflicts.any { !it.isHardConflict } ||
            card?.draft?.suggestedAction == CaptureDraft.SuggestedAction.confirm_overlap
    val dirty = card?.requiresReparse == true
    val highImpact =
        proposal.kind in
            setOf(
                AssistantActionProposal.Kind.cancel_schedule,
                AssistantActionProposal.Kind.apply_rescue,
                AssistantActionProposal.Kind.confirm_meeting,
            )
    SecondaryPanel(shape = RoundedCornerShape(16.dp),) {
        Column(
            Modifier.fillMaxWidth()
                .drawBehind { drawRect(color, size = Size(3.5.dp.toPx(), size.height)) }
                .padding(start = 15.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (card != null && proposal.status == AssistantActionProposal.Status.pending) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        enabled = editable,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(if (expanded) "收起" else "修改")
                    }
                }
            }
            AssistantMarkdown(proposal.summary)
            proposal.item?.let { item ->
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                val update = proposal.update
                if (update != null) {
                    AssistantTimeMigration(
                        item.startAt,
                        item.endAt,
                        update.startAt ?: item.startAt,
                        update.endAt ?: item.endAt,
                        zone,
                        color,
                    )
                    update.title
                        ?.takeIf { it != item.title }
                        ?.let { Text("新标题：$it", style = MaterialTheme.typography.bodySmall) }
                } else
                    Text(
                        AssistantTimeFormatter.range(item.startAt, item.endAt, zone),
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                    )
            }
            if (card != null) {
                val start =
                    runCatching { OffsetDateTime.parse(card.start) }
                        .getOrDefault(card.draft.startAt)
                val end =
                    runCatching { OffsetDateTime.parse(card.end) }.getOrDefault(card.draft.endAt)
                Text(card.title, style = MaterialTheme.typography.titleMedium)
                AssistantBadge(
                    AssistantTimeFormatter.range(start, end, zone),
                    colors.secondaryContainer,
                    colors.onSecondaryContainer,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    AssistantBadge(ShixuFormatters.categoryLabel(card.category))
                    card.draft.energyAdvice?.let { advice -> AssistantEnergyBadge(advice) }
                }
                card.draft.energyAdvice?.let { advice ->
                    Text(
                        advice.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(
                    expanded,
                    enter = if (motion) expandVertically() else EnterTransition.None,
                    exit = if (motion) shrinkVertically() else ExitTransition.None,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (
                            proposal.status == AssistantActionProposal.Status.pending &&
                                proposal.kind == AssistantActionProposal.Kind.create_schedule
                        ) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                GlacierChoicePill(
                                    label = "+30分钟",
                                    selected = false,
                                    enabled = editable,
                                    onClick = { onShift(30, false) },
                                )
                                GlacierChoicePill(
                                    label = "+1小时",
                                    selected = false,
                                    enabled = editable,
                                    onClick = { onShift(60, false) },
                                )
                                GlacierChoicePill(
                                    label = "挪到明天",
                                    selected = false,
                                    enabled = editable,
                                    onClick = { onShift(0, true) },
                                )
                            }
                        }
                        OutlinedTextField(
                            card.title,
                            { text -> onEdit { it.copy(title = text) } },
                            label = { Text("标题") },
                            enabled = editable,
                            modifier = Modifier.fillMaxWidth(),
                            shape = SecondaryFieldShape,
                            colors = secondaryFieldColors(),
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            OutlinedButton(
                                onClick = { editingTime = "start" },
                                enabled = editable,
                                shape = CircleShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    "开始 · ${AssistantTimeFormatter.point(start, zone)}",
                                    maxLines = 1,
                                )
                            }
                            OutlinedButton(
                                onClick = { editingTime = "end" },
                                enabled = editable,
                                shape = CircleShape,
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    "结束 · ${AssistantTimeFormatter.point(end, zone)}",
                                    maxLines = 1,
                                )
                            }
                        }
                        Text("类别", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ScheduleCategory.entries.forEach { category ->
                                GlacierChoicePill(
                                    label = ShixuFormatters.categoryLabel(category),
                                    selected = card.category == category,
                                    enabled = editable,
                                    onClick = { onEdit { it.copy(category = category) } },
                                )
                            }
                        }
                        TextButton(
                            onClick = { moreOptionsExpanded = !moreOptionsExpanded },
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 2.dp),
                        ) {
                            Text(if (moreOptionsExpanded) "收起更多选项" else "更多选项（投入强度 · 调整方式）")
                        }
                        if (moreOptionsExpanded) {
                            Text("投入强度", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CognitiveLoad.entries.forEach { load ->
                                    GlacierChoicePill(
                                        label = ShixuFormatters.cognitiveLoadLabel(load),
                                        selected = card.cognitiveLoad == load,
                                        enabled = editable,
                                        onClick = { onEdit { it.copy(cognitiveLoad = load) } },
                                    )
                                }
                            }
                            Text("调整方式", style = MaterialTheme.typography.labelLarge)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Flexibility.entries.forEach { flexibility ->
                                    GlacierChoicePill(
                                        label = ShixuFormatters.flexibilityLabel(flexibility),
                                        selected = card.flexibility == flexibility,
                                        enabled = editable,
                                        onClick = { onEdit { it.copy(flexibility = flexibility) } },
                                    )
                                }
                            }
                        }
                    }
                }
                if (dirty) {
                    Text(
                        "已修改，请重新检查冲突与精力。",
                        color = color,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = onRevise,
                        enabled = editable,
                        shape = CircleShape,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                    ) {
                        Text("重新核对")
                    }
                }
                if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.trigger_rescue)
                    Text("该时段较满，可请助手帮你重排日程。", color = colors.error)
                editingTime?.let { field ->
                    AssistantDateTimePicker(
                        if (field == "start") start else end,
                        zone,
                        if (field == "start") "开始日期" else "结束日期",
                        { editingTime = null },
                    ) { selected ->
                        onEdit {
                            if (field == "start") it.copy(start = selected.toString())
                            else it.copy(end = selected.toString())
                        }
                        editingTime = null
                    }
                }
            }
            proposal.meeting?.let { meeting ->
                Text(meeting.title, style = MaterialTheme.typography.titleSmall)
                Text(
                    AssistantTimeFormatter.range(meeting.startAt, meeting.endAt, zone),
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                )
                Text(
                    "${assistantWorkspaceName(proposal.workspaceId, workspaceNames)} · 参会人 ${meeting.participantIds.size} 位",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            proposal.rescueOptions?.options?.forEach { plan ->
                GlacierChoicePill(
                    label =
                        "${ShixuFormatters.rescueStrategyLabel(plan.strategy)} · ${if (plan.feasible) "顺畅" else "较紧"}",
                    selected = strategy == plan.strategy,
                    enabled = editable && plan.feasible,
                    onClick = { strategy = plan.strategy },
                )
                Text(plan.summary, style = MaterialTheme.typography.bodySmall)
                Text(
                    "调整 ${plan.movedCount} 项 · 顺延 ${plan.deferredCount} 项 · 休息 ${plan.recoveryMinutes} 分钟",
                    style = MaterialTheme.typography.labelMedium,
                )
                if (strategy == plan.strategy)
                    plan.diffItems.forEach { diff ->
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(diff.title, style = MaterialTheme.typography.titleSmall)
                            AssistantTimeMigration(
                                diff.beforeStartAt,
                                diff.beforeEndAt,
                                diff.afterStartAt,
                                diff.afterEndAt,
                                zone,
                                color,
                            )
                            AssistantBadge(diff.reasonLabel)
                        }
                    }
            }
            conflicts.forEach { conflict ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        Icons.Outlined.WarningAmber,
                        null,
                        tint = colors.error,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        "${if (conflict.isHardConflict) "时间冲突" else "时间重叠"}：${conflict.title}\n${AssistantTimeFormatter.range(conflict.startAt, conflict.endAt, zone)}",
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (needsOverlap)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        overlap,
                        { overlap = it },
                        enabled = editable && conflicts.none { it.isHardConflict },
                        modifier = Modifier.semantics { contentDescription = "允许与现有安排重叠" },
                    )
                    Text("允许与现有安排重叠", style = MaterialTheme.typography.bodySmall)
                }
            error?.let {
                Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
            }
            if (proposal.status != AssistantActionProposal.Status.pending)
                AssistantBadge(
                    when (proposal.status) {
                        AssistantActionProposal.Status.applied ->
                            if (
                                receipt?.phase in
                                    setOf(ReceiptPhase.REVERTED, ReceiptPhase.REVERTED_UNSYNCED)
                            )
                                "已撤销"
                            else "已采用"
                        AssistantActionProposal.Status.reverted -> "已撤销"
                        else -> "已忽略"
                    }
                )
            receipt?.let {
                Text(
                    when (it.phase) {
                        ReceiptPhase.EXECUTING,
                        ReceiptPhase.UNCERTAIN -> "正在核对结果，请稍后打开日程确认。"
                        ReceiptPhase.APPLIED_UNSYNCED -> "已添加到日程"
                        ReceiptPhase.APPLIED -> "已添加到日程"
                        ReceiptPhase.REVERTING,
                        ReceiptPhase.REVERT_UNCERTAIN -> "正在核对撤销结果，请稍后打开日程确认。"
                        ReceiptPhase.REVERTED_UNSYNCED -> "已撤销，正在同步状态"
                        ReceiptPhase.REVERTED -> "已撤销"
                        ReceiptPhase.FAILED -> "未能完成，请重试"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (
                proposal.status == AssistantActionProposal.Status.applied &&
                    proposal.appliedResourceId != null &&
                    proposal.kind in
                        setOf(
                            AssistantActionProposal.Kind.create_schedule,
                            AssistantActionProposal.Kind.update_schedule,
                            AssistantActionProposal.Kind.apply_rescue,
                            AssistantActionProposal.Kind.confirm_meeting,
                        ) &&
                    (receipt == null || receipt.phase == ReceiptPhase.APPLIED)
            ) {
                OutlinedButton(onClick = onViewCalendar, enabled = !busy, shape = CircleShape) {
                    Icon(Icons.Outlined.CalendarMonth, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("查看日程")
                }
            }
            if (
                proposal.status in
                    setOf(
                        AssistantActionProposal.Status.applied,
                        AssistantActionProposal.Status.reverted,
                    ) && receipt?.canMarkReverted == true
            ) {
                Button(
                    onClick = onRevert,
                    enabled = !busy,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Text("刷新状态")
                }
            } else if (
                proposal.status == AssistantActionProposal.Status.applied &&
                    proposal.appliedResourceId != null &&
                    proposal.kind in
                        setOf(
                            AssistantActionProposal.Kind.create_schedule,
                            AssistantActionProposal.Kind.apply_rescue,
                        ) &&
                    (receipt == null || receipt.phase == ReceiptPhase.APPLIED)
            ) {
                OutlinedButton(
                    onClick = { confirmingUndo = true },
                    enabled = !busy,
                    shape = CircleShape,
                ) {
                    Icon(Icons.AutoMirrored.Outlined.Undo, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("撤销")
                }
            }
            if (
                receipt?.canMarkApplied == true &&
                    proposal.status in
                        setOf(
                            AssistantActionProposal.Status.pending,
                            AssistantActionProposal.Status.applied,
                        )
            ) {
                Button(
                    onClick = { onConfirm(overlap, strategy) },
                    enabled = !busy,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Text("刷新状态")
                }
            } else if (stale && proposal.status == AssistantActionProposal.Status.pending) {
                Text(
                    "建议已过一段时间，建议重新核对后再采用。",
                    color = semantic.warning,
                    style = MaterialTheme.typography.bodySmall,
                )
                OutlinedButton(onClick = onRefresh, enabled = !busy, shape = CircleShape) {
                    Text("重新生成")
                }
            } else if (proposal.status == AssistantActionProposal.Status.pending)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = { if (card != null) expanded = !expanded else onRevise() },
                        enabled = editable,
                        shape = CircleShape,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    ) {
                        Text("微调时间")
                    }
                    if (!dirty)
                        Button(
                            onClick = {
                                if (highImpact) confirming = true else onConfirm(overlap, strategy)
                            },
                            enabled =
                                editable &&
                                    card?.draft?.suggestedAction !=
                                        CaptureDraft.SuggestedAction.trigger_rescue &&
                                    conflicts.none { it.isHardConflict } &&
                                    (!needsOverlap || overlap) &&
                                    (proposal.kind != AssistantActionProposal.Kind.apply_rescue ||
                                        strategy != null),
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        ) {
                            Text("确认执行")
                        }
                    else
                        TextButton(
                            onClick = onRevise,
                            enabled = editable,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("重新解析")
                        }
                }
            if (proposal.status == AssistantActionProposal.Status.pending) {
                TextButton(
                    onClick = onDismiss,
                    enabled = editable,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("忽略建议")
                }
            }
        }
    }
    if (confirmingUndo)
        GlacierAlertDialog(
            onDismissRequest = { confirmingUndo = false },
            title = { Text("撤销这项安排？") },
            text = {
                Text(
                    if (proposal.kind == AssistantActionProposal.Kind.create_schedule)
                        "将移除本次新建的日程；若已有后续修改则无法直接删除。"
                    else "将恢复为原日程；若期间有新安排冲突则无法还原。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingUndo = false
                        onRevert()
                    },
                    enabled = !busy,
                ) {
                    Text("确认撤销")
                }
            },
            dismissButton = { TextButton(onClick = { confirmingUndo = false }) { Text("保留") } },
        )
    if (confirming)
        GlacierAlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text("采用这项建议？") },
            text = { Text(proposal.summary + "\n确认后将更新你的日程或团队安排。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = false
                        onConfirm(overlap, strategy)
                    },
                    enabled = editable && !stale,
                ) {
                    Text("确认采用")
                }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("再看看") } },
        )
}

@Composable
private fun AssistantTimeMigration(
    beforeStart: OffsetDateTime?,
    beforeEnd: OffsetDateTime?,
    afterStart: OffsetDateTime,
    afterEnd: OffsetDateTime,
    zone: ZoneId,
    color: Color,
) {
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (beforeStart != null && beforeEnd != null)
            Text(
                AssistantTimeFormatter.range(beforeStart, beforeEnd, zone),
                textDecoration = TextDecoration.LineThrough,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
            )
        else Text("新增时段", style = MaterialTheme.typography.labelMedium)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                Icons.AutoMirrored.Outlined.ArrowForward,
                null,
                tint = color,
                modifier = Modifier.size(18.dp),
            )
            Text(
                AssistantTimeFormatter.range(afterStart, afterEnd, zone),
                color = color,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
            )
        }
    }
}

@Composable
private fun AssistantBadge(
    text: String,
    background: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
    foreground: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    SecondaryPanel(
        shape = CircleShape,
        containerColor = background,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
            color = foreground,
        )
    }
}

@Composable
private fun AssistantEnergyBadge(advice: CaptureEnergyAdvice) {
    val semantic = LocalShixuSemanticColors.current
    val (background, foreground) =
        when (advice.tier) {
            EnergyTier.peak -> semantic.peakContainer to semantic.peak
            EnergyTier.steady -> semantic.steadyContainer to semantic.steady
            EnergyTier.strained -> semantic.strainedContainer to semantic.strained
            EnergyTier.depleted -> semantic.depletedContainer to semantic.depleted
        }
    val freshness = rememberFreshnessBadgeSpec(advice.dataFreshness)
    AssistantBadge("精力 ${advice.predictedScore} · ${freshness.shortLabel}", background, foreground)
}
