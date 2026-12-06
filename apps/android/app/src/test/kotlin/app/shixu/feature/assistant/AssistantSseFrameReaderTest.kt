package app.shixu.feature.assistant

import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class AssistantSseFrameReaderTest {
    @Test fun `comments CRLF and multiline data preserve a complete event`() {
        val reader = AssistantSseFrameReader(Buffer().writeUtf8(": keepalive\r\nevent: delta\r\ndata: {\"type\":\"delta\",\r\ndata: \"payload\":{\"content\":\"中文\"}}\r\n\r\n"))
        val frame = requireNotNull(reader.next())
        assertEquals("delta", frame.event)
        assertEquals("{\"type\":\"delta\",\n\"payload\":{\"content\":\"中文\"}}", frame.data)
        assertNull(reader.next())
    }
    @Test fun `heartbeat empty data and unknown fields do not end the stream`() {
        val reader = AssistantSseFrameReader(Buffer().writeUtf8(": heartbeat\n\nid: 1\nretry: 500\n\nevent: delta\ndata: hello\n\n"))
        assertEquals(AssistantSseFrame("delta", "hello"), reader.next())
        assertNull(reader.next())
    }
    @Test fun `unterminated final frame is discarded`() {
        val reader = AssistantSseFrameReader(Buffer().writeUtf8("event: done\ndata: {\"type\":\"done\"}"))
        assertNull(reader.next())
    }
    @Test fun `oversized event is rejected before decoding`() {
        val reader = AssistantSseFrameReader(Buffer().writeUtf8("data: ${"x".repeat(65)}\n\n"), maxEventBytes = 64)
        assertThrows(IOException::class.java) { reader.next() }
    }
    @Test fun `multiline cumulative event size is bounded`() {
        val reader = AssistantSseFrameReader(Buffer().writeUtf8("data: ${"x".repeat(28)}\ndata: ${"y".repeat(28)}\n\n"), maxEventBytes = 64)
        assertThrows(IOException::class.java) { reader.next() }
    }
}
