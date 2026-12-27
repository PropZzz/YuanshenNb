package app.shixu.feature.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shixu.core.network.generated.models.ReviewEnergySummary
import app.shixu.core.network.generated.models.ReviewRescueSummary
import app.shixu.core.network.generated.models.ReviewScheduleSummary
import app.shixu.core.network.generated.models.ReviewSummaryResponse
import app.shixu.core.network.generated.models.ReviewWearableSummary
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.WorkbenchHero
import app.shixu.core.ui.components.rememberFreshnessBadgeSpec
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

private val axisDay = DateTimeFormatter.ofPattern("M/d", Locale.ROOT)
private val syncTime = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm", Locale.ROOT)

@Composable
internal fun ReviewCompletionCard(schedule: ReviewScheduleSummary) {
    val glass = LocalShixuGlassTokens.current
    val reduced = rememberReducedMotion()
    val progress by
        animateFloatAsState(
            schedule.completionRate?.toFloat()?.coerceIn(0f, 1f) ?: 0f,
            tween(if (reduced) 0 else 460),
            label = "Completion blocks",
        )
    WorkbenchHero {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "计划完成率",
                color = glass.heroOnSurfaceMuted,
                style = MaterialTheme.typography.labelLarge,
            )
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    schedule.completionRate?.let { "${(it*100).roundToInt()}%" } ?: "—",
                    style =
                        TabularNumeralStyle.copy(
                            fontSize = 62.sp,
                            lineHeight = 68.sp,
                            fontWeight = FontWeight.ExtraLight,
                            letterSpacing = (-2).sp,
                        ),
                    modifier = Modifier.weight(1f),
                )
                Column(
                    Modifier.weight(1f).padding(bottom = 7.dp),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        if (schedule.completionRate == null) "本周期暂无日程"
                        else "完成 ${schedule.completedItems} / ${schedule.totalItems} 项",
                        style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                    )
                    Text(
                        "累计规划 ${plannedTime(schedule.totalPlannedMinutes)}",
                        color = glass.heroOnSurfaceMuted,
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().semantics {
                    contentDescription =
                        schedule.completionRate?.let { "完成率 ${(it*100).roundToInt()}%" } ?: "无完成率数据"
                },
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                repeat(20) { i ->
                    Box(
                        Modifier.weight(1f)
                            .height(10.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(
                                if (i < (progress * 20).roundToInt()) glass.heroAccent
                                else Color.White.copy(alpha = .18f)
                            )
                    )
                }
            }
        }
    }
}

@Composable
internal fun ReviewEnergyCard(energy: ReviewEnergySummary, window: ReviewWindow) {
    ReviewCard("精力趋势") {
        if (energy.daily.isEmpty()) {
            ReviewNote("这段时间还没有精力记录。到「精力」页查看数据来源或刷新记录。")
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
                ReviewNote(
                    "最高 ${peak.score} 分（${axisDay.format(peak.localDay)}） · 最低 ${lowest.score} 分（${axisDay.format(lowest.localDay)}）"
                )
            }
        }
    }
}

@Composable
private fun ReviewEnergyChart(energy: ReviewEnergySummary, window: ReviewWindow) {
    val dates =
        remember(window) { List(window.dayCount.toInt()) { window.from.plusDays(it.toLong()) } }
    val points = remember(energy.daily) { energy.daily.associateBy { it.localDay } }
    var selectedDay by
        rememberSaveable(window.from.toString(), window.to.toString()) {
            mutableStateOf<String?>(null)
        }
    val selected = selectedDay?.let(LocalDate::parse) ?: energy.daily.last().localDay
    val palette = MaterialTheme.colorScheme
    val glass = LocalShixuGlassTokens.current
    val measurer = rememberTextMeasurer()
    val textStyle = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle)
    val scroll = androidx.compose.foundation.rememberScrollState()
    // Keep long periods readable without compressing a month into seven labels.
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val plotWidth = maxOf(maxWidth, (dates.size * 34).dp)
        Box(Modifier.fillMaxWidth().horizontalScroll(scroll)) {
            Canvas(
                Modifier.width(plotWidth)
                    .height(164.dp)
                    .semantics { contentDescription = "周期精力柱状图，0 至 100 分，无记录日期留空" }
                    .pointerInput(window) {
                        detectTapGestures { touch ->
                            val cell = size.width / dates.size.toFloat()
                            selectedDay =
                                dates[(touch.x / cell).toInt().coerceIn(dates.indices)].toString()
                        }
                    }
            ) {
                val top = 27.dp.toPx()
                val baseline = size.height - 26.dp.toPx()
                val h = baseline - top
                val cell = size.width / dates.size
                val barWidth = minOf(12.dp.toPx(), cell * .40f)
                listOf(25, 75).forEach { level ->
                    val y = baseline - h * level / 100f
                    drawLine(
                        glass.hairline,
                        Offset(0f, y),
                        Offset(size.width, y),
                        1.dp.toPx(),
                        pathEffect =
                            PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())),
                    )
                }
                dates.forEachIndexed { i, day ->
                    val cx = cell * (i + .5f)
                    val point = points[day]
                    if (point != null) {
                        val barHeight = h * point.score.coerceIn(0, 100) / 100f
                        drawRoundRect(
                            if (day == selected) palette.primary
                            else palette.primary.copy(alpha = .14f),
                            Offset(cx - barWidth / 2, baseline - barHeight),
                            Size(barWidth, barHeight),
                            CornerRadius(barWidth / 2),
                        )
                        if (day == selected) {
                            val label =
                                measurer.measure(
                                    "${point.score} 分",
                                    textStyle.copy(
                                        color = palette.onPrimary,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                )
                            val bubbleW = label.size.width + 18.dp.toPx()
                            val bubbleH = label.size.height + 6.dp.toPx()
                            val bx =
                                (cx - bubbleW / 2).coerceIn(
                                    0f,
                                    (size.width - bubbleW).coerceAtLeast(0f),
                                )
                            val by =
                                (baseline - barHeight - bubbleH - 5.dp.toPx()).coerceAtLeast(0f)
                            drawRoundRect(
                                palette.primary,
                                Offset(bx, by),
                                Size(bubbleW, bubbleH),
                                CornerRadius(bubbleH / 2),
                            )
                            drawText(label, topLeft = Offset(bx + 9.dp.toPx(), by + 3.dp.toPx()))
                        }
                    }
                    val label =
                        measurer.measure(
                            axisDay.format(day),
                            textStyle.copy(
                                color =
                                    if (day == selected) palette.primary
                                    else palette.onSurfaceVariant,
                                fontWeight =
                                    if (day == selected) FontWeight.Bold else FontWeight.Normal,
                            ),
                        )
                    drawText(
                        label,
                        topLeft = Offset(cx - label.size.width / 2, baseline + 8.dp.toPx()),
                    )
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { selectedDay = selected.minusDays(1).toString() },
            enabled = selected > window.from,
        ) {
            Icon(Icons.Outlined.ChevronLeft, "前一天精力")
        }
        Column(Modifier.weight(1f)) {
            val point = points[selected]
            Text(
                "${axisDay.format(selected)}  ${point?.let { "${it.score} 分" } ?: "暂无记录"}",
                style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
            )
            point?.let { ReviewNote(rememberFreshnessBadgeSpec(it.dataFreshness).shortLabel) }
        }
        IconButton(
            onClick = { selectedDay = selected.plusDays(1).toString() },
            enabled = selected < window.to,
        ) {
            Icon(Icons.Outlined.ChevronRight, "后一天精力")
        }
    }
}

