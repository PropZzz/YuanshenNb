package app.shixu.app

import androidx.compose.ui.graphics.luminance
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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
import app.shixu.core.data.AppSessionState
import app.shixu.core.network.WsConnectionState
import app.shixu.core.network.generated.models.AssistantUIContext
import app.shixu.core.network.generated.models.EnergyTodayResponse
import app.shixu.core.network.generated.models.RescueOptionsRequest
import app.shixu.core.network.generated.models.RescueTriggerReason
import app.shixu.core.network.generated.models.TagTone
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.network.generated.models.UserProfile
import app.shixu.core.network.generated.models.WsEnergyOverloadAlertPayload
import app.shixu.core.notifications.ShixuNotificationHelper
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.GlacierAuraBackdrop
import app.shixu.core.ui.components.HairlineDivider
import app.shixu.core.ui.components.LiquidGlassOrb
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.components.LocalShixuDockBottomPadding
import app.shixu.core.ui.components.StateBanner
import app.shixu.core.ui.components.WorkbenchEasing
import app.shixu.core.ui.components.liquidPressScale
import app.shixu.core.ui.components.rememberReducedMotion
import app.shixu.core.ui.components.workbenchSlideIn
import app.shixu.core.ui.components.workbenchSlideOut
import app.shixu.core.ui.theme.LocalShixuGlassTokens
import app.shixu.core.ui.theme.LocalShixuSemanticColors
import app.shixu.core.ui.theme.ShixuTheme
import app.shixu.core.ui.theme.TabularNumeralStyle
import app.shixu.feature.assistant.AssistantHostNavigator
import app.shixu.feature.assistant.AssistantLaunchRequest
import app.shixu.feature.auth.AuthScreen
import app.shixu.feature.capture.QuickCaptureActivity
import app.shixu.feature.energy.EnergyScreen
import app.shixu.feature.focus.FocusScreen
import app.shixu.feature.focus.FocusViewModel
import app.shixu.feature.focus.FocusAutoStartPrompt
import app.shixu.feature.review.ReviewScreen
import app.shixu.feature.schedule.CalendarScreen
import app.shixu.feature.schedule.ScheduleViewModel
import app.shixu.feature.settings.SettingsScreen
import app.shixu.feature.team.TeamScreen
import app.shixu.feature.team.TeamViewModel
import app.shixu.core.network.ShixuJson
import dagger.hilt.android.AndroidEntryPoint
import java.time.format.DateTimeFormatter
import java.util.Locale

private data class ShixuDestination(
    val route: String,
    val label: String,
    val icon: ImageVector,
)

private val DESTINATIONS = listOf(
    ShixuDestination("focus", "专注", Icons.Outlined.Timer),
    ShixuDestination("calendar", "日程", Icons.Outlined.CalendarMonth),
    ShixuDestination("energy", "精力", Icons.Outlined.Bolt),
    ShixuDestination("team", "团队", Icons.Outlined.Groups),
)

private val TOP_DATE_FORMATTER = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.SIMPLIFIED_CHINESE)

