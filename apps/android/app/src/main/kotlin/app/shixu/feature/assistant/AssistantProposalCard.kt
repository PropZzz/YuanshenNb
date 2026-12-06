package app.shixu.feature.assistant

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.*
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
    proposal: AssistantActionProposal, receipt: ActionReceipt?, edit: CaptureCard?, busy: Boolean, stale: Boolean,
    zone: ZoneId, workspaceNames: Map<UUID, String>, motion: Boolean,
    onEdit: ((CaptureCard) -> CaptureCard) -> Unit, onRevise: () -> Unit, onRefresh: () -> Unit,
    onConfirm: (Boolean, RescueStrategy?) -> Unit, onDismiss: () -> Unit, onRevert: () -> Unit = {}, error: String? = null,
    onShift: (Long, Boolean) -> Unit = { _, _ -> }, onViewCalendar: () -> Unit = {},
) {
    var overlap by remember(proposal.id) { mutableStateOf(false) }
    var strategy by remember(proposal.id) { mutableStateOf<RescueStrategy?>(null) }
    var confirmingUndo by remember(proposal.id) { mutableStateOf(false) }
    var confirming by remember(proposal.id) { mutableStateOf(false) }
    var expanded by remember(proposal.id) { mutableStateOf(false) }
    var editingTime by remember(proposal.id) { mutableStateOf<String?>(null) }
    val semantic = LocalShixuSemanticColors.current
    val color = when (proposal.kind) {
        AssistantActionProposal.Kind.create_schedule -> MaterialTheme.colorScheme.primary
        AssistantActionProposal.Kind.update_schedule -> semantic.steady
        AssistantActionProposal.Kind.cancel_schedule -> MaterialTheme.colorScheme.error
        AssistantActionProposal.Kind.apply_rescue -> semantic.warning
        AssistantActionProposal.Kind.confirm_meeting -> MaterialTheme.colorScheme.secondary
    }
    val icon = when (proposal.kind) {
        AssistantActionProposal.Kind.create_schedule -> Icons.Outlined.AddCircleOutline
        AssistantActionProposal.Kind.update_schedule -> Icons.Outlined.EditCalendar
        AssistantActionProposal.Kind.cancel_schedule -> Icons.Outlined.EventBusy
        AssistantActionProposal.Kind.apply_rescue -> Icons.Outlined.AutoAwesome
        AssistantActionProposal.Kind.confirm_meeting -> Icons.Outlined.Groups
    }
    val title = when (proposal.kind) {
        AssistantActionProposal.Kind.create_schedule -> "新增日程提案"
        AssistantActionProposal.Kind.update_schedule -> "修改日程提案"
        AssistantActionProposal.Kind.cancel_schedule -> "取消日程提案"
        AssistantActionProposal.Kind.apply_rescue -> "救援重排提案"
        AssistantActionProposal.Kind.confirm_meeting -> "团队会议提案"
    }
    val editable = !busy && proposal.status == AssistantActionProposal.Status.pending && (receipt == null || receipt.canExecute)
    val card = edit?.takeIf { proposal.status == AssistantActionProposal.Status.pending } ?: proposal.createDraft?.let(::CaptureCard)
    val conflicts = (if (card != null && !card.requiresReparse) card.draft.conflicts else proposal.conflicts + proposal.createDraft?.conflicts.orEmpty()).distinctBy { it.itemId }
    LaunchedEffect(card?.draft) { overlap = false }
    val needsOverlap = conflicts.any { !it.isHardConflict } || card?.draft?.suggestedAction == CaptureDraft.SuggestedAction.confirm_overlap
    val dirty = card?.requiresReparse == true
    val highImpact = proposal.kind in setOf(AssistantActionProposal.Kind.cancel_schedule, AssistantActionProposal.Kind.apply_rescue, AssistantActionProposal.Kind.confirm_meeting)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.fillMaxWidth().drawBehind { drawRect(color, size = Size(3.dp.toPx(), size.height)) }.padding(start = 15.dp, end = 12.dp, top = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
            AssistantMarkdown(proposal.summary)
            proposal.item?.let { item ->
                Text(item.title, style = MaterialTheme.typography.titleSmall)
                val update = proposal.update
                if (update != null) {
                    AssistantTimeMigration(item.startAt, item.endAt, update.startAt ?: item.startAt, update.endAt ?: item.endAt, zone, color)
                    update.title?.takeIf { it != item.title }?.let { Text("新标题：$it", style = MaterialTheme.typography.bodySmall) }
                } else Text(AssistantTimeFormatter.range(item.startAt, item.endAt, zone), style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
            }
            if (card != null) {
                val start = runCatching { OffsetDateTime.parse(card.start) }.getOrDefault(card.draft.startAt)
                val end = runCatching { OffsetDateTime.parse(card.end) }.getOrDefault(card.draft.endAt)
                Text(card.title, style = MaterialTheme.typography.titleMedium)
                AssistantBadge(AssistantTimeFormatter.range(start, end, zone), MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    AssistantBadge(ShixuFormatters.categoryLabel(card.category))
                    AssistantBadge(ShixuFormatters.cognitiveLoadLabel(card.cognitiveLoad))
                    AssistantBadge(ShixuFormatters.flexibilityLabel(card.flexibility))
                }
                card.draft.energyAdvice?.let { AssistantEnergyAdvice(it) }
                if (proposal.status == AssistantActionProposal.Status.pending && proposal.kind == AssistantActionProposal.Kind.create_schedule) FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SuggestionChip(onClick = { onShift(30, false) }, label = { Text("+30分钟") }, enabled = editable)
                    SuggestionChip(onClick = { onShift(60, false) }, label = { Text("+1小时") }, enabled = editable)
                    SuggestionChip(onClick = { onShift(0, true) }, label = { Text("挪到明天") }, enabled = editable)
                }
                TextButton(onClick = { expanded = !expanded }, enabled = editable) {
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp)); Text(if (expanded) "收起微调" else "微调日程")
                }
                AnimatedVisibility(expanded, enter = if (motion) expandVertically() else EnterTransition.None, exit = if (motion) shrinkVertically() else ExitTransition.None) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(card.title, { text -> onEdit { it.copy(title = text) } }, label = { Text("标题") }, enabled = editable, modifier = Modifier.fillMaxWidth())
                        OutlinedButton(onClick = { editingTime = "start" }, enabled = editable, modifier = Modifier.fillMaxWidth()) { Text("开始 · ${AssistantTimeFormatter.point(start, zone)}") }
                        OutlinedButton(onClick = { editingTime = "end" }, enabled = editable, modifier = Modifier.fillMaxWidth()) { Text("结束 · ${AssistantTimeFormatter.point(end, zone)}") }
                        Text("分类", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { ScheduleCategory.entries.forEach { category -> FilterChip(card.category == category, { onEdit { it.copy(category = category) } }, label = { Text(ShixuFormatters.categoryLabel(category)) }, enabled = editable) } }
                        Text("认知负荷", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { CognitiveLoad.entries.forEach { load -> FilterChip(card.cognitiveLoad == load, { onEdit { it.copy(cognitiveLoad = load) } }, label = { Text(ShixuFormatters.cognitiveLoadLabel(load)) }, enabled = editable) } }
                        Text("时间弹性", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { Flexibility.entries.forEach { flexibility -> FilterChip(card.flexibility == flexibility, { onEdit { it.copy(flexibility = flexibility) } }, label = { Text(ShixuFormatters.flexibilityLabel(flexibility)) }, enabled = editable) } }
                    }
                }
                if (dirty) {
                    Text("已修改草稿，请重新核对冲突与精力后执行新提案。", color = color, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onRevise, enabled = editable) { Text("核对冲突并更新") }
                }
                if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.trigger_rescue) Text("此日程需救援，请向助手请求救援方案。", color = MaterialTheme.colorScheme.error)
                editingTime?.let { field -> AssistantDateTimePicker(if (field == "start") start else end, zone, if (field == "start") "开始日期" else "结束日期", { editingTime = null }) { selected ->
                    onEdit { if (field == "start") it.copy(start = selected.toString()) else it.copy(end = selected.toString()) }; editingTime = null
                } }
            }
            proposal.meeting?.let { meeting ->
                Text(meeting.title, style = MaterialTheme.typography.titleSmall)
                Text(AssistantTimeFormatter.range(meeting.startAt, meeting.endAt, zone), style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
                Text("${assistantWorkspaceName(proposal.workspaceId, workspaceNames)} · 参会人 ${meeting.participantIds.size} 位", style = MaterialTheme.typography.bodySmall)
            }
            proposal.rescueOptions?.options?.forEach { plan ->
                FilterChip(strategy == plan.strategy, { strategy = plan.strategy }, label = { Text("${ShixuFormatters.rescueStrategyLabel(plan.strategy)} · ${if (plan.feasible) "可行" else "不可行"}") }, enabled = editable && plan.feasible)
                Text(plan.summary, style = MaterialTheme.typography.bodySmall)
                Text("移动 ${plan.movedCount} 项 · 延后 ${plan.deferredCount} 项 · 恢复 ${plan.recoveryMinutes} 分钟", style = MaterialTheme.typography.labelMedium)
                if (strategy == plan.strategy) plan.diffItems.forEach { diff ->
                    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(diff.title, style = MaterialTheme.typography.titleSmall)
                        AssistantTimeMigration(diff.beforeStartAt, diff.beforeEndAt, diff.afterStartAt, diff.afterEndAt, zone, color)
                        AssistantBadge(diff.reasonLabel)
                    }
                }
            }
            conflicts.forEach { conflict ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Outlined.WarningAmber, null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(18.dp))
                    Text("${if (conflict.isHardConflict) "硬冲突" else "时间重叠"}：${conflict.title}\n${AssistantTimeFormatter.range(conflict.startAt, conflict.endAt, zone)}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (needsOverlap) Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(overlap, { overlap = it }, enabled = editable && conflicts.none { it.isHardConflict }, modifier = Modifier.semantics { contentDescription = "已审阅并同意软重叠" })
                Text("已审阅并同意软重叠", style = MaterialTheme.typography.bodySmall)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            if (proposal.status != AssistantActionProposal.Status.pending) AssistantBadge(when (proposal.status) {
                AssistantActionProposal.Status.applied -> if (receipt?.phase in setOf(ReceiptPhase.REVERTED, ReceiptPhase.REVERTED_UNSYNCED)) "已撤销" else "已执行"
                AssistantActionProposal.Status.reverted -> "已撤销"
                else -> "已忽略"
            })
            receipt?.let { Text(when (it.phase) {
                ReceiptPhase.EXECUTING, ReceiptPhase.UNCERTAIN -> "执行结果待核对，已阻止重复执行。请打开日历或团队核对。"
                ReceiptPhase.APPLIED_UNSYNCED -> "业务已执行；对话回执待同步。"
                ReceiptPhase.APPLIED -> "已执行并同步回执"
                ReceiptPhase.REVERTING, ReceiptPhase.REVERT_UNCERTAIN -> "撤销结果待核对，已阻止重复撤销。请打开日历核对。"
                ReceiptPhase.REVERTED_UNSYNCED -> "业务已撤销；撤销状态待同步。"
                ReceiptPhase.REVERTED -> "已撤销并同步回执"
                ReceiptPhase.FAILED -> "上次操作被服务端拒绝，请检查后重试。"
            }, style = MaterialTheme.typography.bodySmall) }
            if (proposal.status == AssistantActionProposal.Status.applied && proposal.appliedResourceId != null && proposal.kind in setOf(AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Kind.update_schedule, AssistantActionProposal.Kind.apply_rescue, AssistantActionProposal.Kind.confirm_meeting) && (receipt == null || receipt.phase == ReceiptPhase.APPLIED)) {
                OutlinedButton(onClick = onViewCalendar, enabled = !busy) { Icon(Icons.Outlined.CalendarMonth, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("查看日程") }
            }
            if (proposal.status in setOf(AssistantActionProposal.Status.applied, AssistantActionProposal.Status.reverted) && receipt?.canMarkReverted == true) {
                Button(onClick = onRevert, enabled = !busy) { Text("仅重试撤销状态同步") }
            } else if (proposal.status == AssistantActionProposal.Status.applied && proposal.appliedResourceId != null &&
                proposal.kind in setOf(AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Kind.apply_rescue) && (receipt == null || receipt.phase == ReceiptPhase.APPLIED)) {
                OutlinedButton(onClick = { confirmingUndo = true }, enabled = !busy) { Icon(Icons.AutoMirrored.Outlined.Undo, null, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("撤销本次执行") }
            }
            if (receipt?.canMarkApplied == true && proposal.status in setOf(AssistantActionProposal.Status.pending, AssistantActionProposal.Status.applied)) Button(onClick = { onConfirm(overlap, strategy) }, enabled = !busy) { Text("仅重试回执同步") }
            else if (stale && proposal.status == AssistantActionProposal.Status.pending) {
                Text("提案已超过 5 分钟，请重新核对后确认。", color = semantic.warning, style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onRefresh, enabled = !busy) { Text("重新核对并生成提案") }
            } else if (proposal.status == AssistantActionProposal.Status.pending) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!dirty) Button(onClick = { if (highImpact) confirming = true else onConfirm(overlap, strategy) }, enabled = editable && card?.draft?.suggestedAction != CaptureDraft.SuggestedAction.trigger_rescue && conflicts.none { it.isHardConflict } && (!needsOverlap || overlap) && (proposal.kind != AssistantActionProposal.Kind.apply_rescue || strategy != null)) { Text("确认执行") }
                TextButton(onClick = onDismiss, enabled = editable) { Text("忽略") }
            }
        }
    }
    if (confirmingUndo) AlertDialog(onDismissRequest = { confirmingUndo = false }, title = { Text("撤销本次执行？") },
        text = { Text(if (proposal.kind == AssistantActionProposal.Kind.create_schedule) "将删除本次新建的日程；会核对已保存或当前版本，后续变更会阻止删除。" else "将通过原救援快照恢复日程；后续冲突会阻止还原。") },
        confirmButton = { TextButton(onClick = { confirmingUndo = false; onRevert() }, enabled = !busy) { Text("确认撤销") } },
        dismissButton = { TextButton(onClick = { confirmingUndo = false }) { Text("保留安排") } })
    if (confirming) AlertDialog(onDismissRequest = { confirming = false }, title = { Text("确认执行此提案？") }, text = { Text(proposal.summary + "\n确认后将更新你的日程或团队安排。") },
        confirmButton = { TextButton(onClick = { confirming = false; onConfirm(overlap, strategy) }, enabled = editable && !stale) { Text("确认执行") } }, dismissButton = { TextButton(onClick = { confirming = false }) { Text("返回核对") } })
}

