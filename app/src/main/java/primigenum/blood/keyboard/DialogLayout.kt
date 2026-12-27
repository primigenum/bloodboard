package primigenum.blood.keyboard

/**
 * Pure geometry for dialogs with a fixed footer: bounds the window height to the
 * system-bar-safe area and caps it at 90% of the screen so the weighted scroll
 * body shrinks instead of pushing the action row out of the window.
 */
object DialogLayout {
    private const val LEGACY_SAFE_PERCENT = 75
    private const val MAX_HEIGHT_PERCENT = 90

    /** Usable height in px inside the system bars for a window bounds height and top/bottom insets. */
    fun safeAreaHeight(boundsHeight: Int, insetTop: Int, insetBottom: Int): Int =
        (boundsHeight - insetTop - insetBottom).coerceAtLeast(0)

    /** Conservative usable height in px for API levels without window metrics. */
    fun legacySafeHeight(screenHeight: Int): Int =
        screenHeight * LEGACY_SAFE_PERCENT / 100

    /** Dialog height in px: at most 90% of the screen and never past the safe area minus an edge margin. */
    fun dialogHeight(screenHeight: Int, safeAreaHeight: Int, edgeMargin: Int): Int =
        minOf(screenHeight * MAX_HEIGHT_PERCENT / 100, safeAreaHeight - edgeMargin).coerceAtLeast(0)
}
