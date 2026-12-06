package app.shixu.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.shixu.R
import app.shixu.core.data.AppSessionState
import app.shixu.core.network.WsConnectionState
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.WsEnergyOverloadAlertPayload
import app.shixu.core.notifications.ShixuNotificationHelper
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.workbenchSlideIn
import app.shixu.core.ui.components.workbenchSlideOut
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.ShixuTheme
import app.shixu.feature.auth.AuthScreen
import app.shixu.feature.energy.EnergyScreen
import app.shixu.feature.focus.FocusScreen
import app.shixu.feature.review.ReviewScreen
import app.shixu.feature.schedule.CalendarScreen
import app.shixu.feature.schedule.ScheduleViewModel
import app.shixu.feature.team.TeamScreen
import app.shixu.feature.settings.SettingsScreen
import dagger.hilt.android.AndroidEntryPoint
import app.shixu.feature.capture.QuickCaptureActivity
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.RescueOptionsRequest
import app.shixu.core.network.generated.models.AssistantUIContext
import app.shixu.feature.assistant.AssistantHostNavigator
import app.shixu.feature.assistant.AssistantLaunchRequest
import app.shixu.feature.team.TeamViewModel

private data class ShixuDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val DESTINATIONS = listOf(
    ShixuDestination("focus", "专注", Icons.Outlined.Timer),
    ShixuDestination("calendar", "智能日历", Icons.Outlined.CalendarMonth),
    ShixuDestination("energy", "精力", Icons.Outlined.Bolt),
    ShixuDestination("team", "团队", Icons.Outlined.Groups),
    ShixuDestination("settings", "我的", Icons.Outlined.PersonOutline),
)

private fun tabDirection(from: String?, to: String?): Int {
    if (from == "energy" && to == "review") return 1
    if (from == "review" && to == "energy") return -1
    val fromIndex = DESTINATIONS.indexOfFirst { it.route == tabForRoute(from) }
    val toIndex = DESTINATIONS.indexOfFirst { it.route == tabForRoute(to) }
    return if (fromIndex == toIndex) 0 else if (toIndex > fromIndex) 1 else -1
}

private fun tabForRoute(route: String?): String? = if (route == "review") "energy" else route

private data class DeepLinkRequest(
    val route: String,
    val openRescue: Boolean = false,
    val rescueReason: RescueTriggerReason? = null,
    val rescuePrefill: RescueOptionsRequest? = null,
    val sessionKey: String? = null,
    val assistantCalendarToken: String? = null,
)

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var pendingDeepLink by mutableStateOf<DeepLinkRequest?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        consumeIntent(intent)
        setContent {
            ShixuRootApp(
                pendingDeepLink = pendingDeepLink,
                onDeepLinkConsumed = { pendingDeepLink = null },
                onThemeChanged = { dark ->
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                },
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntent(intent)
    }

    private fun consumeIntent(intent: Intent?) {
        val sourceIntent = intent ?: return
        val calendarToken = sourceIntent.getStringExtra(app.shixu.feature.assistant.AssistantCalendarBridge.EXTRA_TOKEN)
        val route = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_NAV_ROUTE) ?: if (calendarToken != null) "calendar" else return
        val openRescue = sourceIntent.getBooleanExtra(ShixuNotificationHelper.EXTRA_OPEN_RESCUE, false)
        val reasonRaw = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_RESCUE_REASON)
        val reason = reasonRaw?.let { RescueTriggerReason.decode(it) }
        pendingDeepLink = DeepLinkRequest(
            route = route,
            assistantCalendarToken = calendarToken,
            openRescue = openRescue,
            rescueReason = reason,
            rescuePrefill = sourceIntent.getStringExtra(QuickCaptureActivity.EXTRA_RESCUE_PREFILL)?.let { raw ->
                runCatching { ShixuJson.json.decodeFromString<RescueOptionsRequest>(raw) }.getOrNull()
            },
            sessionKey = sourceIntent.getStringExtra(QuickCaptureActivity.EXTRA_SESSION_KEY),
        )
    }
}