private fun tabDirection(from: String?, to: String?): Int {
    if (from == "energy" && to == "review") return 1
    if (from == "review" && to == "energy") return -1
    if (to == "settings" || to == "review") return 1
    if (from == "settings" || from == "review") return -1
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
    val focusItemId: String? = null,
    val focusOwnerId: String? = null,
    val widgetOwner: String? = null,
    val widgetDate: java.time.LocalDate? = null,
    val widgetItem: String? = null,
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
        val widgetDate = sourceIntent.getStringExtra(app.shixu.widget.WIDGET_DATE)?.let {
            runCatching { java.time.LocalDate.parse(it) }.getOrNull()?.takeIf { day -> day.year in 1..9999 }
        }
        val calendarToken = sourceIntent.getStringExtra(app.shixu.feature.assistant.AssistantCalendarBridge.EXTRA_TOKEN)
        val route = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_NAV_ROUTE)
            ?: if (calendarToken != null || widgetDate != null) "calendar" else return
        val openRescue = sourceIntent.getBooleanExtra(ShixuNotificationHelper.EXTRA_OPEN_RESCUE, false)
        val reasonRaw = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_RESCUE_REASON)
        val reason = reasonRaw?.let { RescueTriggerReason.decode(it) }
        pendingDeepLink = DeepLinkRequest(
            route = route,
            widgetDate = widgetDate,
            widgetOwner = sourceIntent.getStringExtra(app.shixu.widget.WIDGET_OWNER),
            widgetItem = sourceIntent.getStringExtra(app.shixu.widget.WIDGET_ITEM),
            focusItemId = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_FOCUS_ITEM_ID),
            focusOwnerId = sourceIntent.getStringExtra(ShixuNotificationHelper.EXTRA_FOCUS_OWNER_ID),
            assistantCalendarToken = calendarToken,
            openRescue = openRescue,
            rescueReason = reason,
            rescuePrefill = sourceIntent.getStringExtra(QuickCaptureActivity.EXTRA_RESCUE_PREFILL)?.let { raw ->
                runCatching { ShixuJson.json.decodeFromString<RescueOptionsRequest>(raw) }.getOrNull()
            },
            sessionKey = sourceIntent.getStringExtra(QuickCaptureActivity.EXTRA_SESSION_KEY),
        )
        sourceIntent.removeExtra(app.shixu.widget.WIDGET_DATE)
        sourceIntent.removeExtra(app.shixu.widget.WIDGET_OWNER)
        sourceIntent.removeExtra(app.shixu.widget.WIDGET_ITEM)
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
                GlacierAuraBackdrop {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            CircularProgressIndicator(
                                color = MaterialTheme.colorScheme.secondary,
                                strokeWidth = 2.5.dp,
                            )
                            Text(
                                "正在打开时序...",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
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
                    currentUser = session.user,
                    todayEnergy = rootState.todayEnergy,
                    isOnline = rootState.isOnline,
                    pendingScheduleSyncCount = rootState.pendingScheduleSyncCount,
                    conflictScheduleCount = rootState.conflictScheduleCount,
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
    currentUser: UserProfile,
    todayEnergy: EnergyTodayResponse?,
    isOnline: Boolean,
    pendingScheduleSyncCount: Int,
    conflictScheduleCount: Int,
    connectionState: WsConnectionState,
    overloadBanner: WsEnergyOverloadAlertPayload?,
    pendingDeepLink: DeepLinkRequest?,
    onDeepLinkConsumed: () -> Unit,
    onDismissOverloadBanner: () -> Unit,
    scheduleViewModel: ScheduleViewModel = activityHiltViewModel(),
    assistantNavigator: AssistantHostNavigator = activityHiltViewModel(),
    teamViewModel: TeamViewModel = activityHiltViewModel(),
    focusViewModel: FocusViewModel = activityHiltViewModel(),
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: DESTINATIONS.first().route
    val calendar by scheduleViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val team by teamViewModel.uiState.collectAsStateWithLifecycle()
    val focus by focusViewModel.uiState.collectAsStateWithLifecycle()
    val focusLifecycle = LocalLifecycleOwner.current
    DisposableEffect(focusLifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_START) focusViewModel.onForegrounded() }
        focusLifecycle.lifecycle.addObserver(observer)
        onDispose { focusLifecycle.lifecycle.removeObserver(observer) }
    }
    FocusAutoStartPrompt(focus.upcomingAutoStartPrompt, focus.autoStartScheduledFocus, focus.todayItems.firstOrNull { it.id == focus.timer.selectedTaskId }?.title, focus.userZoneId, focusViewModel::startUpcomingFocus, focusViewModel::skipUpcomingAutoStart)
    val reducedMotion = rememberReducedMotion()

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
        if (dl.widgetDate != null) {
            if (dl.widgetOwner == currentUser.id.toString()) {
                scheduleViewModel.openFromWidget(dl.widgetDate, dl.widgetItem)
                navigateToTab("calendar")
            }
            onDeepLinkConsumed()
            return@LaunchedEffect
        }
        if (dl.focusItemId != null) {
            if (dl.focusOwnerId != currentUser.id.toString()) { onDeepLinkConsumed(); return@LaunchedEffect }
            runCatching { java.util.UUID.fromString(dl.focusItemId) }.getOrNull()?.let { focusViewModel.selectNotificationTask(it, currentUser.id, null) }
        }
        if (dl.assistantCalendarToken != null) {
            assistantNavigator.consumeCalendar(dl.assistantCalendarToken)?.let { day ->
                scheduleViewModel.openDay(day)
                navigateToTab("calendar")
            }
        } else if (DESTINATIONS.any { it.route == dl.route }) {
            navigateToTab(dl.route)
        } else if (dl.route == "settings" || dl.route == "review") {
            navController.navigate(dl.route) { launchSingleTop = true }
        }
        if (dl.openRescue) {
            if (dl.rescuePrefill != null && dl.sessionKey != null) {
                scheduleViewModel.openCaptureRescue(dl.rescuePrefill, dl.sessionKey)
            } else {
                scheduleViewModel.openRescueSheet(dl.rescueReason ?: RescueTriggerReason.wearable_fatigue)
            }
        }
        onDeepLinkConsumed()
    }

    val isSubRoute = currentRoute == "settings" || currentRoute == "review"
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottomPadding = if (isSubRoute) navBarBottom + 20.dp else navBarBottom + 96.dp
    val todaySubtitle = remember(calendar.today) { calendar.today.format(TOP_DATE_FORMATTER) }

    val (pageTitle, pageSubtitle) = when (currentRoute) {
        "focus" -> "专注" to todaySubtitle
        "calendar" -> "日程" to todaySubtitle
        "energy" -> "精力" to todaySubtitle
        "team" -> "团队" to (team.activeWorkspace?.name ?: "协同排会")
        "settings" -> "我的" to "账号与偏好"
        "review" -> "周期复盘" to "效率与精力回顾"
        else -> "时序" to todaySubtitle
    }

    GlacierAuraBackdrop {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                GlacierTopBar(
                    title = pageTitle,
                    subtitle = pageSubtitle,
                    isSubRoute = isSubRoute,
                    showAvatar = currentRoute != "settings",
                    userInitial = currentUser.displayName.trim().firstOrNull()?.uppercaseChar()?.toString(),
                    connectionState = connectionState,
                    isOnline = isOnline,
                    pendingSyncCount = pendingScheduleSyncCount,
                    conflictCount = conflictScheduleCount,
                    onBack = { navController.popBackStack() },
                    onOpenAssistant = {
                        openAssistant(
                            AssistantLaunchRequest(
                                AssistantUIContext(
                                    activeRoute = currentRoute,
                                    focusedDay = if (currentRoute == "calendar") calendar.selectedDay else calendar.today,
                                ),
                            ),
                        )
                    },
                    onOpenSettings = {
                        navController.navigate("settings") { launchSingleTop = true }
                    },
                )

                overloadBanner?.let { alert ->
                    Box(modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                        StateBanner(
                            tone = TagTone.warning,
                            icon = Icons.Outlined.BatteryAlert,
                            title = "当前精力偏低（${alert.currentScore} 分）",
                            message = alert.message,
                            actionLabel = "调整日程",
                            onAction = {
                                onDismissOverloadBanner()
                                navigateToTab("calendar")
                                scheduleViewModel.openRescueSheet(alert.triggerReason)
                            },
                        )
                    }
                }

                CompositionLocalProvider(LocalShixuDockBottomPadding provides dockBottomPadding) {
                    NavHost(
                        navController = navController,
                        startDestination = DESTINATIONS.first().route,
                        modifier = Modifier.weight(1f),
                        enterTransition = { if(reducedMotion) androidx.compose.animation.EnterTransition.None else workbenchSlideIn(tabDirection(initialState.destination.route, targetState.destination.route)) },
                        exitTransition = { if(reducedMotion) androidx.compose.animation.ExitTransition.None else workbenchSlideOut(tabDirection(initialState.destination.route, targetState.destination.route)) },
                        popEnterTransition = { if(reducedMotion) androidx.compose.animation.EnterTransition.None else workbenchSlideIn(tabDirection(initialState.destination.route, targetState.destination.route)) },
                        popExitTransition = { if(reducedMotion) androidx.compose.animation.ExitTransition.None else workbenchSlideOut(tabDirection(initialState.destination.route, targetState.destination.route)) },
                    ) {
                        composable("focus") {
                            FocusScreen(
                                viewModel = focusViewModel,
                                showAutoStartPrompt = false,
                                accountKey = currentUser.id.toString(),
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
                            CalendarScreen(onOpenAssistant = ::openAssistant, onFocusTask = { task ->
                                if (!focus.timer.isRunning && focus.timer.progress == 0f) focusViewModel.selectTask(task.id)
                                navigateToTab("focus")
                            })
                        }
                        composable("team") {
                            TeamScreen()
                        }
                        composable("energy") {
                            EnergyScreen(
                                onOpenReview = {
                                    navController.navigate("review") { launchSingleTop = true }
                                },
                                onOpenAssistant = ::openAssistant,
                            )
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

            AnimatedVisibility(
                visible = !isSubRoute,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically(
                    animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.78f, stiffness = 380f),
                    initialOffsetY = { it },
                ) + fadeIn(tween(if (reducedMotion) 0 else 180)),
                exit = slideOutVertically(
                    animationSpec = if (reducedMotion) tween(0) else tween(200, easing = WorkbenchEasing),
                    targetOffsetY = { it },
                ) + fadeOut(tween(if (reducedMotion) 0 else 140)),
            ) {
                FloatingSplitGlassDock(
                    currentRoute = tabForRoute(currentRoute) ?: currentRoute,
                    onNavigate = ::navigateToTab,
                    onQuickAdd = {
                        if (currentRoute == "calendar") {
                            scheduleViewModel.openCreateEditor(day = calendar.selectedDay)
                        } else {
                            scheduleViewModel.openCreateEditor(day = calendar.today)
                            navigateToTab("calendar")
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun GlacierTopBar(
    title: String,
    subtitle: String,
    isSubRoute: Boolean,
    showAvatar: Boolean,
    userInitial: String?,
    connectionState: WsConnectionState,
    isOnline: Boolean,
    pendingSyncCount: Int,
    conflictCount: Int,
    onBack: () -> Unit,
    onOpenAssistant: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (isSubRoute) {
            LiquidGlassOrb(
                onClick = onBack,
                contentDescription = "返回",
                size = 38.dp,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                    contentDescription = null,
                    modifier = Modifier.size(19.dp),
                )
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            if (subtitle.isNotBlank()) Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = title,
                    modifier = Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SyncStatusDotWithPopover(
                    state = connectionState,
                    isOnline = isOnline,
                    pendingSyncCount = pendingSyncCount,
                    conflictCount = conflictCount,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val light = MaterialTheme.colorScheme.background.luminance() > .5f
            androidx.compose.material3.IconButton(onClick = onOpenAssistant, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Outlined.ChatBubbleOutline, "智能助手", modifier = Modifier.size(24.dp),
                    tint = if (light) Color(0xFF142F2B) else MaterialTheme.colorScheme.onSurface)
            }
            if (showAvatar) {
                LiquidGlassOrb(
                    onClick = onOpenSettings,
                    contentDescription = "个人设置",
                    size = 44.dp,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary,
                ) {
                    if (userInitial != null) {
                        Text(
                            text = userInitial,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.PersonOutline,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }
    }
}

private data class SyncStatusSummary(
    val dotColor: Color,
    val title: String,
    val detail: String,
    val pillLabel: String?,
)

@Composable
private fun SyncStatusDotWithPopover(
    state: WsConnectionState,
    isOnline: Boolean,
    pendingSyncCount: Int,
    conflictCount: Int,
) {
    val semantic = LocalShixuSemanticColors.current
    val glass = LocalShixuGlassTokens.current
    var expanded by remember { mutableStateOf(false) }

    val summary = when {
        !isOnline && pendingSyncCount > 0 -> SyncStatusSummary(
            dotColor = semantic.depleted,
            title = "离线模式",
            detail = "当前未联网，有 $pendingSyncCount 项更改将在联网后自动同步。",
            pillLabel = "离线 · 待同步 $pendingSyncCount",
        )

        !isOnline -> SyncStatusSummary(
            dotColor = semantic.depleted,
            title = "离线模式",
            detail = "当前未联网，正在查看已保存的日程。",
            pillLabel = "离线",
        )

        conflictCount > 0 -> SyncStatusSummary(
            dotColor = semantic.depleted,
            title = "需要处理冲突",
            detail = "有 $conflictCount 项日程在其他设备也有修改，请在日程页确认。",
            pillLabel = "有冲突",
        )

        pendingSyncCount > 0 -> SyncStatusSummary(
            dotColor = semantic.warning,
            title = "正在同步",
            detail = "有 $pendingSyncCount 项更改正在同步中。",
            pillLabel = "待同步 $pendingSyncCount",
        )

        state == WsConnectionState.Connected -> SyncStatusSummary(
            dotColor = semantic.positive,
            title = "已同步",
            detail = "你的日程与状态已实时保持最新。",
            pillLabel = null,
        )

        else -> SyncStatusSummary(
            dotColor = semantic.warning,
            title = "正在连接",
            detail = "正在恢复同步，不影响查看与编辑。",
            pillLabel = null,
        )
    }

    Box {
        val interactionSource = remember { MutableInteractionSource() }
        val pillModifier = if (summary.pillLabel != null) {
            Modifier
                .background(glass.glassFill)
                .border(0.75.dp, glass.hairline, CircleShape)
                .padding(horizontal = 8.dp, vertical = 4.dp)
        } else {
            Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
        }
        Row(
            modifier = Modifier
                .liquidPressScale(interactionSource = interactionSource, pressedScale = 0.92f)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = { expanded = !expanded },
                )
                .semantics { contentDescription = "同步状态：${summary.title}" }
                .sizeIn(minWidth = 44.dp, minHeight = 44.dp)
                .then(pillModifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(summary.dotColor),
            )
            if (summary.pillLabel != null) {
                Text(
                    text = summary.pillLabel,
                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                    color = summary.dotColor,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }

        if (expanded) {
            Popup(
                alignment = Alignment.TopStart,
                onDismissRequest = { expanded = false },
                properties = PopupProperties(focusable = true),
            ) {
                LiquidGlassSurface(
                    modifier = Modifier
                        .padding(top = 34.dp)
                        .widthIn(min = 228.dp, max = 280.dp),
                    shape = RoundedCornerShape(20.dp),
                    strong = true,
                    prismEdge = false,
                    elevation = 12.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(9.dp)
                                    .clip(CircleShape)
                                    .background(summary.dotColor),
                            )
                            Text(
                                text = summary.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(
                            text = summary.detail,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (pendingSyncCount > 0 || conflictCount > 0) {
                            HairlineDivider()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = "待同步：$pendingSyncCount",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "冲突：$conflictCount",
                                    style = MaterialTheme.typography.labelSmall.merge(TabularNumeralStyle),
                                    color = if (conflictCount > 0) semantic.depleted else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingSplitGlassDock(
    currentRoute: String,
    onNavigate: (String) -> Unit,
    onQuickAdd: () -> Unit,
) {
    val glass = LocalShixuGlassTokens.current
    val colors = MaterialTheme.colorScheme
    val reducedMotion = rememberReducedMotion()

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiquidGlassSurface(
            modifier = Modifier.weight(1f),
            shape = CircleShape,
            strong = true,
            prismEdge = false,
            elevation = 10.dp,
            containerColor = glass.dockFill,
        ) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(60.dp)
                    .padding(4.dp)
                    .selectableGroup(),
            ) {
                val active = DESTINATIONS.indexOfFirst { it.route == currentRoute }.coerceAtLeast(0)
                val cellWidth = maxWidth / DESTINATIONS.size
                val offset by animateDpAsState(
                    targetValue = cellWidth * active,
                    animationSpec = if (reducedMotion) {
                        tween(0)
                    } else {
                        spring(dampingRatio = 0.72f, stiffness = 380f)
                    },
                    label = "Navigation lens indicator",
                )

                Box(Modifier.matchParentSize()) {
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(offset.roundToPx(), 0) }
                            .width(cellWidth)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(glass.dockIndicatorFill)
                            .border(
                                width = 0.75.dp,
                                brush = Brush.verticalGradient(
                                    colors = listOf(glass.glassBorderTop, glass.glassBorderBottom),
                                ),
                                shape = CircleShape,
                            ),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DESTINATIONS.forEachIndexed { index, item ->
                        val selected = index == active
                        val itemColor by animateColorAsState(
                            targetValue = if (selected) colors.primary else colors.onSurfaceVariant,
                            animationSpec = tween(if (reducedMotion) 0 else 170),
                            label = "Navigation label",
                        )
                        val iconScale by animateFloatAsState(
                            targetValue = if (selected) 1.08f else 1f,
                            animationSpec = if (reducedMotion) {
                                tween(0)
                            } else {
                                spring(dampingRatio = 0.75f, stiffness = 440f)
                            },
                            label = "Navigation icon",
                        )
                        val interactionSource = remember { MutableInteractionSource() }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .liquidPressScale(enabled = !selected, interactionSource = interactionSource, pressedScale = 0.94f)
                                .clip(CircleShape)
                                .selectable(
                                    selected = selected,
                                    interactionSource = interactionSource,
                                    indication = null,
                                    role = Role.Tab,
                                    onClick = { onNavigate(item.route) },
                                )
                                .padding(horizontal = 4.dp, vertical = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = item.icon,
                                contentDescription = null,
                                tint = itemColor,
                                modifier = Modifier
                                    .size(20.dp)
                                    .scale(iconScale),
                            )
                            Text(
                                text = item.label,
                                style = MaterialTheme.typography.labelSmall,
                                color = itemColor,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        LiquidGlassOrb(
            onClick = onQuickAdd,
            contentDescription = "新增今日日程",
            size = 56.dp,
            containerColor = glass.fabContainer,
            contentColor = glass.fabContent,
        ) {
            Icon(
                imageVector = Icons.Outlined.Add,
                contentDescription = null,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}