@Composable
internal fun ReviewMetricsGrid(data: ReviewSummaryResponse) {
    val cards =
        listOf(
            Triple(
                "待完成日程",
                "${data.schedule.pendingItems} 项",
                "已取消 ${data.schedule.cancelledItems} 项",
            ),
            Triple(
                "日程救援与重排",
                "${data.rescue.totalCount} 次",
                "生效 ${data.rescue.appliedCount} · 撤销 ${data.rescue.revertedCount}",
            ),
            Triple(
                "精力记录",
                "${data.energy.recordedDays} 天",
                data.energy.averageScore?.let { "均值 %.1f 分".format(it) } ?: "暂无精力记录",
            ),
            Triple(
                "已完成规划时长",
                plannedTime(data.schedule.completedPlannedMinutes),
                "累计 ${plannedTime(data.schedule.totalPlannedMinutes)}",
            ),
        )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        cards.chunked(2).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { (label, value, note) ->
                    WorkbenchCard(Modifier.weight(1f)) {
                        Column(
                            Modifier.padding(16.dp).heightIn(min = 114.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Text(
                                label,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                value,
                                style =
                                    MaterialTheme.typography.headlineSmall.merge(
                                        TabularNumeralStyle
                                    ),
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                note,
                                style =
                                    MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
            }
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
                    ReviewValue(
                        ShixuFormatters.categoryLabel(category.category),
                        plannedTime(category.plannedMinutes),
                    )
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
            ReviewNote("本周期没有调整记录。遇到临时任务时，可在日历中预览救援方案。")
        } else {
            ReviewNote(
                "共 ${rescue.totalCount} 次 · 生效 ${rescue.appliedCount} 次 · 撤销 ${rescue.revertedCount} 次"
            )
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
internal fun ReviewWearableCard(
    wearable: ReviewWearableSummary,
    zone: ZoneId,
    onOpenEnergy: () -> Unit,
) {
    val hasWearableData =
        wearable.primaryWearableSource != ReviewWearableSummary.PrimaryWearableSource.none ||
            wearable.latestWearableSyncAt != null ||
            wearable.latestWearableRecordedAt != null
    if (!hasWearableData) return

    ReviewCard("设备同步") {
        val source =
            when (wearable.primaryWearableSource) {
                ReviewWearableSummary.PrimaryWearableSource.health_connect -> "系统健康数据"
                ReviewWearableSummary.PrimaryWearableSource.ble_gatt -> "蓝牙心率设备"
                ReviewWearableSummary.PrimaryWearableSource.none -> "穿戴设备"
            }
        Text(
            source,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.secondary,
        )
        val syncTimeAt = wearable.latestWearableSyncAt ?: wearable.latestWearableRecordedAt
        ReviewValue("最近同步", syncTimeAt.localTime(zone))
        TextButton(onClick = onOpenEnergy, modifier = Modifier.align(Alignment.End)) {
            Text("查看精力")
        }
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
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            value,
            style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ReviewNote(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun plannedTime(minutes: Long): String =
    when {
        minutes < 60 -> "$minutes 分钟"
        minutes % 60 == 0L -> "${minutes / 60} 小时"
        else -> "${minutes / 60} 小时 ${minutes % 60} 分"
    }

private fun OffsetDateTime?.localTime(zone: ZoneId): String =
    this?.atZoneSameInstant(zone)?.let(syncTime::format) ?: "暂无"
