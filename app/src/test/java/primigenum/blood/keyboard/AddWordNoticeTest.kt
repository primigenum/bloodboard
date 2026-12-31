package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddWordNoticeTest {

    private fun measure(density: Float): (String) -> Float = { text ->
        text.codePointCount(0, text.length) * 8f * density
    }

    @Test
    fun showSetsBoundedExpiryAndRejectsEmptyInputs() {
        val notice = AddWordNoticeLogic.show("casa", "es", 1000L)
        assertNotNull(notice)
        assertEquals(AddWordNotice("casa", "es", 1000L + AddWordNoticeLogic.DURATION_MS), notice)
        assertEquals(4000L, notice!!.expiresAtMs)
        assertEquals(3000L, AddWordNoticeLogic.DURATION_MS)

        val custom = AddWordNoticeLogic.show("casa", "es", 500L, durationMs = 1200L)
        assertNotNull(custom)
        assertEquals(1700L, custom!!.expiresAtMs)

        assertNull(AddWordNoticeLogic.show("", "es", 1000L))
        assertNull(AddWordNoticeLogic.show("casa", "", 1000L))
        assertNull(AddWordNoticeLogic.show("casa", "es", 1000L, durationMs = 0L))
        assertNull(AddWordNoticeLogic.show("casa", "es", 1000L, durationMs = -10L))
    }

    @Test
    fun activeWindowEndsAtExpiryAndClearsOnEveryTransition() {
        val notice = AddWordNoticeLogic.show("casa", "es", 1000L)!!
        assertEquals(notice, AddWordNoticeLogic.active(notice, 1000L))
        assertEquals(notice, AddWordNoticeLogic.active(notice, 3999L))
        assertNull(AddWordNoticeLogic.active(notice, 4000L))
        assertNull(AddWordNoticeLogic.active(notice, 4500L))
        assertNull(AddWordNoticeLogic.active(null, 1000L))
        // Any letter/delete/boundary/cursor/field/mode/settings/pack change clears it.
        assertNull(AddWordNoticeLogic.clearOnTransition(notice))
        assertNull(AddWordNoticeLogic.clearOnTransition(null))
    }

    @Test
    fun consumeUndoIsASingleNoticeWithItsOwnWordAndPack() {
        val a = AddWordNoticeLogic.show("casa", "es", 1000L)!!
        val b = AddWordNoticeLogic.show("perro", "es", 1000L)!!
        val aOtherPack = AddWordNoticeLogic.show("casa", "en", 1000L)!!

        // Only notice A's word/pack can be undone by tapping A's "Deshacer".
        assertEquals(a, AddWordNoticeLogic.consumeUndo(a, 1500L))
        assertEquals("casa", AddWordNoticeLogic.consumeUndo(a, 1500L)?.word)
        assertEquals("perro", AddWordNoticeLogic.consumeUndo(b, 1500L)?.word)
        assertNotEquals(a, b)
        assertNotEquals(a, aOtherPack)
        assertNotEquals(a, AddWordNoticeLogic.consumeUndo(aOtherPack, 1500L))

        // Once the service clears the notice (first tap) a second tap is a no-op.
        assertNull(AddWordNoticeLogic.consumeUndo(null, 1500L))
        // A late tap after expiry is also a no-op.
        assertNull(AddWordNoticeLogic.consumeUndo(a, 4000L))
        assertNull(AddWordNoticeLogic.consumeUndo(a, 5000L))
    }

    @Test
    fun noticeForOutcomeOnlyShowsForAcceptedAddWhenAllowed() {
        val accepted = AddWordNoticeLogic.noticeForOutcome(
            allowAdd = true,
            outcome = AddWordOutcome.ADDED,
            word = "casa",
            packId = "es",
            nowMs = 1000L,
        )
        assertNotNull(accepted)
        assertEquals(AddWordNotice("casa", "es", 4000L), accepted)

        // Gated states (password/restricted/no-personalized/add disabled) stay silent.
        assertNull(
            AddWordNoticeLogic.noticeForOutcome(
                allowAdd = false,
                outcome = AddWordOutcome.ADDED,
                word = "casa",
                packId = "es",
                nowMs = 1000L,
            ),
        )
        // Any non-accepted outcome never offers "Deshacer".
        for (outcome in AddWordOutcome.entries) {
            if (outcome == AddWordOutcome.ADDED) continue
            assertNull(
                AddWordNoticeLogic.noticeForOutcome(
                    allowAdd = true,
                    outcome = outcome,
                    word = "casa",
                    packId = "es",
                    nowMs = 1000L,
                ),
            )
        }
        assertNull(
            AddWordNoticeLogic.noticeForOutcome(true, AddWordOutcome.ADDED, "", "es", 1000L),
        )
        assertNull(
            AddWordNoticeLogic.noticeForOutcome(true, AddWordOutcome.ADDED, "casa", null, 1000L),
        )
        assertNull(
            AddWordNoticeLogic.noticeForOutcome(true, AddWordOutcome.ADDED, "casa", "", 1000L),
        )
    }

    @Test
    fun layoutAtMinimumWidthKeepsWholeUndoAndCentersShortConfirmation() {
        val layout = AddWordNoticeLayout.layout(
            confirmationText = "Añadida «casa»",
            undoLabel = "Deshacer",
            viewWidth = 320f,
            stripHeight = 48f,
            density = 1f,
            measure = measure(1f),
        )
        assertNotNull(layout)
        layout!!
        assertEquals("Añadida «casa»", layout.confirmation)
        assertEquals(112f, layout.confirmationWidth, 0.001f)
        assertEquals(58f, layout.confirmationLeft, 0.001f)
        assertEquals("Deshacer", layout.undoLabel)
        assertEquals(228f, layout.undoLeft, 0.001f)
        assertEquals(312f, layout.undoRight, 0.001f)
        assertEquals(8f, layout.undoTop, 0.001f)
        assertEquals(40f, layout.undoBottom, 0.001f)
        assertTrue(layout.confirmationLeft >= AddWordNoticeLayout.PADDING_DP)
        assertTrue(
            layout.confirmationLeft + layout.confirmationWidth <=
                layout.undoLeft - AddWordNoticeLayout.GAP_DP + 0.001f,
        )
    }

    @Test
    fun undoHitTestUsesBoundsAndTouchSlop() {
        val layout = AddWordNoticeLayout.layout(
            "Añadida «casa»",
            "Deshacer",
            320f,
            48f,
            1f,
            measure(1f),
        )!!
        assertTrue(layout.undoContains(270f, 24f))
        assertTrue(layout.undoContains(228f, 40f))
        assertTrue(layout.undoContains(312f, 8f))
        assertFalse(layout.undoContains(227.9f, 24f))
        assertFalse(layout.undoContains(270f, 7.9f))
        assertFalse(layout.undoContains(270f, 40.1f))
        // Slop tolerates a finger landing just outside the button; negative slop is zero.
        assertTrue(layout.undoContains(224f, 24f, slop = 4f))
        assertTrue(layout.undoContains(316f, 44f, slop = 4f))
        assertFalse(layout.undoContains(223f, 24f, slop = 4f))
        assertFalse(layout.undoContains(227f, 24f, slop = -5f))
    }

    @Test
    fun layoutFitsConfirmationAndKeepsUndoWholeAtMinimumWidths() {
        for (density in floatArrayOf(1f, 2f, 3f)) {
            val viewWidth = 320f * density
            val stripHeight = 48f * density
            val m = measure(density)
            val short = AddWordNoticeLayout.layout(
                "Añadida «sol»",
                "Deshacer",
                viewWidth,
                stripHeight,
                density,
                m,
            )
            assertNotNull(short)
            short!!
            assertEquals("Añadida «sol»", short.confirmation)
            assertEquals("Deshacer", short.undoLabel)
            val padding = AddWordNoticeLayout.PADDING_DP * density
            val gap = AddWordNoticeLayout.GAP_DP * density
            val undoPadding = AddWordNoticeLayout.UNDO_PADDING_DP * density
            val undoWidth = m("Deshacer") + 2f * undoPadding
            assertEquals(viewWidth - padding, short.undoRight, 0.01f)
            assertEquals(undoWidth, short.undoRight - short.undoLeft, 0.01f)
            assertEquals(8f * density, short.undoTop, 0.01f)
            assertEquals(40f * density, short.undoBottom, 0.01f)
            assertTrue(short.confirmationLeft >= padding - 0.001f)
            assertTrue(short.confirmationLeft + short.confirmationWidth <= short.undoLeft - gap + 0.001f)

            val long = AddWordNoticeLayout.layout(
                "Añadida «palabra larguísima»",
                "Deshacer",
                viewWidth,
                stripHeight,
                density,
                m,
            )
            assertNotNull(long)
            long!!
            assertTrue(long.confirmation.endsWith("\u2026"))
            assertEquals("Deshacer", long.undoLabel)
            assertEquals(m("Deshacer"), long.undoRight - long.undoLeft - 2f * undoPadding, 0.01f)
            val budget = long.undoLeft - gap - padding
            assertTrue(long.confirmationWidth <= budget + 0.001f)
            assertEquals(m(long.confirmation), long.confirmationWidth, 0.01f)
            assertTrue(long.confirmationLeft >= padding - 0.001f)
            assertTrue(long.confirmationLeft + long.confirmationWidth <= long.undoLeft - gap + 0.001f)
        }
    }

    @Test
    fun longConfirmationIsEllipsizedInsideItsLeftArea() {
        val layout = AddWordNoticeLayout.layout(
            "Añadida «palabra»",
            "Deshacer",
            160f,
            48f,
            1f,
            measure(1f),
        )
        assertNotNull(layout)
        layout!!
        assertEquals("Añadi\u2026", layout.confirmation)
        assertEquals(48f, layout.confirmationWidth, 0.001f)
        assertEquals(10f, layout.confirmationLeft, 0.001f)
        assertEquals("Deshacer", layout.undoLabel)
        assertEquals(68f, layout.undoLeft, 0.001f)
        assertEquals(152f, layout.undoRight, 0.001f)
    }

    @Test
    fun confirmationIsBlankedWhenEvenEllipsisExceedsBudget() {
        // budget = 4 so even the bare ellipsis (8) does not fit; undo stays intact.
        val layout = AddWordNoticeLayout.layout(
            "Añadida «palabra»",
            "Deshacer",
            112f,
            48f,
            1f,
            measure(1f),
        )
        assertNotNull(layout)
        layout!!
        assertEquals("", layout.confirmation)
        assertEquals(0f, layout.confirmationWidth, 0.001f)
        assertEquals(AddWordNoticeLayout.PADDING_DP, layout.confirmationLeft, 0.001f)
        assertEquals("Deshacer", layout.undoLabel)
        assertEquals(20f, layout.undoLeft, 0.001f)
        assertEquals(104f, layout.undoRight, 0.001f)
    }

    @Test
    fun layoutRejectsInvalidDimensionsMeasureAndEmptyUndo() {
        val m = measure(1f)
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 0f, 48f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", -5f, 48f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 0f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, -10f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 48f, 0f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 48f, -2f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "", 320f, 48f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 48f, 1f) { 0f })
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 48f, 1f) { Float.NaN })
        // Undo label plus padding does not fit the view.
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 99f, 48f, 1f, m))
        // Strip shorter than twice the vertical undo inset.
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 16f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 320f, 15.9f, 1f, m))
        // Undo fits exactly but leaves no budget for the confirmation area.
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 100f, 48f, 1f, m))
        assertNull(AddWordNoticeLayout.layout("Añadida «casa»", "Deshacer", 108f, 48f, 1f, m))
    }

    @Test
    fun undoLabelIsNeverTruncatedOrOutsideTheViewAtAnyWidth() {
        val longConfirmation = "Añadida «supercalifragilístico»"
        var width = 1f
        var layouts = 0
        while (width <= 400f) {
            val layout = AddWordNoticeLayout.layout(
                longConfirmation,
                "Deshacer",
                width,
                48f,
                1f,
                measure(1f),
            )
            if (layout != null) {
                layouts++
                val padding = AddWordNoticeLayout.PADDING_DP
                val gap = AddWordNoticeLayout.GAP_DP
                assertEquals("Deshacer", layout.undoLabel)
                assertEquals(width - padding, layout.undoRight, 0.01f)
                assertEquals(
                    measure(1f)("Deshacer") + 2f * AddWordNoticeLayout.UNDO_PADDING_DP,
                    layout.undoRight - layout.undoLeft,
                    0.01f,
                )
                assertTrue(layout.undoLeft >= padding - 0.001f)
                if (layout.confirmation.isNotEmpty()) {
                    assertTrue(layout.confirmationLeft >= padding - 0.001f)
                    assertTrue(
                        layout.confirmationLeft + layout.confirmationWidth <=
                            layout.undoLeft - gap + 0.01f,
                    )
                    assertTrue(
                        layout.confirmationWidth <=
                            layout.undoLeft - gap - padding + 0.01f,
                    )
                } else {
                    assertEquals(padding, layout.confirmationLeft, 0.01f)
                }
            }
            width += 1.5f
        }
        assertTrue(layouts > 0)
    }
}
