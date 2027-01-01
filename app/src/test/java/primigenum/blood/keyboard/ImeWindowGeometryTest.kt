package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeWindowGeometryTest {

    private fun rectsOverlap(a: KeyRect, b: KeyRect): Boolean =
        a.left < b.right && b.left < a.right && a.top < b.bottom && b.top < a.bottom

    /** Visible part of a row: rows keep their full height and paint clipped to the viewport. */
    private fun clippedRow(row: KeyRect, layout: WordMenuLayout): KeyRect? {
        val viewport = layout.viewport
        val left = maxOf(row.left, viewport.left)
        val top = maxOf(row.top, viewport.top)
        val right = minOf(row.right, viewport.right)
        val bottom = minOf(row.bottom, viewport.bottom)
        return if (right > left && bottom > top) KeyRect(left, top, right, bottom) else null
    }

    private fun rowMidY(row: KeyRect, layout: WordMenuLayout): Float =
        (maxOf(row.top, layout.viewport.top) + minOf(row.bottom, layout.viewport.bottom)) / 2f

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

    @Test
    fun menuPanelStaysAboveKeyboardAndOutsideStripAndKeys() {
        val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
        val widthsDp = listOf(320f, 360f, 412f, 768f)
        for (density in densities) {
            val metrics = BloodKeyboardMetrics.toMetrics(density)
            val keyboardBase = KeyboardLayout.desiredHeight(
                metrics,
                LayoutRegistry.FALLBACK_ID,
                true,
            )
            for (bottomInsetDp in listOf(0, 24)) {
                val bottomInset = (bottomInsetDp * density).toInt()
                val keyboardHeight = keyboardBase + bottomInset
                val headroom = ImeWindowGeometry.headroomPx(density)
                assertTrue(headroom > 0)
                val windowHeight = headroom + keyboardHeight
                assertEquals(headroom, ImeWindowGeometry.keyboardTop(windowHeight, keyboardHeight))
                for (widthDp in widthsDp) {
                    val width = widthDp * density
                    val fullKeyboard = ImeWindowGeometry.keyboardRect(
                        width.toInt(),
                        windowHeight,
                        keyboardHeight,
                    )
                    assertEquals(headroom.toFloat(), fullKeyboard.top, 0.001f)
                    assertEquals(windowHeight.toFloat(), fullKeyboard.bottom, 0.001f)
                    assertEquals(keyboardHeight.toFloat(), fullKeyboard.height, 0.001f)
                    val headroomRect = ImeWindowGeometry.headroomRect(
                        width.toInt(),
                        windowHeight,
                        keyboardHeight,
                    )
                    assertEquals(0f, headroomRect.top, 0.001f)
                    assertEquals(headroom.toFloat(), headroomRect.bottom, 0.001f)
                    assertEquals(headroomRect.bottom, fullKeyboard.top, 0.001f)
                    val strip = KeyRect(
                        0f,
                        headroom.toFloat(),
                        width,
                        headroom + metrics.stripHeight,
                    )
                    val keys = KeyRect(
                        0f,
                        headroom + metrics.stripHeight,
                        width,
                        windowHeight.toFloat() - bottomInset,
                    )
                    for (itemCount in listOf(1, 3, 4, 8, 40)) {
                        for (scroll in listOf(0f, 37f, 5000f)) {
                            val layout = ImeWindowGeometry.menuLayout(
                                itemCount = itemCount,
                                viewWidth = width,
                                headroomHeight = headroom.toFloat(),
                                density = density,
                                scrollOffset = scroll,
                            )
                            assertTrue(layout.panel.width > 0f)
                            assertTrue(layout.panel.height > 0f)
                            assertTrue(layout.panel.top >= 0f)
                            assertTrue(layout.panel.bottom <= headroom.toFloat() + 0.001f)
                            assertTrue(layout.panel.left >= 0f)
                            assertTrue(layout.panel.right <= width + 0.001f)
                            assertTrue(layout.viewport.top >= layout.panel.top - 0.001f)
                            assertTrue(layout.viewport.bottom <= layout.panel.bottom + 0.001f)
                            assertTrue(layout.title.height > 0f)
                            assertTrue(layout.rows.isNotEmpty())
                            assertEquals(
                                WordMenuGeometry.clampScroll(scroll, layout.maxScroll),
                                layout.scrollOffset,
                                0.001f,
                            )
                            assertFalse(rectsOverlap(layout.panel, strip))
                            assertFalse(rectsOverlap(layout.panel, keys))
                            assertFalse(rectsOverlap(layout.panel, fullKeyboard))
                            assertFalse(rectsOverlap(layout.viewport, strip))
                            assertFalse(rectsOverlap(layout.viewport, keys))
                            for (row in layout.rows) {
                                val visible = clippedRow(row, layout)
                                assertNotNull(visible)
                                assertFalse(rectsOverlap(visible!!, strip))
                                assertFalse(rectsOverlap(visible, keys))
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun typicalHeadroomFitsThreeRowsAndScrollsEveryItem() {
        val density = 2.625f
        val width = 412f * density
        val headroom = ImeWindowGeometry.headroomPx(density)
        val layout = ImeWindowGeometry.menuLayout(40, width, headroom.toFloat(), density)
        assertTrue(layout.maxVisibleRows >= 1)
        assertEquals(3, layout.maxVisibleRows)
        assertTrue(layout.maxScroll > 0f)
        assertEquals(0f, layout.scrollOffset, 0.001f)
        assertEquals(3, layout.rows.size)
        assertEquals(0..2, layout.visibleRange)
        val seen = BooleanArray(40)
        var offset = 0f
        val offsets = ArrayList<Float>()
        while (offset < layout.maxScroll) {
            offsets.add(offset)
            offset += layout.rowPitch
        }
        offsets.add(layout.maxScroll)
        for (scroll in offsets) {
            val current = ImeWindowGeometry.menuLayout(
                40,
                width,
                headroom.toFloat(),
                density,
                scroll,
            )
            assertEquals(scroll, current.scrollOffset, 0.001f)
            assertEquals(layout.maxScroll, current.maxScroll, 0.001f)
            assertTrue(current.rows.isNotEmpty())
            assertEquals(current.rows.size, current.visibleRange.count())
            current.rows.forEachIndexed { i, row ->
                val index = current.visibleRange.first + i
                assertEquals(
                    index,
                    WordMenuGeometry.itemIndexAt(current, row.centerX, rowMidY(row, current)),
                )
                seen[index] = true
            }
            assertTrue(current.panel.bottom <= headroom.toFloat() + 0.001f)
        }
        assertTrue(seen.all { it })
        // Offsets clamp to 0..maxScroll and never skip the last rows.
        val top = ImeWindowGeometry.menuLayout(40, width, headroom.toFloat(), density, -100f)
        assertEquals(0f, top.scrollOffset, 0.001f)
        assertEquals(0..2, top.visibleRange)
        val last = ImeWindowGeometry.menuLayout(40, width, headroom.toFloat(), density, 100000f)
        assertEquals(layout.maxScroll, last.scrollOffset, 0.001f)
        assertEquals(37..39, last.visibleRange)
        last.rows.forEachIndexed { i, row ->
            val index = last.visibleRange.first + i
            assertEquals(
                index,
                WordMenuGeometry.itemIndexAt(last, row.centerX, rowMidY(row, last)),
            )
        }
    }

    @Test
    fun shortHeadroomClampsPanelInsideAndNeverInvadesKeyboard() {
        val density = 2.625f
        val width = 412f * density
        val keyboardHeight = KeyboardLayout.desiredHeight(
            BloodKeyboardMetrics.toMetrics(density),
            LayoutRegistry.FALLBACK_ID,
            true,
        )
        for (headroomDp in listOf(0f, 4f, 16f, 32f, 60f, 100f, 160f, 248f)) {
            val headroom = headroomDp * density
            val windowHeight = headroom.toInt() + keyboardHeight
            val keyboardTop = ImeWindowGeometry.keyboardTop(windowHeight, keyboardHeight)
            assertEquals(headroom.toInt(), keyboardTop)
            for (scroll in listOf(-100f, 0f, 37f, 100000f)) {
                val layout = ImeWindowGeometry.menuLayout(40, width, headroom, density, scroll)
                assertTrue(layout.panel.width >= 0f && layout.panel.height >= 0f)
                assertTrue(layout.panel.left >= 0f)
                assertTrue(layout.panel.right <= width + 0.001f)
                assertTrue(layout.panel.top >= 0f)
                assertTrue(layout.panel.bottom <= headroom + 0.001f)
                assertTrue(layout.panel.bottom <= keyboardTop.toFloat() + 0.001f)
                assertTrue(layout.title.width >= 0f && layout.title.height >= 0f)
                assertTrue(layout.viewport.top >= layout.panel.top - 0.001f)
                assertTrue(layout.viewport.bottom <= layout.panel.bottom + 0.001f)
                assertTrue(layout.rows.all { it.width >= 0f && it.height >= 0f })
                assertTrue(
                    layout.rows.all {
                        it.bottom > layout.viewport.top + 0.001f &&
                            it.top < layout.viewport.bottom - 0.001f
                    },
                )
                assertEquals(
                    WordMenuGeometry.clampScroll(scroll, layout.maxScroll),
                    layout.scrollOffset,
                    0.001f,
                )
                val stripAndKeys = KeyRect(
                    0f,
                    keyboardTop.toFloat(),
                    width,
                    windowHeight.toFloat(),
                )
                assertFalse(rectsOverlap(layout.panel, stripAndKeys))
                assertFalse(rectsOverlap(layout.viewport, stripAndKeys))
                for (row in layout.rows) {
                    val visible = clippedRow(row, layout)
                    assertNotNull(visible)
                    assertFalse(rectsOverlap(visible!!, stripAndKeys))
                }
            }
        }
    }

    @Test
    fun closedRegionCoversOnlyKeyboardAndOpenRegionCoversHeadroomPanelAndKeyboard() {
        val density = 2f
        val width = 1080
        val headroom = ImeWindowGeometry.headroomPx(density)
        val keyboardHeight = 700
        val windowHeight = headroom + keyboardHeight
        assertEquals(496, headroom)

        val closed = ImeWindowGeometry.insets(false, width, windowHeight, keyboardHeight)
        assertEquals(headroom, closed.contentTop)
        assertEquals(headroom, closed.visibleTop)
        assertFalse(closed.menuOpen)
        assertEquals(0f, closed.touchable.left, 0.001f)
        assertEquals(headroom.toFloat(), closed.touchable.top, 0.001f)
        assertEquals(width.toFloat(), closed.touchable.right, 0.001f)
        assertEquals(windowHeight.toFloat(), closed.touchable.bottom, 0.001f)
        // The head-room is outside the closed touchable region: touches reach the app.
        assertFalse(closed.touchable.contains(540f, headroom / 2f))
        assertFalse(closed.touchable.contains(10f, headroom - 1f))
        // The keyboard itself stays touchable.
        assertTrue(closed.touchable.contains(540f, headroom + 1f))
        assertTrue(closed.touchable.contains(0f, windowHeight - 1f))

        val open = ImeWindowGeometry.insets(true, width, windowHeight, keyboardHeight)
        assertEquals(headroom, open.contentTop)
        assertEquals(headroom, open.visibleTop)
        assertTrue(open.menuOpen)
        assertEquals(0f, open.touchable.left, 0.001f)
        assertEquals(0f, open.touchable.top, 0.001f)
        assertEquals(width.toFloat(), open.touchable.right, 0.001f)
        assertEquals(windowHeight.toFloat(), open.touchable.bottom, 0.001f)
        val panel = ImeWindowGeometry.menuLayout(
            8,
            width.toFloat(),
            headroom.toFloat(),
            density,
        ).panel
        assertTrue(open.touchable.contains(panel.left, panel.top))
        assertTrue(open.touchable.contains(panel.right - 0.01f, panel.bottom - 0.01f))
        assertTrue(open.touchable.contains(540f, headroom / 2f))
        assertTrue(open.touchable.contains(540f, headroom + 1f))

        // A window clamped below the keyboard height has no head-room and zero insets.
        val clamped = ImeWindowGeometry.insets(false, width, 500, keyboardHeight)
        assertEquals(0, clamped.contentTop)
        assertEquals(0, clamped.visibleTop)
        assertEquals(0f, clamped.touchable.top, 0.001f)
        assertEquals(500f, clamped.touchable.bottom, 0.001f)
    }

    @Test
    fun outsideTapInHeadroomOrKeyboardZoneClosesMenuWithoutAction() {
        val density = 2.625f
        val width = 412f * density
        val headroom = ImeWindowGeometry.headroomPx(density).toFloat()
        val menu = wordMenu(8)
        val layout = ImeWindowGeometry.menuLayout(menu.menu.size, width, headroom, density)
        assertTrue(layout.rows.size >= 1)
        assertTrue(layout.panel.bottom <= headroom)
        val open = WordMenuUiState(open = true)

        // Tap over the keyboard zone (below the panel): closes, no item action.
        val overKeyboard = WordMenuInteraction.dispatch(
            open,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            layout.panel.centerX,
            headroom + 20f,
        )
        assertTrue(overKeyboard.consumed)
        assertEquals(WordMenuUiState.CLOSED, overKeyboard.state)
        assertEquals(WordMenuTouchAction.None, overKeyboard.action)

        // Tap in the head-room but outside the panel: closes, no item action.
        val abovePanel = WordMenuInteraction.dispatch(
            open,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            layout.panel.centerX,
            layout.panel.top / 2f,
        )
        assertTrue(abovePanel.consumed)
        assertEquals(WordMenuUiState.CLOSED, abovePanel.state)
        assertEquals(WordMenuTouchAction.None, abovePanel.action)

        // Tap in the head-room to the right of the panel: closes.
        val besidePanel = WordMenuInteraction.dispatch(
            open,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            width - 0.5f,
            layout.panel.centerY,
        )
        assertTrue(besidePanel.consumed)
        assertEquals(WordMenuUiState.CLOSED, besidePanel.state)
        assertEquals(WordMenuTouchAction.None, besidePanel.action)

        // A tap on a visible row still selects its absolute item index.
        val row = layout.rows.first()
        val down = WordMenuInteraction.dispatch(
            open,
            WordMenuTouchPhase.DOWN,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(0, down.state.pressedRow)
        val up = WordMenuInteraction.dispatch(
            down.state,
            WordMenuTouchPhase.UP,
            layout,
            menu.menu,
            row.centerX,
            row.centerY,
        )
        assertEquals(WordMenuTouchAction.SelectItem(0), up.action)
        assertEquals(WordMenuUiState.CLOSED, up.state)
    }

    @Test
    fun compactHeadroomOffersReachableRowsThroughVerticalScroll() {
        val densities = listOf(2f, 2.625f)
        val headroomsDp = listOf(60f, 100f, 120f, 140f, 152f, 200f, 248f)
        val itemCounts = listOf(1, 3, 8, 20, 40)
        for (density in densities) {
            val width = 412f * density
            val metrics = BloodKeyboardMetrics.toMetrics(density)
            val keyboardHeight = KeyboardLayout.desiredHeight(
                metrics,
                LayoutRegistry.FALLBACK_ID,
                true,
            )
            for (headroomDp in headroomsDp) {
                // Real IME geometry is integral: the head-room is the view height minus
                // the keyboard height, both in pixels.
                val headroom = (headroomDp * density).toInt().toFloat()
                val windowHeight = headroom.toInt() + keyboardHeight
                val keyboardTop = ImeWindowGeometry.keyboardTop(windowHeight, keyboardHeight)
                assertEquals(headroom, keyboardTop.toFloat())
                val strip = KeyRect(0f, keyboardTop.toFloat(), width, keyboardTop + metrics.stripHeight)
                val keys = KeyRect(
                    0f,
                    keyboardTop + metrics.stripHeight,
                    width,
                    windowHeight.toFloat(),
                )
                for (itemCount in itemCounts) {
                    val tag = "headroom=$headroomDp items=$itemCount density=$density"
                    val menu = wordMenu(itemCount)
                    val first = ImeWindowGeometry.menuLayout(itemCount, width, headroom, density)
                    assertTrue(tag, WordMenuGeometry.isUsable(first))
                    assertTrue(tag, ImeWindowGeometry.canHostMenu(itemCount, width, headroom, density))
                    assertEquals(tag, 0f, first.scrollOffset, 0.001f)
                    assertEquals(tag, itemCount, first.itemCount)
                    assertTrue(tag, first.rows.isNotEmpty())
                    assertTrue(tag, first.rowPitch > 0f)
                    if (itemCount == 1) {
                        assertEquals(tag, 1, first.rows.size)
                        assertEquals(tag, 0..0, first.visibleRange)
                    }
                    if (headroomDp == 248f) {
                        // Title plus three rows fit in 248dp; more items need scrolling.
                        if (itemCount <= 3) {
                            assertEquals(tag, 0f, first.maxScroll, 0.001f)
                        } else {
                            assertTrue(tag, first.maxScroll > 0f)
                        }
                    }
                    val offsets = ArrayList<Float>()
                    var offset = 0f
                    while (offset < first.maxScroll) {
                        offsets.add(offset)
                        offset += first.rowPitch
                    }
                    offsets.add(first.maxScroll)
                    val seen = BooleanArray(itemCount)
                    for (scroll in offsets) {
                        val layout = ImeWindowGeometry.menuLayout(
                            itemCount,
                            width,
                            headroom,
                            density,
                            scroll,
                        )
                        assertEquals(tag, scroll, layout.scrollOffset, 0.001f)
                        assertEquals(tag, first.maxScroll, layout.maxScroll, 0.001f)
                        assertTrue(tag, layout.rows.isNotEmpty())
                        assertTrue(tag, layout.rows.size <= layout.maxVisibleRows + 1)
                        assertEquals(tag, layout.rows.size, layout.visibleRange.count())
                        assertTrue(tag, layout.visibleRange.first >= 0)
                        assertTrue(tag, layout.visibleRange.last < itemCount)
                        assertTrue(tag, layout.panel.top >= 0f)
                        assertTrue(tag, layout.panel.bottom <= headroom + 0.001f)
                        assertTrue(tag, layout.panel.left >= 0f)
                        assertTrue(tag, layout.panel.right <= width + 0.001f)
                        assertTrue(tag, layout.panel.width > 0f && layout.panel.height > 0f)
                        assertTrue(tag, layout.viewport.top >= layout.panel.top - 0.001f)
                        assertTrue(tag, layout.viewport.bottom <= layout.panel.bottom + 0.001f)
                        assertFalse(tag, rectsOverlap(layout.panel, strip))
                        assertFalse(tag, rectsOverlap(layout.panel, keys))
                        assertFalse(tag, rectsOverlap(layout.viewport, strip))
                        assertFalse(tag, rectsOverlap(layout.viewport, keys))
                        layout.rows.forEachIndexed { i, row ->
                            val index = layout.visibleRange.first + i
                            val visible = clippedRow(row, layout)
                            assertNotNull(tag, visible)
                            val midY = rowMidY(row, layout)
                            assertEquals(
                                tag,
                                index,
                                WordMenuGeometry.itemIndexAt(layout, row.centerX, midY),
                            )
                            assertTrue(tag, visible!!.width > 0f && visible.height > 0f)
                            assertFalse(tag, rectsOverlap(visible, strip))
                            assertFalse(tag, rectsOverlap(visible, keys))
                            seen[index] = true
                        }
                    }
                    assertTrue(tag, seen.all { it })

                    if (first.maxScroll > 0f) {
                        assertEquals(tag, itemCount, menu.menu.size)
                        val lastItem = menu.menu.last()
                        val lastAction = if (lastItem.kind == WordMenuItemKind.DISMISS) {
                            WordMenuTouchAction.Dismiss
                        } else {
                            WordMenuTouchAction.SelectItem(itemCount - 1)
                        }
                        // A drag scrolls to the clamped end without acting; a tap there
                        // selects the last item under the finger.
                        var state = WordMenuUiState(open = true)
                        val row = first.rows.first()
                        val down = WordMenuInteraction.dispatch(
                            state,
                            WordMenuTouchPhase.DOWN,
                            first,
                            menu.menu,
                            row.centerX,
                            row.centerY,
                        )
                        assertTrue(tag, down.consumed)
                        assertTrue(tag, down.state.dragArmed)
                        state = down.state
                        val dragY = row.centerY - first.maxScroll
                        val moved = WordMenuInteraction.dispatch(
                            state,
                            WordMenuTouchPhase.MOVE,
                            first,
                            menu.menu,
                            row.centerX,
                            dragY,
                        )
                        assertTrue(tag, moved.consumed)
                        assertEquals(tag, WordMenuTouchAction.None, moved.action)
                        assertTrue(tag, moved.state.open)
                        assertTrue(tag, moved.state.dragging)
                        assertNull(tag, moved.state.pressedRow)
                        assertEquals(tag, first.maxScroll, moved.state.scrollOffset, 0.001f)
                        state = moved.state
                        val up = WordMenuInteraction.dispatch(
                            state,
                            WordMenuTouchPhase.UP,
                            first,
                            menu.menu,
                            row.centerX,
                            dragY,
                        )
                        assertTrue(tag, up.consumed)
                        assertEquals(tag, WordMenuTouchAction.None, up.action)
                        assertTrue(tag, up.state.open)
                        assertFalse(tag, up.state.dragging)
                        assertFalse(tag, up.state.dragArmed)
                        assertEquals(tag, first.maxScroll, up.state.scrollOffset, 0.001f)
                        state = up.state
                        val scrolled = ImeWindowGeometry.menuLayout(
                            itemCount,
                            width,
                            headroom,
                            density,
                            state.scrollOffset,
                        )
                        val last = scrolled.rows.last()
                        val lastY = rowMidY(last, scrolled)
                        val lastIndex = scrolled.visibleRange.first + scrolled.rows.lastIndex
                        assertEquals(tag, itemCount - 1, lastIndex)
                        assertEquals(
                            tag,
                            lastIndex,
                            WordMenuGeometry.itemIndexAt(scrolled, last.centerX, lastY),
                        )
                        val tapDown = WordMenuInteraction.dispatch(
                            state,
                            WordMenuTouchPhase.DOWN,
                            scrolled,
                            menu.menu,
                            last.centerX,
                            lastY,
                        )
                        assertTrue(tag, tapDown.consumed)
                        val tapUp = WordMenuInteraction.dispatch(
                            tapDown.state,
                            WordMenuTouchPhase.UP,
                            scrolled,
                            menu.menu,
                            last.centerX,
                            lastY,
                        )
                        assertTrue(tag, tapUp.consumed)
                        assertEquals(tag, lastAction, tapUp.action)
                        assertEquals(tag, WordMenuUiState.CLOSED, tapUp.state)
                    }
                }
            }
        }
    }

    @Test
    fun minimalHeadroomReportsNoUsableMenu() {
        val density = 2.625f
        val width = 412f * density
        for (headroomDp in listOf(0f, 4f, 16f, 20f)) {
            val headroom = (headroomDp * density).toInt().toFloat()
            val layout = ImeWindowGeometry.menuLayout(8, width, headroom, density)
            assertFalse(WordMenuGeometry.isUsable(layout))
            assertFalse(ImeWindowGeometry.canHostMenu(8, width, headroom, density))
            assertTrue(layout.rows.isEmpty())
            assertEquals(0f, layout.maxScroll, 0.001f)
            assertTrue(layout.title.width >= 0f && layout.title.height >= 0f)
            assertTrue(layout.panel.left >= 0f && layout.panel.right <= width + 0.001f)
            assertTrue(layout.panel.top >= 0f)
            assertTrue(layout.panel.bottom <= headroom + 0.001f)
        }
        // One item fits from one minimum row up; extra items scroll in a single row.
        val rowMin = WordMenuGeometry.COMPACT_ROW_MIN_DP * density
        val singleMin = kotlin.math.ceil(rowMin)
        assertFalse(ImeWindowGeometry.canHostMenu(1, width, singleMin - 1f, density))
        assertTrue(
            ImeWindowGeometry.menuLayout(1, width, singleMin - 1f, density, 0f).rows.isEmpty(),
        )
        assertTrue(ImeWindowGeometry.canHostMenu(1, width, singleMin, density))
        val single = ImeWindowGeometry.menuLayout(1, width, singleMin, density, 0f)
        assertTrue(WordMenuGeometry.isUsable(single))
        assertEquals(1, single.rows.size)
        assertEquals(0..0, single.visibleRange)
        assertEquals(1, single.itemCount)
        assertEquals(0f, single.maxScroll, 0.001f)
        val many = ImeWindowGeometry.menuLayout(8, width, singleMin, density, 0f)
        assertTrue(WordMenuGeometry.isUsable(many))
        assertEquals(1, many.rows.size)
        assertTrue(many.maxScroll > 0f)
        val bottom = ImeWindowGeometry.menuLayout(8, width, singleMin, density, 1e9f)
        assertEquals(many.maxScroll, bottom.scrollOffset, 0.001f)
        assertEquals(7, bottom.visibleRange.last)
        bottom.rows.forEachIndexed { i, row ->
            val index = bottom.visibleRange.first + i
            assertEquals(
                index,
                WordMenuGeometry.itemIndexAt(bottom, row.centerX, rowMidY(row, bottom)),
            )
        }
    }

    @Test
    fun standardMenuShowsOverflowOnlyWhileRowsRemainBelow() {
        val density = 2.625f
        val width = 412f * density
        val headroom = 248f * density
        // Three rows fit at 248dp: no overflow hint when everything is visible.
        val fits = ImeWindowGeometry.menuLayout(3, width, headroom, density)
        assertTrue(WordMenuGeometry.isUsable(fits))
        assertEquals(0f, fits.maxScroll, 0.001f)
        assertFalse(WordMenuGeometry.hasOverflow(fits))
        assertEquals(0f, fits.overflow.width, 0f)
        assertEquals(0f, fits.overflow.height, 0f)

        val items = 8
        val top = ImeWindowGeometry.menuLayout(items, width, headroom, density)
        assertTrue(WordMenuGeometry.isUsable(top))
        assertTrue(top.maxScroll > 0f)
        assertTrue(WordMenuGeometry.hasOverflow(top))
        assertTrue(top.overflow.width > 0f && top.overflow.height > 0f)
        assertTrue(top.overflow.width <= WordMenuGeometry.OVERFLOW_WIDTH_DP * density + 0.001f)
        assertTrue(top.overflow.left >= top.panel.left - 0.001f)
        assertTrue(top.overflow.right <= top.panel.right + 0.001f)
        assertTrue(top.overflow.top >= top.panel.top - 0.001f)
        assertTrue(top.overflow.bottom <= top.panel.bottom + 0.001f)
        // The hint lives in the title row, outside the tappable row viewport.
        assertTrue(top.overflow.left >= top.title.left - 0.001f)
        assertTrue(top.overflow.right <= top.title.right + 0.001f)
        assertTrue(top.overflow.top >= top.title.top - 0.001f)
        assertTrue(top.overflow.bottom <= top.title.bottom + 0.001f)
        assertFalse(rectsOverlap(top.overflow, top.viewport))
        for (row in top.rows) {
            assertFalse(rectsOverlap(top.overflow, row))
            assertFalse(rectsOverlap(top.overflow, clippedRow(row, top)!!))
        }
        assertEquals(top.overflow.right, top.title.right, 0.001f)

        // Dragging keeps the hint while later rows are still hidden.
        val partial = ImeWindowGeometry.menuLayout(items, width, headroom, density, top.rowPitch)
        assertTrue(partial.visibleRange.last < items - 1)
        assertTrue(WordMenuGeometry.hasOverflow(partial))

        // At the end of the scroll the last row is visible and the hint disappears.
        val end = ImeWindowGeometry.menuLayout(items, width, headroom, density, top.maxScroll)
        assertEquals(items - 1, end.visibleRange.last)
        assertFalse(WordMenuGeometry.hasOverflow(end))
        assertEquals(0f, end.overflow.width, 0f)
        assertEquals(0f, end.overflow.height, 0f)
    }

    @Test
    fun compactMenuReservesBottomOverflowBandOutsideViewport() {
        val density = 2f
        val width = 412f * density
        val headroom = 100f * density
        val anchor = KeyRect(0f, headroom, width / SuggestionStrip.SLOT_COUNT, headroom)
        val items = 8
        val standard = WordMenuGeometry.layout(
            anchor = anchor,
            itemCount = items,
            viewWidth = width,
            viewHeight = headroom,
            density = density,
        )
        assertFalse(WordMenuGeometry.isUsable(standard))
        val first = WordMenuGeometry.layoutCompact(
            anchor = anchor,
            itemCount = items,
            viewWidth = width,
            viewHeight = headroom,
            density = density,
        )
        assertTrue(WordMenuGeometry.isUsable(first))
        assertTrue(WordMenuGeometry.hasOverflow(first))
        assertTrue(first.maxScroll > 0f)
        assertTrue(first.overflow.height <= WordMenuGeometry.COMPACT_OVERFLOW_HEIGHT_DP * density + 0.001f)
        assertTrue(first.overflow.height > 0f)
        // The band sits below the rows viewport, inside the panel, without covering rows.
        assertTrue(first.viewport.bottom <= first.overflow.top + 0.001f)
        assertFalse(rectsOverlap(first.viewport, first.overflow))
        assertTrue(first.overflow.top >= first.panel.top - 0.001f)
        assertTrue(first.overflow.bottom <= first.panel.bottom + 0.001f)
        assertEquals(first.panel.left, first.overflow.left, 0.001f)
        assertEquals(first.panel.right, first.overflow.right, 0.001f)
        for (row in first.rows) {
            assertFalse(rectsOverlap(row, first.overflow))
            assertFalse(rectsOverlap(clippedRow(row, first)!!, first.overflow))
            assertEquals(
                first.visibleRange.first + first.rows.indexOf(row),
                WordMenuGeometry.itemIndexAt(first, row.centerX, rowMidY(row, first)),
            )
        }
        // A single item never shows the band.
        val single = WordMenuGeometry.layoutCompact(
            anchor = anchor,
            itemCount = 1,
            viewWidth = width,
            viewHeight = headroom,
            density = density,
        )
        assertFalse(WordMenuGeometry.hasOverflow(single))
        // Scrolled to the end with the last row visible the band disappears.
        val end = WordMenuGeometry.layoutCompact(
            anchor = anchor,
            itemCount = items,
            viewWidth = width,
            viewHeight = headroom,
            density = density,
            scrollOffset = first.maxScroll,
        )
        assertEquals(items - 1, end.visibleRange.last)
        assertFalse(WordMenuGeometry.hasOverflow(end))
        // Too little head-room above the minimal row for the band: it is not reserved
        // and the single row takes the whole panel instead of leaving a clipped hint.
        val tooTight = WordMenuGeometry.layoutCompact(
            anchor = KeyRect(0f, 50f, width / SuggestionStrip.SLOT_COUNT, 50f),
            itemCount = items,
            viewWidth = width,
            viewHeight = 50f,
            density = density,
        )
        assertTrue(WordMenuGeometry.isUsable(tooTight))
        assertFalse(WordMenuGeometry.hasOverflow(tooTight))
        assertEquals(50f, tooTight.rows.single().height, 0.001f)
    }

    @Test
    fun openMenuWithShrunkHeadroomClosesOnAnyTouchInsteadOfCapturingIt() {
        val density = 2.625f
        val width = 412f * density
        val items = 20
        val menu = wordMenu(items)
        assertEquals(items, menu.menu.size)
        val expanded = ImeWindowGeometry.menuLayout(items, width, 248f * density, density)
        assertTrue(WordMenuGeometry.isUsable(expanded))
        assertTrue(expanded.maxScroll > 0f)
        val opened = WordMenuUiState(open = true, scrollOffset = expanded.maxScroll)
        // Rotation or a shorter window shrinks the head-room below one usable row.
        val shrunkenHeight = 20f * density
        val shrunken = ImeWindowGeometry.menuLayout(
            items,
            width,
            shrunkenHeight,
            density,
            opened.scrollOffset,
        )
        assertFalse(WordMenuGeometry.isUsable(shrunken))
        assertFalse(ImeWindowGeometry.canHostMenu(items, width, shrunkenHeight, density))
        assertTrue(shrunken.rows.isEmpty())
        assertTrue(shrunken.panel.bottom <= shrunkenHeight + 0.001f)
        for (phase in WordMenuTouchPhase.values()) {
            val outcome = WordMenuInteraction.dispatch(
                opened,
                phase,
                shrunken,
                menu.menu,
                expanded.rows.first().centerX,
                expanded.rows.first().centerY,
            )
            assertTrue(outcome.consumed)
            assertEquals(WordMenuUiState.CLOSED, outcome.state)
            assertEquals(WordMenuTouchAction.None, outcome.action)
        }
    }
}
