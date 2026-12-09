package app.shixu.feature.team

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ScheduleSend
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.AvailabilitySlotKind
import app.shixu.core.network.generated.models.EnergyTier
import app.shixu.core.network.generated.models.MeetingDecisionStatus
import app.shixu.core.network.generated.models.MeetingProposalDTO
import app.shixu.core.network.generated.models.MeetingProposalStatus
import app.shixu.core.network.generated.models.MeetingResponseStatus
import app.shixu.core.network.generated.models.MemberAvailabilityView
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.WorkspaceRole
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassOrb
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LoadingSkeletonCard
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchSegments
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import java.time.ZoneId
import java.util.UUID

private val PRIVACY_OPTIONS = listOf(
    PrivacyLevel.busy_only to "仅忙闲",
    PrivacyLevel.energy_tier to "忙闲与精力",
    PrivacyLevel.full_title to "共享标题",
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamScreen(
    viewModel: TeamViewModel = activityHiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val activeWorkspace = state.activeWorkspace
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    var workspaceMenuOpen by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    val switcherInteraction = remember { MutableInteractionSource() }
                    LiquidGlassSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidPressScale(interactionSource = switcherInteraction, pressedScale = 0.98f)
                            .clip(CircleShape)
                            .clickable(
                                interactionSource = switcherInteraction,
                                indication = null,
                                role = Role.Button,
                                onClick = { workspaceMenuOpen = true },
                            ),
                        shape = CircleShape,
                        strong = false,
                        elevation = 2.dp,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Groups,
                                contentDescription = null,
                                tint = colors.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = activeWorkspace?.let { "${it.name} (${it.memberCount})" } ?: "选择或加入工作区",
                                style = MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = Icons.Outlined.KeyboardArrowDown,
                                contentDescription = "切换工作区",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = workspaceMenuOpen,
                        onDismissRequest = { workspaceMenuOpen = false },
                    ) {
                        state.workspaces.forEach { ws ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${ws.name} · ${ws.memberCount} 人",
                                        style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                                    )
                                },
                                trailingIcon = {
                                    if (ws.id == activeWorkspace?.id) {
                                        Icon(Icons.Outlined.Check, contentDescription = "当前工作区", modifier = Modifier.size(18.dp))
                                    }
                                },
                                onClick = {
                                    workspaceMenuOpen = false
                                    viewModel.selectWorkspace(ws.id)
                                },
                            )
                        }
                        if (state.workspaces.isNotEmpty()) {
                            HairlineDivider()
                        }
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            text = { Text("创建团队工作区") },
                            onClick = {
                                workspaceMenuOpen = false
                                viewModel.openCreateDialog()
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = { Icon(Icons.Outlined.GroupAdd, contentDescription = null, modifier = Modifier.size(18.dp)) },
                            text = { Text("通过邀请码加入") },
                            onClick = {
                                workspaceMenuOpen = false
                                viewModel.openJoinDialog()
                            },
                        )
                    }
                }

                LiquidGlassOrb(
                    onClick = viewModel::refreshActiveWorkspace,
                    contentDescription = "刷新团队状态",
                    size = 40.dp,
                    contentColor = colors.onSurface,
                ) {
                    Icon(Icons.Outlined.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                }

                Button(
                    onClick = if (activeWorkspace != null) viewModel::openMeetingWizard else viewModel::openCreateDialog,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) {
                    Icon(
                        imageVector = if (activeWorkspace != null) Icons.AutoMirrored.Outlined.ScheduleSend else Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = if (activeWorkspace != null) "发起排会" else "创建",
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
        }

        state.feedbackMessage?.let { msg ->
            item {
                StateBanner(
                    tone = TagTone.positive,
                    icon = Icons.Outlined.Check,
                    title = "协同更新",
                    message = msg,
                    actionLabel = "关闭",
                    onAction = viewModel::clearFeedback,
                )
            }
        }

        state.errorMessage?.let { err ->
            item {
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "团队同步提示",
                    message = err,
                    actionLabel = "关闭",
                    onAction = viewModel::clearFeedback,
                )
            }
        }

        if (state.isLoading && activeWorkspace == null) {
            item { LoadingSkeletonCard(lines = 4) }
        } else if (activeWorkspace == null) {
            item {
                EmptyStateCard(
                    icon = Icons.Outlined.Groups,
                    title = "尚未加入团队工作区",
                    description = "创建一个新工作区获取邀请码，或从上方下拉输入队友的邀请码加入协同排会。",
                    actionLabel = "邀请码加入",
                    onAction = viewModel::openJoinDialog,
                )
            }
        } else {
            item {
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
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "邀请码 ${activeWorkspace.inviteCode}",
                                style = MaterialTheme.typography.labelLarge.merge(TabularNumeralStyle),
                                color = colors.secondary,
                            )
                            Text(
                                text = "我的可见范围",
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        WorkbenchSegments(
                            options = PRIVACY_OPTIONS,
                            selection = activeWorkspace.myPrivacyLevel,
                            onSelect = viewModel::updatePrivacyLevel,
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "成员共享状态 (${state.availability.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "按可见范围展示",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (state.availability.isNotEmpty()) {
                item {
                    LiquidGlassSurface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp),
                        strong = false,
                        elevation = 3.dp,
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            state.availability.forEachIndexed { index, member ->
                                SanitizedMemberAvailabilityRow(
                                    member = member,
                                    zoneId = state.userZoneId,
                                )
                                if (index < state.availability.lastIndex) {
                                    HairlineDivider(modifier = Modifier.padding(horizontal = 14.dp))
                                }
                            }
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "会议安排 (${state.meetings.size})",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "自动避开专注时段",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            if (state.meetings.isEmpty()) {
                item {
                    EmptyStateCard(
                        icon = Icons.AutoMirrored.Outlined.ScheduleSend,
                        title = "暂无会议安排",
                        description = "点击右上角「发起排会」，快速找到大家都合适的时间。",
                        actionLabel = "发起排会",
                        onAction = viewModel::openMeetingWizard,
                    )
                }
            } else {
                items(state.meetings, key = { it.id.toString() }) { proposal ->
                    MeetingProposalCard(
                        proposal = proposal,
                        currentUserId = state.currentUserId,
                        myRole = activeWorkspace.myRole,
                        zoneId = state.userZoneId,
                        isBusy = state.isSubmittingAction,
                        onRespond = { decision -> viewModel.respondToMeeting(proposal.id, decision) },
                        onCancel = { viewModel.cancelMeeting(proposal.id) },
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(4.dp)) }
    }

    if (state.showCreateDialog) {
        GlacierAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text("创建团队工作区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.createName,
                        onValueChange = { viewModel.updateCreateFields(name = it) },
                        label = { Text("团队名称") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = state.createDescription,
                        onValueChange = { viewModel.updateCreateFields(description = it) },
                        label = { Text("团队说明（可选）") },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.dialogError?.let {
                        Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::submitCreateWorkspace,
                    enabled = !state.isSubmittingAction,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                ) {
                    Text("创建")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDialogs) { Text("取消") }
            },
        )
    }

    if (state.showJoinDialog) {
        GlacierAlertDialog(
            onDismissRequest = viewModel::dismissDialogs,
            title = { Text("通过邀请码加入工作区") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = state.joinInviteCode,
                        onValueChange = viewModel::updateJoinCode,
                        label = { Text("邀请码") },
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    state.dialogError?.let {
                        Text(it, color = colors.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = viewModel::submitJoinWorkspace,
                    enabled = !state.isSubmittingAction,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
                ) {
                    Text("加入")
                }
            },
            dismissButton = {
                TextButton(onClick = viewModel::dismissDialogs) { Text("取消") }
            },
        )
    }

    if (state.wizard.isOpen) {
        MeetingWizardSheet(
            state = state.wizard,
            members = state.members,
            zoneId = state.userZoneId,
            onDismiss = viewModel::closeMeetingWizard,
            onUpdateWizard = viewModel::updateWizard,
            onToggleRequired = viewModel::toggleRequiredMember,
            onToggleOptional = viewModel::toggleOptionalMember,
            onRecommend = viewModel::recommendGoldenWindows,
            onConfirm = viewModel::confirmSelectedWindow,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MeetingProposalCard(
    proposal: MeetingProposalDTO,
    currentUserId: UUID?,
    myRole: WorkspaceRole,
    zoneId: ZoneId,
    isBusy: Boolean,
    onRespond: (MeetingDecisionStatus) -> Unit,
    onCancel: () -> Unit,
) {
    val semantic = LocalShixuSemanticColors.current
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val myParticipant = proposal.participants.firstOrNull { it.userId == currentUserId }
    val canCancel = proposal.status != MeetingProposalStatus.cancelled &&
        (proposal.organizerId == currentUserId || myRole == WorkspaceRole.owner || myRole == WorkspaceRole.admin)

    val (statusLabel, accentColor) = when (proposal.status) {
        MeetingProposalStatus.draft -> "草稿" to semantic.warning
        MeetingProposalStatus.confirmed -> "已确认" to semantic.positive
        MeetingProposalStatus.cancelled -> "已取消" to semantic.depleted
    }

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        strong = false,
        elevation = 3.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawRect(
                        color = accentColor,
                        size = Size(3.5.dp.toPx(), size.height),
                    )
                }
                .padding(start = 16.dp, end = 14.dp, top = 14.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = proposal.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    color = accentColor.copy(alpha = 0.14f),
                    contentColor = accentColor,
                    shape = CircleShape,
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }
            }

            if (proposal.confirmedStartAt != null && proposal.confirmedEndAt != null) {
                Text(
                    text = "${ShixuFormatters.formatDateTime(proposal.confirmedStartAt, zoneId)} · ${
                        ShixuFormatters.formatTimeRange(proposal.confirmedStartAt, proposal.confirmedEndAt, zoneId)
                    } (${proposal.durationMinutes}m)",
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                    color = colors.secondary,
                )
            }

            Text(
                text = ShixuFormatters.cognitiveLoadLabel(proposal.cognitiveLoad),
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                proposal.participants.forEach { p ->
                    val respText = when (p.responseStatus) {
                        MeetingResponseStatus.pending -> "待回执"
                        MeetingResponseStatus.accepted -> "已接受"
                        MeetingResponseStatus.declined -> "已拒绝"
                    }
                    Surface(
                        color = glass.glassFill,
                        shape = CircleShape,
                        modifier = Modifier.border(0.75.dp, glass.hairline, CircleShape),
                    ) {
                        Text(
                            text = "${p.displayName} · $respText",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            if (proposal.status != MeetingProposalStatus.cancelled && (myParticipant != null || canCancel)) {
                HairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (myParticipant != null) {
                        Button(
                            onClick = { onRespond(MeetingDecisionStatus.accepted) },
                            enabled = !isBusy && myParticipant.responseStatus != MeetingResponseStatus.accepted,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = colors.primary,
                                contentColor = colors.onPrimary,
                            ),
                        ) {
                            Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("接受", modifier = Modifier.padding(start = 4.dp))
                        }
                        OutlinedButton(
                            onClick = { onRespond(MeetingDecisionStatus.declined) },
                            enabled = !isBusy && myParticipant.responseStatus != MeetingResponseStatus.declined,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(Icons.Outlined.Close, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text("谢绝", maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (canCancel) {
                        TextButton(onClick = onCancel, enabled = !isBusy) {
                            Icon(Icons.Outlined.Cancel, contentDescription = null, tint = colors.error, modifier = Modifier.size(16.dp))
                            Text(
                                text = "取消",
                                color = colors.error,
                                modifier = Modifier.padding(start = 4.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SanitizedMemberAvailabilityRow(
    member: MemberAvailabilityView,
    zoneId: ZoneId,
) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val currentEnergy = member.energyBuckets?.firstOrNull()
    val statusText = if (currentEnergy != null) {
        ShixuFormatters.tierShortLabel(currentEnergy.tier)
    } else {
        ShixuFormatters.privacyLevelLabel(member.privacyLevel)
    }
    val (pillBg, pillFg) = when (currentEnergy?.tier) {
        EnergyTier.peak -> semantic.peakContainer to semantic.peak
        EnergyTier.steady -> semantic.steadyContainer to semantic.steady
        EnergyTier.strained -> semantic.strainedContainer to semantic.strained
        EnergyTier.depleted -> semantic.depletedContainer to semantic.depleted
        null -> colors.surfaceContainerHigh.copy(alpha = 0.72f) to colors.onSurfaceVariant
    }
    val availabilitySummary = if (member.slots.isEmpty()) {
        "近期时间较充裕"
    } else {
        val formatted = member.slots.take(2).joinToString("、") { slot ->
            val range = ShixuFormatters.formatTimeRange(slot.startAt, slot.endAt, zoneId)
            val titlePart = slot.title?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            "$range$titlePart"
        }
        val extra = if (member.slots.size > 2) " 等 ${member.slots.size} 项" else ""
        "忙碌 $formatted$extra"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = member.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Surface(
                    color = pillBg,
                    contentColor = pillFg,
                    shape = CircleShape,
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = "${ShixuFormatters.formatMinuteOfDay(member.workStartMinute)}-${
                    ShixuFormatters.formatMinuteOfDay(member.workEndMinute)
                }",
                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                color = colors.onSurfaceVariant,
            )
        }

        Text(
            text = availabilitySummary,
            style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
