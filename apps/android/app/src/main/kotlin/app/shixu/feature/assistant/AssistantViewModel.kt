package app.shixu.feature.assistant

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shixu.core.network.ApiResult
import app.shixu.core.network.ShixuJson
import app.shixu.core.network.ErrorMessageMapper
import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.CaptureMedia
import app.shixu.feature.capture.CaptureSession
import app.shixu.feature.capture.CaptureCard
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.encodeToString
import java.time.OffsetDateTime
import java.util.UUID
import java.io.IOException
import javax.inject.Inject
import kotlin.coroutines.coroutineContext

data class PendingAssistantTurn(val id: String, val text: String, val media: List<CaptureMedia>)
data class AssistantLiveTool(val name: String, val label: String, val trace: AssistantToolTrace? = null)

enum class AssistantRecovery { RETRY, CHECK_API }

data class AssistantBatchProgress(val messageId: UUID, val total: Int, val completed: Int = 0, val succeeded: Int = 0, val failed: Int = 0, val skipped: Int = 0, val running: Boolean = true)

data class AssistantState(
    val account: CaptureSession? = null,
    val capabilities: AICaptureCapabilitiesResponse? = null,
    val conversations: List<AssistantSessionDTO> = emptyList(),
    val conversationId: UUID? = null,
    val messages: List<AssistantMessageDTO> = emptyList(),
    val text: String = "",
    val media: List<CaptureMedia> = emptyList(),
    val loading: Boolean = true,
    val direct: Boolean = false,
    val scheduling: Boolean = false,
    val sending: Boolean = false,
    val executing: UUID? = null,
    val batch: AssistantBatchProgress? = null,
    val proposalErrors: Map<UUID, String> = emptyMap(),
    val receipts: Map<UUID, ActionReceipt> = emptyMap(),
    val error: String? = null,
    val mediaNotice: String? = null,
    val feedback: String? = null,
    val recovery: AssistantRecovery? = null,
    val preferences: AssistantPreferencesDTO? = null,
    val preferencesBusy: Boolean = false,
    val reviewedAt: Map<UUID, java.time.Instant> = emptyMap(),
    val providers: AIProviderListResponse? = null,
    val form: ProviderEditorState = ProviderEditorState(),
    val providerBusy: Boolean = false,
    val providerApplied: Boolean = false,
    val providerFormEditing: Boolean = false,
    val testResult: AIProviderTestResponse? = null,
    val edits: Map<UUID, CaptureCard> = emptyMap(),
    val recording: Boolean = false,
    val pendingTurn: PendingAssistantTurn? = null,
    val workspaceNames: Map<UUID, String> = emptyMap(),
    val streamingTranscript: String = "",
    val liveTools: List<AssistantLiveTool> = emptyList(),
    val streamingContent: String = "",
    val uiContext: AssistantUIContext? = null,
)
@HiltViewModel
class AssistantViewModel @Inject constructor(private val repository: AssistantDataSource, private val receipts: ActionReceiptStore, private val calendarBridge: AssistantCalendarBridge = AssistantCalendarBridge()) : ViewModel() {
    private val mutableState = MutableStateFlow(AssistantState())
    val state = mutableState.asStateFlow()
    internal var localChat = DirectSession()
        private set
    fun scheduleDirect(enabled: Boolean) {
        if (!state.value.direct || busy || localChat.job != null || enabled && (localChat.key.isBlank() || localChat.editing)) return
        mutableState.update { it.copy(scheduling = enabled) }
    }
    fun activeCapabilities(snapshot: AssistantState) = if (snapshot.direct && snapshot.scheduling)
        AICaptureCapabilitiesResponse(AICaptureCapabilitiesResponse.ConfigSource.none, true, 3, 4194304, 60, 4194304,
            if (localChat.gemini) AICaptureCapabilitiesResponse.Provider.gemini else AICaptureCapabilitiesResponse.Provider.openai_compat,
            if (localChat.gemini) listOf("audio/mp4", "audio/m4a", "audio/wav", "audio/mpeg") else listOf("audio/wav", "audio/mpeg"),
            true, true, true, false, activeProfileName = localChat.model)
        else snapshot.capabilities
    fun switchConnection(direct: Boolean) {
        if (!busy && localChat.job == null) mutableState.update { it.copy(direct = direct) }
    }
    private var operation: Job? = null
    private var providerOperation: Job? = null
    private var preferencesOperation: Job? = null
    private var renameOperation: Job? = null
    private var actionOperation: Job? = null
    private var workspaceObservation: Job? = null
    private var remoteRefresh: Job? = null
    private var pendingSessions = false
    private var pendingProviders = false
    private var pendingPreferences = false
    private var remotePreferencesInFlight = false
    private val pendingMessages = mutableSetOf<UUID>()
    fun setProviderFormEditing(editing: Boolean) { mutableState.update { it.copy(providerFormEditing = editing) } }
    private val busy get() = state.value.sending || state.value.executing != null || state.value.batch?.running == true || state.value.recording || state.value.providerBusy
    fun setRecording(recording: Boolean) { mutableState.update { it.copy(recording = recording) } }
    fun configure(context: AssistantUIContext?, initialPrompt: String? = null, autoSend: Boolean = false) {
        if (state.value.direct && !state.value.scheduling) {
            if (localChat.draft.isEmpty()) localChat.draft = initialPrompt.orEmpty().take(12000)
            return
        }
        if (busy || state.value.loading || state.value.account == null) return
        mutableState.update { it.copy(uiContext = context, text = initialPrompt?.take(12000) ?: it.text) }
        if (autoSend && !initialPrompt.isNullOrBlank()) send()
    }
    fun clearContext() { if (!busy) mutableState.update { it.copy(uiContext = null) } }
    fun stopGeneration() {
        val pending = state.value.pendingTurn ?: return
        operation?.cancel()
        restoreTurn(pending, null, "已停止生成。请刷新或打开此对话的历史，核对本轮是否已完成后再发送。")
    }
    fun reconcileHistory() {
        val key = state.value.account?.key ?: return
        val id = state.value.conversationId ?: return
        if (busy || state.value.loading) return
        operation?.cancel()
        mutableState.update { it.copy(loading = true, error = null) }
        operation = viewModelScope.launch {
            val result = repository.messages(id)
            if (!current(key, id)) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(loading = false, messages = result.data.items, receipts = receiptMap(key, result.data.items), feedback = "对话历史已同步，请核对本轮结果后再发送。") }
            else mutableState.update { it.copy(loading = false, error = result.failureMessage()) }
        }
    }
    fun sendPrompt(text: String) { if (!busy && !state.value.loading && activeCapabilities(state.value)?.enabled == true) { setText(text); send() } }
    init {
        viewModelScope.launch { repository.accounts.distinctUntilChanged().collect { account ->
            if (state.value.account?.key != account?.key || state.value.loading) {
                operation?.cancel(); providerOperation?.cancel(); actionOperation?.cancel(); workspaceObservation?.cancel(); remoteRefresh?.cancel(); preferencesOperation?.cancel(); renameOperation?.cancel()
                pendingSessions = false; pendingProviders = false; pendingPreferences = false; remotePreferencesInFlight = false; pendingMessages.clear()
                localChat.clear()
                localChat = DirectSession()
                mutableState.value = AssistantState(account = account, loading = account != null)
                if (account != null) {
                    workspaceObservation = viewModelScope.launch { repository.workspaceNames.collect { names -> if (state.value.account?.key == account.key) mutableState.update { it.copy(workspaceNames = names) } } }
                    refresh()
                }
            } else mutableState.update { it.copy(account = account) }
        } }
        viewModelScope.launch { repository.assistantInvalidations.collect { event ->
            if (state.value.account?.key != event.accountKey) return@collect
            when (event.payload.scope) {
                WsAssistantUpdatedPayload.Scope.sessions -> pendingSessions = true
                WsAssistantUpdatedPayload.Scope.messages -> {
                    pendingSessions = true
                    state.value.conversationId?.takeIf { event.payload.sessionId == null || event.payload.sessionId == it }?.let(pendingMessages::add)
                }
                WsAssistantUpdatedPayload.Scope.providers -> pendingProviders = true
                WsAssistantUpdatedPayload.Scope.preferences -> pendingPreferences = true
            }
            flushRemoteRefresh()
        } }
        viewModelScope.launch { state.collect { flushRemoteRefresh() } }
    }
    private fun remotePreferenceRefreshBlocked() = state.value.sending || state.value.executing != null || state.value.batch?.running == true || state.value.loading || state.value.providerBusy || state.value.preferencesBusy
    private fun remoteRefreshBlocked() = remotePreferenceRefreshBlocked() || state.value.recording
    private fun flushRemoteRefresh() {
        val key = state.value.account?.key ?: return
        if (remoteRefresh?.isActive == true || remotePreferenceRefreshBlocked()) return
        val regularAllowed = !remoteRefreshBlocked()
        val sessions = pendingSessions && regularAllowed
        val providers = pendingProviders && regularAllowed && !state.value.providerFormEditing
        val preferences = pendingPreferences
        val conversation = state.value.conversationId
        val messages = regularAllowed && conversation != null && conversation in pendingMessages
        if (!sessions && !providers && !preferences && !messages) return
        if (sessions) pendingSessions = false
        if (providers) pendingProviders = false
        if (preferences) { pendingPreferences = false; remotePreferencesInFlight = true }
        if (regularAllowed) pendingMessages.clear()
        remoteRefresh = viewModelScope.launch {
            try {
                if (sessions) {
                    val result = repository.sessions()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (remoteRefreshBlocked() || state.value.conversationId != conversation) pendingSessions = true
                    else if (result is ApiResult.Success) mutableState.update { current ->
                        if (current.conversationId != null && result.data.items.none { it.id == current.conversationId }) current.copy(conversations = result.data.items, conversationId = null, messages = emptyList(), receipts = emptyMap(), edits = emptyMap())
                        else current.copy(conversations = result.data.items)
                    }
                }
                if (messages && current(key, conversation)) {
                    val result = repository.messages(conversation!!)
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (current(key, conversation)) {
                        if (remoteRefreshBlocked()) pendingMessages.add(conversation)
                        else if (result is ApiResult.Success) mutableState.update { it.copy(messages = result.data.items, receipts = receiptMap(key, result.data.items)) }
                    }
                }
                if (preferences) {
                    val result = repository.preferences()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (remotePreferenceRefreshBlocked()) pendingPreferences = true
                    else if (result is ApiResult.Success) mutableState.update { it.copy(preferences = result.data) }
                }
                if (providers) {
                    val profiles = repository.providers()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    val capabilities = repository.capabilities()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (remoteRefreshBlocked() || state.value.providerFormEditing) pendingProviders = true
                    else mutableState.update { it.copy(providers = (profiles as? ApiResult.Success)?.data ?: it.providers, capabilities = (capabilities as? ApiResult.Success)?.data ?: it.capabilities) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Remote invalidation is silent; explicit refresh retains its error UI. */ }
            finally {
                if (state.value.account?.key == key) { remotePreferencesInFlight = false; remoteRefresh = null; flushRemoteRefresh() }
            }
        }
    }
    private fun current(key: String, conversation: UUID? = state.value.conversationId) = state.value.account?.key == key && state.value.conversationId == conversation
    fun dismissMediaNotice() { mutableState.update { it.copy(mediaNotice = null) } }
    fun reportError(message: String) { mutableState.update { it.copy(error = message) } }
    fun setText(value: String) { if (!busy) mutableState.update { it.copy(text = value.take(12000), error = null) } }
    fun refresh() {
        val key = state.value.account?.key ?: return
        if (busy) return
        operation?.cancel()
        operation = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            val capabilities = repository.capabilities()
            if (state.value.account?.key != key) return@launch
            val sessions = repository.sessions()
            if (state.value.account?.key != key) return@launch
            val providers = repository.providers()
            if (state.value.account?.key != key) return@launch
            val preferences = repository.preferences()
            if (state.value.account?.key != key) return@launch
            mutableState.update { it.copy(loading = false,
                preferences = (preferences as? ApiResult.Success)?.data ?: it.preferences,
                capabilities = (capabilities as? ApiResult.Success)?.data,
                conversations = (sessions as? ApiResult.Success)?.data?.items ?: it.conversations,
                providers = (providers as? ApiResult.Success)?.data ?: it.providers,
                error = sessions.failureMessage() ?: providers.failureMessage() ?: capabilities.failureMessage() ?: preferences.failureMessage()) }
        }
    }
    fun newConversation() {
        val key = state.value.account?.key ?: return
        if (busy) return
        operation?.cancel()
        operation = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, error = null) }
            val result = repository.createSession()
            if (state.value.account?.key != key) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(loading = false, conversations = listOf(result.data) + it.conversations.filterNot { row -> row.id == result.data.id }, conversationId = result.data.id, messages = emptyList(), edits = emptyMap(), reviewedAt = emptyMap(), receipts = emptyMap(), text = "", media = emptyList()) }
            else mutableState.update { it.copy(loading = false, error = result.failureMessage()) }
        }
    }
    fun selectConversation(id: UUID) {
        val key = state.value.account?.key ?: return
        if (busy) return
        operation?.cancel()
        mutableState.update { it.copy(conversationId = id, messages = emptyList(), edits = emptyMap(), reviewedAt = emptyMap(), receipts = emptyMap(), loading = true, error = null, text = "", media = emptyList()) }
        operation = viewModelScope.launch {
            val result = repository.messages(id)
            if (!current(key, id)) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(loading = false, messages = result.data.items, receipts = receiptMap(key, result.data.items)) }
            else mutableState.update { it.copy(loading = false, error = result.failureMessage()) }
        }
    }
    fun deleteConversation() { state.value.conversationId?.let(::deleteConversation) }
    fun deleteConversation(id: UUID) {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        if (busy || snapshot.loading) return
        operation = viewModelScope.launch {
            val result = repository.deleteSession(id)
            if (state.value.account?.key != key) return@launch
            if (result is ApiResult.Success) mutableState.update {
                val current = if (it.conversationId == id) it.copy(conversationId = null, messages = emptyList(), edits = emptyMap(), reviewedAt = emptyMap(), receipts = emptyMap(), text = "", media = emptyList()) else it
                current.copy(conversations = current.conversations.filterNot { row -> row.id == id }, feedback = "对话已删除")
            } else reportError(result.failureMessage().orEmpty())
        }
    }
    fun renameConversation(id: UUID, title: String) {
        val key = state.value.account?.key ?: return
        val clean = title.trim()
        if (busy || state.value.loading) return
        if (clean.isBlank() || clean.codePointCount(0, clean.length) > 100) { reportError("对话标题请填写 1–100 字"); return }
        renameOperation?.cancel()
        renameOperation = viewModelScope.launch {
            val result = repository.renameSession(id, AssistantRenameSessionRequest(clean))
            if (state.value.account?.key != key) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(conversations = it.conversations.map { row -> if (row.id == id) result.data else row }, feedback = "对话名称已更新") }
            else reportError(result.failureMessage().orEmpty())
        }
    }
    fun savePreferences(habits: List<String>, voiceAutoSend: Boolean) {
        val key = state.value.account?.key ?: return
        if (state.value.preferencesBusy || state.value.loading) return
        val clean = habits.map(String::trim)
        if (clean.size > 8 || clean.any { it.isBlank() || it.codePointCount(0, it.length) > 80 }) { reportError("最多保存 8 条习惯，每条请填写 1–80 字"); return }
        preferencesOperation = viewModelScope.launch {
            mutableState.update { it.copy(preferencesBusy = true, error = null) }
            try {
                val result = repository.savePreferences(AssistantPreferencesRequest(clean, voiceAutoSend))
                if (state.value.account?.key != key) return@launch
                if (result is ApiResult.Success) mutableState.update { it.copy(preferences = result.data, feedback = "排程与语音偏好已保存") }
                else reportError(result.failureMessage().orEmpty())
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (state.value.account?.key == key) reportError("偏好暂时没保存成功，请重试") }
            finally { if (state.value.account?.key == key) mutableState.update { it.copy(preferencesBusy = false) } }
        }
    }
    /** All recording entry points share identity, conversation and explicit cloud preference checks. */
    fun acceptRecordedMedia(media: CaptureMedia, owner: String, conversation: UUID?) {
        if (!current(owner, conversation) || media.kind != "audio" || busy || state.value.loading) return
        val count = state.value.media.size
        addMedia(media)
        if (state.value.media.size == count + 1 && state.value.preferences?.voiceAutoSend == true && !pendingPreferences && !remotePreferencesInFlight && !state.value.preferencesBusy) send()
    }
    fun calendarToken(proposal: AssistantActionProposal): String? {
        val snapshot = state.value
        val owner = snapshot.account ?: return null
        if (proposal.status != AssistantActionProposal.Status.applied || proposal.appliedResourceId == null || snapshot.receipts[proposal.id]?.phase in setOf(ReceiptPhase.REVERTED, ReceiptPhase.REVERTED_UNSYNCED, ReceiptPhase.REVERTING, ReceiptPhase.REVERT_UNCERTAIN)) return null
        val checked = snapshot.reviewedProposal(proposal)
        val date = when (checked.kind) {
            AssistantActionProposal.Kind.create_schedule -> checked.createDraft?.startAt?.atZoneSameInstant(owner.zone)?.toLocalDate()
            AssistantActionProposal.Kind.update_schedule -> (checked.update?.startAt ?: checked.item?.startAt)?.atZoneSameInstant(owner.zone)?.toLocalDate()
            AssistantActionProposal.Kind.apply_rescue -> checked.rescueOptions?.day
            AssistantActionProposal.Kind.confirm_meeting -> checked.meeting?.startAt?.atZoneSameInstant(owner.zone)?.toLocalDate()
            else -> null
        } ?: return null
        return calendarBridge.request(owner.key, date)
    }
    fun retryLastTurn() { if (!busy && !state.value.loading && state.value.recovery == AssistantRecovery.RETRY) send() }
    fun addMedia(media: CaptureMedia) {
        val s = state.value
        if (busy || s.account == null) return
        if (s.media.size >= 3 || s.media.sumOf { it.dataBase64.length } + media.dataBase64.length > 5_800_000) { reportError("附件超过数量或总大小限制，请减少附件"); return }
        mutableState.update { it.copy(media = it.media + media, error = null) }
    }
    fun removeMedia(index: Int) { if (!busy) mutableState.update { it.copy(media = it.media.filterIndexed { idx, _ -> idx != index }) } }
    fun send() {
        if (state.value.direct && !state.value.scheduling) return
        val snapshot = state.value
        val account = snapshot.account ?: return
        val caps = activeCapabilities(snapshot)
        val device = if (snapshot.direct) DeviceModel(localChat.base, localChat.model, localChat.key, localChat.gemini) else null
        if (busy || snapshot.loading) return
        if (caps?.enabled != true) { reportError("请先完成助手设置，或改用手动新建日程"); return }
        if (snapshot.text.isBlank() && snapshot.media.isEmpty()) return
        if (snapshot.media.any { it.kind == "image" && !caps.supportsImage || it.kind == "audio" && (!caps.supportsAudio || it.mimeType !in caps.supportedAudioMimeTypes) }) { reportError("当前模型不支持部分附件，请移除或更换配置"); return }
        val pending = PendingAssistantTurn(UUID.randomUUID().toString(), snapshot.text, snapshot.media)
        mutableState.update { it.copy(sending = true, pendingTurn = pending, text = "", media = emptyList(), error = null, feedback = null, recovery = null, streamingTranscript = "", liveTools = emptyList(), streamingContent = "") }
        operation = viewModelScope.launch {
            var id = snapshot.conversationId
            try {
                if (id == null) {
                    val created = repository.createSession()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != account.key) return@launch
                    if (state.value.pendingTurn?.id != pending.id) return@launch
                    if (created !is ApiResult.Success) { recoverSendFailure(pending, created); return@launch }
                    id = created.data.id
                    mutableState.update { it.copy(conversationId = id, conversations = listOf(created.data) + it.conversations) }
                }
                val request = AssistantSendMessageRequest(clientNow = OffsetDateTime.now(account.zone), timezone = account.zone.id, text = snapshot.text,
                    attachments = snapshot.media.map { CaptureAttachment(it.dataBase64, CaptureAttachment.Kind.entries.first { e -> e.value == it.kind }, CaptureAttachment.MimeType.entries.first { e -> e.value == it.mimeType }) }, uiContext = snapshot.uiContext)
                var completed = false
                val events = if (device == null) repository.streamMessage(id, request) else repository.streamDevice(id, request, device)
                events.collect { event ->
                    if (!current(account.key, id) || state.value.pendingTurn?.id != pending.id || completed) return@collect
                    val payload = event.payload
                    when (event.type) {
                        AssistantStreamEvent.Type.transcript -> mutableState.update { it.copy(streamingTranscript = payload.text.orEmpty()) }
                        AssistantStreamEvent.Type.tool_start -> mutableState.update { it.copy(streamingContent = "", liveTools = it.liveTools + AssistantLiveTool(payload.name.orEmpty(), payload.label.orEmpty())) }
                        AssistantStreamEvent.Type.tool_done -> payload.trace?.let { trace -> mutableState.update { state ->
                            val index = state.liveTools.indexOfLast { it.name == trace.name && it.trace == null }
                            state.copy(liveTools = if (index < 0) state.liveTools + AssistantLiveTool(trace.name, trace.name, trace) else state.liveTools.mapIndexed { i, tool -> if (i == index) tool.copy(trace = trace) else tool })
                        } }
                        AssistantStreamEvent.Type.delta -> {
                            val content = state.value.streamingContent + payload.content.orEmpty()
                            if (content.length > 64_000) throw IOException("助手回复超过长度限制")
                            mutableState.update { it.copy(streamingContent = content) }
                        }
                        AssistantStreamEvent.Type.error -> throw IOException(if (payload.message == "assistant_media_unsupported") payload.message else ErrorMessageMapper.messageFor(ErrorCode.entries.firstOrNull { it.value == payload.code }, payload.message))
                        AssistantStreamEvent.Type.done -> {
                            val result = payload.response ?: throw IOException("助手缺少完整结果")
                            if (result.userMessage.sessionId != id || result.assistantMessage.sessionId != id || result.userMessage.role != AssistantMessageDTO.Role.user || result.assistantMessage.role != AssistantMessageDTO.Role.assistant) throw IOException("助手结果与当前对话不一致")
                            val messages = (state.value.messages + result.userMessage + result.assistantMessage).distinctBy { it.id }
                            completed = true
                            mutableState.update { it.copy(sending = false, pendingTurn = null, text = "", media = emptyList(), messages = messages, receipts = receiptMap(account.key, messages), streamingTranscript = "", liveTools = emptyList(), streamingContent = "") }
                        }
                    }
                }
                if (!completed) throw IOException("连接提前断开")
                if (current(account.key, id)) {
                    val sessions = repository.sessions()
                    if (current(account.key, id) && sessions is ApiResult.Success) mutableState.update { it.copy(conversations = sessions.data.items) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (state.value.account?.key == account.key && state.value.pendingTurn?.id == pending.id) {
                    recoverSendFailure(pending, (error as? AssistantStreamException)?.failure, error.message)
                }
            }
        }
    }
    private fun recoverSendFailure(pending: PendingAssistantTurn, failure: ApiResult<*>?, message: String? = null) {
        if (pending.media.isNotEmpty() && (message == "assistant_media_unsupported" || (failure as? ApiResult.HttpError)?.problem?.detail == "assistant_media_unsupported")) {
            restoreTurn(pending, null)
            val kind = pending.media.map { if (it.kind == "image") "图片" else "语音" }.distinct().joinToString("或")
            mutableState.update { it.copy(mediaNotice = "当前模型不支持${kind}输入。请移除附件后发送文字，或切换模型。") }
            return
        }
        val apiIssue = (failure as? ApiResult.HttpError)?.httpCode in setOf(401, 403, 502, 503) || message.orEmpty().let { it.contains("模型") || it.contains("密钥") || it.contains("API") }
        val detail = when (failure) {
            is ApiResult.HttpError -> "${failure.failureMessage()}（HTTP ${failure.httpCode}）"
            is ApiResult.NetworkError -> "刚才没连上。${failure.failureMessage()}"
            else -> message?.takeIf { it.isNotBlank() } ?: "刚才没连上，请稍后重试"
        }
        restoreTurn(pending, "$detail。可先同步对话记录核对是否已送达。")
        mutableState.update { it.copy(recovery = if (apiIssue) AssistantRecovery.CHECK_API else AssistantRecovery.RETRY) }
    }
    private fun restoreTurn(pending: PendingAssistantTurn, error: String?, feedback: String? = null) {
        mutableState.update { it.copy(sending = false, pendingTurn = null, text = pending.text, media = pending.media, error = error, feedback = feedback, streamingTranscript = "", liveTools = emptyList(), streamingContent = "") }
    }
    private fun receiptMap(key: String, messages: List<AssistantMessageDTO>): Map<UUID, ActionReceipt> = messages.flatMap { it.actionProposals }.mapNotNull { proposal -> receipts.get(key.substringBefore(':'), proposal.id.toString())?.let { proposal.id to it } }.toMap()
    private fun storeReceipt(key: String, proposal: UUID, receipt: ActionReceipt): Boolean = try {
        receipts.put(key.substringBefore(':'), proposal.toString(), receipt)
        if (state.value.account?.key == key) mutableState.update { it.copy(receipts = it.receipts + (proposal to receipt)) }
        true
    } catch (error: Exception) { if (state.value.account?.key == key) reportError(error.message ?: "无法保存回执，已停止执行"); false }
    private fun lookupProposal(message: UUID, id: UUID) = state.value.messages.firstOrNull { it.id == message }?.actionProposals?.firstOrNull { it.id == id }
    private fun actionError(id: UUID, text: String): Boolean {
        mutableState.update { it.copy(error = text, proposalErrors = it.proposalErrors + (id to text)) }; return false
    }
    fun confirm(message: UUID, proposal: AssistantActionProposal, overlap: Boolean = false, strategy: RescueStrategy? = null) {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        val session = snapshot.conversationId ?: return
        if (busy || snapshot.loading) return
        val latest = lookupProposal(message, proposal.id) ?: return
        mutableState.update { it.copy(executing = latest.id, error = null) }
        actionOperation = viewModelScope.launch {
            try {
                if (performConfirmation(key, session, message, latest, overlap, strategy)) mutableState.update { it.copy(feedback = "已采用建议，日程与提醒已更新") }
            } finally { if (current(key, session)) mutableState.update { it.copy(executing = null) } }
        }
    }
    fun confirmBatch(messageId: UUID, proposals: List<AssistantActionProposal>) {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        val session = snapshot.conversationId ?: return
        if (busy || snapshot.loading) return
        val message = snapshot.messages.firstOrNull { it.id == messageId } ?: return
        val requested = proposals.map { it.id }.toSet()
        val safe = message.actionProposals.filter { it.id in requested && snapshot.isBatchSafe(message, it) }
        if (safe.size < 2) return
        mutableState.update { it.copy(batch = AssistantBatchProgress(messageId, safe.size, skipped = message.actionProposals.count { p -> p.status == AssistantActionProposal.Status.pending } - safe.size), error = null, feedback = null) }
        actionOperation = viewModelScope.launch {
            try {
                for (candidate in safe) {
                    coroutineContext.ensureActive()
                    if (!current(key, session)) return@launch
                    val latestMessage = state.value.messages.firstOrNull { it.id == messageId }
                    val latest = latestMessage?.actionProposals?.firstOrNull { it.id == candidate.id }
                    val valid = latestMessage != null && latest != null && state.value.isBatchSafe(latestMessage, latest)
                    val success = if (valid) {
                        mutableState.update { it.copy(executing = candidate.id) }
                        performConfirmation(key, session, messageId, requireNotNull(latest), false, null, deferRefresh = true)
                    } else actionError(candidate.id, "提案已变化、过期或需要单独核对，已跳过")
                    coroutineContext.ensureActive()
                    if (!current(key, session)) return@launch
                    mutableState.update { state -> state.copy(batch = state.batch?.let { it.copy(completed = it.completed + 1, succeeded = it.succeeded + if (success) 1 else 0, failed = it.failed + if (success) 0 else 1) }) }
                }
                if (current(key, session)) {
                    val refreshed = repository.refreshSchedules()
                    coroutineContext.ensureActive()
                    if (!current(key, session)) return@launch
                    mutableState.update { it.copy(feedback = "批量确认完成：成功 ${it.batch?.succeeded} 项，失败 ${it.batch?.failed} 项，跳过 ${it.batch?.skipped} 项。" + if (refreshed is ApiResult.Success) "日历与提醒已刷新。" else "日历刷新失败，请稍后刷新。") }
                }
            } finally { if (current(key, session)) mutableState.update { it.copy(executing = null, batch = it.batch?.copy(running = false)) } }
        }
    }
    private suspend fun performConfirmation(key: String, session: UUID, message: UUID, proposal: AssistantActionProposal, overlap: Boolean, strategy: RescueStrategy?, deferRefresh: Boolean = false): Boolean {
        if (!current(key, session)) return false
        val snapshot = state.value
        if (snapshot.edits[proposal.id]?.requiresReparse == true) return actionError(proposal.id, "请提交修改并重新核对后执行新提案")
        var receipt = receipts.get(key.substringBefore(':'), proposal.id.toString())
        if (proposal.status != AssistantActionProposal.Status.pending && !(proposal.status == AssistantActionProposal.Status.applied && receipt?.canMarkApplied == true)) return false
        val reviewed = snapshot.reviewedAt[proposal.id] ?: snapshot.messages.firstOrNull { it.id == message }?.createdAt?.toInstant()
        if (receipt?.canMarkApplied != true && (reviewed == null || reviewed.isBefore(java.time.Instant.now().minusSeconds(300)))) return actionError(proposal.id, "该提案超过 5 分钟，请让助手重新核对后再确认")
        if (receipt != null && !receipt.canExecute && !receipt.canMarkApplied) return actionError(proposal.id, "该提案已执行或结果待核对，已阻止重复操作")
        if (proposal.item != null && proposal.item.userId.toString() != key.substringBefore(':')) return actionError(proposal.id, "日程不属于当前账户")
        try {
            if (receipt?.canMarkApplied != true) {
                val command = snapshot.reviewedProposal(proposal).confirmedCommand(overlap, strategy)
                if (!storeReceipt(key, proposal.id, ActionReceipt(ReceiptPhase.EXECUTING))) return false
                val result = if (deferRefresh) repository.executeBatch(command, proposal.id.toString()) else repository.execute(command, proposal.id.toString())
                receipt = when (result) {
                    is ApiResult.Success -> ActionReceipt(ReceiptPhase.APPLIED_UNSYNCED, result.data.toString(), repository.appliedVersion(result.data))
                    is ApiResult.NetworkError -> ActionReceipt(ReceiptPhase.UNCERTAIN)
                    is ApiResult.HttpError -> ActionReceipt(if (result.httpCode >= 500 || result.httpCode == 401 || result.httpCode == 408) ReceiptPhase.UNCERTAIN else ReceiptPhase.FAILED)
                }
                if (!storeReceipt(key, proposal.id, receipt)) return false
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (!current(key, session)) return false
                if (result !is ApiResult.Success) return actionError(proposal.id, if (receipt.phase == ReceiptPhase.UNCERTAIN) "执行结果尚不确定，请到日历核对；已阻止自动重试。" else result.failureMessage().orEmpty())
            }
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!current(key, session)) return false
            val marked = repository.mark(session, message, proposal.id, AssistantUpdateProposalRequest(AssistantUpdateProposalRequest.Status.applied, receipt?.resourceId?.let(UUID::fromString)))
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!current(key, session)) return false
            if (marked !is ApiResult.Success) {
                return actionError(proposal.id, "已添加到日程，状态刷新失败，可点击刷新状态重试。")
            }
            if (!storeReceipt(key, proposal.id, requireNotNull(receipt).copy(phase = ReceiptPhase.APPLIED))) {
                return false
            }
            replaceProposal(message, marked.data)
            mutableState.update { it.copy(proposalErrors = it.proposalErrors - proposal.id) }
            return true
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { return if (current(key, session)) actionError(proposal.id, error.message ?: "操作未完成，请打开日程确认") else false }
    }
    fun revert(messageId: UUID, proposal: AssistantActionProposal) {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        val session = snapshot.conversationId ?: return
        if (busy || snapshot.loading) return
        val latest = lookupProposal(messageId, proposal.id) ?: return
        val previous = receipts.get(key.substringBefore(':'), latest.id.toString())
        if ((latest.status != AssistantActionProposal.Status.applied && !(latest.status == AssistantActionProposal.Status.reverted && previous?.canMarkReverted == true)) || latest.kind !in setOf(AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Kind.apply_rescue)) return
        val resource = latest.appliedResourceId ?: return
        if (previous != null && previous.phase !in setOf(ReceiptPhase.APPLIED, ReceiptPhase.REVERTED_UNSYNCED)) {
            actionError(latest.id, "撤销结果确认中，请稍候再试"); return
        }
        mutableState.update { it.copy(executing = latest.id, error = null) }
        actionOperation = viewModelScope.launch {
            try {
                var receipt = previous ?: ActionReceipt(ReceiptPhase.APPLIED, resource.toString())
                if (!receipt.canMarkReverted) {
                    if (!storeReceipt(key, latest.id, receipt.copy(phase = ReceiptPhase.REVERTING))) return@launch
                    val result = repository.revert(state.value.reviewedProposal(latest), resource, receipt.expectedUpdatedAt)
                    receipt = receipt.copy(phase = when (result) {
                        is ApiResult.Success -> ReceiptPhase.REVERTED_UNSYNCED
                        is ApiResult.NetworkError -> ReceiptPhase.REVERT_UNCERTAIN
                        is ApiResult.HttpError -> if (result.httpCode >= 500 || result.httpCode == 401 || result.httpCode == 408) ReceiptPhase.REVERT_UNCERTAIN else ReceiptPhase.APPLIED
                    })
                    if (!storeReceipt(key, latest.id, receipt)) return@launch
                    coroutineContext.ensureActive()
                    if (!current(key, session)) return@launch
                    if (result !is ApiResult.Success) { actionError(latest.id, if (receipt.phase == ReceiptPhase.REVERT_UNCERTAIN) "撤销结果尚不确定，请到日历核对；已阻止重复撤销。" else result.failureMessage().orEmpty()); return@launch }
                }
                if (!current(key, session)) return@launch
                val marked = repository.mark(session, messageId, latest.id, AssistantUpdateProposalRequest(AssistantUpdateProposalRequest.Status.reverted))
                coroutineContext.ensureActive()
                if (!current(key, session)) return@launch
                if (marked is ApiResult.Success) {
                    if (!storeReceipt(key, latest.id, receipt.copy(phase = ReceiptPhase.REVERTED))) return@launch
                    replaceProposal(messageId, marked.data)
                    mutableState.update { it.copy(feedback = "已撤销本次执行", proposalErrors = it.proposalErrors - latest.id) }
                } else actionError(latest.id, "已撤销日程，状态刷新失败，可点击刷新状态重试。")
                val refreshed = repository.refreshSchedules()
                coroutineContext.ensureActive()
                if (current(key, session) && refreshed !is ApiResult.Success) actionError(latest.id, "撤销已保存，日历与提醒刷新失败，请稍后刷新。")
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (current(key, session)) actionError(latest.id, error.message ?: "撤销未完成，请打开日程确认") }
            finally { if (current(key, session)) mutableState.update { it.copy(executing = null) } }
        }
    }
    fun dismiss(message: UUID, proposal: AssistantActionProposal) {
        val key = state.value.account?.key ?: return
        val session = state.value.conversationId ?: return
        if (busy || state.value.receipts[proposal.id]?.canExecute == false) return
        mutableState.update { it.copy(executing = proposal.id) }
        actionOperation = viewModelScope.launch {
            val result = repository.mark(session, message, proposal.id, AssistantUpdateProposalRequest(AssistantUpdateProposalRequest.Status.dismissed))
            if (!current(key, session)) return@launch
            if (result is ApiResult.Success) replaceProposal(message, result.data) else reportError(result.failureMessage().orEmpty())
            mutableState.update { it.copy(executing = null) }
        }
    }
    private fun replaceProposal(message: UUID, proposal: AssistantActionProposal) { mutableState.update { it.copy(messages = it.messages.map { row -> if (row.id != message) row else row.copy(actionProposals = row.actionProposals.map { p -> if (p.id == proposal.id) it.reviewedProposal(proposal) else p }) }) } }
    fun editProposal(proposal: AssistantActionProposal, update: (CaptureCard) -> CaptureCard) {
        val card = state.value.edits[proposal.id] ?: proposal.createDraft?.let(::CaptureCard) ?: return
        mutableState.update { it.copy(edits = it.edits + (proposal.id to update(card))) }
    }
    fun shiftProposal(proposal: AssistantActionProposal, minutes: Long = 0, tomorrow: Boolean = false) {
        if (busy || state.value.loading || proposal.status != AssistantActionProposal.Status.pending || proposal.kind != AssistantActionProposal.Kind.create_schedule || state.value.receipts[proposal.id]?.canExecute == false) return
        val zone = state.value.account?.zone ?: return
        try {
            editProposal(proposal) { card ->
                val start = OffsetDateTime.parse(card.start)
                val end = OffsetDateTime.parse(card.end)
                if (tomorrow) card.copy(start = start.atZoneSameInstant(zone).plusDays(1).toOffsetDateTime().toString(), end = end.atZoneSameInstant(zone).plusDays(1).toOffsetDateTime().toString(), overlapApproved = false)
                else card.copy(start = start.plusMinutes(minutes).toString(), end = end.plusMinutes(minutes).toString(), overlapApproved = false)
            }
            requestRevision(proposal)
        } catch (_: Exception) { reportError("时间没有调整成功，请检查开始和结束时间") }
    }
    fun requestRevision(proposal: AssistantActionProposal) {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        val session = snapshot.conversationId ?: return
        if (busy || snapshot.loading || proposal.status != AssistantActionProposal.Status.pending) return
        val card = snapshot.edits[proposal.id] ?: proposal.createDraft?.let(::CaptureCard) ?: return
        val draft = try { card.previousDraft() } catch (_: Exception) { reportError("请填写标题及包含时区的有效起止时间"); return }
        mutableState.update { it.copy(executing = proposal.id, error = null) }
        actionOperation = viewModelScope.launch {
            try {
                val result = repository.reviewDraft(AICaptureParseRequest(clientNow = OffsetDateTime.now(snapshot.account.zone), timezone = snapshot.account.zone.id, previousDrafts = listOf(draft)))
                coroutineContext.ensureActive()
                if (!current(key, session)) return@launch
                val checked = (result as? ApiResult.Success)?.data?.drafts?.singleOrNull()
                if (state.value.edits[proposal.id] != card && state.value.edits.containsKey(proposal.id)) return@launch
                if (checked != null) mutableState.update { it.copy(edits = it.edits + (proposal.id to CaptureCard(checked)), reviewedAt = it.reviewedAt + (proposal.id to java.time.Instant.now()), proposalErrors = it.proposalErrors - proposal.id, feedback = "已重新核对冲突与精力，请确认新时段") }
                else actionError(proposal.id, result.failureMessage() ?: "复核未返回唯一日程，请重试")
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (current(key, session)) actionError(proposal.id, "复核暂时没连上，请重试；修改后的草稿尚未执行") }
            finally { if (current(key, session)) mutableState.update { it.copy(executing = null) } }
        }
    }
    fun refreshProposal(proposal: AssistantActionProposal) {
        setText("请根据当前日程、精力和团队状态重新核对并生成此提案的新方案：${proposal.summary}")
        send()
    }
    fun updateForm(update: (ProviderEditorState) -> ProviderEditorState) { if (!state.value.providerBusy) mutableState.update { it.copy(form = update(it.form), providerFormEditing = true, testResult = null, error = null) } }
    fun editProvider(profile: AIProviderConfigDTO?) { updateForm { if (profile == null) ProviderEditorState() else ProviderEditorState.from(profile) } }
    fun clearProviderSecrets() { mutableState.update { it.copy(form = it.form.copy(apiKey = "", asrApiKey = ""), providerFormEditing = false) } }
    fun consumeProviderApplied() { mutableState.update { it.copy(providerApplied = false) } }
    fun saveProvider() = saveProvider(state.value.form)
    private fun saveProvider(form: ProviderEditorState) {
        form.validationError()?.let { reportError(it); return }
        providerTask(apply = form.activate) { key ->
            if (form.activate) {
                val tested = repository.testProvider(AIProviderTestRequest(providerId = form.editingId, config = form.request()))
                coroutineContext.ensureActive()
                if (state.value.account?.key != key || tested !is ApiResult.Success) return@providerTask tested
                mutableState.update { it.copy(testResult = tested.data) }
                if (!tested.data.ok) return@providerTask ApiResult.HttpError(502, null, "连接测试失败，请检查服务地址、模型名称和访问密钥")
            }
            val result = repository.saveProvider(form.editingId, form.request())
            coroutineContext.ensureActive()
            if (result is ApiResult.Success && state.value.account?.key == key) mutableState.update {
                it.copy(form = ProviderEditorState.from(result.data), providerFormEditing = false,
                    feedback = if (form.activate) null else "助手配置已保存，当前服务保持不变")
            }
            result
        }
    }
    fun testProvider(profile: UUID? = null) {
        val form = state.value.form
        if (profile == null) form.validationError()?.let { reportError(it); return }
        providerTask(refresh = false) { key ->
            val request = if (profile != null) AIProviderTestRequest(providerId = profile)
                else AIProviderTestRequest(providerId = form.editingId, config = form.request())
            val result = repository.testProvider(request)
            if (result is ApiResult.Success && state.value.account?.key == key) mutableState.update { it.copy(testResult = result.data) }
            result
        }
    }
    fun testAndEnableProvider() = saveProvider(state.value.form.copy(activate = true))
    fun activateProvider(id: UUID?) = providerTask(apply = true, expectedProviderId = id) { repository.activateProvider(id) }
    fun deleteProvider(id: UUID) = providerTask { key ->
        val result = repository.deleteProvider(id)
        if (result is ApiResult.Success && state.value.account?.key == key && state.value.form.editingId == id) mutableState.update { it.copy(form = ProviderEditorState()) }
        result
    }
    private fun providerTask(refresh: Boolean = true, apply: Boolean = false, expectedProviderId: UUID? = null, task: suspend (String) -> ApiResult<*>) {
        val key = state.value.account?.key ?: return
        if (busy || state.value.loading) return
        // Claim synchronously, so a double tap or an immediate send cannot race the apply operation.
        mutableState.update { it.copy(providerBusy = true, providerApplied = false, error = null, feedback = null, testResult = null) }
        providerOperation = viewModelScope.launch {
            try {
                    val result = task(key)
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (result !is ApiResult.Success) { reportError(result.failureMessage().orEmpty()); return@launch }
                    if (refresh) {
                        if (apply) mutableState.update { it.copy(capabilities = null) }
                        val profiles = repository.providers()
                        coroutineContext.ensureActive()
                        if (state.value.account?.key != key) return@launch
                        val caps = repository.capabilities()
                        coroutineContext.ensureActive()
                        if (state.value.account?.key != key) return@launch
                        mutableState.update { it.copy(providers = (profiles as? ApiResult.Success)?.data ?: it.providers,
                            capabilities = if (apply && profiles !is ApiResult.Success) null else (caps as? ApiResult.Success)?.data) }
                        if (profiles !is ApiResult.Success || caps !is ApiResult.Success) {
                            reportError("配置操作已保存，但刷新服务状态失败，请重新加载或再次启用：${profiles.failureMessage() ?: caps.failureMessage()}")
                            return@launch
                        }
                        if (apply) {
                            val expected = (result.data as? AIProviderConfigDTO)?.id ?: expectedProviderId
                            val selected = if (expected == null) profiles.data.configSource == AIProviderListResponse.ConfigSource.system_default
                                else profiles.data.items.any { it.id == expected && it.isActive }
                            if (!selected || !caps.data.enabled || !caps.data.supportsText || caps.data.activeProfileId != expected) {
                                mutableState.update { it.copy(capabilities = null, error = "尚未确认新配置生效，请重新启用或刷新后重试") }
                                return@launch
                            }
                            mutableState.update { it.copy(providerApplied = true, providerFormEditing = false, recovery = null, feedback = "助手配置已应用，可以发送消息了") }
                        }
                    }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (state.value.account?.key == key) reportError("配置操作未完成，请检查网络后重试") }
            finally { if (state.value.account?.key == key) mutableState.update { it.copy(providerBusy = false) } }
        }
    }
}

