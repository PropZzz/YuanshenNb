package app.shixu.feature.assistant

import app.cash.turbine.test
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.CaptureSession
import app.shixu.feature.capture.draft
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.*
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }

    @Test fun `successful rescue undo preserves snapshot audit and becomes terminal`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val snapshot = UUID.randomUUID()
        val applied = source.proposal.copy(status = AssistantActionProposal.Status.applied, kind = AssistantActionProposal.Kind.apply_rescue, appliedResourceId = snapshot)
        source.history = source.message.copy(actionProposals = listOf(applied))
        val store = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        vm.revert(source.message.id, applied); vm.confirm(source.message.id, applied); advanceUntilIdle()
        val updated = vm.state.value.messages.first().actionProposals.first()
        assertEquals(snapshot, source.revertResource)
        assertEquals(snapshot, updated.appliedResourceId)
        assertEquals(AssistantActionProposal.Status.reverted, updated.status)
        assertEquals(ReceiptPhase.REVERTED, store.get("owner", applied.id.toString())!!.phase)
        assertEquals(1, source.reverts); assertEquals(1, source.marks); assertEquals(0, source.executions)
    }

    @Test fun `batch safe update preserves original precise version and create idempotency key`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val owner = UUID.randomUUID()
        source.accounts.value = CaptureSession("$owner:1", ZoneId.of("UTC"))
        val now = OffsetDateTime.parse("2026-12-06T09:10:11.123456789Z")
        val item = ScheduleItemDTO(ScheduleCategory.routine, CognitiveLoad.low, now, 60, now.plusHours(1), Flexibility.flexible, UUID.randomUUID(), "", 10, now, ScheduleStatus.planned, "old", now, owner)
        val update = source.proposal.copy(id = UUID.randomUUID(), kind = AssistantActionProposal.Kind.update_schedule, item = item, createDraft = null, update = UpdateScheduleItemRequest(title = "new"))
        source.history = source.message.copy(actionProposals = listOf(source.proposal.copy(createDraft = source.proposal.createDraft!!.copy(allowOverlap = true)), update))
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirmBatch(source.message.id, source.history.actionProposals); advanceUntilIdle()
        assertEquals(listOf(source.proposal.id.toString(), update.id.toString()), source.executionKeys)
        assertEquals(false, (source.executionCommands[0] as AssistantCommand.Create).request.allowOverlap)
        assertEquals(now, (source.executionCommands[1] as AssistantCommand.Update).expectedUpdatedAt)
        assertEquals(false, (source.executionCommands[1] as AssistantCommand.Update).request.allowOverlap)
        assertEquals(2, vm.state.value.batch?.succeeded)
    }

    @Test fun `http408 undo is uncertain across retry`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val applied = source.proposal.copy(status = AssistantActionProposal.Status.applied, appliedResourceId = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(applied)); source.timeoutRevert = true
        val store = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        assertEquals(ReceiptPhase.REVERT_UNCERTAIN, store.get("owner", applied.id.toString())!!.phase)
        assertEquals(1, source.reverts)
    }

    @Test fun `http408 confirmation remains uncertain and cannot replay`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { timeoutExecution = true }
        val store = InMemoryActionReceiptStore()
        var vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(ReceiptPhase.UNCERTAIN, store.get("owner", source.proposal.id.toString())!!.phase)
        assertEquals(1, source.executions)

    }

    @Test fun `batch skips unsafe receipts dirty drafts rescue and expiry`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val safe2 = source.proposal.copy(id = UUID.randomUUID())
        val soft = source.proposal.copy(id = UUID.randomUUID(), createDraft = source.proposal.createDraft!!.copy(suggestedAction = CaptureDraft.SuggestedAction.confirm_overlap))
        val rescue = source.proposal.copy(id = UUID.randomUUID(), kind = AssistantActionProposal.Kind.apply_rescue)
        val instant = OffsetDateTime.now()
        val hard = source.proposal.copy(id = UUID.randomUUID(), conflicts = listOf(CaptureConflict(instant.plusHours(1), Flexibility.hard_locked, true, UUID.randomUUID(), instant, "hard")))
        val cancel = source.proposal.copy(id = UUID.randomUUID(), kind = AssistantActionProposal.Kind.cancel_schedule)
        val uncertain = source.proposal.copy(id = UUID.randomUUID())
        val dirty = source.proposal.copy(id = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(source.proposal, safe2, soft, rescue, uncertain, dirty, hard, cancel))
        val receipts = InMemoryActionReceiptStore()
        receipts.put("owner", uncertain.id.toString(), ActionReceipt(ReceiptPhase.EXECUTING))
        val vm = AssistantViewModel(source, receipts)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.editProposal(dirty) { it.copy(title = "changed") }
        vm.confirmBatch(source.message.id, source.history.actionProposals); advanceUntilIdle()
        assertEquals(listOf(source.proposal.id.toString(), safe2.id.toString()), source.executionKeys)
        assertEquals(6, vm.state.value.batch?.skipped)
        val state = vm.state.value
        assertFalse(state.isBatchSafe(source.history.copy(createdAt = OffsetDateTime.now().minusMinutes(6)), source.proposal))
    }
    @Test fun `batch rechecks every item and stops on same owner epoch switch`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val second = source.proposal.copy(id = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(source.proposal, second))
        source.executeDelay = CompletableDeferred()
        val store = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirmBatch(source.message.id, source.history.actionProposals); runCurrent()
        source.accounts.value = CaptureSession("owner:2", ZoneId.of("UTC")); runCurrent()
        source.executeDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals(1, source.executions)
        assertEquals(0, source.marks)
        assertTrue(vm.state.value.messages.isEmpty())
        assertNull(vm.state.value.batch)
        assertFalse(store.get("owner", source.proposal.id.toString())!!.canExecute)
    }
    @Test fun `batch rechecks edits before each later item`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val second = source.proposal.copy(id = UUID.randomUUID())
        val third = source.proposal.copy(id = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(source.proposal, second, third))
        source.executeDelay = CompletableDeferred()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirmBatch(source.message.id, source.history.actionProposals); runCurrent()
        vm.editProposal(second) { it.copy(title = "changed") }
        source.executeDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals(listOf(source.proposal.id.toString(), third.id.toString()), source.executionKeys)
        assertTrue(vm.state.value.proposalErrors.containsKey(second.id))
    }
    @Test fun `rescue undo and uncertain interruption never replay business`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val applied = source.proposal.copy(kind = AssistantActionProposal.Kind.apply_rescue, status = AssistantActionProposal.Status.applied, appliedResourceId = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(applied))
        source.uncertainRevert = true
        val store = InMemoryActionReceiptStore()
        var vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        assertEquals(AssistantActionProposal.Kind.apply_rescue, source.revertKind)
        assertEquals(applied.appliedResourceId, source.revertResource)
        assertEquals(ReceiptPhase.REVERT_UNCERTAIN, store.get("owner", applied.id.toString())!!.phase)
        vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        assertEquals(1, source.reverts)
        assertEquals(0, source.marks)
    }
    @Test fun `late undo after same owner epoch change cannot patch or populate new session`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val applied = source.proposal.copy(status = AssistantActionProposal.Status.applied, appliedResourceId = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(applied)); source.revertDelay = CompletableDeferred()
        val store = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, store)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); runCurrent()
        source.accounts.value = CaptureSession("owner:2", ZoneId.of("UTC")); runCurrent()
        source.revertDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals(0, source.marks)
        assertTrue(vm.state.value.receipts.isEmpty())
        assertFalse(store.get("owner", applied.id.toString())!!.canExecute)
    }
    @Test fun `new tools share readable labels in history and stream`() {
        assertEquals("读取目标与微任务", assistantToolLabel("list_planning_backlog"))
        assertEquals("读取复盘统计", assistantToolLabel("get_review_summary", "raw"))
    }

    @Test fun `batch executes sequentially isolates failure and refreshes at completion`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val second = source.proposal.copy(id = UUID.randomUUID())
        val third = source.proposal.copy(id = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(source.proposal, second, third))
        source.failExecutionKeys = setOf(second.id.toString())
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirmBatch(source.message.id, source.history.actionProposals); advanceUntilIdle()
        assertEquals(listOf(source.proposal.id.toString(), second.id.toString(), third.id.toString()), source.executionKeys)
        assertEquals(1, source.maxConcurrentExecutions)
        assertEquals(3, source.batchExecutions)
        assertEquals(2, vm.state.value.batch?.succeeded)
        assertEquals(1, vm.state.value.batch?.failed)
        assertTrue(vm.state.value.proposalErrors.containsKey(second.id))
        assertEquals(1, source.refreshes)
    }
    @Test fun `undo success persists before status retry across viewmodel recreation`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val applied = source.proposal.copy(status = AssistantActionProposal.Status.applied, appliedResourceId = UUID.randomUUID())
        source.history = source.message.copy(actionProposals = listOf(applied)); source.failMark = true
        val receipts = InMemoryActionReceiptStore()
        var vm = AssistantViewModel(source, receipts)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        assertEquals(1, source.reverts)
        assertEquals(ReceiptPhase.REVERTED_UNSYNCED, vm.state.value.receipts[applied.id]?.phase)
        source.failMark = false
        // Server accepted the PATCH but its response was lost before local acknowledgement.
        source.history = source.history.copy(actionProposals = listOf(applied.copy(status = AssistantActionProposal.Status.reverted)))
        vm = AssistantViewModel(source, receipts)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.revert(source.message.id, applied); advanceUntilIdle()
        assertEquals(1, source.reverts)
        assertEquals(ReceiptPhase.REVERTED, vm.state.value.receipts[applied.id]?.phase)
    }

    @Test fun `conversation sends generated request and never executes proposal automatically`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        vm.state.test {
            awaitItem(); advanceUntilIdle()
            vm.setText("明天开会"); vm.send(); advanceUntilIdle()
            assertEquals("明天开会", source.sent!!.text)
            assertEquals("Asia/Shanghai", source.sent!!.timezone)
            assertEquals(0, source.executions)
            assertEquals(1, vm.state.value.messages.size)
            cancelAndIgnoreRemainingEvents()
        }
    }
    @Test fun `failed proposal mark retries receipt only and never repeats successful mutation`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { failMark = true }
        val receipts = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, receipts)
        advanceUntilIdle()
        vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(1, source.executions)
        assertEquals(ReceiptPhase.APPLIED_UNSYNCED, vm.state.value.receipts[source.proposal.id]?.phase)
        source.failMark = false
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(1, source.executions)
        assertEquals(ReceiptPhase.APPLIED, vm.state.value.receipts[source.proposal.id]?.phase)
    }
    @Test fun `account switch clears conversation media and BYOK secrets`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.setText("私密会议")
        vm.updateForm { it.copy(apiKey = "key-secret") }
        vm.addMedia(app.shixu.feature.capture.CaptureMedia("image", "image/jpeg", "YWJj"))
        source.accounts.value = CaptureSession("other:2", ZoneId.of("UTC")); advanceUntilIdle()
        assertEquals("", vm.state.value.text)
        assertTrue(vm.state.value.media.isEmpty())
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("", vm.state.value.form.apiKey)
    }
    @Test fun `uncertain mutation remains blocked after history refresh`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { uncertainExecution = true }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(1, source.executions)
        assertEquals(ReceiptPhase.UNCERTAIN, vm.state.value.receipts[source.proposal.id]?.phase)
    }
    @Test fun `late assistant response cannot populate another account conversation`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { sendDelay = CompletableDeferred() }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("账户一私密信息"); vm.send(); runCurrent()
        source.accounts.value = CaptureSession("new:4", ZoneId.of("UTC")); runCurrent()
        source.sendDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals("new:4", vm.state.value.account?.key)
        assertTrue(vm.state.value.messages.isEmpty())
        assertTrue(vm.state.value.media.isEmpty())
    }
    @Test fun `recording freezes conversation and send until recording stops`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.setText("语音补充")
        vm.setRecording(true)
        vm.setText("不能替换")
        vm.selectConversation(UUID.randomUUID())
        vm.newConversation(); vm.send(); advanceUntilIdle()
        assertEquals(source.conversation.id, vm.state.value.conversationId)
        assertEquals("语音补充", vm.state.value.text)
        assertNull(source.sent)
        vm.setRecording(false); vm.send(); advanceUntilIdle()
        assertEquals("语音补充", source.sent?.text)
    }
    @Test fun `old pending proposal requires new advisory but successful unsynced receipt can sync`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { oldHistory = true }
        val receipts = InMemoryActionReceiptStore()
        val vm = AssistantViewModel(source, receipts)
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(0, source.executions)
        receipts.put("owner", source.proposal.id.toString(), ActionReceipt(ReceiptPhase.APPLIED_UNSYNCED, UUID.randomUUID().toString()))
        vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(0, source.executions)
        assertEquals(ReceiptPhase.APPLIED, vm.state.value.receipts[source.proposal.id]?.phase)
    }
    @Test fun `testing edited BYOK form preserves blank saved key while sending changed settings`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        val profile = UUID.randomUUID()
        vm.updateForm { it.copy(editingId = profile, name = "changed", baseUrl = "https://changed.example/v1", model = "different-model") }
        vm.testProvider(); advanceUntilIdle()
        assertEquals(profile, source.tested!!.providerId)
        assertEquals("https://changed.example/v1", source.tested!!.config!!.baseUrl)
        assertEquals("different-model", source.tested!!.config!!.model)
        assertNull(source.tested!!.config!!.apiKey)
    }
    @Test fun `optimistic turn immediately clears composer then restores text and media on failure`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { sendDelay = CompletableDeferred(); failSend = true }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        val attachment = app.shixu.feature.capture.CaptureMedia("image", "image/jpeg", "YWJj")
        vm.setText("明天开会"); vm.addMedia(attachment); vm.send()
        assertEquals("", vm.state.value.text)
        assertTrue(vm.state.value.media.isEmpty())
        assertEquals("明天开会", vm.state.value.pendingTurn?.text)
        assertEquals(listOf(attachment), vm.state.value.pendingTurn?.media)
        runCurrent(); source.sendDelay!!.complete(Unit); advanceUntilIdle()
        assertNull(vm.state.value.pendingTurn)
        assertEquals("明天开会", vm.state.value.text)
        assertEquals(listOf(attachment), vm.state.value.media)
        assertTrue(vm.state.value.messages.isEmpty())
    }
    @Test fun `quick prompt sends immediately and duplicate send is ignored`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { sendDelay = CompletableDeferred() }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.sendPrompt("看看今天精力"); vm.send(); runCurrent()
        assertEquals("看看今天精力", source.sent?.text)
        source.sendDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals(1, source.sendCalls)
    }
    @Test fun `cached workspace names are observed from the first account emission and clear on logout`() = runTest(dispatcher) {
        val id = UUID.randomUUID()
        val source = FakeAssistantSource().apply { workspaceNames.value = mapOf(id to "研发组") }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        assertEquals("研发组", vm.state.value.workspaceNames[id])
        source.workspaceNames.value = mapOf(id to "产品组"); advanceUntilIdle()
        assertEquals("产品组", vm.state.value.workspaceNames[id])
        source.accounts.value = null; advanceUntilIdle()
        assertTrue(vm.state.value.workspaceNames.isEmpty())
    }
    @Test fun `account switch clears pending turn and late failure cannot restore old media`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { sendDelay = CompletableDeferred(); failSend = true }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("账户一私密文字"); vm.send(); runCurrent()
        assertNotNull(vm.state.value.pendingTurn)
        source.accounts.value = CaptureSession("new:5", ZoneId.of("UTC")); runCurrent()
        source.sendDelay!!.complete(Unit); advanceUntilIdle()
        assertNull(vm.state.value.pendingTurn)
        assertEquals("", vm.state.value.text)
        assertFalse(vm.state.value.sending)
    }
}

