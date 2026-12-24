package primigenum.blood.keyboard

// Pure cursor-slide math: no Android imports so the gesture thresholds and caret clamping
// stay unit-testable on the JVM.

import kotlin.math.abs
import kotlin.math.floor

object CursorSlide {
    const val STEP_DP = 20f

    /**
     * Signed number of complete steps between the pointer and its anchor. Symmetric around
     * zero so moving back by the same distance undoes the previous step.
     */
    fun stepsBetween(x: Float, anchorX: Float, stepPx: Float): Int {
        if (stepPx <= 0f) return 0
        val dx = x - anchorX
        if (dx == 0f) return 0
        val steps = floor(abs(dx) / stepPx).toInt()
        return if (dx > 0f) steps else -steps
    }

    fun shouldEnterCursorMode(dx: Float, dy: Float, slop: Float): Boolean =
        abs(dx) > slop && abs(dx) >= abs(dy)

    fun shouldCancelVertical(dx: Float, dy: Float, slop: Float): Boolean =
        abs(dy) > slop && abs(dy) > abs(dx)
}

object CursorMotion {
    /** Edge of a non-collapsed selection to collapse to: right = max, left = min. */
    fun selectionEdge(selStart: Int, selEnd: Int, direction: Int): Int =
        if (direction > 0) maxOf(selStart, selEnd) else minOf(selStart, selEnd)

    /** Caret destination after [steps], clamped by the characters available on each side. */
    fun moveCaret(caret: Int, steps: Int, charsBefore: Int, charsAfter: Int): Int {
        if (steps == 0) return caret
        val before = minOf(charsBefore.coerceAtLeast(0), caret.coerceAtLeast(0))
        val after = charsAfter.coerceAtLeast(0)
        val delta = if (steps > 0) minOf(steps, after) else maxOf(steps, -before)
        return caret + delta
    }
}
