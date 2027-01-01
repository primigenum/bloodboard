package primigenum.blood.keyboard

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin

// Pure state, touch routing and text helpers for the unknown-word indicator and its
// menu overlay. No Android imports so every transition stays unit-testable on the JVM.

/** Pointer phases routed into [WordMenuInteraction.dispatch], mirroring MotionEvent. */
enum class WordMenuTouchPhase { DOWN, MOVE, UP, CANCEL }

/** Immutable overlay state of the unknown-word menu. */
data class WordMenuUiState(
    val open: Boolean = false,
    /** Clamped vertical scroll offset of the row viewport. */
    val scrollOffset: Float = 0f,
    val pressedRow: Int? = null,
    /** True once the pointer moved past the touch slop; the gesture scrolls instead of tapping. */
    val dragging: Boolean = false,
    /** A pointer went down on a row; waits for drag or tap resolution. */
    val dragArmed: Boolean = false,
    val dragStartY: Float = 0f,
    val dragStartOffset: Float = 0f,
    /** Trigger that opened the menu (`strip`/`confirmed`); null when closed. */
    val origin: String? = null,
    /** Fingerprint of the unknown-word window (word plus menu items) this open belongs to. */
    val menuKey: Int? = null,
) {
    companion object {
        /** Closed, unscrolled state; strip/settings changes and closes reset to this value. */
        val CLOSED = WordMenuUiState()
    }
}

/** Side effect the view must apply after routing one menu touch. */
sealed class WordMenuTouchAction {
    /** Only the overlay state changed (highlight, scroll or close). */
    object None : WordMenuTouchAction()

    /** A candidate or ADD_WORD row resolved on release; [index] is absolute in the menu. */
    data class SelectItem(val index: Int) : WordMenuTouchAction()

    /** The DISMISS row resolved; closes the menu with no listener callback. */
    object Dismiss : WordMenuTouchAction()
}

/** State plus side effect of one routed touch event. */
data class WordMenuTouchOutcome(
    val state: WordMenuUiState,
    val action: WordMenuTouchAction,
    val consumed: Boolean,
)

/** Normalized three-slot strip and the active unknown-word state (or null). */
data class SuggestionStripUi(
    val slots: List<SuggestionSlot>,
    val unknownWord: UnknownWordState?,
)

/**
 * Validity key for cached menu labels. Two layouts sharing word, items, widths and visible
 * row window draw identical labels; any change invalidates the cache, including
 * height-only changes that move the visible window (start or row count).
 */
data class WordMenuLabelCacheKey(
    val word: String,
    val itemCount: Int,
    val itemLabelsHash: Int,
    val titleWidth: Float,
    val rowWidth: Float,
    val viewWidth: Int,
    val visibleStart: Int,
    val rowCount: Int,
    /** Whether the overflow indicator steals width from the title and must refit it. */
    val hasOverflow: Boolean = false,
)

/**
 * Builds the label cache key from the menu, its resolved layout and the view width.
 * [itemLabelsHash] folds every row kind and label so an in-place menu swap with the
 * same word and item count still invalidates the cached labels.
 */
fun wordMenuLabelCacheKey(
    menu: UnknownWordState,
    layout: WordMenuLayout,
    viewWidth: Int,
): WordMenuLabelCacheKey {
    var labelsHash = 1
    var i = 0
    while (i < menu.menu.size) {
        val item = menu.menu[i]
        labelsHash = 31 * labelsHash + item.kind.ordinal
        labelsHash = 31 * labelsHash + item.label.hashCode()
        i++
    }
    val firstRowWidth = layout.rows.firstOrNull()?.width ?: 0f
    return WordMenuLabelCacheKey(
        word = menu.word,
        itemCount = menu.menu.size,
        itemLabelsHash = labelsHash,
        titleWidth = layout.title.width,
        rowWidth = firstRowWidth,
        viewWidth = viewWidth,
        visibleStart = layout.visibleRange.first,
        rowCount = layout.rows.size,
        hasOverflow = WordMenuGeometry.hasOverflow(layout),
    )
}

