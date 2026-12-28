package app.shixu.feature.capture

import app.shixu.widget.ensureBootstrapped
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shixu.app.MainActivity
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.models.RescueOptionsRequest
import app.shixu.core.network.generated.models.ThemeMode
import app.shixu.core.notifications.ShixuNotificationHelper
import app.shixu.core.ui.activityHiltViewModel
import app.shixu.core.ui.components.GlacierAlertDialog
import app.shixu.core.ui.theme.ShixuTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.encodeToString
import javax.inject.Inject
import app.shixu.feature.assistant.AssistantViewModel
import app.shixu.feature.assistant.AssistantSheetContent
import app.shixu.feature.assistant.AssistantLaunchBridge

/** Process-memory only; survives rotation without putting media into saved state. */
class CaptureActivityInput : ViewModel() {
    var initialized = false
    var consumedInput = false
    var ownerKey: String? = null
    var proxy: CaptureOverlayBridge.Request? = null
    val requests = CaptureInputOwnership()
    var imageJob: Job? = null
    var pendingImage by mutableStateOf<PendingCaptureImage?>(null)
    var assistantMode by mutableStateOf(true)
}

data class PendingCaptureImage(val owner: String, val media: CaptureMedia? = null, val error: String? = null)

class CaptureInputOwnership {
    private var pickerOwner: String? = null
    private var microphoneOwner: String? = null
    fun launchPicker(owner: String) { pickerOwner = owner }
    fun launchMicrophone(owner: String) { microphoneOwner = owner }
    fun acceptPicker(current: String?): String? = pickerOwner.also { pickerOwner = null }?.takeIf { it == current }
    fun acceptMicrophone(current: String?): String? = microphoneOwner.also { microphoneOwner = null }?.takeIf { it == current }
}

