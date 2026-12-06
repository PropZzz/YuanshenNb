package app.shixu.feature.assistant

import app.shixu.core.data.AssistantInvalidation
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.CaptureSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantRealtimeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }

    private class Source(val base: FakeAssistantSource = FakeAssistantSource()) : AssistantDataSource by base {
        override val assistantInvalidations = MutableSharedFlow<AssistantInvalidation>(extraBufferCapacity = 16)
        var sessionCalls = 0
        var messageCalls = 0
        var providerCalls = 0
        var capabilityCalls = 0
        var history = listOf(base.message)
        var sessionItems = listOf(base.conversation)
        var messageDelay: CompletableDeferred<Unit>? = null
        var providerDelay: CompletableDeferred<Unit>? = null
        override suspend fun sessions(): ApiResult<AssistantSessionListResponse> { sessionCalls++; return ApiResult.Success(AssistantSessionListResponse(sessionItems)) }
        override suspend fun messages(id: UUID): ApiResult<AssistantMessageListResponse> {
            messageCalls++; val snapshot = history
            messageDelay?.let { withContext(NonCancellable) { it.await() } }
            return ApiResult.Success(AssistantMessageListResponse(snapshot))
        }
        override suspend fun providers(): ApiResult<AIProviderListResponse> { providerCalls++; return base.providers() }
        override suspend fun capabilities(): ApiResult<AICaptureCapabilitiesResponse> { capabilityCalls++; return base.capabilities() }
        override suspend fun activateProvider(id: UUID?): ApiResult<Unit> { providerDelay?.await(); return ApiResult.Success(Unit) }
        fun event(scope: WsAssistantUpdatedPayload.Scope, session: UUID? = null, key: String = base.accounts.value!!.key) {
            assistantInvalidations.tryEmit(AssistantInvalidation(key, WsAssistantUpdatedPayload(scope, UUID.fromString(key.substringBefore(':')), session)))
        }
    }
    private fun source() = Source().apply { base.accounts.value = CaptureSession("${UUID.randomUUID()}:1", ZoneId.of("UTC")) }

    @Test fun `remote disabling voice auto send during recording is respected at synchronous release`() = runTest(dispatcher) {
        val source = source()
        source.base.preferenceData = source.base.preferenceData.copy(voiceAutoSend = true)
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setRecording(true)
        source.base.preferenceData = source.base.preferenceData.copy(voiceAutoSend = false)
        source.event(WsAssistantUpdatedPayload.Scope.preferences); runCurrent()
        vm.setRecording(false)
        vm.acceptRecordedMedia(app.shixu.feature.capture.CaptureMedia("audio", "audio/mp4", "YWJj"), source.base.accounts.value!!.key, null)
        advanceUntilIdle()
        assertEquals(0, source.base.sendCalls)
        assertFalse(vm.state.value.preferences!!.voiceAutoSend)
        assertEquals(1, vm.state.value.media.size)
    }

    @Test fun `remote applied snapshot wins over a different local pending review for calendar and undo`() = runTest(dispatcher) {
        val source = source()
        val bridge = AssistantCalendarBridge()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore(), bridge)
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle()
        vm.shiftProposal(source.base.proposal, 30); advanceUntilIdle()
        val local = vm.state.value.edits[source.base.proposal.id]!!.draft
        val actual = source.base.proposal.createDraft!!.let { it.copy(startAt = it.startAt.plusDays(2), endAt = it.endAt.plusDays(2), title = "另一设备确认的日程") }
        val applied = source.base.proposal.copy(status = AssistantActionProposal.Status.applied, appliedResourceId = UUID.randomUUID(), createDraft = actual)
        source.history = listOf(source.base.message.copy(actionProposals = listOf(applied)))
        source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id); advanceUntilIdle()
        val current = vm.state.value.messages.single().actionProposals.single()
        assertNotEquals(local.startAt, actual.startAt)
        assertEquals(actual, vm.state.value.reviewedProposal(current).createDraft)
        val token = vm.calendarToken(current)!!
        assertEquals(actual.startAt.atZoneSameInstant(vm.state.value.account!!.zone).toLocalDate(), bridge.consume(token, vm.state.value.account!!.key))
        vm.revert(source.base.message.id, current); advanceUntilIdle()
        assertEquals(actual, source.base.revertedProposal!!.createDraft)
    }

    @Test fun `leaving quick setup clears editing gate and lets cloud preferences refresh`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.updateForm { it.withPreset(ProviderPreset.GEMINI).copy(apiKey = "discard-key") }
        vm.clearProviderSecrets()
        assertFalse(vm.state.value.providerFormEditing)
        assertEquals("", vm.state.value.form.apiKey)
        source.base.preferenceData = source.base.preferenceData.copy(voiceAutoSend = true)
        source.event(WsAssistantUpdatedPayload.Scope.preferences); advanceUntilIdle()
        assertTrue(vm.state.value.preferences!!.voiceAutoSend)
    }

    @Test fun `cloud preferences and messages refresh while API form stays edited`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle()
        vm.setText("草稿"); vm.updateForm { it.copy(name = "本机编辑", apiKey = "unsaved-key") }
        source.base.preferenceData = source.base.preferenceData.copy(voiceAutoSend = true)
        source.history = listOf(source.base.message.copy(content = "远端更新"))
        source.event(WsAssistantUpdatedPayload.Scope.preferences)
        source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id)
        advanceUntilIdle()
        assertTrue(vm.state.value.preferences!!.voiceAutoSend)
        assertEquals("远端更新", vm.state.value.messages.single().content)
        assertEquals("草稿", vm.state.value.text)
        assertEquals("unsaved-key", vm.state.value.form.apiKey)
        assertEquals("本机编辑", vm.state.value.form.name)
        assertTrue(vm.state.value.providerFormEditing)
    }

    @Test fun `preferences event reloads cloud habits and voice switch without changing unsent draft`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("保留这句话")
        source.base.preferenceData = source.base.preferenceData.copy(schedulingHabits = listOf("午休不排会"), voiceAutoSend = true)
        source.event(WsAssistantUpdatedPayload.Scope.preferences); advanceUntilIdle()
        assertEquals(listOf("午休不排会"), vm.state.value.preferences!!.schedulingHabits)
        assertTrue(vm.state.value.preferences!!.voiceAutoSend)
        assertEquals("保留这句话", vm.state.value.text)
        assertNull(vm.state.value.feedback)
    }

    @Test fun `matching messages update history and session metadata without changing composer`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle(); vm.setText("未发送")
        source.history = listOf(source.base.message.copy(content = "跨端更新"))
        source.event(WsAssistantUpdatedPayload.Scope.messages, UUID.randomUUID()); advanceUntilIdle()
        assertEquals(1, source.messageCalls)
        source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id); advanceUntilIdle()
        assertEquals("跨端更新", vm.state.value.messages.single().content)
        assertEquals("未发送", vm.state.value.text)
        assertEquals(2, source.messageCalls)
        assertEquals(3, source.sessionCalls)
        assertNull(vm.state.value.feedback)
    }
    @Test fun `sessions removal clears selected history and preserves unsent input`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle(); vm.setText("保留草稿")
        source.sessionItems = emptyList(); source.event(WsAssistantUpdatedPayload.Scope.sessions); advanceUntilIdle()
        assertNull(vm.state.value.conversationId); assertTrue(vm.state.value.messages.isEmpty()); assertEquals("保留草稿", vm.state.value.text)
    }
    @Test fun `provider invalidation refreshes capabilities without changing editor`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.updateForm { it.copy(name = "本机编辑", apiKey = "unsaved-key") }
        source.event(WsAssistantUpdatedPayload.Scope.providers); advanceUntilIdle()
        assertEquals(1, source.providerCalls)
        vm.setProviderFormEditing(false); advanceUntilIdle()
        assertEquals(2, source.providerCalls); assertEquals(2, source.capabilityCalls)
        assertEquals("本机编辑", vm.state.value.form.name); assertEquals("unsaved-key", vm.state.value.form.apiKey)
    }
    @Test fun `busy provider operation coalesces repeated remote invalidations until idle`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); source.providerDelay = CompletableDeferred(); vm.activateProvider(null); runCurrent()
        repeat(5) { source.event(WsAssistantUpdatedPayload.Scope.sessions) }; runCurrent()
        assertEquals(1, source.sessionCalls)
        source.providerDelay!!.complete(Unit); advanceUntilIdle()
        assertEquals(2, source.sessionCalls)
    }
    @Test fun `sending defers messages until complete and preserves local turn state`() = runTest(dispatcher) {
        val source = source(); source.base.sendDelay = CompletableDeferred()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle(); vm.setText("发送中"); vm.send(); runCurrent()
        repeat(4) { source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id) }; runCurrent()
        assertTrue(vm.state.value.sending); assertEquals(1, source.messageCalls)
        source.base.sendDelay!!.complete(Unit); advanceUntilIdle()
        assertFalse(vm.state.value.sending); assertEquals(2, source.messageCalls)
    }
    @Test fun `executing defers refresh until business operation and receipt sync finish`() = runTest(dispatcher) {
        val source = source(); source.base.executeDelay = CompletableDeferred()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle()
        vm.confirm(source.base.message.id, source.base.proposal); runCurrent()
        source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id); runCurrent()
        assertEquals(source.base.proposal.id, vm.state.value.executing); assertEquals(1, source.messageCalls)
        source.base.executeDelay!!.complete(Unit); advanceUntilIdle()
        assertNull(vm.state.value.executing); assertEquals(2, source.messageCalls)
        assertEquals(1, source.base.executions); assertEquals(1, source.base.marks)
    }
    @Test fun `old epoch events pending work and noncancellable responses cannot affect new account`() = runTest(dispatcher) {
        val source = source(); val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.base.conversation.id); advanceUntilIdle()
        val old = source.base.accounts.value!!.key
        source.messageDelay = CompletableDeferred(); source.history = listOf(source.base.message.copy(content = "旧账户隐私"))
        source.event(WsAssistantUpdatedPayload.Scope.messages, source.base.conversation.id); runCurrent()
        source.base.accounts.value = CaptureSession("${old.substringBefore(':')}:2", ZoneId.of("UTC")); runCurrent()
        source.messageDelay!!.complete(Unit); advanceUntilIdle()
        assertTrue(vm.state.value.messages.isEmpty())
        val calls = source.providerCalls
        source.event(WsAssistantUpdatedPayload.Scope.providers, key = old); advanceUntilIdle()
        assertEquals(calls, source.providerCalls)
    }
}
