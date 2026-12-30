package app.shixu.feature.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import app.shixu.core.data.AppSessionState
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.ReviewSummaryResponse
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LoadingSkeletonCard
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

private val periodOptions = listOf(ReviewPeriod.WEEK to "周度", ReviewPeriod.MONTH to "月度", ReviewPeriod.CUSTOM to "自定义")
private val shortDay = DateTimeFormatter.ofPattern("M月d日", Locale.SIMPLIFIED_CHINESE)
private val fullDay = DateTimeFormatter.ofPattern("uuuu年M月d日", Locale.SIMPLIFIED_CHINESE)
private val numericDay = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)

@Composable
internal fun ReviewScreen(
    onBack: () -> Unit,
    viewModel: ReviewViewModel = activityHiltViewModel(),
) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val user = (session as? AppSessionState.Authenticated)?.user ?: return
    val zone = remember(user.timezone) { runCatching { ZoneId.of(user.timezone) }.getOrDefault(ZoneId.of("Asia/Shanghai")) }
    val today = LocalDate.now(zone)
    var period by rememberSaveable(user.id, zone.id) { mutableStateOf(ReviewPeriod.WEEK) }
    var anchor by rememberSaveable(user.id, zone.id) { mutableStateOf(today.toString()) }
    var customFrom by rememberSaveable(user.id, zone.id) { mutableStateOf(today.toString()) }
    var customTo by rememberSaveable(user.id, zone.id) { mutableStateOf(today.toString()) }
    var choosingRange by rememberSaveable(user.id, zone.id) { mutableStateOf(false) }
    val window = when (period) {
        ReviewPeriod.WEEK -> ReviewWindow.week(LocalDate.parse(anchor))
        ReviewPeriod.MONTH -> ReviewWindow.month(LocalDate.parse(anchor))
        ReviewPeriod.CUSTOM -> ReviewWindow(LocalDate.parse(customFrom), LocalDate.parse(customTo))
    }
    var summary by remember(user.id, zone, window) { mutableStateOf<ReviewSummaryResponse?>(null) }
    var loading by remember(user.id, zone, window) { mutableStateOf(true) }
    var error by remember(user.id, zone, window) { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    LaunchedEffect(lifecycle, user.id, zone, window) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.observe(window).collect { update ->
                when (update) {
                    ReviewLoad.Loading -> {
                        loading = true
                        error = null
                    }
                    is ReviewLoad.Finished -> {
                        loading = false
                        when (val result = update.result) {
                            is ApiResult.Success -> {
                                if (window.matches(result.data, zone.id)) summary = result.data
                                else error = "返回的周期或时区与当前选择不符，请重试。"
                            }
                            is ApiResult.HttpError -> error = ErrorMessageMapper.messageFor(result)
                            is ApiResult.NetworkError -> error = if (result.isOffline) "请检查网络连接后重试。" else "暂时无法读取复盘数据。"
                        }
                    }
                }
            }
        }
    }

    fun shift(amount: Long) {
        when (period) {
            ReviewPeriod.WEEK -> anchor = window.from.plusWeeks(amount).toString()
            ReviewPeriod.MONTH -> anchor = window.from.plusMonths(amount).toString()
            ReviewPeriod.CUSTOM -> {
                val offset = window.dayCount * amount
                customFrom = window.from.plusDays(offset).toString()
                customTo = window.to.plusDays(offset).toString()
            }
        }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            ReviewPeriodBar(
                period = period,
                window = window,
                onPeriod = {
                    if (it == ReviewPeriod.CUSTOM) choosingRange = true
                    else {
                        if (period == ReviewPeriod.CUSTOM) anchor = window.to.toString()
                        period = it
                    }
                },
                onPrevious = { shift(-1L) },
                onNext = { shift(1L) },
                onCurrent = {
                    if (period == ReviewPeriod.CUSTOM) period = ReviewPeriod.WEEK
                    anchor = LocalDate.now(zone).toString()
                },
                onPickRange = { choosingRange = true },
            )
        }
        val data = summary
        error?.let { message ->
            item {
                StateBanner(
                    TagTone.warning, Icons.Outlined.WarningAmber,
                    title = if (data == null) "复盘加载失败" else "刷新失败，显示上次查询",
                    message = message,
                    actionLabel = "重试",
                    onAction = viewModel::refresh,
                )
            }
        }
        if (data == null && loading) item { LoadingSkeletonCard(lines = 4) }
        if (data != null) {
            if (loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            item { ReviewCompletionCard(data.schedule) }
            item { ReviewEnergyCard(data.energy, window) }
            item { ReviewMetricsGrid(data) }
            item { ReviewScheduleCard(data.schedule) }
            item { ReviewRescueCard(data.rescue) }
            item { ReviewWearableCard(data.wearable, zone, onOpenEnergy = onBack) }
        }
    }

    if (choosingRange) {
        ReviewRangeDialog(window, onDismiss = { choosingRange = false }) { chosen ->
            customFrom = chosen.from.toString()
            customTo = chosen.to.toString()
            period = ReviewPeriod.CUSTOM
            choosingRange = false
        }
    }
}

