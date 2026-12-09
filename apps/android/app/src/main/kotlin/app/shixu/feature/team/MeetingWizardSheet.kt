package app.shixu.feature.team

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.shixu.core.network.generated.models.CognitiveLoad
import app.shixu.core.network.generated.models.GoldenWindowRecommendation
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.WorkspaceMemberDTO
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.GlacierSheetHeader
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.ZoneId
import java.util.UUID

private val MEETING_DURATION_PRESETS = listOf(
    30 to "30分",
    45 to "45分",
    60 to "1小时",
    90 to "1.5小时",
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MeetingWizardSheet(
    state: MeetingWizardState,
    members: List<WorkspaceMemberDTO>,
    zoneId: ZoneId,
    onDismiss: () -> Unit,
    onUpdateWizard: ((MeetingWizardState) -> MeetingWizardState) -> Unit,
    onToggleRequired: (UUID) -> Unit,
    onToggleOptional: (UUID) -> Unit,
    onRecommend: () -> Unit,
    onConfirm: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme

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
                .padding(horizontal = 20.dp, vertical = 8.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            GlacierSheetHeader(
                title = "发起排会",
                onDismiss = onDismiss,
            )

            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedTextField(
                        value = state.title,
                        onValueChange = { txt -> onUpdateWizard { it.copy(title = txt, errorMessage = null) } },
                        label = { Text("会议主题") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    Text("会议强度与时长", style = MaterialTheme.typography.labelLarge, color = colors.onSurface)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        CognitiveLoad.entries.forEach { load ->
                            GlacierChoicePill(
                                label = ShixuFormatters.cognitiveLoadLabel(load),
                                selected = state.cognitiveLoad == load,
                                onClick = { onUpdateWizard { it.copy(cognitiveLoad = load) } },
                            )
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MEETING_DURATION_PRESETS.forEach { (mins, label) ->
                            GlacierChoicePill(
                                label = label,
                                selected = state.durationMinutes == mins,
                                onClick = { onUpdateWizard { it.copy(durationMinutes = mins) } },
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("尽量避开大家的专注时段", style = MaterialTheme.typography.bodyMedium, color = colors.onSurface)
                        Switch(
                            checked = state.respectFocusShields,
                            onCheckedChange = { checked -> onUpdateWizard { it.copy(respectFocusShields = checked) } },
                        )
                    }
                }
            }

            LiquidGlassSurface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                strong = false,
                elevation = 2.dp,
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "参会成员",
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.onSurface,
                        modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp),
                    )
                    members.forEachIndexed { index, member ->
                        val isRequired = member.userId in state.requiredIds
                        val isOptional = member.userId in state.optionalIds
                        val isSelected = isRequired || isOptional
                        val rowInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidPressScale(interactionSource = rowInteraction, pressedScale = 0.985f)
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = null,
                                    role = Role.Checkbox,
                                    onClick = {
                                        if (isRequired) onToggleRequired(member.userId)
                                        else if (isOptional) onToggleOptional(member.userId)
                                        else onToggleRequired(member.userId)
                                    },
                                )
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = if (isSelected) Icons.Outlined.CheckCircleOutline else Icons.Outlined.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (isSelected) colors.primary else colors.onSurfaceVariant,
                            )
                            Text(
                                text = member.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                GlacierChoicePill(
                                    label = if (isRequired) "必选" else "可选",
                                    selected = isRequired,
                                    onClick = {
                                        if (isRequired) onToggleOptional(member.userId)
                                        else onToggleRequired(member.userId)
                                    },
                                )
                            } else {
                                Text(
                                    text = "未选",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                        if (index < members.lastIndex) {
                            HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                        }
                    }
                }
            }

            state.errorMessage?.let { err ->
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "排会提示",
                    message = err,
                )
            }

            Button(
                onClick = onRecommend,
                enabled = !state.isRecommending,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            ) {
                Text(if (state.isRecommending) "正在寻找合适时间..." else "推荐合适时间")
            }

            if (state.diagnostics.isNotEmpty()) {
                state.diagnostics.forEach { diag ->
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.WarningAmber,
                        title = "暂未找到合适时间",
                        message = "${diag.message}\n建议：${diag.suggestedAction}",
                    )
                }
            }

            if (state.recommendations.isNotEmpty()) {
                state.recommendations.forEach { rec ->
                    GoldenWindowCard(
                        recommendation = rec,
                        selected = rec.rank == state.selectedRank,
                        zoneId = zoneId,
                        onSelect = { onUpdateWizard { it.copy(selectedRank = rec.rank) } },
                    )
                }

                Button(
                    onClick = onConfirm,
                    enabled = !state.isConfirming,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                ) {
                    Text(if (state.isConfirming) "正在发送邀请..." else "确认发起会议")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GoldenWindowCard(
    recommendation: GoldenWindowRecommendation,
    selected: Boolean,
    zoneId: ZoneId,
    onSelect: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)

    LiquidGlassSurface(
        modifier = Modifier
            .fillMaxWidth()
            .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.985f)
            .clip(shape)
            .then(
                if (selected) Modifier.border(1.5.dp, colors.primary, shape) else Modifier,
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onSelect,
            ),
        shape = shape,
        strong = selected,
        prismEdge = selected,
        elevation = if (selected) 5.dp else 2.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "推荐 ${recommendation.rank} · ${ShixuFormatters.formatDateTime(recommendation.startAt, zoneId)}",
                    style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = ShixuFormatters.formatTimeRange(recommendation.startAt, recommendation.endAt, zoneId),
                    style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                    color = colors.secondary,
                )
            }

            Text(recommendation.summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)

            if (recommendation.explanationTags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    recommendation.explanationTags.forEach { tag ->
                        val (bg, fg) = when (tag.tone) {
                            TagTone.positive -> semantic.positiveContainer to semantic.positive
                            TagTone.warning -> semantic.warningContainer to semantic.warning
                            TagTone.neutral -> semantic.neutralContainer to semantic.neutral
                        }
                        Surface(color = bg, contentColor = fg, shape = CircleShape) {
                            Text(
                                text = tag.label,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