@Composable
private fun AssistantTimeMigration(beforeStart: OffsetDateTime?, beforeEnd: OffsetDateTime?, afterStart: OffsetDateTime, afterEnd: OffsetDateTime, zone: ZoneId, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        if (beforeStart != null && beforeEnd != null) Text(AssistantTimeFormatter.range(beforeStart, beforeEnd, zone), textDecoration = TextDecoration.LineThrough, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
        else Text("新增时段", style = MaterialTheme.typography.labelMedium)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, null, tint = color, modifier = Modifier.size(18.dp))
            Text(AssistantTimeFormatter.range(afterStart, afterEnd, zone), color = color, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
        }
    }
}

@Composable
private fun AssistantBadge(text: String, background: Color = MaterialTheme.colorScheme.surfaceContainerHigh, foreground: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Surface(color = background, contentColor = foreground, shape = MaterialTheme.shapes.extraLarge) { Text(text, Modifier.padding(horizontal = 8.dp, vertical = 4.dp), style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle)) }
}

@Composable
private fun AssistantEnergyAdvice(advice: CaptureEnergyAdvice) {
    val semantic = LocalShixuSemanticColors.current
    val (background, foreground) = when (advice.tier) {
        EnergyTier.peak -> semantic.peakContainer to semantic.peak
        EnergyTier.steady -> semantic.steadyContainer to semantic.steady
        EnergyTier.strained -> semantic.strainedContainer to semantic.strained
        EnergyTier.depleted -> semantic.depletedContainer to semantic.depleted
    }
    val freshness = rememberFreshnessBadgeSpec(advice.dataFreshness)
    AssistantBadge("精力 ${advice.predictedScore} · ${ShixuFormatters.tierShortLabel(advice.tier)}", background, foreground)
    Text(advice.summary, style = MaterialTheme.typography.bodySmall)
    Text(freshness.label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
}
