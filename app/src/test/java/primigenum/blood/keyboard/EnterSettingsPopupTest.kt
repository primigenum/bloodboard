package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EnterSettingsPopupTest {

    private val density = 2.625f
    private val metrics = BloodKeyboardMetrics.toMetrics(density)
    private val viewWidth = 1280f
    private val viewHeight = 800f
    private val layouts = listOf(
        LayoutRegistry.QWERTY_ES,
        LayoutRegistry.QWERTY_EN,
        LayoutRegistry.JCYUKEN,
    )
    private val pages = listOf(
        Layer.LETTERS to 1,
        Layer.SYMBOLS to 1,
        Layer.SYMBOLS to 2,
    )

    private fun enterKey(layoutId: String, layer: Layer, page: Int): PositionedKey =
        KeyboardLayout.keyboardLayout(
            layer = layer,
            width = viewWidth,
            height = viewHeight,
            bottomInset = 0f,
            metrics = metrics,
            symbolsPage = page,
            layoutId = layoutId,
            showLanguageKey = true,
        ).first { it.key.action == KeyAction.ENTER }

    @Test
    fun settingsPopupFitsAboveEnterInEveryLayoutAndSymbolsPage() {
        for (layoutId in layouts) {
            for ((layer, page) in pages) {
                val enter = enterKey(layoutId, layer, page)
                val labels = KeyboardController().longPressLabels(enter.key)
                assertEquals(listOf(KeyboardLayout.LABEL_SETTINGS), labels)
                val cellWidth = PopupGeometry.cellWidth(labels, density)
                assertEquals(PopupGeometry.WORD_CELL_DP * density, cellWidth, 0.001f)
                val popup = PopupGeometry.layout(
                    anchor = enter.rect,
                    count = labels.size,
                    viewWidth = viewWidth,
                    viewHeight = viewHeight,
                    density = density,
                    cellWidth = cellWidth,
                )
                assertEquals(1, popup.cells.size)
                val r = popup.rect
                assertTrue("$layoutId $layer/$page left=${r.left}", r.left >= 0f)
                assertTrue("$layoutId $layer/$page right=${r.right}", r.right <= viewWidth + 0.001f)
                assertTrue("$layoutId $layer/$page top=${r.top}", r.top >= 0f)
                assertTrue("$layoutId $layer/$page bottom=${r.bottom}", r.bottom <= viewHeight + 0.001f)
                assertTrue("$layoutId $layer/$page popup must sit above enter", r.bottom <= enter.rect.top)
                val cell = popup.cells[0]
                assertEquals(cellWidth, cell.width, 0.001f)
                assertEquals(PopupGeometry.CELL_DP * density, cell.height, 0.001f)
                assertTrue(cell.left >= r.left && cell.right <= r.right)
                assertTrue(cell.top >= r.top && cell.bottom <= r.bottom)
            }
        }
    }

    @Test
    fun settingsCellReleaseOpensAndFarReleaseCancels() {
        val enter = enterKey(LayoutRegistry.QWERTY_ES, Layer.LETTERS, 1)
        val labels = listOf(KeyboardLayout.LABEL_SETTINGS)
        val popup = PopupGeometry.layout(
            enter.rect,
            1,
            viewWidth,
            viewHeight,
            density,
            PopupGeometry.cellWidth(labels, density),
        )
        val cell = popup.cells[0]
        // Holding on the key highlights the only cell; sliding onto it keeps the highlight.
        assertEquals(0, PopupGeometry.highlightAt(popup, enter.rect, enter.rect.centerX, enter.rect.centerY))
        assertEquals(0, PopupGeometry.highlightAt(popup, enter.rect, cell.centerX, cell.centerY))
        assertEquals(0, PopupGeometry.releaseIndex(0, 1))
        // Sliding away clears the highlight and releasing there cancels without writing Enter.
        val outside = PopupGeometry.highlightAt(popup, enter.rect, viewWidth - 1f, 1f)
        assertNull(outside)
        assertNull(PopupGeometry.releaseIndex(outside, 1))
        val below = PopupGeometry.highlightAt(
            popup,
            enter.rect,
            enter.rect.centerX,
            enter.rect.bottom + 40f * density,
        )
        assertNull(below)
        assertNull(PopupGeometry.releaseIndex(below, 1))
    }

    @Test
    fun shortEnterTapStillReturnsEnterAction() {
        val enter = enterKey(LayoutRegistry.QWERTY_ES, Layer.LETTERS, 1)
        val controller = KeyboardController()
        assertEquals(InputAction.Enter, controller.tap(enter.key))
        assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(enter.key))
        // The model still offers no text alternative to commit for Enter popups.
        assertNull(controller.commitAlternative(enter.key, 0))
    }

    @Test
    fun settingsLabelOnlyBelongsToEnterAndSpaceKeepsPicker() {
        val controller = KeyboardController()
        for (layoutId in layouts) {
            val space = KeyboardLayout.keyboardLayout(
                layer = Layer.LETTERS,
                width = viewWidth,
                height = viewHeight,
                bottomInset = 0f,
                metrics = metrics,
                symbolsPage = 1,
                layoutId = layoutId,
                showLanguageKey = true,
            ).first { it.key.id == KeyboardController.KEY_SPACE }
            assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(space.key))
            assertTrue(controller.longPressLabels(space.key).isEmpty())
            for (layer in listOf(Layer.LETTERS, Layer.SYMBOLS)) {
                val enter = enterKey(layoutId, layer, 1)
                assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(enter.key))
                assertTrue(controller.alternativesFor(enter.key).isEmpty())
                assertEquals(listOf("Ajustes"), controller.longPressLabels(enter.key))
            }
        }
    }

    @Test
    fun wordLabelsGetWideCellsAndAccentsKeepCompactCells() {
        assertEquals(PopupGeometry.CELL_DP * density, PopupGeometry.cellWidth(listOf("á"), density), 0.001f)
        assertEquals(PopupGeometry.CELL_DP * density, PopupGeometry.cellWidth(listOf("ú", "ü"), density), 0.001f)
        assertEquals(PopupGeometry.WORD_CELL_DP * density, PopupGeometry.cellWidth(listOf("Ajustes"), density), 0.001f)
        // The 5-argument layout keeps 32dp cells so existing accent popups do not change.
        val anchor = KeyRect(0f, 500f, 100f, 600f)
        val compact = PopupGeometry.layout(anchor, 1, viewWidth, viewHeight, density)
        assertEquals(PopupGeometry.CELL_DP * density, compact.cells[0].width, 0.001f)
        val wide = PopupGeometry.layout(
            anchor,
            1,
            viewWidth,
            viewHeight,
            density,
            PopupGeometry.cellWidth(listOf("Ajustes"), density),
        )
        assertEquals(PopupGeometry.WORD_CELL_DP * density, wide.cells[0].width, 0.001f)
        assertEquals(compact.cells[0].height, wide.cells[0].height, 0.001f)
        assertEquals(compact.rect.centerY, wide.rect.centerY, 0.001f)
    }
}