@AndroidEntryPoint
class QuickCaptureActivity : ComponentActivity() {
    @Inject lateinit var auth: AuthRepository
    @Inject lateinit var bridge: CaptureOverlayBridge
    @Inject lateinit var assistantLaunch: AssistantLaunchBridge
    private lateinit var media: MediaCaptureHelper
    private var vm: QuickCaptureViewModel? = null
    private lateinit var assistant: AssistantViewModel
    private var assistantMode: Boolean
        get() = inputState.assistantMode
        set(value) { inputState.assistantMode = value }
    private fun activeKey(): String? = if (assistantMode) assistant.state.value.account?.key else vm?.state?.value?.session?.key
    private fun activeCapabilities() = if (assistantMode) assistant.activeCapabilities(assistant.state.value) else vm?.state?.value?.capabilities
    private fun error(message: String) { if (assistantMode) assistant.reportError(message) else vm?.reportError(message) }
    private val inputState by lazy { ViewModelProvider(this)[CaptureActivityInput::class.java] }
    private var proxy: CaptureOverlayBridge.Request?
        get() = inputState.proxy
        set(value) { inputState.proxy = value }
    private var recording by mutableStateOf(false)
    private var recordingSession: String? = null
    private var recordingConversation: java.util.UUID? = null
    private var captureOwnerKey: String?
        get() = inputState.ownerKey
        set(value) { inputState.ownerKey = value }
    private var confirmDiscard by mutableStateOf(false)
    private var consumedInput: Boolean
        get() = inputState.consumedInput
        set(value) { inputState.consumedInput = value }
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val owner = inputState.requests.acceptPicker(activeKey()) ?: return@registerForActivityResult
        if (uri != null) readImage(uri, owner) else if (proxy != null) finish()
    }
    private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val owner = inputState.requests.acceptMicrophone(activeKey()) ?: return@registerForActivityResult
        if (allowed) startRecording(owner) else error("麦克风权限被拒绝，可继续输入文字或选择图片")
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        media = MediaCaptureHelper(this)
        vm = ViewModelProvider(this)[QuickCaptureViewModel::class.java]
        assistant = ViewModelProvider(this)[AssistantViewModel::class.java]
        if (!inputState.initialized) {
            inputState.initialized = true
            if (intent.hasExtra(app.shixu.widget.WIDGET_DATE)) assistantMode = false
            proxy = bridge.consume(intent.getStringExtra(EXTRA_PROXY_TOKEN))
        }
        if (auth.sessionState.value is AppSessionState.Bootstrapping) lifecycleScope.launch { auth.ensureBootstrapped() }
        setContent {
            val viewModel: QuickCaptureViewModel = activityHiltViewModel()
            vm = viewModel
            val state by viewModel.state.collectAsStateWithLifecycle()
            val assistantState by assistant.state.collectAsStateWithLifecycle()
            val currentAccount = if (assistantMode) assistantState.account else state.session
            val loading = if (assistantMode) assistantState.loading else state.loadingCapabilities
            val pendingImage = inputState.pendingImage
            LaunchedEffect(pendingImage, currentAccount?.key) {
                val pending = pendingImage ?: return@LaunchedEffect
                inputState.pendingImage = null
                if (pending.owner != currentAccount?.key) return@LaunchedEffect
                pending.media?.let(::deliver)
                pending.error?.let(::error)
            }
            val holdState = proxy?.holdState?.collectAsState()?.value
            LaunchedEffect(holdState, recording) {
                when (holdState) {
                    HoldRecordingState.RELEASED -> if (recording) stopRecording()
                    HoldRecordingState.CANCELLED -> if (recording) { media.cancelRecording(); recording = false; assistant.setRecording(false); error("录音已取消，可重新录音") }
                    else -> Unit
                }
            }
            BackHandler { requestClose() }
            LaunchedEffect(currentAccount?.key, loading) {
                val session = currentAccount ?: return@LaunchedEffect
                if (captureOwnerKey != null && captureOwnerKey != session.key) {
                    consumedInput = true
                    proxy = null
                    return@LaunchedEffect
                }
                if (loading || consumedInput) return@LaunchedEffect
                consumedInput = true
                captureOwnerKey = session.key
                val request = proxy
                if (request != null) {
                    if (request.sessionKey != session.key) { finish(); return@LaunchedEffect }
                    when (request.action) {
                        "photo" -> pickImage()
                        "record" -> requestRecording()
                        "record_hold" -> if (request.holdState?.value == HoldRecordingState.HOLDING) requestRecording() else { updateRecordingReleasedBeforeStart(); finish() }
                    }
                } else if (intent.hasExtra(app.shixu.widget.WIDGET_DATE)) {
                    if (intent.getStringExtra(app.shixu.widget.WIDGET_OWNER) != session.key.substringBefore(':')) {
                        finish()
                        return@LaunchedEffect
                    }
                    val date = runCatching {
                        java.time.LocalDate.parse(intent.getStringExtra(app.shixu.widget.WIDGET_DATE))
                    }.getOrNull()
                    if (date != null && date.year in 1..9999) viewModel.addDatedDraft(date)
                } else if (intent.hasExtra(EXTRA_ASSISTANT_LAUNCH)) {
                    assistantLaunch.consume(intent.getStringExtra(EXTRA_ASSISTANT_LAUNCH), session.key)?.let { launch ->
                        assistant.configure(launch.uiContext, launch.initialPrompt, launch.autoSend)
                    }
                } else if (intent.action == Intent.ACTION_SEND) {
                    if (intent.type == "text/plain") {
                        if (assistantMode) assistant.setText(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
                        else viewModel.setText(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty())
                    }
                    else if (intent.type?.startsWith("image/") == true) sharedImage()?.let { readImage(it, session.key) }
                }
            }
            LaunchedEffect(currentAccount?.key, assistantState.conversationId) {
                if (captureOwnerKey != null && captureOwnerKey != currentAccount?.key) {
                    consumedInput = true
                    proxy = null
                    confirmDiscard = false
                    inputState.imageJob?.cancel()
                    inputState.pendingImage = null
                }
                if (recording && (recordingSession != currentAccount?.key || assistantMode && recordingConversation != assistantState.conversationId)) {
                    media.cancelRecording(); recording = false; assistant.setRecording(false)
                }
            }
            val sessionState by auth.sessionState.collectAsStateWithLifecycle()
            val themeMode = (sessionState as? AppSessionState.Authenticated)?.user?.themeMode ?: ThemeMode.system
            val darkTheme = when (themeMode) {
                ThemeMode.dark -> true
                ThemeMode.light -> false
                ThemeMode.system -> isSystemInDarkTheme()
            }
            SideEffect {
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            ShixuTheme(darkTheme = darkTheme) {
                if (confirmDiscard) GlacierAlertDialog(
                    onDismissRequest = { confirmDiscard = false },
                    title = { Text("放弃未保存的内容？") },
                    text = { Text("尚未保存的内容将被清除，已添加到日程的安排会保留。") },
                    confirmButton = { TextButton(onClick = { confirmDiscard = false; media.cancelRecording(); recording = false; assistant.setRecording(false); finish() }) { Text("放弃并关闭") } },
                    dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text("继续编辑") } },
                )
                Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(12.dp), contentAlignment = Alignment.BottomCenter) {
                    Column(Modifier.widthIn(max = 560.dp).fillMaxWidth().fillMaxHeight(0.94f)) {
                        if (currentAccount == null) Button(
                            onClick = { startActivity(Intent(this@QuickCaptureActivity, MainActivity::class.java)); finish() },
                            shape = CircleShape,
                        ) { Text("前往登录") }
                        if (assistantMode) AssistantSheetContent(assistantState, assistant, ::pickImage, ::requestRecording,
                            onManual = { assistantMode = false; viewModel.setText(assistantState.text); viewModel.addManualDraft() },
                            onClose = ::requestClose, recording = recording, initiallyProviders = intent.getBooleanExtra(EXTRA_OPEN_PROVIDERS, false), onCalendarOpened = { finish() }, onQuickCapture = { assistantMode = false; viewModel.setText(assistantState.text) },
                            onSettingsClosed = { if (intent.getBooleanExtra(EXTRA_OPEN_PROVIDERS, false)) finish() })
                        else {
                            TextButton(onClick = { assistantMode = true }, enabled = !state.saving && !state.parsing && !recording) { Text("返回智能助手") }
                            QuickCaptureSheetContent(state, viewModel::setText, viewModel::parse, viewModel::addManualDraft,
                                ::pickImage, ::requestRecording, viewModel::removeMedia, viewModel::updateCard, viewModel::confirmSelected,
                                { card -> openRescue(card, state.session?.key) }, ::requestClose, recording)
                        }
                    }
                }
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun sharedImage(): Uri? = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)
    private fun pickImage() {
        inputState.requests.launchPicker(activeKey() ?: return)
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    private fun readImage(uri: Uri, key: String) {
        if (key != activeKey()) return
        inputState.imageJob?.cancel()
        val retained = inputState
        val helper = MediaCaptureHelper(applicationContext)
        retained.imageJob = retained.viewModelScope.launch {
            try {
                retained.pendingImage = PendingCaptureImage(key, media = helper.image(uri))
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { retained.pendingImage = PendingCaptureImage(key, error = error.message ?: "无法读取图片") }
        }
    }
    private fun requestRecording() {
        if (recording) { stopRecording(); return }
        if (activeCapabilities()?.phoneAudioMime() == null) { error("当前助手未开启语音识别，可输入文字或选择图片"); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording(activeKey() ?: return)
        }
        else {
            inputState.requests.launchMicrophone(activeKey() ?: return)
            microphone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
    private fun startRecording(owner: String) {
        // Recording only while this Activity is visible; no background microphone service is started.
        lifecycleScope.launch {
            lifecycle.withResumed {
                try {
                    if (owner != activeKey()) return@withResumed
                    if (proxy?.action == "record_hold" && proxy?.holdState?.value != HoldRecordingState.HOLDING) { finish(); return@withResumed }
                    if (ContextCompat.checkSelfPermission(this@QuickCaptureActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        error("麦克风权限已撤销，请重新授权")
                        return@withResumed
                    }
                    recordingSession = owner
                    recordingConversation = if (assistantMode) assistant.state.value.conversationId else null
                    media.startRecording { runOnUiThread { stopRecording() } }
                    recording = true
                    if (assistantMode) assistant.setRecording(true)
                } catch (_: Exception) { error("无法启动麦克风，请检查系统权限后重试") }
            }
        }
    }
    private fun updateRecordingReleasedBeforeStart() {
        error("录音尚未开始，可在窗口内点语音后录入")
    }
    private fun stopRecording() {
        if (!recording) return
        recording = false
        assistant.setRecording(false)
        try {
            val attachment = media.finishRecording()
            if (recordingSession == activeKey() && (!assistantMode || recordingConversation == assistant.state.value.conversationId)) deliver(attachment)
        } catch (failure: Exception) { error(failure.message ?: "录音过短，请重新录音") }
    }
    private fun deliver(attachment: CaptureMedia) {
        val phoneMime = activeCapabilities()?.phoneAudioMime()
        val adapted = if (attachment.kind == "audio" && phoneMime != null) attachment.copy(mimeType = phoneMime) else attachment
        val request = proxy
        if (request != null) {
            if (request.sessionKey == activeKey()) request.deliver(adapted)
            finish()
        } else if (assistantMode) {
            if (adapted.kind == "audio") assistant.acceptRecordedMedia(adapted, recordingSession ?: return, recordingConversation)
            else assistant.addMedia(adapted)
        } else vm?.addMedia(adapted)
    }
    private fun openRescue(card: CaptureCard, sessionKey: String?) {
        try { startActivity(rescueIntent(this, card.rescueRequest(), requireNotNull(sessionKey))); finish() }
        catch (error: Exception) { vm?.reportError(error.message ?: "无法打开救援") }
    }
    private fun requestClose() {
        if (assistantMode) {
            val state = assistant.state.value
            if (state.sending || state.executing != null || state.providerBusy) { error("正在处理请求，请等待结果后关闭"); return }
            if (recording || state.text.isNotBlank() || state.media.isNotEmpty() || state.form.apiKey.isNotBlank() || state.form.asrApiKey.isNotBlank()) confirmDiscard = true
            else finish()
            return
        }
        val state = vm?.state?.value
        if (state?.saving == true) { vm?.reportError("正在创建日程，请等待当前结果后关闭"); return }
        if (recording || state?.text?.isNotBlank() == true || state?.media?.isNotEmpty() == true || state?.cards?.any { it.saveState != CaptureSaveState.SAVED } == true) confirmDiscard = true
        else finish()
    }
    override fun onStop() {
        if (recording) { media.cancelRecording(); recording = false; assistant.setRecording(false); error("录音已取消；请保持录入窗口在前台") }
        super.onStop()
    }
    override fun onDestroy() { media.cancelRecording(); if (::assistant.isInitialized) assistant.setRecording(false); super.onDestroy() }
    companion object {
        const val EXTRA_PROXY_TOKEN = "capture_proxy_token"
        const val EXTRA_RESCUE_PREFILL = "capture_rescue_prefill"
        const val EXTRA_SESSION_KEY = "capture_session_key"
        const val EXTRA_OPEN_PROVIDERS = "assistant_open_providers"
        const val EXTRA_ASSISTANT_LAUNCH = "assistant_context_launch"
        fun rescueIntent(context: android.content.Context, request: RescueOptionsRequest, sessionKey: String): Intent =
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(ShixuNotificationHelper.EXTRA_NAV_ROUTE, "calendar")
                .putExtra(ShixuNotificationHelper.EXTRA_OPEN_RESCUE, true)
                .putExtra(EXTRA_RESCUE_PREFILL, ShixuJson.json.encodeToString(request))
                .putExtra(EXTRA_SESSION_KEY, sessionKey)
    }
}
