package app.shixu.feature.capture

import android.app.*
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.ui.components.LiquidGlassOrb
import app.shixu.core.ui.components.LiquidGlassSurface
import app.shixu.core.ui.theme.ShixuTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import app.shixu.feature.assistant.AssistantRepository
import app.shixu.feature.assistant.AssistantViewModel
import app.shixu.feature.assistant.AssistantSheetContent
import app.shixu.feature.assistant.PersistentActionReceiptStore

@AndroidEntryPoint
class QuickCaptureOverlayService : Service(), LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {
    @Inject lateinit var repository: QuickCaptureRepository
    @Inject lateinit var bridge: CaptureOverlayBridge
    @Inject lateinit var assistantRepository: AssistantRepository
    @Inject lateinit var actionReceipts: PersistentActionReceiptStore
    @Inject lateinit var authRepository: AuthRepository
    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    private lateinit var manager: WindowManager
    private var composeView: ComposeView? = null
    private var overlayHost: OverlayTouchHost? = null
    private var dismissTargetView: ComposeView? = null
    private var dismissCircle: OverlayDismissCircle? = null
    private var dismissTargetActive by mutableStateOf(false)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var gesture: OverlayGestureState
    private var positionAnimator: ValueAnimator? = null
    private var idleAnimator: ValueAnimator? = null
    private var appearanceAnimator: ValueAnimator? = null
    private var targetAnimator: ValueAnimator? = null
    private var idleAnchorX: Int? = null
    private var touchStartX = 0f
    private var touchStartY = 0f
    private var touchOriginX = 0
    private var touchOriginY = 0
    private var destroyed = false
    private lateinit var viewModel: QuickCaptureViewModel
    private lateinit var assistant: AssistantViewModel
    private var assistantMode by mutableStateOf(true)
    private lateinit var params: WindowManager.LayoutParams
    private var expanded by mutableStateOf(false)
    private var heldRecordingToken: String? = null
    private var bubbleX = 0
    private var bubbleY = 250
    private val density get() = resources.displayMetrics.density
    private val screenWidth get() = resources.displayMetrics.widthPixels
    private val screenHeight get() = resources.displayMetrics.heightPixels
    private val bubbleSize get() = dp(56)
    private val idleRunnable = Runnable { enterIdle() }
    private val longPressRunnable = Runnable {
        if (!destroyed && !expanded && gesture.markLongPress()) overlayHost?.performLongClick()
    }

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        manager = getSystemService(WindowManager::class.java)
        gesture = OverlayGestureState(ViewConfiguration.get(this).scaledTouchSlop.toFloat())
        viewModel = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = QuickCaptureViewModel(repository) as T
        })[QuickCaptureViewModel::class.java]
        assistant = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(modelClass: Class<T>): T = AssistantViewModel(assistantRepository, actionReceipts) as T
        })[AssistantViewModel::class.java]
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            disableFloatingBubble()
            return START_NOT_STICKY
        }
        if (!OverlayPermissionHelper.canDraw(this) || !OverlayPermissionHelper.enabled(this)) {
            stopSelf(); return START_NOT_STICKY
        }
        try {
            startNotice()
            if (composeView == null) attachOverlay()
        } catch (_: RuntimeException) { OverlayPermissionHelper.setEnabled(this, false); stopSelf() }
        return START_NOT_STICKY
    }
    private fun startNotice() {
        val channels = getSystemService(NotificationManager::class.java)
        channels.createNotificationChannel(NotificationChannel(CHANNEL, "快捷录入悬浮球", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 10, Intent(this, QuickCaptureActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 11, Intent(this, QuickCaptureOverlayService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, CHANNEL).setSmallIcon(android.R.drawable.ic_input_add)
            .setContentTitle("时序智配智能助手").setContentText("轻点悬浮球快速记日程")
            .setContentIntent(open).setOngoing(true).addAction(0, "关闭悬浮球", stop).build()
        // Never start or promote a microphone FGS from this background overlay.
        ServiceCompat.startForeground(this, 9002, notification, if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
    }
    private fun attachOverlay() {
        bubbleX = OverlayGeometry.snapX(screenWidth, screenWidth, bubbleSize, dp(8))
        bubbleY = OverlayGeometry.clampPosition(bubbleX, bubbleY, screenWidth, screenHeight, bubbleSize).y
        params = WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START; x = bubbleX; y = bubbleY
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        val view = createComposeView().apply {
            setContent {
                val state by viewModel.state.collectAsStateWithLifecycle()
                val assistantState by assistant.state.collectAsStateWithLifecycle()
                val sessionState by authRepository.sessionState.collectAsStateWithLifecycle()
                val themeMode = (sessionState as? AppSessionState.Authenticated)?.user?.themeMode ?: ThemeMode.system
                val darkTheme = when (themeMode) {
                    ThemeMode.dark -> true
                    ThemeMode.light -> false
                    ThemeMode.system -> isSystemInDarkTheme()
                }
                LaunchedEffect(assistantState.account?.key, assistantState.loading) {
                    if (assistantState.account == null && !assistantState.loading) {
                        OverlayPermissionHelper.setEnabled(this@QuickCaptureOverlayService, false)
                        stopSelf()
                    }
                }
                ShixuTheme(darkTheme = darkTheme) {
                    if (expanded) {
                        Box(Modifier.width(((screenWidth / density) - 24).dp).heightIn(max = ((screenHeight / density) - 80).dp)) {
                            if (assistantMode) AssistantSheetContent(assistantState, assistant, { launchProxy("photo") }, { launchProxy("record") },
                                onManual = { assistantMode = false; viewModel.setText(assistantState.text); viewModel.addManualDraft() }, onClose = { updateExpanded(false) }, onCalendarOpened = { updateExpanded(false) }, onQuickCapture = { assistantMode = false; viewModel.setText(assistantState.text) })
                            else Column {
                                androidx.compose.material3.TextButton(onClick = { assistantMode = true }, enabled = !state.saving && !state.parsing) { Text("返回智能助手") }
                                QuickCaptureSheetContent(state, viewModel::setText, viewModel::parse, viewModel::addManualDraft,
                                { launchProxy("photo") }, { launchProxy("record") }, viewModel::removeMedia, viewModel::updateCard, viewModel::confirmSelected,
                                { card ->
                                    try { startActivity(QuickCaptureActivity.rescueIntent(this@QuickCaptureOverlayService, card.rescueRequest(), requireNotNull(state.session?.key))); updateExpanded(false) }
                                    catch (error: Exception) { viewModel.reportError(error.message ?: "无法打开日程救援") }
                                }, { updateExpanded(false) })
                            }
                        }
                    } else {
                        LiquidGlassOrb(
                            onClick = { updateExpanded(true) },
                            contentDescription = "智能助手悬浮球",
                            size = 56.dp,
                            prismEdge = false,
                            contentColor = MaterialTheme.colorScheme.secondary,
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(26.dp))
                        }
                    }
                }
            }
        }
        composeView = view
        val host = OverlayTouchHost(this).apply {
            interceptBubble = { !expanded }
            onBubbleTouch = ::handleBubbleTouch
            addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
            setOnClickListener { updateExpanded(true) }
            setOnLongClickListener { launchProxy("record_hold"); true }
            contentDescription = "AI 调度助手，轻点对话，长按录音"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        overlayHost = host
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        manager.addView(host, params)
        scheduleIdle()
    }
    private fun updateExpanded(value: Boolean) {
        if (!::params.isInitialized || destroyed) return
        cancelBubbleMotion()
        handler.removeCallbacks(longPressRunnable)
        gesture.finish(cancelled = true)
        hideDismissTarget()
        if (value && !expanded) { bubbleX = params.x; bubbleY = params.y }
        expanded = value
        if (!value) composeView?.let { view ->
            getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(view.windowToken, 0)
        }
        params.flags = if (value) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        params.x = if (value) dp(12) else bubbleX
        params.y = if (value) dp(40) else bubbleY
        overlayHost?.apply {
            importantForAccessibility = if (value) View.IMPORTANT_FOR_ACCESSIBILITY_NO else View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = if (value) null else "AI 调度助手，轻点对话，长按录音"
        }
        updateLayout()
        animateAppearance(value)
        if (!value) scheduleIdle()
    }
    private fun snap() {
        if (destroyed || expanded) return
        cancelPositionAnimation()
        val startX = params.x
        val targetX = OverlayGeometry.snapX(startX, screenWidth, bubbleSize, dp(8))
        bubbleY = params.y
        val duration = animationDuration(280L)
        if (duration == 0L || startX == targetX) {
            params.x = targetX
            bubbleX = targetX
            updateLayout()
            scheduleIdle()
            return
        }
        val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = PathInterpolator(0.18f, 0.75f, 0.22f, 1f)
            addUpdateListener {
                params.x = (startX + (targetX - startX) * (it.animatedValue as Float)).roundToInt()
                bubbleX = params.x
                updateLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (positionAnimator !== animation) return
                    positionAnimator = null
                    scheduleIdle()
                }
            })
        }
        positionAnimator = animator
        animator.start()
    }
    private fun updateLayout() {
        overlayHost?.let { view -> runCatching { manager.updateViewLayout(view, params) }.onFailure { stopSelf() } }
    }

    private fun createComposeView() = ComposeView(this).apply {
        setViewTreeLifecycleOwner(this@QuickCaptureOverlayService)
        setViewTreeViewModelStoreOwner(this@QuickCaptureOverlayService)
        setViewTreeSavedStateRegistryOwner(this@QuickCaptureOverlayService)
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    }

    private fun handleBubbleTouch(event: MotionEvent): OverlayRelease? {
        if (destroyed || expanded) return null
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // Read the current animated position before recording the finger offset.
                cancelBubbleMotion()
                gesture.begin(event.rawX, event.rawY)
                touchStartX = event.rawX
                touchStartY = event.rawY
                touchOriginX = params.x
                touchOriginY = params.y
                handler.postDelayed(longPressRunnable, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (gesture.move(event.rawX, event.rawY)) {
                handler.removeCallbacks(longPressRunnable)
                showDismissTarget()
                val point = OverlayGeometry.clampPosition(
                    touchOriginX + (event.rawX - touchStartX).roundToInt(),
                    touchOriginY + (event.rawY - touchStartY).roundToInt(),
                    screenWidth, screenHeight, bubbleSize,
                )
                params.x = point.x
                params.y = point.y
                bubbleX = point.x
                bubbleY = point.y
                updateLayout()
                val active = isInsideDismissTarget(event.rawX, event.rawY)
                if (active && !dismissTargetActive) overlayHost?.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                dismissTargetActive = active
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                heldRecordingToken?.let { bridge.releaseHold(it, event.actionMasked == MotionEvent.ACTION_CANCEL) }
                heldRecordingToken = null
                handler.removeCallbacks(longPressRunnable)
                val release = gesture.finish(cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL)
                val dismiss = release == OverlayRelease.DRAG && isInsideDismissTarget(event.rawX, event.rawY)
                hideDismissTarget()
                when {
                    dismiss -> disableFloatingBubble()
                    release == OverlayRelease.TAP -> return OverlayRelease.TAP
                    else -> snap()
                }
            }
        }
        return null
    }

    private fun scheduleIdle() {
        handler.removeCallbacks(idleRunnable)
        if (canIdle() && positionAnimator == null) handler.postDelayed(idleRunnable, OverlayMotionPolicy.IDLE_DELAY_MILLIS)
    }

    private fun canIdle() = !destroyed && OverlayMotionPolicy.canIdle(
        attached = overlayHost?.isAttachedToWindow == true,
        expanded = expanded,
        touchActive = gesture.active,
    )

    private fun enterIdle() {
        if (!canIdle()) return
        val view = overlayHost ?: return
        val startX = params.x
        val targetX = OverlayGeometry.idleX(startX, screenWidth, bubbleSize)
        val startAlpha = view.alpha
        idleAnchorX = startX
        val duration = animationDuration(260L)
        fun apply(fraction: Float) {
            view.alpha = startAlpha + (OverlayMotionPolicy.IDLE_ALPHA - startAlpha) * fraction
            params.x = (startX + (targetX - startX) * fraction).roundToInt()
            updateLayout()
        }
        if (duration == 0L) { apply(1f); return }
        idleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = PathInterpolator(0.18f, 0.75f, 0.22f, 1f)
            addUpdateListener { apply(it.animatedValue as Float) }
            start()
        }
    }

    private fun cancelPositionAnimation() {
        val animator = positionAnimator
        positionAnimator = null
        animator?.cancel()
    }

    private fun cancelBubbleMotion() {
        handler.removeCallbacks(idleRunnable)
        cancelPositionAnimation()
        idleAnimator?.cancel()
        idleAnimator = null
        appearanceAnimator?.cancel()
        appearanceAnimator = null
        idleAnchorX?.let { params.x = it; updateLayout() }
        idleAnchorX = null
        overlayHost?.apply { alpha = 1f; scaleX = 1f; scaleY = 1f }
    }

    private fun animateAppearance(expanding: Boolean) {
        val view = overlayHost ?: return
        val duration = animationDuration(170L)
        if (duration == 0L) return
        val initialScale = if (expanding) 0.97f else 0.88f
        fun apply(fraction: Float) {
            view.alpha = 0.72f + 0.28f * fraction
            view.scaleX = initialScale + (1f - initialScale) * fraction
            view.scaleY = view.scaleX
        }
        apply(0f)
        appearanceAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            interpolator = PathInterpolator(0.18f, 0.75f, 0.22f, 1f)
            addUpdateListener { apply(it.animatedValue as Float) }
            start()
        }
    }

    private fun showDismissTarget() {
        if (dismissTargetView != null || destroyed) return
        dismissTargetActive = false
        val view = createComposeView().apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setContent {
                val sessionState by authRepository.sessionState.collectAsStateWithLifecycle()
                val themeMode = (sessionState as? AppSessionState.Authenticated)?.user?.themeMode ?: ThemeMode.system
                val darkTheme = when (themeMode) {
                    ThemeMode.dark -> true
                    ThemeMode.light -> false
                    ThemeMode.system -> isSystemInDarkTheme()
                }
                ShixuTheme(darkTheme = darkTheme) {
                    val colors = MaterialTheme.colorScheme
                    Column(Modifier.widthIn(min = 240.dp).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        LiquidGlassSurface(
                            shape = CircleShape,
                            strong = true,
                            prismEdge = dismissTargetActive,
                            elevation = 4.dp,
                            containerColor = if (dismissTargetActive) colors.errorContainer.copy(alpha = 0.92f) else null,
                            modifier = Modifier.size(64.dp).onGloballyPositioned { coordinates ->
                                val origin = coordinates.positionInRoot()
                                dismissCircle = OverlayDismissCircle(origin.x + coordinates.size.width / 2f, origin.y + coordinates.size.height / 2f, coordinates.size.width / 2f)
                            },
                        ) {
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Icon(
                                    Icons.Rounded.Close,
                                    contentDescription = null,
                                    tint = if (dismissTargetActive) colors.onErrorContainer else colors.onSurface,
                                    modifier = Modifier.size(28.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        LiquidGlassSurface(
                            shape = CircleShape,
                            strong = false,
                            elevation = 2.dp,
                        ) {
                            Text(
                                if (dismissTargetActive) "松手隐藏悬浮球" else "拖至此处隐藏悬浮球",
                                color = colors.onSurface,
                                style = MaterialTheme.typography.labelMedium,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        }
        val targetParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(32) }
        dismissTargetView = view
        runCatching { manager.addView(view, targetParams) }.onFailure { hideDismissTarget(); return }
        val duration = animationDuration(140L)
        if (duration == 0L) return
        view.alpha = 0f
        targetAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            this.duration = duration
            addUpdateListener { view.alpha = it.animatedValue as Float }
            start()
        }
    }

    private fun isInsideDismissTarget(rawX: Float, rawY: Float): Boolean {
        val view = dismissTargetView ?: return false
        val circle = dismissCircle ?: return false
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        return circle.contains(rawX - location[0], rawY - location[1])
    }

    private fun hideDismissTarget() {
        targetAnimator?.cancel()
        targetAnimator = null
        dismissTargetView?.let { view ->
            runCatching { manager.removeView(view) }
            view.disposeComposition()
        }
        dismissTargetView = null
        dismissCircle = null
        dismissTargetActive = false
    }

    private fun disableFloatingBubble() {
        OverlayPermissionHelper.setEnabled(this, false)
        Toast.makeText(this, "悬浮球已关闭，可在设置中重新开启", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    private fun animationDuration(duration: Long) = OverlayMotionPolicy.durationMillis(duration, ValueAnimator.areAnimatorsEnabled())
    private fun dp(value: Int) = (value * density).roundToInt()

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!::params.isInitialized || destroyed) return
        cancelBubbleMotion()
        handler.removeCallbacks(longPressRunnable)
        gesture.finish(cancelled = true)
        hideDismissTarget()
        val point = OverlayGeometry.clampPosition(bubbleX, bubbleY, screenWidth, screenHeight, bubbleSize)
        bubbleX = OverlayGeometry.snapX(point.x, screenWidth, bubbleSize, dp(8))
        bubbleY = point.y
        updateExpanded(expanded)
    }
    private fun launchProxy(action: String) {
        val toAssistant = assistantMode
        val key = if (toAssistant) assistant.state.value.account?.key else viewModel.state.value.session?.key
        if (key == null) return
        val conversation = if (toAssistant) assistant.state.value.conversationId else null
        val token = bridge.request(action, key) { attachment ->
            val current = if (toAssistant) assistant.state.value.account?.key else viewModel.state.value.session?.key
            if (current == key) {
                if (toAssistant && attachment.kind == "audio") assistant.acceptRecordedMedia(attachment, key, conversation)
                else if (toAssistant) assistant.addMedia(attachment) else viewModel.addMedia(attachment)
                updateExpanded(true)
            }
        }
        if (action == "record_hold") heldRecordingToken = token
        updateExpanded(false)
        startActivity(Intent(this, QuickCaptureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(QuickCaptureActivity.EXTRA_PROXY_TOKEN, token))
    }
    override fun onDestroy() {
        destroyed = true
        handler.removeCallbacksAndMessages(null)
        cancelBubbleMotion()
        hideDismissTarget()
        bridge.clear()
        overlayHost?.let { view -> runCatching { manager.removeView(view) } }
        composeView?.disposeComposition()
        composeView = null
        overlayHost = null
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        viewModelStore.clear()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    companion object {
        const val ACTION_STOP = "app.shixu.capture.STOP"
        private const val CHANNEL = "quick_capture"
    }
}

/** Touch interception keeps raw screen coordinates stable while the window follows the finger. */
private class OverlayTouchHost(context: Context) : FrameLayout(context) {
    var interceptBubble: () -> Boolean = { false }
    var onBubbleTouch: (MotionEvent) -> OverlayRelease? = { null }
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = interceptBubble()
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!interceptBubble()) return super.onTouchEvent(event)
        if (onBubbleTouch(event) == OverlayRelease.TAP) performClick()
        return true
    }
    override fun performClick(): Boolean = super.performClick()
}
