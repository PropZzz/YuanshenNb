package app.shixu.feature.focus

import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

class SharedFocusTimerTest {
    private val timer = SharedFocusTimer()

    @Test fun countdownResumesAndStopsAtDeadline() {
        timer.toggle(1000)
        timer.toggle(11300)
        assertEquals(1490L, timer.state.value.displaySeconds)
        timer.toggle(30000)
        assertFalse(timer.tick(1519999))
        assertEquals(1L, timer.state.value.displaySeconds)
        assertTrue(timer.tick(1520000))
        assertEquals(0L, timer.state.value.displaySeconds)
        assertFalse(timer.tick(1530000))
        timer.toggle(1540000)
        assertEquals(1500L, timer.state.value.displaySeconds)
    }

    @Test fun flowExcludesPausedTimeAndResets() {
        timer.state.value = FocusTimerState(mode = FocusTimerMode.FLOW, displaySeconds = 0, pausedSeconds = 0)
        timer.toggle(1000)
        timer.toggle(18000)
        timer.toggle(50000)
        timer.tick(54000)
        assertEquals(21L, timer.state.value.displaySeconds)
        timer.reset()
        assertFalse(timer.state.value.isRunning)
        assertEquals(0L, timer.state.value.displaySeconds)
    }

    @Test fun accountChangeClearsRunningTimer() {
        val user = UUID.randomUUID()
        timer.bind(user)
        timer.toggle(1000)
        timer.bind(user)
        assertTrue(timer.state.value.isRunning)
        timer.bind(UUID.randomUUID())
        assertEquals(FocusTimerState(), timer.state.value)
    }
}
