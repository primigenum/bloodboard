package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardModelTest {

    private fun key(layer: Layer, id: String, symbolsPage: Int = 1): KeySpec =
        KeyboardLayout.rows(layer, symbolsPage).flatten().first { it.id == id }

    private val pages: List<Pair<Layer, Int>> = listOf(
        Layer.LETTERS to 1,
        Layer.SYMBOLS to 1,
        Layer.SYMBOLS to 2,
    )

    private val testMetrics = KeyboardMetrics(
        rowHeight = 46f,
        stripHeight = 48f,
        paddingX = 6f,
        paddingTop = 8f,
        paddingBottom = 8f,
        gapX = 10f,
        gapY = 16f,
    )

    @Test
    fun lettersLayerMatchesSpanishQwertyRows() {
        val rows = KeyboardLayout.rows(Layer.LETTERS)
        assertEquals(4, rows.size)
        assertEquals("qwertyuiop", rows[0].joinToString("") { it.label })
        assertEquals("asdfghjklñ", rows[1].joinToString("") { it.label })
        assertEquals(9, rows[2].size)
        assertEquals(KeyAction.SHIFT, rows[2].first().action)
        assertEquals("zxcvbnm", rows[2].subList(1, 8).joinToString("") { it.label })
        assertEquals(KeyAction.DELETE, rows[2].last().action)
        assertEquals(listOf("?123", "ES", ",", " ", ".", "Enter"), rows[3].map { it.label })
        assertEquals(KeyAction.LAYER, rows[3][0].action)
        assertEquals(KeyAction.SWITCH_LANGUAGE, rows[3][1].action)
        assertEquals(KeyAction.TEXT, rows[3][2].action)
        assertEquals(KeyAction.TEXT, rows[3][3].action)
        assertEquals(KeyAction.TEXT, rows[3][4].action)
        assertEquals(KeyAction.ENTER, rows[3][5].action)

        // Proportions: 10 equal keys, shift 1.5, delete 1.6, bottom row weights sum to 11
        // (layer 1.5, language switch 0.9, comma/period 1, space 5.0, enter 1.6).
        assertTrue(rows[0].all { it.weight == 1f })
        assertTrue(rows[1].all { it.weight == 1f })
        assertEquals(listOf(1.5f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.6f), rows[2].map { it.weight })
        assertEquals(listOf(1.5f, 0.9f, 1f, 5.0f, 1f, 1.6f), rows[3].map { it.weight })

        val enye = key(Layer.LETTERS, "letter_ñ")
        assertEquals("ñ", enye.label)
        assertEquals("Ñ", enye.upperLabel)
        assertTrue(enye.alternatives.isEmpty())
    }

    @Test
    fun symbolsLayerHasDigitsToggleAndControls() {
        val rows = KeyboardLayout.rows(Layer.SYMBOLS)
        assertEquals(4, rows.size)
        assertEquals("1234567890", rows[0].joinToString("") { it.label })
        assertEquals("@#€&-_+", rows[1].joinToString("") { it.label })
        assertEquals(7, rows[1].size)
        assertEquals(7, rows[2].size)
        assertEquals("=\\<", rows[2].first().label)
        assertEquals(KeyAction.SYMBOLS_PAGE, rows[2].first().action)
        assertEquals(1.45f, rows[2].first().weight)
        assertEquals("/()!?", rows[2].subList(1, 6).joinToString("") { it.label })
        assertEquals("?", rows[2][rows[2].lastIndex - 1].label)
        assertEquals(KeyAction.DELETE, rows[2].last().action)
        assertEquals(1.5f, rows[2].last().weight)
        assertEquals("ABC", rows[3][0].label)
        assertEquals(KeyAction.LAYER, rows[3][0].action)
        assertEquals(" ", rows[3][2].label)
        assertEquals(KeyAction.TEXT, rows[3][2].action)
        assertEquals(KeyAction.ENTER, rows[3][4].action)

        assertTrue(rows[0].all { it.weight == 1f })
        assertTrue(rows[1].all { it.weight == 1f })
        assertEquals(
            listOf(1.45f, 1f, 1f, 1f, 1f, 1f, 1.5f),
            rows[2].map { it.weight },
        )
        assertEquals(listOf(1.5f, 1f, 5.9f, 1f, 1.6f), rows[3].map { it.weight })

        val labels = rows.flatten()
            .filter { it.action == KeyAction.TEXT }
            .map { it.label }
            .toSet()
        val expected = setOf(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0",
            "@", "#", "€", "&", "-", "_", "+",
            "/", "(", ")", "!", "?", ",", ".", " ",
        )
        assertEquals(expected, labels)
        assertTrue(rows.flatten().none { it.action == KeyAction.TEXT && it.label == "=\\<" })
        assertTrue(rows.flatten().none { it.action == KeyAction.TEXT && it.label == "¿" })
    }

    @Test
    fun symbolsPageTwoHasSingleCharKeysAndTogglesBack() {
        val controller = KeyboardController()
        assertNull(controller.tap(key(Layer.LETTERS, "layer")))
        assertEquals(Layer.SYMBOLS, controller.layer)
        assertEquals(1, controller.symbolsPage)

        val pageOneRows = KeyboardLayout.rows(Layer.SYMBOLS, 1)
        val toggle = pageOneRows[2].first()
        assertEquals("=\\<", toggle.label)
        assertEquals(KeyAction.SYMBOLS_PAGE, toggle.action)
        assertNull(controller.tap(toggle))
        assertEquals(2, controller.symbolsPage)

        val pageTwoRows = KeyboardLayout.rows(Layer.SYMBOLS, 2)
        assertEquals(4, pageTwoRows.size)
        assertEquals(listOf("ABC", ",", " ", ".", "Enter"), pageTwoRows[3].map { it.label })
        assertEquals(listOf(1.5f, 1f, 5.9f, 1f, 1.6f), pageTwoRows[3].map { it.weight })
        val symbols = pageTwoRows.dropLast(1).flatten().filter { it.action == KeyAction.TEXT }
        val expected = listOf(
            "¿", "¡", "*", "\"", "'", ":", ";",
            "[", "]", "{", "}", "|", "~", "^",
            "<", ">", "=", "\\",
        )
        assertEquals(expected, symbols.map { it.label })
        assertEquals("¿", pageTwoRows[0].first().label)
        assertEquals("¡", pageTwoRows[0][1].label)
        assertTrue(symbols.all { it.label.length == 1 && !it.isLetter })
        for (spec in symbols) {
            assertEquals(InputAction.Commit(spec.label), controller.tap(spec))
        }
        assertEquals(InputAction.Commit("¿"), controller.tap(key(Layer.SYMBOLS, "sym_¿", symbolsPage = 2)))
        assertEquals(InputAction.Commit("¡"), controller.tap(key(Layer.SYMBOLS, "sym_¡", symbolsPage = 2)))

        val back = pageTwoRows.flatten().first { it.action == KeyAction.SYMBOLS_PAGE }
        assertEquals("123", back.label)
        assertEquals(1.45f, back.weight, 0.001f)
        assertNull(controller.tap(back))
        assertEquals(1, controller.symbolsPage)

        // ABC leaves symbols for letters and resets the page so re-entering starts at page 1.
        assertNull(controller.tap(toggle))
        assertEquals(2, controller.symbolsPage)
        assertNull(controller.tap(key(Layer.SYMBOLS, "layer", symbolsPage = 2)))
        assertEquals(Layer.LETTERS, controller.layer)
        assertEquals(1, controller.symbolsPage)
        assertNull(controller.tap(key(Layer.LETTERS, "layer")))
        assertEquals(Layer.SYMBOLS, controller.layer)
        assertEquals(1, controller.symbolsPage)
    }

    @Test
    fun symbolRowsAreGroupedSixToSevenKeysWithoutRepeatsAcrossPages() {
        val pageOne = KeyboardLayout.rows(Layer.SYMBOLS, 1)
        val pageTwo = KeyboardLayout.rows(Layer.SYMBOLS, 2)
        assertEquals(listOf(10, 7, 7, 5), pageOne.map { it.size })
        assertEquals(listOf(7, 7, 6, 5), pageTwo.map { it.size })

        val pageOneSymbols = pageOne[1] + pageOne[2].subList(1, pageOne[2].lastIndex)
        val pageTwoSymbols = pageTwo[0] + pageTwo[1] +
            pageTwo[2].subList(1, pageTwo[2].lastIndex)
        assertEquals(12, pageOneSymbols.size)
        assertEquals(18, pageTwoSymbols.size)
        for (spec in pageOneSymbols + pageTwoSymbols) {
            assertEquals(KeyAction.TEXT, spec.action)
            assertEquals(1, spec.label.length)
            assertFalse(spec.label.isBlank())
        }
        assertEquals(pageOneSymbols.size, pageOneSymbols.map { it.label }.toSet().size)
        assertEquals(pageTwoSymbols.size, pageTwoSymbols.map { it.label }.toSet().size)
        assertTrue(
            pageOneSymbols.map { it.label }.toSet()
                .intersect(pageTwoSymbols.map { it.label }.toSet())
                .isEmpty(),
        )
        // Closing signs are primary; opening signs stay on page two.
        assertEquals("?", pageOneSymbols.last().label)
        assertEquals(listOf("¿"), pageOneSymbols.last().alternatives)
        assertEquals("!", pageOneSymbols[pageOneSymbols.size - 2].label)
        assertEquals(listOf("¡"), pageOneSymbols[pageOneSymbols.size - 2].alternatives)
        assertEquals("¿", pageTwoSymbols.first().label)
        assertTrue(pageTwoSymbols.first().alternatives.isEmpty())
        assertEquals("¡", pageTwoSymbols[1].label)
        assertTrue(pageTwoSymbols[1].alternatives.isEmpty())
    }

    @Test
    fun longPressAlternativesCoverAccentsEnyeAndOpeningSigns() {
        val controller = KeyboardController()
        assertEquals(listOf("á"), controller.alternativesFor(key(Layer.LETTERS, "letter_a")))
        assertEquals(listOf("é"), controller.alternativesFor(key(Layer.LETTERS, "letter_e")))
        assertEquals(listOf("í"), controller.alternativesFor(key(Layer.LETTERS, "letter_i")))
        assertEquals(listOf("ó"), controller.alternativesFor(key(Layer.LETTERS, "letter_o")))
        assertEquals(listOf("ú", "ü"), controller.alternativesFor(key(Layer.LETTERS, "letter_u")))
        assertEquals(listOf("ñ"), controller.alternativesFor(key(Layer.LETTERS, "letter_n")))
        assertEquals(listOf("¿"), controller.alternativesFor(key(Layer.SYMBOLS, "sym_?")))
        assertEquals(listOf("¡"), controller.alternativesFor(key(Layer.SYMBOLS, "sym_!")))

        controller.tap(key(Layer.LETTERS, "shift"))
        assertEquals(listOf("Ñ"), controller.alternativesFor(key(Layer.LETTERS, "letter_n")))
        // Symbols do not take uppercase alternatives while shift is active.
        assertEquals(listOf("¿"), controller.alternativesFor(key(Layer.SYMBOLS, "sym_?")))
        assertEquals(listOf("¡"), controller.alternativesFor(key(Layer.SYMBOLS, "sym_!")))

        val noAlternatives = listOf(
            key(Layer.LETTERS, "letter_q"),
            key(Layer.LETTERS, "letter_ñ"),
            key(Layer.LETTERS, "delete"),
            key(Layer.LETTERS, "shift"),
            key(Layer.LETTERS, "layer"),
            key(Layer.SYMBOLS, "sym_equals_less"),
            key(Layer.SYMBOLS, "sym_page_back", symbolsPage = 2),
            key(Layer.SYMBOLS, "sym_¿", symbolsPage = 2),
            key(Layer.SYMBOLS, "sym_¡", symbolsPage = 2),
            key(Layer.SYMBOLS, "delete"),
            key(Layer.SYMBOLS, "layer", symbolsPage = 2),
        )
        for (spec in noAlternatives) {
            assertTrue(spec.id, controller.alternativesFor(spec).isEmpty())
            assertNull(spec.id, controller.alternativeHint(spec))
            assertEquals(spec.id, LongPressAction.NONE, controller.longPressAction(spec))
            assertTrue(spec.id, controller.longPressLabels(spec).isEmpty())
        }
        // Enter has no text alternatives: holding it shows the single Settings entry instead.
        val enters = listOf(
            key(Layer.LETTERS, "enter"),
            key(Layer.SYMBOLS, "enter"),
            key(Layer.SYMBOLS, "enter", symbolsPage = 2),
        )
        for (spec in enters) {
            assertTrue(controller.alternativesFor(spec).isEmpty())
            assertNull(controller.alternativeHint(spec))
            assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(spec))
            assertEquals(listOf("Ajustes"), controller.longPressLabels(spec))
        }
        // Shift was toggled ONCE earlier in this test, so the hinted alternative is uppercase.
        assertEquals(listOf("Á"), controller.longPressLabels(key(Layer.LETTERS, "letter_a")))
        // Space still belongs to the IME switcher long press, not to the popup.
        assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(key(Layer.LETTERS, "space")))
        assertTrue(controller.alternativesFor(key(Layer.LETTERS, "space")).isEmpty())
        assertTrue(controller.longPressLabels(key(Layer.LETTERS, "space")).isEmpty())
    }

    @Test
    fun keyIdsAreUniqueWithinEachLayerAndPage() {
        for ((layer, page) in pages) {
            val ids = KeyboardLayout.rows(layer, page).flatten().map { it.id }
            assertEquals("duplicate ids in $layer page $page", ids.size, ids.toSet().size)
        }
    }

    @Test
    fun layoutFillsWidthAndHitTestsEveryKeyCenter() {
        val width = 1080f
        val height = 248f
        val expectedCounts = mapOf(
            (Layer.LETTERS to 1) to 35,
            (Layer.SYMBOLS to 1) to 29,
            (Layer.SYMBOLS to 2) to 25,
        )
        for ((layer, page) in pages) {
            val keys = KeyboardLayout.layout(layer, width, height, testMetrics, page)
            assertTrue(keys.isNotEmpty())
            assertEquals(expectedCounts.getValue(layer to page), keys.size)
            for (positioned in keys) {
                val r = positioned.rect
                assertTrue(r.width > 0f)
                assertEquals(testMetrics.rowHeight, r.height, 0.01f)
                assertTrue(r.left >= testMetrics.paddingX - 0.001f)
                assertTrue(r.right <= width - testMetrics.paddingX + 0.001f)
                assertTrue(r.top >= testMetrics.paddingTop - 0.001f)
                assertTrue(r.bottom <= height - testMetrics.paddingBottom + 0.001f)
                val hit = KeyboardLayout.hitTest(keys, r.centerX, r.centerY)
                assertNotNull(hit)
                assertEquals(positioned.key.id, hit?.key?.id)
                assertNotNull(KeyboardLayout.hitTest(keys, r.left + 0.01f, r.top + 0.01f))
                assertNotNull(KeyboardLayout.hitTest(keys, r.right - 0.01f, r.bottom - 0.01f))
            }
            val rowTops = keys.map { it.rect.top }.distinct().sorted()
            assertEquals(4, rowTops.size)
            for (i in 1 until rowTops.size) {
                assertEquals(testMetrics.rowHeight + testMetrics.gapY, rowTops[i] - rowTops[i - 1], 0.01f)
            }
        }
    }

    @Test
    fun bloodMetricsEnlargeKeysWithoutOverlapOrLosingTheStrip() {
        assertEquals(62f, BloodKeyboardMetrics.ROW_HEIGHT_DP, 0f)
        assertEquals(48f, BloodKeyboardMetrics.STRIP_HEIGHT_DP, 0f)
        assertEquals(4f, BloodKeyboardMetrics.PADDING_X_DP, 0f)
        assertEquals(4f, BloodKeyboardMetrics.PADDING_TOP_DP, 0f)
        assertEquals(4f, BloodKeyboardMetrics.PADDING_BOTTOM_DP, 0f)
        assertEquals(6f, BloodKeyboardMetrics.GAP_X_DP, 0f)
        assertEquals(8f, BloodKeyboardMetrics.GAP_Y_DP, 0f)

        val blood = BloodKeyboardMetrics.toMetrics(1f)
        assertEquals(62f, blood.rowHeight, 0.001f)
        assertEquals(48f, blood.stripHeight, 0.001f)
        assertEquals(328, KeyboardLayout.desiredHeight(blood))

        val legacy = KeyboardMetrics(
            rowHeight = 46f,
            stripHeight = 48f,
            paddingX = 6f,
            paddingTop = 8f,
            paddingBottom = 8f,
            gapX = 10f,
            gapY = 16f,
        )
        val width = 1080f
        val height = 600f
        val bloodKeys = KeyboardLayout.keyboardLayout(Layer.LETTERS, width, height, 0f, blood)
        val legacyKeys = KeyboardLayout.keyboardLayout(Layer.LETTERS, width, height, 0f, legacy)
        assertEquals(35, bloodKeys.size)
        assertEquals(35, legacyKeys.size)
        // Taller usable rows and narrower gaps make every key larger on the same surface.
        assertTrue(bloodKeys.first().rect.height > legacyKeys.first().rect.height)
        assertTrue(bloodKeys.first().rect.width > legacyKeys.first().rect.width)

        val rows = bloodKeys.groupBy { it.rect.top }.values.toList()
        assertEquals(4, rows.size)
        for (row in rows) {
            val sorted = row.sortedBy { it.rect.left }
            assertEquals(blood.paddingX, sorted.first().rect.left, 0.01f)
            assertEquals(width - blood.paddingX, sorted.last().rect.right, 0.01f)
            for (i in 1 until sorted.size) {
                assertEquals(
                    blood.gapX,
                    sorted[i].rect.left - sorted[i - 1].rect.right,
                    0.01f,
                )
            }
            for (positioned in sorted) {
                val r = positioned.rect
                assertTrue(r.top >= blood.stripHeight)
                assertTrue(r.bottom <= height - blood.paddingBottom + 0.01f)
                assertEquals(positioned.key.id, KeyboardLayout.hitTest(bloodKeys, r.centerX, r.centerY)?.key?.id)
            }
        }
        val rowTops = rows.map { it.first().rect.top }.sorted()
        assertEquals(blood.stripHeight + blood.paddingTop, rowTops.first(), 0.01f)
        for (i in 1 until rowTops.size) {
            assertTrue(rowTops[i] - rowTops[i - 1] > blood.rowHeight)
            assertEquals(
                rowTops[0] + i * (rowTops[1] - rowTops[0]),
                rowTops[i],
                0.01f,
            )
        }
    }

    @Test
    fun bloodMetricsKeepEveryDensityWidthInsetAndPageInsideBounds() {
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f)) {
            val blood = BloodKeyboardMetrics.toMetrics(density)
            for (insetDp in listOf(0f, 24f)) {
                val bottomInset = insetDp * density
                val fullHeight = KeyboardLayout.desiredHeight(blood).toFloat() + bottomInset
                for (widthDp in listOf(320f, 360f, 400f, 440f, 480f)) {
                    val width = widthDp * density
                    val strip = SuggestionStrip.geometry(width, blood.stripHeight, density)
                    assertEquals(blood.stripHeight, strip.total.height, 0.001f)
                    assertEquals(64f * density, strip.settings.width, 0.001f)
                    assertTrue(strip.settings.right <= width + 0.001f)
                    for ((layer, page) in pages) {
                        val keys = KeyboardLayout.keyboardLayout(
                            layer = layer,
                            width = width,
                            height = fullHeight,
                            bottomInset = bottomInset,
                            metrics = blood,
                            symbolsPage = page,
                        )
                        assertTrue(keys.isNotEmpty())
                        for (positioned in keys) {
                            val r = positioned.rect
                            assertTrue(r.width > 0f)
                            assertEquals(blood.rowHeight, r.height, 0.02f)
                            assertTrue(r.left >= blood.paddingX - 0.001f)
                            assertTrue(r.right <= width - blood.paddingX + 0.001f)
                            assertTrue(r.top >= blood.stripHeight - 0.001f)
                            assertTrue(
                                r.bottom <= fullHeight - bottomInset - blood.paddingBottom + 0.02f,
                            )
                            assertEquals(
                                positioned.key.id,
                                KeyboardLayout.hitTest(keys, r.centerX, r.centerY)?.key?.id,
                            )
                            assertNotNull(KeyboardLayout.hitTest(keys, r.left + 0.01f, r.top + 0.01f))
                            assertNotNull(
                                KeyboardLayout.hitTest(keys, r.right - 0.01f, r.bottom - 0.01f),
                            )
                        }
                        val rows = keys.groupBy { it.rect.top }.values
                        assertEquals(4, rows.size)
                        val rowTops = rows.map { it.first().rect.top }.sorted()
                        assertEquals(blood.stripHeight + blood.paddingTop, rowTops.first(), 0.02f)
                        for (i in 1 until rowTops.size) {
                            assertEquals(
                                blood.rowHeight + blood.gapY,
                                rowTops[i] - rowTops[i - 1],
                                0.02f,
                            )
                        }
                        for (row in rows) {
                            val sorted = row.sortedBy { it.rect.left }
                            assertEquals(blood.paddingX, sorted.first().rect.left, 0.01f)
                            assertEquals(width - blood.paddingX, sorted.last().rect.right, 0.01f)
                            for (i in 1 until sorted.size) {
                                assertEquals(
                                    blood.gapX,
                                    sorted[i].rect.left - sorted[i - 1].rect.right,
                                    0.01f,
                                )
                                assertTrue(sorted[i - 1].rect.right < sorted[i].rect.left)
                            }
                        }
                        // No key rect overlaps any other rect on the same page.
                        for (a in keys.indices) {
                            val ra = keys[a].rect
                            for (b in a + 1 until keys.size) {
                                val rb = keys[b].rect
                                val overlap = ra.left < rb.right - 0.001f &&
                                    rb.left < ra.right - 0.001f &&
                                    ra.top < rb.bottom - 0.001f &&
                                    rb.top < ra.bottom - 0.001f
                                assertFalse("${keys[a].key.id} overlaps ${keys[b].key.id}", overlap)
                            }
                        }
                        val visualRows = rows.sortedBy { it.first().rect.top }
                        if (layer == Layer.SYMBOLS) {
                            if (page == 1) {
                                assertEquals(listOf(10, 7, 7, 5), visualRows.map { it.size })
                            } else {
                                assertEquals(listOf(7, 7, 6, 5), visualRows.map { it.size })
                            }
                        } else {
                            assertEquals(10, visualRows.first().size)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun hitTestRespectsBordersAndGaps() {
        val metrics = KeyboardMetrics(
            rowHeight = 46f,
            stripHeight = 48f,
            paddingX = 8f,
            paddingTop = 8f,
            paddingBottom = 8f,
            gapX = 8f,
            gapY = 8f,
        )
        val height = 224f
        val keys = KeyboardLayout.layout(Layer.LETTERS, 1080f, height, metrics)
        val firstRow = keys.take(10)
        val first = firstRow[0]
        val second = firstRow[1]
        assertEquals(8f, first.rect.left, 0.001f)
        assertEquals(1072f, firstRow.last().rect.right, 0.01f)
        // Half-open right edge: the border pixel belongs to the gap, not to the key.
        assertNull(KeyboardLayout.hitTest(keys, first.rect.right, first.rect.centerY))
        assertEquals("letter_q", KeyboardLayout.hitTest(keys, first.rect.right - 0.001f, first.rect.centerY)?.key?.id)
        assertNull(KeyboardLayout.hitTest(keys, first.rect.right + 4f, first.rect.centerY))
        assertEquals("letter_w", KeyboardLayout.hitTest(keys, second.rect.left + 0.001f, second.rect.centerY)?.key?.id)
        // Padding and outside points do not hit any key.
        assertNull(KeyboardLayout.hitTest(keys, first.rect.centerX, 0f))
        assertNull(KeyboardLayout.hitTest(keys, first.rect.centerX, height - 1f))
        assertNull(KeyboardLayout.hitTest(keys, 0f, first.rect.centerY))
        assertNull(KeyboardLayout.hitTest(keys, 1079f, first.rect.centerY))
    }

    @Test
    fun layoutWithNoRoomReturnsEmptyAndHitTestIsNull() {
        val metrics = KeyboardMetrics(46f, 48f, 50f, 50f, 50f, 50f, 50f)
        val keys = KeyboardLayout.layout(Layer.LETTERS, 10f, 10f, metrics)
        assertTrue(keys.isEmpty())
        assertNull(KeyboardLayout.hitTest(keys, 5f, 5f))
    }

    @Test
    fun autoCapitalizeArmsOnceOnlyAndClearsWhenInactive() {
        val controller = KeyboardController()
        controller.applyAutoCapitalize(true)
        assertEquals(ShiftState.ONCE, controller.shift)
        assertTrue(controller.autoShift)
        controller.applyAutoCapitalize(true)
        assertEquals(ShiftState.ONCE, controller.shift)
        assertTrue(controller.autoShift)
        controller.applyAutoCapitalize(false)
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)
    }

    @Test
    fun autoCapitalizeNeverOverridesManualOnceOrManualOn() {
        val shift = key(Layer.LETTERS, "shift")

        val manualOnce = KeyboardController()
        manualOnce.tap(shift) // ONCE manual
        assertEquals(ShiftState.ONCE, manualOnce.shift)
        assertFalse(manualOnce.autoShift)
        manualOnce.applyAutoCapitalize(true)
        assertEquals(ShiftState.ONCE, manualOnce.shift)
        assertFalse(manualOnce.autoShift)
        manualOnce.applyAutoCapitalize(false)
        assertEquals(ShiftState.ONCE, manualOnce.shift)

        val manualOn = KeyboardController()
        manualOn.tap(shift)
        manualOn.tap(shift) // ON manual
        assertEquals(ShiftState.ON, manualOn.shift)
        manualOn.applyAutoCapitalize(true)
        manualOn.applyAutoCapitalize(false)
        assertEquals(ShiftState.ON, manualOn.shift)
        assertFalse(manualOn.autoShift)
    }

    @Test
    fun autoOnceIsConsumedByLetterAndCleared() {
        val controller = KeyboardController()
        val shift = key(Layer.LETTERS, "shift")
        val a = key(Layer.LETTERS, "letter_a")

        controller.applyAutoCapitalize(true)
        assertEquals(InputAction.Commit("A"), controller.tap(a))
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)
        assertEquals(InputAction.Commit("a"), controller.tap(a))

        controller.applyAutoCapitalize(true)
        assertEquals(InputAction.Commit("Á"), controller.commitAlternative(a, 0))
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)

        // Manual shift cancels an active automatic state and follows the manual cycle.
        controller.applyAutoCapitalize(true)
        assertEquals(ShiftState.ONCE, controller.shift)
        assertTrue(controller.autoShift)
        controller.tap(shift)
        assertEquals(ShiftState.ON, controller.shift)
        assertFalse(controller.autoShift)
        assertEquals(InputAction.Commit("A"), controller.tap(a))
        assertEquals(ShiftState.ON, controller.shift)
    }

    @Test
    fun resetClearsAutoShiftState() {
        val controller = KeyboardController()
        controller.applyAutoCapitalize(true)
        assertEquals(ShiftState.ONCE, controller.shift)
        assertTrue(controller.autoShift)
        controller.tap(key(Layer.LETTERS, "layer"))
        controller.tap(key(Layer.SYMBOLS, "sym_equals_less"))
        controller.reset()
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)
        assertEquals(Layer.LETTERS, controller.layer)
        assertEquals(1, controller.symbolsPage)
    }

    @Test
    fun adversarialNormalEmptyFieldArmsCapsAndManualOnPersists() {
        val traits = CapsTraits.from(0, 0x00000001)
        assertEquals(CapsMode.SENTENCES, traits.mode)
        val controller = KeyboardController()
        val shift = key(Layer.LETTERS, "shift")
        val h = key(Layer.LETTERS, "letter_h")
        val a = key(Layer.LETTERS, "letter_a")

        controller.applyAutoCapitalize(traits.activeAt(""))
        assertTrue(controller.autoShift)
        assertEquals(InputAction.Commit("H"), controller.tap(h))
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)

        controller.tap(shift)
        controller.tap(shift) // ON manual
        assertEquals(ShiftState.ON, controller.shift)
        controller.applyAutoCapitalize(traits.activeAt(""))
        controller.applyAutoCapitalize(traits.activeAt("hola"))
        assertEquals(ShiftState.ON, controller.shift)
        assertFalse(controller.autoShift)
        assertEquals(InputAction.Commit("A"), controller.tap(a))
        assertEquals(ShiftState.ON, controller.shift)
        controller.applyAutoCapitalize(false)
        assertEquals(ShiftState.ON, controller.shift)
    }

    @Test
    fun shiftCyclesOffOnceOnOff() {
        val controller = KeyboardController()
        val shift = key(Layer.LETTERS, "shift")
        assertEquals(ShiftState.OFF, controller.shift)
        assertNull(controller.tap(shift))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertNull(controller.tap(shift))
        assertEquals(ShiftState.ON, controller.shift)
        assertNull(controller.tap(shift))
        assertEquals(ShiftState.OFF, controller.shift)
    }

    @Test
    fun shiftOnceIsConsumedByLetterButNotBySpaceOrPunctuation() {
        val controller = KeyboardController()
        val a = key(Layer.LETTERS, "letter_a")
        val space = key(Layer.LETTERS, "space")
        val comma = key(Layer.LETTERS, "comma")
        val shift = key(Layer.LETTERS, "shift")

        assertEquals(InputAction.Commit("a"), controller.tap(a))
        assertEquals(ShiftState.OFF, controller.shift)

        controller.tap(shift) // ONCE
        assertEquals(InputAction.Commit(" "), controller.tap(space))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertEquals(InputAction.Commit(","), controller.tap(comma))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertEquals(InputAction.Commit("A"), controller.tap(a))
        assertEquals(ShiftState.OFF, controller.shift)
        assertEquals(InputAction.Commit("a"), controller.tap(a))
    }

    @Test
    fun shiftOnPersistsAcrossLetters() {
        val controller = KeyboardController()
        val a = key(Layer.LETTERS, "letter_a")
        val enye = key(Layer.LETTERS, "letter_ñ")
        val shift = key(Layer.LETTERS, "shift")
        controller.tap(shift)
        controller.tap(shift)
        assertEquals(ShiftState.ON, controller.shift)
        assertEquals(InputAction.Commit("A"), controller.tap(a))
        assertEquals(ShiftState.ON, controller.shift)
        assertEquals(InputAction.Commit("Ñ"), controller.tap(enye))
        assertEquals(ShiftState.ON, controller.shift)
    }

    @Test
    fun layerToggleSwitchesLettersAndSymbols() {
        val controller = KeyboardController()
        val layerKey = key(Layer.LETTERS, "layer")
        assertEquals(Layer.LETTERS, controller.layer)
        assertNull(controller.tap(layerKey))
        assertEquals(Layer.SYMBOLS, controller.layer)
        assertEquals(InputAction.Commit("1"), controller.tap(key(Layer.SYMBOLS, "digit_1")))
        val abc = key(Layer.SYMBOLS, "layer")
        assertEquals("ABC", abc.label)
        assertNull(controller.tap(abc))
        assertEquals(Layer.LETTERS, controller.layer)
    }

    @Test
    fun deleteAndEnterReturnActions() {
        val controller = KeyboardController()
        assertEquals(InputAction.Delete, controller.tap(key(Layer.LETTERS, "delete")))
        assertEquals(InputAction.Enter, controller.tap(key(Layer.LETTERS, "enter")))
        assertEquals(InputAction.Delete, controller.tap(key(Layer.SYMBOLS, "delete")))
        assertEquals(InputAction.Enter, controller.tap(key(Layer.SYMBOLS, "enter")))
        assertEquals(InputAction.Delete, controller.tap(key(Layer.SYMBOLS, "delete", symbolsPage = 2)))
        assertEquals(InputAction.Enter, controller.tap(key(Layer.SYMBOLS, "enter", symbolsPage = 2)))
    }

    @Test
    fun vowelAlternativesCoverTildesDieresisAndUppercase() {
        val controller = KeyboardController()
        val a = key(Layer.LETTERS, "letter_a")
        val e = key(Layer.LETTERS, "letter_e")
        val i = key(Layer.LETTERS, "letter_i")
        val o = key(Layer.LETTERS, "letter_o")
        val u = key(Layer.LETTERS, "letter_u")
        val n = key(Layer.LETTERS, "letter_n")

        assertEquals(listOf("á"), controller.alternativesFor(a))
        assertEquals(listOf("é"), controller.alternativesFor(e))
        assertEquals(listOf("í"), controller.alternativesFor(i))
        assertEquals(listOf("ó"), controller.alternativesFor(o))
        assertEquals(listOf("ú", "ü"), controller.alternativesFor(u))
        assertEquals(listOf("ñ"), controller.alternativesFor(n))

        val shift = key(Layer.LETTERS, "shift")
        controller.tap(shift) // ONCE
        assertEquals(listOf("Á"), controller.alternativesFor(a))
        assertEquals(listOf("É"), controller.alternativesFor(e))
        assertEquals(listOf("Í"), controller.alternativesFor(i))
        assertEquals(listOf("Ó"), controller.alternativesFor(o))
        assertEquals(listOf("Ú", "Ü"), controller.alternativesFor(u))
        assertEquals(listOf("Ñ"), controller.alternativesFor(n))
    }

    @Test
    fun choosingAlternativeCommitsAndConsumesShiftOnceOnly() {
        val controller = KeyboardController()
        val a = key(Layer.LETTERS, "letter_a")
        val u = key(Layer.LETTERS, "letter_u")
        val n = key(Layer.LETTERS, "letter_n")
        val shift = key(Layer.LETTERS, "shift")

        assertEquals(InputAction.Commit("á"), controller.commitAlternative(a, 0))
        assertEquals(InputAction.Commit("ü"), controller.commitAlternative(u, 1))
        assertEquals(ShiftState.OFF, controller.shift)

        controller.tap(shift) // ONCE
        assertEquals(InputAction.Commit("Ü"), controller.commitAlternative(u, 1))
        assertEquals(ShiftState.OFF, controller.shift)

        controller.tap(shift)
        controller.tap(shift) // ON
        assertEquals(InputAction.Commit("Á"), controller.commitAlternative(a, 0))
        assertEquals(ShiftState.ON, controller.shift)

        assertEquals(InputAction.Commit("Ñ"), controller.commitAlternative(n, 0))
        assertEquals(ShiftState.ON, controller.shift)
        assertNull(controller.commitAlternative(key(Layer.LETTERS, "letter_q"), 0))

        // Opening signs commit from the popup without consuming shift ONCE.
        controller.reset()
        controller.tap(shift) // ONCE
        assertEquals(InputAction.Commit("¿"), controller.commitAlternative(key(Layer.SYMBOLS, "sym_?"), 0))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertEquals(InputAction.Commit("¡"), controller.commitAlternative(key(Layer.SYMBOLS, "sym_!"), 0))
        assertEquals(ShiftState.ONCE, controller.shift)
    }

    @Test
    fun labelsReflectShiftStateAndUppercaseLetters() {
        val controller = KeyboardController()
        val shift = key(Layer.LETTERS, "shift")
        val a = key(Layer.LETTERS, "letter_a")
        assertEquals("Mayús", controller.labelFor(shift))
        assertEquals("a", controller.labelFor(a))
        controller.tap(shift) // ONCE
        assertEquals("A", controller.labelFor(a))
        assertEquals("Mayús", controller.labelFor(shift))
        controller.tap(shift) // ON
        assertEquals("MAYÚS", controller.labelFor(shift))
        assertNotEquals(
            KeyboardController.shiftLabel(ShiftState.OFF),
            KeyboardController.shiftLabel(ShiftState.ON),
        )
    }

    @Test
    fun resetRestoresLettersShiftOffAndSymbolsPageOne() {
        val controller = KeyboardController()
        controller.tap(key(Layer.LETTERS, "shift"))
        controller.tap(key(Layer.LETTERS, "layer"))
        controller.tap(key(Layer.SYMBOLS, "sym_equals_less"))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertEquals(Layer.SYMBOLS, controller.layer)
        assertEquals(2, controller.symbolsPage)
        controller.reset()
        assertEquals(ShiftState.OFF, controller.shift)
        assertEquals(Layer.LETTERS, controller.layer)
        assertEquals(1, controller.symbolsPage)
        assertTrue(!controller.uppercase)
    }

    private fun rectsOverlap(a: KeyRect, b: KeyRect): Boolean =
        a.left < b.right - 0.001f && b.left < a.right - 0.001f &&
            a.top < b.bottom - 0.001f && b.top < a.bottom - 0.001f

    @Test
    fun popupLayoutUsesSmallAboveCellsClampedInsideView() {
        val density = 2.625f
        val viewWidth = 1080f
        val viewHeight = 900f
        val anchor = KeyRect(200f, 500f, 300f, 600f)
        val popup = PopupGeometry.layout(anchor, 2, viewWidth, viewHeight, density)
        assertEquals(2, popup.cells.size)
        assertTrue(PopupGeometry.CELL_DP in 28f..34f)
        assertTrue(popup.rect.bottom <= anchor.top)
        assertTrue(popup.rect.top >= 0f)
        assertTrue(popup.rect.left >= 0f)
        assertTrue(popup.rect.right <= viewWidth)
        for (cell in popup.cells) {
            assertTrue(cell.width >= 28f * density - 0.001f)
            assertTrue(cell.width <= 34f * density + 0.001f)
            assertTrue(cell.height >= 28f * density - 0.001f)
            assertTrue(cell.height <= 34f * density + 0.001f)
            assertTrue(cell.left >= popup.rect.left - 0.001f)
            assertTrue(cell.right <= popup.rect.right + 0.001f)
            assertTrue(cell.top >= popup.rect.top - 0.001f)
            assertTrue(cell.bottom <= popup.rect.bottom + 0.001f)
        }
        assertEquals(
            PopupGeometry.PADDING_DP * density,
            popup.cells.first().left - popup.rect.left,
            0.01f,
        )
        assertEquals(
            PopupGeometry.PADDING_DP * density,
            popup.rect.bottom - popup.cells.first().bottom,
            0.01f,
        )
        assertEquals(
            PopupGeometry.CELL_GAP_DP * density,
            popup.cells[1].left - popup.cells[0].right,
            0.01f,
        )
        assertEquals(
            PopupGeometry.ANCHOR_GAP_DP * density,
            anchor.top - popup.rect.bottom,
            0.01f,
        )
        for (i in popup.cells.indices) {
            assertFalse(rectsOverlap(popup.cells[i], anchor))
            for (j in i + 1 until popup.cells.size) {
                assertFalse(rectsOverlap(popup.cells[i], popup.cells[j]))
            }
        }

        val leftPopup = PopupGeometry.layout(KeyRect(0f, 500f, 100f, 600f), 2, viewWidth, viewHeight, density)
        assertEquals(0f, leftPopup.rect.left, 0.001f)
        assertTrue(leftPopup.cells.all { it.left >= 0f && it.right <= viewWidth + 0.001f })
        val rightPopup = PopupGeometry.layout(KeyRect(980f, 500f, 1080f, 600f), 2, viewWidth, viewHeight, density)
        assertEquals(viewWidth, rightPopup.rect.right, 0.001f)
        assertTrue(rightPopup.cells.all { it.left >= 0f && it.right <= viewWidth + 0.001f })

        // Only an anchor with no room above falls back below the key.
        val topPopup = PopupGeometry.layout(KeyRect(100f, 8f, 200f, 100f), 1, viewWidth, viewHeight, density)
        assertTrue(topPopup.rect.top >= 100f)
        assertTrue(topPopup.rect.bottom <= viewHeight)
        assertEquals(1, topPopup.cells.size)
        assertTrue(PopupGeometry.layout(anchor, 0, viewWidth, viewHeight, density).cells.isEmpty())
    }

    @Test
    fun popupLayoutFitsAboveEveryAlternativeKeyAcrossDensitiesWidthsAndInsets() {
        val controller = KeyboardController()
        for (density in listOf(1f, 1.5f, 2f, 2.625f, 3f)) {
            val blood = BloodKeyboardMetrics.toMetrics(density)
            for (insetDp in listOf(0f, 24f)) {
                val bottomInset = insetDp * density
                val fullHeight = KeyboardLayout.desiredHeight(blood).toFloat() + bottomInset
                for (widthDp in listOf(320f, 360f, 400f, 440f, 480f)) {
                    val width = widthDp * density
                    for ((layer, page) in pages) {
                        val keys = KeyboardLayout.keyboardLayout(
                            layer, width, fullHeight, bottomInset, blood, page,
                        )
                        var checked = 0
                        for (positioned in keys) {
                            val alternatives = controller.alternativesFor(positioned.key)
                            if (alternatives.isEmpty()) continue
                            checked++
                            val anchor = positioned.rect
                            val popup = PopupGeometry.layout(
                                anchor, alternatives.size, width, fullHeight, density,
                            )
                            assertEquals(alternatives.size, popup.cells.size)
                            assertTrue(popup.rect.top >= 0f)
                            assertTrue(popup.rect.bottom <= anchor.top + 0.001f)
                            assertTrue(popup.rect.left >= 0f)
                            assertTrue(popup.rect.right <= width + 0.001f)
                            assertTrue(popup.rect.bottom <= fullHeight + 0.001f)
                            for (i in popup.cells.indices) {
                                val cell = popup.cells[i]
                                assertTrue(cell.width >= 28f * density - 0.001f)
                                assertTrue(cell.width <= 34f * density + 0.001f)
                                assertTrue(cell.height >= 28f * density - 0.001f)
                                assertTrue(cell.height <= 34f * density + 0.001f)
                                assertFalse(rectsOverlap(cell, anchor))
                                for (j in i + 1 until popup.cells.size) {
                                    assertFalse(rectsOverlap(cell, popup.cells[j]))
                                }
                                assertEquals(
                                    i,
                                    PopupGeometry.selectionAt(popup, anchor, cell.centerX, cell.centerY),
                                )
                                assertEquals(
                                    i,
                                    PopupGeometry.highlightAt(popup, anchor, cell.centerX, cell.centerY),
                                )
                            }
                            assertEquals(
                                0,
                                PopupGeometry.selectionAt(popup, anchor, anchor.centerX, anchor.centerY),
                            )
                            assertEquals(
                                0,
                                PopupGeometry.highlightAt(popup, anchor, anchor.centerX, anchor.centerY),
                            )
                            assertNull(PopupGeometry.selectionAt(popup, anchor, 0f, fullHeight - 1f))
                        }
                        // Alternates exist on letters and page-one symbols; page two has none.
                        if (layer == Layer.SYMBOLS && page == 2) {
                            assertEquals(0, checked)
                        } else {
                            assertTrue(checked > 0)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun popupSelectionChoosesCellFirstElseAnchorFirstAlternativeElseCancel() {
        val density = 2.625f
        val viewWidth = 1080f
        val viewHeight = 900f
        val anchor = KeyRect(200f, 500f, 300f, 600f)
        val popup = PopupGeometry.layout(anchor, 2, viewWidth, viewHeight, density)
        val cell0 = popup.cells[0]
        val cell1 = popup.cells[1]

        assertEquals(0, PopupGeometry.selectionAt(popup, anchor, cell0.centerX, cell0.centerY))
        assertEquals(1, PopupGeometry.selectionAt(popup, anchor, cell1.centerX, cell1.centerY))
        assertEquals(1, PopupGeometry.selectionAt(popup, anchor, cell1.left, cell1.centerY))
        // The gap between cells is not a button: releasing there cancels.
        assertNull(
            PopupGeometry.selectionAt(
                popup, anchor, (cell0.right + cell1.left) / 2f, cell0.centerY,
            ),
        )
        // Released without sliding on the anchor selects the first alternative.
        assertEquals(0, PopupGeometry.selectionAt(popup, anchor, anchor.centerX, anchor.centerY))
        // Sliding outside both popup and anchor cancels.
        assertNull(PopupGeometry.selectionAt(popup, anchor, viewWidth - 1f, 1f))
        assertNull(PopupGeometry.selectionAt(popup, anchor, anchor.centerX, anchor.bottom + 5f))
    }

    @Test
    fun popupHighlightResolvesCellAnchorAndNearestCellWithinSlop() {
        val density = 2.625f
        val viewWidth = 1080f
        val viewHeight = 900f
        val anchor = KeyRect(200f, 500f, 300f, 600f)
        val popup = PopupGeometry.layout(anchor, 2, viewWidth, viewHeight, density)
        val cell0 = popup.cells[0]
        val cell1 = popup.cells[1]

        assertEquals(0, PopupGeometry.highlightAt(popup, anchor, cell0.centerX, cell0.centerY))
        assertEquals(1, PopupGeometry.highlightAt(popup, anchor, cell1.centerX, cell1.centerY))
        assertEquals(0, PopupGeometry.highlightAt(popup, anchor, anchor.centerX, anchor.centerY))
        // Just above the key, within the popup slop: the nearest cell lights up.
        val gapY = (popup.rect.bottom + anchor.top) / 2f
        assertEquals(0, PopupGeometry.highlightAt(popup, anchor, cell0.centerX, gapY))
        assertEquals(1, PopupGeometry.highlightAt(popup, anchor, cell1.centerX, gapY))
        assertEquals(
            0,
            PopupGeometry.nearestCellIndex(popup, (cell0.right + cell1.left) / 2f, cell0.centerY),
        )
        assertEquals(
            1,
            PopupGeometry.nearestCellIndex(popup, cell1.left + 0.1f, cell1.centerY),
        )
        // Outside the anchor and the popup slop the highlight clears.
        assertNull(PopupGeometry.highlightAt(popup, anchor, viewWidth - 1f, viewHeight - 1f))
        assertNull(PopupGeometry.highlightAt(popup, anchor, anchor.centerX, anchor.bottom + 5f))
    }

    @Test
    fun popupReleaseCommitsTheHighlightedCellAndCancelsWhenCleared() {
        val density = 2.625f
        val viewWidth = 1080f
        val viewHeight = 900f
        val anchor = KeyRect(200f, 500f, 300f, 600f)
        val popup = PopupGeometry.layout(anchor, 2, viewWidth, viewHeight, density)
        val cell0 = popup.cells[0]
        val cell1 = popup.cells[1]
        val gapX = (cell0.right + cell1.left) / 2f

        // A highlighted cell, the anchor (first alternative) and a gap nearest cell all commit
        // the index that was visibly highlighted on release.
        val onFirst = PopupGeometry.highlightAt(popup, anchor, cell0.centerX, cell0.centerY)
        assertEquals(0, onFirst)
        assertEquals(0, PopupGeometry.releaseIndex(onFirst, 2))
        val onSecond = PopupGeometry.highlightAt(popup, anchor, cell1.centerX, cell1.centerY)
        assertEquals(1, onSecond)
        assertEquals(1, PopupGeometry.releaseIndex(onSecond, 2))
        val onAnchor = PopupGeometry.highlightAt(popup, anchor, anchor.centerX, anchor.centerY)
        assertEquals(0, onAnchor)
        assertEquals(0, PopupGeometry.releaseIndex(onAnchor, 2))
        val gapFirst = PopupGeometry.highlightAt(popup, anchor, gapX - 4f, cell0.centerY)
        assertEquals(0, gapFirst)
        assertEquals(0, PopupGeometry.releaseIndex(gapFirst, 2))
        val gapSecond = PopupGeometry.highlightAt(popup, anchor, gapX + 4f, cell0.centerY)
        assertEquals(1, gapSecond)
        assertEquals(1, PopupGeometry.releaseIndex(gapSecond, 2))
        // Leaving the popup and anchor clears the highlight, so releasing cancels.
        val cleared = PopupGeometry.highlightAt(popup, anchor, viewWidth - 1f, viewHeight - 1f)
        assertNull(cleared)
        assertNull(PopupGeometry.releaseIndex(cleared, 2))
        assertNull(PopupGeometry.releaseIndex(null, 2))
        assertNull(PopupGeometry.releaseIndex(2, 2))
        assertNull(PopupGeometry.releaseIndex(-1, 2))
    }

    @Test
    fun timingConstantsMatchBrief() {
        assertEquals(400L, KeyboardController.DELETE_REPEAT_INITIAL_MS)
        assertTrue(KeyboardController.DELETE_REPEAT_INTERVAL_MS in 50L..60L)
        assertEquals(450L, KeyboardController.LONG_PRESS_MS)
        assertTrue(KeyboardController.LONG_PRESS_MS in 400L..500L)
        assertEquals(400L, KeyboardController.SPACE_LONG_PRESS_MS)
    }

    @Test
    fun desiredHeightAlwaysReservesStripAndKeysStayAboveBottomInset() {
        val metrics = testMetrics
        val bottomInset = 24f
        val baseHeight = KeyboardLayout.desiredHeight(metrics)
        assertEquals(
            (metrics.stripHeight + metrics.paddingTop + 4 * metrics.rowHeight +
                3 * metrics.gapY + metrics.paddingBottom + 0.5f).toInt(),
            baseHeight,
        )
        assertEquals(296, baseHeight)
        val viewHeight = baseHeight + bottomInset
        for ((layer, page) in pages) {
            val keys = KeyboardLayout.keyboardLayout(
                layer = layer,
                width = 1080f,
                height = viewHeight,
                bottomInset = bottomInset,
                metrics = metrics,
                symbolsPage = page,
            )
            assertTrue(keys.isNotEmpty())
            for (positioned in keys) {
                val r = positioned.rect
                assertEquals(metrics.rowHeight, r.height, 0.01f)
                assertTrue(r.left >= metrics.paddingX - 0.001f)
                assertTrue(r.right <= 1080f - metrics.paddingX + 0.001f)
                assertTrue(r.top >= metrics.stripHeight - 0.001f)
                assertTrue(r.bottom <= viewHeight - bottomInset - metrics.paddingBottom + 0.01f)
                assertNotNull(KeyboardLayout.hitTest(keys, r.centerX, r.centerY))
            }
            val firstRowTop = metrics.stripHeight + metrics.paddingTop
            assertTrue(keys.any { kotlin.math.abs(it.rect.top - firstRowTop) < 0.01f })
            assertNull(KeyboardLayout.hitTest(keys, 540f, metrics.stripHeight - 1f))
            assertNull(KeyboardLayout.hitTest(keys, 540f, viewHeight - bottomInset + 1f))
        }
        // Geometry depends only on size and layer, never on suggestion strip contents.
        val first = KeyboardLayout.keyboardLayout(
            Layer.LETTERS, 1080f, viewHeight, bottomInset, metrics,
        )
        val second = KeyboardLayout.keyboardLayout(
            Layer.LETTERS, 1080f, viewHeight, bottomInset, metrics,
        )
        assertEquals(first, second)
        val unshifted = KeyboardLayout.layout(
            Layer.LETTERS,
            1080f,
            viewHeight - metrics.stripHeight - bottomInset,
            metrics,
        )
        assertEquals(unshifted.size, first.size)
        first.zip(unshifted).forEach { (shifted, base) ->
            assertEquals(base.rect.left, shifted.rect.left, 0.001f)
            assertEquals(base.rect.top + metrics.stripHeight, shifted.rect.top, 0.001f)
            assertEquals(base.rect.bottom + metrics.stripHeight, shifted.rect.bottom, 0.001f)
        }

        // Horizontal geometry: 10dp gaps, 6dp side padding and weighted bottom row widths.
        val firstRowTop = metrics.stripHeight + metrics.paddingTop
        val topRow = first.filter { kotlin.math.abs(it.rect.top - firstRowTop) < 0.01f }
        assertEquals(10, topRow.size)
        assertEquals(metrics.gapX, topRow[1].rect.left - topRow[0].rect.right, 0.01f)
        assertEquals(metrics.paddingX, topRow.first().rect.left, 0.01f)
        assertEquals(1080f - metrics.paddingX, topRow.last().rect.right, 0.01f)
        val bottomRow = first.filter {
            it.rect.bottom > viewHeight - bottomInset - metrics.paddingBottom - 0.1f
        }
        assertEquals(6, bottomRow.size)
        val unit = bottomRow[2].rect.width
        assertEquals(1.5f * unit, bottomRow[0].rect.width, 0.05f)
        assertEquals(0.9f * unit, bottomRow[1].rect.width, 0.05f)
        assertEquals(unit, bottomRow[2].rect.width, 0.01f)
        assertEquals(5.0f * unit, bottomRow[3].rect.width, 0.05f)
        assertEquals(unit, bottomRow[4].rect.width, 0.01f)
        assertEquals(1.6f * unit, bottomRow[5].rect.width, 0.05f)
    }

    @Test
    fun spaceKeyShowsSpanishLabelButCommitsSpace() {
        val controller = KeyboardController()
        for ((layer, page) in pages) {
            val space = key(layer, "space", page)
            assertEquals(" ", space.label)
            assertEquals("Español", controller.labelFor(space))
            if (layer == Layer.LETTERS) {
                assertEquals(5.0f, space.weight, 0.001f)
            } else {
                assertEquals(5.9f, space.weight, 0.001f)
            }
            assertEquals(InputAction.Commit(" "), controller.tap(space))
        }
    }

    @Test
    fun alternativeHintMatchesFirstAlternativeAndRespectsShift() {
        val controller = KeyboardController()
        val a = key(Layer.LETTERS, "letter_a")
        assertEquals("á", controller.alternativeHint(a))
        assertEquals("é", controller.alternativeHint(key(Layer.LETTERS, "letter_e")))
        assertEquals("í", controller.alternativeHint(key(Layer.LETTERS, "letter_i")))
        assertEquals("ó", controller.alternativeHint(key(Layer.LETTERS, "letter_o")))
        assertEquals("ú", controller.alternativeHint(key(Layer.LETTERS, "letter_u")))
        assertEquals("ñ", controller.alternativeHint(key(Layer.LETTERS, "letter_n")))
        assertEquals("¿", controller.alternativeHint(key(Layer.SYMBOLS, "sym_?")))
        assertEquals("¡", controller.alternativeHint(key(Layer.SYMBOLS, "sym_!")))
        assertNull(controller.alternativeHint(key(Layer.LETTERS, "letter_q")))
        assertNull(controller.alternativeHint(key(Layer.LETTERS, "letter_ñ")))
        assertNull(controller.alternativeHint(key(Layer.LETTERS, "space")))
        assertNull(controller.alternativeHint(key(Layer.SYMBOLS, "sym_¿", symbolsPage = 2)))
        assertNull(controller.alternativeHint(key(Layer.SYMBOLS, "sym_¡", symbolsPage = 2)))
        controller.tap(key(Layer.LETTERS, "shift")) // ONCE
        assertEquals("Á", controller.alternativeHint(a))
        assertEquals("Ú", controller.alternativeHint(key(Layer.LETTERS, "letter_u")))
        assertEquals("Ñ", controller.alternativeHint(key(Layer.LETTERS, "letter_n")))
    }

    @Test
    fun keyboardHasNoGlobeOrCloseKeys() {
        val forbiddenIds = setOf("globe", "close", "hide", "dismiss", "keyboard_hide")
        val expectedCounts = mapOf(
            (Layer.LETTERS to 1) to 35,
            (Layer.SYMBOLS to 1) to 29,
            (Layer.SYMBOLS to 2) to 25,
        )
        for ((layer, page) in pages) {
            val keys = KeyboardLayout.rows(layer, page).flatten()
            assertEquals(expectedCounts.getValue(layer to page), keys.size)
            for (key in keys) {
                assertTrue("unexpected key ${key.id}", key.id !in forbiddenIds)
                val visible = (key.label + " " + key.upperLabel + " " + (key.displayLabel ?: "")).lowercase()
                assertTrue("unexpected globe key ${key.id}", !visible.contains("globe"))
                assertTrue("unexpected close key ${key.id}", !visible.contains("close"))
                assertTrue("unexpected hide key ${key.id}", !visible.contains("hide"))
            }
        }
    }

    @Test
    fun longPressPolicyMapsSpaceToImeSwitchAndVowelsToAlternatives() {
        val controller = KeyboardController()
        assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(key(Layer.LETTERS, "space")))
        assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(key(Layer.SYMBOLS, "space")))
        assertEquals(
            LongPressAction.SWITCH_IME,
            controller.longPressAction(key(Layer.SYMBOLS, "space", symbolsPage = 2)),
        )
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(key(Layer.LETTERS, "letter_a")))
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(key(Layer.LETTERS, "letter_u")))
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(key(Layer.LETTERS, "letter_n")))
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(key(Layer.SYMBOLS, "sym_?")))
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(key(Layer.SYMBOLS, "sym_!")))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.LETTERS, "letter_q")))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.LETTERS, "delete")))
        assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(key(Layer.LETTERS, "enter")))
        assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(key(Layer.SYMBOLS, "enter")))
        assertEquals(LongPressAction.OPEN_SETTINGS, controller.longPressAction(key(Layer.SYMBOLS, "enter", symbolsPage = 2)))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.LETTERS, "shift")))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.LETTERS, "layer")))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.SYMBOLS, "sym_equals_less")))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.SYMBOLS, "sym_page_back", symbolsPage = 2)))
        assertEquals(LongPressAction.NONE, controller.longPressAction(key(Layer.SYMBOLS, "sym_¿", symbolsPage = 2)))
        assertEquals(400L, KeyboardController.SPACE_LONG_PRESS_MS)
    }

    @Test
    fun shouldHideImeNavBarOnlyFromApi30() {
        assertFalse(shouldHideImeNavBar(27))
        assertFalse(shouldHideImeNavBar(28))
        assertFalse(shouldHideImeNavBar(29))
        assertTrue(shouldHideImeNavBar(30))
        assertTrue(shouldHideImeNavBar(34))
        assertTrue(shouldHideImeNavBar(35))
        assertTrue(shouldHideImeNavBar(36))
    }

    @Test
    fun suggestionStripReserves64dpSettingsButtonOfFullStripHeight() {
        val density = 2.625f
        val width = 1280f
        val height = 48f * density
        val geometry = SuggestionStrip.geometry(width, height, density)
        assertEquals(0f, geometry.total.left, 0.001f)
        assertEquals(0f, geometry.total.top, 0.001f)
        assertEquals(width, geometry.total.right, 0.001f)
        assertEquals(height, geometry.total.bottom, 0.001f)
        val settingsWidth = 64f * density
        assertEquals(width - settingsWidth, geometry.settings.left, 0.01f)
        assertEquals(width, geometry.settings.right, 0.01f)
        assertEquals(height, geometry.settings.height, 0.001f)
        assertEquals(width - settingsWidth, geometry.chips.right, 0.01f)
        assertEquals(0f, geometry.chips.left, 0.001f)
        assertEquals(height, geometry.chips.height, 0.001f)
        assertEquals(SuggestionStrip.SETTINGS_WIDTH_DP, 64f, 0.001f)
        assertTrue(SuggestionStrip.settingsContains(geometry, geometry.settings.centerX, geometry.settings.centerY))
        assertFalse(SuggestionStrip.settingsContains(geometry, geometry.chips.centerX, geometry.chips.centerY))
    }

    @Test
    fun suggestionStripChipRectsAndHitsStayLeftOfSettings() {
        val density = 2.625f
        val geometry = SuggestionStrip.geometry(1000f, 126f, density)
        val cells = SuggestionStrip.chipRects(geometry, 4)
        assertEquals(4, cells.size)
        assertEquals(geometry.chips.left, cells.first().left, 0.001f)
        assertEquals(geometry.chips.right, cells.last().right, 0.001f)
        val cellWidth = geometry.chips.width / 4f
        cells.forEachIndexed { index, cell ->
            assertEquals(cellWidth, cell.width, 0.001f)
            assertEquals(geometry.chips.height, cell.height, 0.001f)
            if (index > 0) assertEquals(cells[index - 1].right, cell.left, 0.001f)
        }
        assertEquals(0, SuggestionStrip.chipIndexAt(geometry, 4, geometry.chips.left, 10f))
        assertEquals(0, SuggestionStrip.chipIndexAt(geometry, 4, geometry.chips.left + cellWidth - 0.01f, 10f))
        assertEquals(1, SuggestionStrip.chipIndexAt(geometry, 4, geometry.chips.left + cellWidth, 10f))
        assertEquals(3, SuggestionStrip.chipIndexAt(geometry, 4, geometry.chips.right - 0.01f, 10f))
        assertNull(SuggestionStrip.chipIndexAt(geometry, 4, geometry.chips.right, 10f))
        assertNull(SuggestionStrip.chipIndexAt(geometry, 4, geometry.settings.centerX, 10f))
        assertNull(SuggestionStrip.chipIndexAt(geometry, 0, geometry.chips.left + 1f, 10f))
        assertTrue(SuggestionStrip.settingsContains(geometry, geometry.settings.left, 10f))
        assertTrue(SuggestionStrip.settingsContains(geometry, geometry.settings.right - 0.01f, 10f))
        assertFalse(SuggestionStrip.settingsContains(geometry, geometry.settings.right, 10f))
        assertFalse(SuggestionStrip.settingsContains(geometry, geometry.settings.centerX, -1f))
    }

    @Test
    fun suggestionStripContentShowsNoticeOnlyWithoutPackAndWithoutChips() {
        assertEquals(SuggestionStripContent.EMPTY, SuggestionStrip.content(0, hasDictionary = true))
        assertEquals(SuggestionStripContent.NO_DICTIONARY, SuggestionStrip.content(0, hasDictionary = false))
        assertEquals(SuggestionStripContent.CHIPS, SuggestionStrip.content(2, hasDictionary = true))
        assertEquals(SuggestionStripContent.CHIPS, SuggestionStrip.content(2, hasDictionary = false))
        assertEquals("Ajustes", KeyboardLayout.LABEL_SETTINGS)
        assertEquals("Sin diccionario", KeyboardLayout.LABEL_NO_DICTIONARY)
    }

    @Test
    fun suggestionStripGeometryStays48dpAndDesiredHeightIsUnchanged() {
        val metrics = testMetrics
        assertEquals(48f, metrics.stripHeight, 0.001f)
        assertEquals(296, KeyboardLayout.desiredHeight(metrics))
        val geometry = SuggestionStrip.geometry(1080f, metrics.stripHeight, 1f)
        assertEquals(metrics.stripHeight, geometry.total.height, 0.001f)
        assertEquals(64f, geometry.settings.width, 0.001f)
        assertEquals(1080f - 64f, geometry.chips.width, 0.001f)
        // Chips and settings never overlap for any count.
        for (count in 1..8) {
            val cells = SuggestionStrip.chipRects(geometry, count)
            assertEquals(count, cells.size)
            assertTrue(cells.all { it.right <= geometry.settings.left })
        }
    }

    @Test
    fun suggestionStripGeometryClampsSettingsOnNarrowWidth() {
        val density = 2.625f
        val geometry = SuggestionStrip.geometry(100f, 126f, density)
        assertEquals(100f, geometry.settings.width, 0.001f)
        assertEquals(0f, geometry.chips.width, 0.001f)
        assertTrue(SuggestionStrip.chipRects(geometry, 3).isEmpty())
        assertNull(SuggestionStrip.chipIndexAt(geometry, 3, 1f, 10f))
        assertTrue(SuggestionStrip.settingsContains(geometry, 50f, 10f))
        val zeroWidth = SuggestionStrip.geometry(0f, 126f, density)
        assertEquals(0f, zeroWidth.total.width, 0.001f)
        assertFalse(SuggestionStrip.settingsContains(zeroWidth, 0f, 0f))
    }
}
