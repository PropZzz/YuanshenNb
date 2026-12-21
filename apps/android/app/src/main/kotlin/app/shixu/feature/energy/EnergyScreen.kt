package app.shixu.feature.energy

import android.content.Intent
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
import androidx.compose.material.icons.outlined.BluetoothConnected
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.HealthAndSafety
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material.icons.outlined.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import app.shixu.core.ble.BleConnectionState
import app.shixu.core.ble.BleDeviceCategory
import app.shixu.core.ble.BleDeviceClassifier
import app.shixu.core.ble.BleDiscoveredDevice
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
import app.shixu.core.ui.components.EmptyStateCard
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

    var pendingBleAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    val blePermLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions()
        ) { grants ->
            val action = pendingBleAction
            pendingBleAction = null
            if (grants.isNotEmpty() && grants.values.all { it }) {
                (action ?: viewModel::startBleScan).invoke()
            } else {
                viewModel.onBlePermissionDenied()
            }
        }

    fun runWithBlePermission(action: () -> Unit) {
        if (viewModel.hasBlePermissions()) {
            action()
        } else {
            pendingBleAction = action
            blePermLauncher.launch(viewModel.requiredBlePermissions())
        }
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

        item {
            val energy = state.energy
            if (energy == null) {
                EmptyStateCard(
                    icon = Icons.Outlined.FavoriteBorder,
                    title = "暂无今日精力数据",
                    description = "请确认网络连接正常，或开启下方的健康数据同步。",
                    actionLabel = "刷新",
                    onAction = viewModel::refreshEnergy,
                )
            } else {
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
                onStartBleScan = { runWithBlePermission(viewModel::startBleScan) },
                onStopBleScan = viewModel::stopBleScan,
                onDismissBleScan = viewModel::dismissBleScanResults,
                onConnectBle = { address, fallbackName ->
                    runWithBlePermission { viewModel.connectBleDevice(address, fallbackName) }
                },
                onRecheckBleHr = { runWithBlePermission(viewModel::recheckBleHeartRateService) },
                onDisconnectBle = viewModel::disconnectBleDevice,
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
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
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
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onDismissBleScan: () -> Unit,
    onConnectBle: (String, String?) -> Unit,
    onRecheckBleHr: () -> Unit,
    onDisconnectBle: () -> Unit,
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
    val bleConnected =
        state.bleState is BleConnectionState.Streaming ||
            state.bleState is BleConnectionState.Connected
    val bleLabel =
        when (val ble = state.bleState) {
            is BleConnectionState.Streaming ->
                ble.hrBpm?.let { "已连 ${ble.device.name} · $it bpm" } ?: "已连 ${ble.device.name}"
            is BleConnectionState.Connected ->
                ble.device.batteryPercent?.let { "已连 ${ble.device.name} · $it%" }
                    ?: "已连 ${ble.device.name}"
            is BleConnectionState.Connecting -> "正在连接 ${ble.device.name}"
            is BleConnectionState.Scanning ->
                if (ble.isScanning) "正在搜索蓝牙手表" else "已发现 ${ble.devices.size} 台设备"
            is BleConnectionState.Disconnected ->
                state.syncMetadata.lastBleDeviceName?.takeIf { it.isNotBlank() }?.let {
                    "上次连接 $it · 未连接"
                } ?: "蓝牙手表未连接"
        }
    val summaryText = "$hcLabel · $bleLabel"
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
                                if (bleConnected) semantic.positiveContainer
                                else colors.secondaryContainer.copy(alpha = 0.72f)
                            ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Watch,
                        contentDescription = null,
                        tint = if (bleConnected) semantic.positive else colors.secondary,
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

                    BleHeartRateSection(
                        bleState = state.bleState,
                        lastDeviceAddress = state.syncMetadata.lastBleDeviceAddress,
                        lastDeviceName = state.syncMetadata.lastBleDeviceName,
                        onStartScan = onStartBleScan,
                        onStopScan = onStopBleScan,
                        onDismissScan = onDismissBleScan,
                        onConnect = onConnectBle,
                        onRecheckHr = onRecheckBleHr,
                        onDisconnect = onDisconnectBle,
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
                message = "可在系统设置中开启健康数据，或直接连接蓝牙心率设备。",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BleHeartRateSection(
    bleState: BleConnectionState,
    lastDeviceAddress: String?,
    lastDeviceName: String?,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onDismissScan: () -> Unit,
    onConnect: (String, String?) -> Unit,
    onRecheckHr: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    var showAllNearby by rememberSaveable { mutableStateOf(false) }

    val isConnected =
        bleState is BleConnectionState.Streaming || bleState is BleConnectionState.Connected

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector =
                    if (isConnected) {
                        Icons.Outlined.BluetoothConnected
                    } else {
                        Icons.Outlined.Bluetooth
                    },
                contentDescription = null,
                tint = if (isConnected) semantic.positive else colors.secondary,
                modifier = Modifier.size(18.dp),
            )
            Text("蓝牙手表与心率设备", style = MaterialTheme.typography.titleSmall)
        }

        when (bleState) {
            is BleConnectionState.Disconnected -> {
                Text(
                    text = bleState.message ?: "搜索附近或系统已配对的智能手表、运动手环与心率带",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )

                if (!lastDeviceAddress.isNullOrBlank() && !lastDeviceName.isNullOrBlank()) {
                    LiquidGlassSurface(
                        modifier =
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(role = Role.Button) {
                                    onConnect(lastDeviceAddress, lastDeviceName)
                                },
                        shape = RoundedCornerShape(14.dp),
                        strong = false,
                        elevation = 1.dp,
                    ) {
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier =
                                    Modifier.size(32.dp)
                                        .clip(CircleShape)
                                        .background(colors.secondaryContainer.copy(alpha = 0.72f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Watch,
                                    contentDescription = null,
                                    tint = colors.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = lastDeviceName,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "上次连接 · ${lastDeviceAddress.takeLast(5).uppercase()}",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            Text(
                                text = "一键重连",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primary,
                            )
                        }
                    }
                }

                OutlinedButton(
                    onClick = onStartScan,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("搜索手表与蓝牙设备")
                }
            }

            is BleConnectionState.Scanning -> {
                val wearableDevices =
                    remember(bleState.devices) {
                        BleDeviceClassifier.sortAndFilter(bleState.devices, showAllNearby = false)
                    }
                val displayedDevices =
                    remember(bleState.devices, showAllNearby) {
                        BleDeviceClassifier.sortAndFilter(bleState.devices, showAllNearby = showAllNearby)
                    }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (bleState.isScanning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                    }
                    Text(
                        text =
                            if (bleState.isScanning) {
                                "正在识别附近及系统已配对的蓝牙手表..."
                            } else {
                                "扫描完成，点击设备名称即可连接"
                            },
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.onSurfaceVariant,
                    )
                }

                bleState.statusHint?.let { hint ->
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.labelSmall,
                        color = semantic.warning,
                    )
                }

                if (bleState.devices.isNotEmpty()) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        GlacierChoicePill(
                            label = "手表与穿戴 (${wearableDevices.size})",
                            selected = !showAllNearby,
                            onClick = { showAllNearby = false },
                        )
                        GlacierChoicePill(
                            label = "全部附近设备 (${bleState.devices.size})",
                            selected = showAllNearby,
                            onClick = { showAllNearby = true },
                        )
                    }
                }

                if (displayedDevices.isEmpty()) {
                    if (!showAllNearby && bleState.devices.isNotEmpty()) {
                        LiquidGlassSurface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            strong = false,
                            elevation = 1.dp,
                        ) {
                            Row(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "暂未匹配到常见手表，附近有 ${bleState.devices.size} 台其他蓝牙设备",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = colors.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(onClick = { showAllNearby = true }) {
                                    Text("查看全部")
                                }
                            }
                        }
                    } else if (!bleState.isScanning) {
                        Text(
                            text = "未发现附近可连接的蓝牙手表，请唤醒手表并确认蓝牙已开启",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                } else {
                    displayedDevices.forEach { dev ->
                        BleDiscoveredDeviceRow(
                            device = dev,
                            onClick = { onConnect(dev.address, dev.name) },
                        )
                    }
                }

                if (bleState.isScanning) {
                    OutlinedButton(
                        onClick = onStopScan,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("停止搜索")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onStartScan,
                            shape = CircleShape,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("重新搜索")
                        }
                        TextButton(
                            onClick = onDismissScan,
                            shape = CircleShape,
                        ) {
                            Text("收起")
                        }
                    }
                }
            }

            is BleConnectionState.Connecting -> {
                LiquidGlassSurface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    strong = false,
                    elevation = 1.dp,
                ) {
                    Row(
                        modifier =
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = colors.primary,
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = "正在连接 ${bleState.device.name}",
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${bleState.device.category.displayLabel} · ${bleState.device.shortAddress}",
                                style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("取消连接")
                }
            }

            is BleConnectionState.Connected -> {
                BleConnectedDeviceCard(
                    device = bleState.device,
                    statusLabel = "已连接手表",
                    statusToneColor = semantic.positive,
                    statusContainerColor = semantic.positiveContainer,
                    liveMetricLine = null,
                    note = bleState.note,
                    primaryActionLabel = "重新检测心率",
                    onPrimaryAction = onRecheckHr,
                    onDisconnect = onDisconnect,
                )
            }

            is BleConnectionState.Streaming -> {
                val liveMetricLine =
                    buildList {
                            add(bleState.hrBpm?.let { "实时心率 $it 次/分" } ?: "正在读取实时心率...")
                            bleState.latestRmssdMs?.let { add("HRV %.1f ms".format(it)) }
                            if (bleState.uploadedWindowsCount > 0) {
                                add("已同步 ${bleState.uploadedWindowsCount} 组")
                            }
                        }
                        .joinToString(" · ")
                BleConnectedDeviceCard(
                    device = bleState.device,
                    statusLabel = "实时心率同步中",
                    statusToneColor = semantic.positive,
                    statusContainerColor = semantic.positiveContainer,
                    liveMetricLine = liveMetricLine,
                    note = null,
                    primaryActionLabel = null,
                    onPrimaryAction = null,
                    onDisconnect = onDisconnect,
                )
            }
        }
    }
}

