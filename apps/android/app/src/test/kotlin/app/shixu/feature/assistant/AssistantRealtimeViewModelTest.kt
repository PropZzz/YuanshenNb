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
