package app.shixu.core.network

import org.junit.Assert.*
import org.junit.Test
import app.shixu.core.data.forAccount
import app.shixu.core.network.generated.models.WsAssistantUpdatedPayload
import java.util.UUID

class WsAssistantEventTest {
    private fun envelope(payload: String) = """{"version":1,"eventId":"8c102872-e018-4d01-a2cb-a9536f582123","occurredAt":"2026-12-06T09:00:00Z","type":"assistant.updated","payload":$payload}"""

    @Test fun `assistant invalidation scopes parse from generated contract`() {
        for (scope in listOf("sessions", "messages", "providers")) {
            assertNotNull(scope, WsEventParser.parse(envelope("""{"userId":"8c102872-e018-4d01-a2cb-a9536f582124","scope":"$scope"}""")))
        }
    }

    @Test fun `malformed assistant invalidation is ignored`() {
        for (payload in listOf("{}", """{"scope":"messages"}""", """{"userId":"invalid","scope":"sessions"}""", """{"userId":"8c102872-e018-4d01-a2cb-a9536f582124","scope":"unknown"}""")) {
            assertNull(WsEventParser.parse(envelope(payload)))
        }
    }

    @Test fun `coordinator rejects another owner unstamped and old socket generation`() {
        val owner = UUID.fromString("8c102872-e018-4d01-a2cb-a9536f582124")
        val parsed = WsEventParser.parse(envelope("""{"userId":"$owner","scope":"messages","sessionId":"8c102872-e018-4d01-a2cb-a9536f582125"}""")) as WsEvent.AssistantUpdated
        assertEquals(WsAssistantUpdatedPayload.Scope.messages, parsed.payload.scope)
        assertNotNull(parsed.payload.sessionId)
        assertNull(parsed.forAccount(owner, 5, 10))
        assertNull(parsed.copy(socketGeneration = 9).forAccount(owner, 5, 10))
        assertNull(parsed.copy(socketGeneration = 10).forAccount(UUID.randomUUID(), 5, 10))
        assertEquals("$owner:5", parsed.copy(socketGeneration = 10).forAccount(owner, 5, 10)?.accountKey)
    }
}
