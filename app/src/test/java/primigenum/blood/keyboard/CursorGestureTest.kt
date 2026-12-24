package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorGestureTest {

    @Test
    fun stepIsTwentyDp() {
        assertEquals(20f, CursorSlide.STEP_DP, 0f)
    }

    @Test
    fun stepsBetweenIsSymmetricAndZeroInsideOneStep() {
        val step = 52.5f
        assertEquals(0, CursorSlide.stepsBetween(100f, 100f, step))
        assertEquals(0, CursorSlide.stepsBetween(100f + 0.9f * step, 100f, step))
        assertEquals(0, CursorSlide.stepsBetween(100f - 0.9f * step, 100f, step))
        assertEquals(1, CursorSlide.stepsBetween(100f + step, 100f, step))
        assertEquals(-1, CursorSlide.stepsBetween(100f - step, 100f, step))
        assertEquals(2, CursorSlide.stepsBetween(100f + 2.9f * step, 100f, step))
        assertEquals(-2, CursorSlide.stepsBetween(100f - 2.9f * step, 100f, step))
        assertEquals(0, CursorSlide.stepsBetween(100f, 100f, 0f))
        assertEquals(0, CursorSlide.stepsBetween(100f, 100f, -5f))
    }

    @Test
    fun horizontalSlideEntersCursorModeOnlyPastSlop() {
        val slop = 8f
        assertFalse(CursorSlide.shouldEnterCursorMode(8f, 0f, slop))
        assertTrue(CursorSlide.shouldEnterCursorMode(8.1f, 0f, slop))
        assertTrue(CursorSlide.shouldEnterCursorMode(-9f, 4f, slop))
        assertTrue(CursorSlide.shouldEnterCursorMode(9f, -9f, slop))
        assertFalse(CursorSlide.shouldEnterCursorMode(9f, 10f, slop))
        assertFalse(CursorSlide.shouldEnterCursorMode(0f, 2f, slop))
    }

    @Test
    fun verticalSlideCancelsOnlyWhenItDominates() {
        val slop = 8f
        assertFalse(CursorSlide.shouldCancelVertical(0f, 8f, slop))
        assertTrue(CursorSlide.shouldCancelVertical(0f, 8.1f, slop))
        assertTrue(CursorSlide.shouldCancelVertical(-3f, -9f, slop))
        assertFalse(CursorSlide.shouldCancelVertical(10f, 9f, slop))
        assertFalse(CursorSlide.shouldCancelVertical(9f, 9f, slop))
        assertFalse(CursorSlide.shouldCancelVertical(0f, 0f, slop))
    }

    @Test
    fun selectionEdgePicksMaxToTheRightAndMinToTheLeft() {
        assertEquals(12, CursorMotion.selectionEdge(3, 12, 1))
        assertEquals(12, CursorMotion.selectionEdge(12, 3, 2))
        assertEquals(3, CursorMotion.selectionEdge(3, 12, -1))
        assertEquals(3, CursorMotion.selectionEdge(12, 3, -2))
        assertEquals(7, CursorMotion.selectionEdge(7, 7, 1))
    }

    @Test
    fun moveCaretClampsByAvailableCharacters() {
        assertEquals(5, CursorMotion.moveCaret(5, 0, 5, 5))
        assertEquals(7, CursorMotion.moveCaret(5, 2, 5, 5))
        assertEquals(10, CursorMotion.moveCaret(5, 9, 5, 5))
        assertEquals(5, CursorMotion.moveCaret(5, 3, 5, 0))
        assertEquals(3, CursorMotion.moveCaret(5, -2, 5, 5))
        assertEquals(0, CursorMotion.moveCaret(5, -9, 5, 5))
        assertEquals(5, CursorMotion.moveCaret(5, -3, 0, 5))
        assertEquals(0, CursorMotion.moveCaret(2, -4, 9, 9))
        assertEquals(4, CursorMotion.moveCaret(8, -4, 9, 9))
        assertEquals(3, CursorMotion.moveCaret(3, 2, -4, -1))
    }
}