@Composable
private fun ShixuRootApp(
    pendingDeepLink: DeepLinkRequest?,
    onDeepLinkConsumed: () -> Unit,
    onThemeChanged: (Boolean) -> Unit,
    sessionViewModel: AppSessionViewModel = activityHiltViewModel(),
) {
    val rootState by sessionViewModel.uiState.collectAsStateWithLifecycle()
    val connection by sessionViewModel.connectionState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                sessionViewModel.onAppForegrounded()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val themeMode = (rootState.session as? AppSessionState.Authenticated)?.user?.themeMode ?: ThemeMode.system
    val darkTheme = when (themeMode) {
        ThemeMode.dark -> true
        ThemeMode.light -> false
        ThemeMode.system -> isSystemInDarkTheme()
    }
    SideEffect { onThemeChanged(darkTheme) }

    ShixuTheme(darkTheme = darkTheme) {
        when (val session = rootState.session) {
            AppSessionState.Bootstrapping -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator()
                        Text("正在恢复安全会话与离线快照...", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            is AppSessionState.Unauthenticated -> {
                AuthScreen(
                    sessionAlertMessage = session.alertMessage,
                    onDismissSessionAlert = sessionViewModel::dismissSessionAlert,
                )
            }

            is AppSessionState.Authenticated -> {
                ShixuMainScaffold(
                    todayEnergy = rootState.todayEnergy,
                    isOfflineEnergy = rootState.isOfflineEnergy,
                    connectionState = connection,
                    overloadBanner = rootState.overloadBanner,
                    pendingDeepLink = pendingDeepLink,
                    onDeepLinkConsumed = onDeepLinkConsumed,
                    onDismissOverloadBanner = sessionViewModel::dismissOverloadBanner,
                )
            }
        }
    }
}

@Composable
private fun ShixuMainScaffold(
    todayEnergy: EnergyTodayResponse?,
    isOfflineEnergy: Boolean,
    connectionState: WsConnectionState,
    overloadBanner: WsEnergyOverloadAlertPayload?,
    pendingDeepLink: DeepLinkRequest?,
    onDeepLinkConsumed: () -> Unit,
    onDismissOverloadBanner: () -> Unit,
    scheduleViewModel: ScheduleViewModel = activityHiltViewModel(),
    assistantNavigator: AssistantHostNavigator = activityHiltViewModel(),
    teamViewModel: TeamViewModel = activityHiltViewModel(),
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: DESTINATIONS.first().route
    val calendar by scheduleViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val team by teamViewModel.uiState.collectAsStateWithLifecycle()
    fun openAssistant(request: AssistantLaunchRequest) {
        val hint = request.uiContext?.copy(activeWorkspaceId = request.uiContext.activeWorkspaceId ?: team.activeWorkspace?.id)
        assistantNavigator.open(context, request.copy(uiContext = hint))
    }

    fun navigateToTab(route: String) {
        if (backStackEntry?.destination?.route == route) return
        if (route == "energy" && currentRoute == "review") {
            navController.popBackStack("energy", inclusive = false)
            return
        }
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    LaunchedEffect(pendingDeepLink) {
        val dl = pendingDeepLink ?: return@LaunchedEffect
        if (dl.assistantCalendarToken != null) {
            assistantNavigator.consumeCalendar(dl.assistantCalendarToken)?.let { day ->
                scheduleViewModel.openDay(day)
                navigateToTab("calendar")
            }
        } else if (DESTINATIONS.any { it.route == dl.route }) {
            navigateToTab(dl.route)
        }
        if (dl.openRescue) {
            if (dl.rescuePrefill != null && dl.sessionKey != null) scheduleViewModel.openCaptureRescue(dl.rescuePrefill, dl.sessionKey)
            else scheduleViewModel.openRescueSheet(dl.rescueReason ?: RescueTriggerReason.wearable_fatigue)
        }
        onDeepLinkConsumed()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLowest) {
                Row(
                    Modifier.fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.shixu_brand),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp).clip(MaterialTheme.shapes.small),
                    )
                    Text(
                        "时序智配", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    ConnectionBadge(connectionState, offline = isOfflineEnergy)
                    IconButton(onClick = { openAssistant(AssistantLaunchRequest(AssistantUIContext(activeRoute = currentRoute, focusedDay = if (currentRoute == "calendar") calendar.selectedDay else calendar.today))) }) {
                        Icon(Icons.Outlined.SmartToy, contentDescription = "AI 调度助手")
                    }
                    if (currentRoute != "calendar") {
                        FilledIconButton(
                            onClick = {
                                scheduleViewModel.openCreateEditor(day = calendar.today)
                                navigateToTab("calendar")
                            },
                            enabled = !calendar.isOfflineReadOnly,
                            modifier = Modifier.size(48.dp),
                            shape = MaterialTheme.shapes.small,
                        ) {
                            Icon(Icons.Outlined.Add, contentDescription = "新增今日日程")
                        }
                    }
                }
            }
        },
        bottomBar = {
            WorkbenchBottomBar(tabForRoute(currentRoute) ?: currentRoute, onNavigate = ::navigateToTab)
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            overloadBanner?.let { alert ->
                Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    StateBanner(
                        tone = TagTone.warning,
                        icon = Icons.Outlined.BatteryAlert,
                        title = "实时过载保护预警（${alert.currentScore} 分）",
                        message = alert.message,
                        actionLabel = "去救援",
                        onAction = {
                            onDismissOverloadBanner()
                            navigateToTab("calendar")
                            scheduleViewModel.openRescueSheet(alert.triggerReason)
                        },
                    )
                }
            }

            NavHost(
                navController = navController,
                startDestination = DESTINATIONS.first().route,
                modifier = Modifier.weight(1f),
                enterTransition = { workbenchSlideIn(tabDirection(initialState.destination.route, targetState.destination.route)) },
                exitTransition = { workbenchSlideOut(tabDirection(initialState.destination.route, targetState.destination.route)) },
                popEnterTransition = { workbenchSlideIn(tabDirection(initialState.destination.route, targetState.destination.route)) },
                popExitTransition = { workbenchSlideOut(tabDirection(initialState.destination.route, targetState.destination.route)) },
            ) {
                composable("focus") {
                    FocusScreen(
                        onOpenEnergy = { navigateToTab("energy") },
                        onOpenCalendar = { navigateToTab("calendar") },
                        onOpenRescueFromOverload = {
                            val reason = todayEnergy?.overloadAlert?.triggerReason ?: RescueTriggerReason.wearable_fatigue
                            navigateToTab("calendar")
                            scheduleViewModel.openRescueSheet(reason)
                        },
                    )
                }
                composable("calendar") {
                    CalendarScreen(onOpenAssistant = ::openAssistant)
                }
                composable("team") {
                    TeamScreen()
                }
                composable("energy") {
                    EnergyScreen(onOpenReview = {
                        navController.navigate("review") { launchSingleTop = true }
                    }, onOpenAssistant = ::openAssistant)
                }
                composable("review") {
                    ReviewScreen(onBack = { navController.popBackStack() })
                }
                composable("settings") {
                    SettingsScreen()
                }
            }
        }
    }
}

