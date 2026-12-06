package app.shixu.feature.capture

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayInteractionTest {
    @Test fun `dismiss target accepts its circular boundary but rejects square corners`() {
        val target = OverlayDismissCircle(200f, 700f, 36f)
        assertTrue(target.contains(200f, 700f))
        assertTrue(target.contains(236f, 700f))
        assertFalse(target.contains(236f, 736f))
        assertFalse(target.contains(200f, 737f))
    }

    @Test fun `edge docking keeps an active margin while idle moves closer to same edge`() {
        assertEquals(8, OverlayGeometry.snapX(90, 400, 56, 8))
        assertEquals(336, OverlayGeometry.snapX(240, 400, 56, 8))
        assertEquals(0, OverlayGeometry.idleX(8, 400, 56))
        assertEquals(344, OverlayGeometry.idleX(336, 400, 56))
    }

    @Test fun `docking and dragging remain valid in very small windows`() {
        assertEquals(0, OverlayGeometry.snapX(100, 40, 56, 8))
        assertEquals(OverlayPoint(0, 0), OverlayGeometry.clampPosition(-40, 800, 40, 40, 56))
        assertEquals(OverlayPoint(344, 744), OverlayGeometry.clampPosition(900, 900, 400, 800, 56))
    }

    @Test fun `motion below touch slop remains a tap`() {
        val gesture = OverlayGestureState(10f)
        gesture.begin(100f, 100f)
        assertFalse(gesture.move(106f, 108f))
        assertEquals(OverlayRelease.TAP, gesture.finish())
        assertFalse(gesture.active)
    }

    @Test fun `drag cancels long press and cannot turn back into tap`() {
        val gesture = OverlayGestureState(10f)
        gesture.begin(100f, 100f)
        assertTrue(gesture.move(111f, 100f))
        assertFalse(gesture.markLongPress())
        assertTrue(gesture.move(100f, 100f))
        assertEquals(OverlayRelease.DRAG, gesture.finish())
    }

    @Test fun `long press only fires once and release never opens assistant`() {
        val gesture = OverlayGestureState(10f)
        gesture.begin(0f, 0f)
        assertTrue(gesture.markLongPress())
        assertFalse(gesture.markLongPress())
        assertFalse(gesture.move(200f, 0f))
        assertEquals(OverlayRelease.LONG_PRESS, gesture.finish())
    }

    @Test fun `cancelled drag never commits dismissal or a tap`() {
        val gesture = OverlayGestureState(10f)
        gesture.begin(0f, 0f)
        gesture.move(40f, 40f)
        assertEquals(OverlayRelease.CANCELLED, gesture.finish(cancelled = true))
        assertFalse(gesture.active)
        assertFalse(gesture.markLongPress())
    }

    @Test fun `fresh touch resets previous drag and long press state`() {
        val gesture = OverlayGestureState(10f)
        gesture.begin(0f, 0f)
        gesture.move(40f, 40f)
        gesture.finish()
        gesture.begin(20f, 20f)
        assertFalse(gesture.dragging)
        assertEquals(OverlayRelease.TAP, gesture.finish())
    }

    @Test fun `idle waits three seconds and cannot run during interaction expansion or teardown`() {
        assertEquals(3_000L, OverlayMotionPolicy.IDLE_DELAY_MILLIS)
        assertEquals(0.65f, OverlayMotionPolicy.IDLE_ALPHA)
        assertTrue(OverlayMotionPolicy.canIdle(attached = true, expanded = false, touchActive = false))
        assertFalse(OverlayMotionPolicy.canIdle(attached = false, expanded = false, touchActive = false))
        assertFalse(OverlayMotionPolicy.canIdle(attached = true, expanded = true, touchActive = false))
        assertFalse(OverlayMotionPolicy.canIdle(attached = true, expanded = false, touchActive = true))
    }

    @Test fun `disabled system animations make every transition immediate`() {
        assertEquals(0L, OverlayMotionPolicy.durationMillis(240L, animationsEnabled = false))
        assertEquals(240L, OverlayMotionPolicy.durationMillis(240L, animationsEnabled = true))
    }
}