internal class FakeAssistantSource : AssistantDataSource {
    override val accounts = MutableStateFlow<CaptureSession?>(CaptureSession("owner:1", ZoneId.of("Asia/Shanghai")))
    override val workspaceNames = MutableStateFlow<Map<UUID, String>>(emptyMap())
    val conversation = AssistantSessionDTO(OffsetDateTime.now(), UUID.randomUUID(), "对话", OffsetDateTime.now())
    val proposal = AssistantActionProposal(emptyList(), UUID.randomUUID(), AssistantActionProposal.Kind.create_schedule, AssistantActionProposal.Status.pending, "会议", createDraft = draft())
    val message = AssistantMessageDTO(listOf(proposal), emptyList(), "请确认", OffsetDateTime.now(), UUID.randomUUID(), AssistantMessageDTO.Role.assistant, conversation.id, emptyList(), "")
    var history = message
    var failExecutionKeys = emptySet<String>()
    val executionKeys = mutableListOf<String>()
    val executionCommands = mutableListOf<AssistantCommand>()
    var maxConcurrentExecutions = 0
    var concurrentExecutions = 0
    var refreshes = 0
    var reverts = 0
    var marks = 0
    var executeDelay: CompletableDeferred<Unit>? = null
    var revertDelay: CompletableDeferred<Unit>? = null
    var uncertainRevert = false
    var timeoutExecution = false
    var timeoutRevert = false
    var revertKind: AssistantActionProposal.Kind? = null
    var revertResource: UUID? = null
    override suspend fun refreshSchedules(): ApiResult<Unit> { refreshes++; return ApiResult.Success(Unit) }
    override suspend fun revert(proposal: AssistantActionProposal, resourceId: UUID, expectedUpdatedAt: String?): ApiResult<Unit> { reverts++; revertKind = proposal.kind; revertResource = resourceId; revertDelay?.let { withContext(NonCancellable) { it.await() } }; if (timeoutRevert) return ApiResult.HttpError(408, null, "timeout"); return if (uncertainRevert) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(Unit) }
    var sent: AssistantSendMessageRequest? = null
    var executions = 0
    var batchExecutions = 0
    override suspend fun executeBatch(command: AssistantCommand, key: String): ApiResult<UUID> { batchExecutions++; return execute(command, key) }
    var failMark = false
    var uncertainExecution = false
    var sendDelay: CompletableDeferred<Unit>? = null
    var oldHistory = false
    var tested: AIProviderTestRequest? = null
    var failSend = false
    var sendCalls = 0
    var stream: kotlinx.coroutines.flow.Flow<AssistantStreamEvent>? = null
    override fun streamMessage(id: UUID, request: AssistantSendMessageRequest): kotlinx.coroutines.flow.Flow<AssistantStreamEvent> {
        val events = stream ?: return super.streamMessage(id, request)
        sent = request
        return events
    }
    override suspend fun capabilities() = ApiResult.Success(AICaptureCapabilitiesResponse(AICaptureCapabilitiesResponse.ConfigSource.system_default, true, 3, 3145728, 60, 3145728, AICaptureCapabilitiesResponse.Provider.gemini, listOf("audio/mp4"), true, true, true, true))
    override suspend fun sessions() = ApiResult.Success(AssistantSessionListResponse(listOf(conversation)))
    override suspend fun createSession() = ApiResult.Success(conversation)
    override suspend fun deleteSession(id: UUID) = ApiResult.Success(Unit)
    override suspend fun messages(id: UUID) = ApiResult.Success(AssistantMessageListResponse(listOf(if (oldHistory) history.copy(createdAt = OffsetDateTime.now().minusMinutes(10)) else history)))
    override suspend fun send(id: UUID, request: AssistantSendMessageRequest): ApiResult<AssistantSendMessageResponse> { sendCalls++; sent = request; sendDelay?.let { withContext(NonCancellable) { it.await() } }; return if (failSend) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(AssistantSendMessageResponse(listOf(proposal), message, emptyList(), message.copy(role = AssistantMessageDTO.Role.user))) }
    override suspend fun mark(session: UUID, message: UUID, proposal: UUID, request: AssistantUpdateProposalRequest): ApiResult<AssistantActionProposal> { marks++; return if (failMark) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(history.actionProposals.first { it.id == proposal }.copy(status = AssistantActionProposal.Status.entries.first { it.value == request.status.value }, appliedResourceId = request.appliedResourceId ?: history.actionProposals.first { it.id == proposal }.appliedResourceId)) }
    override suspend fun execute(command: AssistantCommand, key: String): ApiResult<UUID> { executions++; executionKeys += key; executionCommands += command; concurrentExecutions++; maxConcurrentExecutions = maxOf(maxConcurrentExecutions, concurrentExecutions); executeDelay?.let { withContext(NonCancellable) { it.await() } }; yield(); concurrentExecutions--; if (timeoutExecution) return ApiResult.HttpError(408, null, "timeout"); if (key in failExecutionKeys) return ApiResult.HttpError(409, null, "精确冲突"); return if (uncertainExecution) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(UUID.randomUUID()) }
    override suspend fun providers() = ApiResult.Success(AIProviderListResponse(AIProviderListResponse.ConfigSource.system_default, emptyList(), true))
    override suspend fun saveProvider(id: UUID?, request: AIProviderConfigRequest): ApiResult<AIProviderConfigDTO> = error("unused")
    override suspend fun deleteProvider(id: UUID) = ApiResult.Success(Unit)
    override suspend fun activateProvider(id: UUID?) = ApiResult.Success(Unit)
    override suspend fun testProvider(request: AIProviderTestRequest): ApiResult<AIProviderTestResponse> { tested = request; return ApiResult.Success(AIProviderTestResponse("", 20, true, "model")) }
}
