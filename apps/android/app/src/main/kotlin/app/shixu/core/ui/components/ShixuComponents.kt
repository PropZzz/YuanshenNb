package app.shixu.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.Science
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.Chronotype
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.Flexibility
import app.shixu.core.network.generated.models.OverloadAlert
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.RescueStrategy
import app.shixu.core.network.generated.models.ScheduleCategory
import app.shixu.core.network.generated.models.ScheduleStatus
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class FreshnessBadgeSpec(
    val label: String,
    val shortLabel: String,
    val icon: ImageVector,
    val containerColor: Color,
    val contentColor: Color,
)

@Composable
fun rememberFreshnessBadgeSpec(
    freshness: DataFreshness?,
    isOffline: Boolean = false,
): FreshnessBadgeSpec {
    val semantic = LocalShixuSemanticColors.current
    val base =
        when (freshness) {
            DataFreshness.live_wearable,
            DataFreshness.recent_wearable ->
                FreshnessBadgeSpec(
                    label = if (freshness == DataFreshness.live_wearable) "穿戴数据实时同步" else "近期穿戴数据",
                    shortLabel = if (freshness == DataFreshness.live_wearable) "穿戴实时" else "近期穿戴",
                    icon = Icons.Outlined.Watch,
                    containerColor =
                        if (freshness == DataFreshness.live_wearable) semantic.positiveContainer
                        else semantic.steadyContainer,
                    contentColor =
                        if (freshness == DataFreshness.live_wearable) semantic.positive
                        else semantic.steady,
                )

            DataFreshness.replay_demo ->
                FreshnessBadgeSpec(
                    label = "示例数据",
                    shortLabel = "示例",
                    icon = Icons.Outlined.Science,
                    containerColor = semantic.warningContainer,
                    contentColor = semantic.warning,
                )

            DataFreshness.baseline_only,
            null ->
                FreshnessBadgeSpec(
                    label = "根据作息估算",
                    shortLabel = "作息估算",
                    icon = Icons.Outlined.Timeline,
                    containerColor = semantic.neutralContainer,
                    contentColor = semantic.neutral,
                )
        }
    return if (isOffline) {
        base.copy(label = "${base.label} · 离线", shortLabel = "${base.shortLabel} · 离线")
    } else {
        base
    }
}

@Composable
fun DataFreshnessChip(
    freshness: DataFreshness?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isOffline: Boolean = false,
    compact: Boolean = false,
) {
    val spec = rememberFreshnessBadgeSpec(freshness = freshness, isOffline = isOffline)
    val interactionSource = remember { MutableInteractionSource() }
    LiquidGlassSurface(
        modifier =
            modifier
                .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.96f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                ),
        shape = CircleShape,
        strong = false,
        elevation = 1.dp,
        containerColor = spec.containerColor.copy(alpha = 0.78f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(spec.contentColor))
            Icon(
                imageVector = spec.icon,
                contentDescription = spec.label,
                tint = spec.contentColor,
                modifier = Modifier.size(14.dp),
            )
            Text(
                text = if (compact) spec.shortLabel else spec.label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = spec.contentColor,
            )
        }
    }
}

@Composable
fun EnergyTierBadge(tier: EnergyTier, modifier: Modifier = Modifier) {
    val semantic = LocalShixuSemanticColors.current
    val (label, icon, bg, fg) =
        when (tier) {
            EnergyTier.peak ->
                Quad(
                    "状态极佳",
                    Icons.Outlined.BatteryChargingFull,
                    semantic.peakContainer,
                    semantic.peak,
                )
            EnergyTier.steady ->
                Quad(
                    "状态平稳",
                    Icons.Outlined.CheckCircleOutline,
                    semantic.steadyContainer,
                    semantic.steady,
                )
            EnergyTier.strained ->
                Quad(
                    "略感疲惫",
                    Icons.Outlined.WarningAmber,
                    semantic.strainedContainer,
                    semantic.strained,
                )
            EnergyTier.depleted ->
                Quad(
                    "需要休息",
                    Icons.Outlined.BatteryAlert,
                    semantic.depletedContainer,
                    semantic.depleted,
                )
        }
    LiquidGlassSurface(
        modifier = modifier,
        shape = CircleShape,
        strong = false,
        elevation = 1.dp,
        containerColor = bg.copy(alpha = 0.78f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(fg))
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(14.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = fg,
            )
        }
    }
}

