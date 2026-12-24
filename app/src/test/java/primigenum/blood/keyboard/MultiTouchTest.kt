package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MultiTouchTest {

    private fun positioned(id: String, action: KeyAction = KeyAction.TEXT): PositionedKey {
        val spec = KeySpec(
            id = id,
            label = id,
            action = action,
            isLetter = action == KeyAction.TEXT,
        )
        return PositionedKey(spec, KeyRect(100f, 200f, 200f, 300f))
    }

    private fun key(id: String): PositionedKey = positioned(id)

    @Test
    fun slopGrowsKeyRectOnEverySideAndRejectsLargerDrift() {
        val rect = KeyRect(100f, 200f, 200f, 300f)
        val slop = 21f
        assertTrue(KeyTouchSlop.contains(rect, 150f, 250f, slop))
        assertTrue(KeyTouchSlop.contains(rect, 100f, 200f, slop))
        assertTrue(KeyTouchSlop.contains(rect, 79f, 250f, slop))
        assertTrue(KeyTouchSlop.contains(rect, 220.9f, 250f, slop))
        assertTrue(KeyTouchSlop.contains(rect, 150f, 179f, slop))
        assertTrue(KeyTouchSlop.contains(rect, 150f, 320.9f, slop))
        assertFalse(KeyTouchSlop.contains(rect, 78.9f, 250f, slop))
        assertFalse(KeyTouchSlop.contains(rect, 221f, 250f, slop))
        assertFalse(KeyTouchSlop.contains(rect, 150f, 178.9f, slop))
        assertFalse(KeyTouchSlop.contains(rect, 150f, 321f, slop))
        // Zero or negative slop behaves like the exact half-open key rect.
        assertTrue(KeyTouchSlop.contains(rect, 100f, 200f, 0f))
        assertFalse(KeyTouchSlop.contains(rect, 99.9f, 200f, -5f))
        assertFalse(KeyTouchSlop.contains(rect, 200f, 200f, 0f))
    }

    @Test
    fun concurrentPointersCommitInReleaseOrder() {
        val pointers = ActivePointers()
        val j = key("j")
        val a = key("a")
        val jGesture = PointerGesture(0, PointerKind.KEY, j, 150f, 250f)
        val aGesture = PointerGesture(1, PointerKind.KEY, a, 150f, 250f)
        pointers.add(jGesture)
        pointers.add(aGesture)
        assertEquals(2, pointers.size)
        val commits = ArrayList<String>()
        val first = pointers.remove(0)
        assertSame(jGesture, first)
        first!!.releaseCommitKey(150f, 250f, 21f)?.let { commits.add(it.key.label) }
        // Removing finger 0 leaves finger 1 active and its state intact.
        assertEquals(1, pointers.size)
        assertSame(aGesture, pointers.get(1))
        val second = pointers.remove(1)
        second!!.releaseCommitKey(150f, 250f, 21f)?.let { commits.add(it.key.label) }
        assertEquals(listOf("j", "a"), commits)
        assertTrue(pointers.isEmpty)
    }

    @Test
    fun overlappingJajajajaPairsKeepAllEightLetters() {
        val pointers = ActivePointers()
        val j = key("j")
        val a = key("a")
        val commits = ArrayList<String>()
        repeat(4) {
            val jGesture = PointerGesture(0, PointerKind.KEY, j, 150f, 250f)
            val aGesture = PointerGesture(1, PointerKind.KEY, a, 150f, 250f)
            pointers.add(jGesture)
            pointers.add(aGesture)
            // Right thumb releases first, left thumb second (the overlap that used to drop both).
            pointers.remove(0)!!.releaseCommitKey(150f, 250f, 21f)?.let { commits.add(it.key.label) }
            pointers.remove(1)!!.releaseCommitKey(150f, 250f, 21f)?.let { commits.add(it.key.label) }
        }
        assertEquals("jajajaja", commits.joinToString(""))
        assertTrue(pointers.isEmpty)
    }

    @Test
    fun releaseWithinSlopCommitsAndBeyondSlopCancels() {
        val j = key("j")
        val gesture = PointerGesture(0, PointerKind.KEY, j, 150f, 250f)
        assertNull(gesture.releaseCommitKey(78f, 250f, 21f))
        assertSame(j, gesture.releaseCommitKey(79f, 250f, 21f))
        assertSame(j, gesture.releaseCommitKey(150f, 320.9f, 21f))
        assertNull(gesture.releaseCommitKey(150f, 321f, 21f))
    }

    @Test
    fun nonTypingGesturesNeverCommitOnRelease() {
        val space = positioned(KeyboardController.KEY_SPACE)
        val slide = PointerGesture(0, PointerKind.SPACE, space, 150f, 250f)
        slide.cursorMode = true
        assertNull(slide.releaseCommitKey(150f, 250f, 21f))
        val picker = PointerGesture(1, PointerKind.SPACE, space, 150f, 250f)
        picker.spaceLongPressFired = true
        assertNull(picker.releaseCommitKey(150f, 250f, 21f))
        val delete = positioned("delete", KeyAction.DELETE)
        val del = PointerGesture(2, PointerKind.KEY, delete, 150f, 250f)
        assertNull(del.releaseCommitKey(150f, 250f, 21f))
        val popup = PointerGesture(3, PointerKind.KEY, key("a"), 150f, 250f)
        popup.popupActive = true
        assertNull(popup.releaseCommitKey(150f, 250f, 21f))
        val normal = PointerGesture(4, PointerKind.SPACE, space, 150f, 250f)
        assertSame(space, normal.releaseCommitKey(150f, 250f, 21f))
    }

    @Test
    fun popupOwnerStaysIndependentFromOtherFinger() {
        val pointers = ActivePointers()
        val a = key("a")
        val j = key("j")
        val popupGesture = PointerGesture(0, PointerKind.KEY, a, 150f, 250f)
        popupGesture.popupActive = true
        val tapGesture = PointerGesture(1, PointerKind.KEY, j, 150f, 250f)
        pointers.add(popupGesture)
        pointers.add(tapGesture)
        assertSame(tapGesture, pointers.remove(1))
        assertSame(popupGesture, pointers.get(0))
        assertTrue(pointers.get(0)!!.popupActive)
        assertNull(pointers.get(1))
    }

    @Test
    fun unknownPointerIdReleasesNothing() {
        val pointers = ActivePointers()
        pointers.add(PointerGesture(0, PointerKind.KEY, key("j"), 150f, 250f))
        assertNull(pointers.remove(7))
        assertEquals(1, pointers.size)
        assertNull(pointers.get(7))
    }

    @Test
    fun clearAllReturnsEveryPointerInInsertionOrder() {
        val pointers = ActivePointers()
        val first = PointerGesture(0, PointerKind.KEY, key("j"), 150f, 250f)
        val second = PointerGesture(1, PointerKind.KEY, key("a"), 150f, 250f)
        pointers.add(first)
        pointers.add(second)
        val removed = pointers.clearAll()
        assertEquals(listOf(first, second), removed)
        assertTrue(pointers.isEmpty)
        assertEquals(0, pointers.size)
    }

    @Test
    fun pressedKeyLookupCoversEveryActivePointer() {
        val pointers = ActivePointers()
        pointers.add(PointerGesture(0, PointerKind.KEY, key("j"), 150f, 250f))
        pointers.add(PointerGesture(1, PointerKind.KEY, key("a"), 150f, 250f))
        val strip = PointerGesture(2, PointerKind.STRIP, downX = 10f, downY = 10f)
        strip.stripIndex = 0
        pointers.add(strip)
        assertTrue(pointers.isKeyPressed("j"))
        assertTrue(pointers.isKeyPressed("a"))
        assertFalse(pointers.isKeyPressed("k"))
        assertTrue(pointers.anyPressFeedback())
        pointers.remove(0)
        pointers.remove(1)
        pointers.remove(2)
        assertFalse(pointers.anyPressFeedback())
    }

    @Test
    fun kindAndStripQueriesIgnoreOtherPointers() {
        val pointers = ActivePointers()
        val strip = PointerGesture(0, PointerKind.STRIP, downX = 10f, downY = 10f)
        pointers.add(strip)
        pointers.add(PointerGesture(1, PointerKind.KEY, key("j"), 150f, 250f))
        assertTrue(pointers.hasKind(PointerKind.STRIP))
        assertSame(strip, pointers.firstOfKind(PointerKind.STRIP))
        assertFalse(pointers.hasKind(PointerKind.SETTINGS))
        assertNull(pointers.firstOfKind(PointerKind.SETTINGS))
        assertTrue(pointers.anyPressFeedback())
        strip.stripIndex = null
        pointers.remove(1)
        assertFalse(pointers.anyPressFeedback())
    }
}
