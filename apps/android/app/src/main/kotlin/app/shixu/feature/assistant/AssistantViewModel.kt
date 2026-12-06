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

data class PendingAssistantTurn(val id: String, val text: String, val media: List<CaptureMedia>)
data class AssistantLiveTool(val name: String, val label: String, val trace: AssistantToolTrace? = null)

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
    val sending: Boolean = false,
    val executing: UUID? = null,
    val batch: AssistantBatchProgress? = null,
    val proposalErrors: Map<UUID, String> = emptyMap(),
    val receipts: Map<UUID, ActionReceipt> = emptyMap(),
    val error: String? = null,
    val feedback: String? = null,
    val providers: AIProviderListResponse? = null,
    val form: ProviderEditorState = ProviderEditorState(),
    val providerBusy: Boolean = false,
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
class AssistantViewModel @Inject constructor(private val repository: AssistantDataSource, private val receipts: ActionReceiptStore) : ViewModel() {
    private val mutableState = MutableStateFlow(AssistantState())
    val state = mutableState.asStateFlow()
    private var operation: Job? = null
    private var providerOperation: Job? = null
    private var actionOperation: Job? = null
    private var workspaceObservation: Job? = null
    private var remoteRefresh: Job? = null
    private var pendingSessions = false
    private var pendingProviders = false
    private val pendingMessages = mutableSetOf<UUID>()
    fun setProviderFormEditing(editing: Boolean) { mutableState.update { it.copy(providerFormEditing = editing) } }
    private val busy get() = state.value.sending || state.value.executing != null || state.value.batch?.running == true || state.value.recording
    fun setRecording(recording: Boolean) { mutableState.update { it.copy(recording = recording) } }
    fun configure(context: AssistantUIContext?, initialPrompt: String? = null, autoSend: Boolean = false) {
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
    fun sendPrompt(text: String) { if (!busy && !state.value.loading && state.value.capabilities?.enabled == true) { setText(text); send() } }
    init {
        viewModelScope.launch { repository.accounts.distinctUntilChanged().collect { account ->
            if (state.value.account?.key != account?.key || state.value.loading) {
                operation?.cancel(); providerOperation?.cancel(); actionOperation?.cancel(); workspaceObservation?.cancel(); remoteRefresh?.cancel()
                pendingSessions = false; pendingProviders = false; pendingMessages.clear()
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
            }
            flushRemoteRefresh()
        } }
        viewModelScope.launch { state.collect { flushRemoteRefresh() } }
    }
    private fun remoteRefreshBlocked() = busy || state.value.loading || state.value.providerBusy || state.value.providerFormEditing
    private fun flushRemoteRefresh() {
        val key = state.value.account?.key ?: return
        if (remoteRefreshBlocked() || remoteRefresh?.isActive == true || (!pendingSessions && !pendingProviders && pendingMessages.isEmpty())) return
        val sessions = pendingSessions; val providers = pendingProviders
        val conversation = state.value.conversationId
        val messages = conversation != null && conversation in pendingMessages
        pendingSessions = false; pendingProviders = false; pendingMessages.clear()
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
                if (providers) {
                    val profiles = repository.providers()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    val capabilities = repository.capabilities()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != key) return@launch
                    if (remoteRefreshBlocked()) pendingProviders = true
                    else mutableState.update { it.copy(providers = (profiles as? ApiResult.Success)?.data ?: it.providers, capabilities = (capabilities as? ApiResult.Success)?.data ?: it.capabilities) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Remote invalidation is silent; explicit refresh retains its error UI. */ }
            finally {
                if (state.value.account?.key == key) { remoteRefresh = null; flushRemoteRefresh() }
            }
        }
    }
    private fun current(key: String, conversation: UUID? = state.value.conversationId) = state.value.account?.key == key && state.value.conversationId == conversation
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
            mutableState.update { it.copy(loading = false,
                capabilities = (capabilities as? ApiResult.Success)?.data,
                conversations = (sessions as? ApiResult.Success)?.data?.items ?: it.conversations,
                providers = (providers as? ApiResult.Success)?.data ?: it.providers,
                error = sessions.failureMessage() ?: providers.failureMessage() ?: capabilities.failureMessage()) }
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
            if (result is ApiResult.Success) mutableState.update { it.copy(loading = false, conversations = listOf(result.data) + it.conversations.filterNot { row -> row.id == result.data.id }, conversationId = result.data.id, messages = emptyList(), edits = emptyMap(), receipts = emptyMap(), text = "", media = emptyList()) }
            else mutableState.update { it.copy(loading = false, error = result.failureMessage()) }
        }
    }
    fun selectConversation(id: UUID) {
        val key = state.value.account?.key ?: return
        if (busy) return
        operation?.cancel()
        mutableState.update { it.copy(conversationId = id, messages = emptyList(), edits = emptyMap(), receipts = emptyMap(), loading = true, error = null, text = "", media = emptyList()) }
        operation = viewModelScope.launch {
            val result = repository.messages(id)
            if (!current(key, id)) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(loading = false, messages = result.data.items, receipts = receiptMap(key, result.data.items)) }
            else mutableState.update { it.copy(loading = false, error = result.failureMessage()) }
        }
    }
    fun deleteConversation() {
        val snapshot = state.value
        val key = snapshot.account?.key ?: return
        val id = snapshot.conversationId ?: return
        if (busy) return
        operation = viewModelScope.launch {
            val result = repository.deleteSession(id)
            if (!current(key, id)) return@launch
            if (result is ApiResult.Success) mutableState.update { it.copy(conversationId = null, messages = emptyList(), edits = emptyMap(), receipts = emptyMap(), conversations = it.conversations.filterNot { row -> row.id == id }, text = "", media = emptyList(), feedback = "对话已删除") }
            else reportError(result.failureMessage().orEmpty())
        }
    }
    fun addMedia(media: CaptureMedia) {
        val s = state.value
        if (busy || s.account == null) return
        if (s.media.size >= 3 || s.media.sumOf { it.dataBase64.length } + media.dataBase64.length > 5_800_000) { reportError("附件超过数量或总大小限制，请减少附件"); return }
        mutableState.update { it.copy(media = it.media + media, error = null) }
    }
    fun removeMedia(index: Int) { if (!busy) mutableState.update { it.copy(media = it.media.filterIndexed { idx, _ -> idx != index }) } }
    fun send() {
        val snapshot = state.value
        val account = snapshot.account ?: return
        val caps = snapshot.capabilities
        if (busy || snapshot.loading) return
        if (caps?.enabled != true) { reportError("请先配置并启用模型 API，或切换手动录入"); return }
        if (snapshot.text.isBlank() && snapshot.media.isEmpty()) return
        if (snapshot.media.any { it.kind == "image" && !caps.supportsImage || it.kind == "audio" && (!caps.supportsAudio || it.mimeType !in caps.supportedAudioMimeTypes) }) { reportError("当前模型不支持部分附件，请移除或更换配置"); return }
        val pending = PendingAssistantTurn(UUID.randomUUID().toString(), snapshot.text, snapshot.media)
        mutableState.update { it.copy(sending = true, pendingTurn = pending, text = "", media = emptyList(), error = null, feedback = null, streamingTranscript = "", liveTools = emptyList(), streamingContent = "") }
        operation = viewModelScope.launch {
            var id = snapshot.conversationId
            try {
                if (id == null) {
                    val created = repository.createSession()
                    coroutineContext.ensureActive()
                    if (state.value.account?.key != account.key) return@launch
                    if (state.value.pendingTurn?.id != pending.id) return@launch
                    if (created !is ApiResult.Success) { restoreTurn(pending, created.failureMessage()); return@launch }
                    id = created.data.id
                    mutableState.update { it.copy(conversationId = id, conversations = listOf(created.data) + it.conversations) }
                }
                val request = AssistantSendMessageRequest(clientNow = OffsetDateTime.now(account.zone), timezone = account.zone.id, text = snapshot.text,
                    attachments = snapshot.media.map { CaptureAttachment(it.dataBase64, CaptureAttachment.Kind.entries.first { e -> e.value == it.kind }, CaptureAttachment.MimeType.entries.first { e -> e.value == it.mimeType }) }, uiContext = snapshot.uiContext)
                var completed = false
                repository.streamMessage(id, request).collect { event ->
                    if (!current(account.key, id) || state.value.pendingTurn?.id != pending.id || completed) return@collect
                    val payload = event.payload
                    when (event.type) {
                        AssistantStreamEvent.Type.transcript -> mutableState.update { it.copy(streamingTranscript = payload.text.orEmpty()) }
                        AssistantStreamEvent.Type.tool_start -> mutableState.update { it.copy(liveTools = it.liveTools + AssistantLiveTool(payload.name.orEmpty(), payload.label.orEmpty())) }
                        AssistantStreamEvent.Type.tool_done -> payload.trace?.let { trace -> mutableState.update { state ->
                            val index = state.liveTools.indexOfLast { it.name == trace.name && it.trace == null }
                            state.copy(liveTools = if (index < 0) state.liveTools + AssistantLiveTool(trace.name, trace.name, trace) else state.liveTools.mapIndexed { i, tool -> if (i == index) tool.copy(trace = trace) else tool })
                        } }
                        AssistantStreamEvent.Type.delta -> {
                            val content = state.value.streamingContent + payload.content.orEmpty()
                            if (content.length > 64_000) throw IOException("助手回复超过长度限制")
                            mutableState.update { it.copy(streamingContent = content) }
                        }
                        AssistantStreamEvent.Type.error -> throw IOException(ErrorMessageMapper.messageFor(ErrorCode.entries.firstOrNull { it.value == payload.code }, payload.message))
                        AssistantStreamEvent.Type.done -> {
                            val result = payload.response ?: throw IOException("助手缺少完整结果")
                            if (result.userMessage.sessionId != id || result.assistantMessage.sessionId != id || result.userMessage.role != AssistantMessageDTO.Role.user || result.assistantMessage.role != AssistantMessageDTO.Role.assistant) throw IOException("助手结果与当前对话不一致")
                            val messages = (state.value.messages + result.userMessage + result.assistantMessage).distinctBy { it.id }
                            completed = true
                            mutableState.update { it.copy(sending = false, pendingTurn = null, text = "", media = emptyList(), messages = messages, receipts = receiptMap(account.key, messages), streamingTranscript = "", liveTools = emptyList(), streamingContent = "") }
                        }
                    }
                }
                if (!completed) throw IOException("流式连接提前结束")
                if (current(account.key, id)) {
                    val sessions = repository.sessions()
                    if (current(account.key, id) && sessions is ApiResult.Success) mutableState.update { it.copy(conversations = sessions.data.items) }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) {
                if (state.value.account?.key == account.key && state.value.pendingTurn?.id == pending.id) {
                    val message = (error as? AssistantStreamException)?.failure?.failureMessage() ?: error.message ?: "流式连接失败"
                    restoreTurn(pending, "$message。请刷新或打开对话历史核对结果后再发送。")
                }
            }
        }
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
                if (performConfirmation(key, session, message, latest, overlap, strategy)) mutableState.update { it.copy(feedback = "已确认执行，日历缓存与提醒已刷新") }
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
        val createdAt = snapshot.messages.firstOrNull { it.id == message }?.createdAt
        if (receipt?.canMarkApplied != true && (createdAt == null || createdAt.toInstant().isBefore(java.time.Instant.now().minusSeconds(300)))) return actionError(proposal.id, "该提案超过 5 分钟，请让助手重新核对后再确认")
        if (receipt != null && !receipt.canExecute && !receipt.canMarkApplied) return actionError(proposal.id, "该提案已执行或结果待核对，已阻止重复操作")
        if (proposal.item != null && proposal.item.userId.toString() != key.substringBefore(':')) return actionError(proposal.id, "日程不属于当前账户")
        try {
            if (receipt?.canMarkApplied != true) {
                val command = proposal.confirmedCommand(overlap, strategy)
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
                return actionError(proposal.id, "业务操作已成功，对话回执同步失败。再次点击仅重试回执同步，不会重复执行。")
            }
            if (!storeReceipt(key, proposal.id, requireNotNull(receipt).copy(phase = ReceiptPhase.APPLIED))) {
                return false
            }
            replaceProposal(message, marked.data)
            mutableState.update { it.copy(proposalErrors = it.proposalErrors - proposal.id) }
            return true
        } catch (cancel: CancellationException) { throw cancel }
        catch (error: Exception) { return if (current(key, session)) actionError(proposal.id, error.message ?: "执行失败，请核对日历与回执") else false }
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
            actionError(latest.id, "撤销结果待核对或尚未同步，已阻止重复业务操作"); return
        }
        mutableState.update { it.copy(executing = latest.id, error = null) }
        actionOperation = viewModelScope.launch {
            try {
                var receipt = previous ?: ActionReceipt(ReceiptPhase.APPLIED, resource.toString())
                if (!receipt.canMarkReverted) {
                    if (!storeReceipt(key, latest.id, receipt.copy(phase = ReceiptPhase.REVERTING))) return@launch
                    val result = repository.revert(latest, resource, receipt.expectedUpdatedAt)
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
                } else actionError(latest.id, "业务已撤销，状态同步失败；仅重试撤销状态同步不会重复撤销。")
                val refreshed = repository.refreshSchedules()
                coroutineContext.ensureActive()
                if (current(key, session) && refreshed !is ApiResult.Success) actionError(latest.id, "撤销已保存，日历与提醒刷新失败，请稍后刷新。")
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (current(key, session)) actionError(latest.id, error.message ?: "撤销未完成，请核对日历与回执") }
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
    private fun replaceProposal(message: UUID, proposal: AssistantActionProposal) { mutableState.update { it.copy(messages = it.messages.map { row -> if (row.id != message) row else row.copy(actionProposals = row.actionProposals.map { p -> if (p.id == proposal.id) proposal else p }) }) } }
    fun editProposal(proposal: AssistantActionProposal, update: (CaptureCard) -> CaptureCard) {
        val card = state.value.edits[proposal.id] ?: proposal.createDraft?.let(::CaptureCard) ?: return
        mutableState.update { it.copy(edits = it.edits + (proposal.id to update(card))) }
    }
    fun requestRevision(proposal: AssistantActionProposal) {
        val card = state.value.edits[proposal.id] ?: return
        try { setText("请重新核对以下日程修改并生成新的待确认提案（旧提案请勿执行）：${ShixuJson.json.encodeToString(card.previousDraft())}"); send() }
        catch (_: Exception) { reportError("请填写标题及包含时区的有效起止时间") }
    }
    fun refreshProposal(proposal: AssistantActionProposal) {
        setText("请根据当前日程、精力和团队状态重新核对并生成此提案的新方案：${proposal.summary}")
        send()
    }
    fun updateForm(update: (ProviderEditorState) -> ProviderEditorState) { if (!state.value.providerBusy) mutableState.update { it.copy(form = update(it.form), providerFormEditing = true, testResult = null, error = null) } }
    fun editProvider(profile: AIProviderConfigDTO?) { updateForm { if (profile == null) ProviderEditorState() else ProviderEditorState.from(profile) } }
    fun clearProviderSecrets() { mutableState.update { it.copy(form = it.form.copy(apiKey = "", asrApiKey = "")) } }
    fun saveProvider() {
        val form = state.value.form
        form.validationError()?.let { reportError(it); return }
        providerTask { key ->
            val result = repository.saveProvider(form.editingId, form.request())
            if (result is ApiResult.Success && state.value.account?.key == key) mutableState.update { it.copy(form = ProviderEditorState.from(result.data), feedback = "API 配置已保存，密钥只显示脱敏掩码") }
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
    fun activateProvider(id: UUID?) = providerTask { repository.activateProvider(id) }
    fun deleteProvider(id: UUID) = providerTask { key ->
        val result = repository.deleteProvider(id)
        if (result is ApiResult.Success && state.value.account?.key == key && state.value.form.editingId == id) mutableState.update { it.copy(form = ProviderEditorState()) }
        result
    }
    private fun providerTask(refresh: Boolean = true, task: suspend (String) -> ApiResult<*>) {
        val key = state.value.account?.key ?: return
        if (state.value.providerBusy || busy) return
        providerOperation = viewModelScope.launch {
            mutableState.update { it.copy(providerBusy = true, error = null, testResult = null) }
            try {
                    val result = task(key)
                    if (state.value.account?.key != key) return@launch
                    if (result !is ApiResult.Success) reportError(result.failureMessage().orEmpty())
                    if (refresh && result is ApiResult.Success) {
                        val profiles = repository.providers()
                        val caps = repository.capabilities()
                        if (state.value.account?.key != key) return@launch
                        mutableState.update { it.copy(providers = (profiles as? ApiResult.Success)?.data ?: it.providers, capabilities = (caps as? ApiResult.Success)?.data ?: it.capabilities) }
                    }
            } catch (cancel: CancellationException) { throw cancel }
            catch (error: Exception) { if (state.value.account?.key == key) reportError(error.message ?: "配置操作失败") }
            finally { if (state.value.account?.key == key) mutableState.update { it.copy(providerBusy = false) } }
        }
    }
}

internal fun AssistantState.isBatchSafe(message: AssistantMessageDTO, proposal: AssistantActionProposal, now: java.time.Instant = java.time.Instant.now()): Boolean {
    if (proposal.status != AssistantActionProposal.Status.pending || message.role != AssistantMessageDTO.Role.assistant || message.createdAt.toInstant().isBefore(now.minusSeconds(300)) || message.createdAt.toInstant().isAfter(now.plusSeconds(30))) return false
    if (proposal.kind !in setOf(AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Kind.update_schedule)) return false
    if (proposal.conflicts.isNotEmpty() || proposal.createDraft?.conflicts?.isNotEmpty() == true || edits[proposal.id]?.requiresReparse == true) return false
    if (receipts[proposal.id]?.canExecute == false) return false
    if (proposal.createDraft?.suggestedAction in setOf(CaptureDraft.SuggestedAction.confirm_overlap, CaptureDraft.SuggestedAction.trigger_rescue)) return false
    if (proposal.item != null && proposal.item.userId.toString() != account?.key?.substringBefore(':')) return false
    return runCatching { proposal.confirmedCommand(); true }.getOrDefault(false)
}
