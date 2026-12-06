package app.shixu.feature.assistant

import app.shixu.core.network.*
import app.shixu.core.network.generated.models.*
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal class AssistantStreamException(val failure: ApiResult<*>) : IOException(failure.failureMessage())

class AssistantStreamClient internal constructor(
    private val calls: Call.Factory,
    private val baseUrl: HttpUrl,
    private val bindSession: () -> RequestSession? = { null },
) {
    @Inject constructor(client: OkHttpClient, store: TokenStore, retrofit: Retrofit) : this(
        SessionBoundCallFactory(client.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .build(), store),
        retrofit.baseUrl(),
        { RequestSession(store.snapshot().generation) },
    )

    fun streamMessage(sessionId: UUID, request: AssistantSendMessageRequest): Flow<AssistantStreamEvent> {
        val owner = bindSession()
        return callbackFlow {
            val url = baseUrl.resolve("api/v1/assistant/sessions/$sessionId/messages/stream") ?: error("无效的 API 地址")
            val call = calls.newCall(Request.Builder().url(url).header("Accept", "text/event-stream").tag(RequestSession::class.java, owner)
                .post(ShixuJson.json.encodeToString(request).toRequestBody("application/json; charset=utf-8".toMediaType())).build())
            val reader = launch(Dispatchers.IO) {
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) {
                            val raw = response.peekBody(64L * 1024).string()
                            val problem = ProblemDetailParser.parseRaw(raw)
                            throw AssistantStreamException(ApiResult.HttpError(response.code, problem, problem?.detail ?: "HTTP ${response.code}"))
                        }
                        val body = response.body ?: throw IOException("助手返回空响应")
                        if (body.contentType()?.let { "${it.type}/${it.subtype}" } != "text/event-stream") throw IOException("当前服务未返回流式响应，请核对历史后重试")
                        val frames = AssistantSseFrameReader(body.source())
                        while (true) {
                            val frame = frames.next() ?: throw IOException("流式连接提前结束，请先核对对话历史")
                            val event = decodeAssistantStreamEvent(frame)
                            send(event)
                            if (event.type == AssistantStreamEvent.Type.done || event.type == AssistantStreamEvent.Type.error) break
                        }
                    }
                    close()
                } catch (cancel: CancellationException) { throw cancel }
                catch (error: Exception) { close(error) }
            }
            // Closing the channel on terminal frames releases awaitClose; cancellation interrupts a blocked read immediately.
            awaitClose { call.cancel(); reader.cancel() }
        }
    }
}

internal fun decodeAssistantStreamEvent(frame: AssistantSseFrame): AssistantStreamEvent {
    val event = try { ShixuJson.json.decodeFromString<AssistantStreamEvent>(frame.data) }
    catch (_: Exception) { throw IOException("助手流式事件格式无效") }
    if (!frame.event.isNullOrEmpty() && frame.event != event.type.value) throw IOException("助手流式事件类型不一致")
    val payload = event.payload
    val valid = when (event.type) {
        AssistantStreamEvent.Type.transcript -> !payload.text.isNullOrBlank()
        AssistantStreamEvent.Type.tool_start -> !payload.name.isNullOrBlank() && !payload.label.isNullOrBlank()
        AssistantStreamEvent.Type.tool_done -> payload.trace?.let { it.name.isNotBlank() && it.durationMs >= 0 } == true
        AssistantStreamEvent.Type.delta -> payload.content != null
        AssistantStreamEvent.Type.done -> payload.response != null
        AssistantStreamEvent.Type.error -> !payload.code.isNullOrBlank() && !payload.message.isNullOrBlank()
    }
    if (!valid) throw IOException("助手流式事件缺少必需字段")
    return event
}
