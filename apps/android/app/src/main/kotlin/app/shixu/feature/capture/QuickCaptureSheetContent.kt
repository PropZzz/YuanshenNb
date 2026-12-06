package app.shixu.feature.capture

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.ShixuFormatters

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
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 6.dp) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("快捷录入", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
                TextButton(onClick = onClose, enabled = !state.saving) { Text("关闭") }
            }
            if (state.session == null) {
                Text("请先在主界面登录，再使用快捷录入。", color = MaterialTheme.colorScheme.error)
                return@Column
            }
            Text("识别结果仅为草稿。请核对时间与冲突，确认后才创建日程。", style = MaterialTheme.typography.bodySmall)
            if (state.loadingCapabilities) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (!state.loadingCapabilities && ai?.enabled != true) Text("AI 尚未启用或暂不可用，仍可手动录入。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            state.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.tertiary) }
            OutlinedTextField(
                value = state.text, onValueChange = onText, enabled = !busy,
                label = { Text(if (state.cards.isEmpty()) "描述日程，或输入手动日程标题" else "继续补充指令修正草稿") },
                placeholder = { Text("如：明天下午三点与王老师开会一小时") }, minLines = 2, modifier = Modifier.fillMaxWidth(),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickImage, enabled = !busy && ai?.enabled == true && ai.supportsImage) { Text("选择图片") }
                OutlinedButton(onClick = onRecord, enabled = !busy && ai?.phoneAudioMime() != null) { Text(if (recording) "结束录音" else "录音 · 最长 60 秒") }
                OutlinedButton(onClick = onManual, enabled = !busy) { Text("手动录入") }
            }
            if (ai?.enabled == true && ai.supportsAudio && ai.phoneAudioMime() == null) Text("当前模型需配置独立语音转写以接收手机录音", style = MaterialTheme.typography.bodySmall)
            state.media.forEachIndexed { index, media ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (media.kind == "image") "图片附件 ${index + 1}" else "语音附件 ${index + 1}", Modifier.weight(1f))
                    TextButton(onClick = { onRemoveMedia(index) }, enabled = !busy) { Text("移除") }
                }
            }
            if (ai?.enabled == true) Button(onClick = onParse, enabled = !busy && (state.text.isNotBlank() || state.media.isNotEmpty() || state.cards.any { it.editable }), modifier = Modifier.fillMaxWidth()) {
                Text(if (state.parsing) "正在解析…" else if (state.cards.isEmpty()) "解析为草稿" else "重新解析并核对草稿")
            }
            if (state.transcript.isNotBlank()) Text("转写：${state.transcript}", style = MaterialTheme.typography.bodySmall)
            state.cards.forEachIndexed { index, card ->
                val editable = card.editable && !busy
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(card.selected, { selected -> onUpdateCard(index) { it.copy(selected = selected) } }, enabled = editable)
                            Text("草稿 ${index + 1}", style = MaterialTheme.typography.titleMedium)
                        }
                        if (card.draft.missingFields.isNotEmpty()) Text("已自动补齐，请核对：${card.draft.missingFields.joinToString("、")}", color = MaterialTheme.colorScheme.tertiary)
                        if (card.requiresReparse) Text("草稿已修改，请重新解析以更新冲突、精力及救援建议。", color = MaterialTheme.colorScheme.tertiary)
                        OutlinedTextField(card.title, { text -> onUpdateCard(index) { it.copy(title = text) } }, label = { Text("标题") }, enabled = editable, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(card.start, { text -> onUpdateCard(index) { it.copy(start = text) } }, label = { Text("开始时间（含时区，如 +08:00）") }, enabled = editable, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(card.end, { text -> onUpdateCard(index) { it.copy(end = text) } }, label = { Text("结束时间（含时区）") }, enabled = editable, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Text("分类", style = MaterialTheme.typography.labelLarge)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { ScheduleCategory.entries.forEach { category ->
                            FilterChip(card.category == category, { onUpdateCard(index) { it.copy(category = category) } }, label = { Text(ShixuFormatters.categoryLabel(category)) }, enabled = editable)
                        } }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { CognitiveLoad.entries.forEach { load ->
                            FilterChip(card.cognitiveLoad == load, { onUpdateCard(index) { it.copy(cognitiveLoad = load) } }, label = { Text(ShixuFormatters.cognitiveLoadLabel(load)) }, enabled = editable)
                        } }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) { Flexibility.entries.forEach { flexibility ->
                            FilterChip(card.flexibility == flexibility, { onUpdateCard(index) { it.copy(flexibility = flexibility) } }, label = { Text(ShixuFormatters.flexibilityLabel(flexibility)) }, enabled = editable)
                        } }
                        card.draft.conflicts.forEach { conflict -> Text("${if (conflict.isHardConflict) "硬冲突" else "时间重叠"}：${conflict.title}\n${conflict.startAt} – ${conflict.endAt}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                        card.draft.energyAdvice?.let { advice -> Text("精力 ${advice.predictedScore} · ${ShixuFormatters.tierShortLabel(advice.tier)} · ${advice.dataFreshness.value}\n${advice.summary}", style = MaterialTheme.typography.bodySmall) }
                        if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.confirm_overlap) Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(card.overlapApproved, { approved -> onUpdateCard(index) { it.copy(overlapApproved = approved) } }, enabled = editable)
                            Text("已审阅冲突，允许此次重叠", style = MaterialTheme.typography.bodySmall)
                        }
                        if (card.draft.suggestedAction == CaptureDraft.SuggestedAction.trigger_rescue) {
                            if (card.draft.rescuePrefill == null) Text("当前时长或截止时间不符合救援要求，请修改后重新解析", color = MaterialTheme.colorScheme.error)
                            Button(onClick = { onRescue(card) }, enabled = editable && card.draft.rescuePrefill != null && !card.requiresReparse) { Text("进入救援重排") }
                        }
                        card.message?.let { Text(it, color = if (card.saveState == CaptureSaveState.SAVED) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (state.cards.any { it.editable && it.selected && it.draft.suggestedAction != CaptureDraft.SuggestedAction.trigger_rescue }) Button(onClick = onConfirm, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (state.saving) "正在确认创建…" else "确认创建所选日程")
            }
            if (state.cards.isNotEmpty()) Text("修改后冲突与精力提示以本次解析时为准；可补充指令重新解析。创建时服务端再次检查冲突。", style = MaterialTheme.typography.bodySmall)
        }
    }
}