object WordMenuInteraction {
    /**
     * Opens the menu only when the unknown word is actionable: active state with a
     * non-empty menu and suggestions enabled. Inactive state never opens.
     *
     * A repeated trigger with the same [origin] and unknown-word window while [previous]
     * is still open returns [previous] unchanged, so re-entry neither reopens nor resets
     * its scroll/drag state. A different trigger or window starts from a fresh open.
     */
    fun open(
        unknownWord: UnknownWordState?,
        suggestionsEnabled: Boolean,
        previous: WordMenuUiState = WordMenuUiState.CLOSED,
        origin: String? = null,
    ): WordMenuUiState {
        val actionable = suggestionsEnabled && unknownWord != null && unknownWord.menu.isNotEmpty()
        if (!actionable) return WordMenuUiState.CLOSED
        val windowKey = unknownWord.hashCode()
        if (previous.open && previous.origin == origin && previous.menuKey == windowKey) {
            return previous
        }
        return WordMenuUiState(open = true, origin = origin, menuKey = windowKey)
    }

    /** Drops open, scroll and pressed state; every strip/settings change and close uses this. */
    fun close(): WordMenuUiState = WordMenuUiState.CLOSED

    /**
     * Normalizes a strip update to three slots and keeps [unknownWord] only when it is
     * active: suggestions enabled, menu non-empty and slot 0 is the unknown-word cell.
     * With suggestions disabled the strip is empty and the menu inactive.
     */
    fun normalizeStrip(
        slots: List<SuggestionSlot>,
        unknownWord: UnknownWordState?,
        suggestionsEnabled: Boolean,
    ): SuggestionStripUi {
        val normalized = List(SuggestionStrip.SLOT_COUNT) { index ->
            val slot = slots.getOrNull(index) ?: SuggestionSlot.Empty
            if (suggestionsEnabled) slot else SuggestionSlot.Empty
        }
        val active = unknownWord?.takeIf { state ->
            suggestionsEnabled &&
                state.menu.isNotEmpty() &&
                (normalized[0] as? SuggestionSlot.UnknownWord)?.word == state.word
        }
        return SuggestionStripUi(normalized, active)
    }

    /**
     * Routes one touch phase over an open menu; with the menu open every touch is modal.
     *
     * An open menu whose layout has no rows (view shrunk or head-room reduced) closes on
     * any phase so an empty modal never keeps capturing touches.
     *
     * DOWN: on a visible row arms that absolute index and records the drag start; anywhere
     * else (title, gaps, outside the panel) closes and consumes with no action.
     * MOVE: while the pointer travels within [touchSlop] the pressed row only stays armed
     * while the finger remains on it; past the slop the gesture turns into a vertical drag
     * that updates the clamped scroll offset and cancels the pending row selection.
     * UP: a drag ends keeping the menu open; a tap resolves only when released on the
     * armed row (candidate/ADD_WORD -> SelectItem, DISMISS -> Dismiss), otherwise the
     * pending action is cancelled and the menu stays open. A closed state returns
     * consumed=false so the view falls back to its normal routing.
     * CANCEL: closes and consumes.
     */
    fun dispatch(
        state: WordMenuUiState,
        phase: WordMenuTouchPhase,
        layout: WordMenuLayout,
        menu: List<WordMenuItem>,
        x: Float,
        y: Float,
        touchSlop: Float = 0f,
    ): WordMenuTouchOutcome {
        if (!state.open) {
            return WordMenuTouchOutcome(state, WordMenuTouchAction.None, consumed = false)
        }
        if (!WordMenuGeometry.isUsable(layout)) {
            return WordMenuTouchOutcome(WordMenuUiState.CLOSED, WordMenuTouchAction.None, true)
        }
        when (phase) {
            WordMenuTouchPhase.CANCEL ->
                return WordMenuTouchOutcome(WordMenuUiState.CLOSED, WordMenuTouchAction.None, true)
            WordMenuTouchPhase.DOWN -> {
                val row = rowAt(layout, menu, x, y)
                if (row != null) {
                    return WordMenuTouchOutcome(
                        state.copy(
                            scrollOffset = layout.scrollOffset,
                            pressedRow = row,
                            dragging = false,
                            dragArmed = true,
                            dragStartY = y,
                            dragStartOffset = layout.scrollOffset,
                        ),
                        WordMenuTouchAction.None,
                        true,
                    )
                }
                // Title, gaps or outside the panel: close, no action.
                return WordMenuTouchOutcome(WordMenuUiState.CLOSED, WordMenuTouchAction.None, true)
            }
            WordMenuTouchPhase.MOVE -> {
                if (state.dragArmed) {
                    val dy = y - state.dragStartY
                    val slop = if (touchSlop > 0f) touchSlop else 0f
                    if (state.dragging || abs(dy) > slop) {
                        val offset = WordMenuGeometry.dragScroll(
                            state.dragStartOffset,
                            dy,
                            layout.maxScroll,
                        )
                        return WordMenuTouchOutcome(
                            state.copy(
                                scrollOffset = offset,
                                pressedRow = null,
                                dragging = true,
                            ),
                            WordMenuTouchAction.None,
                            true,
                        )
                    }
                    val pressedRow = state.pressedRow
                    if (pressedRow != null) {
                        val row = rowAt(layout, menu, x, y)
                        val next = if (row == pressedRow) state else state.copy(pressedRow = null)
                        return WordMenuTouchOutcome(next, WordMenuTouchAction.None, true)
                    }
                }
                return WordMenuTouchOutcome(state, WordMenuTouchAction.None, true)
            }
            WordMenuTouchPhase.UP -> {
                if (state.dragging) {
                    val offset = WordMenuGeometry.dragScroll(
                        state.dragStartOffset,
                        y - state.dragStartY,
                        layout.maxScroll,
                    )
                    return WordMenuTouchOutcome(
                        state.copy(
                            scrollOffset = offset,
                            pressedRow = null,
                            dragging = false,
                            dragArmed = false,
                            dragStartY = 0f,
                            dragStartOffset = 0f,
                        ),
                        WordMenuTouchAction.None,
                        true,
                    )
                }
                if (state.dragArmed) {
                    val pressedRow = state.pressedRow
                    if (pressedRow != null) {
                        val row = rowAt(layout, menu, x, y)
                        if (row == pressedRow) {
                            val item = menu.getOrNull(pressedRow)
                            if (item != null) {
                                val action = if (item.kind == WordMenuItemKind.DISMISS) {
                                    WordMenuTouchAction.Dismiss
                                } else {
                                    WordMenuTouchAction.SelectItem(pressedRow)
                                }
                                return WordMenuTouchOutcome(WordMenuUiState.CLOSED, action, true)
                            }
                        }
                    }
                    return WordMenuTouchOutcome(
                        state.copy(
                            pressedRow = null,
                            dragging = false,
                            dragArmed = false,
                            dragStartY = 0f,
                            dragStartOffset = 0f,
                        ),
                        WordMenuTouchAction.None,
                        true,
                    )
                }
                return WordMenuTouchOutcome(state, WordMenuTouchAction.None, true)
            }
        }
    }

