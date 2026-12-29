package primigenum.blood.keyboard

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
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
        for (i in 0 until candidates) {
            items.add(WordMenuItem(WordMenuItemKind.CORRECTION, "c$i", "c$i"))
        }
        items.add(
            WordMenuItem(
                WordMenuItemKind.ADD_WORD,
                "word",
                SuggestionPolicy.wordMenuAddLabel("word"),
            ),
        )
        items.add(WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL))
        return UnknownWordState("word", items)
    }

    private fun layoutFor(
        state: WordMenuUiState,
        menu: UnknownWordState,
        page: Int = state.page,
    ): WordMenuLayout {
        val anchor = KeyRect(0f, 0f, normalWidth / SuggestionStrip.SLOT_COUNT, 48f * density)
        return WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = normalWidth,
            viewHeight = normalHeight,
            density = density,
            page = page,
        )
    }

    private fun layoutAtHeight(
        state: WordMenuUiState,
        menu: UnknownWordState,
        height: Float,
        page: Int = state.page,
    ): WordMenuLayout {
        val anchor = KeyRect(0f, 0f, normalWidth / SuggestionStrip.SLOT_COUNT, 48f * density)
        return WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = menu.menu.size,
            viewWidth = normalWidth,
            viewHeight = height,
            density = density,
            page = page,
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
        assertEquals(0, opened.page)
        assertNull(opened.pressedRow)
        assertNull(opened.pressedNav)
        // Any strip change closes and resets page/pressed state.
        val pressed = opened.copy(page = 2, pressedRow = 3, pressedNav = WordMenuNav.NEXT)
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
        val state = WordMenuInteraction.open(menu, true).copy(page = 1)
        val taller = layoutAtHeight(state, menu, 600f)
        val shorter = layoutAtHeight(state, menu, 550f)
        // Height-only change keeps page, page count and widths while moving the row window.
        assertEquals(1, taller.page)
        assertEquals(1, shorter.page)
        assertEquals(2, taller.pageCount)
        assertEquals(2, shorter.pageCount)
        assertEquals(taller.title.width, shorter.title.width, 0f)
        assertEquals(taller.rows.first().width, shorter.rows.first().width, 0f)
        assertEquals(4..5, taller.visibleRange)
        assertEquals(3..5, shorter.visibleRange)
        assertEquals(2, taller.rows.size)
        assertEquals(3, shorter.rows.size)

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
        assertEquals(3, addIndex)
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
    fun draggingOffThePressedRowCancelsSelectionAndKeepsMenuOpen() {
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
        val moved = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.MOVE,
            layout,
            menu.menu,
            -50f,
            -50f,
        )
        assertNull(moved.state.pressedRow)
        assertTrue(moved.state.open)
        assertEquals(WordMenuTouchAction.None, moved.action)
        val up = WordMenuInteraction.dispatch(
            moved.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(WordMenuTouchAction.None, up.action)
        assertTrue(up.state.open)
        assertEquals(WordMenuUiState.CLOSED, WordMenuInteraction.close())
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
    fun paginationReachesAllFortyItemsWithClampedPrevAndNext() {
        val menu = wordMenu(40)
        assertEquals(40, menu.menu.size)
        var state = WordMenuInteraction.open(menu, true)
        val expectedPages = layoutFor(state, menu).pageCount
        val visited = BooleanArray(menu.menu.size)
        val seenPages = ArrayList<Int>()
        var guard = 0
        while (guard < 20) {
            val layout = layoutFor(state, menu)
            assertTrue(layout.pageCount > 1)
            assertTrue(layout.prevPage != null && layout.nextPage != null)
            for (index in layout.visibleRange) visited[index] = true
            if (seenPages.isEmpty() || seenPages.last() != layout.page) seenPages.add(layout.page)
            val next = layout.nextPage!!
            val outcome = click(state, layout, menu, next.centerX, next.centerY)
            assertEquals(WordMenuTouchAction.None, outcome.action)
            assertTrue(outcome.state.open)
            val before = layout.page
            state = outcome.state
            val after = layoutFor(state, menu).page
            if (before == after) break
            guard++
        }
        assertEquals((0 until expectedPages).toList(), seenPages)
        assertTrue(visited.all { it })
        val lastLayout = layoutFor(state, menu)
        assertEquals(lastLayout.pageCount - 1, lastLayout.page)

        // Next on the last page stays clamped; open stays true.
        val lastNext = lastLayout.nextPage!!
        val nextOnLast = click(state, lastLayout, menu, lastNext.centerX, lastNext.centerY)
        assertTrue(nextOnLast.state.open)
        assertEquals(lastLayout.page, nextOnLast.state.page)
        assertEquals(lastLayout.page, layoutFor(nextOnLast.state, menu).page)

        // Prev walks back one page per tap and clamps at page 0.
        var back = nextOnLast.state
        var pagesBack = 0
        while (pagesBack < 20) {
            val layout = layoutFor(back, menu)
            val before = layout.page
            val prev = layout.prevPage!!
            val outcome = click(back, layout, menu, prev.centerX, prev.centerY)
            assertEquals(WordMenuTouchAction.None, outcome.action)
            assertTrue(outcome.state.open)
            back = outcome.state
            val after = layoutFor(back, menu).page
            assertEquals((before - 1).coerceAtLeast(0), after)
            if (after == before) break
            pagesBack++
        }
        assertEquals(0, layoutFor(back, menu).page)
        assertEquals(0, back.page)
    }

    @Test
    fun narrowViewWithPageCountOverOneAndNullButtonsDoesNotBreak() {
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
            page = 0,
        )
        assertTrue(layout.pageCount > 1)
        assertNull(layout.prevPage)
        assertNull(layout.nextPage)
        assertTrue(layout.rows.isNotEmpty())
        val row = layout.rows.first()
        val selected = click(opened, layout, menu, row.centerX, row.centerY)
        assertEquals(WordMenuTouchAction.SelectItem(layout.visibleRange.first), selected.action)
        assertEquals(WordMenuUiState.CLOSED, selected.state)

        // No footer paging: a tap below the last row closes and consumes, never crashes.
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
    }

    @Test
    fun pageStateOutOfRangeStillNavigatesFromTheClampedLayoutPage() {
        val menu = wordMenu(40)
        val stale = WordMenuInteraction.open(menu, true).copy(page = 99)
        val layout = layoutFor(stale, menu)
        assertEquals(layout.pageCount - 1, layout.page)
        val prev = layout.prevPage!!
        val outcome = click(stale, layout, menu, prev.centerX, prev.centerY)
        assertTrue(outcome.state.open)
        assertEquals(layout.page - 1, outcome.state.page)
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
    fun staleLayoutRowIndicesOutsideReducedMenuAreIgnoredOrClose() {
        val menu = wordMenu(6)
        val opened = WordMenuInteraction.open(menu, true)
        val layout = layoutFor(opened, menu)
        assertEquals(6, layout.rows.size)
        assertEquals(1, layout.pageCount)
        assertEquals(0..5, layout.visibleRange)
        assertNull(layout.prevPage)
        assertNull(layout.nextPage)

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

        val armed = opened.copy(pressedRow = 5)
        val move = WordMenuInteraction.dispatch(
            armed,
            WordMenuTouchPhase.MOVE,
            layout,
            reduced.menu,
            lastRow.centerX - 50f,
            lastRow.centerY - 50f,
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
        assertEquals(armed.copy(pressedRow = null), up.state)
        assertEquals(WordMenuTouchAction.None, up.action)
        assertTrue(up.consumed)

        val reducedLayout = layoutFor(opened, reduced)
        val first = reducedLayout.rows.first()
        val picked = click(opened, reducedLayout, reduced, first.centerX, first.centerY)
        assertEquals(WordMenuUiState.CLOSED, picked.state)
        assertEquals(WordMenuTouchAction.SelectItem(0), picked.action)
        assertTrue(picked.consumed)
    }
}
