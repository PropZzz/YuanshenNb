package app.shixu.feature.energy

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
    val spec = rememberFreshnessBadgeSpec(energy.dataFreshness, offline)
    val tier = ShixuFormatters.tierShortLabel(energy.tier)
    val range =
        when (energy.tier) {
            EnergyTier.peak -> "峰值区间 75–100"
            EnergyTier.steady -> "平稳区间 60–75"
            EnergyTier.strained -> "偏累区间 35–60"
            EnergyTier.depleted -> "恢复区间 0–35"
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
                        Modifier.size(44.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.08f)),
                ) {
                    Icon(Icons.Outlined.Refresh, "刷新精力", tint = glass.heroOnSurface)
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                    Text(
                        energy.score.toString(),
                        style =
                            TabularNumeralStyle.copy(
                                fontSize = 66.sp,
                                lineHeight = 72.sp,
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
                    horizontalAlignment = Alignment.End,
                    modifier = Modifier.weight(1f).padding(bottom = 8.dp),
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
            val shield = energy.focusShields.firstOrNull()
            val advice =
                shield?.let {
                    "${ShixuFormatters.formatTimeRange(it.startAt, it.endAt, zoneId)} 为专注保护时段，适合推进核心任务"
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
        }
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
    Column(Modifier.clearAndSetSemantics { contentDescription = "精力 $score 分，满分 100" }) {
        Canvas(Modifier.fillMaxWidth().height(54.dp)) {
            val breaks = listOf(0f, .35f, .60f, .75f, 1f)
            val tints =
                listOf(semantic.depleted, semantic.strained, semantic.steady, glass.heroAccent)
            val gap = 3.dp.toPx()
            val pad = 3.dp.toPx()
            val w = size.width - 2 * pad
            for (i in 0..3) {
                val active = fraction >= breaks[i] && (fraction < breaks[i + 1] || i == 3)
                drawRoundRect(
                    tints[i].copy(alpha = if (active) 1f else listOf(.30f, .32f, .36f, 1f)[i]),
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
            listOf(0, 35, 60, 75, 100).forEach { tick ->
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
