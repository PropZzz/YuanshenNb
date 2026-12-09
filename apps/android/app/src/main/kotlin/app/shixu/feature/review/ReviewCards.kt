package app.shixu.feature.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.ReviewEnergySummary
import app.shixu.core.network.generated.models.ReviewRescueSummary
import app.shixu.core.network.generated.models.ReviewScheduleSummary
import app.shixu.core.network.generated.models.ReviewWearableSummary
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchEasing
import app.shixu.core.ui.components.rememberFreshnessBadgeSpec
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private val axisDay = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)
private val syncTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)

@Composable
internal fun ReviewCompletionCard(schedule: ReviewScheduleSummary) {
    val rate = schedule.completionRate
    val reducedMotion = rememberReducedMotion()
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val progress by animateFloatAsState(
        targetValue = rate?.toFloat() ?: 0f,
        animationSpec = tween(if (reducedMotion) 0 else 460, easing = WorkbenchEasing),
        label = "Completion progress",
    )
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        strong = true,
        prismEdge = true,
        elevation = 6.dp,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "计划完成率",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = rate?.let { "${(it * 100).roundToInt()}%" } ?: "—",
                    style = MaterialTheme.typography.displayLarge.copy(
                        fontFamily = FontFamily.SansSerif,
                        fontWeight = FontWeight.Light,
                        fontSize = 52.sp,
                        lineHeight = 56.sp,
                        letterSpacing = (-1.6).sp,
                        fontFeatureSettings = "tnum",
                    ),
                    color = colors.onSurface,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = if (rate == null) "本周期暂无日程" else "完成 ${schedule.completedItems} / ${schedule.totalItems} 项",
                        style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
                        color = colors.onSurface,
                    )
                    Text(
                        text = "计划 ${plannedTime(schedule.totalPlannedMinutes)}",
                        color = colors.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                    )
                }
            }
            if (rate != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = semantic.peak,
                    trackColor = colors.surfaceContainerHigh,
                    strokeCap = StrokeCap.Round,
                )
            }
        }
    }
}

@Composable
internal fun ReviewEnergyCard(energy: ReviewEnergySummary, window: ReviewWindow) {
    ReviewCard("精力趋势") {
        if (energy.daily.isEmpty()) {
            ReviewNote("这段时间还没有精力记录。")
        } else {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    energy.averageScore?.let { "均值 %.1f 分".format(Locale.ROOT, it) } ?: "均值 —",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                    color = MaterialTheme.colorScheme.secondary,
                )
                ReviewNote("有记录 ${energy.recordedDays} 天")
            }
            ReviewEnergyChart(energy, window)
            val peak = energy.peakDay
            val lowest = energy.lowestDay
            if (peak != null && lowest != null) {
                ReviewNote("最高 ${peak.score} 分（${axisDay.format(peak.localDay)}） · 最低 ${lowest.score} 分（${axisDay.format(lowest.localDay)}）")
            }
        }
    }
}

@Composable
private fun ReviewEnergyChart(energy: ReviewEnergySummary, window: ReviewWindow) {
    val dates = remember(window) { List(window.dayCount.toInt()) { window.from.plusDays(it.toLong()) } }
    val points = remember(energy.daily) { energy.daily.associateBy { it.localDay } }
    var selectedDay by rememberSaveable(window.from.toString(), window.to.toString()) { mutableStateOf<String?>(null) }
    val selected = selectedDay?.let(LocalDate::parse) ?: energy.daily.last().localDay
    val index = ChronoUnit.DAYS.between(window.from, selected).toInt()
    val reducedMotion = rememberReducedMotion()
    val highlight by animateFloatAsState(
        targetValue = index.toFloat(),
        animationSpec = tween(if (reducedMotion) 0 else 220, easing = WorkbenchEasing),
        label = "Selected energy day",
    )
    val palette = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val glass = LocalShixuGlassTokens.current
    val side = 10.dp
    val left = 34.dp

    Box {
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(138.dp)
                .semantics { contentDescription = "周期精力曲线，分数范围 0 至 100，未记录日期留空" }
                .pointerInput(window) {
                    detectTapGestures { touch ->
                        val usableWidth = (size.width - left.toPx() - side.toPx()).coerceAtLeast(1f)
                        val fraction = ((touch.x - left.toPx()) / usableWidth).coerceIn(0f, 1f)
                        selectedDay = dates[(fraction * dates.lastIndex).roundToInt()].toString()
                    }
                },
        ) {
            val h = size.height - side.toPx() * 2
            val w = size.width - left.toPx() - side.toPx()
            val steps = dates.lastIndex.coerceAtLeast(1)
            fun x(dayIndex: Float): Float = left.toPx() + if (dates.size == 1) w / 2 else w * dayIndex / steps
            fun coord(dayIndex: Int, score: Long) = Offset(x(dayIndex.toFloat()), side.toPx() + h * (1 - score / 100f))

            for (level in listOf(0L, 50L, 100L)) {
                val y = coord(0, level).y
                drawLine(glass.hairline, Offset(left.toPx(), y), Offset(size.width - side.toPx(), y), 1.dp.toPx())
            }
            val cursor = x(highlight)
            drawLine(palette.secondary.copy(alpha = 0.28f), Offset(cursor, side.toPx()), Offset(cursor, size.height - side.toPx()), 1.5.dp.toPx())
            dates.forEachIndexed { i, day ->
                val point = points[day] ?: return@forEachIndexed
                val center = coord(i, point.score)
                val previous = points[day.minusDays(1)]
                if (i > 0 && previous != null) {
                    drawLine(palette.secondary, coord(i - 1, previous.score), center, 2.2.dp.toPx(), StrokeCap.Round)
                }
                val color = when (point.dataFreshness) {
                    DataFreshness.baseline_only -> palette.outline
                    DataFreshness.replay_demo -> semantic.warning
                    else -> semantic.peak
                }
                if (day == selected) {
                    drawCircle(palette.secondary.copy(alpha = 0.22f), 8.dp.toPx(), center)
                    drawCircle(palette.surface, 4.5.dp.toPx(), center)
                }
                drawCircle(color, 3.dp.toPx(), center)
            }
        }
        Column(Modifier.height(138.dp).padding(vertical = 2.dp), verticalArrangement = Arrangement.SpaceBetween) {
            listOf("100", "50", "0").forEach { value ->
                Text(value, style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle), color = palette.onSurfaceVariant)
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = left, end = side), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(axisDay.format(window.from), style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle), color = palette.onSurfaceVariant)
        if (window.from != window.to) {
            Text(axisDay.format(window.to), style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle), color = palette.onSurfaceVariant)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { selectedDay = selected.minusDays(1).toString() }, enabled = selected > window.from) {
            Icon(Icons.Outlined.ChevronLeft, "前一天精力")
        }
        Column(Modifier.weight(1f)) {
            val point = points[selected]
            Text(
                "${axisDay.format(selected)}  ${point?.let { "${it.score} 分" } ?: "暂无记录"}",
                style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
            )
            if (point != null) ReviewNote(rememberFreshnessBadgeSpec(point.dataFreshness).shortLabel)
        }
        IconButton(onClick = { selectedDay = selected.plusDays(1).toString() }, enabled = selected < window.to) {
            Icon(Icons.Outlined.ChevronRight, "后一天精力")
        }
    }
}

