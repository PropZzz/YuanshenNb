package app.shixu.feature.focus

import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

@Singleton
class SharedFocusTimer @Inject constructor() {
    internal val state = MutableStateFlow(FocusTimerState())
    internal val busy = MutableStateFlow(false)
    internal var storage: SharedPreferences? = null
    private var owner: UUID? = null

    @Synchronized
    internal fun bind(user: UUID?, now: Long = System.currentTimeMillis()) {
        if (user == owner) return
        owner = user
        val prefs = storage
        state.value = if (user == null || prefs == null || prefs.getString("owner", null) != user.toString()) {
            FocusTimerState()
        } else runCatching {
            FocusTimerState(
                mode = FocusTimerMode.valueOf(prefs.getString("mode", null)!!),
                presetMinutes = prefs.getInt("preset", 25),
                targetSeconds = prefs.getLong("target", 1500),
                isRunning = prefs.getBoolean("running", false),
                startedAtEpochMs = prefs.getLong("start", 0).takeIf { it > 0 },
                deadlineAtEpochMs = prefs.getLong("end", 0).takeIf { it > 0 },
                pausedSeconds = prefs.getLong("paused", 1500),
                displaySeconds = prefs.getLong("display", 1500),
                progress = prefs.getFloat("progress", 0f),
                selectedTaskId = prefs.getString("task", null)?.let(UUID::fromString),
            )
        }.getOrDefault(FocusTimerState())
        tick(now)
        save()
    }

    @Synchronized
    internal fun clear() {
        owner = null
        state.value = FocusTimerState()
        storage?.edit { clear() }
    }

    @Synchronized
    internal fun save() {
        val user = owner ?: return
        val t = state.value
        storage?.edit {
            putString("owner", user.toString())
            putString("mode", t.mode.name)
            putInt("preset", t.presetMinutes)
            putLong("target", t.targetSeconds)
            putBoolean("running", t.isRunning)
            putLong("start", t.startedAtEpochMs ?: 0)
            putLong("end", t.deadlineAtEpochMs ?: 0)
            putLong("paused", t.pausedSeconds)
            putLong("display", t.displaySeconds)
            putFloat("progress", t.progress)
            putString("task", t.selectedTaskId?.toString())
        }
    }

    internal fun tick(now: Long): Boolean {
        val before = state.value
        if (!before.isRunning) return false
        val after = before.atTime(now)
        return state.compareAndSet(before, after) && !after.isRunning
    }

    internal fun toggle(now: Long) {
        state.update { t ->
            when {
                t.isRunning -> t.atTime(now).let {
                    it.copy(isRunning = false, startedAtEpochMs = null, deadlineAtEpochMs = null, pausedSeconds = it.displaySeconds)
                }
                t.mode == FocusTimerMode.FLOW -> t.copy(isRunning = true, startedAtEpochMs = now - t.pausedSeconds * 1000)
                else -> {
                    val seconds = t.displaySeconds.takeIf { it > 0 } ?: t.targetSeconds
                    t.copy(isRunning = true, startedAtEpochMs = now, deadlineAtEpochMs = now + seconds * 1000,
                        displaySeconds = seconds).atTime(now)
                }
            }
        }
    }

    internal fun reset() {
        state.update { t ->
            val seconds = if (t.mode == FocusTimerMode.POMODORO) t.targetSeconds else 0L
            t.copy(isRunning = false, startedAtEpochMs = null, deadlineAtEpochMs = null,
                pausedSeconds = seconds, displaySeconds = seconds, progress = 0f)
        }
    }
}

internal val FocusTimerState.finished: Boolean
    get() = !isRunning && mode == FocusTimerMode.POMODORO && displaySeconds == 0L

internal val FocusTimerState.paused: Boolean
    get() = !isRunning && displaySeconds > 0 && (mode == FocusTimerMode.FLOW || displaySeconds < targetSeconds)

internal val FocusTimerState.hasSession: Boolean
    get() = isRunning || paused

internal fun FocusTimerState.atTime(now: Long): FocusTimerState {
    if (!isRunning) return this
    if (mode == FocusTimerMode.FLOW) {
        val elapsed = ((now - (startedAtEpochMs ?: now)) / 1000).coerceAtLeast(0)
        return copy(displaySeconds = elapsed, progress = elapsed % 3600 / 3600f)
    }
    val remaining = ((deadlineAtEpochMs ?: now) - now + 999).div(1000).coerceIn(0, targetSeconds)
    return if (remaining == 0L) copy(isRunning = false, deadlineAtEpochMs = null,
        pausedSeconds = targetSeconds, displaySeconds = 0, progress = 1f)
    else copy(displaySeconds = remaining, progress = 1f - remaining.toFloat() / targetSeconds)
}
