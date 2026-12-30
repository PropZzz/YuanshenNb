package app.shixu.feature.schedule

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import java.time.Duration
import java.time.OffsetDateTime
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.DiffOp
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.RescueAIAnalysisDTO
import app.shixu.core.network.generated.models.RescueOptionPlan
import app.shixu.core.network.generated.models.RescueSnapshotStatus
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.SecondaryPanel
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private val RESCUE_DURATION_PRESETS = listOf(30 to "30分", 60 to "1小时", 90 to "1.5小时", 120 to "2小时")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RescueBottomSheet(
    state: RescueSheetState,
    selectedDay: LocalDate,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onSelectTab: (Boolean) -> Unit,
    onUpdateState: ((RescueSheetState) -> RescueSheetState) -> Unit,
    onPreview: () -> Unit,
    onApply: () -> Unit,
    onUndoSnapshot: (UUID) -> Unit,
) {
    val applying = androidx.compose.runtime.rememberUpdatedState(state.isApplying || state.undoingSnapshotId != null)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !applying.value || it != androidx.compose.material3.SheetValue.Hidden },
    )
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    var pickingDeadlineTime by rememberSaveable { mutableStateOf(false) }
    var customDurationOpen by rememberSaveable { mutableStateOf(false) }
    var customDurationText by rememberSaveable(state.urgentDurationMinutes) {
        mutableStateOf(state.urgentDurationMinutes.toString())
    }

    val scroll = rememberScrollState()
    androidx.compose.runtime.LaunchedEffect(state.showHistoryTab) {
        scroll.scrollTo(0)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = glass.sheetBackground,
    ) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.94f)) {
            Column(
                modifier =
                    Modifier.weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(scroll)
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .padding(bottom = 26.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                GlacierSheetHeader(
                    title = "日程救援",
                    subtitle = chineseDay.format(selectedDay) + " · 非破坏性重排预览",
                    onDismiss = onDismiss,
                )

                WorkbenchSegments(
                    options =
                        listOf(false to "生成方案", true to "历史记录 (${state.historySnapshots.size})"),
                    selection = state.showHistoryTab,
                    onSelect = onSelectTab,
                )

                state.errorMessage?.takeIf { state.showHistoryTab || state.options.isEmpty() }?.let { err ->
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "操作提示",
                        message = err,
                    )
                }

                state.successMessage?.let { ok ->
                    StateBanner(
                        tone = TagTone.positive,
                        icon = Icons.Outlined.CheckCircleOutline,
                        title = "日程已更新",
                        message = ok,
                    )
                }

                if (!state.showHistoryTab) {
                    SecondaryPanel(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "发生了什么",
                                style = MaterialTheme.typography.labelLarge,
                                color = colors.onSurface,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RescueTriggerReason.entries.forEach { reason ->
                                    val label =
                                        when (reason) {
                                            RescueTriggerReason.urgent_task -> "突发任务"
                                            RescueTriggerReason.wearable_fatigue -> "精力不足"
                                            RescueTriggerReason.team_meeting_overload -> "会议太密"
                                        }
                                    GlacierChoicePill(
                                        label = label,
                                        selected = state.triggerReason == reason,
                                        onClick = {
                                            onUpdateState {
                                                it.copy(triggerReason = reason, errorMessage = null)
                                            }
                                        },
                                    )
                                }
                            }

                            if (state.triggerReason == RescueTriggerReason.urgent_task) {
                                HairlineDivider()

                                OutlinedTextField(
                                    value = state.urgentTitle,
                                    onValueChange = { txt ->
                                        onUpdateState {
                                            it.copy(urgentTitle = txt, errorMessage = null)
                                        }
                                    },
                                    label = { Text("紧急任务") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = SecondaryFieldShape,
                                    colors = secondaryFieldColors(),
                                )

                                val isCustomDuration =
                                    customDurationOpen || RESCUE_DURATION_PRESETS.none { it.first == state.urgentDurationMinutes }
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    RESCUE_DURATION_PRESETS.forEach { (mins, label) ->
                                        GlacierChoicePill(
                                            label = label,
                                            selected = !isCustomDuration && state.urgentDurationMinutes == mins,
                                            onClick = {
                                                customDurationOpen = false
                                                customDurationText = mins.toString()
                                                onUpdateState {
                                                    it.copy(urgentDurationMinutes = mins)
                                                }
                                            },
                                        )
                                    }
                                    GlacierChoicePill(
                                        label =
                                            if (isCustomDuration && RESCUE_DURATION_PRESETS.none { it.first == state.urgentDurationMinutes }) {
                                                "自定义 · ${state.urgentDurationMinutes}分"
                                            } else {
                                                "自定义"
                                            },
                                        selected = isCustomDuration,
                                        onClick = {
                                            customDurationOpen = true
                                            customDurationText = state.urgentDurationMinutes.toString()
                                        },
                                    )
                                }
                                if (isCustomDuration) {
                                    OutlinedTextField(
                                        value = customDurationText,
                                        onValueChange = { txt ->
                                            val digits = txt.filter { it.isDigit() }.take(3)
                                            customDurationText = digits
                                            val parsed = digits.toIntOrNull()
                                            if (parsed != null && parsed in 15..480) {
                                                onUpdateState {
                                                    it.copy(urgentDurationMinutes = parsed, errorMessage = null)
                                                }
                                            }
                                        },
                                        label = { Text("自定义时长（15–480 分钟）") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = SecondaryFieldShape,
                                        colors = secondaryFieldColors(),
                                    )
                                }

                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    CognitiveLoad.entries.forEach { load ->
                                        GlacierChoicePill(
                                            label = ShixuFormatters.cognitiveLoadLabel(load),
                                            selected = state.urgentCognitiveLoad == load,
                                            onClick = {
                                                onUpdateState {
                                                    it.copy(urgentCognitiveLoad = load)
                                                }
                                            },
                                        )
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "截止时间",
                                        style = MaterialTheme.typography.labelLarge,
                                        color = colors.onSurface,
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        GlacierChoicePill(
                                            label = "今天",
                                            selected = state.urgentDeadlineDayOffset == 0,
                                            onClick = {
                                                onUpdateState {
                                                    it.copy(urgentDeadlineDayOffset = 0)
                                                }
                                            },
                                        )
                                        GlacierChoicePill(
                                            label = "明天",
                                            selected = state.urgentDeadlineDayOffset == 1,
                                            onClick = {
                                                onUpdateState {
                                                    it.copy(urgentDeadlineDayOffset = 1)
                                                }
                                            },
                                        )
                                        GlacierChoicePill(
                                            label =
                                                ShixuFormatters.formatMinuteOfDay(
                                                    state.urgentDeadlineMinuteOfDay.toLong()
                                                ),
                                            selected = true,
                                            leadingIcon = Icons.Outlined.Schedule,
                                            onClick = { pickingDeadlineTime = true },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = onPreview,
                        enabled = !state.isPreviewLoading && !state.isApplying,
                        shape = CircleShape,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (state.isPreviewLoading) "正在规划方案..." else "查看调整方案")
                    }

                    if (state.options.isNotEmpty()) {
                        if (state.aiAnalysis != null || state.currentEnergyScore != null) {
                            RescueDiagnosticCard(
                                energyScore = state.currentEnergyScore,
                                energyTier = state.currentEnergyTier,
                                analysis = state.aiAnalysis,
                            )
                        }

                        Text(
                            text = "选择方案可预览调整，固定日程与团队会议保持不变。",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )

                        val hasServerRecommendation = state.options.any { it.recommended }
                        state.options.forEach { plan ->
                            RescuePlanCard(
                                plan = plan,
                                selected = plan.strategy == state.selectedStrategy,
                                recommended = if (hasServerRecommendation) plan.recommended else plan == state.options.firstOrNull { it.feasible },
                                zoneId = zoneId,
                                onSelect = {
                                    onUpdateState { it.copy(selectedStrategy = plan.strategy) }
                                },
                            )
                        }
                    }
                } else {
                    RescueHistoryContent(state, zoneId, { onSelectTab(true) }, onUndoSnapshot)
                }
            }
            if (!state.showHistoryTab && state.options.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(glass.sheetBackground)
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        state.errorMessage ?: "确认后才会调整日程，可在调整记录中撤销。",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.errorMessage == null) colors.onSurfaceVariant else colors.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    Button(
                        onClick = onApply,
                        enabled =
                            !state.isApplying &&
                                state.options.any {
                                    it.strategy == state.selectedStrategy && it.feasible
                                },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = CircleShape,
                    ) {
                        Text(
                            if (state.isApplying) "正在更新日程…" else "确认调整日程 · " +
                                ShixuFormatters.rescueStrategyLabel(state.selectedStrategy),
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }
        }
    }

    if (pickingDeadlineTime) {
        val timeState =
            rememberTimePickerState(
                initialHour = state.urgentDeadlineMinuteOfDay / 60,
                initialMinute = state.urgentDeadlineMinuteOfDay % 60,
                is24Hour = true,
            )
        var preciseInput by rememberSaveable { mutableStateOf(false) }
        GlacierAlertDialog(
            onDismissRequest = { pickingDeadlineTime = false },
            title = { Text("选择截止时间") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (preciseInput) TimeInput(state = timeState) else TimePicker(state = timeState)
                    TextButton(onClick = { preciseInput = !preciseInput }) {
                        Text(if (preciseInput) "使用时钟选择" else "精确输入时间")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pickingDeadlineTime = false }) { Text("取消") }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateState {
                            it.copy(
                                urgentDeadlineMinuteOfDay = timeState.hour * 60 + timeState.minute
                            )
                        }
                        pickingDeadlineTime = false
                    }
                ) {
                    Text("确定")
                }
            },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RescueDiagnosticCard(
    energyScore: Int?,
    energyTier: EnergyTier?,
    analysis: RescueAIAnalysisDTO?,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    SecondaryPanel(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    analysis?.headline ?: "当前精力状态评估",
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
            }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (energyScore != null) {
                    val tierText = when (energyTier) {
                        EnergyTier.peak -> "精力充沛"
                        EnergyTier.steady -> "状态平稳"
                        EnergyTier.strained -> "有点累了"
                        EnergyTier.depleted -> "该歇歇了"
                        null -> ""
                    }
                    Text(
                        "当前精力 ${energyScore} 分" + if (tierText.isNotEmpty()) " · $tierText" else "",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = semantic.peak,
                        modifier = Modifier.clip(CircleShape).background(semantic.peakContainer).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                if (analysis != null) {
                    val sourceLabel = if (analysis.source == RescueAIAnalysisDTO.Source.llm) {
                        "AI 建议" + (analysis.model?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                    } else {
                        "贴心建议"
                    }
                    Text(
                        sourceLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.clip(CircleShape).background(colors.surfaceContainerLow).padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            analysis?.energyAssessment?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            analysis?.reasoning?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            analysis?.taskInsights?.forEach { insight ->
                Text(
                    "• ${insight.title}：${insight.recommendation}",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
            analysis?.suggestedAdjustments?.forEach { tip ->
                Text(
                    "• $tip",
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RescuePlanCard(
    plan: RescueOptionPlan,
    selected: Boolean,
    recommended: Boolean,
    zoneId: ZoneId,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val glass = LocalShixuGlassTokens.current
    val shape = RoundedCornerShape(20.dp)
    SecondaryPanel(
        modifier =
            Modifier.fillMaxWidth()
                .clip(shape)
                .selectable(selected, role = Role.RadioButton, onClick = onSelect)
                .then(if (selected) Modifier.border(1.8.dp, colors.primary, shape) else Modifier),
        shape = shape,
        selected = selected,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    ShixuFormatters.rescueStrategyLabel(plan.strategy),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (recommended)
                    Text(
                        "推荐",
                        color = semantic.peak,
                        style = MaterialTheme.typography.labelSmall,
                        modifier =
                            Modifier.clip(CircleShape)
                                .background(semantic.peakContainer)
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                RadioButton(selected = selected, onClick = null, modifier = Modifier.size(24.dp))
            }
            if (!selected) {
                Text(
                    plan.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
                Text(
                    "调整 ${plan.movedCount} 项 · 顺延 ${plan.deferredCount} 项 · 恢复 ${plan.recoveryMinutes} 分钟",
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = colors.onSurfaceVariant,
                )
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "移动 ${plan.movedCount} 项灵活日程",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        modifier =
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceContainerLow)
                                .padding(6.dp),
                    )
                    Text(
                        "恢复 ${plan.recoveryMinutes} 分钟",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        modifier =
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceContainerLow)
                                .padding(6.dp),
                    )
                    Text(
                        "精力匹配 ${plan.energyMatchScore}分",
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        modifier =
                            Modifier.clip(RoundedCornerShape(8.dp))
                                .background(colors.surfaceContainerLow)
                                .padding(6.dp),
                    )
                }
                val fatigueLabel = when (plan.fatigueRiskLevel) {
                    RescueOptionPlan.FatigueRiskLevel.high -> "容易累，记得歇歇"
                    RescueOptionPlan.FatigueRiskLevel.moderate -> "稍微有点满"
                    RescueOptionPlan.FatigueRiskLevel.low -> "节奏轻松"
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        fatigueLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (plan.fatigueRiskLevel == RescueOptionPlan.FatigueRiskLevel.high) semantic.depleted else semantic.peak,
                        modifier =
                            Modifier.clip(CircleShape)
                                .background(if (plan.fatigueRiskLevel == RescueOptionPlan.FatigueRiskLevel.high) colors.errorContainer else semantic.peakContainer)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                    plan.explanationTags.forEach { tag ->
                        Text(
                            tag.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            modifier =
                                Modifier.clip(CircleShape)
                                    .background(colors.surfaceContainerLow)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                }
                if (!plan.feasible)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            Icons.Outlined.WarningAmber,
                            null,
                            tint = semantic.depleted,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            plan.summary.ifBlank { "当前方案不可应用，请修改条件" },
                            color = semantic.depleted,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                HairlineDivider()
                val changes = plan.diffItems.filter { it.op != DiffOp.unchanged }
                val affected = changes.filter { it.beforeStartAt != null && it.beforeEndAt != null }
                if (affected.isNotEmpty()) {
                    val minutes = affected.sumOf { Duration.between(it.beforeStartAt, it.beforeEndAt).toMinutes() }
                    Text("调整 ${affected.size} 项原日程 · 涉及 $minutes 分钟", style = MaterialTheme.typography.titleSmall)
                }
                if (changes.isEmpty() && plan.feasible)
                    Text(
                        "该方案无需更改日程",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                val fixed = plan.diffItems.filter { it.op == DiffOp.unchanged }
                var expanded by rememberSaveable(plan.optionHash) { mutableStateOf(!plan.feasible) }
                changes.sortedWith(compareBy({ it.op != DiffOp.create }, { it.afterStartAt.toInstant() })).forEach { diff ->
                    val recovery =
                        diff.op == DiffOp.create && diff.category == ScheduleCategory.recovery
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (recovery) semantic.peakContainer else colors.surfaceContainerLow
                            )
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        val kind = when {
                            recovery -> "新增休息"
                            diff.op == DiffOp.create -> "新增任务"
                            diff.op == DiffOp.defer -> "顺延"
                            else -> "调整"
                        }
                        val duration = Duration.between(diff.afterStartAt, diff.afterEndAt).toMinutes()
                        Text("$kind · $duration 分钟", style = MaterialTheme.typography.labelMedium, color = colors.primary)
                        Text(diff.title, style = MaterialTheme.typography.titleSmall)
                        val beforeStart = diff.beforeStartAt
                        val beforeEnd = diff.beforeEndAt
                        if (beforeStart != null && beforeEnd != null) {
                            Text(
                                "原时段  " + rescueRange(beforeStart, beforeEnd, zoneId),
                                style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Text(
                            (if (beforeStart != null) "调整后  " else "安排在  ") +
                                rescueRange(diff.afterStartAt, diff.afterEndAt, zoneId),
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                            color = colors.primary, fontWeight = FontWeight.SemiBold,
                        )
                        val beforeEnergy = diff.beforeEnergyScore
                        val afterEnergy = diff.afterEnergyScore
                        if (beforeEnergy != null && afterEnergy != null) {
                            Text(
                                "精力 ${beforeEnergy} → ${afterEnergy}分",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = colors.primary,
                            )
                        } else if (afterEnergy != null) {
                            Text(
                                "目标时段精力 ${afterEnergy}分",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = colors.primary,
                            )
                        }
                        if (diff.reasonLabel.isNotBlank())
                            Text(
                                diff.reasonLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant,
                            )
                    }
                }
                if (fixed.isNotEmpty()) {
                    androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                        Text((if (expanded) "收起" else "查看") + "不变的日程与原因（${fixed.size}）")
                    }
                    if (expanded) fixed.forEach { item ->
                        Text(item.title + " · " + rescueRange(item.afterStartAt, item.afterEndAt, zoneId),
                            style = MaterialTheme.typography.labelLarge)
                        Text(item.reasonLabel, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

private fun rescueRange(start: OffsetDateTime, end: OffsetDateTime, zone: ZoneId): String {
    val finish = end.atZoneSameInstant(zone)
    val pattern = if (finish.toLocalDate() == start.atZoneSameInstant(zone).toLocalDate()) "HH:mm" else "MM-dd HH:mm"
    return ShixuFormatters.formatDateTime(start, zone) + "–" +
        finish.format(java.time.format.DateTimeFormatter.ofPattern(pattern))
}

@Composable
internal fun RescueHistoryContent(
    state: RescueSheetState,
    zoneId: ZoneId,
    onRetry: () -> Unit,
    onUndo: (UUID) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }
    if (state.historyLoading) {
        Text("正在刷新调整记录…", style = MaterialTheme.typography.bodyMedium)
    } else if (state.historyError != null) {
        StateBanner(
            tone = TagTone.warning, icon = Icons.Outlined.WarningAmber,
            title = if (state.historySnapshots.isEmpty()) "调整记录加载失败" else "记录未能刷新，以下为上次结果",
            message = state.historyError,
        )
        OutlinedButton(onClick = onRetry, enabled = state.undoingSnapshotId == null) { Text("重新加载记录") }
    } else if (state.historySnapshots.isEmpty()) {
        Text("暂无调整记录，采用方案后可在这里查看。", style = MaterialTheme.typography.bodyMedium)
    }
    state.historySnapshots.forEach { snap ->
        val before = snap.beforeItems.associateBy { it.id }
        val changes = snap.afterItems.filter { item ->
            val old = before[item.id]
            old == null || old.startAt.toInstant() != item.startAt.toInstant() || old.endAt.toInstant() != item.endAt.toInstant()
        }
        val applied = snap.status == RescueSnapshotStatus.applied
        SecondaryPanel(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(ShixuFormatters.rescueStrategyLabel(snap.strategy), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    Text(if (applied) "已生效" else "已撤销", color = if (applied) colors.primary else colors.onSurfaceVariant)
                }
                Text("${snap.localDay} · 变动 ${changes.size} 项", style = MaterialTheme.typography.bodyMedium)
                Text("应用于 " + ShixuFormatters.formatDateTime(snap.appliedAt, zoneId), style = MaterialTheme.typography.bodySmall)
                if (applied && snap.id == state.blockedUndoId) {
                    Text("日程已变化，无法安全恢复", color = colors.error)
                } else if (applied && confirming == snap.id.toString()) {
                    HairlineDivider()
                    Text("确认撤销这次调整？", style = MaterialTheme.typography.titleSmall)
                    changes.forEach { item ->
                        val old = before[item.id]
                        Text(if (old == null) "移除新增 · " + item.title else
                            "恢复 · " + item.title + " · " + rescueRange(old.startAt, old.endAt, zoneId))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { confirming = null }) { Text("保留调整") }
                        Button(onClick = { confirming = null; onUndo(snap.id) },
                            enabled = state.undoingSnapshotId == null && !state.historyLoading && state.historyError == null) {
                            Text("确认撤销")
                        }
                    }
                } else if (applied) {
                    OutlinedButton(onClick = { confirming = snap.id.toString() },
                        enabled = state.undoingSnapshotId == null && !state.historyLoading && state.historyError == null) {
                        Text(if (state.undoingSnapshotId == snap.id) "恢复中…" else "撤销此次调整")
                    }
                }
            }
        }
    }
}
