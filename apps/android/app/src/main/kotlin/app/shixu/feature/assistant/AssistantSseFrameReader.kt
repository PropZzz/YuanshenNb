package app.shixu.feature.assistant

import okio.BufferedSource
import java.io.IOException

internal data class AssistantSseFrame(val event: String?, val data: String)

internal class AssistantSseFrameReader(private val source: BufferedSource, private val maxEventBytes: Long = 2L * 1024 * 1024) {
    private var firstLine = true

    fun next(): AssistantSseFrame? {
        var event: String? = null
        val data = mutableListOf<String>()
        var bytes = 0L
        while (!source.exhausted()) {
            // Bound the line search before readUtf8Line allocates an untrusted string.
            val newline = source.indexOf('\n'.code.toByte(), 0, maxEventBytes + 1)
            if (newline < 0 && source.buffer.size > maxEventBytes) throw IOException("助手流式事件超过大小限制")
            var line = source.readUtf8Line() ?: return null
            if (firstLine) { line = line.removePrefix("\uFEFF"); firstLine = false }
            if (line.isEmpty()) {
                if (data.isNotEmpty()) return AssistantSseFrame(event, data.joinToString("\n"))
                event = null
                bytes = 0
                continue
            }
            bytes += line.toByteArray(Charsets.UTF_8).size + 1
            if (bytes > maxEventBytes) throw IOException("助手流式事件超过大小限制")
            if (line.startsWith(':')) continue
            val field = line.substringBefore(':')
            val value = if (':' in line) line.substringAfter(':').removePrefix(" ") else ""
            when (field) {
                "event" -> event = value
                "data" -> data += value
            }
        }
        // A dispatch requires the terminating blank line. A partial done must never commit UI state.
        return null
    }
}
