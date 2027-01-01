package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacePickerTest {

    private val names = mapOf("es" to "Español", "en" to "Inglés", "ru" to "Ruso")

    @Test
    fun rowsFollowEnabledOrderWithActiveMarkerAndSwitchRowOnlyWithIme() {
        val withIme = SpacePicker.rows(
            enabledIds = listOf("es", "en"),
            names = names,
            activePackId = "en",
            includeSwitchIme = true,
            switchImeLabel = "Cambiar de teclado",
        )
        assertEquals(3, withIme.size)
        assertEquals(SpacePickerRow(SpacePickerRowKind.PACK, "es", "Español", false), withIme[0])
        assertEquals(SpacePickerRow(SpacePickerRowKind.PACK, "en", "Inglés", true), withIme[1])
        assertEquals(
            SpacePickerRow(SpacePickerRowKind.SWITCH_IME, null, "Cambiar de teclado", false),
            withIme[2],
        )

        val withoutIme = SpacePicker.rows(
            enabledIds = listOf("ru", "es"),
            names = names,
            activePackId = "ru",
            includeSwitchIme = false,
            switchImeLabel = "Cambiar de teclado",
        )
        assertEquals(2, withoutIme.size)
        assertTrue(withoutIme.all { it.kind == SpacePickerRowKind.PACK })
        assertEquals("Ruso", withoutIme[0].label)
        assertTrue(withoutIme[0].active)
        assertEquals("Español", withoutIme[1].label)
        assertFalse(withoutIme[1].active)
    }

    @Test
    fun rowsFallBackToPackIdWhenNameMissingOrEmpty() {
        val rows = SpacePicker.rows(
            enabledIds = listOf("zz", "en"),
            names = mapOf("en" to ""),
            activePackId = null,
            includeSwitchIme = false,
            switchImeLabel = "Cambiar de teclado",
        )
        assertEquals(listOf("zz", "en"), rows.map { it.label })
        assertTrue(rows.none { it.active })
        assertEquals(listOf("zz", "en"), rows.map { it.packId })
    }

    @Test
    fun layoutCentersPanelInHeadroomWithRowsInsidePanel() {
        val density = 2.625f
        val headroom = ImeWindowGeometry.headroomPx(density).toFloat()
        val layout = SpacePickerGeometry.layout(4, 1080f, headroom, density)
        assertTrue(SpacePickerGeometry.isUsable(layout))
        val panel = layout.panel
        assertEquals(4, layout.rows.size)
        assertEquals(320f * density, panel.width, 0.01f)
        assertEquals((1080f - panel.width) / 2f, panel.left, 0.01f)
        assertEquals(headroom - SpacePickerGeometry.MARGIN_DP * density, panel.bottom, 0.01f)
        assertTrue(panel.top >= SpacePickerGeometry.MARGIN_DP * density - 0.01f)
        assertEquals(panel.left + SpacePickerGeometry.PADDING_DP * density, layout.rows[0].left, 0.01f)
        assertEquals(panel.right - SpacePickerGeometry.PADDING_DP * density, layout.rows[0].right, 0.01f)
        for ((index, row) in layout.rows.withIndex()) {
            assertTrue(row.left >= panel.left && row.right <= panel.right)
            assertTrue(row.top >= panel.top && row.bottom <= panel.bottom)
            assertTrue(row.bottom > row.top)
            if (index > 0) assertTrue(row.top > layout.rows[index - 1].bottom)
        }
    }

    @Test
    fun layoutEmptyWhenHeadroomCannotFitOneMinimumRowOrInputsInvalid() {
        val density = 2.625f
        val headroom = ImeWindowGeometry.headroomPx(density).toFloat()
        assertFalse(SpacePickerGeometry.isUsable(SpacePickerGeometry.layout(1, 1080f, 10f, density)))
        assertFalse(SpacePickerGeometry.isUsable(SpacePickerGeometry.layout(1, 1080f, headroom, 0f)))
        assertFalse(SpacePickerGeometry.isUsable(SpacePickerGeometry.layout(1, 0f, headroom, density)))
        assertFalse(SpacePickerGeometry.isUsable(SpacePickerGeometry.layout(0, 1080f, headroom, density)))
    }

    @Test
    fun layoutShrinksRowsDownToMinimumBeforeGivingUp() {
        val density = 1f
        val shrunk = SpacePickerGeometry.layout(1, 320f, 60f, density)
        assertTrue(SpacePickerGeometry.isUsable(shrunk))
        assertEquals(28f, shrunk.rows[0].height, 0.01f)
        assertFalse(SpacePickerGeometry.isUsable(SpacePickerGeometry.layout(1, 320f, 40f, density)))
    }

    @Test
    fun rowIndexAtHitsRowCentersAndMissesGapsAndPadding() {
        val density = 2.625f
        val headroom = ImeWindowGeometry.headroomPx(density).toFloat()
        val layout = SpacePickerGeometry.layout(3, 1080f, headroom, density)
        for (index in layout.rows.indices) {
            val row = layout.rows[index]
            assertEquals(
                index,
                SpacePickerGeometry.rowIndexAt(layout, row.centerX, row.centerY),
            )
        }
        val first = layout.rows[0]
        val second = layout.rows[1]
        assertNull(SpacePickerGeometry.rowIndexAt(layout, first.centerX, (first.bottom + second.top) / 2f))
        assertNull(SpacePickerGeometry.rowIndexAt(layout, layout.panel.left + 1f, first.centerY))
        assertNull(SpacePickerGeometry.rowIndexAt(layout, first.centerX, layout.panel.top + 1f))
    }

    @Test
    fun dispatchArmsRowOnDownAndSelectsOnReleaseOverSameRow() {
        val layout = SpacePickerGeometry.layout(3, 1080f, 248f, 1f)
        val row = layout.rows[1]
        val opened = SpacePickerInteraction.open()
        assertTrue(opened.open)
        val down = SpacePickerInteraction.dispatch(
            opened,
            SpacePickerTouchPhase.DOWN,
            layout,
            row.centerX,
            row.centerY,
        )
        assertTrue(down.consumed)
        assertEquals(1, down.state.pressedRow)
        assertEquals(SpacePickerTouchAction.None, down.action)
        val move = SpacePickerInteraction.dispatch(
            down.state,
            SpacePickerTouchPhase.MOVE,
            layout,
            row.centerX + 1f,
            row.centerY,
        )
        assertTrue(move.consumed)
        assertEquals(1, move.state.pressedRow)
        val up = SpacePickerInteraction.dispatch(
            move.state,
            SpacePickerTouchPhase.UP,
            layout,
            row.centerX,
            row.centerY,
        )
        assertTrue(up.consumed)
        assertFalse(up.state.open)
        assertEquals(SpacePickerTouchAction.SelectRow(1), up.action)
    }

    @Test
    fun dispatchMoveOffRowClearsPressAndReleaseElsewhereClosesWithoutSelection() {
        val layout = SpacePickerGeometry.layout(3, 1080f, 248f, 1f)
        val first = layout.rows[0]
        val second = layout.rows[1]
        val outsideY = layout.panel.top + 1f
        val opened = SpacePickerInteraction.open()
        val down = SpacePickerInteraction.dispatch(opened, SpacePickerTouchPhase.DOWN, layout, first.centerX, first.centerY)
        assertEquals(0, down.state.pressedRow)
        val moved = SpacePickerInteraction.dispatch(down.state, SpacePickerTouchPhase.MOVE, layout, first.centerX, outsideY)
        assertNull(moved.state.pressedRow)
        val up = SpacePickerInteraction.dispatch(moved.state, SpacePickerTouchPhase.UP, layout, first.centerX, outsideY)
        assertFalse(up.state.open)
        assertEquals(SpacePickerTouchAction.None, up.action)

        val downOther = SpacePickerInteraction.dispatch(
            opened,
            SpacePickerTouchPhase.DOWN,
            layout,
            first.centerX,
            first.centerY,
        )
        val upOther = SpacePickerInteraction.dispatch(
            downOther.state,
            SpacePickerTouchPhase.UP,
            layout,
            second.centerX,
            second.centerY,
        )
        assertFalse(upOther.state.open)
        assertEquals(SpacePickerTouchAction.None, upOther.action)
    }

    @Test
    fun dispatchDownOutsideOrCancelClosesWithoutSelection() {
        val layout = SpacePickerGeometry.layout(2, 1080f, 248f, 1f)
        val opened = SpacePickerInteraction.open()
        val outside = SpacePickerInteraction.dispatch(opened, SpacePickerTouchPhase.DOWN, layout, 4f, 4f)
        assertTrue(outside.consumed)
        assertFalse(outside.state.open)
        assertEquals(SpacePickerTouchAction.None, outside.action)

        val cancel = SpacePickerInteraction.dispatch(
            opened,
            SpacePickerTouchPhase.CANCEL,
            layout,
            layout.rows[0].centerX,
            layout.rows[0].centerY,
        )
        assertEquals(SpacePickerTouchAction.None, cancel.action)
        assertFalse(cancel.state.open)

        val closed = SpacePickerInteraction.dispatch(
            SpacePickerUiState.CLOSED,
            SpacePickerTouchPhase.DOWN,
            layout,
            layout.rows[0].centerX,
            layout.rows[0].centerY,
        )
        assertFalse(closed.consumed)
        assertFalse(closed.state.open)
    }

    @Test
    fun dispatchClosesWhenLayoutIsUnusable() {
        val opened = SpacePickerInteraction.open()
        val outcome = SpacePickerInteraction.dispatch(
            opened,
            SpacePickerTouchPhase.DOWN,
            SpacePickerGeometry.empty(),
            10f,
            10f,
        )
        assertTrue(outcome.consumed)
        assertFalse(outcome.state.open)
        assertEquals(SpacePickerTouchAction.None, outcome.action)
    }
}
