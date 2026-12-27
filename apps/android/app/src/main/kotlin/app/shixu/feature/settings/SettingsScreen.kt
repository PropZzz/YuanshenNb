package app.shixu.feature.settings

import app.shixu.core.ui.components.SecondaryFieldShape
import app.shixu.core.ui.components.secondaryFieldColors
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CheckCircleOutline
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.core.network.generated.models.Chronotype
import app.shixu.core.network.generated.models.PrivacyLevel
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.ShixuFormatters
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantSettingsCard
import app.shixu.feature.capture.CaptureSettingsCard
import app.shixu.feature.capture.OverlayPermissionHelper

private val THEME_OPTIONS =
    listOf(ThemeMode.system to "跟随系统", ThemeMode.light to "浅色模式", ThemeMode.dark to "深色模式")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel = activityHiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val focusPreferences by viewModel.focusPreferencesState.collectAsStateWithLifecycle()
    val draft = state.draft
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val context = LocalContext.current

    var profileExpanded by rememberSaveable { mutableStateOf(false) }
    var rhythmExpanded by rememberSaveable { mutableStateOf(false) }
    var aiOverlayExpanded by rememberSaveable { mutableStateOf(false) }
    var privacyExpanded by rememberSaveable { mutableStateOf(false) }
    var syncExpanded by rememberSaveable { mutableStateOf(false) }

    var confirmLogout by rememberSaveable { mutableStateOf(false) }
    val hasLocalChanges = state.pendingScheduleSyncCount > 0 || state.conflictScheduleCount > 0
    if (confirmLogout) {
        app.shixu.core.ui.components.GlacierAlertDialog(
            onDismissRequest = { confirmLogout = false },
            title = { Text("还有日程未同步") },
            text = {
                Text("待同步 ${state.pendingScheduleSyncCount} 项，冲突 ${state.conflictScheduleCount} 项。建议先同步，再退出账号。")
            },
            confirmButton = {
                TextButton(
                    enabled = !draft.isSyncing,
                    onClick = {
                        confirmLogout = false
                        syncExpanded = true
                        viewModel.syncNow()
                    },
                ) { Text(if (draft.isSyncing) "同步中…" else "先同步") }
            },
            dismissButton = {
                TextButton(
                    enabled = !draft.isSyncing,
                    onClick = { confirmLogout = false; viewModel.logout() },
                ) { Text("仍然退出", color = colors.error) }
            },
        )
    }

    val overlayAllowed = remember(aiOverlayExpanded) { OverlayPermissionHelper.canDraw(context) }
    val overlayEnabled =
        remember(aiOverlayExpanded) { OverlayPermissionHelper.enabled(context) && overlayAllowed }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            OutlinedButton(
                onClick = {
                    context.startActivity(android.content.Intent(context, app.shixu.widget.WidgetSettingsActivity::class.java))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("桌面小组件") }
        }
        item {
            SettingsIdentityCard(
                state.user?.displayName.orEmpty(),
                state.user?.email.orEmpty(),
                state.user?.timezone ?: draft.timezone,
                draft.themeMode,
                viewModel::selectThemeMode,
                profileExpanded,
                { profileExpanded = !profileExpanded },
            ) {
                OutlinedTextField(
                    value = draft.displayName,
                    onValueChange = { txt -> viewModel.updateDraft { it.copy(displayName = txt) } },
                    label = { Text("昵称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = SecondaryFieldShape,
                    colors = secondaryFieldColors(),
                )
                OutlinedTextField(
                    value = draft.timezone,
                    onValueChange = { txt -> viewModel.updateDraft { it.copy(timezone = txt) } },
                    label = { Text("时区") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    shape = SecondaryFieldShape,
                    colors = secondaryFieldColors(),
                )
                Button(
                    onClick = viewModel::saveUserProfile,
                    enabled = !draft.isSavingProfile,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(if (draft.isSavingProfile) "保存中…" else "保存")
                }
            }
        }
        item {
            SettingsFocusPreferenceCard(
                focusPreferences.value.autoStartScheduledFocus,
                focusPreferences.value.focusLeadNoticeMinutes,
                focusPreferences.loaded,
                focusPreferences.saving,
                focusPreferences.error,
                viewModel::saveFocusPreferences,
            )
        }

        draft.feedbackMessage?.let { msg ->
            item {
                StateBanner(
                    tone = TagTone.positive,
                    icon = Icons.Outlined.CheckCircleOutline,
                    title = "已保存",
                    message = msg,
                    actionLabel = "关闭",
                    onAction = viewModel::clearMessages,
                )
            }
        }

        draft.errorMessage?.let { err ->
            item {
                StateBanner(
                    tone = TagTone.warning,
                    icon = Icons.Outlined.WarningAmber,
                    title = "提示",
                    message = err,
                    actionLabel = "关闭",
                    onAction = viewModel::clearMessages,
                )
            }
        }

        item {
            WorkbenchCard {
                Column {
                    // 2. Circadian Rhythm & Focus Window

                    val chronotypeShort =
                        ShixuFormatters.chronotypeLabel(draft.chronotype).substringBefore("（")
                    val rhythmSummary =
                        "${ShixuFormatters.formatMinuteOfDay(draft.workStartMinute)}–${
                ShixuFormatters.formatMinuteOfDay(draft.workEndMinute)
            } · $chronotypeShort"

                    AccordionGlassSection(
                        embedded = true,
                        icon = Icons.Outlined.AccessTime,
                        title = "作息节律与工作时间窗",
                        summary = rhythmSummary,
                        expanded = rhythmExpanded,
                        onToggle = { rhythmExpanded = !rhythmExpanded },
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    "工作开始：${ShixuFormatters.formatMinuteOfDay(draft.workStartMinute)}",
                                style =
                                    MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.updateDraft {
                                            it.copy(
                                                workStartMinute =
                                                    (it.workStartMinute - 30L).coerceAtLeast(0L)
                                            )
                                        }
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text("-30m")
                                }
                                OutlinedButton(
                                    onClick = {
                                        viewModel.updateDraft {
                                            it.copy(
                                                workStartMinute =
                                                    (it.workStartMinute + 30L).coerceAtMost(1410L)
                                            )
                                        }
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text("+30m")
                                }
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text =
                                    "工作结束：${ShixuFormatters.formatMinuteOfDay(draft.workEndMinute)}",
                                style =
                                    MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.updateDraft {
                                            it.copy(
                                                workEndMinute =
                                                    (it.workEndMinute - 30L).coerceAtLeast(60L)
                                            )
                                        }
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text("-30m")
                                }
                                OutlinedButton(
                                    onClick = {
                                        viewModel.updateDraft {
                                            it.copy(
                                                workEndMinute =
                                                    (it.workEndMinute + 30L).coerceAtMost(1440L)
                                            )
                                        }
                                    },
                                    shape = CircleShape,
                                ) {
                                    Text("+30m")
                                }
                            }
                        }

                        Text("作息偏好", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Chronotype.entries.forEach { ct ->
                                GlacierChoicePill(
                                    label = ShixuFormatters.chronotypeLabel(ct),
                                    selected = draft.chronotype == ct,
                                    onClick = { viewModel.updateDraft { it.copy(chronotype = ct) } },
                                )
                            }
                        }

                        Text("高强度任务后休息间隔", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(10L, 15L, 20L, 30L, 45L).forEach { buf ->
                                GlacierChoicePill(
                                    label = "${buf} 分钟",
                                    selected = draft.minRecoveryBufferMin == buf,
                                    onClick = {
                                        viewModel.updateDraft {
                                            it.copy(minRecoveryBufferMin = buf)
                                        }
                                    },
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "偏好专注时段 (${draft.preferredFocusWindows.size})",
                                style = MaterialTheme.typography.labelLarge,
                            )
                            TextButton(onClick = viewModel::addDefaultFocusWindow) {
                                Icon(
                                    Icons.Outlined.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text("添加上午时段", modifier = Modifier.padding(start = 4.dp))
                            }
                        }

                        draft.preferredFocusWindows.forEachIndexed { idx, win ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text =
                                        "${ShixuFormatters.formatMinuteOfDay(win.startMinute)} ~ ${
                                ShixuFormatters.formatMinuteOfDay(win.endMinute)
                            }",
                                    style =
                                        MaterialTheme.typography.bodyMedium.merge(
                                            TabularNumeralStyle
                                        ),
                                )
                                IconButton(onClick = { viewModel.removeFocusWindowAt(idx) }) {
                                    Icon(Icons.Outlined.DeleteOutline, contentDescription = "移除时段")
                                }
                            }
                        }

                        state.energyProfile?.let { ep ->
                            val hrvText = ep.hrvBaselineMs?.let { "%.1f ms".format(it) } ?: "暂无"
                            val rhrText = ep.rhrBaselineBpm?.let { "%.0f 次/分".format(it) } ?: "暂无"
                            Text(
                                text = "近期状态参考 · HRV $hrvText · 静息心率 $rhrText",
                                style =
                                    MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = colors.onSurfaceVariant,
                            )
                        }

                        Button(
                            onClick = viewModel::saveEnergyProfile,
                            enabled = !draft.isSavingEnergyProfile,
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (draft.isSavingEnergyProfile) "保存中..." else "保存设置")
                        }
                    }

                    // 3. Assistant & Floating Capture

                    val aiSummary = "悬浮球${if (overlayEnabled) "已开启" else "未开启"}"
                    AccordionGlassSection(
                        embedded = true,
                        icon = Icons.Outlined.AutoAwesome,
                        title = "AI 模型与快捷悬浮球",
                        summary = aiSummary,
                        expanded = aiOverlayExpanded,
                        onToggle = { aiOverlayExpanded = !aiOverlayExpanded },
                    ) {
                        CaptureSettingsCard(embedded = true)
                        HairlineDivider()
                        AssistantSettingsCard(embedded = true)
                    }

                    // 4. Team Visibility
                    if (state.workspaces.isNotEmpty()) {

                        val firstWs = state.workspaces.first()
                        val privacySummary =
                            if (state.workspaces.size == 1) {
                                "${firstWs.name} · ${ShixuFormatters.privacyLevelLabel(firstWs.myPrivacyLevel)}"
                            } else {
                                "${state.workspaces.size} 个团队"
                            }

                        AccordionGlassSection(
                            embedded = true,
                            icon = Icons.Outlined.Groups,
                            title = "团队默认脱敏共享",
                            summary = privacySummary,
                            expanded = privacyExpanded,
                            onToggle = { privacyExpanded = !privacyExpanded },
                        ) {
                            state.workspaces.forEachIndexed { index, ws ->
                                if (index > 0) HairlineDivider()
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(ws.name, style = MaterialTheme.typography.titleSmall)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        PrivacyLevel.entries.forEach { level ->
                                            GlacierChoicePill(
                                                label = ShixuFormatters.privacyLevelLabel(level),
                                                selected = ws.myPrivacyLevel == level,
                                                onClick = {
                                                    viewModel.updateWorkspacePrivacy(ws.id, level)
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 5. Sync Status

                    val statusPart = if (state.isOnline) "已联网" else "当前未联网"
                    val pendingPart =
                        if (state.pendingScheduleSyncCount > 0)
                            " · ${state.pendingScheduleSyncCount} 项待同步"
                        else ""
                    val conflictPart =
                        if (state.conflictScheduleCount > 0)
                            " · ${state.conflictScheduleCount} 项待确认"
                        else ""
                    val syncSummary =
                        "$statusPart · 已保存 ${state.cachedScheduleCount} 条日程$pendingPart$conflictPart"

                    AccordionGlassSection(
                        embedded = true,
                        icon = Icons.Outlined.Storage,
                        title = "离线缓存与同步诊断",
                        summary = syncSummary,
                        expanded = syncExpanded,
                        onToggle = { syncExpanded = !syncExpanded },
                    ) {
                        Text(
                            text = syncSummary,
                            style = MaterialTheme.typography.bodySmall.merge(TabularNumeralStyle),
                            color = colors.onSurface,
                        )
                        val secondLine =
                            buildList {
                                    if (state.pendingQueueCount > 0)
                                        add("待同步健康数据 ${state.pendingQueueCount} 条")
                                    state.syncMetadata.lastHealthSyncSummary
                                        ?.takeIf { it.isNotBlank() }
                                        ?.let { add(it) }
                                }
                                .joinToString(" · ")
                        if (secondLine.isNotEmpty()) {
                            Text(
                                text = secondLine,
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                            )
                        }
                        Button(
                            onClick = viewModel::syncNow,
                            enabled = !draft.isSyncing,
                            shape = CircleShape,
                            colors =
                                ButtonDefaults.buttonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (draft.isSyncing) "同步中…" else "立即同步")
                        }
                    }
                }
            }
        }

        // Logout pill
        item {
            OutlinedButton(
                onClick = { if (hasLocalChanges) confirmLogout = true else viewModel.logout() },
                enabled = !draft.isSyncing,
                shape = CircleShape,
                border = BorderStroke(0.85.dp, LocalShixuGlassTokens.current.hairline),
                colors =
                    ButtonDefaults.outlinedButtonColors(
                        containerColor = LocalShixuGlassTokens.current.glassFill,
                        contentColor = semantic.depleted,
                    ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    Icons.AutoMirrored.Outlined.Logout,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    "退出当前账号",
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }
        }

        item { Spacer(modifier = Modifier.height(4.dp)) }
    }
}

@Composable
private fun AccordionGlassSection(
    icon: ImageVector,
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    embedded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val arrowRotation by
        animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec =
                if (reducedMotion) tween(0) else spring(dampingRatio = 0.78f, stiffness = 400f),
            label = "Accordion arrow",
        )
    val interactionSource = remember { MutableInteractionSource() }

    val sectionContent: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .liquidPressScale(
                            interactionSource = interactionSource,
                            pressedScale = 0.985f,
                        )
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onToggle,
                        )
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier =
                        Modifier.size(32.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.secondaryContainer.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = colors.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = summary,
                        style = MaterialTheme.typography.labelMedium.merge(TabularNumeralStyle),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起$title" else "展开$title",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = arrowRotation },
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter =
                    if (reducedMotion) EnterTransition.None
                    else
                        expandVertically(
                            spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                        ) + fadeIn(tween(180)),
                exit =
                    if (reducedMotion) ExitTransition.None
                    else shrinkVertically(tween(180)) + fadeOut(tween(120)),
            ) {
                Column(
                    modifier =
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HairlineDivider()
                    content()
                }
            }
        }
    }
    if (embedded) {
        sectionContent()
        HairlineDivider(Modifier.padding(horizontal = 16.dp))
    } else
        LiquidGlassSurface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(22.dp),
            elevation = 3.dp,
        ) {
            sectionContent()
        }
}
