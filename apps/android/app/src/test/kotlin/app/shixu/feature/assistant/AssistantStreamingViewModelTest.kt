package app.shixu.feature.assistant

import app.shixu.core.network.generated.models.*
import app.shixu.feature.capture.CaptureMedia
import app.shixu.feature.capture.CaptureSession
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantStreamingViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }
    private fun event(type: AssistantStreamEvent.Type, payload: AssistantStreamPayload) = AssistantStreamEvent(payload, type)
    private val context = AssistantUIContext(activeRoute = "calendar", focusedDay = LocalDate.of(2026, 12, 8), selectedItemId = UUID.randomUUID(), selectedItemTitle = "算法", activeWorkspaceId = UUID.randomUUID())

    @Test fun `transcript tools and deltas render without persisting a partial proposal`() = runTest(dispatcher) {
        val finish = CompletableDeferred<Unit>()
        val source = FakeAssistantSource()
        val trace = AssistantToolTrace(120, "list_schedules", true, "找到两个日程")
        source.stream = flow {
            emit(event(AssistantStreamEvent.Type.transcript, AssistantStreamPayload(text = "语音转写")))
            emit(event(AssistantStreamEvent.Type.tool_start, AssistantStreamPayload(name = trace.name, label = "正在查询日程…")))
            emit(event(AssistantStreamEvent.Type.delta, AssistantStreamPayload(content = "今天")))
            emit(event(AssistantStreamEvent.Type.tool_done, AssistantStreamPayload(trace = trace)))
            emit(event(AssistantStreamEvent.Type.delta, AssistantStreamPayload(content = "适合专注")))
            finish.await()
            emit(event(AssistantStreamEvent.Type.done, AssistantStreamPayload(response = AssistantSendMessageResponse(listOf(source.proposal), source.message, listOf(trace), source.message.copy(id = UUID.randomUUID(), role = AssistantMessageDTO.Role.user)))))
        }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.configure(context, "查询", false); vm.send(); runCurrent()
        assertEquals(context, source.sent?.uiContext)
        assertEquals("语音转写", vm.state.value.streamingTranscript)
        assertEquals("今天适合专注", vm.state.value.streamingContent)
        assertEquals(trace, vm.state.value.liveTools.single().trace)
        assertTrue(vm.state.value.messages.isEmpty())
        finish.complete(Unit); advanceUntilIdle()
        assertEquals(2, vm.state.value.messages.size)
        assertFalse(vm.state.value.sending)
        assertEquals("", vm.state.value.streamingContent)
        assertTrue(vm.state.value.liveTools.isEmpty())
    }
    @Test fun `stop cancels stream restores composer and media and directs history reconciliation`() = runTest(dispatcher) {
        var cancelled = false
        val source = FakeAssistantSource().apply { stream = flow { try { emit(event(AssistantStreamEvent.Type.delta, AssistantStreamPayload(content = "部分"))); awaitCancellation() } finally { cancelled = true } } }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        val media = CaptureMedia("image", "image/jpeg", "YWJj")
        advanceUntilIdle(); vm.setText("安排日程"); vm.addMedia(media); vm.send(); runCurrent(); vm.stopGeneration(); runCurrent()
        assertTrue(cancelled)
        assertEquals("安排日程", vm.state.value.text)
        assertEquals(listOf(media), vm.state.value.media)
        assertNull(vm.state.value.pendingTurn)
        assertFalse(vm.state.value.sending)
        assertEquals("", vm.state.value.streamingContent)
        assertTrue(vm.state.value.messages.isEmpty())
        assertTrue(vm.state.value.feedback.orEmpty().contains("历史"))
    }
    @Test fun `connection failure after delta restores pending turn without automatic replay`() = runTest(dispatcher) {
        var streams = 0
        val source = FakeAssistantSource().apply { stream = flow { streams++; emit(event(AssistantStreamEvent.Type.delta, AssistantStreamPayload(content = "部分"))); throw IOException("断开") } }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("查询"); vm.send(); advanceUntilIdle()
        assertEquals(1, streams)
        assertEquals("查询", vm.state.value.text)
        assertTrue(vm.state.value.error.orEmpty().contains("对话记录"))
        assertEquals(AssistantRecovery.RETRY, vm.state.value.recovery)
        assertTrue(vm.state.value.messages.isEmpty())
        assertEquals("", vm.state.value.streamingContent)
    }
    @Test fun `initial prompt auto sends once and clearing chip removes context from next request`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.configure(context, "请帮我减负", true); advanceUntilIdle()
        assertEquals(1, source.sendCalls)
        assertEquals(context, source.sent?.uiContext)
        vm.clearContext(); vm.sendPrompt("继续"); advanceUntilIdle()
        assertNull(source.sent?.uiContext)
        assertEquals(2, source.sendCalls)
    }
    @Test fun `account epoch switch clears live state context and cannot restore old pending media`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { stream = flow { emit(event(AssistantStreamEvent.Type.delta, AssistantStreamPayload(content = "私密"))); awaitCancellation() } }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.configure(context, "旧账户", true); runCurrent()
        source.accounts.value = CaptureSession("owner:2", ZoneId.of("UTC")); advanceUntilIdle()
        assertNull(vm.state.value.uiContext)
        assertNull(vm.state.value.pendingTurn)
        assertEquals("", vm.state.value.streamingContent)
        assertTrue(vm.state.value.liveTools.isEmpty())
        assertEquals("", vm.state.value.text)
        assertTrue(vm.state.value.messages.isEmpty())
    }
    @Test fun `reconcile history preserves restored composer and does not resend ambiguous turn`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { stream = flow { throw IOException("断开") } }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        val media = CaptureMedia("image", "image/jpeg", "YWJj")
        advanceUntilIdle(); vm.setText("查询"); vm.addMedia(media); vm.send(); advanceUntilIdle()
        vm.reconcileHistory(); advanceUntilIdle()
        assertEquals(listOf(source.message), vm.state.value.messages)
        assertEquals("查询", vm.state.value.text)
        assertEquals(listOf(media), vm.state.value.media)
        assertEquals(0, source.sendCalls)
        assertFalse(vm.state.value.loading)
    }
}
