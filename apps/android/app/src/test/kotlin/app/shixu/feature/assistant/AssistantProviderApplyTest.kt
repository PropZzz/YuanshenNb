package app.shixu.feature.assistant

import app.shixu.core.network.ApiResult
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.*
import org.junit.Assert.*
import java.io.IOException
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class AssistantProviderApplyTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun before() { Dispatchers.setMain(dispatcher) }
    @After fun after() { Dispatchers.resetMain() }

    @Test fun `saving a new configuration applies it and permits the next message`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        assertFalse(vm.state.value.capabilities!!.enabled)
        vm.setText("十二月三十日十点考试")
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-only-key") }
        source.operations.clear()
        vm.saveProvider(); advanceUntilIdle()

        assertEquals(true, source.base.savedProvider?.activate)
        assertEquals(listOf("test", "save", "providers", "capabilities"), source.operations)
        assertTrue(vm.state.value.capabilities!!.enabled)
        assertEquals(source.profile!!.id, vm.state.value.capabilities!!.activeProfileId)
        assertEquals("DeepSeek", vm.state.value.capabilities!!.activeProfileName)
        assertEquals("", vm.state.value.form.apiKey)
        assertFalse(vm.state.value.providerFormEditing)
        assertTrue(vm.state.value.providerApplied)
        assertEquals("十二月三十日十点考试", vm.state.value.text)
        vm.send(); advanceUntilIdle()
        assertEquals(1, source.base.sendCalls)
        assertEquals(2, vm.state.value.messages.size)
    }

    @Test fun `invalid configuration is tested before saving or enabling`() = runTest(dispatcher) {
        val source = ProviderSource().apply { base.providerTestOk = false }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "invalid-test-key") }
        vm.saveProvider(); advanceUntilIdle()
        assertNull(source.base.savedProvider)
        assertFalse(vm.state.value.capabilities!!.enabled)
        assertNotNull(vm.state.value.error)
        assertFalse(vm.state.value.providerBusy)
        assertEquals("invalid-test-key", vm.state.value.form.apiKey)
        assertFalse(vm.state.value.providerApplied)
    }

    @Test fun `explicit save only keeps the currently selected provider`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key", activate = false) }
        source.operations.clear()
        vm.saveProvider(); advanceUntilIdle()
        assertEquals(false, source.base.savedProvider?.activate)
        assertFalse(vm.state.value.capabilities!!.enabled)
        assertFalse(source.operations.contains("test"))
        assertEquals("", vm.state.value.form.apiKey)
        assertFalse(vm.state.value.providerApplied)
    }

    @Test fun `editing a saved provider tests and updates its existing identity with blank keys`() = runTest(dispatcher) {
        val source = ProviderSource()
        val profile = (source.base.saveProvider(null, ProviderEditorState(name = "已保存", apiKey = "key").request()) as ApiResult.Success).data
        source.profile = profile
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle(); vm.editProvider(profile)
        vm.updateForm { it.copy(model = "changed-model") }
        vm.testAndEnableProvider(); advanceUntilIdle()
        assertEquals(profile.id, source.base.tested?.providerId)
        assertNull(source.base.tested?.config?.apiKey)
        assertEquals(profile.id, source.savedId)
        assertEquals("changed-model", source.base.savedProvider?.model)
        assertEquals(profile.id, vm.state.value.capabilities?.activeProfileId)
    }

    @Test fun `apply waits for refreshed capabilities and blocks duplicate taps and sends`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        source.capabilitiesGate = CompletableDeferred()
        vm.setText("待发送内容")
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key") }
        vm.saveProvider(); vm.saveProvider(); vm.send(); runCurrent()
        assertTrue(vm.state.value.providerBusy)
        assertFalse(vm.state.value.providerApplied)
        assertEquals(1, source.operations.count { it == "save" })
        assertEquals(0, source.base.sendCalls)
        assertEquals("待发送内容", vm.state.value.text)
        source.capabilitiesGate!!.complete(Unit); advanceUntilIdle()
        assertFalse(vm.state.value.providerBusy)
        assertTrue(vm.state.value.providerApplied)
        vm.consumeProviderApplied()
        assertFalse(vm.state.value.providerApplied)
    }

    @Test fun `save failure stays in settings and retains editable input without claiming success`() = runTest(dispatcher) {
        val source = ProviderSource().apply { failSave = true }
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key") }
        vm.saveProvider(); advanceUntilIdle()
        assertTrue(vm.state.value.testResult!!.ok)
        assertNotNull(vm.state.value.error)
        assertNull(vm.state.value.feedback)
        assertFalse(vm.state.value.providerApplied)
        assertFalse(vm.state.value.providerBusy)
        assertEquals("test-key", vm.state.value.form.apiKey)
        assertFalse(vm.state.value.capabilities!!.enabled)
    }

    @Test fun `capability refresh failure clears stale readiness and retains the saved identity for retry`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        source.failCapabilities = true
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key") }
        vm.saveProvider(); advanceUntilIdle()
        assertFalse(vm.state.value.providerApplied)
        assertFalse(vm.state.value.providerBusy)
        assertNull(vm.state.value.capabilities)
        assertTrue(vm.state.value.error.orEmpty().contains("刷新"))
        assertEquals(source.profile!!.id, vm.state.value.form.editingId)
        assertEquals("", vm.state.value.form.apiKey)
        source.failCapabilities = false
        vm.saveProvider(); advanceUntilIdle()
        assertEquals(source.profile!!.id, source.savedId)
        assertNull(source.base.tested!!.config!!.apiKey)
        assertTrue(vm.state.value.providerApplied)
    }

    @Test fun `provider list refresh failure must not accept unverified capability readiness`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        source.failProviders = true
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key") }
        vm.saveProvider(); advanceUntilIdle()
        assertFalse(vm.state.value.providerApplied)
        assertNull(vm.state.value.capabilities)
        assertNotNull(vm.state.value.error)
    }

    @Test fun `a different active provider cannot be mistaken for the applied configuration`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        source.mismatchedCapabilities = true
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "test-key") }
        vm.saveProvider(); advanceUntilIdle()
        assertFalse(vm.state.value.providerApplied)
        assertNull(vm.state.value.capabilities)
        assertTrue(vm.state.value.error.orEmpty().contains("生效"))
    }

    @Test fun `switching accounts during a probe discards its late reply and never saves the old key`() = runTest(dispatcher) {
        val source = ProviderSource()
        val vm = AssistantViewModel(source, InMemoryActionReceiptStore())
        advanceUntilIdle()
        source.probeGate = CompletableDeferred()
        vm.updateForm { it.withPreset(ProviderPreset.DEEPSEEK).copy(apiKey = "old-key") }
        vm.saveProvider(); runCurrent()
        source.base.accounts.value = null; runCurrent()
        source.probeGate!!.complete(Unit); advanceUntilIdle()
        assertNull(source.base.savedProvider)
        assertFalse(vm.state.value.providerApplied)
        assertFalse(vm.state.value.providerBusy)
        assertEquals("", vm.state.value.form.apiKey)
    }

    private class ProviderSource(val base: FakeAssistantSource = FakeAssistantSource()) : AssistantDataSource by base {
        var profile: AIProviderConfigDTO? = null
        var savedId: UUID? = null
        var capabilitiesGate: CompletableDeferred<Unit>? = null
        var probeGate: CompletableDeferred<Unit>? = null
        var failSave = false
        var failCapabilities = false
        var failProviders = false
        var mismatchedCapabilities = false
        val operations = mutableListOf<String>()
        override suspend fun capabilities(): ApiResult<AICaptureCapabilitiesResponse> {
            operations += "capabilities"
            capabilitiesGate?.await()
            if (failCapabilities) return ApiResult.NetworkError(IOException("offline"), true)
            val caps = (base.capabilities() as ApiResult.Success).data
            val active = profile?.takeIf { it.isActive }
            return ApiResult.Success(caps.copy(
                enabled = active != null, supportsText = active != null,
                activeProfileId = if (mismatchedCapabilities) UUID.randomUUID() else active?.id, activeProfileName = active?.name,
                configSource = if (active != null) AICaptureCapabilitiesResponse.ConfigSource.user_profile else AICaptureCapabilitiesResponse.ConfigSource.none,
            ))
        }
        override suspend fun providers(): ApiResult<AIProviderListResponse> {
            operations += "providers"
            if (failProviders) return ApiResult.NetworkError(IOException("offline"), true)
            return ApiResult.Success(AIProviderListResponse(
                if (profile?.isActive == true) AIProviderListResponse.ConfigSource.user_profile else AIProviderListResponse.ConfigSource.none,
                listOfNotNull(profile), false,
            ))
        }
        override suspend fun testProvider(request: AIProviderTestRequest): ApiResult<AIProviderTestResponse> {
            operations += "test"
            probeGate?.let { withContext(NonCancellable) { it.await() } }
            return base.testProvider(request)
        }
        override suspend fun saveProvider(id: UUID?, request: AIProviderConfigRequest): ApiResult<AIProviderConfigDTO> {
            operations += "save"
            if (failSave) return ApiResult.NetworkError(IOException("offline"), true)
            savedId = id
            val result = base.saveProvider(id, request)
            if (result is ApiResult.Success) profile = result.data
            return result
        }
    }
}
