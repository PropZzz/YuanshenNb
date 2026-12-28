package app.shixu.feature.assistant

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal const val SCHOOL_URL = "https://api.chat.csu.edu.cn/v1"
internal data class DirectTurn(val role: String, val content: String)
internal class DirectFailure(message: String) : Exception(message)

internal object DirectChat {
    // No account interceptors, cookies, request logs or automatic redirects.
    private val client by lazy {
        OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).callTimeout(90, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).build()
    }
    private fun clean(value: String) = value.trim { it.isWhitespace() || it in "\u200b\u200c\u200d\u2060\ufeff" }

    fun request(base: String, model: String, key: String, gemini: Boolean, turns: List<DirectTurn>): Request {
        val root = clean(base).replaceFirst(Regex("^https\\\\://"), "https://").trimEnd('/')
            .removeSuffix(if (gemini) "/v1beta" else "/chat/completions")
        val url = root.toHttpUrlOrNull()
        if (url == null || !url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() ||
            url.query != null || url.fragment != null || root.any { it.isWhitespace() || it == '\\' })
            throw DirectFailure("请填写不含账号或查询参数的 HTTPS 地址")
        val token = clean(key)
        val name = clean(model)
        if (token.isEmpty() || token.any { it.code !in 33..126 }) throw DirectFailure("请填写密钥本身，不含空格和 Bearer 前缀")
        if (name.isEmpty() || name.length > 200 || (gemini && !name.matches(Regex("[A-Za-z0-9._-]+"))))
            throw DirectFailure("请检查模型名称")
        val endpoint = if (gemini) "$root/v1beta/models/$name:streamGenerateContent?alt=sse" else "$root/chat/completions"
        val body = buildJsonObject {
            if (!gemini) { put("model", name); put("stream", true) }
            putJsonArray(if (gemini) "contents" else "messages") {
                turns.takeLast(11).forEach { turn ->
                    addJsonObject {
                        put("role", if (gemini && turn.role == "assistant") "model" else turn.role)
                        if (gemini) putJsonArray("parts") { addJsonObject { put("text", turn.content) } }
                        else put("content", turn.content)
                    }
                }
            }
        }
        return Request.Builder().url(endpoint).apply {
            if (gemini) header("x-goog-api-key", token) else header("Authorization", "Bearer $token")
        }.post(body.toString().toRequestBody("application/json".toMediaType())).build()
    }

    fun deviceCall(model: DeviceModel, frame: JsonObject): Call {
        val native = request(model.base, model.model, model.key, model.gemini, emptyList())
        val data = frame.getValue("body").jsonObject
        val stream = frame.getValue("stream").jsonPrimitive.boolean
        require(data[if (model.gemini) "contents" else "messages"] is JsonArray)
        val payload = if (model.gemini) data else buildJsonObject {
            data.forEach { (k, v) -> put(k, v) }
            put("model", clean(model.model))
            put("stream", stream)
        }
        val builder = native.newBuilder()
        if (model.gemini && !stream) builder.url(native.url.toString().replace(":streamGenerateContent?alt=sse", ":generateContent"))
        return client.newCall(builder.post(payload.toString().toRequestBody("application/json".toMediaType())).build())
    }

    fun read(response: Response, gemini: Boolean, publish: (String) -> Unit) {
        if (!response.isSuccessful) throw DirectFailure("HTTP " + response.code + " · " + when (response.code) {
            401 -> "请核对本机密钥"
            403 -> "请检查校园网或模型权限"
            429 -> "请检查调用额度"
            else -> "请检查模型、协议和地址"
        })
        val source = response.body?.source() ?: throw DirectFailure("服务没有返回数据")
        val answer = StringBuilder()
        var finished = false
        var total = 0
        val json = response.header("Content-Type").orEmpty().contains("application/json")
        while (!source.exhausted()) {
            val raw = if (json) {
                if (source.request(4_000_001L)) throw DirectFailure("回复过长")
                finished = true
                source.readUtf8()
            } else {
                val line = if (source.indexOf(10.toByte(), 0L, 262145L) >= 0) source.readUtf8LineStrict(262144L)
                    else if (source.buffer.size <= 262144) source.readUtf8() else throw DirectFailure("响应过长")
                total += line.length + 1
                if (total > 4_000_000) throw DirectFailure("响应过长")
                if (!line.startsWith("data:")) continue
                line.removePrefix("data:").trim()
            }
            if (raw == "[DONE]") { finished = true; break }
            if (raw.isBlank()) continue
            val obj = Json.parseToJsonElement(raw).jsonObject
            if ("error" in obj) throw DirectFailure("模型返回错误，请检查协议及权限")
            val choice = obj[if (gemini) "candidates" else "choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
            if (choice[if (gemini) "finishReason" else "finish_reason"]?.jsonPrimitive?.contentOrNull != null) finished = true
            val text = if (gemini) choice["content"]?.jsonObject?.get("parts")?.jsonArray?.joinToString("") {
                if (it.jsonObject["thought"]?.jsonPrimitive?.booleanOrNull == true) ""
                else it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            } else (choice["delta"] ?: choice["message"])?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            if (!text.isNullOrEmpty()) {
                answer.append(text)
                if (answer.length > 64000) throw DirectFailure("回复过长，请缩短问题")
                publish(answer.toString())
            }
        }
        if (!finished || answer.isBlank()) throw DirectFailure("未收到完整文字回复，请重试")
    }

    fun stream(request: Request, gemini: Boolean) = callbackFlow<String> {
        val call = client.newCall(request)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { close(DirectFailure("直连失败，请检查网络和 HTTPS 地址")) }
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { read(it, gemini) { text -> trySend(text) } }
                    close()
                } catch (e: Exception) {
                    close(e as? DirectFailure ?: DirectFailure("响应中断或协议不匹配"))
                }
            }
        })
        awaitClose { call.cancel() }
    }.conflate()
}
