package app.shixu.feature.energy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.*
import app.shixu.core.ui.theme.*
import java.time.ZoneId

@Composable
internal fun EnergyHeaderStrip(
    energy: EnergyTodayResponse?,
    offline: Boolean,
    onOpenReview: () -> Unit,
) {
    val spec = energy?.let { rememberFreshnessBadgeSpec(it.dataFreshness, offline) }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            spec?.let { it.label } ?: "暂无同步数据",
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
        )
        TextButton(
            onClick = onOpenReview,
            shape = CircleShape,
            colors =
                ButtonDefaults.textButtonColors(
                    containerColor = LocalShixuGlassTokens.current.glassFill
                ),
        ) {
            Text("周期复盘", maxLines = 1, softWrap = false)
            Icon(Icons.Outlined.ChevronRight, null, Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun EnergyScoreHero(
    energy: EnergyTodayResponse,
    offline: Boolean,
    zoneId: ZoneId,
    onRefresh: () -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    var explain by remember { mutableStateOf(false) }
    val spec = rememberFreshnessBadgeSpec(energy.dataFreshness, offline)
    val tier = ShixuFormatters.tierShortLabel(energy.tier)
    val range =
        when (energy.tier) {
            EnergyTier.peak -> "峰值区间 80–100"
            EnergyTier.steady -> "平稳区间 55–79"
            EnergyTier.strained -> "偏累区间 35–54"
            EnergyTier.depleted -> "恢复区间 0–34"
        }
    WorkbenchHero {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(glass.heroAccent))
                    Text(
                        "$tier · ${spec.shortLabel}",
                        color = glass.heroAccent,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 2,
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier =
                        Modifier.size(48.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f)),
                ) {
                    Icon(Icons.Outlined.Refresh, "刷新精力", tint = glass.heroOnSurface)
                }
            }
            val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.2f
            @OptIn(ExperimentalLayoutApi::class)
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(if (largeText) Modifier.fillMaxWidth() else Modifier.weight(1.15f), verticalAlignment = Alignment.Bottom) {
                    Text(
                        energy.score.toString(),
                        style =
                            TabularNumeralStyle.copy(
                                fontSize = if (largeText) 48.sp else 60.sp,
                                lineHeight = if (largeText) 54.sp else 66.sp,
                                fontWeight = FontWeight.ExtraLight,
                                letterSpacing = (-2).sp,
                            ),
                    )
                    Text(
                        " / 100",
                        modifier = Modifier.padding(bottom = 9.dp),
                        color = glass.heroOnSurfaceMuted,
                        style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                    )
                }
                Column(
                    horizontalAlignment = if (largeText) Alignment.Start else Alignment.End,
                    modifier = Modifier.weight(1f).padding(bottom = 8.dp).align(Alignment.Bottom),
                ) {
                    if (energy.diagnostics.baselineReadyDays > 0) {
                        Text(
                            "恢复贡献 %+.1f 分".format(energy.drivers.autonomicDeltaScore),
                            color = glass.heroAccent,
                            style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                        )
                    }
                    Text(
                        range,
                        color = glass.heroOnSurfaceMuted,
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    )
                }
            }
            EnergySegmentedRuler(energy.score)
            HorizontalDivider(thickness = 0.75.dp, color = Color.White.copy(alpha = 0.14f))
            val shield = energy.focusShields.minByOrNull { it.startAt }
            val advice =
                shield?.let {
                    "${ShixuFormatters.formatTimeRange(it.startAt, it.endAt, zoneId)} 是当天的专注保护时段，适合需要深入思考的任务"
                }
                    ?: when (energy.tier) {
                        EnergyTier.peak -> "当前精力充沛，适合安排需要深入思考的任务"
                        EnergyTier.steady -> "当前状态平稳，按计划推进并保留适当休息"
                        EnergyTier.strained -> "当前精力偏低，建议轻量任务与恢复缓冲交替"
                        EnergyTier.depleted -> "优先恢复，减少高负荷任务并留出休息时间"
                    }
            Text(
                advice,
                color = glass.heroOnSurface,
                style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
            )
            OutlinedButton(
                onClick = { explain = true },
                colors = ButtonDefaults.outlinedButtonColors(contentColor = glass.heroOnSurface),
                border = androidx.compose.foundation.BorderStroke(1.dp, glass.heroOnSurface.copy(alpha = .48f)),
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text("查看分数依据与更新时间") }
        }
    }
    if (explain) {
        val baseline = energy.diagnostics.baselineReadyDays
        val timestamp = energy.computedAt.atZoneSameInstant(zoneId)
        val colors = app.shixu.core.ui.theme.LocalSecondaryPalette.current
        AlertDialog(
            containerColor = colors.porcelain,
            onDismissRequest = { explain = false },
            title = {
                app.shixu.core.ui.components.DetailBand(colors.inset, colors.accent) {
                    Text("精力 ${energy.score} 分 · $tier", style = MaterialTheme.typography.headlineSmall)
                    Text("${spec.label} · ${timestamp.format(java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm"))}",
                        style = MaterialTheme.typography.bodySmall)
                }
            },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("分数如何理解", style = MaterialTheme.typography.titleSmall)
                    val bands = listOf(0..34 to "优先恢复", 35..54 to "安排轻量任务",
                        55..79 to "按计划推进", 80..100 to "安排深入思考")
                    Column {
                        bands.forEach { (range, advice) ->
                            val active = energy.score.toInt() in range
                            Text("${range.first}–${range.last}   $advice" + if (active) " · 当前" else "",
                                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
                                style = if (active) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
                                color = if (active) colors.accent else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("恢复贡献 %+.1f 分".format(energy.drivers.autonomicDeltaScore), color = colors.accent, style = MaterialTheme.typography.titleSmall)
                    Text(if (baseline > 0)
                        "已有 $baseline 天基线数据。模型结合可用的静息心率、心率变异性与个人基线，估算恢复状态对本次分数的影响。正值表示加分，负值表示减分，并非与昨天的差值。"
                    else "个人基线仍在积累。当前的恢复贡献是模型估计值，不表示与昨天的差值。")
                    Text("推荐时段如何选", style = MaterialTheme.typography.titleSmall)
                    Text("结合工作时间查看连续时段。以下按开始时间排列，分数是该时段的平均预测值。")
                    energy.focusShields.sortedBy { it.startAt }.forEach { window ->
                        val minutes = java.time.Duration.between(window.startAt, window.endAt).toMinutes()
                        val reason = if (window.source == FocusShieldSource.preferred_window) "符合首选时间" else "连续高精力预测"
                        Text("${ShixuFormatters.formatTimeRange(window.startAt, window.endAt, zoneId)} · $minutes 分钟\n$reason · 平均 ${window.avgScore} 分",
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    if (energy.focusShields.isEmpty()) Text("今天没有推荐时段，可以按小时查看精力曲线。")
                }
            },
            confirmButton = { TextButton(onClick = { explain = false }) { Text("返回精力页") } },
        )
    }
}

