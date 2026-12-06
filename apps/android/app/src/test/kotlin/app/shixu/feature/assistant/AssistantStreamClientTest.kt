package app.shixu.feature.assistant

import app.shixu.core.network.*
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Source
import okio.Timeout
import okio.buffer
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import java.io.IOException
import java.net.ServerSocket
import kotlin.concurrent.thread
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class AssistantStreamClientTest {
    private val session = UUID.randomUUID()
    private fun request() = AssistantSendMessageRequest(OffsetDateTime.now(), "UTC", text = "查询", uiContext = AssistantUIContext(activeRoute = "calendar", focusedDay = LocalDate.of(2026, 12, 8), selectedItemId = UUID.randomUUID(), selectedItemTitle = "算法", activeWorkspaceId = UUID.randomUUID()))
    private fun response(request: Request, data: String, code: Int = 200, mime: String = "text/event-stream") = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("response").body(data.toResponseBody(mime.toMediaType())).build()
    private fun terminal() = "event: error\ndata: {\"type\":\"error\",\"payload\":{\"code\":\"AI_UPSTREAM_FAILED\",\"message\":\"模型中断\"}}\n\n"

    @Test fun `stream reuses bearer refresh session binding and generated context`() = runTest {
        val store = InMemoryTokenStore().apply { saveTokens("old", "refresh") }
        val sent = request()
        val auth = TokenAuthenticator(store) { AuthTokensResponse("new", 900, "rotated", UserProfile(OffsetDateTime.now(), "A", "a@test.app", UUID.randomUUID(), ThemeMode.system, "UTC", OffsetDateTime.now())) }
        var calls = 0
        val server = ServerSocket(0).apply { soTimeout = 3000 }
        val serving = thread(isDaemon = true) { repeat(2) { server.accept().use { socket ->
            val input = socket.getInputStream().buffered()
            val headers = StringBuilder()
            while (!headers.endsWith("\r\n\r\n")) { val byte = input.read(); check(byte >= 0); headers.append(byte.toChar()) }
            val length = Regex("Content-Length: (\\d+)", RegexOption.IGNORE_CASE).find(headers)?.groupValues?.get(1)?.toInt() ?: 0
            repeat(length) { check(input.read() >= 0) }
            calls++
            val unauthorized = headers.contains("Authorization: Bearer old")
            val raw = if (unauthorized) """{"type":"error","title":"Unauthorized","status":401,"detail":"expired","code":"UNAUTHORIZED"}""" else "event: delta\ndata: {\"type\":\"delta\",\"payload\":{\"content\":\"你好\"}}\n\n${terminal()}"
            val bytes = raw.toByteArray()
            val header = "HTTP/1.1 ${if (unauthorized) "401 Unauthorized" else "200 OK"}\r\nContent-Type: ${if (unauthorized) "application/problem+json" else "text/event-stream"}\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
            socket.getOutputStream().apply { write(header.toByteArray()); write(bytes); flush() }
        } } }
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(store)).authenticator(auth).addInterceptor { chain ->
            val outgoing = chain.request()
            assertNotNull(outgoing.tag(RequestSession::class.java))
            assertEquals("/api/v1/assistant/sessions/$session/messages/stream", outgoing.url.encodedPath)
            assertEquals("text/event-stream", outgoing.header("Accept"))
            val buffer = Buffer(); outgoing.body!!.writeTo(buffer)
            assertEquals(sent, ShixuJson.json.decodeFromString<AssistantSendMessageRequest>(buffer.readUtf8()))
            chain.proceed(outgoing)
        }.build()
        try {
            val events = AssistantStreamClient(client, store, Retrofit.Builder().baseUrl("http://127.0.0.1:${server.localPort}/").build()).streamMessage(session, sent).toList()
            assertEquals(listOf(AssistantStreamEvent.Type.delta, AssistantStreamEvent.Type.error), events.map { it.type })
            assertEquals(2, calls)
            assertEquals("new", store.accessToken())
        } finally { server.close(); serving.join(1000) }
    }
    @Test fun `HTTP problem details retain status and never trigger a second POST`() = runTest {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain -> calls++; response(chain.request(), """{"type":"error","title":"Too large","status":413,"detail":"附件过大","code":"PAYLOAD_TOO_LARGE"}""", 413, "application/problem+json") }.build()
        val stream = AssistantStreamClient(client, InMemoryTokenStore(), Retrofit.Builder().baseUrl("https://example.test/").build())
        try { stream.streamMessage(session, request()).toList(); fail("expected HTTP error") }
        catch (error: AssistantStreamException) { val failure = error.failure as ApiResult.HttpError; assertEquals(413, failure.httpCode); assertEquals(ErrorCode.PAYLOAD_TOO_LARGE, failure.problem?.code) }
        assertEquals(1, calls)
    }
    @Test fun `invalid payload mismatched event and premature EOF cannot complete a turn`() = runTest {
        listOf("event: delta\ndata: {\"type\":\"delta\",\"payload\":{}}\n\n", "event: done\ndata: {\"type\":\"delta\",\"payload\":{\"content\":\"x\"}}\n\n", "event: delta\ndata: {\"type\":\"delta\",\"payload\":{\"content\":\"x\"}}\n\n").forEach { wire ->
            var calls = 0
            val client = OkHttpClient.Builder().addInterceptor { chain -> calls++; response(chain.request(), wire) }.build()
            try { AssistantStreamClient(client, InMemoryTokenStore(), Retrofit.Builder().baseUrl("https://example.test/").build()).streamMessage(session, request()).toList(); fail("expected incomplete stream") } catch (_: IOException) { }
            assertEquals(1, calls)
        }
    }
    @Test fun `ordinary JSON success is rejected without replay`() = runTest {
        var calls = 0
        val client = OkHttpClient.Builder().addInterceptor { chain -> calls++; response(chain.request(), "{}", mime = "application/json") }.build()
        try { AssistantStreamClient(client, InMemoryTokenStore(), Retrofit.Builder().baseUrl("https://example.test/").build()).streamMessage(session, request()).toList(); fail("expected invalid content type") } catch (_: IOException) { }
        assertEquals(1, calls)
    }
    @Test fun `deferred stream collection cannot adopt a different account generation`() = runTest {
        val store = InMemoryTokenStore().apply { saveTokens("owner-a", "refresh-a") }
        var transported = 0
        val client = OkHttpClient.Builder().addInterceptor(AuthInterceptor(store)).addInterceptor { chain -> transported++; response(chain.request(), terminal()) }.build()
        val stream = AssistantStreamClient(client, store, Retrofit.Builder().baseUrl("https://example.test/").build()).streamMessage(session, request())
        store.saveTokens("owner-b", "refresh-b")
        try { stream.toList(); fail("old stream must not adopt new account") } catch (_: IOException) { }
        assertEquals(0, transported)
    }
    @Test fun `cancelling collection immediately cancels a call blocked waiting for bytes`() = runBlocking {
        val started = CountDownLatch(1)
        val cancelled = CountDownLatch(1)
        var active: Call? = null
        val factory = Call.Factory { outgoing -> object : Call {
            override fun request() = outgoing
            override fun timeout() = Timeout.NONE
            override fun clone(): Call = error("unused")
            override fun enqueue(responseCallback: Callback) = error("unused")
            override fun isExecuted() = true
            override fun isCanceled() = cancelled.count == 0L
            override fun cancel() { cancelled.countDown() }
            override fun execute(): Response = Response.Builder().request(outgoing).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(object : ResponseBody() {
                override fun contentType() = "text/event-stream".toMediaType()
                override fun contentLength() = -1L
                private val input = object : Source {
                    override fun timeout() = Timeout.NONE
                    override fun close() { cancelled.countDown() }
                    override fun read(sink: Buffer, byteCount: Long): Long { started.countDown(); check(cancelled.await(3, TimeUnit.SECONDS)); throw IOException("cancelled") }
                }.buffer()
                override fun source(): BufferedSource = input
            }).build()
        }.also { active = it } }
        val job = launch { AssistantStreamClient(factory, "https://example.test/".toHttpUrl()).streamMessage(session, request()).collect() }
        withContext(Dispatchers.IO) { assertTrue(started.await(2, TimeUnit.SECONDS)) }
        job.cancelAndJoin()
        assertTrue(cancelled.await(300, TimeUnit.MILLISECONDS))
        assertTrue(active!!.isCanceled())
    }
}
