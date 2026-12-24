package primigenum.blood.keyboard

// Pure multi-touch gesture state: no Android imports so concurrent pointer tracking and
// the touch-slop release tolerance stay unit-testable on the JVM.

/** Tolerance for small pointer drifts: a key accepts points inside its rect grown by slop. */
object KeyTouchSlop {
    fun contains(rect: KeyRect, x: Float, y: Float, slop: Float): Boolean {
        val margin = slop.coerceAtLeast(0f)
        return x >= rect.left - margin && x < rect.right + margin &&
            y >= rect.top - margin && y < rect.bottom + margin
    }
}

/** What an active pointer is pressing on the keyboard surface. */
enum class PointerKind { KEY, SPACE, STRIP, SETTINGS }

/**
 * One pointer's gesture state. Tap tracking stays per pointer so concurrent fingers commit
 * independently; long-press, cursor slide, popup and delete repeat flags live on the
 * pointer that owns them, and another finger can keep tapping while it is held.
 */
class PointerGesture(
    val pointerId: Int,
    val kind: PointerKind,
    val key: PositionedKey? = null,
    val downX: Float = 0f,
    val downY: Float = 0f,
) {
    var stripIndex: Int? = null
    var cursorMode: Boolean = false
    var cursorAnchorX: Float = downX
    var spaceLongPressFired: Boolean = false
    var popupActive: Boolean = false
    var longPressTask: Runnable? = null
    var spaceLongPressTask: Runnable? = null
    var deleteRepeatTask: Runnable? = null

    /**
     * Key to commit when the pointer lifts: cursor slides and the space picker never type,
     * a popup commits its own alternative, delete already repeated on down, and drifting
     * past the key plus [slop] cancels.
     */
    fun releaseCommitKey(x: Float, y: Float, slop: Float): PositionedKey? {
        val target = key ?: return null
        if (kind != PointerKind.KEY && kind != PointerKind.SPACE) return null
        if (cursorMode || spaceLongPressFired || popupActive) return null
        if (target.key.action == KeyAction.DELETE) return null
        return if (KeyTouchSlop.contains(target.rect, x, y, slop)) target else null
    }
}

/** Active pointers keyed by pointer id; independent removal keeps concurrent taps alive. */
class ActivePointers {
    private val pointers = LinkedHashMap<Int, PointerGesture>()

    val size: Int get() = pointers.size
    val isEmpty: Boolean get() = pointers.isEmpty()

    fun add(gesture: PointerGesture) {
        pointers[gesture.pointerId] = gesture
    }

    fun get(pointerId: Int): PointerGesture? = pointers[pointerId]

    fun remove(pointerId: Int): PointerGesture? = pointers.remove(pointerId)

    fun clearAll(): List<PointerGesture> {
        val removed = pointers.values.toList()
        pointers.clear()
        return removed
    }

    fun hasKind(kind: PointerKind): Boolean {
        for (gesture in pointers.values) {
            if (gesture.kind == kind) return true
        }
        return false
    }

    fun firstOfKind(kind: PointerKind): PointerGesture? {
        for (gesture in pointers.values) {
            if (gesture.kind == kind) return gesture
        }
        return null
    }

    fun isKeyPressed(keyId: String): Boolean {
        for (gesture in pointers.values) {
            if (gesture.key?.key?.id == keyId) return true
        }
        return false
    }

    fun anyPressFeedback(): Boolean {
        for (gesture in pointers.values) {
            when (gesture.kind) {
                PointerKind.KEY, PointerKind.SPACE, PointerKind.SETTINGS -> return true
                PointerKind.STRIP -> if (gesture.stripIndex != null) return true
            }
        }
        return false
    }
}
