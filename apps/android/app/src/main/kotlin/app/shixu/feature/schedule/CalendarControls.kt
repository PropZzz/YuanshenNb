package app.shixu.feature.schedule

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarViewDay
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

internal val chineseDay = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

private val calendarViews = listOf(
    CalendarView.DAY to "日视图",
    CalendarView.WEEK to "周视图",
    CalendarView.MONTH to "月视图",
    CalendarView.GANTT to "甘特视图",
)
private val compactCalendarViews = calendarViews.map { (view, label) ->
    view to if (view == CalendarView.GANTT) "甘特图" else label
}
private val compactMonth = DateTimeFormatter.ofPattern("uuuu.MM", Locale.ROOT)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CalendarToolbar(
    state: CalendarUiState,
    onSelectView: (CalendarView) -> Unit,
    onSelectDay: (LocalDate) -> Unit,
    onStepPeriod: (Long) -> Unit,
    onRefresh: () -> Unit,
    onToggleEnergy: () -> Unit,
    onCreate: () -> Unit,
    onImport: () -> Unit,
    onRescue: () -> Unit,
) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var showingActions by rememberSaveable { mutableStateOf(false) }
    val selectedDay = state.selectedDay
    val showDayStrip = state.view == CalendarView.DAY || state.view == CalendarView.LIST
    val showEnergyToggle = showDayStrip || state.view == CalendarView.WEEK
    val (previousLabel, nextLabel) = when {
        state.view == CalendarView.MONTH -> "上个月" to "下个月"
        state.view == CalendarView.WEEK || state.view == CalendarView.GANTT && state.ganttScale == GanttScale.WEEK -> "上一周" to "下一周"
        else -> "前一天" to "后一天"
    }
    val palette = MaterialTheme.colorScheme
    val month = "${selectedDay.year}年${selectedDay.monthValue}月"
    WorkbenchCard(modifier = Modifier.padding(top = 10.dp)) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            val compact = maxWidth / LocalDensity.current.fontScale < 266.dp
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 50.dp).clip(MaterialTheme.shapes.small)
                            .clickable(role = Role.Button, onClick = { pickingDate = true })
                            .semantics { contentDescription = "选择日期，$month，${chineseDay.format(selectedDay)}" }
                            .padding(horizontal = 2.dp, vertical = 3.dp),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                if (compact) compactMonth.format(selectedDay) else month,
                            style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, tint = palette.onSurfaceVariant, modifier = Modifier.size(16.dp))
                        }
                        Text(
                            if (compact) "${selectedDay.monthValue}月${selectedDay.dayOfMonth}日" else chineseDay.format(selectedDay),
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { onStepPeriod(-1) }) { Icon(Icons.Outlined.ChevronLeft, previousLabel) }
                    TextButton(onClick = { onSelectDay(state.today) }) { Text("今天") }
                    IconButton(onClick = { onStepPeriod(1) }) { Icon(Icons.Outlined.ChevronRight, nextLabel) }
                }
                WorkbenchSegments(
                    options = if (compact) compactCalendarViews else calendarViews,
                    selection = if (state.view == CalendarView.LIST) CalendarView.DAY else state.view,
                    onSelect = onSelectView,
                    indicator = palette.secondaryContainer,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalArrangement = Arrangement.Center) {
                    Button(
                        onClick = onCreate, enabled = !state.isOfflineReadOnly,
                        contentPadding = PaddingValues(horizontal = 11.dp), shape = MaterialTheme.shapes.small,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(if (compact) "新增" else "新增日程", Modifier.padding(start = 4.dp))
                    }
                    TextButton(onClick = onImport, modifier = Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 11.dp)) {
                        Text("导入")
                    }
                    if (showDayStrip) {
                        val list = state.view == CalendarView.LIST
                        IconToggleButton(
                            checked = list,
                            onCheckedChange = { onSelectView(if (it) CalendarView.LIST else CalendarView.DAY) },
                            colors = IconButtonDefaults.iconToggleButtonColors(
                                checkedContainerColor = palette.secondaryContainer,
                                checkedContentColor = palette.onSecondaryContainer,
                            ),
                        ) {
                            Icon(if (list) Icons.Outlined.CalendarViewDay else Icons.Outlined.ViewAgenda, if (list) "切换到时间地图" else "切换到列表")
                        }
                    }
                    Box {
                        IconButton(onClick = { showingActions = true }) { Icon(Icons.Outlined.MoreHoriz, "更多日历操作") }
                        DropdownMenu(expanded = showingActions, onDismissRequest = { showingActions = false }) {
                            DropdownMenuItem(
                                text = { Text("紧急救援") }, leadingIcon = { Icon(Icons.Outlined.Bolt, null) },
                                enabled = !state.isOfflineReadOnly,
                                onClick = {
                                    showingActions = false
                                    onRescue()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("刷新日程") }, leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                onClick = {
                                    showingActions = false
                                    onRefresh()
                                },
                            )
                            if (showEnergyToggle) {
                                DropdownMenuItem(
                                    text = { Text(if (state.showEnergyOverlay) "隐藏精力色带" else "显示精力色带") },
                                    leadingIcon = { Icon(Icons.Outlined.Layers, null) },
                                    onClick = {
                                        showingActions = false
                                        onToggleEnergy()
                                    },
                                )
                            }
                        }
                    }
                }
                if (showDayStrip) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    CalendarRange.week(selectedDay).days.forEachIndexed { index, day ->
                        val selected = day == selectedDay
                        val color by animateColorAsState(if (selected) palette.onPrimary else palette.onSurfaceVariant, tween(175), label = "Day text")
                        val background by animateColorAsState(if (selected) palette.primary else palette.surfaceContainerLow, tween(215), label = "Day selection")
                        Column(
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                .clip(MaterialTheme.shapes.small)
                                .background(background)
                                .selectable(selected, role = Role.Tab, onClick = { onSelectDay(day) })
                                .semantics { contentDescription = chineseDay.format(day) },
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(if (day == state.today) "今日" else "周${"一二三四五六日"[index]}", color = color, style = MaterialTheme.typography.labelSmall)
                            Text(day.dayOfMonth.toString(), color = color, style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle))
                        }
                    }
                }
            }
        }
    }
    if (pickingDate) {
        val picker = rememberDatePickerState(initialSelectedDateMillis = selectedDay.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            confirmButton = {
                TextButton(onClick = {
                    picker.selectedDateMillis?.let { onSelectDay(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()) }
                    pickingDate = false
                }) { Text("选择") }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("返回") } },
        ) { DatePicker(state = picker) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleDetailSheet(
    item: ScheduleItemDTO,
    zone: ZoneId,
    canEdit: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onAdjustWithAI: (() -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(item.title, style = MaterialTheme.typography.headlineSmall)
            Text("${ShixuFormatters.formatDateTime(item.startAt, zone)} 至 ${ShixuFormatters.formatDateTime(item.endAt, zone)}", style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle))
            Text("${ShixuFormatters.categoryLabel(item.category)} · ${ShixuFormatters.scheduleStatusLabel(item.status)}", style = MaterialTheme.typography.labelLarge)
            item.presentation?.attributeTag?.let { Text("属性 · ${it.appearance.label}") }
            item.presentation?.goalTitle?.let { Text("关联目标 · $it") }
            if (item.reminderMinutes > 0) Text("提前 ${item.reminderMinutes} 分钟提醒")
            if (item.notes.isNotBlank()) Text(item.notes, style = MaterialTheme.typography.bodyMedium)
            if (item.meetingProposalId != null) Text("团队会议由发起人管理。你可以编辑个人备注和提醒。")
            if (canEdit) Button(onClick = onEdit, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) { Text("编辑日程") }
            if (onAdjustWithAI != null) OutlinedButton(onClick = onAdjustWithAI, modifier = Modifier.fillMaxWidth()) { Text("让 AI 调整此日程") }
        }
    }
}
