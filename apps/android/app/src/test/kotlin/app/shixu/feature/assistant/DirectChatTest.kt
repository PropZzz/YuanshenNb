package app.shixu.feature.assistant

import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class DirectChatTest {
    @Test fun deviceUsesOnlyLocalEndpointAndCredential() {
        val frame = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"stream":true,"url":"https://ignored.invalid","body":{"model":"device","messages":[],"tools":[{"type":"function"}]}}"""
        ) as kotlinx.serialization.json.JsonObject
        val model = DeviceModel(SCHOOL_URL, "GLM", "local-token", false)
        val request = DirectChat.deviceCall(model, frame).request()
        assertEquals("api.chat.csu.edu.cn", request.url.host)
        assertEquals("Bearer local-token", request.header("Authorization"))
        val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertTrue(payload.contains("GLM") && payload.contains("tools"))
        assertFalse(payload.contains("local-token"))
        assertFalse(model.toString().contains("local-token"))
    }
    @Test fun nativeTranscriptionUsesNonStreamingGeminiEndpoint() {
        val frame = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"stream":false,"body":{"contents":[]}}"""
        ) as kotlinx.serialization.json.JsonObject
        val request = DirectChat.deviceCall(DeviceModel("https://example.org","sample","placeholder",true), frame).request()
        assertEquals("https://example.org/v1beta/models/sample:generateContent",request.url.toString())
        assertNull(request.header("Authorization"))
    }

    private val turns = List(15) { DirectTurn("user", "prompt") }
    private val req = DirectChat.request(SCHOOL_URL, "GLM", "test-token", false, turns)
    @Test fun schoolRequestIsIndependent() {
        assertEquals("https://api.chat.csu.edu.cn/v1/chat/completions", req.url.toString())
        assertEquals("Bearer test-token", req.header("Authorization"))
        val buffer = Buffer()
        req.body!!.writeTo(buffer)
        val body = buffer.readUtf8()
        assertEquals(11, "prompt".toRegex().findAll(body).count())
        assertFalse(body.contains("test-token"))
    }
    @Test fun nativeProtocol() {
        val gemini = DirectChat.request("https://example.org/v1beta/", "gemini", "test-token", true, turns)
        assertEquals("https://example.org/v1beta/models/gemini:streamGenerateContent?alt=sse", gemini.url.toString())
        assertNull(gemini.header("Authorization"))
        assertEquals("test-token", gemini.header("x-goog-api-key"))
    }
    private fun reply(body: String, code: Int = 200) = Response.Builder().request(req).protocol(Protocol.HTTP_2)
        .code(code).message("fixture").body(body.toResponseBody()).build()
    @Test fun streamsOnlyVisibleText() {
        var output = ""
        DirectChat.read(reply("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"secret\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\"回答\"}}]}\n\ndata: [DONE]\n"), false) { output = it }
        assertEquals("回答", output)
    }
    @Test fun errorsDoNotReturnSecrets() {
        val error = assertThrows(DirectFailure::class.java) { DirectChat.read(reply("test-token",403),false) {} }
        assertFalse(error.message.orEmpty().contains("test-token"))
        assertThrows(DirectFailure::class.java) { DirectChat.request("http://example.org", "test", "key", false, turns) }
    }
}
