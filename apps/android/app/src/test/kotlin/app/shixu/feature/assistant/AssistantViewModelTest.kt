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

    @Test fun `scheduling requires local setup and cannot fall back to server`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.switchConnection(true)
        vm.scheduleDirect(true)
        assertFalse(vm.state.value.scheduling)
        vm.localChat.key = "test-key"
        vm.localChat.editing = false
        vm.scheduleDirect(true)
        assertTrue(vm.activeCapabilities(vm.state.value)?.enabled == true)
        vm.configure(null, "query calendar", true)
        advanceUntilIdle()
        assertEquals(0, source.sendCalls)
        assertEquals("query calendar", vm.state.value.text)
        vm.switchConnection(false)
        assertFalse(vm.state.value.direct)
        vm.switchConnection(true)
        assertTrue(vm.state.value.scheduling)
        source.accounts.value = CaptureSession("other:2", ZoneId.of("UTC"))
        advanceUntilIdle()
        assertFalse(vm.state.value.scheduling)
        assertEquals("", vm.localChat.key)
    }

    @Test fun `direct chat never auto sends a server turn and expires with the account`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.switchConnection(true)
        vm.localChat.key = "local-only"
        vm.configure(null, "local draft", true)
        vm.send()
        advanceUntilIdle()
        assertTrue(vm.state.value.direct)
        assertEquals("local draft", vm.localChat.draft)
        assertEquals(0, source.sendCalls)
        vm.switchConnection(false)
        assertFalse(vm.state.value.direct)
        assertNotEquals("local draft", vm.state.value.text)
        vm.switchConnection(true)
        val old = vm.localChat
        source.accounts.value = CaptureSession("other:2", ZoneId.of("UTC"))
        advanceUntilIdle()
        assertFalse(vm.state.value.direct)
        assertTrue(old.key.isEmpty())
        assertTrue(vm.localChat.draft.isEmpty())
    }

    @Test fun `unconfigured assistant keeps draft and directs user to setup without sending`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { assistantEnabled = false }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("帮我安排今天"); vm.send(); advanceUntilIdle()
        assertEquals("帮我安排今天", vm.state.value.text)
        assertEquals("请先完成助手设置，或改用手动新建日程", vm.state.value.error)
        assertEquals(0, source.sendCalls)
        assertFalse(vm.state.value.sending)
    }

    @Test fun `first message session creation failure offers gentle retry and keeps pending input`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { failCreate = true }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("第一次安排"); vm.send(); advanceUntilIdle()
        assertEquals(AssistantRecovery.RETRY, vm.state.value.recovery)
        assertTrue(vm.state.value.error.orEmpty().contains("没连上"))
        assertEquals("第一次安排", vm.state.value.text)
        assertEquals(0, source.sendCalls)
        assertFalse(vm.state.value.sending)
    }

    @Test fun `session request rejection shows actual error without blaming the configured model`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply {
            createFailure = ApiResult.HttpError(400, null, "请求体必须是 JSON 对象")
        }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.setText("你好"); vm.send(); advanceUntilIdle()
        assertTrue(vm.state.value.error.orEmpty().contains("请求体必须是 JSON 对象"))
        assertTrue(vm.state.value.error.orEmpty().contains("HTTP 400"))
        assertEquals(AssistantRecovery.RETRY, vm.state.value.recovery)
        assertEquals("你好", vm.state.value.text)
        assertEquals(0, source.sendCalls)
        assertFalse(vm.state.value.sending)
    }

    @Test fun `quick setup tests key before enabling and clears transient secret after save`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.updateForm { it.withPreset(ProviderPreset.GEMINI).copy(apiKey = "private-key") }
        vm.testAndEnableProvider(); advanceUntilIdle()
        assertEquals("private-key", source.tested!!.config!!.apiKey)
        assertEquals(true, source.savedProvider!!.activate)
        assertEquals("", vm.state.value.form.apiKey)
        assertFalse(vm.state.value.providerBusy)
        assertEquals(0, source.executions)
    }

    @Test fun `quick setup never saves an unverified key`() = runTest(dispatcher) {
        val source = FakeAssistantSource().apply { providerTestOk = false }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.updateForm { it.withPreset(ProviderPreset.OPENAI).copy(apiKey = "invalid-key") }
        vm.testAndEnableProvider(); advanceUntilIdle()
        assertNull(source.savedProvider)
        assertEquals("invalid-key", vm.state.value.form.apiKey)
        assertNotNull(vm.state.value.error)
    }

    @Test fun `reviewed draft is the one confirmed and hard conflicts still block business writes`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.shiftProposal(source.proposal, 60); advanceUntilIdle()
        val shifted = vm.state.value.edits[source.proposal.id]!!.draft
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        val actual = source.executionCommands.single() as AssistantCommand.Create
        assertEquals(shifted.startAt, actual.request.startAt)
        assertEquals(shifted.endAt, actual.request.endAt)
        assertEquals(1, source.executions)
        assertEquals(source.proposal.id.toString(), source.executionKeys.single())
    }

    @Test fun `hard conflict from shortcut recheck disables confirmation`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val start = source.proposal.createDraft!!.startAt.plusMinutes(30)
        source.reviewConflicts = listOf(CaptureConflict(start.plusHours(1), Flexibility.hard_locked, true, UUID.randomUUID(), start, "不可覆盖"))
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.shiftProposal(source.proposal, 30); advanceUntilIdle()
        vm.confirm(source.message.id, source.proposal); advanceUntilIdle()
        assertEquals(0, source.executions)
        assertTrue(vm.state.value.proposalErrors[source.proposal.id].orEmpty().contains("时间冲突"))
    }

    @Test fun `preferences load save and auto send recorded audio once in current conversation`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.savePreferences(listOf("午休不排会"), true); advanceUntilIdle()
        assertEquals(listOf("午休不排会"), vm.state.value.preferences!!.schedulingHabits)
        assertTrue(source.savedPreferences!!.voiceAutoSend)
        vm.acceptRecordedMedia(app.shixu.feature.capture.CaptureMedia("audio", "audio/mp4", "YWJj"), "owner:1", source.conversation.id)
        advanceUntilIdle()
        assertEquals(1, source.sendCalls)
        assertEquals(CaptureAttachment.Kind.audio, source.sent!!.attachments!!.single().kind)
        assertEquals(0, source.executions)
    }

    @Test fun `preference validation and rename preserve current draft and selected conversation`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.setText("尚未发送")
        vm.savePreferences(List(9) { "习惯" }, false); advanceUntilIdle()
        assertNull(source.savedPreferences)
        vm.savePreferences(listOf("习".repeat(81)), false); advanceUntilIdle()
        assertNull(source.savedPreferences)
        vm.renameConversation(source.conversation.id, "午休安排"); advanceUntilIdle()
        assertEquals("午休安排", vm.state.value.conversations.single().title)
        assertEquals(source.conversation.id, vm.state.value.conversationId)
        assertEquals("尚未发送", vm.state.value.text)
        vm.activateProvider(source.conversation.id); advanceUntilIdle()
        assertEquals(source.conversation.id, source.activated)
        vm.activateProvider(null); advanceUntilIdle()
        assertNull(source.activated)
    }

    @Test fun `quick offset moves both endpoints and requests authoritative review without executing`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.selectConversation(source.conversation.id); advanceUntilIdle()
        vm.shiftProposal(source.proposal, 30)
        advanceUntilIdle()
        val edited = vm.state.value.edits[source.proposal.id]!!
        assertEquals(source.proposal.createDraft!!.startAt.plusMinutes(30).toInstant(), OffsetDateTime.parse(edited.start).toInstant())
        assertEquals(source.proposal.createDraft!!.endAt.plusMinutes(30).toInstant(), OffsetDateTime.parse(edited.end).toInstant())
        assertFalse(edited.requiresReparse)
        assertEquals(edited.draft.startAt, source.reviewed!!.previousDrafts!!.single().startAt)
        assertNull(source.sent)
        assertEquals(0, source.executions)
    }

    @Test fun `recorded audio waits for explicit send when auto send is disabled and rejects stale owner`() = runTest(dispatcher) {
        val source = FakeAssistantSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.acceptRecordedMedia(app.shixu.feature.capture.CaptureMedia("audio", "audio/mp4", "YWJj"), "owner:1", null)
        advanceUntilIdle()
        assertEquals(1, vm.state.value.media.size)
        assertNull(source.sent)
        vm.acceptRecordedMedia(app.shixu.feature.capture.CaptureMedia("audio", "audio/mp4", "YWJj"), "other:1", null)
        assertEquals(1, vm.state.value.media.size)
    }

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
            assertEquals(listOf(AssistantMessageDTO.Role.user, AssistantMessageDTO.Role.assistant), vm.state.value.messages.map { it.role })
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
        assertEquals(AssistantRecovery.RETRY, vm.state.value.recovery)
        assertTrue(vm.state.value.error.orEmpty().contains("没连上"))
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
    var revertedProposal: AssistantActionProposal? = null
    var marks = 0
    var executeDelay: CompletableDeferred<Unit>? = null
    var revertDelay: CompletableDeferred<Unit>? = null
    var uncertainRevert = false
    var timeoutExecution = false
    var timeoutRevert = false
    var revertKind: AssistantActionProposal.Kind? = null
    var revertResource: UUID? = null
    override suspend fun refreshSchedules(): ApiResult<Unit> { refreshes++; return ApiResult.Success(Unit) }
    override suspend fun revert(proposal: AssistantActionProposal, resourceId: UUID, expectedUpdatedAt: String?): ApiResult<Unit> { reverts++; revertedProposal = proposal; revertKind = proposal.kind; revertResource = resourceId; revertDelay?.let { withContext(NonCancellable) { it.await() } }; if (timeoutRevert) return ApiResult.HttpError(408, null, "timeout"); return if (uncertainRevert) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(Unit) }
    var sent: AssistantSendMessageRequest? = null
    var executions = 0
    var batchExecutions = 0
    override suspend fun executeBatch(command: AssistantCommand, key: String): ApiResult<UUID> { batchExecutions++; return execute(command, key) }
    var failMark = false
    var uncertainExecution = false
    var sendDelay: CompletableDeferred<Unit>? = null
    var oldHistory = false
    var tested: AIProviderTestRequest? = null
    var providerTestOk = true
    var assistantEnabled = true
    var savedProvider: AIProviderConfigRequest? = null
    private var savedProfile: AIProviderConfigDTO? = null
    var failSend = false
    var reviewed: AICaptureParseRequest? = null
    var reviewConflicts: List<CaptureConflict> = emptyList()
    override suspend fun reviewDraft(request: AICaptureParseRequest): ApiResult<AICaptureParseResponse> { reviewed = request; return ApiResult.Success(AICaptureParseResponse(request.previousDrafts!!.map { it.copy(conflicts = reviewConflicts) }, "", emptyList())) }
    var savedPreferences: AssistantPreferencesRequest? = null
    var preferenceData = AssistantPreferencesDTO(emptyList(), OffsetDateTime.now(), false)
    var activated: UUID? = null
    override suspend fun preferences(): ApiResult<AssistantPreferencesDTO> = ApiResult.Success(preferenceData)
    override suspend fun savePreferences(request: AssistantPreferencesRequest): ApiResult<AssistantPreferencesDTO> {
        savedPreferences = request; preferenceData = preferenceData.copy(schedulingHabits = request.schedulingHabits, voiceAutoSend = request.voiceAutoSend)
        return ApiResult.Success(preferenceData)
    }
    override suspend fun renameSession(id: UUID, request: AssistantRenameSessionRequest): ApiResult<AssistantSessionDTO> = ApiResult.Success(conversation.copy(title = request.title))
    var sendCalls = 0
    var stream: kotlinx.coroutines.flow.Flow<AssistantStreamEvent>? = null
    override fun streamMessage(id: UUID, request: AssistantSendMessageRequest): kotlinx.coroutines.flow.Flow<AssistantStreamEvent> {
        val events = stream ?: return super.streamMessage(id, request)
        sent = request
        return events
    }
    override suspend fun capabilities(): ApiResult<AICaptureCapabilitiesResponse> {
        val active = savedProfile?.takeIf { it.isActive }
        return ApiResult.Success(AICaptureCapabilitiesResponse(
            if (active == null) AICaptureCapabilitiesResponse.ConfigSource.system_default else AICaptureCapabilitiesResponse.ConfigSource.user_profile,
            assistantEnabled, 3, 3145728, 60, 3145728, AICaptureCapabilitiesResponse.Provider.gemini, listOf("audio/mp4"), true, true, true, true,
            activeProfileId = active?.id, activeProfileName = active?.name,
        ))
    }
    override suspend fun sessions() = ApiResult.Success(AssistantSessionListResponse(listOf(conversation)))
    var failCreate = false
    var createFailure: ApiResult<Nothing>? = null
    override suspend fun createSession(): ApiResult<AssistantSessionDTO> = createFailure ?: if (failCreate) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(conversation)
    override suspend fun deleteSession(id: UUID) = ApiResult.Success(Unit)
    override suspend fun messages(id: UUID) = ApiResult.Success(AssistantMessageListResponse(listOf(if (oldHistory) history.copy(createdAt = OffsetDateTime.now().minusMinutes(10)) else history)))
    override suspend fun send(id: UUID, request: AssistantSendMessageRequest): ApiResult<AssistantSendMessageResponse> { sendCalls++; sent = request; sendDelay?.let { withContext(NonCancellable) { it.await() } }; return if (failSend) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(AssistantSendMessageResponse(listOf(proposal), message, emptyList(), message.copy(id = UUID.randomUUID(), role = AssistantMessageDTO.Role.user))) }
    override suspend fun mark(session: UUID, message: UUID, proposal: UUID, request: AssistantUpdateProposalRequest): ApiResult<AssistantActionProposal> { marks++; return if (failMark) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(history.actionProposals.first { it.id == proposal }.copy(status = AssistantActionProposal.Status.entries.first { it.value == request.status.value }, appliedResourceId = request.appliedResourceId ?: history.actionProposals.first { it.id == proposal }.appliedResourceId)) }
    override suspend fun execute(command: AssistantCommand, key: String): ApiResult<UUID> { executions++; executionKeys += key; executionCommands += command; concurrentExecutions++; maxConcurrentExecutions = maxOf(maxConcurrentExecutions, concurrentExecutions); executeDelay?.let { withContext(NonCancellable) { it.await() } }; yield(); concurrentExecutions--; if (timeoutExecution) return ApiResult.HttpError(408, null, "timeout"); if (key in failExecutionKeys) return ApiResult.HttpError(409, null, "精确冲突"); return if (uncertainExecution) ApiResult.NetworkError(java.io.IOException("offline"), true) else ApiResult.Success(UUID.randomUUID()) }
    override suspend fun providers() = ApiResult.Success(AIProviderListResponse(
        if (savedProfile?.isActive == true) AIProviderListResponse.ConfigSource.user_profile else AIProviderListResponse.ConfigSource.system_default,
        listOfNotNull(savedProfile), true,
    ))
    override suspend fun saveProvider(id: UUID?, request: AIProviderConfigRequest): ApiResult<AIProviderConfigDTO> {
        savedProvider = request
        val profile = AIProviderConfigDTO(apiKeyMask = "***", asrApiKeyMask = "", asrBaseUrl = "", asrModel = "", baseUrl = request.baseUrl, createdAt = OffsetDateTime.now(), id = id ?: UUID.randomUUID(), isActive = request.activate == true, model = request.model, name = request.name, providerKind = AIProviderConfigDTO.ProviderKind.entries.first { it.value == request.providerKind.value }, supportsAudio = request.supportsAudio == true, supportsVision = request.supportsVision == true, updatedAt = OffsetDateTime.now())
        savedProfile = profile
        return ApiResult.Success(profile)
    }
    override suspend fun deleteProvider(id: UUID) = ApiResult.Success(Unit)
    override suspend fun activateProvider(id: UUID?): ApiResult<Unit> { activated = id; return ApiResult.Success(Unit) }
    override suspend fun testProvider(request: AIProviderTestRequest): ApiResult<AIProviderTestResponse> { tested = request; return ApiResult.Success(AIProviderTestResponse(if (providerTestOk) "" else "密钥无效", 20, providerTestOk, "model")) }
}