    private fun rowAt(layout: WordMenuLayout, menu: List<WordMenuItem>, x: Float, y: Float): Int? {
        val index = WordMenuGeometry.itemIndexAt(layout, x, y) ?: return null
        return index.takeIf { it in menu.indices }
    }
}

/**
 * Wavy underline geometry for the unknown-word mark. Samples a sine wave clamped to the
 * requested segment; [fillWavePoints] writes into a caller buffer so the view can stroke
 * it as a polyline without allocating per frame.
 */
object WordUnderline {
    const val AMPLITUDE_DP = 2f
    const val WAVELENGTH_DP = 5f
    const val STROKE_WIDTH_DP = 1.5f
    const val SAMPLES_PER_WAVELENGTH = 8
    const val MAX_SEGMENTS = 512

    /** Deterministic segment count so a huge span still yields a bounded buffer. */
    fun segmentCount(span: Float, wavelength: Float): Int {
        if (!(span > 0f) || !(wavelength > 0f)) return 0
        val step = wavelength / SAMPLES_PER_WAVELENGTH
        val segments = ceil(span / step).toInt()
        return segments.coerceIn(1, MAX_SEGMENTS)
    }

    /**
     * Writes interleaved x,y pairs of the wave into [out] and returns the number of points
     * written (0 when parameters are invalid or [out] is too small). Points stay inside
     * [startX, endX] and baselineY +/- amplitude, deterministic for equal inputs.
     */
    fun fillWavePoints(
        out: FloatArray,
        startX: Float,
        endX: Float,
        baselineY: Float,
        amplitude: Float,
        wavelength: Float,
    ): Int {
        if (!(amplitude > 0f) || !(wavelength > 0f)) return 0
        val segments = segmentCount(endX - startX, wavelength)
        if (segments <= 0) return 0
        val points = segments + 1
        if (out.size < points * 2) return 0
        val span = endX - startX
        val omega = 2f * PI.toFloat() / wavelength
        var i = 0
        while (i < points) {
            val x = if (i == segments) endX else startX + span * i.toFloat() / segments
            out[i * 2] = x
            out[i * 2 + 1] = baselineY + amplitude * sin(omega * (x - startX))
            i++
        }
        return points
    }

