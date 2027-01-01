package primigenum.blood.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class WordMenuUiStateTest {

    private val normalWidth = 1080f
    private val normalHeight = 800f
    private val density = 2f

    private fun wordMenu(count: Int): UnknownWordState {
        val items = ArrayList<WordMenuItem>(count)
        val candidates = (count - 2).coerceAtLeast(0)
        // Mirror buildWordMenu: ADD_WORD first, engine candidates in order, DISMISS last.
        items.add(
            WordMenuItem(
                WordMenuItemKind.ADD_WORD,
                "word",
                SuggestionPolicy.wordMenuAddLabel("word"),
            ),
        )
        for (i in 0 until candidates) {
            items.add(WordMenuItem(WordMenuItemKind.CORRECTION, "c$i", "c$i"))
        }
        items.add(WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL))
        return UnknownWordState("word", items)
    }

    private fun layoutFor(
        state: WordMenuUiState,
        menu: UnknownWordState,
        scrollOffset: Float = state.scrollOffset,
    ): WordMenuLayout {
        val anchor = KeyRect(0f, 0f, normalWidth / SuggestionStrip.SLOT_COUNT, 48f * density)
        return WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = normalWidth,
            viewHeight = normalHeight,
            density = density,
            scrollOffset = scrollOffset,
        )
    }

    private fun layoutAtHeight(
        state: WordMenuUiState,
        menu: UnknownWordState,
        height: Float,
        scrollOffset: Float = state.scrollOffset,
    ): WordMenuLayout {
        val anchor = KeyRect(0f, 0f, normalWidth / SuggestionStrip.SLOT_COUNT, 48f * density)
        return WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = normalWidth,
            viewHeight = height,
            density = density,
            scrollOffset = scrollOffset,
        )
    }

    private fun click(
        state: WordMenuUiState,
        layout: WordMenuLayout,
        menu: UnknownWordState,
        x: Float,
        y: Float,
    ): WordMenuTouchOutcome {
        val down = WordMenuInteraction.dispatch(
            state,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            x,
            y,
        )
        return WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            x,
            y,
        )
    }

    @Test
    fun openRequiresActionableUnknownWordSuggestionsAndSlotIndicator() {
        val active = wordMenu(5)
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.open(null, true))
        assertEquals(
            WordMenuUiState.CLOSED,
            WordMenuInteraction.open(UnknownWordState("word", emptyList()), true),
        )
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.open(active, false))
        val opened = WordMenuInteraction.open(active, true)
        assertTrue(opened.open)
        assertEquals(0f, opened.scrollOffset, 0f)
        assertNull(opened.pressedRow)
        assertFalse(opened.dragging)
        assertFalse(opened.dragArmed)
        // Any strip change closes and resets scroll/pressed/drag state.
        val pressed = opened.copy(
            scrollOffset = 50f,
            pressedRow = 3,
            dragging = true,
            dragArmed = true,
            dragStartY = 10f,
            dragStartOffset = 50f,
        )
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.close())
        assertTrue(pressed.open)
        assertFalse(WordMenuInteraction.close().open)
    }

    @Test
    fun normalizeStripTrimsPadsAndKeepsUnknownWordOnlyWhenSlotZeroMatches() {
        val active = wordMenu(4)
        val unknownSlot = SuggestionSlot.UnknownWord("word")
        val chip = SuggestionChip("hola", SuggestionKind.CORRECTION)

        val fourSlots = listOf(unknownSlot, SuggestionSlot.Chip(chip), SuggestionSlot.Empty, unknownSlot)
        val normalized = WordMenuInteraction.normalizeStrip(fourSlots, active, true)
        assertEquals(SuggestionStrip.SLOT_COUNT, normalized.slots.size)
        assertEquals(unknownSlot, normalized.slots[0])
        assertEquals(SuggestionSlot.Chip(chip), normalized.slots[1])
        assertEquals(SuggestionSlot.Empty, normalized.slots[2])
        assertEquals(active, normalized.unknownWord)

        val padded = WordMenuInteraction.normalizeStrip(listOf(unknownSlot), active, true)
        assertEquals(SuggestionStrip.SLOT_COUNT, padded.slots.size)
        assertEquals(SuggestionSlot.Empty, padded.slots[1])
        assertEquals(SuggestionSlot.Empty, padded.slots[2])

        // Unknown word state without the slot zero indicator stays inactive.
        val noSlot = listOf(SuggestionSlot.Chip(chip), unknownSlot, SuggestionSlot.Empty)
        assertNull(WordMenuInteraction.normalizeStrip(noSlot, active, true).unknownWord)
        // Empty menu or disabled suggestions also deactivate the menu.
        assertNull(WordMenuInteraction.normalizeStrip(listOf(unknownSlot), active.copy(menu = emptyList()), true).unknownWord)
        val disabled = WordMenuInteraction.normalizeStrip(fourSlots, active, false)
        assertTrue(disabled.slots.all { it == SuggestionSlot.Empty })
        assertNull(disabled.unknownWord)
    }

    @Test
    fun normalizeStripRequiresUnknownWordAndSlotWordToMatch() {
        val active = wordMenu(4)
        val mismatch = WordMenuInteraction.normalizeStrip(
            listOf(SuggestionSlot.UnknownWord("aaa"), SuggestionSlot.Empty, SuggestionSlot.Empty),
            active.copy(word = "bbb"),
            true,
        )
        assertNull(mismatch.unknownWord)
        val matching = active.copy(word = "bbb")
        val match = WordMenuInteraction.normalizeStrip(
            listOf(SuggestionSlot.UnknownWord("bbb"), SuggestionSlot.Empty, SuggestionSlot.Empty),
            matching,
            true,
        )
        assertEquals(matching, match.unknownWord)
    }

    @Test
    fun labelCacheKeyChangesWhenOnlyHeightMovesTheVisibleRowWindow() {
        val menu = wordMenu(6)
        val state = WordMenuInteraction.open(menu, true).copy(scrollOffset = 92f)
        val taller = layoutAtHeight(state, menu, 600f)
        val shorter = layoutAtHeight(state, menu, 550f)
        // Height-only change keeps offset and widths while moving the row window.
        assertEquals(92f, taller.scrollOffset, 0f)
        assertEquals(92f, shorter.scrollOffset, 0f)
        assertEquals(taller.title.width, shorter.title.width, 0f)
        assertEquals(taller.rows.first().width, shorter.rows.first().width, 0f)
        assertEquals(1..5, taller.visibleRange)
        assertEquals(1..4, shorter.visibleRange)
        assertEquals(5, taller.rows.size)
        assertEquals(4, shorter.rows.size)

        val tallerKey = wordMenuLabelCacheKey(menu, taller, normalWidth.toInt())
        val shorterKey = wordMenuLabelCacheKey(menu, shorter, normalWidth.toInt())
        assertEquals(tallerKey, wordMenuLabelCacheKey(menu, taller, normalWidth.toInt()))
        assertEquals(tallerKey, wordMenuLabelCacheKey(menu, taller, normalWidth.toInt()))
        assertNotEquals(tallerKey, shorterKey)
        assertEquals(taller.visibleRange.first, tallerKey.visibleStart)
        assertEquals(taller.rows.size, tallerKey.rowCount)
        assertEquals(shorter.visibleRange.first, shorterKey.visibleStart)
        assertEquals(shorter.rows.size, shorterKey.rowCount)
    }

    @Test
    fun labelCacheKeyCoversWordItemsViewWidthAndInPlaceLabelChanges() {
        val menu = wordMenu(5)
        val state = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(state, menu)
        val base = wordMenuLabelCacheKey(menu, layout, normalWidth.toInt())
        assertEquals(base, wordMenuLabelCacheKey(menu, layout, normalWidth.toInt()))
        assertNotEquals(base, wordMenuLabelCacheKey(menu.copy(word = "otra"), layout, normalWidth.toInt()))
        val relabeled = menu.copy(menu = menu.menu.map { it.copy(label = it.label + "!") })
        assertEquals(menu.menu.size, relabeled.menu.size)
        assertNotEquals(base, wordMenuLabelCacheKey(relabeled, layout, normalWidth.toInt()))
        assertNotEquals(base, wordMenuLabelCacheKey(menu, layout, 720))
    }

    @Test
    fun closedStateIsNotConsumedSoNormalRoutingContinues() {
        val menu = wordMenu(5)
        val state = WordMenuUiState.CLOSED
        val layout = layoutFor(state, menu)
        val row = layout.rows.first()
        val outcome = WordMenuInteraction.dispatch(
            state,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertFalse(outcome.consumed)
        assertEquals(WordMenuUiState.CLOSED, outcome.state)
        assertEquals(WordMenuTouchAction.None, outcome.action)
    }

    @Test
    fun tappingVisibleRowSelectsAbsoluteIndexAndCloses() {
        val menu = wordMenu(8)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        val row = layout.rows[1]
        val down = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(1, down.state.pressedRow)
        assertTrue(down.state.dragArmed)
        assertFalse(down.state.dragging)
        assertTrue(down.state.open)
        assertTrue(down.consumed)
        val up = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(WordMenuUiState.CLOSED, up.state)
        assertEquals(WordMenuTouchAction.SelectItem(1), up.action)
        assertTrue(up.consumed)
    }

    @Test
    fun addWordRowSelectsAndDismissClosesLocallyWithoutCallback() {
        val menu = wordMenu(5)
        val opened = WordMenuInteraction.open(menu, true)
        var layout = layoutFor(opened, menu)
        val addIndex = menu.menu.indexOfFirst { it.kind == WordMenuItemKind.ADD_WORD }
        assertEquals(0, addIndex)
        val lastRow = layout.rows[addIndex]
        val addOutcome = click(
            opened,
            layout,
            menu,
            lastRow.centerX,
            lastRow.centerY,
        )
        assertEquals(WordMenuTouchAction.SelectItem(addIndex), addOutcome.action)
        assertEquals(WordMenuUiState.CLOSED, addOutcome.state)

        val dismissIndex = menu.menu.indexOfFirst { it.kind == WordMenuItemKind.DISMISS }
        val dismissRow = layout.rows[dismissIndex]
        val dismissOutcome = click(
            opened,
            layout,
            menu,
            dismissRow.centerX,
            dismissRow.centerY,
        )
        assertEquals(WordMenuTouchAction.Dismiss, dismissOutcome.action)
        assertEquals(WordMenuUiState.CLOSED, dismissOutcome.state)
        assertTrue(dismissOutcome.consumed)
    }

    @Test
    fun movingWithinTouchSlopOffThePressedRowCancelsSelectionAndKeepsMenuOpen() {
        val menu = wordMenu(6)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        val row = layout.rows[0]
        val down = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(0, down.state.pressedRow)
        assertTrue(down.state.dragArmed)
        // Within the slop (dy = 0) the gesture never becomes a drag; leaving the row
        // only cancels the pending selection.
        val moved = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            -50f,
            row.centerY,
            touchSlop = 20f,
        )
        assertNull(moved.state.pressedRow)
        assertFalse(moved.state.dragging)
        assertEquals(0f, moved.state.scrollOffset, 0f)
        assertTrue(moved.state.open)
        assertEquals(WordMenuTouchAction.None, moved.action)
        val up = WordMenuInteraction.dispatch(
            moved.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
            touchSlop = 20f,
        )
        assertEquals(WordMenuTouchAction.None, up.action)
        assertTrue(up.state.open)
        assertNull(up.state.pressedRow)
        assertFalse(up.state.dragArmed)
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.close())
    }

    @Test
    fun dragOfNpxSetsClampedOffsetWithoutApplyingItemOrClosing() {
        val menu = wordMenu(40)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        assertTrue(layout.maxScroll > 0f)
        val row = layout.rows.first()
        val down = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        // Moving up by 150 px scrolls down 150 px; the tap is cancelled by the drag.
        val moved = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            row.centerX,
            row.centerY - 150f,
            20f,
        )
        assertTrue(moved.state.dragging)
        assertNull(moved.state.pressedRow)
        assertTrue(moved.state.open)
        assertEquals(150f, moved.state.scrollOffset, 1e-3f)
        assertEquals(WordMenuTouchAction.None, moved.action)
        val up = WordMenuInteraction.dispatch(
            moved.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY - 150f,
            20f,
        )
        assertEquals(WordMenuTouchAction.None, up.action)
        assertTrue(up.state.open)
        assertFalse(up.state.dragging)
        assertFalse(up.state.dragArmed)
        assertEquals(150f, up.state.scrollOffset, 1e-3f)

        // Past the slop the gesture is a drag even with an explicit slop; the offset
        // clamps at maxScroll and never goes negative.
        val small = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        val underSlop = WordMenuInteraction.dispatch(
            small.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            row.centerX,
            row.centerY - 10f,
            20f,
        )
        assertFalse(underSlop.state.dragging)
        assertEquals(0, underSlop.state.pressedRow)
        assertEquals(0f, underSlop.state.scrollOffset, 0f)
        val pastSlop = WordMenuInteraction.dispatch(
            underSlop.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            row.centerX,
            row.centerY - 21f,
            20f,
        )
        assertTrue(pastSlop.state.dragging)
        assertNull(pastSlop.state.pressedRow)
        assertEquals(21f, pastSlop.state.scrollOffset, 1e-3f)

        val toEndLayout = layoutFor(pastSlop.state, menu)
        val endRow = toEndLayout.rows.first()
        val endDown = WordMenuInteraction.dispatch(
            pastSlop.state,
            WordMenuTouchPhase.DOWN,
            toEndLayout,
            menu.menu,
            endRow.centerX,
            endRow.centerY,
        )
        val pulledUp = WordMenuInteraction.dispatch(
            endDown.state,
            WordMenuTouchPhase.MOVE,
            toEndLayout,
            menu.menu,
            endRow.centerX,
            endRow.centerY - 1_000_000f,
            20f,
        )
        assertEquals(toEndLayout.maxScroll, pulledUp.state.scrollOffset, 1e-3f)
        val pastEndLayout = layoutFor(pulledUp.state, menu)
        assertEquals(toEndLayout.maxScroll, pastEndLayout.scrollOffset, 1e-3f)
        val endUp = WordMenuInteraction.dispatch(
            pulledUp.state,
            WordMenuTouchPhase.UP,
            pastEndLayout,
            menu.menu,
            endRow.centerX,
            pastEndLayout.rows.first().centerY - 1_000_000f,
            20f,
        )
        assertEquals(WordMenuTouchAction.None, endUp.action)
        assertTrue(endUp.state.open)
        assertEquals(toEndLayout.maxScroll, endUp.state.scrollOffset, 1e-3f)

        val backLayout = layoutFor(endUp.state, menu)
        val backRow = backLayout.rows.first()
        val backDown = WordMenuInteraction.dispatch(
            endUp.state,
            WordMenuTouchPhase.DOWN,
            backLayout,
            menu.menu,
            backRow.centerX,
            backRow.centerY,
        )
        val pulledDown = WordMenuInteraction.dispatch(
            backDown.state,
            WordMenuTouchPhase.MOVE,
            backLayout,
            menu.menu,
            backRow.centerX,
            backRow.centerY + 1_000_000f,
            20f,
        )
        assertEquals(0f, pulledDown.state.scrollOffset, 1e-3f)
    }

    @Test
    fun tapAfterScrollSelectsTheAbsoluteRowUnderTheFinger() {
        val menu = wordMenu(40)
        val scrolled = WordMenuInteraction.open(menu, true).copy(scrollOffset = 700f)
        val layout = layoutFor(scrolled, menu)
        assertEquals(700f, layout.scrollOffset, 1e-3f)
        assertTrue(layout.visibleRange.first > 0)
        val pickedRow = layout.rows[2]
        val expected = layout.visibleRange.first + 2
        assertTrue(expected in layout.visibleRange)
        val outcome = click(scrolled, layout, menu, pickedRow.centerX, pickedRow.centerY)
        assertEquals(WordMenuTouchAction.SelectItem(expected), outcome.action)
        assertEquals(WordMenuUiState.CLOSED, outcome.state)
        assertTrue(outcome.consumed)
    }

    @Test
    fun tappingTitleGapsAndOutsideClosesConsumedWithoutAction() {
        val menu = wordMenu(8)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        val title = layout.title
        val titleTap = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            title.centerX,
            title.centerY,
        )
        assertEquals(WordMenuUiState.CLOSED, titleTap.state)
        assertEquals(WordMenuTouchAction.None, titleTap.action)
        assertTrue(titleTap.consumed)

        val row = layout.rows[0]
        val gapY = (title.bottom + row.top) / 2f
        assertTrue(WordMenuGeometry.itemIndexAt(layout, title.centerX, gapY) == null)
        val gapTap = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            title.centerX,
            gapY,
        )
        assertEquals(WordMenuUiState.CLOSED, gapTap.state)
        assertTrue(gapTap.consumed)

        val outsideTap = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            normalWidth - 2f,
            normalHeight - 2f,
        )
        assertEquals(WordMenuUiState.CLOSED, outsideTap.state)
        assertEquals(WordMenuTouchAction.None, outsideTap.action)
        assertTrue(outsideTap.consumed)
    }

    @Test
    fun cancelClosesTheMenu() {
        val menu = wordMenu(5)
        val opened = WordMenuInteraction.open(menu, true).copy(pressedRow = 1)
        val layout = layoutFor(opened, menu)
        val outcome = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.CANCEL,
            layout,
            menu.menu,
            0f,
            0f,
        )
        assertEquals(WordMenuUiState.CLOSED, outcome.state)
        assertTrue(outcome.consumed)
    }

    @Test
    fun draggingReachesAllFortyItemsWithClampedOffsets() {
        val menu = wordMenu(40)
        assertEquals(40, menu.menu.size)
        var state = WordMenuInteraction.open(menu, true)
        val firstLayout = layoutFor(state, menu)
        assertTrue(firstLayout.maxScroll > 0f)
        val visited = BooleanArray(menu.menu.size)
        var guard = 0
        while (guard < 60) {
            val layout = layoutFor(state, menu)
            assertEquals(
                WordMenuGeometry.clampScroll(state.scrollOffset, layout.maxScroll),
                layout.scrollOffset,
                1e-3f,
            )
            for (index in layout.visibleRange) visited[index] = true
            if (layout.scrollOffset >= layout.maxScroll) break
            val row = layout.rows.first()
            val tapY = (maxOf(row.top, layout.viewport.top) +
                minOf(row.bottom, layout.viewport.bottom)) / 2f
            val down = WordMenuInteraction.dispatch(
                state,
                WordMenuTouchPhase.DOWN,
                layout,
                menu.menu,
                row.centerX,
                tapY,
                20f,
            )
            val before = down.state.scrollOffset
            val moved = WordMenuInteraction.dispatch(
                down.state,
                WordMenuTouchPhase.MOVE,
                layout,
                menu.menu,
                row.centerX,
                tapY - 300f,
                20f,
            )
            assertTrue(moved.state.dragging)
            assertEquals((before + 300f).coerceAtMost(layout.maxScroll), moved.state.scrollOffset, 1e-3f)
            val up = WordMenuInteraction.dispatch(
                moved.state,
                WordMenuTouchPhase.UP,
                layout,
                menu.menu,
                row.centerX,
                tapY - 300f,
                20f,
            )
            assertEquals(WordMenuTouchAction.None, up.action)
            assertTrue(up.state.open)
            assertTrue(up.state.scrollOffset > before)
            state = up.state
            guard++
        }
        val lastLayout = layoutFor(state, menu)
        assertEquals(lastLayout.maxScroll, lastLayout.scrollOffset, 1e-3f)
        assertEquals(39, lastLayout.visibleRange.last)
        assertTrue(visited.all { it })

        // Further drags past the end keep the offset clamped at maxScroll, menu open.
        val lastRow = lastLayout.rows.first()
        val lastY = (maxOf(lastRow.top, lastLayout.viewport.top) +
            minOf(lastRow.bottom, lastLayout.viewport.bottom)) / 2f
        val endDown = WordMenuInteraction.dispatch(
            state,
            WordMenuTouchPhase.DOWN,
            lastLayout,
            menu.menu,
            lastRow.centerX,
            lastY,
        )
        assertEquals(lastLayout.maxScroll, endDown.state.scrollOffset, 1e-3f)
        assertTrue(endDown.state.dragArmed)
        val pastEnd = WordMenuInteraction.dispatch(
            endDown.state,
            WordMenuTouchPhase.MOVE,
            lastLayout,
            menu.menu,
            lastRow.centerX,
            lastY - 100_000f,
        )
        assertEquals(lastLayout.maxScroll, pastEnd.state.scrollOffset, 1e-3f)
        assertEquals(WordMenuTouchAction.None, pastEnd.action)
        assertTrue(pastEnd.state.open)

        // Dragging back down clamps at offset 0, again without closing or acting.
        val backLayout = layoutFor(pastEnd.state, menu)
        val backRow = backLayout.rows.first()
        val backY = (maxOf(backRow.top, backLayout.viewport.top) +
            minOf(backRow.bottom, backLayout.viewport.bottom)) / 2f
        val backDown = WordMenuInteraction.dispatch(
            pastEnd.state,
            WordMenuTouchPhase.DOWN,
            backLayout,
            menu.menu,
            backRow.centerX,
            backY,
        )
        val toStart = WordMenuInteraction.dispatch(
            backDown.state,
            WordMenuTouchPhase.MOVE,
            backLayout,
            menu.menu,
            backRow.centerX,
            backY + 100_000f,
        )
        assertEquals(0f, toStart.state.scrollOffset, 1e-3f)
        assertEquals(WordMenuTouchAction.None, toStart.action)
        assertTrue(toStart.state.open)
    }

    @Test
    fun narrowViewWithSingleRowStillScrollsAndTaps() {
        val menu = wordMenu(40)
        val opened = WordMenuInteraction.open(menu, true)
        val tinyWidth = 400f
        val tinyHeight = 128f
        val tinyDensity = 1f
        val anchor = KeyRect(0f, 0f, tinyWidth / SuggestionStrip.SLOT_COUNT, 48f)
        val layout = WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = tinyWidth,
            viewHeight = tinyHeight,
            density = tinyDensity,
            scrollOffset = 0f,
        )
        assertEquals(1, layout.maxVisibleRows)
        assertEquals(1, layout.rows.size)
        assertTrue(layout.maxScroll > 0f)
        val row = layout.rows.first()
        val selected = click(opened, layout, menu, row.centerX, row.centerY)
        assertEquals(WordMenuTouchAction.SelectItem(layout.visibleRange.first), selected.action)
        assertEquals(WordMenuUiState.CLOSED, selected.state)

        // Tapping below the viewport inside the panel padding closes and consumes.
        val below = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            (layout.panel.bottom + layout.rows.last().bottom) / 2f,
        )
        assertEquals(WordMenuUiState.CLOSED, below.state)
        assertTrue(below.consumed)
        assertEquals(WordMenuTouchAction.None, below.action)

        // Dragging by a full pitch lands item 1 in the single-row viewport.
        val down = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        val moved = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            row.centerX,
            row.centerY - layout.rowPitch,
            1f,
        )
        val scrolledLayout = WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = tinyWidth,
            viewHeight = tinyHeight,
            density = tinyDensity,
            scrollOffset = moved.state.scrollOffset,
        )
        assertEquals(1, scrolledLayout.visibleRange.first)
        assertEquals(1, scrolledLayout.visibleRange.last)
        val afterScroll = click(
            moved.state,
            scrolledLayout,
            menu,
            scrolledLayout.rows.first().centerX,
            scrolledLayout.rows.first().centerY,
        )
        assertEquals(WordMenuTouchAction.SelectItem(1), afterScroll.action)
    }

    @Test
    fun staleScrollOffsetIsClampedByTheLayoutAndTapsTheLastVisibleRows() {
        val menu = wordMenu(40)
        val stale = WordMenuInteraction.open(menu, true).copy(scrollOffset = 999_999f)
        val layout = layoutFor(stale, menu)
        assertTrue(layout.maxScroll > 0f)
        assertEquals(layout.maxScroll, layout.scrollOffset, 1e-3f)
        assertEquals(39, layout.visibleRange.last)
        assertEquals(33..39, layout.visibleRange)
        val row = layout.rows.first()
        val down = WordMenuInteraction.dispatch(
            stale,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(layout.maxScroll, down.state.scrollOffset, 1e-3f)
        assertEquals(33, down.state.pressedRow)
        val up = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(WordMenuTouchAction.SelectItem(33), up.action)
        assertEquals(WordMenuUiState.CLOSED, up.state)
    }

    @Test
    fun openMenuWithNoUsableRowsClosesOnEveryTouchPhase() {
        val menu = wordMenu(5)
        val opened = WordMenuInteraction.open(menu, true)
        val anchor = KeyRect(0f, 0f, normalWidth / SuggestionStrip.SLOT_COUNT, 48f * density)
        val tiny = WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = normalWidth,
            viewHeight = 10f,
            density = density,
        )
        assertFalse(WordMenuGeometry.isUsable(tiny))
        assertTrue(tiny.rows.isEmpty())
        for (phase in WordMenuTouchPhase.values()) {
            val outcome = WordMenuInteraction.dispatch(
                opened,
                phase,
                tiny,
                menu.menu,
                tiny.panel.centerX,
                tiny.panel.centerY,
            )
            assertEquals(WordMenuUiState.CLOSED, outcome.state)
            assertEquals(WordMenuTouchAction.None, outcome.action)
            assertTrue(outcome.consumed)
        }
    }

    @Test
    fun underlineWaveIsBoundedDeterministicAndCapped() {
        val points = WordUnderline.wavePoints(10f, 60f, 100f, 2f, 5f)
        val again = WordUnderline.wavePoints(10f, 60f, 100f, 2f, 5f)
        assertTrue(points.isNotEmpty())
        assertEquals(0, points.size % 2)
        assertArrayEquals(again, points, 0f)
        var i = 0
        while (i < points.size) {
            val x = points[i]
            val y = points[i + 1]
            assertTrue(x >= 10f - 1e-4f)
            assertTrue(x <= 60f + 1e-4f)
            assertTrue(abs(y - 100f) <= 2f + 1e-3f)
            i += 2
        }
        assertEquals(10f, points[0], 1e-4f)
        assertEquals(60f, points[points.size - 2], 1e-4f)

        assertEquals(0, WordUnderline.wavePoints(5f, 5f, 0f, 2f, 5f).size)
        assertEquals(0, WordUnderline.wavePoints(10f, 5f, 0f, 2f, 5f).size)
        assertEquals(0, WordUnderline.wavePoints(0f, 5f, 0f, 0f, 5f).size)
        assertEquals(0, WordUnderline.wavePoints(0f, 5f, 0f, 2f, 0f).size)
        assertEquals(WordUnderline.MAX_SEGMENTS, WordUnderline.segmentCount(1_000_000f, 0.001f))
        val huge = WordUnderline.wavePoints(0f, 1_000_000f, 0f, 2f, 0.001f)
        assertEquals((WordUnderline.MAX_SEGMENTS + 1) * 2, huge.size)
    }

    @Test
    fun textFitTruncatesWholeCodePointsForEmojiAndLongWords() {
        val measure: (String) -> Float = { text -> text.codePointCount(0, text.length) * 10f }
        val word = "a".repeat(30) + "\uD83D\uDE00\uD83D\uDE01"
        assertEquals(32, word.codePointCount(0, word.length))
        val fitted = WordTextFit.fit(word, 50f, measure)
        assertTrue(fitted.codePointCount(0, fitted.length) <= 5)
        assertTrue(measure(fitted) <= 50f)
        assertTrue(fitted.endsWith("\u2026"))
        var i = 0
        while (i < fitted.length) {
            val c = fitted[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue(i + 1 < fitted.length && Character.isLowSurrogate(fitted[i + 1]))
                i += 2
            } else {
                assertFalse(Character.isLowSurrogate(c))
                i += 1
            }
        }

        val emoji = "\uD83D\uDE00\uD83D\uDE01\uD83D\uDE02"
        assertEquals("\uD83D\uDE00\u2026", WordTextFit.fit(emoji, 20f, measure))
        assertEquals("canci\u00f3n", WordTextFit.fit("canci\u00f3n", 70f, measure))
        assertEquals("", WordTextFit.fit("canci\u00f3n", 0f, measure))
        assertEquals("\u2026", WordTextFit.fit("abc", 5f, measure))
    }

    @Test
    fun unknownWordChipLayoutReservesMarkerAndFitsWordInRemainingWidth() {
        val measure: (String) -> Float = { text -> text.codePointCount(0, text.length) * 10f }
        val density = 2f
        val chipWidth = 200f
        val available = chipWidth - UnknownWordChipLayout.PADDING_DP * density
        val markerWidth = measure(UnknownWordChipLayout.MARKER)
        assertEquals(50f, markerWidth, 1e-4f)
        assertEquals("Nueva", UnknownWordChipLayout.MARKER)
        val column = UnknownWordChipLayout.layout("palabra", chipWidth, density, measure)
        assertNotNull(column)
        assertEquals("Nueva", column!!.marker)
        assertEquals(50f, column.markerWidth, 1e-4f)
        assertEquals(UnknownWordChipLayout.MARKER_GAP_DP * density, column.gap, 1e-4f)
        assertEquals("palabra", column.word)
        assertEquals(70f, column.wordWidth, 1e-4f)
        assertTrue(column.wordWidth <= available - column.markerWidth - column.gap)
        assertTrue(column.totalWidth <= available)
        assertEquals(
            column.markerWidth + column.gap + column.wordWidth,
            column.totalWidth,
            1e-4f,
        )

        // A long word is truncated inside its budget; the marker is never shortened.
        val long = UnknownWordChipLayout.layout("a".repeat(20), chipWidth, density, measure)
        assertNotNull(long)
        assertTrue(long!!.word.endsWith("\u2026"))
        assertTrue(long.wordWidth <= available - long.markerWidth - long.gap)
        assertEquals("Nueva", long.marker)
        assertTrue(long.totalWidth <= available)

        // A chip where only the marker fits still advertises the menu.
        val markerOnly = UnknownWordChipLayout.layout("palabra", 75f, density, measure)
        assertNotNull(markerOnly)
        assertEquals("", markerOnly!!.word)
        assertEquals("Nueva", markerOnly.marker)
        assertEquals(50f, markerOnly.totalWidth, 1e-4f)
        assertTrue(markerOnly.totalWidth <= 75f - UnknownWordChipLayout.PADDING_DP * density)

        // No room for the chip or the marker: nothing is drawn.
        assertNull(UnknownWordChipLayout.layout("palabra", 60f, density, measure))
        assertNull(UnknownWordChipLayout.layout("palabra", 16f, density, measure))
        assertNull(UnknownWordChipLayout.layout("palabra", 0f, density, measure))
        assertNull(UnknownWordChipLayout.layout("palabra", -5f, density, measure))
        assertNull(UnknownWordChipLayout.layout("palabra", chipWidth, density) { 0f })
    }

    @Test
    fun unknownWordChipLayoutDropsWordWhenEllipsisExceedsBudget() {
        val measure: (String) -> Float = { text -> text.codePointCount(0, text.length) * 10f }
        val density = 2f
        // available = 75 - 16 = 59, marker = 50, gap = 6, wordBudget = 3 < width("…") = 10.
        val narrow = UnknownWordChipLayout.layout("palabra", 75f, density, measure)
        assertNotNull(narrow)
        assertEquals("", narrow!!.word)
        assertEquals(0f, narrow.wordWidth, 0f)
        assertEquals(50f, narrow.totalWidth, 1e-4f)
        assertTrue(narrow.totalWidth <= 75f - UnknownWordChipLayout.PADDING_DP * density)

        // A marker wider than the available space leaves nothing to draw.
        assertNull(UnknownWordChipLayout.layout("palabra", 60f, density, measure))

        // Every non-null layout keeps the chip inside its available width.
        var chipWidth = 1f
        while (chipWidth <= 400f) {
            val layout = UnknownWordChipLayout.layout("palabra", chipWidth, density, measure)
            if (layout != null) {
                val available = chipWidth - UnknownWordChipLayout.PADDING_DP * density
                assertTrue(layout.totalWidth <= available)
                assertEquals("Nueva", layout.marker)
                assertEquals(5, layout.marker.codePointCount(0, layout.marker.length))
                assertTrue(layout.wordWidth <= 0f || layout.word.endsWith("\u2026") || layout.word == "palabra")
            }
            chipWidth += 1.5f
        }
    }

    @Test
    fun unknownWordChipLayoutKeepsTextualMarkerAtMinimumKeyboardWidth() {
        for (density in floatArrayOf(1f, 2f, 3f)) {
            val measure: (String) -> Float = { text ->
                text.codePointCount(0, text.length) * 8f * density
            }
            val cell = 320f * density / SuggestionStrip.SLOT_COUNT
            val chipWidth = cell - 2f * density
            val available = chipWidth - UnknownWordChipLayout.PADDING_DP * density
            val short = UnknownWordChipLayout.layout("sol", chipWidth, density, measure)
            assertNotNull(short)
            assertEquals("Nueva", short!!.marker)
            assertEquals(5, short.marker.codePointCount(0, short.marker.length))
            assertEquals("sol", short.word)
            assertTrue(short.totalWidth <= available)

            val long = UnknownWordChipLayout.layout("palabra", chipWidth, density, measure)
            assertNotNull(long)
            assertEquals("Nueva", long!!.marker)
            assertEquals("palab\u2026", long.word)
            assertTrue(long.wordWidth <= available - long.markerWidth - long.gap)
            assertTrue(long.totalWidth <= available)

            // At 320dp the word budget is 55.5% of the available chip width (was 30.7%
            // with the eight-code-point marker), so an eight-letter word keeps five.
            val wordBudget = available - long.markerWidth - long.gap
            assertTrue(wordBudget >= available * 0.5f)
            val eight = UnknownWordChipLayout.layout("palabras", chipWidth, density, measure)
            assertNotNull(eight)
            assertEquals("Nueva", eight!!.marker)
            assertEquals("palab\u2026", eight.word)
            val kept = eight.word.removeSuffix("\u2026")
            assertTrue(kept.codePointCount(0, kept.length) >= 4)
            assertTrue(eight.wordWidth <= wordBudget)
            assertTrue(eight.totalWidth <= available)
        }
    }

    @Test
    fun unknownWordChipMarkerNeverTruncatesAndStaysOffOtherChips() {
        assertEquals("Nueva", UnknownWordChipLayout.MARKER)
        assertTrue(UnknownWordChipLayout.MARKER.codePointCount(0, UnknownWordChipLayout.MARKER.length) <= 6)
        for (density in floatArrayOf(1f, 2f, 3f)) {
            val measure: (String) -> Float = { text ->
                text.codePointCount(0, text.length) * 8f * density
            }
            var chipWidth = 1f
            while (chipWidth <= 400f) {
                val layout = UnknownWordChipLayout.layout("palabras", chipWidth, density, measure)
                if (layout != null) {
                    assertEquals(UnknownWordChipLayout.MARKER, layout.marker)
                    assertEquals(
                        UnknownWordChipLayout.MARKER.codePointCount(0, UnknownWordChipLayout.MARKER.length),
                        layout.marker.codePointCount(0, layout.marker.length),
                    )
                }
                chipWidth += 1.5f
            }
        }

        // Only the unknown-word slot carries the marker; engine and add-word chips keep
        // their own labels and never receive it.
        val menu = wordMenu(3).menu
        val chips = listOf(
            SuggestionChip("casa", SuggestionKind.CORRECTION),
            SuggestionChip("casas", SuggestionKind.PREFIX),
            SuggestionChip("palabras", SuggestionKind.ADD_WORD),
        )
        val slots = stripSlots(chips, UnknownWordState("palabras", menu))
        val unknownSlots = slots.filterIsInstance<SuggestionSlot.UnknownWord>()
        assertEquals(1, unknownSlots.size)
        assertEquals("palabras", unknownSlots[0].word)
        val chipSlots = slots.filterIsInstance<SuggestionSlot.Chip>()
        assertTrue(chipSlots.isNotEmpty())
        for (slot in chipSlots) {
            val label = SuggestionPolicy.chipLabel(slot.chip)
            assertFalse(label == UnknownWordChipLayout.MARKER)
            assertFalse(label.startsWith(UnknownWordChipLayout.MARKER))
        }
        val withoutUnknown = stripSlots(chips, null)
        assertTrue(withoutUnknown.filterIsInstance<SuggestionSlot.UnknownWord>().isEmpty())
    }

    @Test
    fun staleLayoutRowIndicesOutsideReducedMenuAreIgnoredOrClose() {
        val menu = wordMenu(6)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        assertEquals(6, layout.rows.size)
        assertEquals(0..5, layout.visibleRange)
        assertEquals(0f, layout.maxScroll, 0f)

        // A layout cached for six rows can outlive a menu that shrank to two items: any
        // touch that resolves to an index outside the live menu must not crash or act.
        val reduced = menu.copy(menu = menu.menu.take(2))
        val lastRow = layout.rows.last()
        val down = WordMenuInteraction.dispatch(
            opened,
            WordMenuTouchPhase.DOWN,
            layout,
            reduced.menu,
            lastRow.centerX,
            lastRow.centerY,
        )
        assertEquals(WordMenuUiState.CLOSED, down.state)
        assertEquals(WordMenuTouchAction.None, down.action)
        assertTrue(down.consumed)

        val armed = opened.copy(
            pressedRow = 5,
            dragArmed = true,
            dragStartY = lastRow.centerY,
            dragStartOffset = 0f,
        )
        val move = WordMenuInteraction.dispatch(
            armed,
            WordMenuTouchPhase.MOVE,
            layout,
            reduced.menu,
            lastRow.centerX - 50f,
            lastRow.centerY - 50f,
            1000f,
        )
        assertEquals(armed.copy(pressedRow = null), move.state)
        assertEquals(WordMenuTouchAction.None, move.action)
        assertTrue(move.consumed)

        val up = WordMenuInteraction.dispatch(
            armed,
            WordMenuTouchPhase.UP,
            layout,
            reduced.menu,
            lastRow.centerX,
            lastRow.centerY,
        )
        assertNull(up.state.pressedRow)
        assertFalse(up.state.dragArmed)
        assertFalse(up.state.dragging)
        assertTrue(up.state.open)
        assertEquals(WordMenuTouchAction.None, up.action)
        assertTrue(up.consumed)

        val reducedLayout = layoutFor(opened, reduced)
        val first = reducedLayout.rows.first()
        val picked = click(opened, reducedLayout, reduced, first.centerX, first.centerY)
        assertEquals(WordMenuUiState.CLOSED, picked.state)
        assertEquals(WordMenuTouchAction.SelectItem(0), picked.action)
        assertTrue(picked.consumed)
    }

    @Test
    fun openDedupesSameOriginAndWindowPreservingScrollAndDrag() {
        val menu = wordMenu(6)
        val first = WordMenuInteraction.open(menu, true, origin = "strip")
        assertTrue(first.open)
        assertEquals("strip", first.origin)
        assertEquals(menu.hashCode(), first.menuKey)
        // A second tap on the same trigger and window is not a new open: the same state
        // (with its scroll, press and drag flags) is returned untouched.
        val scrolled = first.copy(scrollOffset = 40f, pressedRow = 2, dragging = true)
        val again = WordMenuInteraction.open(menu, true, previous = scrolled, origin = "strip")
        assertSame(scrolled, again)
        val second = WordMenuInteraction.open(menu, true, previous = first, origin = "strip")
        assertSame(first, second)
        assertEquals(0f, second.scrollOffset, 0f)

        // A different trigger origin starts from a fresh state.
        val otherOrigin = WordMenuInteraction.open(menu, true, previous = scrolled, origin = "confirmed")
        assertNotSame(scrolled, otherOrigin)
        assertEquals(0f, otherOrigin.scrollOffset, 0f)
        assertEquals("confirmed", otherOrigin.origin)
        // A different unknown-word window (word or menu items) also resets.
        val otherWord = UnknownWordState("otra", menu.menu)
        val otherWindow = WordMenuInteraction.open(otherWord, true, previous = scrolled, origin = "strip")
        assertNotSame(scrolled, otherWindow)
        assertEquals(otherWord.hashCode(), otherWindow.menuKey)
        val shrunk = WordMenuInteraction.open(
            menu.copy(menu = menu.menu.take(3)),
            true,
            previous = scrolled,
            origin = "strip",
        )
        assertNotSame(scrolled, shrunk)
        assertEquals(0f, shrunk.scrollOffset, 0f)
        // Inactive state still closes even when a previous open state exists.
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.open(null, true, scrolled, "strip"))
    }

    @Test
    fun unknownWordChipAttenuatesOnlyWhileMenuIsOpen() {
        assertEquals(1f, UnknownWordChipLayout.chipAlpha(false), 0f)
        assertEquals(UnknownWordChipLayout.MENU_OPEN_ALPHA, UnknownWordChipLayout.chipAlpha(true), 0f)
        val opaque = 0xFF112233.toInt()
        assertEquals(opaque, UnknownWordChipLayout.attenuatedColor(opaque, false))
        val dimmed = UnknownWordChipLayout.attenuatedColor(opaque, true)
        assertEquals(0x11, (dimmed ushr 16) and 0xFF)
        assertEquals(0x22, (dimmed ushr 8) and 0xFF)
        assertEquals(0x33, dimmed and 0xFF)
        assertEquals(
            (0xFF * UnknownWordChipLayout.MENU_OPEN_ALPHA).toInt(),
            (dimmed ushr 24) and 0xFF,
        )
        assertTrue(((dimmed ushr 24) and 0xFF) in 1..254)
        // Translucent colors keep their own alpha scaled, never brightened.
        val translucent = 0x80223344.toInt()
        val scaled = UnknownWordChipLayout.attenuatedColor(translucent, true)
        assertEquals(
            (0x80 * UnknownWordChipLayout.MENU_OPEN_ALPHA).toInt(),
            (scaled ushr 24) and 0xFF,
        )
        assertEquals(0x223344, scaled and 0x00FFFFFF)
        assertEquals(0x00000000, UnknownWordChipLayout.attenuatedColor(0, true))
    }

    @Test
    fun labelCacheKeyCoversOverflowIndicatorState() {
        val menu = wordMenu(8)
        val state = WordMenuInteraction.open(menu, true)
        val top = layoutFor(state, menu)
        assertTrue(WordMenuGeometry.hasOverflow(top))
        val topKey = wordMenuLabelCacheKey(menu, top, normalWidth.toInt())
        assertTrue(topKey.hasOverflow)
        assertEquals(topKey, wordMenuLabelCacheKey(menu, top, normalWidth.toInt()))

        val end = layoutFor(state, menu, scrollOffset = top.maxScroll)
        assertEquals(7, end.visibleRange.last)
        assertFalse(WordMenuGeometry.hasOverflow(end))
        val endKey = wordMenuLabelCacheKey(menu, end, normalWidth.toInt())
        assertFalse(endKey.hasOverflow)
        assertNotEquals(topKey, endKey)
        assertNotEquals(topKey, topKey.copy(hasOverflow = false))
    }
}
