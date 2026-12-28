package app.shixu.feature.capture

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.AICaptureCapabilitiesResponse
import app.shixu.core.network.generated.models.CaptureDraft
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.SecondaryPanel
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantDateTimePicker
import app.shixu.feature.assistant.AssistantTimeFormatter
import java.time.OffsetDateTime
import java.time.ZoneId

internal fun AICaptureCapabilitiesResponse.phoneAudioMime(): String? = if (enabled && supportsAudio) {
    listOf("audio/mp4", "audio/m4a").firstOrNull { it in supportedAudioMimeTypes }
} else null

/** Shared by the transparent Activity and the WindowManager overlay. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickCaptureSheetContent(
    state: QuickCaptureState,
    onText: (String) -> Unit,
    onParse: () -> Unit,
    onManual: () -> Unit,
    onPickImage: () -> Unit,
    onRecord: () -> Unit,
    onRemoveMedia: (Int) -> Unit,
    onUpdateCard: (Int, (CaptureCard) -> CaptureCard) -> Unit,
    onConfirm: () -> Unit,
    onRescue: (CaptureCard) -> Unit,
    onClose: () -> Unit,
    recording: Boolean = false,
) {
    val busy = state.parsing || state.saving
    val ai = state.capabilities
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val zone = state.session?.zone ?: ZoneId.systemDefault()
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 24.dp, bottomEnd = 24.dp)

    Surface(
        shape = sheetShape,
        color = glass.sheetBackground,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, glass.glassBorderTop),
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlacierSheetHeader(
                title = "快捷记日程",
                onDismiss = { if (!state.saving) onClose() },
            )
            if (state.session == null) {
                Text("请先在主界面登录。", color = colors.error)
                return@Column
            }
            Text("输入文字、图片或语音，快速生成日程安排。", style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            if (state.loadingCapabilities) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!state.loadingCapabilities && ai?.enabled != true) Text("智能助手暂未开启，可先手动添加。", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            state.error?.let { Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall) }
            state.warnings.forEach { Text(it, color = semantic.warning, style = MaterialTheme.typography.bodySmall) }
            OutlinedTextField(
                value = state.text,
                onValueChange = onText,
                enabled = !busy,
                label = { Text(if (state.cards.isEmpty()) "想安排什么？" else "继续补充说明") },
                placeholder = { Text("如：明天下午三点与王老师开会一小时") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
                shape = SecondaryFieldShape,
                colors = secondaryFieldColors(),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                GlacierChoicePill(
                    label = "图片",
                    selected = false,
                    enabled = !busy && ai?.enabled == true && ai.supportsImage,
                    leadingIcon = Icons.Outlined.Image,
                    onClick = onPickImage,
                )
                GlacierChoicePill(
                    label = if (recording) "结束录音" else "语音",
                    selected = recording,
                    enabled = !busy && ai?.phoneAudioMime() != null,
                    leadingIcon = if (recording) Icons.Outlined.Stop else Icons.Outlined.Mic,
                    onClick = onRecord,
                )
                GlacierChoicePill(
                    label = "手动添加",
                    selected = false,
                    enabled = !busy,
                    leadingIcon = Icons.Outlined.Add,
                    onClick = onManual,
                )
            }
            state.media.forEachIndexed { index, media ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (media.kind == "image") "已附图片 ${index + 1}" else "已附语音 ${index + 1}", Modifier.weight(1f))
                    TextButton(onClick = { onRemoveMedia(index) }, enabled = !busy) { Text("移除") }
                }
            }
            if (ai?.enabled == true) {
                Button(
                    onClick = onParse,
                    enabled = !busy && (state.text.isNotBlank() || state.media.isNotEmpty() || state.cards.any { it.editable }),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.parsing) "正在识别…" else if (state.cards.isEmpty()) "智能识别" else "重新识别")
                }
            }
            if (state.transcript.isNotBlank()) Text("转写：${state.transcript}", style = MaterialTheme.typography.bodySmall)
            state.cards.forEachIndexed { index, card ->
                QuickCaptureCardItem(
                    index = index,
                    card = card,
                    busy = busy,
                    zone = zone,
                    onUpdateCard = { transform -> onUpdateCard(index, transform) },
                    onRescue = { onRescue(card) },
                )
            }
            if (state.cards.any { it.editable && it.selected && it.draft.suggestedAction != CaptureDraft.SuggestedAction.trigger_rescue }) {
                Button(
                    onClick = onConfirm,
                    enabled = !busy,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (state.saving) "正在保存…" else "添加到日程")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuickCaptureCardItem(
    index: Int,
    card: CaptureCard,
    busy: Boolean,
    zone: ZoneId,
    onUpdateCard: ((CaptureCard) -> CaptureCard) -> Unit,
    onRescue: () -> Unit,
) {
    val editable = card.editable && !busy
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    var moreExpanded by rememberSaveable(index) { mutableStateOf(false) }
    var editingTime by rememberSaveable(index) { mutableStateOf<String?>(null) }
    val start = remember(card.start, card.draft.startAt) {
        runCatching { OffsetDateTime.parse(card.start) }.getOrDefault(card.draft.startAt)
    }
    val end = remember(card.end, card.draft.endAt) {
        runCatching { OffsetDateTime.parse(card.end) }.getOrDefault(card.draft.endAt)
    }

    SecondaryPanel(shape = RoundedCornerShape(16.dp),) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(card.selected, { selected -> onUpdateCard { it.copy(selected = selected) } }, enabled = editable)
                Text("日程 ${index + 1}", style = MaterialTheme.typography.titleMedium)
            }
            if (card.draft.missingFields.isNotEmpty()) {
                Text("已自动补齐：${card.draft.missingFields.joinToString("、")}", color = semantic.warning, style = MaterialTheme.typography.bodySmall)
            }
            if (card.requiresReparse) {
                Text("内容已修改，点击「重新识别」可再次检查冲突。", color = semantic.warning, style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = card.title,
                onValueChange = { text -> onUpdateCard { it.copy(title = text) } },
                label = { Text("标题") },
                enabled = editable,
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = SecondaryFieldShape,
                colors = secondaryFieldColors(),
            )
            CaptureTimeRow(
                label = "开始时间",
                value = AssistantTimeFormatter.point(start, zone),
                enabled = editable,
                onClick = { editingTime = "start" },
            )
            CaptureTimeRow(
                label = "结束时间",
                value = AssistantTimeFormatter.point(end, zone),
                enabled = editable,
                onClick = { editingTime = "end" },
            )

            // Collapsible 更多选项 (category / intensity / flexibility)
            val toggleInteraction = remember { MutableInteractionSource() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidPressScale(interactionSource = toggleInteraction, pressedScale = 0.985f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(
                        interactionSource = toggleInteraction,
                        indication = null,
                        role = Role.Button,
                        onClick = { moreExpanded = !moreExpanded },
                    )
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    modifier = Modifier.weight(1f),
                    text = "更多选项（${ShixuFormatters.categoryLabel(card.category)} · ${ShixuFormatters.cognitiveLoadLabel(card.cognitiveLoad)}）",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant,
                )
                Icon(
                    imageVector = if (moreExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (moreExpanded) "收起更多选项" else "展开更多选项",
                    tint = colors.onSurfaceVariant,
                )
            }
            AnimatedVisibility(visible = moreExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HairlineDivider()
                    Text("类别", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ScheduleCategory.entries.forEach { category ->
                            GlacierChoicePill(
                                label = ShixuFormatters.categoryLabel(category),
                                selected = card.category == category,
                                enabled = editable,
                                onClick = { onUpdateCard { it.copy(category = category) } },
                            )
                        }
                    }
                    Text("投入强度", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        CognitiveLoad.entries.forEach { load ->
                            GlacierChoicePill(
                                label = ShixuFormatters.cognitiveLoadLabel(load),
                                selected = card.cognitiveLoad == load,
                                enabled = editable,
                                onClick = { onUpdateCard { it.copy(cognitiveLoad = load) } },
                            )
                        }
                    }
                    Text("调整方式", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Flexibility.entries.forEach { flexibility ->
                            GlacierChoicePill(
                                label = ShixuFormatters.flexibilityLabel(flexibility),
                                selected = card.flexibility == flexibility,
                                enabled = editable,
                                onClick = { onUpdateCard { it.copy(flexibility = flexibility) } },
                            )
                        }
                    }
                }
            }

            card.draft.conflicts.forEach { conflict ->
                val kind = if (conflict.isHardConflict) "时间冲突" else "时间重叠"
                Text(
                    text = "$kind：${conflict.title} · ${ShixuFormatters.formatTimeRange(conflict.startAt, conflict.endAt, zone)}",
                    color = colors.error,
                    style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                )
            }
            card.draft.energyAdvice?.let { advice ->
                Text(
                    text = "精力 ${advice.predictedScore} · ${ShixuFormatters.tierShortLabel(advice.tier)}\n${advice.summary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.confirm_overlap) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(card.overlapApproved, { approved -> onUpdateCard { it.copy(overlapApproved = approved) } }, enabled = editable)
                    Text("允许与现有安排重叠", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.trigger_rescue) {
                if (card.draft.rescuePrefill == null) {
                    Text("当前时长或截止时间暂不支持自动重排，请修改后重试", color = colors.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = onRescue,
                    enabled = editable && card.draft.rescuePrefill != null && !card.requiresReparse,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                ) { Text("去日程救援重排") }
            }
            card.message?.let {
                Text(it, color = if (card.saveState == CaptureSaveState.SAVED) semantic.positive else colors.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    editingTime?.let { field ->
        AssistantDateTimePicker(
            initial = if (field == "start") start else end,
            zone = zone,
            title = if (field == "start") "开始时间" else "结束时间",
            onDismiss = { editingTime = null },
        ) { selected ->
            onUpdateCard {
                if (field == "start") it.copy(start = selected.toString())
                else it.copy(end = selected.toString())
            }
            editingTime = null
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CaptureTimeRow(
    label: String,
    value: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(14.dp)
    SecondaryPanel(
        modifier = Modifier
            .fillMaxWidth()
            .liquidPressScale(enabled = enabled, interactionSource = interactionSource, pressedScale = 0.985f)
            .clip(shape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            ),
        shape = shape,
    ) {
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Outlined.Schedule, contentDescription = null, tint = colors.onSurfaceVariant, modifier = Modifier.padding(end = 2.dp))
                Text(label, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                color = colors.onSurface,
            )
        }
    }
}
