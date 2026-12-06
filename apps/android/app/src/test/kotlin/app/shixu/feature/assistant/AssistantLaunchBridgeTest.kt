package app.shixu.feature.assistant

import app.shixu.core.network.generated.models.AssistantUIContext
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class AssistantLaunchBridgeTest {
    private val launch = AssistantLaunchRequest(AssistantUIContext(activeRoute = "energy", focusedDay = LocalDate.of(2026, 12, 6)), "帮我减负", true)
    @Test fun `launch handoff is one use and keeps generated context prompt and autosend`() {
        val bridge = AssistantLaunchBridge()
        val token = bridge.request("owner:1", launch)
        assertEquals(launch, bridge.consume(token, "owner:1"))
        assertNull(bridge.consume(token, "owner:1"))
    }
    @Test fun `account epoch change discards pending launch and never sends old prompt`() {
        val bridge = AssistantLaunchBridge()
        val token = bridge.request("owner:1", launch)
        assertNull(bridge.consume(token, "owner:2"))
        assertNull(bridge.consume(token, "owner:1"))
    }
    @Test fun `latest launch replaces earlier context without accepting external token`() {
        val bridge = AssistantLaunchBridge()
        val old = bridge.request("owner:1", launch)
        val latest = bridge.request("owner:1", launch.copy(initialPrompt = "调整这天"))
        assertNull(bridge.consume(old, "owner:1"))
        assertNull(bridge.consume("untrusted", "owner:1"))
        assertEquals("调整这天", bridge.consume(latest, "owner:1")?.initialPrompt)
    }
}
