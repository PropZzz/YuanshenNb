package app.shixu.feature.capture

import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** One-use, process-local handoff. Exported share intents cannot request unattended recording. */
@Singleton
class CaptureOverlayBridge @Inject constructor() {
    data class Request(val action: String, val sessionKey: String, val deliver: (CaptureMedia) -> Unit)
    private val pending = mutableMapOf<String, Request>()
    fun request(action: String, sessionKey: String, deliver: (CaptureMedia) -> Unit): String {
        pending.clear()
        return UUID.randomUUID().toString().also { pending[it] = Request(action, sessionKey, deliver) }
    }
    fun consume(token: String?): Request? = token?.let { pending.remove(it) }
    fun clear() { pending.clear() }
}