@Composable
fun StateBanner(
    tone: TagTone,
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val (bg, fg) =
        when (tone) {
            TagTone.positive -> semantic.positiveContainer to semantic.positive
            TagTone.warning -> semantic.warningContainer to semantic.warning
            TagTone.neutral -> semantic.neutralContainer to semantic.neutral
        }
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        strong = false,
        elevation = 2.dp,
        containerColor = bg.copy(alpha = 0.78f),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(fg))
            Icon(icon, contentDescription = title, tint = fg, modifier = Modifier.size(19.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = fg,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurface,
                )
            }
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction) {
                    Text(
                        actionLabel,
                        color = fg,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
fun OverloadAlertCard(
    alert: OverloadAlert,
    onOpenRescue: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        strong = true,
        elevation = 4.dp,
        containerColor = semantic.depletedContainer.copy(alpha = 0.82f),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.size(7.dp).clip(CircleShape).background(semantic.depleted))
                Icon(
                    imageVector = Icons.Outlined.BatteryAlert,
                    contentDescription = "精力提醒",
                    tint = semantic.depleted,
                    modifier = Modifier.size(19.dp),
                )
                Text(
                    text = "精力提醒 · 建议${rescueStrategyLabel(alert.recommendedStrategy)}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = semantic.depleted,
                )
            }
            Text(
                text = alert.message,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurface,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Button(
                    onClick = onOpenRescue,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.error,
                            contentColor = colors.onError,
                        ),
                ) {
                    Text("查看调整方案", maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        strong = false,
        elevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier =
                    Modifier.size(48.dp)
                        .clip(CircleShape)
                        .background(
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f)
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = title,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (actionLabel != null && onAction != null) {
                OutlinedButton(
                    onClick = onAction,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(actionLabel, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
fun LoadingSkeletonCard(modifier: Modifier = Modifier, lines: Int = 3) {
    LiquidGlassSurface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        strong = false,
        elevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(lines) { idx ->
                val widthFraction = if (idx == lines - 1) 0.55f else 0.9f
                Box(
                    modifier =
                        Modifier.fillMaxWidth(widthFraction)
                            .height(14.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f)
                            )
                )
            }
        }
    }
}

object ShixuFormatters {
    private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)

    fun formatTimeRange(
        startAt: OffsetDateTime,
        endAt: OffsetDateTime,
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): String {
        val s = timeFormatter.format(startAt.atZoneSameInstant(zoneId))
        val e = timeFormatter.format(endAt.atZoneSameInstant(zoneId))
        return "$s - $e"
    }

    fun formatDateTime(at: OffsetDateTime, zoneId: ZoneId = ZoneId.systemDefault()): String =
        dateTimeFormatter.format(at.atZoneSameInstant(zoneId))

    fun formatMinuteOfDay(minute: Long): String {
        val clamped = minute.coerceIn(0L, 1440L)
        return "%02d:%02d".format(clamped / 60L, clamped % 60L)
    }

    fun categoryLabel(category: ScheduleCategory): String =
        when (category) {
            ScheduleCategory.deep_work -> "深度专注"
            ScheduleCategory.meeting -> "协同会议"
            ScheduleCategory.recovery -> "恢复缓冲"
            ScheduleCategory.routine -> "常规事务"
            ScheduleCategory.urgent -> "紧急任务"
        }

    fun cognitiveLoadLabel(load: CognitiveLoad): String =
        when (load) {
            CognitiveLoad.high -> "高投入"
            CognitiveLoad.medium -> "适中"
            CognitiveLoad.low -> "轻松"
        }

    fun flexibilityLabel(flexibility: Flexibility): String =
        when (flexibility) {
            Flexibility.hard_locked -> "固定时间"
            Flexibility.flexible -> "可灵活调整"
            Flexibility.focus_shield -> "专注勿打扰"
        }

    fun scheduleStatusLabel(status: ScheduleStatus): String =
        when (status) {
            ScheduleStatus.planned -> "待开始"
            ScheduleStatus.in_progress -> "进行中"
            ScheduleStatus.completed -> "已完成"
            ScheduleStatus.cancelled -> "已取消"
        }

    fun rescueStrategyLabel(strategy: RescueStrategy): String =
        when (strategy) {
            RescueStrategy.protect_deadline -> "保护截止时间"
            RescueStrategy.protect_recovery -> "优先留出休息"
            RescueStrategy.minimize_changes -> "尽量少改动"
        }

    fun privacyLevelLabel(privacy: PrivacyLevel): String =
        when (privacy) {
            PrivacyLevel.busy_only -> "仅显示忙闲"
            PrivacyLevel.energy_tier -> "显示类别"
            PrivacyLevel.full_title -> "显示详情"
        }

    fun chronotypeLabel(chronotype: Chronotype): String =
        when (chronotype) {
            Chronotype.morning_lark -> "晨型（上午精力佳）"
            Chronotype.balanced -> "均衡（全天平稳）"
            Chronotype.night_owl -> "夜型（午后晚间佳）"
        }

    fun tierShortLabel(tier: EnergyTier): String =
        when (tier) {
            EnergyTier.peak -> "极佳"
            EnergyTier.steady -> "平稳"
            EnergyTier.strained -> "疲惫"
            EnergyTier.depleted -> "需休息"
        }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private fun rescueStrategyLabel(strategy: RescueStrategy): String =
    ShixuFormatters.rescueStrategyLabel(strategy)
