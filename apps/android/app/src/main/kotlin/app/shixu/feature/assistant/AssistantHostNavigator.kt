package app.shixu.feature.assistant

import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModel
import app.shixu.core.data.AppSessionState
import app.shixu.core.data.AuthRepository
import app.shixu.feature.capture.QuickCaptureActivity
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** Context and unattended prompts stay in process memory; exported intents carry only a one-use token. */
@HiltViewModel
class AssistantHostNavigator @Inject constructor(private val auth: AuthRepository, private val bridge: AssistantLaunchBridge, private val calendar: AssistantCalendarBridge) : ViewModel() {
    fun consumeCalendar(token: String): java.time.LocalDate? {
        val session = auth.sessionState.value as? AppSessionState.Authenticated ?: return null
        return calendar.consume(token, "${session.user.id}:${auth.sessionEpoch.value}")
    }
    fun open(context: Context, request: AssistantLaunchRequest) {
        val session = auth.sessionState.value as? AppSessionState.Authenticated ?: return
        val owner = "${session.user.id}:${auth.sessionEpoch.value}"
        val token = bridge.request(owner, request)
        context.startActivity(Intent(context, QuickCaptureActivity::class.java).putExtra(QuickCaptureActivity.EXTRA_ASSISTANT_LAUNCH, token))
    }
}