@Composable
private fun WorkbenchBottomBar(currentRoute: String, onNavigate: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainerLowest) {
        Column {
            HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.45f))
            BoxWithConstraints(
                Modifier.fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 6.dp, vertical = 5.dp).selectableGroup(),
            ) {
                val active = DESTINATIONS.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
                val cellWidth = maxWidth / DESTINATIONS.size
                val offset by animateDpAsState(
                    cellWidth * active, spring(dampingRatio = 0.82f, stiffness = 440f), label = "Navigation indicator",
                )
                Box(Modifier.matchParentSize()) {
                    Box(
                        Modifier.offset { IntOffset(offset.roundToPx(), 0) }
                            .width(cellWidth).fillMaxHeight().padding(horizontal = 3.dp)
                            .clip(MaterialTheme.shapes.medium).background(colors.secondaryContainer),
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    DESTINATIONS.forEachIndexed { index, item ->
                        val selected = index == active
                        val color by animateColorAsState(
                            if (selected) colors.primary else colors.onSurfaceVariant, tween(170), label = "Navigation label",
                        )
                        val iconScale by animateFloatAsState(
                            if (selected) 1.10f else 1f, spring(dampingRatio = 0.75f, stiffness = 450f), label = "Navigation icon",
                        )
                        Column(
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp).clip(MaterialTheme.shapes.medium)
                                .selectable(selected, role = Role.Tab, onClick = { onNavigate(item.route) })
                                .padding(horizontal = 2.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(item.icon, contentDescription = null, tint = color, modifier = Modifier.size(20.dp).scale(iconScale))
                            Text(
                                item.label, style = MaterialTheme.typography.labelSmall, color = color,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium, textAlign = TextAlign.Center,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionBadge(state: WsConnectionState, offline: Boolean, modifier: Modifier = Modifier) {
    val semantic = LocalShixuSemanticColors.current
    val (label, color, background) = when {
        offline -> Triple("离线", semantic.depleted, semantic.depletedContainer)
        state == WsConnectionState.Connected -> Triple("实时同步", semantic.positive, semantic.positiveContainer)
        state == WsConnectionState.Connecting || state is WsConnectionState.Reconnecting ->
            Triple("同步重连中", semantic.warning, semantic.warningContainer)
        else -> Triple("实时连接断开", semantic.neutral, semantic.neutralContainer)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = background,
        contentColor = color,
        border = BorderStroke(1.dp, color.copy(alpha = 0.24f)),
    ) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Box(Modifier.size(5.dp).clip(CircleShape).background(color))
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
