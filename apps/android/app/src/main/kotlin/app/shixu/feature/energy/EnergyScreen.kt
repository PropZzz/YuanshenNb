package app.shixu.feature.energy

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Sync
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.shixu.core.ble.SystemBluetoothState
import app.shixu.core.health.HealthConnectPermissions
import app.shixu.core.health.HealthConnectSdkStatus
import app.shixu.core.health.HealthConnectSourceNames
import app.shixu.core.network.generated.models.AssistantUIContext
import app.shixu.core.network.generated.models.DataFreshness
import app.shixu.core.network.generated.models.EnergyDrivers
import app.shixu.core.network.generated.models.EnergySourceDiagnostics
import app.shixu.core.network.generated.models.OverloadAlert
import app.shixu.core.network.generated.models.ReplayScenario
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.LoadingSkeletonCard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import app.shixu.core.ui.components.GlacierChoicePill
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchCard
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantLaunchRequest
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EnergyScreen(
    onOpenReview: () -> Unit,
    viewModel: EnergyViewModel = activityHiltViewModel(),
    onOpenAssistant: ((AssistantLaunchRequest) -> Unit)? = null,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var diagnosticsExpanded by rememberSaveable { mutableStateOf(false) }

    val healthPermLauncher =
        rememberLauncherForActivityResult(
            contract = PermissionController.createRequestPermissionResultContract()
        ) {
            viewModel.onHealthPermissionsResult()
        }

    val bluetoothPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { viewModel.refreshBluetoothDevices() }

    androidx.compose.runtime.LaunchedEffect(state.userZoneId) {
        while (true) {
            val now = java.time.ZonedDateTime.now(state.userZoneId)
            val next = now.toLocalDate().plusDays(1).atStartOfDay(state.userZoneId)
            kotlinx.coroutines.delay(java.time.Duration.between(now, next).toMillis().coerceAtLeast(1000))
            viewModel.refreshIfMissing()
        }
    }
    LifecycleResumeEffect(state.userZoneId) {
        viewModel.refreshIfMissing()
        viewModel.refreshBluetoothDevices()
        onPauseOrDispose { }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = 6.dp, bottom = LocalShixuDockBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item { EnergyHeaderStrip(state.energy, state.isOfflineSnapshot, onOpenReview) }

        state.feedbackMessage?.let { msg ->
            item {
                StateBanner(
                    tone = TagTone.positive,
                    icon = Icons.Outlined.Sync,
                    title = "同步状态",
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
                    title = "暂时无法更新",
                    message = err,
                    actionLabel = "关闭",
                    onAction = viewModel::clearFeedback,
                )
            }
        }

        if (state.energy == null || state.loadError != null || state.refreshing) {
            item { EnergyLoadStatus(state, viewModel::refreshEnergy) }
        }
        item {
            val energy = state.energy
            if (energy != null) {
                EnergyScoreHero(
                    energy = energy,
                    offline = state.isOfflineSnapshot,
                    zoneId = state.userZoneId,
                    onRefresh = viewModel::refreshEnergy,
                )
            }
        }

        state.energy?.overloadAlert?.let { alert ->
            item {
                EnergyOverloadGlassBanner(
                    alert = alert,
                    onReduceLoad =
                        onOpenAssistant?.let { launch ->
                            {
                                launch(
                                    AssistantLaunchRequest(
                                        AssistantUIContext(
                                            activeRoute = "energy",
                                            focusedDay = LocalDate.now(state.userZoneId),
                                        ),
                                        "今天精力过载，请核对我的日程和精力，帮我减负重排并给出待确认方案。",
                                        true,
                                    )
                                )
                            }
                        },
                )
            }
        }

        state.energy?.let { energy ->
            if (energy.hourlyCurve.isNotEmpty()) {
                item {
                    HourlyEnergyCurveCard(
                        points = energy.hourlyCurve,
                        shields = energy.focusShields,
                        zoneId = state.userZoneId,
                    )
                }
            }

            item {
                DriversBreakdownSection(drivers = energy.drivers, diagnostics = energy.diagnostics)
            }
        }

        item {
            WearableDiagnosticsAccordion(
                state = state,
                expanded = diagnosticsExpanded,
                onToggle = { diagnosticsExpanded = !diagnosticsExpanded },
                onRequestHealthPermissions = {
                    healthPermLauncher.launch(HealthConnectPermissions.REQUIRED_PERMISSIONS)
                },
                onOpenHealthSettings = {
                    val intent =
                        runCatching {
                                HealthConnectClient.getHealthConnectManageDataIntent(context)
                            }
                            .getOrElse {
                                Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)
                            }
                    runCatching { context.startActivity(intent) }
                },
                onSyncHealthNow = viewModel::syncHealthConnectNow,
                onRequestBluetoothPermission = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        bluetoothPermissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    } else {
                        viewModel.refreshBluetoothDevices()
                    }
                },
                onSeedReplay = viewModel::seedReplayScenario,
            )
        }

        item { Spacer(modifier = Modifier.height(4.dp)) }
    }
}

