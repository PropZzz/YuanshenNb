package app.shixu.feature.capture

internal data class OverlayPoint(val x: Int, val y: Int)

internal data class OverlayDismissCircle(val centerX: Float, val centerY: Float, val radius: Float) {
    fun contains(x: Float, y: Float): Boolean {
        val dx = x - centerX
        val dy = y - centerY
        return radius > 0 && dx * dx + dy * dy <= radius * radius
    }
}

internal object OverlayGeometry {
    fun snapX(x: Int, viewportWidth: Int, bubbleSize: Int, edgeMargin: Int): Int {
        val maxX = (viewportWidth - bubbleSize).coerceAtLeast(0)
        val margin = edgeMargin.coerceIn(0, maxX / 2)
        return if (x + bubbleSize / 2f < viewportWidth / 2f) margin else maxX - margin
    }

    fun idleX(anchorX: Int, viewportWidth: Int, bubbleSize: Int): Int =
        snapX(anchorX, viewportWidth, bubbleSize, edgeMargin = 0)

    fun clampPosition(x: Int, y: Int, viewportWidth: Int, viewportHeight: Int, bubbleSize: Int): OverlayPoint =
        OverlayPoint(x.coerceIn(0, (viewportWidth - bubbleSize).coerceAtLeast(0)), y.coerceIn(0, (viewportHeight - bubbleSize).coerceAtLeast(0)))
}

internal enum class OverlayRelease { TAP, DRAG, LONG_PRESS, CANCELLED }

internal class OverlayGestureState(private val touchSlop: Float) {
    var active: Boolean = false
        private set
    var dragging: Boolean = false
        private set
    private var startX = 0f
    private var startY = 0f
    private var longPressed = false

    fun begin(x: Float, y: Float) {
        startX = x
        startY = y
        active = true
        dragging = false
        longPressed = false
    }

    fun move(x: Float, y: Float): Boolean {
        if (!active || longPressed) return false
        val dx = x - startX
        val dy = y - startY
        if (dx * dx + dy * dy > touchSlop * touchSlop) dragging = true
        return dragging
    }

    fun markLongPress(): Boolean {
        if (!active || dragging || longPressed) return false
        longPressed = true
        return true
    }

    fun finish(cancelled: Boolean = false): OverlayRelease {
        val result = when {
            cancelled || !active -> OverlayRelease.CANCELLED
            dragging -> OverlayRelease.DRAG
            longPressed -> OverlayRelease.LONG_PRESS
            else -> OverlayRelease.TAP
        }
        active = false
        return result
    }
}

internal object OverlayMotionPolicy {
    const val IDLE_DELAY_MILLIS = 3_000L
    const val IDLE_ALPHA = 0.65f
    fun durationMillis(duration: Long, animationsEnabled: Boolean): Long = if (animationsEnabled) duration else 0L
    fun canIdle(attached: Boolean, expanded: Boolean, touchActive: Boolean): Boolean = attached && !expanded && !touchActive
}
