package app.shixu.feature.team

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.shixu.core.network.generated.models.*
import app.shixu.core.ui.components.*
import app.shixu.core.ui.theme.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

@Composable
internal fun TeamWindowHero(state: TeamUiState, onOpenWizard: () -> Unit, onRefresh: () -> Unit, onUse: (Long) -> Unit) {
    val glass = LocalShixuGlassTokens.current
    val now by
        produceState(Instant.now()) {
            while (true) {
                delay(30_000)
                value = Instant.now()
            }
        }
    val recs = state.wizard.recommendations.sortedBy { it.rank }
    var rank by remember(recs) { mutableStateOf(recs.firstOrNull()?.rank) }
    val best = recs.firstOrNull { it.rank == rank } ?: recs.firstOrNull()
    val free = state.availability.count { memberPresentation(it, now).label == "空闲" }
    WorkbenchHero {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    if (best != null) "最佳协作窗口 · 匹配 ${best.score} 分" else "协作窗口 · 当前忙闲",
                    modifier = Modifier.weight(1f),
                    color = glass.heroAccent,
                    style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                )
                if (best != null)
                    Text(
                        "${recs.indexOf(best)+1} / ${recs.size}",
                        color = glass.heroOnSurfaceMuted,
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    )
            }
            if (best != null) {
                val local = best.startAt.atZoneSameInstant(state.userZoneId)
                Text(
                    local.format(
                        DateTimeFormatter.ofPattern(
                            "M月d日 EEEE",
                            java.util.Locale.SIMPLIFIED_CHINESE,
                        )
                    ),
                    color = glass.heroOnSurfaceMuted,
                    style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                )
                Text(
                    ShixuFormatters.formatTimeRange(best.startAt, best.endAt, state.userZoneId),
                    style =
                        TabularNumeralStyle.copy(
                            fontSize = 34.sp,
                            lineHeight = 40.sp,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-1).sp,
                        ),
                )
                Text(
                    best.summary,
                    color = glass.heroOnSurfaceMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
            } else if (state.availability.isEmpty()) {
                Text("还没有空闲时间数据", style = MaterialTheme.typography.titleLarge)
                Text(
                    "联网刷新成员状态后再测算，或先选择参会成员。",
                    color = glass.heroOnSurfaceMuted,
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Text(
                    "$free / ${state.activeWorkspace?.memberCount?.toString() ?: "—"} 人",
                    style =
                        TabularNumeralStyle.copy(
                            fontSize = 38.sp,
                            lineHeight = 44.sp,
                            fontWeight = FontWeight.Light,
                        ),
                )
                Text(
                    "成员当前空闲 · 排会会避开专注保护时段",
                    color = glass.heroOnSurfaceMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (state.availability.isNotEmpty())
                MemberIntersectionTimeline(state.availability, state.userZoneId, best, now)
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    recs
                        .filter { it.rank != best?.rank }
                        .take(2)
                        .forEach { rec ->
                            TextButton(
                                onClick = { rank = rec.rank },
                                contentPadding = PaddingValues(horizontal = 7.dp),
                                colors =
                                    ButtonDefaults.textButtonColors(
                                        contentColor = glass.heroOnSurface,
                                        containerColor = Color.White.copy(alpha = .09f),
                                    ),
                                shape = CircleShape,
                            ) {
                                Text(
                                    rec.startAt
                                        .atZoneSameInstant(state.userZoneId)
                                        .format(DateTimeFormatter.ofPattern("HH:mm")),
                                    style =
                                        MaterialTheme.typography.labelSmall.merge(
                                            TabularNumeralStyle
                                        ),
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                }
                val needsRefresh = best == null && state.availability.isEmpty()
                if (needsRefresh) {
                    androidx.compose.material3.TextButton(onClick = onOpenWizard) {
                        Text("选择参会成员", color = glass.heroOnSurface)
                    }
                }
                Button(
                    onClick = {
                        when {
                            needsRefresh -> onRefresh()
                            best == null -> onOpenWizard()
                            else -> onUse(best.rank)
                        }
                    },
                    enabled = !needsRefresh || !state.isLoading,
                    modifier = Modifier.fillMaxWidth(),
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = glass.heroAccent,
                            contentColor = glass.heroOnAccent,
                        ),
                ) {
                    Text(
                        if (needsRefresh) (if (state.isLoading) "正在刷新…" else "刷新团队状态") else if (best == null) "测算最佳窗口" else "选用此时段",
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberIntersectionTimeline(
    members: List<MemberAvailabilityView>,
    zone: ZoneId,
    recommendation: GoldenWindowRecommendation?,
    now: Instant,
) {
    val glass = LocalShixuGlassTokens.current
    val today = now.atZone(zone).toLocalDate()
    val day = recommendation?.startAt?.atZoneSameInstant(zone)?.toLocalDate() ?: today
    if (day < today || day > today.plusDays(1)) {
        Text(
            "还没有这一天的空闲数据，请在排会前刷新。",
            style = MaterialTheme.typography.labelSmall,
            color = glass.heroOnSurfaceMuted,
        )
        return
    }
    val from = day.atStartOfDay(zone).toInstant()
    val to = day.plusDays(1).atStartOfDay(zone).toInstant()
    val span = (to.epochSecond - from.epochSecond).toFloat()
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black.copy(alpha = .14f))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        members.take(4).forEach { member ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    member.displayName.take(3),
                    style = MaterialTheme.typography.labelSmall,
                    color = glass.heroOnSurfaceMuted,
                    modifier = Modifier.width(38.dp),
                    maxLines = 1,
                )
                Canvas(
                    Modifier.weight(1f).height(14.dp).semantics {
                        contentDescription = "${member.displayName}，${day}，工作时段与已授权忙闲区间"
                    }
                ) {
                    fun x(time: Instant) =
                        ((time.epochSecond - from.epochSecond) / span).coerceIn(0f, 1f) * size.width
                    drawRoundRect(
                        Color.White.copy(alpha = .12f),
                        size = Size(size.width, 4.dp.toPx()),
                        topLeft = Offset(0f, 5.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx()),
                    )
                    val memberZone = runCatching { ZoneId.of(member.timezone) }.getOrDefault(zone)
                    val localDay = from.atZone(memberZone).toLocalDate()
                    (-1L..1L).forEach { offset ->
                        val workStart =
                            localDay
                                .plusDays(offset)
                                .atStartOfDay(memberZone)
                                .plusMinutes(member.workStartMinute)
                                .toInstant()
                        val workEnd =
                            localDay
                                .plusDays(
                                    offset +
                                        if (member.workEndMinute <= member.workStartMinute) 1 else 0
                                )
                                .atStartOfDay(memberZone)
                                .plusMinutes(member.workEndMinute)
                                .toInstant()
                        if (workEnd > from && workStart < to)
                            drawRoundRect(
                                glass.heroAccent.copy(alpha = .65f),
                                Offset(x(workStart), 5.dp.toPx()),
                                Size((x(workEnd) - x(workStart)).coerceAtLeast(0f), 4.dp.toPx()),
                                CornerRadius(2.dp.toPx()),
                            )
                    }
                    member.slots.forEach { slot ->
                        if (slot.endAt.toInstant() > from && slot.startAt.toInstant() < to) {
                            drawRoundRect(
                                glass.heroGradientEnd,
                                Offset(x(slot.startAt.toInstant()), 3.dp.toPx()),
                                Size(
                                    (x(slot.endAt.toInstant()) - x(slot.startAt.toInstant()))
                                        .coerceAtLeast(0f),
                                    8.dp.toPx(),
                                ),
                                CornerRadius(2.dp.toPx()),
                            )
                        }
                    }
                    recommendation?.let { rec ->
                        val l = x(rec.startAt.toInstant())
                        val r = x(rec.endAt.toInstant())
                        drawRoundRect(
                            glass.heroAccent.copy(alpha = .20f),
                            Offset(l, 0f),
                            Size((r - l).coerceAtLeast(0f), size.height),
                            CornerRadius(3.dp.toPx()),
                        )
                        drawRoundRect(
                            glass.heroAccent,
                            Offset(l, 0f),
                            Size((r - l).coerceAtLeast(0f), size.height),
                            CornerRadius(3.dp.toPx()),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                        )
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 46.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            listOf("00:00", "12:00", "24:00").forEach {
                Text(
                    it,
                    color = glass.heroOnSurfaceMuted,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                )
            }
        }
    }
}

@Composable
internal fun SanitizedMemberCard(
    member: MemberAvailabilityView,
    now: Instant,
    modifier: Modifier = Modifier,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val value = memberPresentation(member, now)
    val tint =
        when (value.tier) {
            EnergyTier.peak -> semantic.peak
            EnergyTier.steady -> semantic.steady
            EnergyTier.strained -> semantic.strained
            EnergyTier.depleted -> semantic.depleted
            null -> colors.primary
        }
    LiquidGlassSurface(modifier = modifier, shape = RoundedCornerShape(16.dp), elevation = 2.dp) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                Modifier.size(34.dp).clip(CircleShape).background(colors.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    member.displayName.take(1),
                    color = colors.primary,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    member.displayName,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    value.label +
                        (value.tier?.let { " · ${ShixuFormatters.tierShortLabel(it)}" } ?: ""),
                    style = MaterialTheme.typography.labelSmall,
                    color = tint,
                    maxLines = 2,
                )
                value.title
                    ?.takeIf { it.isNotBlank() }
                    ?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
            }
        }
    }
}