@Composable
private fun ReviewPeriodBar(
    period: ReviewPeriod,
    window: ReviewWindow,
    onPeriod: (ReviewPeriod) -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onCurrent: () -> Unit,
    onPickRange: () -> Unit,
) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = false,
        elevation = 3.dp,
    ) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            val compact = maxWidth / LocalDensity.current.fontScale < 285.dp
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                WorkbenchSegments(periodOptions, period, onPeriod)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onPrevious, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Outlined.ChevronLeft, "上个周期")
                    }
                    Row(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 40.dp)
                            .clip(CircleShape)
                            .clickable(onClickLabel = "选择复盘日期", onClick = onPickRange)
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Column(Modifier.weight(1f, fill = false)) {
                            if (compact) {
                                val years = if (window.from.year == window.to.year) "${window.from.year}年"
                                else "${window.from.year}–${window.to.year}"
                                Text(years, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "${numericDay.format(window.from)}–${numericDay.format(window.to)}",
                                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                                )
                            } else {
                                Text(window.label(), style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle))
                            }
                        }
                        Icon(Icons.Outlined.KeyboardArrowDown, contentDescription = null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton(onClick = onNext, modifier = Modifier.size(38.dp)) {
                        Icon(Icons.Outlined.ChevronRight, "下个周期")
                    }
                    TextButton(onClick = onCurrent, contentPadding = PaddingValues(horizontal = 10.dp)) {
                        Text(if (period == ReviewPeriod.MONTH) "本月" else "本周")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewRangeDialog(window: ReviewWindow, onDismiss: () -> Unit, onApply: (ReviewWindow) -> Unit) {
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = window.from.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        initialSelectedEndDateMillis = window.to.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        initialDisplayedMonthMillis = window.to.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
    )
    val start = picker.selectedStartDateMillis?.utcDate()
    val end = picker.selectedEndDateMillis?.utcDate()
    val selected = if (start != null && end != null) ReviewWindow(start, end) else null
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.fillMaxWidth().padding(12.dp).fillMaxHeight(0.88f),
            shape = RoundedCornerShape(28.dp),
            color = glass.sheetBackground,
        ) {
            Column {
                DateRangePicker(
                    state = picker,
                    colors = androidx.compose.material3.DatePickerDefaults.colors(containerColor = glass.sheetBackground),
                    modifier = Modifier.weight(1f),
                    title = { Text("自定义复盘日期", Modifier.padding(start = 20.dp, top = 16.dp), style = MaterialTheme.typography.titleMedium) },
                    headline = {
                        Text(
                            selected?.label() ?: start?.let { "${fullDay.format(it)} 至结束日期" } ?: "选择开始日期",
                            modifier = Modifier.padding(start = 20.dp, end = 4.dp),
                            style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                        )
                    },
                )
                if (selected?.isValid == false) {
                    Text(
                        "最多选择 $MAX_REVIEW_DAYS 天。",
                        Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                        color = colors.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Button(
                        onClick = { selected?.let(onApply) },
                        enabled = selected?.isValid == true,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                    ) { Text("应用日期") }
                }
            }
        }
    }
}

private fun ReviewWindow.label(): String {
    val end = (if (from.year == to.year) shortDay else fullDay).format(to)
    return "${fullDay.format(from)} 至 $end"
}

private fun Long.utcDate(): LocalDate = Instant.ofEpochMilli(this).atOffset(ZoneOffset.UTC).toLocalDate()
