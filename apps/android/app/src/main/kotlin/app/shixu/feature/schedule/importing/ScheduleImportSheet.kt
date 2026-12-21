package app.shixu.feature.schedule.importing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.schedule.appearance
import java.time.ZoneId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleImportSheet(
    viewModel: ScheduleImportViewModel,
    offline: Boolean,
    onDismiss: () -> Unit,
    onChanged: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val submitting by rememberUpdatedState(state.submitting)
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val sheet = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { it != SheetValue.Hidden || !submitting },
    )
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::readFile)
    }
    var choosingSheet by rememberSaveable { mutableStateOf(false) }
    val busy = state.reading || state.checking || state.submitting
    val selectedCount = state.selection.size
    val eligibleCount = state.rows.count { it.canSelect }
    val saved = state.rows.count { it.status == ImportStatus.SAVED }
    val duplicate = state.rows.count { it.status == ImportStatus.DUPLICATE }
    val invalid = state.rows.count { it.status == ImportStatus.INVALID || it.status == ImportStatus.FAILED }
    val uncertain = state.rows.count { it.status == ImportStatus.UNCERTAIN }
    fun close() {
        if (!viewModel.state.value.submitting) {
            viewModel.dismiss()
            onDismiss()
        }
    }

    ModalBottomSheet(
        onDismissRequest = ::close,
        sheetState = sheet,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = glass.sheetBackground,
    ) {
        Column(
            Modifier.fillMaxWidth().fillMaxHeight(0.88f).padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            GlacierSheetHeader(title = "导入日程", onDismiss = ::close)
            if (state.fileName == null) {
                Text(
                    "支持表格、日历或文本文件。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
            }
            OutlinedButton(
                onClick = { picker.launch(arrayOf("*/*")) },
                enabled = !busy,
                shape = CircleShape,
            ) {
                Icon(Icons.Outlined.FileUpload, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                Text(if (state.fileName == null) "选择文件" else "更换文件")
            }
            state.selectedSheet?.let { index ->
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "工作表 ${state.sheetNames.getOrNull(index).orEmpty()}",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (state.sheetNames.size > 1) {
                        TextButton(onClick = { choosingSheet = true }, enabled = !busy) { Text("切换工作表") }
                    }
                }
            }
            if (busy) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(
                    when {
                        state.reading -> "正在读取文件"
                        state.checking -> "正在核对已有日程"
                        else -> "正在导入，已保存 $saved 条"
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                state.error?.let { message ->
                    item {
                        StateBanner(TagTone.warning, Icons.Outlined.WarningAmber, title = "导入提示", message = message)
                    }
                }
                if (offline) {
                    item { Text("离线可查看预览，保存需要联网。", color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
                }
                state.fileName?.let { name ->
                    item {
                        Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${state.rows.size} 条 · 已选 $selectedCount 条", style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
                        val resultSummary = listOfNotNull(
                            "已导入 $saved".takeIf { saved > 0 },
                            "重复 $duplicate".takeIf { duplicate > 0 },
                            "需检查 $invalid".takeIf { invalid > 0 },
                            "待核对 $uncertain".takeIf { uncertain > 0 },
                        ).joinToString(" · ")
                        if (resultSummary.isNotEmpty()) Text(resultSummary, style = MaterialTheme.typography.labelMedium)
                        Text(
                            "表格缺少结束时间和时长时默认按 60 分钟处理。",
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
                if (eligibleCount > 0) {
                    item {
                        val allSelected = selectedCount == eligibleCount
                        Row(
                            Modifier.fillMaxWidth().toggleable(allSelected, enabled = !busy, role = Role.Checkbox, onValueChange = viewModel::selectAll),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = allSelected, onCheckedChange = null, enabled = !busy, modifier = Modifier.padding(horizontal = 12.dp))
                            Text("全选", modifier = Modifier.padding(vertical = 12.dp), style = MaterialTheme.typography.labelLarge)
                        }
                        HairlineDivider()
                    }
                }
                items(state.rows, key = { it.entry.id }) { row ->
                    ImportPreviewRow(
                        row, row.entry.id in state.selection, state.zone,
                        enabled = !busy && row.canSelect,
                        onSelect = { viewModel.select(row.entry.id, it) },
                    )
                    HairlineDivider()
                }
            }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Button(
                    onClick = { viewModel.confirm(onChanged) },
                    enabled = !busy && !offline && selectedCount > 0,
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                ) { Text("导入 $selectedCount 条", maxLines = 1, softWrap = false) }
                TextButton(
                    onClick = ::close,
                    enabled = !submitting,
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text(if (saved > 0) "完成" else "返回", maxLines = 1, softWrap = false)
                }
            }
        }
    }
    if (choosingSheet && state.sheetNames.isNotEmpty()) {
        GlacierAlertDialog(
            onDismissRequest = { choosingSheet = false },
            title = { Text("选择工作表") },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 310.dp)) {
                    items(state.sheetNames.size) { index ->
                        val selected = index == state.selectedSheet
                        Row(
                            Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = {
                                choosingSheet = false
                                viewModel.selectSheet(index)
                            }).padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            RadioButton(selected = selected, onClick = null)
                            Text(state.sheetNames[index], style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosingSheet = false }) { Text("关闭") } },
        )
    }
}

@Composable
private fun ImportPreviewRow(
    row: ImportRow,
    checked: Boolean,
    zone: ZoneId,
    enabled: Boolean,
    onSelect: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onSelect)
            .padding(vertical = 9.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(horizontal = 12.dp, vertical = 3.dp))
        Column(Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(row.entry.title, style = MaterialTheme.typography.titleMedium)
            row.entry.request?.let { request ->
                val start = ShixuFormatters.formatDateTime(request.startAt, zone)
                val end = ShixuFormatters.formatDateTime(request.endAt, zone)
                Text("$start 至 $end", style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle))
                request.presentation?.attributeTag?.let { Text(it.appearance.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.secondary) }
                request.notes?.takeIf { it.isNotBlank() }?.let {
                    Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            row.message?.let { message ->
                val color = when (row.status) {
                    ImportStatus.SAVED -> LocalShixuSemanticColors.current.positive
                    ImportStatus.INVALID, ImportStatus.FAILED, ImportStatus.UNCERTAIN -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                Text(message, style = MaterialTheme.typography.bodySmall, color = color)
            }
        }
    }
}
