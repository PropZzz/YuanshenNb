package app.shixu.feature.team


import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import android.widget.Toast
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.MeetingDecisionStatus
import app.shixu.core.network.generated.models.MeetingProposalDTO
import app.shixu.core.network.generated.models.MeetingProposalStatus
import app.shixu.core.network.generated.models.MeetingResponseStatus
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.WorkspaceRole
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.EmptyStateCard
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.components.HairlineDivider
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
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.delay
import app.shixu.core.ui.components.GlacierDropdownMenu

private val PRIVACY_OPTIONS =
    listOf(
        PrivacyLevel.busy_only to "仅忙闲",
        PrivacyLevel.energy_tier to "忙闲与精力",
        PrivacyLevel.full_title to "共享标题",
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TeamScreen(viewModel: TeamViewModel = activityHiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val activeWorkspace = state.activeWorkspace
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    var workspaceMenuOpen by remember { mutableStateOf(false) }
    var recommendationWorkspaceId by remember { mutableStateOf<UUID?>(null) }
    val openWizard: () -> Unit = {
        if (!state.wizard.isRecommending) {
            recommendationWorkspaceId = activeWorkspace?.id
            viewModel.openMeetingWizard()
        }
    }
    val heroState =
        if (recommendationWorkspaceId == activeWorkspace?.id) state
        else state.copy(wizard = state.wizard.copy(recommendations = emptyList()))

    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val now by
        produceState(Instant.now()) {
            while (true) {
                delay(30_000)
                value = Instant.now()
            }
        }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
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
                        modifier =
                            Modifier.fillMaxWidth()
                                .liquidPressScale(
                                    interactionSource = switcherInteraction,
                                    pressedScale = 0.98f,
                                )
                                .clip(CircleShape)
                                .clickable(
                                    interactionSource = switcherInteraction,
                                    indication = null,
                                    role = Role.Button,
                                    enabled = !state.wizard.isRecommending,
                                    onClick = { workspaceMenuOpen = true },
                                ),
                        shape = CircleShape,
                        strong = false,
                        elevation = 2.dp,
                    ) {
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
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
                                text =
                                    activeWorkspace?.let { "${it.name} (${it.memberCount})" }
                                        ?: "选择或加入工作区",
                                style =
                                    MaterialTheme.typography.titleSmall.merge(TabularNumeralStyle),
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

                    GlacierDropdownMenu(
                        expanded = workspaceMenuOpen,
                        onDismissRequest = { workspaceMenuOpen = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text("刷新团队状态") },
                            leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                            onClick = {
                                workspaceMenuOpen = false
                                viewModel.refreshActiveWorkspace()
                            },
                        )
                        state.workspaces.forEach { ws ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${ws.name} · ${ws.memberCount} 人",
                                        style =
                                            MaterialTheme.typography.bodyMedium.merge(
                                                TabularNumeralStyle
                                            ),
                                    )
                                },
                                trailingIcon = {
                                    if (ws.id == activeWorkspace?.id) {
                                        Icon(
                                            Icons.Outlined.Check,
                                            contentDescription = "当前工作区",
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                                onClick = {
                                    workspaceMenuOpen = false
                                    recommendationWorkspaceId = null
                                    viewModel.selectWorkspace(ws.id)
                                },
                            )
                        }
                        if (state.workspaces.isNotEmpty()) {
                            HairlineDivider()
                        }
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = { Text("创建团队工作区") },
                            onClick = {
                                workspaceMenuOpen = false
                                viewModel.openCreateDialog()
                            },
                        )
                        DropdownMenuItem(
                            leadingIcon = {
                                Icon(
                                    Icons.Outlined.GroupAdd,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            text = { Text("通过输入邀请码") },
                            onClick = {
                                workspaceMenuOpen = false
                                viewModel.openJoinDialog()
                            },
                        )
                    }
                }

                Button(
                    onClick =
                        if (activeWorkspace != null) openWizard else viewModel::openCreateDialog,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Icon(
                        imageVector =
                            if (activeWorkspace != null) Icons.AutoMirrored.Outlined.ScheduleSend
                            else Icons.Outlined.Add,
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
                    description = "已有邀请码？输入后即可与队友排会。也可以在顶部创建工作区，再邀请队友。",
                    actionLabel = "邀请码加入",
                    onAction = viewModel::openJoinDialog,
                )
            }
        } else {
            item {
                TeamWindowHero(heroState, openWizard, { viewModel.refreshActiveWorkspace() }) { selectedRank ->
                    viewModel.updateWizard { it.copy(isOpen = true, selectedRank = selectedRank) }
                }
            }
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
                            TextButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(activeWorkspace.inviteCode))
                                    Toast.makeText(context, "邀请码已复制", Toast.LENGTH_SHORT).show()
                                },
                                contentPadding = PaddingValues(horizontal = 6.dp),
                            ) {
                                Text(
                                    "邀请码 ${activeWorkspace.inviteCode} · 复制",
                                    style =
                                        MaterialTheme.typography.labelSmall.merge(
                                            TabularNumeralStyle
                                        ),
                                    color = colors.primary,
                                )
                            }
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
                        Text(
                            "仅共享已授权的脱敏状态，原始心率与 HRV 不对团队公开",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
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
                items(
                    state.availability.chunked(2),
                    key = { row -> row.joinToString { it.userId.toString() } },
                ) { row ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        row.forEach { member ->
                            SanitizedMemberCard(member, now, Modifier.weight(1f))
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            } else
                item {
                    Text(
                        "还没有成员的空闲时间，请刷新团队状态。",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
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
                        onAction = openWizard,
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
                        onRespond = { decision ->
                            viewModel.respondToMeeting(proposal.id, decision)
                        },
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
                        modifier = Modifier.fillMaxWidth(),
                        shape = SecondaryFieldShape,
                        colors = secondaryFieldColors(),
                    )
                    OutlinedTextField(
                        value = state.createDescription,
                        onValueChange = { viewModel.updateCreateFields(description = it) },
                        label = { Text("团队说明（可选）") },
                        modifier = Modifier.fillMaxWidth(),
                        shape = SecondaryFieldShape,
                        colors = secondaryFieldColors(),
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
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Text("创建")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text("取消") } },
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
                        modifier = Modifier.fillMaxWidth(),
                        shape = SecondaryFieldShape,
                        colors = secondaryFieldColors(),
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
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Text("加入")
                }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissDialogs) { Text("取消") } },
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
    val canCancel =
        proposal.status != MeetingProposalStatus.cancelled &&
            (proposal.organizerId == currentUserId ||
                myRole == WorkspaceRole.owner ||
                myRole == WorkspaceRole.admin)

    val (statusLabel, accentColor) =
        when (proposal.status) {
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
            modifier =
                Modifier.fillMaxWidth()
                    .drawBehind {
                        drawRect(color = accentColor, size = Size(3.5.dp.toPx(), size.height))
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
                    text =
                        "${ShixuFormatters.formatDateTime(proposal.confirmedStartAt, zoneId)} · ${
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
                    val respText =
                        when (p.responseStatus) {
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

            if (
                proposal.status != MeetingProposalStatus.cancelled &&
                    (myParticipant != null || canCancel)
            ) {
                HairlineDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (myParticipant != null) {
                        Button(
                            onClick = { onRespond(MeetingDecisionStatus.accepted) },
                            enabled =
                                !isBusy &&
                                    myParticipant.responseStatus != MeetingResponseStatus.accepted,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                        ) {
                            Icon(
                                Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text("接受", modifier = Modifier.padding(start = 4.dp))
                        }
                        OutlinedButton(
                            onClick = { onRespond(MeetingDecisionStatus.declined) },
                            enabled =
                                !isBusy &&
                                    myParticipant.responseStatus != MeetingResponseStatus.declined,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Icon(
                                Icons.Outlined.Close,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Text("谢绝", maxLines = 1, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                    if (canCancel) {
                        TextButton(onClick = onCancel, enabled = !isBusy) {
                            Icon(
                                Icons.Outlined.Cancel,
                                contentDescription = null,
                                tint = colors.error,
                                modifier = Modifier.size(16.dp),
                            )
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
