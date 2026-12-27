package app.shixu.feature.schedule

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.SchedulePresentation.AttributeTag
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.components.CustomDurationInput
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.TabularNumeralStyle

private val DURATION_PRESETS = listOf(
    30 to "30分",
    45 to "45分",
    60 to "1小时",
    90 to "1.5小时",
    120 to "2小时",
)

private val REMINDER_PRESETS = listOf(
    0 to "不提醒",
    5 to "5分钟",
    10 to "10分钟",
    15 to "15分钟",
    30 to "30分钟",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ScheduleEditorSheet(
    state: ScheduleEditorState,
    @Suppress("UNUSED_PARAMETER") isOffline: Boolean = false,
    onUpdate: ((ScheduleEditorState) -> ScheduleEditorState) -> Unit,
    onSave: (Boolean) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
    onAdjustWithAI: (() -> Unit)? = null,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val glass = LocalShixuGlassTokens.current
    val palette = MaterialTheme.colorScheme
    val isTeamManaged = state.isTeamManagedMeeting
    val itemKey = state.editingItem?.id?.toString()
    var title by rememberSaveable(itemKey) { mutableStateOf(state.title) }
    var notes by rememberSaveable(itemKey) { mutableStateOf(state.notes) }
    var customDuration by rememberSaveable(itemKey) { mutableStateOf(false) }
    var confirmingCancellation by rememberSaveable { mutableStateOf(false) }
    var moreExpanded by rememberSaveable(itemKey) { mutableStateOf(state.editingItem != null) }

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
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlacierSheetHeader(
                title = when {
                    state.editingItem == null -> "新建日程"
                    isTeamManaged -> "团队会议"
                    else -> "编辑日程"
                },
                onDismiss = onDismiss,
            )

            if (state.editingItem != null && onAdjustWithAI != null) {
                OutlinedButton(
                    onClick = onAdjustWithAI,
                    enabled = !state.isSaving,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    shape = CircleShape,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.AutoAwesome,
                        contentDescription = null,
                        tint = palette.secondary,
                        modifier = Modifier
                            .padding(end = 6.dp)
                            .size(16.dp),
                    )
                    Text("让 AI 调整此日程")
                }
            }

            if (isTeamManaged) {
                StateBanner(
                    tone = TagTone.neutral,
                    icon = Icons.Outlined.Lock,
                    title = "团队会议",
                    message = "可编辑备注、提醒或标记完成；调整时间请前往「团队」。",
                )
            }

            // 1. 标题
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("标题", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                    OutlinedTextField(
                        value = title,
                        onValueChange = { text ->
                            title = text
                            onUpdate { it.copy(title = text, errorMessage = null) }
                        },
                        placeholder = { Text("想安排什么？") },
                        enabled = !isTeamManaged,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (!isTeamManaged) {
                // 2. 时间与时长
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
                        Text("时间与时长", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                        EditorTimeField("开始时间", state.startMinuteOfDay) { minute ->
                            onUpdate { it.copy(startMinuteOfDay = minute) }
                        }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            DURATION_PRESETS.forEach { (mins, label) ->
                                GlacierChoicePill(
                                    label = label,
                                    selected = state.durationMinutes == mins,
                                    onClick = {
                                        customDuration = false
                                        onUpdate { it.copy(durationMinutes = mins) }
                                    },
                                )
                            }
                            val custom = DURATION_PRESETS.none { it.first == state.durationMinutes }
                            GlacierChoicePill(
                                label = if (custom) "自定义 · ${state.durationMinutes}分" else "自定义时间",
                                selected = custom,
                                onClick = { customDuration = !customDuration },
                            )
                        }
                        if (customDuration && !isTeamManaged) {
                            CustomDurationInput("自定义日程时长", state.durationMinutes, { customDuration = false }) { minutes ->
                                customDuration = false
                                onUpdate { it.copy(durationMinutes = minutes) }
                            }
                        }
                    }
                }

                // 3. 类别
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
                        Text("类别", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ScheduleCategory.entries.forEach { cat ->
                                GlacierChoicePill(
                                    label = ShixuFormatters.categoryLabel(cat),
                                    selected = state.category == cat,
                                    onClick = { onUpdate { it.copy(category = cat) } },
                                )
                            }
                        }
                    }
                }
            }

            // 4. 开始前提醒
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
                    Text("开始前提醒", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        REMINDER_PRESETS.forEach { (rem, label) ->
                            GlacierChoicePill(
                                label = label,
                                selected = state.reminderMinutes == rem,
                                onClick = { onUpdate { it.copy(reminderMinutes = rem) } },
                            )
                        }
                    }
                }
            }

            // 5. 更多选项（默认创建时折叠）
            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val toggleInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidPressScale(interactionSource = toggleInteraction, pressedScale = 0.985f)
                            .clickable(
                                interactionSource = toggleInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { moreExpanded = !moreExpanded },
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "更多选项",
                                style = MaterialTheme.typography.labelLarge,
                                color = palette.onSurface,
                            )
                            Text(
                                text = if (isTeamManaged) {
                                    "备注 · 执行状态"
                                } else {
                                    "备注 · 精力强度 · 调整方式 · 截止时间"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            imageVector = if (moreExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                            contentDescription = if (moreExpanded) "收起更多选项" else "展开更多选项",
                            tint = palette.onSurfaceVariant,
                        )
                    }

                    AnimatedVisibility(visible = moreExpanded) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            HairlineDivider()

                            OutlinedTextField(
                                value = notes,
                                onValueChange = { text ->
                                    notes = text
                                    onUpdate { it.copy(notes = text) }
                                },
                                label = { Text("备注") },
                                placeholder = { Text("补充说明（可选）") },
                                minLines = 2,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth(),
                            )

                            if (!isTeamManaged) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("显示标签", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        GlacierChoicePill(
                                            label = "无",
                                            selected = state.attributeTag == null,
                                            onClick = { onUpdate { it.copy(attributeTag = null) } },
                                        )
                                        AttributeTag.entries.forEach { tag ->
                                            GlacierChoicePill(
                                                label = tag.appearance.label,
                                                selected = state.attributeTag == tag,
                                                onClick = { onUpdate { it.copy(attributeTag = tag) } },
                                            )
                                        }
                                    }
                                    state.editingItem?.presentation?.goalTitle?.let {
                                        Text(
                                            text = "关联目标 · $it",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.onSurfaceVariant,
                                        )
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("投入强度", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        CognitiveLoad.entries.forEach { load ->
                                            GlacierChoicePill(
                                                label = ShixuFormatters.cognitiveLoadLabel(load),
                                                selected = state.cognitiveLoad == load,
                                                onClick = { onUpdate { it.copy(cognitiveLoad = load) } },
                                            )
                                        }
                                    }
                                }

                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("调整方式", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Flexibility.entries.forEach { flex ->
                                            GlacierChoicePill(
                                                label = ShixuFormatters.flexibilityLabel(flex),
                                                selected = state.flexibility == flex,
                                                onClick = { onUpdate { it.copy(flexibility = flex) } },
                                            )
                                        }
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("截止时间", style = MaterialTheme.typography.bodyMedium, color = palette.onSurface)
                                    Switch(
                                        checked = state.hasDeadline,
                                        onCheckedChange = { checked -> onUpdate { it.copy(hasDeadline = checked) } },
                                    )
                                }

                                if (state.hasDeadline) {
                                    EditorTimeField("截止时间", state.deadlineMinuteOfDay) { minute ->
                                        onUpdate { it.copy(deadlineMinuteOfDay = minute) }
                                    }
                                }
                            }

                            if (state.editingItem != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("执行状态", style = MaterialTheme.typography.labelLarge, color = palette.onSurface)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        val allowed = if (isTeamManaged) {
                                            listOf(state.editingItem.status, ScheduleStatus.completed).distinct()
                                        } else {
                                            listOf(ScheduleStatus.planned, ScheduleStatus.in_progress, ScheduleStatus.completed)
                                        }
                                        allowed.forEach { st ->
                                            GlacierChoicePill(
                                                label = ShixuFormatters.scheduleStatusLabel(st),
                                                selected = state.status == st,
                                                onClick = { onUpdate { it.copy(status = st) } },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            state.overlapConflictDetail?.let { conflict ->
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "该时段已有其他安排",
                    message = conflict,
                    actionLabel = "仍然保存",
                    onAction = { onSave(true) },
                )
            }

            state.errorMessage?.let { err ->
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "无法保存",
                    message = err,
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.editingItem != null && !isTeamManaged) {
                    OutlinedButton(
                        onClick = { confirmingCancellation = true },
                        enabled = !state.isSaving,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.error),
                    ) {
                        Icon(Icons.Outlined.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("删除", modifier = Modifier.padding(start = 4.dp))
                    }
                }
                Button(
                    onClick = { onSave(false) },
                    enabled = !state.isSaving,
                    shape = CircleShape,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primary,
                        contentColor = palette.onPrimary,
                    ),
                ) {
                    Text(
                        text = if (state.isSaving) "保存中..." else "保存",
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }

    if (confirmingCancellation) {
        GlacierAlertDialog(
            onDismissRequest = { confirmingCancellation = false },
            title = { Text("删除这项日程？") },
            text = { Text("「${state.title}」及提醒将被移除。在线删除成功后可在日历顶部撤销。离线或未同步的日程可能无法恢复。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmingCancellation = false
                        onDelete()
                    },
                ) { Text("删除", color = palette.error) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingCancellation = false }) { Text("保留") }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTimeField(label: String, minute: Int, onTimeSelected: (Int) -> Unit) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val palette = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.985f)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = { editing = true },
            ),
        shape = shape,
        strong = false,
        elevation = 1.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
            Text(
                text = ShixuFormatters.formatMinuteOfDay(minute.toLong()),
                style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                color = palette.onSurface,
            )
        }
    }

    if (editing) {
        val time = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = true)
        var preciseInput by rememberSaveable { mutableStateOf(false) }
        GlacierAlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (preciseInput) TimeInput(state = time) else TimePicker(state = time)
                    TextButton(onClick = { preciseInput = !preciseInput }) {
                        Text(if (preciseInput) "使用时钟选择" else "精确输入时间")
                    }
                }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text("取消") } },
            confirmButton = {
                TextButton(
                    onClick = {
                        onTimeSelected(time.hour * 60 + time.minute)
                        editing = false
                    },
                ) { Text("确定") }
            },
        )
    }
}