@Composable
internal fun EnergySegmentedRuler(score: Long) {
    val glass = LocalShixuGlassTokens.current
    val semantic = LocalShixuSemanticColors.current
    val reduced = rememberReducedMotion()
    val fraction by
        animateFloatAsState(
            score.coerceIn(0, 100) / 100f,
            tween(if (reduced) 0 else 480),
            label = "Energy ruler cursor",
        )
    val measurer = rememberTextMeasurer()
    val tickStyle =
        MaterialTheme.typography.labelSmall
            .merge(TabularNumeralStyle)
            .copy(color = glass.heroOnSurfaceMuted)
    Column(Modifier.clearAndSetSemantics { contentDescription = "精力 $score 分，满分 100。35 分起偏累，55 分起平稳，80 分起峰值" }) {
        Canvas(Modifier.fillMaxWidth().height(36.dp + with(androidx.compose.ui.platform.LocalDensity.current) { tickStyle.lineHeight.toDp() } + 6.dp)) {
            val breaks = listOf(0f, .35f, .55f, .80f, 1f)
            val tints =
                listOf(semantic.depleted, semantic.strained, semantic.steady, glass.heroAccent)
            val gap = 3.dp.toPx()
            val pad = 3.dp.toPx()
            val w = size.width - 2 * pad
            for (i in 0..3) {
                val active = fraction >= breaks[i] && (fraction < breaks[i + 1] || i == 3)
                drawRoundRect(
                    tints[i].copy(alpha = if (active) 1f else 0.42f),
                    Offset(pad + w * breaks[i], 14.dp.toPx()),
                    Size((w * (breaks[i + 1] - breaks[i]) - gap).coerceAtLeast(1f), 7.dp.toPx()),
                    CornerRadius(3.dp.toPx()),
                )
            }
            val x = pad + w * fraction
            drawLine(
                glass.heroAccent.copy(alpha = .22f),
                Offset(x, 8.dp.toPx()),
                Offset(x, 28.dp.toPx()),
                10.dp.toPx(),
                androidx.compose.ui.graphics.StrokeCap.Round,
            )
            drawLine(
                Color.White,
                Offset(x, 8.dp.toPx()),
                Offset(x, 28.dp.toPx()),
                4.dp.toPx(),
                androidx.compose.ui.graphics.StrokeCap.Round,
            )
            listOf(0, 35, 55, 80, 100).forEach { tick ->
                val label = measurer.measure(tick.toString(), tickStyle)
                val tickX = pad + w * tick / 100f
                drawText(
                    label,
                    topLeft =
                        Offset(
                            (tickX - label.size.width / 2f).coerceIn(
                                0f,
                                (size.width - label.size.width).coerceAtLeast(0f),
                            ),
                            36.dp.toPx(),
                        ),
                )
            }
        }
    }
}
