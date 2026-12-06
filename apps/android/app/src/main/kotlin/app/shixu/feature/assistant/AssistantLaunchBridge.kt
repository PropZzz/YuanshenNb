package app.shixu.feature.assistant

import app.shixu.core.network.generated.models.AssistantUIContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class AssistantLaunchRequest(val uiContext: AssistantUIContext?, val initialPrompt: String? = null, val autoSend: Boolean = false)

@Singleton
class AssistantLaunchBridge @Inject constructor() {
    private val pending = mutableMapOf<String, Pair<String, AssistantLaunchRequest>>()
    @Synchronized fun request(owner: String, launch: AssistantLaunchRequest): String {
        pending.clear()
        return UUID.randomUUID().toString().also { pending[it] = owner to launch }
    }
    @Synchronized fun consume(token: String?, owner: String): AssistantLaunchRequest? =
        pending.remove(token)?.takeIf { it.first == owner }?.second
}
