package app.shixu.feature.schedule

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.CalendarViewDay
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.ViewAgenda
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.database.CachedScheduleItemEntity
import app.shixu.core.network.generated.models.ScheduleItemDTO
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.liquidPressScale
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

internal val chineseDay: DateTimeFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

private val calendarViews = listOf(
    CalendarView.DAY to "日",
    CalendarView.WEEK to "周",
    CalendarView.MONTH to "月",
    CalendarView.GANTT to "排期",
)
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
    val showDayStrip = state.view == CalendarView.DAY || state.view == CalendarView.LIST
    val showEnergyToggle = showDayStrip || state.view == CalendarView.WEEK
    val (previousLabel, nextLabel) = when {
        state.view == CalendarView.MONTH -> "上个月" to "下个月"
        state.view == CalendarView.WEEK || (state.view == CalendarView.GANTT && state.ganttScale == GanttScale.WEEK) -> "上一周" to "下一周"
        else -> "前一天" to "后一天"
    }
    val palette = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val reducedMotion = rememberReducedMotion()
    val monthLabel = "${selectedDay.year}年${selectedDay.monthValue}月"

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) {
        val compact = maxWidth / LocalDensity.current.fontScale < 280.dp
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Row 1: Compact month picker + "今天" pill + period arrows + ··· glass orb menu
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = { pickingDate = true })
                        .semantics {
                            contentDescription = "选择日期，$monthLabel，${chineseDay.format(selectedDay)}"
                        }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (compact) compactMonth.format(selectedDay) else monthLabel,
                        style = MaterialTheme.typography.titleLarge,
                        color = palette.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(
                        imageVector = Icons.Outlined.KeyboardArrowDown,
                        contentDescription = null,
                        tint = palette.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                    AnimatedVisibility(
                        visible = selectedDay != state.today,
                        enter = if (reducedMotion) {
                            fadeIn(tween(0))
                        } else {
                            fadeIn(tween(180)) + expandHorizontally()
                        },
                        exit = if (reducedMotion) {
                            fadeOut(tween(0))
                        } else {
                            fadeOut(tween(140)) + shrinkHorizontally()
                        },
                    ) {
                        val todayInteraction = remember { MutableInteractionSource() }
                        Text(
                            text = "今天",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.secondary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .liquidPressScale(interactionSource = todayInteraction, pressedScale = 0.93f)
                                .clip(CircleShape)
                                .background(palette.secondaryContainer.copy(alpha = 0.72f))
                                .clickable(
                                    interactionSource = todayInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    onClick = { onSelectDay(state.today) },
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }

                IconButton(
                    onClick = { onStepPeriod(-1) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChevronLeft,
                        contentDescription = previousLabel,
                        tint = palette.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = { onStepPeriod(1) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChevronRight,
                        contentDescription = nextLabel,
                        tint = palette.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }

                Box {
                    GlacierChoicePill(
                        label = "更多",
                        selected = showingActions,
                        leadingIcon = Icons.Outlined.MoreHoriz,
                        onClick = { showingActions = true },
                    )
                    DropdownMenu(
                        expanded = showingActions,
                        onDismissRequest = { showingActions = false },
                    ) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text("紧急救援")
                                    if (state.isOffline) {
                                        Text(
                                            text = "离线模式不可用，需联网重排",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = palette.onSurfaceVariant,
                                        )
                                    }
                                }
                            },
                            leadingIcon = { Icon(Icons.Outlined.Bolt, contentDescription = null) },
                            enabled = !state.isOffline,
                            onClick = {
                                showingActions = false
                                onRescue()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("导入日程") },
                            leadingIcon = { Icon(Icons.Outlined.FileUpload, contentDescription = null) },
                            onClick = {
                                showingActions = false
                                onImport()
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("刷新并同步") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, contentDescription = null) },
                            onClick = {
                                showingActions = false
                                onRefresh()
                            },
                        )
                        if (showEnergyToggle) {
                            DropdownMenuItem(
                                text = { Text(if (state.showEnergyOverlay) "隐藏精力色带" else "显示精力色带") },
                                leadingIcon = { Icon(Icons.Outlined.Layers, contentDescription = null) },
                                onClick = {
                                    showingActions = false
                                    onToggleEnergy()
                                },
                            )
                        }
                        if (onOpenAssistant != null) {
                            DropdownMenuItem(
                                text = { Text("与 AI 讨论当天安排") },
                                leadingIcon = {
                                    Icon(
                                        Icons.Outlined.AutoAwesome,
                                        contentDescription = null,
                                        tint = palette.secondary,
                                    )
                                },
                                onClick = {
                                    showingActions = false
                                    onOpenAssistant()
                                },
                            )
                        }
                    }
                }
            }

            // Row 2a: Frameless 7-day week strip when in DAY / LIST
            if (showDayStrip) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        CalendarRange.week(selectedDay).days.forEachIndexed { index, day ->
                            val selected = day == selectedDay
                            val isToday = day == state.today
                            val labelColor by animateColorAsState(
                                targetValue = when {
                                    selected -> palette.onSurface
                                    isToday -> palette.secondary
                                    else -> palette.onSurfaceVariant
                                },
                                animationSpec = tween(if (reducedMotion) 0 else 160),
                                label = "Weekday label",
                            )
                            val numBg by animateColorAsState(
                                targetValue = if (selected) palette.primary else androidx.compose.ui.graphics.Color.Transparent,
                                animationSpec = tween(if (reducedMotion) 0 else 190),
                                label = "Day pill bg",
                            )
                            val numColor by animateColorAsState(
                                targetValue = when {
                                    selected -> palette.onPrimary
                                    isToday -> palette.secondary
                                    else -> palette.onSurface
                                },
                                animationSpec = tween(if (reducedMotion) 0 else 160),
                                label = "Day number color",
                            )
                            val interaction = remember { MutableInteractionSource() }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .liquidPressScale(enabled = !selected, interactionSource = interaction, pressedScale = 0.93f)
                                    .clip(RoundedCornerShape(14.dp))
                                    .selectable(
                                        selected = selected,
                                        interactionSource = interaction,
                                        indication = null,
                                        role = Role.Tab,
                                        onClick = { onSelectDay(day) },
                                    )
                                    .semantics { contentDescription = chineseDay.format(day) }
                                    .padding(vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    text = weekDayLetters[index],
                                    style = MaterialTheme.typography.labelSmall,
                                    color = labelColor,
                                    fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Medium,
                                )
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(numBg),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = day.dayOfMonth.toString(),
                                        style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                                        color = numColor,
                                        fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Medium,
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isToday && !selected) palette.secondary else androidx.compose.ui.graphics.Color.Transparent,
                                        ),
                                )
                            }
                        }
                    }
                    HairlineDivider()
                }
            }

            // Row 2b: Liquid view switcher pill + DAY/LIST toggle glass orb
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                WorkbenchSegments(
                    options = calendarViews,
                    selection = if (state.view == CalendarView.LIST) CalendarView.DAY else state.view,
                    onSelect = onSelectView,
                    modifier = Modifier.weight(1f),
                    track = glass.glassFill.copy(alpha = 0.62f),
                    indicator = glass.dockIndicatorFill,
                )
                AnimatedVisibility(
                    visible = showDayStrip,
                    enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(180)) + scaleIn(initialScale = 0.85f),
                    exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(130)) + scaleOut(targetScale = 0.85f),
                ) {
                    val isList = state.view == CalendarView.LIST
                    GlacierChoicePill(
                        label = if (isList) "时间轴" else "列表",
                        selected = isList,
                        leadingIcon = if (isList) Icons.Outlined.CalendarViewDay else Icons.Outlined.ViewAgenda,
                        onClick = { onSelectView(if (isList) CalendarView.DAY else CalendarView.LIST) },
                    )
                }
            }
        }
    }

    if (pickingDate) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = selectedDay.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        val pickerColors = DatePickerDefaults.colors(containerColor = glass.sheetBackground)
        DatePickerDialog(
            onDismissRequest = { pickingDate = false },
            shape = RoundedCornerShape(28.dp),
            colors = pickerColors,
            confirmButton = {
                TextButton(
                    onClick = {
                        picker.selectedDateMillis?.let {
                            onSelectDay(Instant.ofEpochMilli(it).atOffset(ZoneOffset.UTC).toLocalDate())
                        }
                        pickingDate = false
                    },
                ) { Text("选择") }
            },
            dismissButton = {
                TextButton(onClick = { pickingDate = false }) { Text("取消") }
            },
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
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val palette = MaterialTheme.colorScheme
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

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
                .padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            GlacierSheetHeader(
                title = item.title,
                subtitle = "${ShixuFormatters.formatDateTime(item.startAt, zone)} – ${ShixuFormatters.formatDateTime(item.endAt, zone)} · ${item.durationMinutes} 分钟",
                onDismiss = onDismiss,
            )

            when (syncState) {
                CachedScheduleItemEntity.SYNC_STATE_PENDING_CREATE,
                CachedScheduleItemEntity.SYNC_STATE_PENDING_UPDATE,
                -> Text(
                    text = "待同步 · 联网后自动上传",
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.warning,
                )

                CachedScheduleItemEntity.SYNC_STATE_CONFLICT -> Text(
                    text = "同步冲突 · 请在日历顶部冲突提示中处理",
                    style = MaterialTheme.typography.labelMedium,
                    color = semantic.depleted,
                )
            }

            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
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
                            value = if (item.reminderMinutes > 0L) "提前 ${item.reminderMinutes} 分钟" else "不提醒",
                            modifier = Modifier.weight(1f),
                        )
                        DetailMetaCell(
                            label = "标签",
                            value = item.presentation?.attributeTag?.appearance?.label
                                ?: if (item.meetingProposalId != null) "团队会议" else "无",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    item.presentation?.goalTitle?.takeIf { it.isNotBlank() }?.let { goal ->
                        HairlineDivider()
                        DetailMetaCell(label = "关联目标", value = goal)
                    }
                    if (item.notes.isNotBlank()) {
                        HairlineDivider()
                        DetailMetaCell(label = "备注", value = item.notes)
                    }
                }
            }

            if (item.meetingProposalId != null) {
                Text(
                    text = if (isOffline) {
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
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
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                        shape = CircleShape,
                        contentPadding = PaddingValues(horizontal = 16.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = palette.secondary,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(17.dp),
                        )
                        Text("让 AI 调整此日程")
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailMetaCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = MaterialTheme.colorScheme
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = palette.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = palette.onSurface,
        )
    }
}
