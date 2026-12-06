package app.shixu.feature.assistant

import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Only random one-use tokens cross Activity intents; dates remain bound to the current account epoch. */
@Singleton
class AssistantCalendarBridge @Inject constructor() {
    private var pending: Triple<String, String, LocalDate>? = null
    @Synchronized fun request(owner: String, day: LocalDate): String = UUID.randomUUID().toString().also { pending = Triple(it, owner, day) }
    @Synchronized fun consume(token: String, owner: String): LocalDate? {
        val value = pending
        pending = null
        return value?.takeIf { it.first == token && it.second == owner }?.third
    }
    companion object { const val EXTRA_TOKEN = "app.shixu.assistant.CALENDAR_TOKEN" }
}