internal fun AssistantState.isBatchSafe(message: AssistantMessageDTO, proposal: AssistantActionProposal, now: java.time.Instant = java.time.Instant.now()): Boolean {
    if (proposal.status != AssistantActionProposal.Status.pending || message.role != AssistantMessageDTO.Role.assistant || (reviewedAt[proposal.id] ?: message.createdAt.toInstant()).isBefore(now.minusSeconds(300)) || message.createdAt.toInstant().isAfter(now.plusSeconds(30))) return false
    if (proposal.kind !in setOf(AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Kind.update_schedule)) return false
    if (reviewedProposal(proposal).conflicts.isNotEmpty() || reviewedProposal(proposal).createDraft?.conflicts?.isNotEmpty() == true || edits[proposal.id]?.requiresReparse == true) return false
    if (receipts[proposal.id]?.canExecute == false) return false
    if (reviewedProposal(proposal).createDraft?.suggestedAction in setOf(CaptureDraft.SuggestedAction.confirm_overlap, CaptureDraft.SuggestedAction.trigger_rescue)) return false
    if (proposal.item != null && proposal.item.userId.toString() != account?.key?.substringBefore(':')) return false
    return runCatching { reviewedProposal(proposal).confirmedCommand(); true }.getOrDefault(false)
}

internal fun AssistantState.reviewedProposal(proposal: AssistantActionProposal): AssistantActionProposal =
    edits[proposal.id]?.takeIf { proposal.status == AssistantActionProposal.Status.pending && !it.requiresReparse && proposal.kind == AssistantActionProposal.Kind.create_schedule }?.let { proposal.copy(createDraft = it.draft, conflicts = it.draft.conflicts) } ?: proposal
