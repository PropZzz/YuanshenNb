package app.shixu.feature.capture

import app.cash.turbine.test
import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.OffsetDateTime
import java.time.ZoneId

@OptIn(ExperimentalCoroutinesApi::class)
class QuickCaptureTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() { Dispatchers.setMain(dispatcher) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun `mapping requires explicit overlap consent and preserves UTC instants`() {
        val card = CaptureCard(draft().copy(suggestedAction = CaptureDraft.SuggestedAction.confirm_overlap))
        assertFalse(card.createRequest().allowOverlap == true)
        val approved = card.copy(overlapApproved = true).createRequest()
        assertTrue(approved.allowOverlap == true)
        assertEquals(OffsetDateTime.parse("2026-12-07T01:00Z"), approved.startAt)
        assertEquals("会议", approved.title)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rescue drafts cannot bypass review by direct creation`() {
        CaptureCard(draft().copy(suggestedAction = CaptureDraft.SuggestedAction.trigger_rescue)).createRequest()
    }

    @Test fun `disabled AI retains manual entry and never invents parsed results`() = runTest(dispatcher) {
        val source = FakeCaptureSource()
        val vm = QuickCaptureViewModel(source)
        vm.state.test {
            awaitItem()
            advanceUntilIdle()
            val ready = awaitItem()
            assertFalse(ready.capabilities?.enabled == true)
            vm.setText("明天开会")
            vm.parse()
            advanceUntilIdle()
            assertEquals(0, source.parseCalls)
            assertTrue(vm.state.value.cards.isEmpty())
            vm.addManualDraft()
            assertEquals(1, vm.state.value.cards.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test fun `partial save marks successful card and prevents uncertain retry`() = runTest(dispatcher) {
        val source = FakeCaptureSource().apply { enabled = true }
        val vm = QuickCaptureViewModel(source)
        advanceUntilIdle()
        vm.setText("两场会议")
        vm.parse()
        advanceUntilIdle()
        vm.confirmSelected()
        advanceUntilIdle()
        assertEquals(CaptureSaveState.SAVED, vm.state.value.cards[0].saveState)
        assertEquals(CaptureSaveState.UNCERTAIN, vm.state.value.cards[1].saveState)
        vm.confirmSelected()
        advanceUntilIdle()
        assertEquals(2, source.createCalls)
    }

    @Test fun `session epoch change clears input attachments and drafts`() = runTest(dispatcher) {
        val source = FakeCaptureSource()
        val vm = QuickCaptureViewModel(source)
        advanceUntilIdle()
        vm.setText("私密日程")
        vm.addMedia(CaptureMedia("image", "image/jpeg", "YWJj"))
        vm.addManualDraft()
        source.sessions.value = CaptureSession("user:2", ZoneId.of("UTC"))
        advanceUntilIdle()
        assertTrue(vm.state.value.text.isEmpty())
        assertTrue(vm.state.value.media.isEmpty())
        assertTrue(vm.state.value.cards.isEmpty())
    }

    @Test fun `delayed parse cannot populate drafts after account switches`() = runTest(dispatcher) {
        val source = FakeCaptureSource().apply { enabled = true; delayed = CompletableDeferred() }
        val vm = QuickCaptureViewModel(source)
        advanceUntilIdle()
        vm.setText("账户一私密会议")
        vm.parse()
        runCurrent()
        source.sessions.value = CaptureSession("different-user:3", ZoneId.of("UTC"))
        runCurrent()
        source.delayed!!.complete(Unit)
        advanceUntilIdle()
        assertTrue(vm.state.value.cards.isEmpty())
        assertEquals("different-user:3", vm.state.value.session?.key)
    }

    @Test fun `saved and uncertain receipts survive another parse and are excluded from previous drafts`() = runTest(dispatcher) {
        val source = FakeCaptureSource().apply { enabled = true }
        val vm = QuickCaptureViewModel(source)
        advanceUntilIdle()
        vm.setText("两场会议"); vm.parse(); advanceUntilIdle()
        vm.confirmSelected(); advanceUntilIdle()
        val receiptIds = vm.state.value.cards.map { it.id }
        source.nextDrafts = listOf(draft().copy(title = "新会议"))
        vm.setText("还有一场新会议"); vm.parse(); advanceUntilIdle()
        assertTrue(source.lastRequest!!.previousDrafts.orEmpty().isEmpty())
        assertEquals(receiptIds, vm.state.value.cards.take(2).map { it.id })
        assertEquals(listOf(CaptureSaveState.SAVED, CaptureSaveState.UNCERTAIN), vm.state.value.cards.take(2).map { it.saveState })
        assertEquals(3, vm.state.value.cards.size)
    }

    @Test fun `edited AI draft requires previous-only reparse before confirmation`() = runTest(dispatcher) {
        val source = FakeCaptureSource().apply { enabled = true; nextDrafts = listOf(draft()) }
        val vm = QuickCaptureViewModel(source)
        advanceUntilIdle()
        vm.setText("会议"); vm.parse(); advanceUntilIdle()
        vm.updateCard(0) { it.copy(title = "改过的会议") }
        vm.confirmSelected(); advanceUntilIdle()
        assertEquals(0, source.createCalls)
        assertTrue(vm.state.value.cards[0].requiresReparse)
        vm.parse(); advanceUntilIdle()
        assertEquals("改过的会议", source.lastRequest!!.previousDrafts!!.single().title)
        assertEquals("", source.lastRequest!!.text)
        assertFalse(vm.state.value.cards[0].requiresReparse)
    }

    private class FakeCaptureSource : CaptureDataSource {
        override val sessions = MutableStateFlow<CaptureSession?>(CaptureSession("user:1", ZoneId.of("Asia/Shanghai")))
        var enabled = false
        var parseCalls = 0
        var createCalls = 0
        var delayed: CompletableDeferred<Unit>? = null
        var nextDrafts = listOf(draft(), draft().copy(title = "第二场"))
        var lastRequest: AICaptureParseRequest? = null
        override suspend fun capabilities() = ApiResult.Success(AICaptureCapabilitiesResponse(AICaptureCapabilitiesResponse.ConfigSource.none, enabled, 3, 3145728, 60, 3145728, AICaptureCapabilitiesResponse.Provider.disabled, if (enabled) listOf("audio/mp4") else emptyList(), enabled, enabled, enabled, false))
        override suspend fun parse(request: AICaptureParseRequest): ApiResult<AICaptureParseResponse> {
            parseCalls++
            lastRequest = request
            delayed?.let { withContext(NonCancellable) { it.await() } }
            return ApiResult.Success(AICaptureParseResponse(nextDrafts, "", emptyList()))
        }
        override suspend fun create(request: CreateScheduleItemRequest): ApiResult<Unit> {
            createCalls++
            return if (createCalls == 1) ApiResult.Success(Unit) else ApiResult.NetworkError(java.io.IOException("offline"), true)
        }
    }
}

internal fun draft() = CaptureDraft(
    category = ScheduleCategory.meeting, cognitiveLoad = CognitiveLoad.medium, conflicts = emptyList(),
    endAt = OffsetDateTime.parse("2026-12-07T10:00+08:00"), flexibility = Flexibility.hard_locked,
    missingFields = emptyList(), startAt = OffsetDateTime.parse("2026-12-07T09:00+08:00"),
    suggestedAction = CaptureDraft.SuggestedAction.create_direct, title = "会议",
)
