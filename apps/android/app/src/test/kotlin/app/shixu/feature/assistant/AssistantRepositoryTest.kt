package app.shixu.feature.assistant

import app.shixu.core.network.ShixuJson
import app.shixu.core.network.generated.apis.AssistantApi
import app.shixu.core.network.generated.models.*
import kotlinx.serialization.encodeToString
import org.junit.Assert.*
import org.junit.Test
import retrofit2.http.*
import retrofit2.Response
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import app.shixu.core.network.ApiResult
import java.lang.reflect.Proxy
import java.util.UUID
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import okio.Buffer

class AssistantRepositoryTest {
    @Test fun `creating a conversation sends an empty JSON object through real Retrofit`() = runTest {
        val source = FakeAssistantSource()
        var requestBody: String? = null
        var requests = 0
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val outgoing = chain.request()
            requests++
            assertEquals("POST", outgoing.method)
            assertEquals("/api/v1/assistant/sessions", outgoing.url.encodedPath)
            requestBody = Buffer().also { requireNotNull(outgoing.body).writeTo(it) }.readUtf8()
            okhttp3.Response.Builder().request(outgoing).protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(ShixuJson.json.encodeToString(source.conversation).toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val api = Retrofit.Builder().baseUrl("https://example.test/").client(client)
            .addConverterFactory(ShixuJson.json.asConverterFactory("application/json".toMediaType()))
            .build().create(AssistantApi::class.java)
        val repository = AssistantRepository(api, flowOf(source.accounts.value), { source.capabilities() }) { _, _ -> error("no business write") }

        val omittedBodyFailure = runCatching { api.createAssistantSession() }.exceptionOrNull()
        assertTrue(omittedBodyFailure is IllegalArgumentException)
        assertTrue(omittedBodyFailure?.message.orEmpty().contains("Body parameter value must not be null"))
        assertEquals(0, requests)

        val result = repository.createSession()

        assertTrue("Expected a created conversation, got $result", result is ApiResult.Success)
        assertEquals(source.conversation, (result as ApiResult.Success).data)
        assertEquals(1, requests)
        assertEquals("{}", requestBody)
    }

    @Test fun `preferences and rename use generated Huma routes and requests`() = runTest {
        val source = FakeAssistantSource()
        var saved: AssistantPreferencesRequest? = null
        var renamed: AssistantRenameSessionRequest? = null
        val api = Proxy.newProxyInstance(AssistantApi::class.java.classLoader, arrayOf(AssistantApi::class.java)) { _, method, args -> when (method.name) {
            "getAssistantPreferences" -> Response.success(source.preferenceData)
            "updateAssistantPreferences" -> { saved = args[0] as AssistantPreferencesRequest; Response.success(source.preferenceData.copy(schedulingHabits = saved!!.schedulingHabits, voiceAutoSend = saved!!.voiceAutoSend)) }
            "renameAssistantSession" -> { assertEquals(source.conversation.id.toString(), args[0]); renamed = args[1] as AssistantRenameSessionRequest; Response.success(source.conversation.copy(title = renamed!!.title)) }
            else -> error("Unexpected operation ${method.name}")
        } } as AssistantApi
        val repository = AssistantRepository(api, flowOf(source.accounts.value), { source.capabilities() }) { _, _ -> error("no business write") }
        assertEquals(false, (repository.preferences() as ApiResult.Success).data.voiceAutoSend)
        val updated = repository.savePreferences(AssistantPreferencesRequest(listOf("午休不排会"), true)) as ApiResult.Success
        assertTrue(updated.data.voiceAutoSend)
        assertEquals(listOf("午休不排会"), saved!!.schedulingHabits)
        assertEquals("重命名", (repository.renameSession(source.conversation.id, AssistantRenameSessionRequest("重命名")) as ApiResult.Success).data.title)
        val route = AssistantApi::class.java.methods.single { it.name == "renameAssistantSession" }
        assertEquals("api/v1/assistant/sessions/{id}", route.getAnnotation(PATCH::class.java)!!.value)
    }

    @Test fun `generated schedule create and update expose typed strict safety header`() {
        for (name in listOf("createScheduleItem", "updateScheduleItem")) {
            val method = app.shixu.core.network.generated.apis.ScheduleApi::class.java.methods.single { it.name == name }
            val strict = method.parameterAnnotations.indexOfFirst { annotations -> annotations.any { it is Header && it.value == "X-Require-Conflict-Free" } }
            assertTrue("$name must expose strict header", strict >= 0)
            assertEquals(java.lang.Boolean::class.java, method.parameterTypes[strict])
        }
    }

    @Test fun `batch uses deferred refresh executor and explicit final refresh`() = runTest {
        val source = FakeAssistantSource()
        val api = Proxy.newProxyInstance(AssistantApi::class.java.classLoader, arrayOf(AssistantApi::class.java)) { _, _, _ -> error("unused") } as AssistantApi
        var immediate = 0; var deferred = 0; var refreshes = 0
        val resource = UUID.randomUUID()
        val repository = AssistantRepository(api, flowOf(source.accounts.value), { source.capabilities() },
            refreshScheduleCache = { refreshes++; ApiResult.Success(Unit) },
            executeBatchCommand = { _, key, strict -> assertTrue(strict); assertEquals(source.proposal.id.toString(), key); deferred++; ApiResult.Success(resource) },
            executeCommand = { _, _ -> immediate++; ApiResult.Success(resource) })
        val command = source.proposal.confirmedCommand()
        repository.executeBatch(command, source.proposal.id.toString())
        assertEquals(1, deferred); assertEquals(0, immediate); assertEquals(0, refreshes)
        repository.refreshSchedules(); assertEquals(1, refreshes)
        repository.execute(command, source.proposal.id.toString()); assertEquals(1, immediate)
    }

    @Test fun `generated assistant routes and request media types match contract`() {
        val send = AssistantApi::class.java.methods.single { it.name == "sendAssistantMessage" }
        assertEquals("api/v1/assistant/sessions/{id}/messages", requireNotNull(send.getAnnotation(POST::class.java)).value)
        val mark = AssistantApi::class.java.methods.single { it.name == "updateAssistantProposal" }
        assertTrue(requireNotNull(mark.getAnnotation(PATCH::class.java)).value.endsWith("/proposals/{proposalId}"))
        val editor = ProviderEditorState(editingId = UUID.randomUUID(), name = "配置", baseUrl = "https://example.com/v1", model = "model")
        val raw = ShixuJson.json.encodeToString(editor.request())
        assertFalse(raw.contains("apiKey"))
        assertFalse(raw.contains("asrApiKey"))
        assertEquals(AIProviderConfigRequest.ProviderKind.openai_compat, editor.request().providerKind)
    }
    @Test fun `repository forwards generated conversation and BYOK requests without mutating proposals`() = runTest {
        val source = FakeAssistantSource()
        var sends = 0
        var executions = 0
        var saved: AIProviderConfigRequest? = null
        val api = Proxy.newProxyInstance(AssistantApi::class.java.classLoader, arrayOf(AssistantApi::class.java)) { _, method, args -> when (method.name) {
            "listAssistantSessions" -> Response.success(AssistantSessionListResponse(listOf(source.conversation)))
            "sendAssistantMessage" -> { sends++; Response.success(AssistantSendMessageResponse(listOf(source.proposal), source.message, emptyList(), source.message)) }
            "testAIProvider" -> Response.success(AIProviderTestResponse("", 12, true, "model"))
            "updateAIProvider" -> { saved = args[1] as AIProviderConfigRequest; Response.error<AIProviderConfigDTO>(422, okhttp3.ResponseBody.create(null, "")) }
            else -> error("Unexpected operation ${method.name}")
        } } as AssistantApi
        val repository = AssistantRepository(api, flowOf(source.accounts.value), { source.capabilities() }) { _, _ -> executions++; ApiResult.Success(UUID.randomUUID()) }
        assertTrue(repository.sessions() is ApiResult.Success)
        repository.send(source.conversation.id, AssistantSendMessageRequest(clientNow = java.time.OffsetDateTime.now(), timezone = "UTC", text = "查询"))
        assertEquals(1, sends)
        assertEquals(0, executions)
        val form = ProviderEditorState(editingId = UUID.randomUUID(), name = "test", model = "model")
        repository.saveProvider(form.editingId, form.request())
        assertNull(saved!!.apiKey)
        assertTrue((repository.testProvider(AIProviderTestRequest(providerId = form.editingId)) as ApiResult.Success).data.ok)
    }
}
