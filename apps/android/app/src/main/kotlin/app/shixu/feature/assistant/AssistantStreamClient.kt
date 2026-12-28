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
import kotlinx.serialization.json.*
import kotlinx.coroutines.ensureActive
import java.util.concurrent.atomic.AtomicReference
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import retrofit2.Retrofit
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject

// Deliberately not a data class: never include the local credential in toString().
class DeviceModel internal constructor(internal val base: String, internal val model: String, internal val key: String, internal val gemini: Boolean)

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

    fun streamMessage(sessionId: UUID, request: AssistantSendMessageRequest) = streamDevice(sessionId, request, null)

    internal fun streamDevice(sessionId: UUID, request: AssistantSendMessageRequest, model: DeviceModel?): Flow<AssistantStreamEvent> {
        val owner = bindSession()
        return callbackFlow {
            val url = baseUrl.resolve("api/v1/assistant/sessions/$sessionId/messages/stream") ?: error("无效的 API 地址")
            val active = AtomicReference<Call?>()
            val input = if (model == null) ShixuJson.json.encodeToString(request) else buildJsonObject {
                put("directProtocol", if (model.gemini) "gemini" else "openai_compat")
                put("input", ShixuJson.json.encodeToJsonElement(request))
            }.toString()
            val call = calls.newCall(Request.Builder().url(url).header("Accept", "text/event-stream").tag(RequestSession::class.java, owner)
                .post(input.toRequestBody("application/json; charset=utf-8".toMediaType())).build())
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
                        val frames = AssistantSseFrameReader(body.source(), if (model == null) 2L * 1024 * 1024 else 10L * 1024 * 1024)
                        while (true) {
                            val frame = frames.next() ?: throw IOException("流式连接提前结束，请先核对对话历史")
                            if (frame.event == "device_request") {
                                val device = model ?: throw IOException("未启用本机调度")
                                val data = Json.parseToJsonElement(frame.data).jsonObject
                                val id = UUID.fromString(data.getValue("id").jsonPrimitive.content)
                                val upstream = DirectChat.deviceCall(device, data)
                                active.set(upstream)
                                ensureActive()
                                val raw = upstream.execute().use { reply ->
                                    if (!reply.isSuccessful) throw IOException("本机模型请求失败 HTTP " + reply.code + "，请检查模型与附件支持")
                                    val source = reply.body?.source() ?: throw IOException("模型未返回内容")
                                    if (source.request(2097153)) throw IOException("模型回复过长")
                                    source.readUtf8()
                                }
                                val result = buildJsonObject { put("replyId", id.toString()); put("raw", raw) }
                                val reply = calls.newCall(Request.Builder().url(url).tag(RequestSession::class.java, owner)
                                    .post(result.toString().toRequestBody("application/json".toMediaType())).build())
                                active.set(reply)
                                ensureActive()
                                reply.execute().use { if (it.code != 204) throw IOException("本次调度已失效，请刷新对话核对后重试") }
                                active.set(null)
                                continue
                            }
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
            awaitClose { reader.cancel(); call.cancel(); active.get()?.cancel() }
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
