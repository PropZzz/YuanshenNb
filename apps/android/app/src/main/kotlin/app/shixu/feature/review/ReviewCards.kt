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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.ReviewEnergySummary
import app.shixu.core.network.generated.models.ReviewRescueSummary
import app.shixu.core.network.generated.models.ReviewScheduleSummary
import app.shixu.core.network.generated.models.ReviewWearableSummary
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.WorkbenchEasing
import app.shixu.core.ui.components.WorkbenchHero
import app.shixu.core.ui.components.WorkbenchHeroAccent
import app.shixu.core.ui.components.WorkbenchHeroMuted
import app.shixu.core.ui.components.WorkbenchHeroTrack
import app.shixu.core.ui.components.rememberFreshnessBadgeSpec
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
    val progress by animateFloatAsState(
        targetValue = rate?.toFloat() ?: 0f,
        animationSpec = tween(460, easing = WorkbenchEasing),
        label = "Completion progress",
    )
    WorkbenchHero {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("计划完成率", style = MaterialTheme.typography.titleMedium, color = WorkbenchHeroMuted)
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    rate?.let { "${(it * 100).roundToInt()}%" } ?: "—",
                    style = MaterialTheme.typography.displayLarge.merge(TabularNumeralStyle),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (rate == null) "本周期暂无日程" else "完成 ${schedule.completedItems} / ${schedule.totalItems} 项",
                        style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
                    )
                    Text("计划 ${plannedTime(schedule.totalPlannedMinutes)}", color = WorkbenchHeroMuted, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (rate != null) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = WorkbenchHeroAccent,
                    trackColor = WorkbenchHeroTrack,
                )
            }
        }
    }
}

@Composable
internal fun ReviewEnergyCard(energy: ReviewEnergySummary, window: ReviewWindow) {
    ReviewCard("精力趋势") {
        if (energy.daily.isEmpty()) {
            ReviewNote("本周期暂无精力快照。")
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    energy.averageScore?.let { "均值 %.1f 分".format(Locale.ROOT, it) } ?: "均值 —",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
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
    val highlight by animateFloatAsState(index.toFloat(), tween(220, easing = WorkbenchEasing), label = "Selected energy day")
    val palette = MaterialTheme.colorScheme
    val side = 10.dp
    val left = 34.dp

    Box {
        Canvas(
            Modifier.fillMaxWidth().height(138.dp)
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
                drawLine(palette.outlineVariant, Offset(left.toPx(), y), Offset(size.width - side.toPx(), y), 1.dp.toPx())
            }
            val cursor = x(highlight)
            drawLine(palette.primary.copy(alpha = 0.27f), Offset(cursor, side.toPx()), Offset(cursor, size.height - side.toPx()), 2.dp.toPx())
            dates.forEachIndexed { i, day ->
                val point = points[day] ?: return@forEachIndexed
                val center = coord(i, point.score)
                val previous = points[day.minusDays(1)]
                if (i > 0 && previous != null) {
                    drawLine(palette.primary, coord(i - 1, previous.score), center, 2.dp.toPx(), StrokeCap.Round)
                }
                val color = when (point.dataFreshness) {
                    DataFreshness.baseline_only -> palette.outline
                    DataFreshness.replay_demo -> palette.tertiary
                    else -> palette.primary
                }
                if (day == selected) drawCircle(palette.secondaryContainer, 7.dp.toPx(), center)
                drawCircle(color, 3.dp.toPx(), center)
            }
        }
        Column(Modifier.height(138.dp).padding(vertical = 2.dp), verticalArrangement = Arrangement.SpaceBetween) {
            listOf("100", "50", "0").forEach { value -> ReviewNote(value) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(start = left, end = side), horizontalArrangement = Arrangement.SpaceBetween) {
        ReviewNote(axisDay.format(window.from))
        if (window.from != window.to) ReviewNote(axisDay.format(window.to))
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { selectedDay = selected.minusDays(1).toString() }, enabled = selected > window.from) {
            Icon(Icons.Outlined.ChevronLeft, "前一天精力")
        }
        Column(Modifier.weight(1f)) {
            val point = points[selected]
            Text(
                "${axisDay.format(selected)}  ${point?.let { "${it.score} 分" } ?: "无快照"}",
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
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    ReviewValue(ShixuFormatters.categoryLabel(category.category), plannedTime(category.plannedMinutes))
                    val total = schedule.totalPlannedMinutes
                    if (total > 0) {
                        LinearProgressIndicator(
                            progress = { category.plannedMinutes.toFloat() / total },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    ReviewNote("完成 ${category.completedCount} / ${category.itemCount} 项")
                }
            }
            HorizontalDivider()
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
            HorizontalDivider()
            Text("触发原因", style = MaterialTheme.typography.labelLarge)
            ReviewValue("紧急任务", "${rescue.byReason.urgentTask} 次")
            ReviewValue("团队会议过载", "${rescue.byReason.teamMeetingOverload} 次")
            ReviewValue("穿戴疲劳", "${rescue.byReason.wearableFatigue} 次")
            HorizontalDivider()
            Text("采纳策略", style = MaterialTheme.typography.labelLarge)
            ReviewValue("保护截止时间", "${rescue.byStrategy.protectDeadline} 次")
            ReviewValue("优先恢复", "${rescue.byStrategy.protectRecovery} 次")
            ReviewValue("最少改动", "${rescue.byStrategy.minimizeChanges} 次")
        }
    }
}

@Composable
internal fun ReviewWearableCard(wearable: ReviewWearableSummary, zone: ZoneId, onOpenEnergy: () -> Unit) {
    ReviewCard("穿戴同步摘要") {
        val source = when (wearable.primaryWearableSource) {
            ReviewWearableSummary.PrimaryWearableSource.health_connect -> "Health Connect"
            ReviewWearableSummary.PrimaryWearableSource.ble_gatt -> "蓝牙心率设备"
            ReviewWearableSummary.PrimaryWearableSource.none -> "暂无真实穿戴同步"
        }
        Text(source, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        ReviewValue("最近穿戴同步", wearable.latestWearableSyncAt.localTime(zone))
        ReviewValue("最近实际采样", wearable.latestWearableRecordedAt.localTime(zone))
        ReviewValue("最近测试回放", wearable.latestReplaySeedAt.localTime(zone))
        HorizontalDivider()
        Text("周期内样本", style = MaterialTheme.typography.labelLarge)
        ReviewValue("Health Connect", "${wearable.periodSampleCounts.healthConnect} 条")
        ReviewValue("蓝牙采集", "${wearable.periodSampleCounts.bleGatt} 条")
        ReviewValue("测试回放", "${wearable.periodSampleCounts.replayDemo} 条")
        TextButton(onClick = onOpenEnergy, modifier = Modifier.align(Alignment.End)) { Text("返回精力") }
    }
}

@Composable
private fun ReviewCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    WorkbenchCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        Text(value, style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle))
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
