package primigenum.blood.keyboard

// Pure rows, geometry and touch state for the spacebar long-press picker overlay.
// No Android imports so every transition and measurement stays unit-testable on the JVM.

enum class SpacePickerRowKind { PACK, SWITCH_IME }

/** One selectable row of the pack picker; [packId] is null for the IME-switch row. */
data class SpacePickerRow(
    val kind: SpacePickerRowKind,
    val packId: String?,
    val label: String,
    val active: Boolean,
)

/** Resolved panel and row rectangles in head-room coordinates. */
data class SpacePickerLayout(
    val panel: KeyRect,
    val rows: List<KeyRect>,
)

object SpacePicker {
    /**
     * Rows for the picker: one per enabled pack in the given order with its catalog name
     * (falling back to the id when the name is missing) and an active marker, followed by
     * the switch-keyboard row when another IME is enabled.
     */
    fun rows(
        enabledIds: List<String>,
        names: Map<String, String>,
        activePackId: String?,
        includeSwitchIme: Boolean,
        switchImeLabel: String,
    ): List<SpacePickerRow> {
        val result = ArrayList<SpacePickerRow>(
            enabledIds.size + if (includeSwitchIme) 1 else 0,
        )
        for (id in enabledIds) {
            val name = names[id]?.takeIf { it.isNotEmpty() } ?: id
            result.add(
                SpacePickerRow(
                    kind = SpacePickerRowKind.PACK,
                    packId = id,
                    label = name,
                    active = id == activePackId,
                ),
            )
        }
        if (includeSwitchIme) {
            result.add(
                SpacePickerRow(
                    kind = SpacePickerRowKind.SWITCH_IME,
                    packId = null,
                    label = switchImeLabel,
                    active = false,
                ),
            )
        }
        return result
    }
}

/**
 * Geometry of the pack picker panel inside the IME head-room. The panel is centered
 * horizontally and anchored to the bottom edge; it never scrolls, so when all rows do
 * not fit even at the minimum row height the layout is empty and the picker stays closed.
 */
object SpacePickerGeometry {
    const val MARGIN_DP = 8f
    const val MAX_WIDTH_DP = 320f
    const val PADDING_DP = 8f
    const val ROW_HEIGHT_DP = 48f
    const val MIN_ROW_DP = 24f
    const val GAP_DP = 2f

    private val EMPTY = SpacePickerLayout(KeyRect(0f, 0f, 0f, 0f), emptyList())

    fun empty(): SpacePickerLayout = EMPTY

    /** True when the layout has at least one selectable row. */
    fun isUsable(layout: SpacePickerLayout): Boolean = layout.rows.isNotEmpty()

    fun layout(
        rowCount: Int,
        viewWidth: Float,
        headroomHeight: Float,
        density: Float,
    ): SpacePickerLayout {
        val count = rowCount.coerceAtLeast(0)
        val width = viewWidth.coerceAtLeast(0f)
        // Pixel geometry is integral; flooring keeps the panel inside the head-room.
        val height = kotlin.math.floor(headroomHeight.coerceAtLeast(0f))
        if (density <= 0f || width <= 0f || height <= 0f || count <= 0) return EMPTY
        val marginX = minOf(MARGIN_DP * density, width / 2f)
        val marginY = minOf(MARGIN_DP * density, height / 2f)
        val pad = PADDING_DP * density
        val gap = GAP_DP * density
        val rowBase = ROW_HEIGHT_DP * density
        val rowMin = MIN_ROW_DP * density
        val availableHeight = (height - 2f * marginY).coerceAtLeast(0f)
        val rowsGap = gap * (count - 1)
        val rowHeight = ((availableHeight - 2f * pad - rowsGap) / count).coerceAtMost(rowBase)
        if (rowHeight < rowMin) return EMPTY
        val panelWidth = minOf(MAX_WIDTH_DP * density, width - 2f * marginX).coerceAtLeast(0f)
        if (panelWidth <= 0f) return EMPTY
        val panelHeight = 2f * pad + count * rowHeight + rowsGap
        val maxLeft = (width - marginX - panelWidth).coerceAtLeast(marginX)
        val left = ((width - panelWidth) / 2f).coerceIn(marginX, maxLeft)
        val top = (height - marginY - panelHeight).coerceAtLeast(marginY)
        val panel = KeyRect(left, top, left + panelWidth, top + panelHeight)
        val innerLeft = left + pad
        val innerRight = left + panelWidth - pad
        val rows = ArrayList<KeyRect>(count)
        var y = top + pad
        var index = 0
        while (index < count) {
            rows.add(KeyRect(innerLeft, y, innerRight, y + rowHeight))
            y += rowHeight + gap
            index++
        }
        return SpacePickerLayout(panel = panel, rows = rows)
    }