@Composable
private fun BleDiscoveredDeviceRow(
    device: BleDiscoveredDevice,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val semantic = LocalShixuSemanticColors.current
    val icon =
        when (device.category) {
            BleDeviceCategory.SMARTWATCH,
            BleDeviceCategory.FITNESS_BAND -> Icons.Outlined.Watch
            BleDeviceCategory.HEART_RATE_STRAP -> Icons.Outlined.FavoriteBorder
            BleDeviceCategory.WEARABLE_OTHER,
            BleDeviceCategory.GENERIC_BLE -> Icons.Outlined.Bluetooth
        }
    val metaParts =
        buildList {
                add(device.category.displayLabel)
                device.source.badgeLabel?.let(::add)
                if (device.advertisesHeartRate) add("支持实时心率")
                device.signalLabel?.let(::add)
                add(device.shortAddress)
            }
            .joinToString(" · ")

    LiquidGlassSurface(
        modifier =
            Modifier.fillMaxWidth()
                .clip(RoundedCornerShape(14.dp))
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        strong = false,
        elevation = 1.dp,
    ) {
        Row(
            modifier =
                Modifier.fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier.size(34.dp)
                        .clip(CircleShape)
                        .background(
                            if (device.advertisesHeartRate) semantic.positiveContainer
                            else colors.secondaryContainer.copy(alpha = 0.72f)
                        ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (device.advertisesHeartRate) semantic.positive else colors.secondary,
                    modifier = Modifier.size(17.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metaParts,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = "连接",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

@Composable
private fun BleConnectedDeviceCard(
    device: BleDiscoveredDevice,
    statusLabel: String,
    statusToneColor: Color,
    statusContainerColor: Color,
    liveMetricLine: String?,
    note: String?,
    primaryActionLabel: String?,
    onPrimaryAction: (() -> Unit)?,
    onDisconnect: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val subtitle =
        buildList {
                add(device.category.displayLabel)
                device.hardwareSummary?.let(::add)
                add(device.shortAddress)
            }
            .joinToString(" · ")

    LiquidGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        strong = false,
        elevation = 2.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier =
                        Modifier.size(38.dp)
                            .clip(CircleShape)
                            .background(statusContainerColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Watch,
                        contentDescription = null,
                        tint = statusToneColor,
                        modifier = Modifier.size(20.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Box(
                            modifier =
                                Modifier.clip(CircleShape)
                                    .background(statusContainerColor)
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = statusLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = statusToneColor,
                            )
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (liveMetricLine != null) {
                Text(
                    text = liveMetricLine,
                    style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                    fontWeight = FontWeight.Medium,
                    color = statusToneColor,
                )
            }

            if (!note.isNullOrBlank()) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                )
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (primaryActionLabel != null && onPrimaryAction != null) {
                    OutlinedButton(
                        onClick = onPrimaryAction,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(primaryActionLabel, maxLines = 1, softWrap = false)
                    }
                }
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("断开连接", maxLines = 1, softWrap = false)
                }
            }
        }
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
