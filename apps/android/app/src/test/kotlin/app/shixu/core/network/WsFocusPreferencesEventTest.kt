package app.shixu.core.network

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WsFocusPreferencesEventTest {
 @Test fun cloudPreferenceEventParsesAndIsAccountAndGenerationScoped() {
  val owner = UUID.randomUUID()
  val raw = """{"version":1,"eventId":"8c102872-e018-4d01-a2cb-a9536f582123","occurredAt":"2026-12-11T04:00:00Z","type":"planning.updated","payload":{"userId":"$owner","scope":"preferences","action":"updated","itemIds":["$owner"]}}"""
  val event = WsEventParser.parse(raw) as WsEvent.PlanningUpdated
  assertFalse(event.appliesToPreferences(owner, 5))
  assertFalse(event.copy(socketGeneration = 4).appliesToPreferences(owner, 5))
  assertFalse(event.copy(socketGeneration = 5).appliesToPreferences(UUID.randomUUID(), 5))
  assertTrue(event.copy(socketGeneration = 5).appliesToPreferences(owner, 5))
 }
}