    /** Index of the row containing the point, or null outside the rows and in gaps. */
    fun rowIndexAt(layout: SpacePickerLayout, x: Float, y: Float): Int? {
        var index = 0
        while (index < layout.rows.size) {
            if (layout.rows[index].contains(x, y)) return index
            index++
        }
        return null
    }
}

/** Pointer phases routed into [SpacePickerInteraction.dispatch], mirroring MotionEvent. */
enum class SpacePickerTouchPhase { DOWN, MOVE, UP, CANCEL }

/** Immutable state of the pack picker overlay. */
data class SpacePickerUiState(
    val open: Boolean = false,
    val pressedRow: Int? = null,
) {
    companion object {
        val CLOSED = SpacePickerUiState()
    }
}

/** Side effect the view applies after routing one picker touch. */
sealed class SpacePickerTouchAction {
    object None : SpacePickerTouchAction()

    /** A row resolved on release; [index] is the row in the picker list. */
    data class SelectRow(val index: Int) : SpacePickerTouchAction()
}

/** State plus side effect of one routed touch event. */
data class SpacePickerTouchOutcome(
    val state: SpacePickerUiState,
    val action: SpacePickerTouchAction,
    val consumed: Boolean,
)

object SpacePickerInteraction {
    fun open(): SpacePickerUiState = SpacePickerUiState(open = true)

    fun close(): SpacePickerUiState = SpacePickerUiState.CLOSED

    /**
     * Routes one touch phase over the open picker; every touch stays modal.
     *
     * DOWN on a row arms it; DOWN outside the rows (padding, gaps or outside the panel)
     * closes. MOVE keeps the pressed row only while the finger stays on it. UP closes in
     * every case and selects only when released on the armed row; CANCEL closes with no
     * action. A closed state returns consumed=false so the view keeps its normal routing.
     */
    fun dispatch(
        state: SpacePickerUiState,
        phase: SpacePickerTouchPhase,
        layout: SpacePickerLayout,
        x: Float,
        y: Float,
    ): SpacePickerTouchOutcome {
        if (!state.open) {
            return SpacePickerTouchOutcome(state, SpacePickerTouchAction.None, consumed = false)
        }
        if (!SpacePickerGeometry.isUsable(layout)) {
            return SpacePickerTouchOutcome(SpacePickerUiState.CLOSED, SpacePickerTouchAction.None, true)
        }
        when (phase) {
            SpacePickerTouchPhase.CANCEL ->
                return SpacePickerTouchOutcome(SpacePickerUiState.CLOSED, SpacePickerTouchAction.None, true)
            SpacePickerTouchPhase.DOWN -> {
                val row = SpacePickerGeometry.rowIndexAt(layout, x, y)
                if (row != null) {
                    return SpacePickerTouchOutcome(
                        state.copy(pressedRow = row),
                        SpacePickerTouchAction.None,
                        true,
                    )
                }
                return SpacePickerTouchOutcome(SpacePickerUiState.CLOSED, SpacePickerTouchAction.None, true)
            }
            SpacePickerTouchPhase.MOVE -> {
                val pressed = state.pressedRow
                    ?: return SpacePickerTouchOutcome(state, SpacePickerTouchAction.None, true)
                val row = SpacePickerGeometry.rowIndexAt(layout, x, y)
                val next = if (row == pressed) state else state.copy(pressedRow = null)
                return SpacePickerTouchOutcome(next, SpacePickerTouchAction.None, true)
            }
            SpacePickerTouchPhase.UP -> {
                val pressed = state.pressedRow
                val row = SpacePickerGeometry.rowIndexAt(layout, x, y)
                if (pressed != null && row == pressed) {
                    return SpacePickerTouchOutcome(
                        SpacePickerUiState.CLOSED,
                        SpacePickerTouchAction.SelectRow(pressed),
                        true,
                    )
                }
                return SpacePickerTouchOutcome(SpacePickerUiState.CLOSED, SpacePickerTouchAction.None, true)
            }
        }
    }
}