@Composable
internal fun ReviewScheduleCard(schedule: ReviewScheduleSummary) {
    ReviewCard("日程负荷") {
        ReviewNote("待完成 ${schedule.pendingItems} 项 · 已取消 ${schedule.cancelledItems} 项")
        if (schedule.byCategory.isEmpty()) {
            ReviewNote("本周期暂无分类记录。")
        } else {
            schedule.byCategory.forEach { category ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    ReviewValue(ShixuFormatters.categoryLabel(category.category), plannedTime(category.plannedMinutes))
                    val total = schedule.totalPlannedMinutes
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { category.plannedMinutes.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(),
                            color = MaterialTheme.colorScheme.secondary,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            strokeCap = StrokeCap.Round,
                        )
                    }
                    ReviewNote("完成 ${category.completedCount} / ${category.itemCount} 项")
                }
            }
            HairlineDivider()
            ReviewValue("已完成日程的计划时长", plannedTime(schedule.completedPlannedMinutes))
        }
    }
}

@Composable
internal fun ReviewRescueCard(rescue: ReviewRescueSummary) {
    ReviewCard("救援记录") {
        if (rescue.totalCount == 0L) {
            ReviewNote("本周期暂无救援记录。")
        } else {
            ReviewNote("共 ${rescue.totalCount} 次 · 生效 ${rescue.appliedCount} 次 · 撤销 ${rescue.revertedCount} 次")
            HairlineDivider()
            Text("触发原因", style = MaterialTheme.typography.labelLarge)
            ReviewValue("紧急任务", "${rescue.byReason.urgentTask} 次")
            ReviewValue("团队会议过载", "${rescue.byReason.teamMeetingOverload} 次")
            ReviewValue("穿戴疲劳", "${rescue.byReason.wearableFatigue} 次")
            HairlineDivider()
            Text("采纳策略", style = MaterialTheme.typography.labelLarge)
            ReviewValue("保护截止时间", "${rescue.byStrategy.protectDeadline} 次")
            ReviewValue("优先恢复", "${rescue.byStrategy.protectRecovery} 次")
            ReviewValue("最少改动", "${rescue.byStrategy.minimizeChanges} 次")
        }
    }
}

@Composable
internal fun ReviewWearableCard(wearable: ReviewWearableSummary, zone: ZoneId, onOpenEnergy: () -> Unit) {
    val hasWearableData = wearable.primaryWearableSource != ReviewWearableSummary.PrimaryWearableSource.none ||
        wearable.latestWearableSyncAt != null ||
        wearable.latestWearableRecordedAt != null
    if (!hasWearableData) return

    ReviewCard("设备同步") {
        val source = when (wearable.primaryWearableSource) {
            ReviewWearableSummary.PrimaryWearableSource.health_connect -> "系统健康数据"
            ReviewWearableSummary.PrimaryWearableSource.ble_gatt -> "蓝牙心率设备"
            ReviewWearableSummary.PrimaryWearableSource.none -> "穿戴设备"
        }
        Text(source, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
        val syncTimeAt = wearable.latestWearableSyncAt ?: wearable.latestWearableRecordedAt
        ReviewValue("最近同步", syncTimeAt.localTime(zone))
        TextButton(onClick = onOpenEnergy, modifier = Modifier.align(Alignment.End)) { Text("查看精力") }
    }
}

@Composable
private fun ReviewCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = false,
        elevation = 3.dp,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun ReviewValue(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle), color = MaterialTheme.colorScheme.onSurface)
    }
}

@Composable
private fun ReviewNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun plannedTime(minutes: Long): String = when {
    minutes < 60 -> "$minutes 分钟"
    minutes % 60 == 0L -> "${minutes / 60} 小时"
    else -> "${minutes / 60} 小时 ${minutes % 60} 分"
}

private fun OffsetDateTime?.localTime(zone: ZoneId): String =
    this?.atZoneSameInstant(zone)?.let(syncTime::format) ?: "暂无"
