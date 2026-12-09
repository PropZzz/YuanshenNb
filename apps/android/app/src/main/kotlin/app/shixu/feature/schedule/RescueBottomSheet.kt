package app.shixu.feature.schedule

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Undo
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.DiffOp
import app.shixu.core.network.generated.models.RescueOptionPlan
import app.shixu.core.network.generated.models.RescueSnapshotStatus
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private val RESCUE_DURATION_PRESETS = listOf(
    30 to "30分",
    60 to "1小时",
    90 to "1.5小时",
    120 to "2小时",
)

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
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    var pickingDeadlineTime by rememberSaveable { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = glass.sheetBackground,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlacierSheetHeader(
                title = "日程救援",
                subtitle = selectedDay.toString(),
                onDismiss = onDismiss,
            )

            WorkbenchSegments(
                options = listOf(
                    false to "生成方案",
                    true to "历史记录 (${state.historySnapshots.size})",
                ),
                selection = state.showHistoryTab,
                onSelect = onSelectTab,
            )

            state.errorMessage?.let { err ->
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
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    strong = false,
                    elevation = 2.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("发生了什么", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            RescueTriggerReason.entries.forEach { reason ->
                                val label = when (reason) {
                                    RescueTriggerReason.urgent_task -> "突发任务"
                                    RescueTriggerReason.wearable_fatigue -> "精力不足"
                                    RescueTriggerReason.team_meeting_overload -> "会议太密"
                                }
                                GlacierChoicePill(
                                    label = label,
                                    selected = state.triggerReason == reason,
                                    onClick = { onUpdateState { it.copy(triggerReason = reason, errorMessage = null) } },
                                )
                            }
                        }

                        if (state.triggerReason == RescueTriggerReason.urgent_task) {
                            HairlineDivider()

                            OutlinedTextField(
                                value = state.urgentTitle,
                                onValueChange = { txt -> onUpdateState { it.copy(urgentTitle = txt, errorMessage = null) } },
                                label = { Text("紧急任务") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                RESCUE_DURATION_PRESETS.forEach { (mins, label) ->
                                    GlacierChoicePill(
                                        label = label,
                                        selected = state.urgentDurationMinutes == mins,
                                        onClick = { onUpdateState { it.copy(urgentDurationMinutes = mins) } },
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CognitiveLoad.entries.forEach { load ->
                                    GlacierChoicePill(
                                        label = ShixuFormatters.cognitiveLoadLabel(load),
                                        selected = state.urgentCognitiveLoad == load,
                                        onClick = { onUpdateState { it.copy(urgentCognitiveLoad = load) } },
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("截止时间", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    GlacierChoicePill(
                                        label = "今天",
                                        selected = state.urgentDeadlineDayOffset == 0,
                                        onClick = { onUpdateState { it.copy(urgentDeadlineDayOffset = 0) } },
                                    )
                                    GlacierChoicePill(
                                        label = "明天",
                                        selected = state.urgentDeadlineDayOffset == 1,
                                        onClick = { onUpdateState { it.copy(urgentDeadlineDayOffset = 1) } },
                                    )
                                    GlacierChoicePill(
                                        label = ShixuFormatters.formatMinuteOfDay(state.urgentDeadlineMinuteOfDay.toLong()),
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
                    enabled = !state.isPreviewLoading,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.isPreviewLoading) "正在规划方案..." else "查看调整方案")
                }

                if (state.options.isNotEmpty()) {
                    Text(
                        text = "固定日程与团队会议保持不变，选择一套方案即可应用",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )

                    state.options.forEach { plan ->
                        RescuePlanCard(
                            plan = plan,
                            selected = plan.strategy == state.selectedStrategy,
                            zoneId = zoneId,
                            onSelect = { onUpdateState { it.copy(selectedStrategy = plan.strategy) } },
                        )
                    }

                    Button(
                        onClick = onApply,
                        enabled = !state.isApplying,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            if (state.isApplying) {
                                "正在更新日程..."
                            } else {
                                "采用「${ShixuFormatters.rescueStrategyLabel(state.selectedStrategy)}」"
                            },
                        )
                    }
                }
            } else {
                if (state.historyLoading && state.historySnapshots.isEmpty()) {
                    Text("正在加载历史记录...", style = MaterialTheme.typography.bodyMedium)
                } else if (state.historySnapshots.isEmpty()) {
                    Text(
                        text = "暂无调整记录，采用方案后可随时撤销恢复。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                } else {
                    state.historySnapshots.forEach { snap ->
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(20.dp),
                            strong = false,
                            elevation = 2.dp,
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = "${ShixuFormatters.rescueStrategyLabel(snap.strategy)} · ${snap.localDay}",
                                        style = MaterialTheme.typography.titleSmall,
                                    )
                                    Text(
                                        text = if (snap.status == RescueSnapshotStatus.applied) "已生效" else "已撤销",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (snap.status == RescueSnapshotStatus.applied) {
                                            semantic.positive
                                        } else {
                                            colors.onSurfaceVariant
                                        },
                                    )
                                }
                                Text(
                                    text = "应用时间 ${ShixuFormatters.formatDateTime(snap.appliedAt, zoneId)} · 变动 ${snap.beforeItems.size} → ${snap.afterItems.size} 项",
                                    style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                                )
                                if (snap.status == RescueSnapshotStatus.applied) {
                                    OutlinedButton(
                                        onClick = { onUndoSnapshot(snap.id) },
                                        enabled = state.undoingSnapshotId != snap.id,
                                        shape = CircleShape,
                                    ) {
                                        Icon(Icons.AutoMirrored.Outlined.Undo, contentDescription = null)
                                        Text(
                                            text = if (state.undoingSnapshotId == snap.id) "恢复中..." else "撤销此次调整",
                                            modifier = Modifier.padding(start = 6.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pickingDeadlineTime) {
        val timeState = rememberTimePickerState(
            initialHour = state.urgentDeadlineMinuteOfDay / 60,
            initialMinute = state.urgentDeadlineMinuteOfDay % 60,
            is24Hour = true,
        )
        GlacierAlertDialog(
            onDismissRequest = { pickingDeadlineTime = false },
            title = { Text("选择截止时间") },
            text = { TimeInput(state = timeState) },
            dismissButton = { TextButton(onClick = { pickingDeadlineTime = false }) { Text("取消") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateState {
                            it.copy(urgentDeadlineMinuteOfDay = timeState.hour * 60 + timeState.minute)
                        }
                        pickingDeadlineTime = false
                    },
                ) { Text("确定") }
            },
        )
    }
}

@Composable
private fun RescuePlanCard(
    plan: RescueOptionPlan,
    selected: Boolean,
    zoneId: ZoneId,
    onSelect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.985f)
            .clip(shape)
            .then(
                if (selected) Modifier.border(1.5.dp, colors.primary, shape) else Modifier,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onSelect,
            ),
        shape = shape,
        strong = selected,
        prismEdge = selected,
        elevation = if (selected) 5.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = ShixuFormatters.rescueStrategyLabel(plan.strategy),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (plan.feasible) "安排顺畅" else "时间较紧",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (plan.feasible) semantic.positive else semantic.depleted,
                )
            }
            Text(plan.summary, style = MaterialTheme.typography.bodySmall)
            Text(
                text = "调整 ${plan.movedCount} 项 · 顺延 ${plan.deferredCount} 项 · 休息 ${plan.recoveryMinutes} 分钟",
                style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                color = colors.onSurfaceVariant,
            )
            HairlineDivider()
            plan.diffItems.filter { it.op != DiffOp.unchanged }.forEach { diff ->
                val opLabel = when (diff.op) {
                    DiffOp.create -> "新增"
                    DiffOp.move -> "调整"
                    DiffOp.defer -> "顺延"
                    DiffOp.unchanged -> "不变"
                }
                val afterRange = ShixuFormatters.formatTimeRange(diff.afterStartAt, diff.afterEndAt, zoneId)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "$opLabel · ${diff.title} → $afterRange",
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = diff.reasonLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
