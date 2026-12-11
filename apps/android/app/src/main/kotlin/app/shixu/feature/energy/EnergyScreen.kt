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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import app.shixu.core.health.HealthConnectPermissions
import app.shixu.core.health.HealthConnectSdkStatus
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

    val blePermLauncher =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.RequestMultiplePermissions()
        ) { grants ->
            if (grants.values.all { it }) {
                viewModel.startBleScan()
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
                onStartBleScan = {
                    if (viewModel.hasBlePermissions()) {
                        viewModel.startBleScan()
                    } else {
                        blePermLauncher.launch(viewModel.requiredBlePermissions())
                    }
                },
                onStopBleScan = viewModel::stopBleScan,
                onConnectBle = viewModel::connectBleDevice,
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
                    drivers.sleepDurationMinutes?.let { "睡眠 ${it / 60} 小时 ${it % 60} 分" }
                        ?: "根据作息与睡眠情况评估",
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
                            drivers.recentHrvRmssdMs?.let { "心率变异性 %.1f ms".format(it) },
                            drivers.recentRestingHrBpm?.let { "静息心率 %.0f 次/分".format(it) },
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
                detail = "结合你的作息习惯与当前时段",
                value = "+${drivers.circadianScore.roundToInt()}",
                valueColor = semantic.peak,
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
    onConnectBle: (String) -> Unit,
    onDisconnectBle: () -> Unit,
    onSeedReplay: (ReplayScenario) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()
    val rotation by
        animateFloatAsState(
            targetValue = if (expanded) 180f else 0f,
            animationSpec =
                if (reducedMotion) tween(0) else spring(dampingRatio = 0.78f, stiffness = 400f),
            label = "Diagnostics chevron rotation",
        )
    val hcStatus = state.healthReport?.sdkStatus ?: HealthConnectSdkStatus.UNAVAILABLE
    val hcLabel =
        when {
            hcStatus != HealthConnectSdkStatus.AVAILABLE -> "健康数据未开启"
            !state.healthReport?.missingPermissionLabels.isNullOrEmpty() -> "健康数据待完善"
            else -> "健康数据已连接"
        }
    val bleLabel =
        when (val ble = state.bleState) {
            is BleConnectionState.Streaming -> "已连 ${ble.device.name}"
            is BleConnectionState.Connecting -> "心率设备连接中"
            is BleConnectionState.Scanning -> "正在搜索设备"
            is BleConnectionState.Disconnected -> "心率设备未连接"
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
                            .background(colors.secondaryContainer.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Watch,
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
                        onStartScan = onStartBleScan,
                        onStopScan = onStopBleScan,
                        onConnect = onConnectBle,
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
                state.syncMetadata.lastHealthSyncSummary?.takeIf { it.isNotBlank() }
                    ?: "授权后可自动读取睡眠与心率数据",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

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
private fun BleHeartRateSection(
    bleState: BleConnectionState,
    onStartScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (String) -> Unit,
    onDisconnect: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector =
                    if (bleState is BleConnectionState.Streaming) {
                        Icons.Outlined.BluetoothConnected
                    } else {
                        Icons.Outlined.Bluetooth
                    },
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(18.dp),
            )
            Text("蓝牙心率设备", style = MaterialTheme.typography.titleSmall)
        }

        when (bleState) {
            is BleConnectionState.Disconnected -> {
                Text(
                    text = bleState.message ?: "连接支持心率监测的手表或心率带",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(
                    onClick = onStartScan,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("搜索设备")
                }
            }

            is BleConnectionState.Scanning -> {
                Text(
                    text = "正在搜索附近的心率设备...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                bleState.devices.forEach { dev ->
                    LiquidGlassSurface(
                        modifier =
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(
                                role = Role.Button
                            ) {
                                onConnect(dev.address)
                            },
                        shape = RoundedCornerShape(14.dp),
                        strong = false,
                        elevation = 1.dp,
                    ) {
                        Row(
                            modifier =
                                Modifier.fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(dev.name, style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "连接",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onStopScan,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("停止搜索")
                }
            }

            is BleConnectionState.Connecting -> {
                Text("正在连接 ${bleState.device.name}...", style = MaterialTheme.typography.bodyMedium)
                OutlinedButton(
                    onClick = onDisconnect,
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("取消连接")
                }
            }

            is BleConnectionState.Streaming -> {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = bleState.device.name,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = bleState.hrBpm?.let { "心率 $it 次/分" } ?: "正在读取心率...",
                            style = MaterialTheme.typography.bodyMedium.merge(TabularNumeralStyle),
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                    OutlinedButton(onClick = onDisconnect, shape = CircleShape) { Text("断开") }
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