    /** Convenience point array for tests and cold callers. */
    fun wavePoints(
        startX: Float,
        endX: Float,
        baselineY: Float,
        amplitude: Float,
        wavelength: Float,
    ): FloatArray {
        if (!(amplitude > 0f) || !(wavelength > 0f)) return FloatArray(0)
        val segments = segmentCount(endX - startX, wavelength)
        if (segments <= 0) return FloatArray(0)
        val points = FloatArray((segments + 1) * 2)
        val written = fillWavePoints(points, startX, endX, baselineY, amplitude, wavelength)
        return if (written == segments + 1) points else FloatArray(0)
    }
}

/**
 * Fits text into a pixel width by truncating whole code points with an ellipsis (never
 * splitting surrogate pairs). [measure] is injected so the pure helper stays independent
 * of Paint while the view passes its text paint.
 */
object WordTextFit {
    /**
     * Returns [text] unchanged when it already fits [maxWidth]; otherwise the widest
     * code-point-truncated candidate with an ellipsis that fits, or just the ellipsis when
     * even one kept code point does not fit. Non-positive widths return "".
     */
    fun fit(text: String, maxWidth: Float, measure: (String) -> Float): String {
        if (!(maxWidth > 0f)) return ""
        val total = text.codePointCount(0, text.length)
        if (total <= 0) return text
        if (measure(text) <= maxWidth) return text
        var low = 1
        var high = total - 1
        var best: String? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            val candidate = ellipsizeCodePoints(text, mid)
            if (measure(candidate) <= maxWidth) {
                best = candidate
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return best ?: ellipsizeCodePoints(text, 1)
    }
}

/**
 * Geometry of the unknown-word strip chip. The short textual `Nueva` marker states
 * that the word is unknown and the chip opens the menu (engine candidates plus
 * add-to-dictionary), so the affordance stays readable beyond color when the strip is
 * full and no add-word chip fits. Keeping the marker at 5 code points leaves at least
 * half of the chip width for the word; the marker is never truncated and is reserved
 * before fitting the word; the view only draws the returned pieces.
 */
object UnknownWordChipLayout {
    const val MARKER = "Nueva"
    const val PADDING_DP = 8f
    const val MARKER_GAP_DP = 3f
    /**
     * Alpha kept by the unknown-word chip while the modal menu is open, so the overlay
     * reads as foreground without changing strip slots, touch routing or trace kinds.
     */
    const val MENU_OPEN_ALPHA = 0.45f

    /** Chip alpha for the current menu state: unchanged when closed, attenuated when open. */
    fun chipAlpha(menuOpen: Boolean): Float = if (menuOpen) MENU_OPEN_ALPHA else 1f

    /** Applies [chipAlpha] to the alpha channel of [color]; opaque colors stay intact when closed. */
    fun attenuatedColor(color: Int, menuOpen: Boolean): Int {
        val alpha = chipAlpha(menuOpen)
        if (alpha >= 1f) return color
        val original = (color ushr 24) and 0xFF
        val scaled = (original * alpha).toInt().coerceIn(0, 255)
        return (scaled shl 24) or (color and 0x00FFFFFF)
    }

    data class Layout(
        val marker: String,
        val markerWidth: Float,
        val word: String,
        val wordWidth: Float,
        val gap: Float,
    ) {
        val totalWidth: Float
            get() = markerWidth + if (word.isEmpty()) 0f else gap + wordWidth
    }

    /**
     * Fits the marker and [word] into [chipWidth] minus [PADDING_DP]. Returns null when
     * the chip has no positive width, the marker is not measurable or the marker alone
     * exceeds the available width; the word shares the remaining width via
     * [WordTextFit] and is left empty when not even the ellipsis fits within that
     * budget, so `totalWidth <= available` always holds.
     */
    fun layout(
        word: String,
        chipWidth: Float,
        density: Float,
        measure: (String) -> Float,
    ): Layout? {
        val available = chipWidth - PADDING_DP * density
        if (!(available > 0f)) return null
        val markerWidth = measure(MARKER)
        if (!(markerWidth > 0f) || markerWidth > available) return null
        val gap = MARKER_GAP_DP * density
        val wordBudget = available - markerWidth - gap
        val candidate = if (wordBudget > 0f) WordTextFit.fit(word, wordBudget, measure) else ""
        val candidateWidth = if (candidate.isEmpty()) 0f else measure(candidate)
        // WordTextFit falls back to a bare ellipsis that may still exceed the budget.
        val fits = candidate.isNotEmpty() && candidateWidth <= wordBudget
        val fitted = if (fits) candidate else ""
        val wordWidth = if (fits) candidateWidth else 0f
        return Layout(MARKER, markerWidth, fitted, wordWidth, gap)
    }
}