@Composable
private fun EnergyOverloadGlassBanner(alert: OverloadAlert, onReduceLoad: (() -> Unit)?) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = true,
        prismEdge = false,
        elevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier.size(34.dp).clip(CircleShape).background(semantic.depletedContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Outlined.BatteryAlert,
                    contentDescription = "精力偏低提醒",
                    tint = semantic.depleted,
                    modifier = Modifier.size(18.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "当前精力偏低",
                    style = MaterialTheme.typography.labelLarge,
                    color = semantic.depleted,
                )
                Text(
                    text = alert.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }
            if (onReduceLoad != null) {
                Button(
                    onClick = onReduceLoad,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                ) {
                    Text("智能调整", style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DriversBreakdownSection(drivers: EnergyDrivers, diagnostics: EnergySourceDiagnostics) {
    val semantic = LocalShixuSemanticColors.current
    val colors = MaterialTheme.colorScheme
    val contributionTotal =
        listOf(
                drivers.sleepRecoveryScore,
                drivers.autonomicDeltaScore,
                drivers.circadianScore,
                drivers.cognitiveLoadDrainScore,
                drivers.recoveryBufferBonusScore,
            )
            .sumOf { abs(it) }
            .coerceAtLeast(1.0)
    WorkbenchCard {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    modifier = Modifier.align(Alignment.CenterVertically),
                    text = "影响因素",
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.onSurface,
                )
                if (diagnostics.baselineReadyDays > 0) {
                    Text(
                        text =
                            "近期参考 ${diagnostics.baselineReadyDays} 天" +
                                (diagnostics.hrvBaselineMs
                                    ?.let { " · HRV %.1f".format(it) }
                                    .orEmpty()) +
                                (diagnostics.rhrBaselineBpm
                                    ?.let { " · 静息心率 %.0f".format(it) }
                                    .orEmpty()),
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = colors.onSurfaceVariant,
                    )
                }
            }

            DriverHairlineRow(
                label = "睡眠恢复",
                detail =
                    listOfNotNull(
                            drivers.sleepDurationMinutes?.let { "睡眠 ${it / 60} 小时 ${it % 60} 分" },
                            drivers.sleepDebtMinutes?.takeIf { it > 15L }?.let {
                                "债 %.1fh".format(it / 60.0)
                            },
                            drivers.napDurationMinutes?.takeIf { it > 0L }?.let { "午睡 ${it}m" },
                        )
                        .joinToString(" · ")
                        .ifEmpty { "根据作息与睡眠情况评估" },
                value = "+${drivers.sleepRecoveryScore.roundToInt()}",
                valueColor = semantic.peak,
                contribution = drivers.sleepRecoveryScore,
                total = contributionTotal,
            )
            HairlineDivider()

            DriverHairlineRow(
                label = "身体恢复状态",
                detail =
                    listOfNotNull(
                            drivers.recentHrvRmssdMs?.let { "HRV %.1f ms".format(it) },
                            drivers.recentRestingHrBpm?.let { "静息 %.0f bpm".format(it) },
                            drivers.liveStressDrainScore?.takeIf { it > 0.2 }?.let {
                                "即时耗能 -%.1f".format(it)
                            },
                            drivers.moodAdjustmentScore?.takeIf { abs(it) > 0.2 }?.let {
                                "情绪 %+.1f".format(it)
                            },
                        )
                        .joinToString(" · ")
                        .ifEmpty { "等待同步心率与恢复数据" },
                value = "%+.1f".format(drivers.autonomicDeltaScore),
                valueColor =
                    if (drivers.autonomicDeltaScore >= 0.0) semantic.steady else semantic.strained,
                contribution = drivers.autonomicDeltaScore,
                total = contributionTotal,
            )
            HairlineDivider()

            DriverHairlineRow(
                label = "作息节律",
                detail =
                    diagnostics.estimatedSleepMidpointHour?.let { hour ->
                        val totalMinutes = ((hour * 60.0).roundToInt() % 1440 + 1440) % 1440
                        val hh = totalMinutes / 60
                        val mm = totalMinutes % 60
                        "结合习惯睡眠中点 %02d:%02d 与当前时段".format(hh, mm)
                    } ?: "结合你的作息习惯与当前时段",
                value = "%+.1f".format(drivers.circadianScore),
                valueColor =
                    if (drivers.circadianScore >= 0.0) semantic.peak else semantic.strained,
                contribution = drivers.circadianScore,
                total = contributionTotal,
            )
            HairlineDivider()

            DriverHairlineRow(
                label = "日程消耗",
                detail = "近期任务消耗与休息恢复",
                value =
                    "-%.1f / +%.1f"
                        .format(drivers.cognitiveLoadDrainScore, drivers.recoveryBufferBonusScore),
                valueColor = semantic.strained,
                contribution = -drivers.cognitiveLoadDrainScore + drivers.recoveryBufferBonusScore,
                total = contributionTotal,
            )
        }
    }
}

@Composable
private fun DriverHairlineRow(
    label: String,
    detail: String,
    value: String,
    valueColor: Color,
    contribution: Double,
    total: Double,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.width(84.dp)
                .height(6.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        ) {
            Box(
                Modifier.fillMaxWidth((abs(contribution) / total).toFloat().coerceIn(0f, 1f))
                    .height(6.dp)
                    .clip(CircleShape)
                    .background(valueColor)
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.merge(TabularNumeralStyle),
            fontWeight = FontWeight.SemiBold,
            color = valueColor,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WearableDiagnosticsAccordion(
    state: EnergyUiState,
    expanded: Boolean,
    onToggle: () -> Unit,
    onRequestHealthPermissions: () -> Unit,
    onOpenHealthSettings: () -> Unit,
    onSyncHealthNow: () -> Unit,
    onRequestBluetoothPermission: () -> Unit,
    onSeedReplay: (ReplayScenario) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val reducedMotion = rememberReducedMotion()
    val rotation by
        animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec =
                if (reducedMotion) tween(0) else spring(dampingRatio = 0.78f, stiffness = 400f),
            label = "Diagnostics chevron rotation",
        )
    val healthReport = state.healthReport
    val hcStatus = healthReport?.sdkStatus ?: HealthConnectSdkStatus.UNAVAILABLE
    val hcLabel =
        when {
            hcStatus != HealthConnectSdkStatus.AVAILABLE -> "健康数据未开启"
            !healthReport?.missingPermissionLabels.isNullOrEmpty() -> "健康数据待完善"
            healthReport?.readError != null -> "健康数据读取失败"
            healthReport?.readAttempted != true -> "健康服务可用 · 已授权，尚未读取"
            healthReport.recordsReadCount == 0 -> "已读取 · 暂无记录"
            healthReport.pendingQueueCount > 0 -> "读到 ${healthReport.recordsReadCount} 条 · ${healthReport.pendingQueueCount} 条待上传"
            healthReport.uploadedCount > 0 -> "最近队列上传确认 ${healthReport.uploadedCount} 条"
            else -> "已读取 ${healthReport.recordsReadCount} 条记录"
        }
    val bluetoothConnected = state.phoneBluetooth.enabled && state.phoneBluetooth.devices.isNotEmpty()
    val hasHealthData = healthReport?.readError == null && (healthReport?.recordsReadCount ?: 0) > 0
    val summaryText = hcLabel
    val headerInteraction = remember { MutableInteractionSource() }

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        strong = false,
        elevation = 3.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier =
                    Modifier.fillMaxWidth()
                        .liquidPressScale(
                            interactionSource = headerInteraction,
                            pressedScale = 0.985f,
                        )
                        .clickable(
                            interactionSource = headerInteraction,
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
                        Modifier.size(34.dp)
                            .clip(CircleShape)
                            .background(
                                if (hasHealthData || bluetoothConnected) semantic.positiveContainer
                                else colors.secondaryContainer.copy(alpha = 0.72f)
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Watch,
                        contentDescription = null,
                        tint = if (hasHealthData || bluetoothConnected) semantic.positive else colors.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "设备与健康同步",
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起设备同步" else "展开设备同步",
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = rotation },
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
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    HairlineDivider()

                    HealthConnectSection(
                        state = state,
                        onRequestPermissions = onRequestHealthPermissions,
                        onOpenHealthSettings = onOpenHealthSettings,
                        onSyncNow = onSyncHealthNow,
                    )

                    HairlineDivider()

                    PhoneBluetoothSection(
                        state = state.phoneBluetooth,
                        onRequestPermission = onRequestBluetoothPermission,
                    )

                    HairlineDivider()

                    ReplayDemoSection(
                        currentFreshness = state.energy?.dataFreshness,
                        isSeeding = state.isSeedingReplay,
                        onSeed = onSeedReplay,
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthConnectSection(
    state: EnergyUiState,
    onRequestPermissions: () -> Unit,
    onOpenHealthSettings: () -> Unit,
    onSyncNow: () -> Unit,
) {
    val report = state.healthReport
    val sdkStatus = report?.sdkStatus ?: HealthConnectSdkStatus.UNAVAILABLE
    val missing = report?.missingPermissionLabels.orEmpty()
    val allMissing = missing.size >= HealthConnectPermissions.REQUIRED_PERMISSIONS.size

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                Icons.Outlined.HealthAndSafety,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text("系统健康数据", style = MaterialTheme.typography.titleSmall)
        }

        if (sdkStatus != HealthConnectSdkStatus.AVAILABLE) {
            StateBanner(
                tone = TagTone.warning,
                icon = Icons.Outlined.WarningAmber,
                title =
                    if (sdkStatus == HealthConnectSdkStatus.UPDATE_REQUIRED) "需要更新系统健康服务"
                    else "系统健康数据暂不可用",
                message = "请在系统设置中开启健康数据，并确认来源应用已写入健康记录。",
                actionLabel = "去设置",
                onAction = onOpenHealthSettings,
            )
        } else if (missing.isNotEmpty()) {
            StateBanner(
                tone = TagTone.warning,
                icon = Icons.Outlined.WarningAmber,
                title = "部分健康权限未开启",
                message = "开启${missing.joinToString("、")}权限后，状态评估会更准确。",
                actionLabel = "去授权",
                onAction = onRequestPermissions,
            )
        }

        Text(
            text =
                report?.let { if (it.readAttempted) "最近同步：${it.summary}" else it.summary }?.takeIf { it.isNotBlank() }
                    ?: state.syncMetadata.lastHealthSyncSummary?.takeIf { it.isNotBlank() }
                    ?: "授权后可自动读取睡眠与心率数据",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (report != null) {
            Text(
                text = "SDK：${when (sdkStatus) {
                    HealthConnectSdkStatus.AVAILABLE -> "可用"
                    HealthConnectSdkStatus.UPDATE_REQUIRED -> "需更新"
                    HealthConnectSdkStatus.UNAVAILABLE -> "不可用"
                }} · 已授权 ${report.grantedPermissions.size}/${HealthConnectPermissions.REQUIRED_PERMISSIONS.size} 项 · 待上传 ${report.pendingQueueCount} 条",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (report.readAttempted) {
                Text(
                    text = if (report.readError != null) "读取失败：${report.readError}"
                    else "最近一次读取 ${report.recordsReadCount} 条样本 · 新增入队 ${report.enqueuedCount} 条 · 队列上传确认 ${report.uploadedCount} 条",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (report.recordsReadCount > 0) {
                    Text(
                        text = HealthConnectSourceNames.display(report.sourceAppNames),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (sdkStatus != HealthConnectSdkStatus.AVAILABLE) {
            OutlinedButton(
                onClick = onOpenHealthSettings,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("打开系统设置")
            }
        } else if (allMissing) {
            Button(
                onClick = onRequestPermissions,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
            ) {
                Text("授权健康数据")
            }
        } else {
            Button(
                onClick = onSyncNow,
                enabled = !state.isSyncingHealth,
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth(),
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
            ) {
                Text(if (state.isSyncingHealth) "同步中..." else "同步健康数据")
            }
        }
    }
}

@Composable
private fun PhoneBluetoothSection(
    state: SystemBluetoothState,
    onRequestPermission: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Bluetooth, contentDescription = null, tint = colors.primary, modifier = Modifier.size(18.dp))
            Text("手机蓝牙已连接设备", style = MaterialTheme.typography.titleSmall)
        }
        when {
            !state.permissionGranted -> {
                Text("允许查看附近设备后，可显示手机当前连接的蓝牙设备名称。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = onRequestPermission, shape = CircleShape) { Text("允许查看设备名称") }
            }
            !state.enabled -> Text("手机蓝牙未开启", style = MaterialTheme.typography.bodySmall)
            state.devices.isEmpty() -> Text("系统暂未报告已连接的蓝牙设备", style = MaterialTheme.typography.bodySmall)
            else -> state.devices.forEach { device ->
                Text(device.name, style = MaterialTheme.typography.titleSmall, color = colors.onSurface)
            }
        }
        Text(
            "名称来自手机系统连接状态。健康数据由来源应用写入系统健康数据后同步，蓝牙连接不代表已读取或上传。",
            style = MaterialTheme.typography.labelSmall,
            color = colors.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplayDemoSection(
    currentFreshness: DataFreshness?,
    isSeeding: Boolean,
    onSeed: (ReplayScenario) -> Unit,
) {
    var lastSelected by rememberSaveable { mutableStateOf<ReplayScenario?>(null) }
    val activeScenario = if (currentFreshness == DataFreshness.replay_demo) lastSelected else null

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "体验不同状态",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf(
                    ReplayScenario.well_rested to "精力充沛",
                    ReplayScenario.sleep_deprived to "睡眠不足",
                    ReplayScenario.high_stress to "压力偏高",
                )
                .forEach { (scenario, label) ->
                    GlacierChoicePill(
                        label = label,
                        selected = activeScenario == scenario,
                        enabled = !isSeeding,
                        onClick = {
                            lastSelected = scenario
                            onSeed(scenario)
                        },
                    )
                }
        }
    }
}

@Composable
internal fun EnergyLoadStatus(state: EnergyUiState, retry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        when {
            state.refreshing -> {
                Text("正在更新今日精力…", style = MaterialTheme.typography.bodyMedium)
                if (state.energy == null) LoadingSkeletonCard(lines = 3)
                else androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            state.loadError != null -> StateBanner(
                tone = TagTone.warning,
                icon = Icons.Outlined.WarningAmber,
                title = if (state.energy == null) "今日精力加载失败" else "今日精力更新提示",
                message = state.loadError,
                actionLabel = "重试",
                onAction = retry,
            )
            state.energy == null -> androidx.compose.material3.OutlinedButton(onClick = retry) {
                Text("加载今日精力")
            }
        }
    }
}
