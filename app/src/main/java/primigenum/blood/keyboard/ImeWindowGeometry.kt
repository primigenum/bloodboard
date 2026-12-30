package primigenum.blood.keyboard

/**
 * Pure geometry of the input-method window hosting the keyboard at the bottom and a
 * transparent head-room above it. The unknown-word menu is laid out in the head-room
 * so it never covers the strip or the keys; the content/visible inset stays at the
 * keyboard top and the head-room takes no touches while the menu is closed.
 */
data class ImeWindowInsets(
    val contentTop: Int,
    val visibleTop: Int,
    val touchable: KeyRect,
    val menuOpen: Boolean,
)

object ImeWindowGeometry {
    /**
     * Head-room above the keyboard. 248dp fit the menu panel with its title and three
     * rows plus both margins; extra items scroll vertically and shorter windows clamp the
     * panel or fall back to the compact layout.
     */
    const val HEADROOM_DP = 248f

    /** Head-room height in pixels for [density]; non-positive densities leave no room. */
    fun headroomPx(density: Float): Int {
        if (!(density > 0f)) return 0
        return (HEADROOM_DP * density + 0.5f).toInt()
    }

    /** Top edge of the keyboard in window coordinates, equal to the head-room height. */
    fun keyboardTop(windowHeight: Int, keyboardHeight: Int): Int =
        (windowHeight.coerceAtLeast(0) - keyboardHeight.coerceAtLeast(0)).coerceAtLeast(0)

    /** Keyboard rectangle in window coordinates (strip, keys and bottom inset). */
    fun keyboardRect(windowWidth: Int, windowHeight: Int, keyboardHeight: Int): KeyRect {
        val top = keyboardTop(windowHeight, keyboardHeight).toFloat()
        return KeyRect(
            left = 0f,
            top = top,
            right = windowWidth.coerceAtLeast(0).toFloat(),
            bottom = windowHeight.coerceAtLeast(0).toFloat(),
        )
    }

    /** Transparent head-room rectangle above the keyboard; empty when there is no room. */
    fun headroomRect(windowWidth: Int, windowHeight: Int, keyboardHeight: Int): KeyRect {
        val top = keyboardTop(windowHeight, keyboardHeight).toFloat()
        return KeyRect(
            left = 0f,
            top = 0f,
            right = windowWidth.coerceAtLeast(0).toFloat(),
            bottom = top,
        )
    }

    /**
     * Touchable window region: only the keyboard while the menu is closed so touches
     * on the head-room reach the app beneath, and the whole window while the menu is
     * open so an outside tap closes it instead of reaching the app or a key.
     */
    fun touchableRegion(
        menuOpen: Boolean,
        windowWidth: Int,
        windowHeight: Int,
        keyboardHeight: Int,
    ): KeyRect = if (menuOpen) {
        KeyRect(
            left = 0f,
            top = 0f,
            right = windowWidth.coerceAtLeast(0).toFloat(),
            bottom = windowHeight.coerceAtLeast(0).toFloat(),
        )
    } else {
        keyboardRect(windowWidth, windowHeight, keyboardHeight)
    }

    /** Resolved insets reported by InputMethodService.onComputeInsets for the window. */
    fun insets(
        menuOpen: Boolean,
        windowWidth: Int,
        windowHeight: Int,
        keyboardHeight: Int,
    ): ImeWindowInsets {
        val top = keyboardTop(windowHeight, keyboardHeight)
        return ImeWindowInsets(
            contentTop = top,
            visibleTop = top,
            touchable = touchableRegion(menuOpen, windowWidth, windowHeight, keyboardHeight),
            menuOpen = menuOpen,
        )
    }

    /**
     * Lays out the menu panel inside the head-room, anchored horizontally to the left
     * strip slot and vertically just above the keyboard. The panel stays inside
     * [0, headroomHeight] (so it never intersects the strip or keys) and extra items
     * scroll vertically by [scrollOffset]. The standard layout is used whenever it shows
     * rows; a short head-room falls back to [WordMenuGeometry.layoutCompact], and an
     * empty layout (no rows) means the head-room is too small to open a usable menu.
     */
    fun menuLayout(
        itemCount: Int,
        viewWidth: Float,
        headroomHeight: Float,
        density: Float,
        scrollOffset: Float = 0f,
    ): WordMenuLayout {
        val anchor = KeyRect(
            left = 0f,
            top = headroomHeight,
            right = viewWidth.coerceAtLeast(0f) / SuggestionStrip.SLOT_COUNT,
            bottom = headroomHeight,
        )
        val standard = WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = itemCount,
            viewWidth = viewWidth,
            viewHeight = headroomHeight,
            density = density,
            scrollOffset = scrollOffset,
        )
        if (WordMenuGeometry.isUsable(standard)) return standard
        return WordMenuGeometry.layoutCompact(
            anchor = anchor,
            itemCount = itemCount,
            viewWidth = viewWidth,
            viewHeight = headroomHeight,
            density = density,
            scrollOffset = scrollOffset,
        )
    }

    /** True when the head-room can host a menu with at least one selectable row. */
    fun canHostMenu(
        itemCount: Int,
        viewWidth: Float,
        headroomHeight: Float,
        density: Float,
    ): Boolean = WordMenuGeometry.isUsable(menuLayout(itemCount, viewWidth, headroomHeight, density, 0f))
}
