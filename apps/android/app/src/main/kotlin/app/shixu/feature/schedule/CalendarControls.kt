package app.shixu.feature.schedule


import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.clickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import app.shixu.core.ui.components.GlacierDropdownMenu

internal val chineseDay: DateTimeFormatter =
    DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

private val compactMonth = DateTimeFormatter.ofPattern("uuuu.MM", Locale.ROOT)
private val weekDayLetters = listOf("一", "二", "三", "四", "五", "六", "日")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarToolbar(
    state: CalendarUiState,
    onSelectView: (CalendarView) -> Unit,
    onSelectDay: (LocalDate) -> Unit,
    onStepPeriod: (Long) -> Unit,
    onRefresh: () -> Unit,
    onToggleEnergy: () -> Unit,
    onImport: () -> Unit,
    onRescue: () -> Unit,
    onOpenAssistant: (() -> Unit)? = null,
) {
    var pickingDate by rememberSaveable { mutableStateOf(false) }
    var showingActions by rememberSaveable { mutableStateOf(false) }
    val selectedDay = state.selectedDay
    val palette = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val reducedMotion = rememberReducedMotion()
    val showDayStrip = state.view == CalendarView.DAY || state.view == CalendarView.LIST
    val tight = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp <
        (if (selectedDay == state.today) 318 else 380) * androidx.compose.ui.platform.LocalDensity.current.fontScale
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            TextButton(
                onClick = { pickingDate = true },
                contentPadding = PaddingValues(horizontal = 2.dp),
            ) {
                Text(
                    "${selectedDay.monthValue}月",
                    style = MaterialTheme.typography.titleLarge.merge(TabularNumeralStyle),
                )
                Icon(Icons.Outlined.KeyboardArrowDown, "选择日期", Modifier.size(16.dp))
            }
            AnimatedVisibility(
                selectedDay != state.today && !tight,
                enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn() + expandHorizontally(),
                exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut() + shrinkHorizontally(),
            ) {
                TextButton(
                    onClick = { onSelectDay(state.today) },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) {
                    Text("今天", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (!tight) WorkbenchSegments(
                listOf(CalendarView.DAY to "日", CalendarView.WEEK to "周", CalendarView.MONTH to "月", CalendarView.GANTT to "排期"),
                if (state.view == CalendarView.LIST) CalendarView.DAY else state.view,
                { onSelectView(if (it == CalendarView.DAY) state.preferredDayView else it) },
                modifier = Modifier.weight(1f),
            )
            if (tight) {
                Spacer(Modifier.weight(1f))
                if (selectedDay != state.today) TextButton(onClick = { onSelectDay(state.today) }) { Text("今天") }
            }
            Box {
                IconButton(onClick = { showingActions = true }, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Outlined.MoreHoriz, "更多日程操作")
                }
                GlacierDropdownMenu(showingActions, { showingActions = false }) {
                    DropdownMenuItem(
                        text = { Text("紧急救援") },
                        leadingIcon = { Icon(Icons.Outlined.Bolt, null) },
                        enabled = !state.isOffline,
                        onClick = {
                            showingActions = false
                            onRescue()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("导入日程") },
                        leadingIcon = { Icon(Icons.Outlined.FileUpload, null) },
                        onClick = {
                            showingActions = false
                            onImport()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("刷新同步") },
                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                        onClick = {
                            showingActions = false
                            onRefresh()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (state.showEnergyOverlay) "关闭精力走势" else "显示精力走势") },
                        leadingIcon = { Icon(Icons.Outlined.Layers, null) },
                        onClick = {
                            showingActions = false
                            onToggleEnergy()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(if (state.view == CalendarView.LIST) "切换时间轴" else "切换日程列表") },
                        leadingIcon = { Icon(Icons.Outlined.ViewAgenda, null) },
                        onClick = {
                            showingActions = false
                            onSelectView(
                                if (state.view == CalendarView.LIST) CalendarView.DAY
                                else CalendarView.LIST
                            )
                        },
                    )
                    onOpenAssistant?.let { action ->
                        DropdownMenuItem(
                            text = { Text("与 AI 讨论当天安排") },
                            leadingIcon = { Icon(Icons.Outlined.AutoAwesome, null) },
                            onClick = {
                                showingActions = false
                                action()
                            },
                        )
                    }
                }
            }
        }
        if (tight) WorkbenchSegments(
            listOf(CalendarView.DAY to "日", CalendarView.WEEK to "周", CalendarView.MONTH to "月", CalendarView.GANTT to "排期"),
            if (state.view == CalendarView.LIST) CalendarView.DAY else state.view,
            { onSelectView(if (it == CalendarView.DAY) state.preferredDayView else it) },
            modifier = Modifier.fillMaxWidth(),
        )
        if (showDayStrip) {
            Row(Modifier.fillMaxWidth().pointerInput(selectedDay) {
                var distance = 0f
                detectHorizontalDragGestures(onDragStart = { distance = 0f }, onDragEnd = {
                    if (kotlin.math.abs(distance) > 40.dp.toPx()) onSelectDay(selectedDay.plusWeeks(if (distance < 0) 1L else -1L))
                }) { change, dx -> change.consume(); distance += dx }
            }) {
                CalendarRange.week(selectedDay).days.forEachIndexed { index, day ->
                    val selected = day == selectedDay
                    val bg by
                        animateColorAsState(
                        if (selected) androidx.compose.ui.graphics.Color(0xFF0E5147)
                            else androidx.compose.ui.graphics.Color.Transparent,
                            tween(if (reducedMotion) 0 else 190),
                            label = "Calendar selected date",
                        )
                    Column(
                        Modifier.weight(1f)
                            .heightIn(min = 64.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .selectable(selected, role = Role.Tab, onClick = { onSelectDay(day) })
                            .semantics { contentDescription = chineseDay.format(day) + (if (day == state.today) "，今天" else "") + (if (day in state.markedWeekDays) "，有日程" else "") }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            weekDayLetters[index],
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected || day == state.today) palette.primary else palette.onSurfaceVariant,
                        )
                        Box(
                        Modifier.size(36.dp).clip(CircleShape).background(bg)
                                .then(if (!selected && day == state.today) Modifier.border(1.dp, palette.primary, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                day.dayOfMonth.toString(),
                                style =
                                    MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                            color = if (selected) androidx.compose.ui.graphics.Color.White else if (day == state.today) palette.primary else palette.onSurface,
                            )
                        }
                        Box(
                            Modifier.size(4.dp)
                                .clip(CircleShape)
                                .background(
                                    if (day in state.markedWeekDays) palette.primary
                                    else androidx.compose.ui.graphics.Color.Transparent
                                )
                        )
                    }
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(onClick = { onStepPeriod(-1) }) {
                    Icon(Icons.Outlined.ChevronLeft, "上一周期")
                }
                Text(
                    "${selectedDay.year}年${selectedDay.monthValue}月",
                    style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                )
                IconButton(onClick = { onStepPeriod(1) }) {
                    Icon(Icons.Outlined.ChevronRight, "下一周期")
                }
            }
        }
    }

    if (pickingDate) {
        val picker =
            rememberDatePickerState(
                initialSelectedDateMillis =
                    selectedDay.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            )
        val pickerColors = DatePickerDefaults.colors(containerColor = glass.sheetBackground)
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            shape = MaterialTheme.shapes.large,
            colors = pickerColors,
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            onSelectDay(
                                Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate()
                            )
                        }
                        pickingDate = false
                    }
                ) {
                    Text("选择")
                }
            },
            dismissButton = { TextButton(onClick = { pickingDate = false }) { Text("取消") } },
        ) {
            DatePicker(state = picker, colors = pickerColors)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ScheduleDetailSheet(
    item: ScheduleItemDTO,
    zone: ZoneId,
    syncState: String?,
    isOffline: Boolean,
    canEdit: Boolean,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onAdjustWithAI: (() -> Unit)? = null,
) {
    val colors = app.shixu.core.ui.theme.LocalSecondaryPalette.current
    val semantic = LocalShixuSemanticColors.current
    val palette = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = colors.porcelain,
    ) {
        Column(
            modifier =
                Modifier.fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            GlacierSheetHeader(
                title = item.title,
                onDismiss = onDismiss,
            )
            val start = item.startAt.atZoneSameInstant(zone)
            val end = item.endAt.atZoneSameInstant(zone)
            val date = java.time.format.DateTimeFormatter.ofPattern("yyyy 年 M 月 d 日")
            val dates = if (start.toLocalDate() == end.toLocalDate()) start.format(date)
                else start.format(date) + " 至 " + end.format(date)
            app.shixu.core.ui.components.DetailBand(colors.inset, colors.accent) {
                Text(dates, style = MaterialTheme.typography.labelLarge)
                Text(ShixuFormatters.formatTimeRange(item.startAt, item.endAt, zone),
                    style = MaterialTheme.typography.headlineMedium)
                Text("${item.durationMinutes} 分钟 · ${zone.id}", style = MaterialTheme.typography.bodyMedium)
            }

            when (syncState) {
                CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE,
                CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE ->
                    Text(
                        text = "待同步 · 联网后自动上传",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.warning,
                    )

                CachedScheduleItemEntity.SYNC_STATE_CONFLICT ->
                    Text(
                        text = "同步冲突 · 请在日历顶部冲突提示中处理",
                        style = MaterialTheme.typography.labelMedium,
                        color = semantic.depleted,
                    )
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DetailMetaCell(
                        label = "类别",
                        value = ShixuFormatters.categoryLabel(item.category),
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetaCell(
                        label = "状态",
                        value = ShixuFormatters.scheduleStatusLabel(item.status),
                        modifier = Modifier.weight(1f),
                    )
                }
                HairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DetailMetaCell(
                        label = "投入强度",
                        value = ShixuFormatters.cognitiveLoadLabel(item.cognitiveLoad),
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetaCell(
                        label = "调整方式",
                        value = ShixuFormatters.flexibilityLabel(item.flexibility),
                        modifier = Modifier.weight(1f),
                    )
                }
                HairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    DetailMetaCell(
                        label = "开始前提醒",
                        value =
                            if (item.reminderMinutes > 0L) "提前 ${item.reminderMinutes} 分钟"
                            else "不提醒",
                        modifier = Modifier.weight(1f),
                    )
                    DetailMetaCell(
                        label = "标签",
                        value =
                            item.presentation?.attributeTag?.appearance?.label
                                ?: if (item.meetingProposalId != null) "团队会议" else "无",
                        modifier = Modifier.weight(1f),
                    )
                }
                item.presentation
                    ?.goalTitle
                    ?.takeIf { it.isNotBlank() }
                    ?.let { goal ->
                        HairlineDivider()
                        DetailMetaCell(label = "关联目标", value = goal)
                    }
                if (item.notes.isNotBlank()) {
                    HairlineDivider()
                    DetailMetaCell(label = "备注", value = item.notes)
                }
            }

            if (item.meetingProposalId != null) {
                Text(
                    text =
                        if (isOffline) {
                            "团队会议需联网同步，暂不可离线编辑。"
                        } else {
                            "团队会议由发起人管理。你可以编辑个人备注和提醒。"
                        },
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(2.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (canEdit) {
                    Button(
                        onClick = onEdit,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = CircleShape,
                        colors =
                            ButtonDefaults.buttonColors(
                                containerColor = palette.primary,
                                contentColor = palette.onPrimary,
                            ),
                    ) {
                        Text("编辑日程", style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (onAdjustWithAI != null) {
                    OutlinedButton(
                        onClick = onAdjustWithAI,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = palette.secondary,
                            modifier = Modifier.padding(end = 6.dp).size(17.dp),
                        )
                        Text("让 AI 调整此日程")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaCell(label: String, value: String, modifier: Modifier = Modifier) {
    val palette = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.onSurfaceVariant,
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium, color = palette.onSurface)
    }
}
