package app.shixu.feature.capture

import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow

enum class HoldRecordingState { HOLDING, RELEASED, CANCELLED }

/** One-use, process-local handoff. Exported share intents cannot request unattended recording. */
@Singleton
class CaptureOverlayBridge @Inject constructor() {
    data class Request(val action: String, val sessionKey: String, val deliver: (CaptureMedia) -> Unit, val holdState: MutableStateFlow<HoldRecordingState>? = null)
    private val pending = mutableMapOf<String, Request>()
    private val held = mutableMapOf<String, Request>()
    fun request(action: String, sessionKey: String, deliver: (CaptureMedia) -> Unit): String {
        clear()
        return UUID.randomUUID().toString().also { token ->
            val request = Request(action, sessionKey, deliver, if (action == "record_hold") MutableStateFlow(HoldRecordingState.HOLDING) else null)
            pending[token] = request
            if (request.holdState != null) held[token] = request
        }
    }
    fun consume(token: String?): Request? = token?.let { pending.remove(it) }
    fun releaseHold(token: String, cancelled: Boolean) {
        held.remove(token)?.holdState?.value = if (cancelled) HoldRecordingState.CANCELLED else HoldRecordingState.RELEASED
    }
    fun clear() {
        held.values.forEach { it.holdState?.value = HoldRecordingState.CANCELLED }
        held.clear()
        pending.clear()
    }
}
