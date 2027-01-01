package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class KeyboardModelTest {

    private fun key(
        layer: Layer,
        id: String,
        symbolsPage: Int = 1,
        currency: Currency = Currency.DEFAULT,
    ): KeySpec =
        KeyboardLayout.rows(layer, symbolsPage, currency = currency).flatten().first { it.id == id }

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
        assertEquals(listOf("?123", "ES", ",", " ", ".", "Intro"), rows[3].map { it.label })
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
        assertEquals("@#&-_+()/€", rows[1].joinToString("") { it.label })
        assertEquals(10, rows[0].size)
        assertEquals(10, rows[1].size)
        assertEquals(9, rows[2].size)
        assertEquals("=\\<", rows[2].first().label)
        assertEquals(KeyAction.SYMBOLS_PAGE, rows[2].first().action)
        assertEquals(1.45f, rows[2].first().weight)
        assertEquals("*\"':;!?", rows[2].subList(1, 8).joinToString("") { it.label })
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
            listOf(1.45f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1.5f),
            rows[2].map { it.weight },
        )
        assertEquals(listOf(1.5f, 1f, 5.9f, 1f, 1.6f), rows[3].map { it.weight })

        val labels = rows.flatten()
            .filter { it.action == KeyAction.TEXT }
            .map { it.label }
            .toSet()
        val expected = setOf(
            "1", "2", "3", "4", "5", "6", "7", "8", "9", "0",
            "@", "#", "&", "-", "_", "+", "(", ")", "/", "€",
            "*", "\"", "'", ":", ";", "!", "?", ",", ".", " ",
        )
        assertEquals(expected, labels)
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
        assertEquals(listOf("ABC", ",", " ", ".", "Intro"), pageTwoRows[3].map { it.label })
        assertEquals(listOf(1.5f, 1f, 5.9f, 1f, 1.6f), pageTwoRows[3].map { it.weight })
        val symbols = pageTwoRows.dropLast(1).flatten().filter { it.action == KeyAction.TEXT }
        val expected = listOf(
            "%", "[", "]", "{", "}", "<", ">", "=", "\\",
            "~", "`", "|", "^", "°", "•",
            "÷", "×", "√", "π", "¿", "¡",
        )
        assertEquals(expected, symbols.map { it.label })
        assertEquals("¿", pageTwoRows[2][5].label)
        assertEquals("¡", pageTwoRows[2][6].label)
        assertTrue(pageTwoRows[2][5].alternatives.isEmpty())
        assertTrue(pageTwoRows[2][6].alternatives.isEmpty())
        // Every page-two symbol is one char; only the math constant pi is a letter.
        assertTrue(symbols.all { it.label.length == 1 && (!it.label[0].isLetter() || it.label == "π") })
        assertEquals(1, symbols.count { it.label[0].isLetter() })
        for (spec in symbols) {
            assertEquals(InputAction.Commit(spec.label), controller.tap(spec))
        }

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
    fun symbolRowsUseClaviaturaGroupsWithoutRepeatsAcrossPages() {
        val pageOne = KeyboardLayout.rows(Layer.SYMBOLS, 1)
        val pageTwo = KeyboardLayout.rows(Layer.SYMBOLS, 2)
        assertEquals(listOf(10, 10, 9, 5), pageOne.map { it.size })
        assertEquals(listOf(9, 6, 8, 5), pageTwo.map { it.size })

        val pageOneSymbols = pageOne[1] + pageOne[2].subList(1, pageOne[2].lastIndex)
        val pageTwoSymbols = pageTwo[0] + pageTwo[1] +
            pageTwo[2].subList(1, pageTwo[2].lastIndex)
        // Page one keeps frequent punctuation on two touches; page two holds brackets/math.
        assertEquals(
            listOf(
                "@", "#", "&", "-", "_", "+", "(", ")", "/", "€",
                "*", "\"", "'", ":", ";", "!", "?",
            ),
            pageOneSymbols.map { it.label },
        )
        assertEquals(
            listOf(
                "%", "[", "]", "{", "}", "<", ">", "=", "\\",
                "~", "`", "|", "^", "°", "•",
                "÷", "×", "√", "π", "¿", "¡",
            ),
            pageTwoSymbols.map { it.label },
        )
        assertEquals(17, pageOneSymbols.size)
        assertEquals(21, pageTwoSymbols.size)
        for (spec in pageOneSymbols + pageTwoSymbols) {
            assertEquals(KeyAction.TEXT, spec.action)
            assertEquals(1, spec.label.length)
        }
        assertEquals(pageOneSymbols.size, pageOneSymbols.map { it.label }.toSet().size)
        assertEquals(pageTwoSymbols.size, pageTwoSymbols.map { it.label }.toSet().size)
        assertTrue(
            pageOneSymbols.map { it.label }.toSet()
                .intersect(pageTwoSymbols.map { it.label }.toSet())
                .isEmpty(),
        )
        // Closing signs are primary; opening signs stay reachable on page two.
        assertEquals("?", pageOneSymbols.last().label)
        assertEquals(listOf("¿"), pageOneSymbols.last().alternatives)
        assertEquals("!", pageOneSymbols[pageOneSymbols.size - 2].label)
        assertEquals(listOf("¡"), pageOneSymbols[pageOneSymbols.size - 2].alternatives)
        assertEquals("¿", pageTwoSymbols[pageTwoSymbols.size - 2].label)
        assertTrue(pageTwoSymbols[pageTwoSymbols.size - 2].alternatives.isEmpty())
        assertEquals("¡", pageTwoSymbols.last().label)
        assertTrue(pageTwoSymbols.last().alternatives.isEmpty())
    }

    @Test
    fun currencyKeyIsSingleFixedKeyWithDefaultFirstAlternative() {
        val controller = KeyboardController()
        val currency = key(Layer.SYMBOLS, KeyboardLayout.CURRENCY_KEY_ID)
        assertEquals("sym_currency", currency.id)
        assertEquals("€", currency.label)
        assertEquals(KeyAction.TEXT, currency.action)
        assertEquals(1f, currency.weight)
        assertEquals(listOf("€", "$", "£", "¥"), currency.alternatives)
        assertEquals(InputAction.Commit("€"), controller.tap(currency))
        assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(currency))
        assertEquals(listOf("€", "$", "£", "¥"), controller.longPressLabels(currency))
        assertEquals("€", controller.alternativeHint(currency))
        assertEquals(InputAction.Commit("€"), controller.commitAlternative(currency, 0))
        assertEquals(InputAction.Commit("$"), controller.commitAlternative(currency, 1))
        assertEquals(InputAction.Commit("£"), controller.commitAlternative(currency, 2))
        assertEquals(InputAction.Commit("¥"), controller.commitAlternative(currency, 3))
        assertEquals(InputAction.Commit("€"), controller.commitAlternative(currency, -1))
        assertEquals(InputAction.Commit("¥"), controller.commitAlternative(currency, 99))

        val pageOne = KeyboardLayout.rows(Layer.SYMBOLS, 1)
        assertEquals(
            listOf("@", "#", "&", "-", "_", "+", "(", ")", "/", "€"),
            pageOne[1].map { it.label },
        )
        assertEquals(9, pageOne[1].indexOfFirst { it.id == KeyboardLayout.CURRENCY_KEY_ID })
        assertEquals(KeyboardLayout.CURRENCY_KEY_ID, pageOne[1][9].id)
        val pageTwo = KeyboardLayout.rows(Layer.SYMBOLS, 2)
        val allSymbols = pageOne.flatten() + pageTwo.flatten()
        assertEquals(1, allSymbols.count { it.label == "€" })
        for (symbol in listOf("$", "£", "¥")) {
            assertEquals(symbol, 0, allSymbols.count { it.label == symbol })
        }
        assertTrue(pageOne.flatten().none { it.label == "$" || it.label == "£" || it.label == "¥" })
        assertTrue(
            pageTwo.flatten().none {
                it.label == "€" || it.label == "$" || it.label == "£" || it.label == "¥"
            },
        )
    }

    @Test
    fun currencySettingChangesCurrencyKeyLabelAlternativesAndInsertion() {
        val expectedAlternatives = mapOf(
            Currency.EUR to listOf("€", "$", "£", "¥"),
            Currency.USD to listOf("$", "€", "£", "¥"),
            Currency.GBP to listOf("£", "€", "$", "¥"),
            Currency.JPY to listOf("¥", "€", "$", "£"),
        )
        val pageTwoIds = KeyboardLayout.rows(Layer.SYMBOLS, 2).flatten().map { it.id }
        for ((currency, alternatives) in expectedAlternatives) {
            val rows = KeyboardLayout.rows(Layer.SYMBOLS, 1, currency = currency)
            assertEquals(4, rows.size)
            assertEquals(
                listOf("@", "#", "&", "-", "_", "+", "(", ")", "/", currency.symbol),
                rows[1].map { it.label },
            )
            assertEquals(9, rows[1].indexOfFirst { it.id == KeyboardLayout.CURRENCY_KEY_ID })
            val spec = rows[1][9]
            assertEquals(KeyboardLayout.CURRENCY_KEY_ID, spec.id)
            assertEquals(currency.symbol, spec.label)
            assertEquals(alternatives, spec.alternatives)
            assertEquals(Currency.entries.size, alternatives.size)
            assertEquals(4, alternatives.toSet().size)
            assertEquals(setOf("€", "$", "£", "¥"), alternatives.toSet())

            val controller = KeyboardController()
            assertEquals(InputAction.Commit(currency.symbol), controller.tap(spec))
            assertEquals(LongPressAction.ALTERNATIVES, controller.longPressAction(spec))
            assertEquals(alternatives, controller.longPressLabels(spec))
            for ((index, symbol) in alternatives.withIndex()) {
                assertEquals(InputAction.Commit(symbol), controller.commitAlternative(spec, index))
            }
            assertEquals(alternatives[0], controller.alternativeHint(spec))

            // Page two and other layouts keep their symbol ids for any currency.
            assertEquals(
                pageTwoIds,
                KeyboardLayout.rows(Layer.SYMBOLS, 2, currency = currency).flatten().map { it.id },
            )

            val positioned = KeyboardLayout.keyboardLayout(
                Layer.SYMBOLS, 1080f, 300f, 0f, testMetrics, symbolsPage = 1, currency = currency,
            )
            val currencyPositioned = positioned.single { it.key.id == KeyboardLayout.CURRENCY_KEY_ID }
            assertEquals(currency.symbol, currencyPositioned.key.label)
            assertEquals(
                KeyboardLayout.CURRENCY_KEY_ID,
                KeyboardLayout.hitTest(
                    positioned,
                    currencyPositioned.rect.centerX,
                    currencyPositioned.rect.centerY,
                )?.key?.id,
            )
        }
        // The row cache must keep each currency's label separate across lookups.
        assertEquals("€", key(Layer.SYMBOLS, KeyboardLayout.CURRENCY_KEY_ID).label)
        assertEquals(
            "¥",
            key(Layer.SYMBOLS, KeyboardLayout.CURRENCY_KEY_ID, currency = Currency.JPY).label,
        )
        assertEquals("€", key(Layer.SYMBOLS, KeyboardLayout.CURRENCY_KEY_ID).label)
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
            (Layer.SYMBOLS to 1) to 34,
            (Layer.SYMBOLS to 2) to 28,
        )
        for ((layer, page) in pages) {
            val keys = KeyboardLayout.layout(layer, width, height, testMetrics, page)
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
                    val strip = SuggestionStrip.geometry(width, blood.stripHeight)
                    assertEquals(blood.stripHeight, strip.total.height, 0.001f)
                    assertEquals(width, strip.total.width, 0.001f)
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
                                assertEquals(listOf(10, 10, 9, 5), visualRows.map { it.size })
                            } else {
                                assertEquals(listOf(9, 6, 8, 5), visualRows.map { it.size })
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
    fun hitTestRespectsBordersAndTouchHitTestResolvesGapsAndPadding() {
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
        val area = KeyRect(0f, 0f, 1080f, height)
        val firstRow = keys.take(10)
        val first = firstRow[0]
        val second = firstRow[1]
        assertEquals(8f, first.rect.left, 0.001f)
        assertEquals(1072f, firstRow.last().rect.right, 0.01f)
        // Half-open right edge: exact hitTest keeps the border pixel out of the key.
        assertNull(KeyboardLayout.hitTest(keys, first.rect.right, first.rect.centerY))
        assertEquals("letter_q", KeyboardLayout.hitTest(keys, first.rect.right - 0.001f, first.rect.centerY)?.key?.id)
        assertNull(KeyboardLayout.hitTest(keys, first.rect.right + 4f, first.rect.centerY))
        assertEquals("letter_w", KeyboardLayout.hitTest(keys, second.rect.left + 0.001f, second.rect.centerY)?.key?.id)
        // Touch resolution covers borders, gaps and padding inside the key area.
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, first.rect.right, first.rect.centerY, area)?.key?.id)
        val gapMidX = (first.rect.right + second.rect.left) / 2f
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, gapMidX, first.rect.centerY, area)?.key?.id)
        assertEquals("letter_w", KeyboardLayout.touchHitTest(keys, second.rect.left - 1f, first.rect.centerY, area)?.key?.id)
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, 0f, first.rect.centerY, area)?.key?.id)
        assertEquals("letter_p", KeyboardLayout.touchHitTest(keys, 1079f, first.rect.centerY, area)?.key?.id)
        val lower = keys[10]
        val gapMidY = (first.rect.bottom + lower.rect.top) / 2f
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, first.rect.centerX, gapMidY, area)?.key?.id)
        assertEquals("letter_a", KeyboardLayout.touchHitTest(keys, first.rect.centerX, lower.rect.top - 1f, area)?.key?.id)
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, first.rect.centerX, 0f, area)?.key?.id)
        assertEquals("layer", KeyboardLayout.touchHitTest(keys, first.rect.centerX, height - 0.1f, area)?.key?.id)
        assertNull(KeyboardLayout.touchHitTest(keys, 1080f, first.rect.centerY, area))
        assertNull(KeyboardLayout.touchHitTest(keys, -0.1f, first.rect.centerY, area))
        assertNull(KeyboardLayout.touchHitTest(keys, first.rect.centerX, height, area))
        assertNull(KeyboardLayout.touchHitTest(keys, first.rect.centerX, -0.1f, area))
    }

    @Test
    fun touchHitTestUsesViewKeyAreaWithStripInsetAndDeterministicCorners() {
        val metrics = BloodKeyboardMetrics.toMetrics(1f)
        val width = 393.6f
        val bottomInset = 24f
        val height = KeyboardLayout.desiredHeight(metrics).toFloat() + bottomInset
        val area = KeyRect(0f, metrics.stripHeight, width, height - bottomInset)
        val keys = KeyboardLayout.keyboardLayout(
            Layer.LETTERS, width, height, bottomInset, metrics,
        )
        val row0 = keys.subList(0, 10)
        val row1 = keys.subList(10, 20)
        val q = row0[0]
        val w = row0[1]
        val a = row1[0]
        // The suggestion strip and bottom inset stay outside the key area.
        assertNull(KeyboardLayout.touchHitTest(keys, q.rect.centerX, 0f, area))
        assertNull(KeyboardLayout.touchHitTest(keys, q.rect.centerX, metrics.stripHeight - 0.01f, area))
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, q.rect.centerX, metrics.stripHeight, area)?.key?.id)
        assertNull(KeyboardLayout.touchHitTest(keys, q.rect.centerX, height - bottomInset, area))
        assertNull(KeyboardLayout.touchHitTest(keys, q.rect.centerX, height - bottomInset + 1f, area))
        val bottomRow = keys.takeLast(6)
        val space = bottomRow.first { it.key.id == KeyboardController.KEY_SPACE }
        assertEquals(
            KeyboardController.KEY_SPACE,
            KeyboardLayout.touchHitTest(keys, space.rect.centerX, height - bottomInset - 0.01f, area)?.key?.id,
        )
        // Intersection of four gaps ties to the top-left key in layout order.
        val cx = (q.rect.right + w.rect.left) / 2f
        val cy = (q.rect.bottom + a.rect.top) / 2f
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, cx, cy, area)?.key?.id)
        assertEquals("letter_w", KeyboardLayout.touchHitTest(keys, cx + 0.5f, cy, area)?.key?.id)
        assertEquals("letter_a", KeyboardLayout.touchHitTest(keys, cx, cy + 0.5f, area)?.key?.id)
        assertEquals("letter_s", KeyboardLayout.touchHitTest(keys, cx + 0.5f, cy + 0.5f, area)?.key?.id)
        // Padding corners resolve to the corner keys inside the area.
        assertEquals("letter_q", KeyboardLayout.touchHitTest(keys, 0f, metrics.stripHeight, area)?.key?.id)
        assertEquals("letter_p", KeyboardLayout.touchHitTest(keys, width - 0.001f, metrics.stripHeight, area)?.key?.id)
        assertEquals(
            bottomRow.first().key.id,
            KeyboardLayout.touchHitTest(keys, 0f, height - bottomInset - 0.001f, area)?.key?.id,
        )
        assertEquals(
            bottomRow.last().key.id,
            KeyboardLayout.touchHitTest(keys, width - 0.001f, height - bottomInset - 0.001f, area)?.key?.id,
        )
    }

    @Test
    fun symbolsSpecialKeysKeepLetterWidthsAcrossWidthsAndDensities() {
        for (density in listOf(1f, 2.625f)) {
            val metrics = BloodKeyboardMetrics.toMetrics(density)
            for (widthDp in listOf(320f, 360f, 393.6f, 420f, 480f)) {
                val width = widthDp * density
                val height = KeyboardLayout.desiredHeight(metrics).toFloat()
                val letters = KeyboardLayout.keyboardLayout(
                    Layer.LETTERS, width, height, 0f, metrics,
                )
                val letterShift = letters.single { it.key.action == KeyAction.SHIFT }
                val letterDelete = letters.single { it.key.action == KeyAction.DELETE }
                val letterLayer = letters.single { it.key.action == KeyAction.LAYER }
                val letterEnter = letters.single { it.key.action == KeyAction.ENTER }
                val letterSpace = letters.single { it.key.id == KeyboardController.KEY_SPACE }
                val tolerance = 0.01f * density
                for (page in listOf(1, 2)) {
                    val symbols = KeyboardLayout.keyboardLayout(
                        Layer.SYMBOLS, width, height, 0f, metrics, symbolsPage = page,
                    )
                    val pageKey = symbols.single { it.key.action == KeyAction.SYMBOLS_PAGE }
                    val symbolDelete = symbols.single { it.key.action == KeyAction.DELETE }
                    assertEquals(
                        "delete width page $page at $widthDp dp ($density)",
                        letterDelete.rect.width,
                        symbolDelete.rect.width,
                        tolerance,
                    )
                    assertEquals(
                        "page key width page $page at $widthDp dp ($density)",
                        letterShift.rect.width,
                        pageKey.rect.width,
                        tolerance,
                    )
                    assertEquals(pageKey.rect.top, symbolDelete.rect.top, 0.001f)
                    assertEquals(pageKey.rect.bottom, symbolDelete.rect.bottom, 0.001f)
                    assertEquals(
                        letterLayer.rect.width,
                        symbols.single { it.key.action == KeyAction.LAYER }.rect.width,
                        tolerance,
                    )
                    assertEquals(
                        letterEnter.rect.width,
                        symbols.single { it.key.action == KeyAction.ENTER }.rect.width,
                        tolerance,
                    )
                    assertEquals(
                        letterSpace.rect.width,
                        symbols.single { it.key.id == KeyboardController.KEY_SPACE }.rect.width,
                        tolerance,
                    )
                    val rows = symbols.groupBy { kotlin.math.round(it.rect.top).toInt() }.values
                    for (row in rows) {
                        val sorted = row.sortedBy { it.rect.left }
                        assertEquals(metrics.paddingX, sorted.first().rect.left, 0.01f)
                        assertEquals(width - metrics.paddingX, sorted.last().rect.right, 0.01f)
                        for (i in 1 until sorted.size) {
                            assertEquals(
                                metrics.gapX,
                                sorted[i].rect.left - sorted[i - 1].rect.right,
                                0.01f,
                            )
                            assertTrue(sorted[i - 1].rect.right < sorted[i].rect.left)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun layoutWithNoRoomReturnsEmptyAndHitTestIsNull() {
        val metrics = KeyboardMetrics(46f, 48f, 50f, 50f, 50f, 50f, 50f)
        val keys = KeyboardLayout.layout(Layer.LETTERS, 10f, 10f, metrics)
        assertTrue(keys.isEmpty())
        assertNull(KeyboardLayout.hitTest(keys, 5f, 5f))
        assertNull(KeyboardLayout.touchHitTest(keys, 5f, 5f, KeyRect(0f, 0f, 10f, 10f)))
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
            (Layer.SYMBOLS to 1) to 34,
            (Layer.SYMBOLS to 2) to 28,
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
        assertEquals(
            LongPressAction.SWITCH_IME,
            controller.longPressAction(key(Layer.LETTERS, "switch_language")),
        )
        assertTrue(controller.alternativesFor(key(Layer.LETTERS, "switch_language")).isEmpty())
        assertTrue(controller.longPressLabels(key(Layer.LETTERS, "switch_language")).isEmpty())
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
    fun suggestionStripUsesFullWidthWithoutSettingsButton() {
        val width = 1280f
        val height = 48f * 2.625f
        val geometry = SuggestionStrip.geometry(width, height)
        assertEquals(0f, geometry.total.left, 0.001f)
        assertEquals(0f, geometry.total.top, 0.001f)
        assertEquals(width, geometry.total.right, 0.001f)
        assertEquals(height, geometry.total.bottom, 0.001f)
    }

    @Test
    fun suggestionStripSlotRectsAndHitsCoverFullStrip() {
        val geometry = SuggestionStrip.geometry(1000f, 126f)
        assertEquals(3, SuggestionStrip.SLOT_COUNT)
        val cells = SuggestionStrip.slotRects(geometry)
        assertEquals(3, cells.size)
        assertEquals(geometry.total.left, cells.first().left, 0.001f)
        assertEquals(geometry.total.right, cells.last().right, 0.001f)
        val cellWidth = geometry.total.width / 3f
        cells.forEachIndexed { index, cell ->
            assertEquals(cellWidth, cell.width, 0.001f)
            assertEquals(geometry.total.height, cell.height, 0.001f)
            if (index > 0) assertEquals(cells[index - 1].right, cell.left, 0.001f)
        }
        assertEquals(0, SuggestionStrip.slotIndexAt(geometry, geometry.total.left, 10f))
        assertEquals(0, SuggestionStrip.slotIndexAt(geometry, geometry.total.left + cellWidth - 0.01f, 10f))
        assertEquals(1, SuggestionStrip.slotIndexAt(geometry, geometry.total.left + cellWidth, 10f))
        assertEquals(1, SuggestionStrip.slotIndexAt(geometry, geometry.total.left + 2f * cellWidth - 0.01f, 10f))
        assertEquals(2, SuggestionStrip.slotIndexAt(geometry, geometry.total.left + 2f * cellWidth, 10f))
        assertEquals(2, SuggestionStrip.slotIndexAt(geometry, geometry.total.right - 0.01f, 10f))
        assertNull(SuggestionStrip.slotIndexAt(geometry, geometry.total.right, 10f))
        assertNull(SuggestionStrip.slotIndexAt(geometry, geometry.total.left + 1f, -1f))
        assertNull(SuggestionStrip.slotIndexAt(geometry, geometry.total.left + 1f, geometry.total.bottom))
    }

    @Test
    fun suggestionStripContentShowsNoticeOnlyWithoutPackAndWithoutChips() {
        assertEquals(SuggestionStripContent.EMPTY, SuggestionStrip.content(0, hasDictionary = true))
        assertEquals(SuggestionStripContent.NO_DICTIONARY, SuggestionStrip.content(0, hasDictionary = false))
        assertEquals(SuggestionStripContent.CHIPS, SuggestionStrip.content(2, hasDictionary = true))
        assertEquals(SuggestionStripContent.CHIPS, SuggestionStrip.content(2, hasDictionary = false))
        assertEquals("Ajustes", KeyboardLayout.LABEL_SETTINGS)
        assertEquals("Intro", KeyboardLayout.LABEL_ENTER)
        assertEquals("Sin diccionario", KeyboardLayout.LABEL_NO_DICTIONARY)
    }

    @Test
    fun suggestionStripSlotIndexMatchesSlotRectsAtBoundaries() {
        val widths = (1..50).map { it.toFloat() } +
            listOf(100f, 333f, 391f, 1000f, 1080f, 1280f)
        for (w in widths) {
            val geometry = SuggestionStrip.geometry(w, 126f)
            val cells = SuggestionStrip.slotRects(geometry)
            assertEquals("w=$w", 3, cells.size)
            val midY = geometry.total.centerY
            for (i in 0..2) {
                assertEquals(
                    "w=$w left[$i]",
                    i,
                    SuggestionStrip.slotIndexAt(geometry, cells[i].left, midY),
                )
                val atRight = SuggestionStrip.slotIndexAt(geometry, cells[i].right, midY)
                val expected = when {
                    i < 2 -> i + 1
                    cells[2].right >= geometry.total.right -> null
                    else -> 2
                }
                assertEquals("w=$w right[$i]", expected, atRight)
                val justBefore = SuggestionStrip.slotIndexAt(geometry, Math.nextDown(cells[i].left), midY)
                if (i > 0) {
                    assertEquals("w=$w before[$i]", i - 1, justBefore)
                } else {
                    assertNull("w=$w before[0]", justBefore)
                }
            }
            assertNull(SuggestionStrip.slotIndexAt(geometry, geometry.total.right, midY))
        }
    }

    @Test
    fun suggestionStripSlotsAreEqualAtCommonWidths() {
        val metrics = testMetrics
        val geometry = SuggestionStrip.geometry(1080f, metrics.stripHeight)
        assertEquals(metrics.stripHeight, geometry.total.height, 0.001f)
        assertEquals(1080f, geometry.total.width, 0.001f)
        val cells = SuggestionStrip.slotRects(geometry)
        assertEquals(3, cells.size)
        assertEquals(360f, cells[0].width, 0.001f)
        assertEquals(360f, cells[1].left, 0.001f)
        assertEquals(720f, cells[2].left, 0.001f)
        assertTrue(cells.all { it.left >= geometry.total.left && it.right <= geometry.total.right + 0.001f })
        assertEquals(geometry.total.right, cells.last().right, 0.01f)
    }

    @Test
    fun suggestionStripSlotsHandleNarrowAndZeroWidth() {
        val geometry = SuggestionStrip.geometry(100f, 126f)
        assertEquals(100f, geometry.total.width, 0.001f)
        val cells = SuggestionStrip.slotRects(geometry)
        assertEquals(3, cells.size)
        assertEquals(0f, cells.first().left, 0.001f)
        assertEquals(100f, cells.last().right, 0.01f)
        assertEquals(0, SuggestionStrip.slotIndexAt(geometry, 1f, 10f))
        assertEquals(1, SuggestionStrip.slotIndexAt(geometry, 50f, 10f))
        assertEquals(2, SuggestionStrip.slotIndexAt(geometry, 99f, 10f))
        val zeroWidth = SuggestionStrip.geometry(0f, 126f)
        assertEquals(0f, zeroWidth.total.width, 0.001f)
        assertTrue(SuggestionStrip.slotRects(zeroWidth).isEmpty())
        assertNull(SuggestionStrip.slotIndexAt(zeroWidth, 0f, 0f))
        val zeroHeight = SuggestionStrip.geometry(100f, 0f)
        assertTrue(SuggestionStrip.slotRects(zeroHeight).isEmpty())
        assertNull(SuggestionStrip.slotIndexAt(zeroHeight, 10f, 0f))
        val negative = SuggestionStrip.geometry(-10f, -5f)
        assertEquals(0f, negative.total.width, 0.001f)
        assertEquals(0f, negative.total.height, 0.001f)
        assertTrue(SuggestionStrip.slotRects(negative).isEmpty())
        assertNull(SuggestionStrip.slotIndexAt(negative, 0f, 0f))
    }

    private fun stripChip(text: String, kind: SuggestionKind = SuggestionKind.CORRECTION) =
        SuggestionChip(text, kind)

    private val menuOnly = listOf(WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"))

    private fun assertNoLoneSurrogates(text: String) {
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (Character.isHighSurrogate(c)) {
                assertTrue(i + 1 < text.length && Character.isLowSurrogate(text[i + 1]))
                i += 2
            } else {
                assertFalse(Character.isLowSurrogate(c))
                i += 1
            }
        }
    }

    @Test
    fun stripSlotsWithoutUnknownWordMirrorPlaceInSlotsAcrossLayoutsAndDensities() {
        val chipSets = listOf(
            emptyList(),
            listOf(stripChip("uno", SuggestionKind.CORRECTION)),
            listOf(stripChip("uno", SuggestionKind.SPLIT), stripChip("dos", SuggestionKind.PREFIX)),
            listOf(
                stripChip("uno", SuggestionKind.CORRECTION),
                stripChip("dos", SuggestionKind.SPLIT),
                stripChip("tres", SuggestionKind.PREFIX),
            ),
            listOf(
                stripChip("nw1", SuggestionKind.NEXT_WORD),
                stripChip("add", SuggestionKind.ADD_WORD),
                stripChip("p1", SuggestionKind.PREFIX),
            ),
        )
        val layouts = listOf(
            LayoutRegistry.QWERTY_ES,
            LayoutRegistry.QWERTY_EN,
            LayoutRegistry.JCYUKEN,
        )
        val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
        // A known word is modelled as an empty unknown state and must be a no-op.
        val known = UnknownWordState("conocida", emptyList())
        for (layout in layouts) {
            for (density in densities) {
                val metrics = BloodKeyboardMetrics.toMetrics(density)
                assertTrue(metrics.stripHeight > 0f)
                assertTrue(KeyboardLayout.desiredHeight(metrics, layout) > 0)
                for (chips in chipSets) {
                    val expected = SuggestionPolicy.placeInSlots(chips).map {
                        if (it == null) SuggestionSlot.Empty else SuggestionSlot.Chip(it)
                    }
                    assertEquals(SuggestionStrip.SLOT_COUNT, expected.size)
                    assertEquals(expected, stripSlots(chips, null))
                    assertEquals(expected, stripSlots(chips, known))
                    assertTrue(stripSlots(chips, known).none { it is SuggestionSlot.UnknownWord })
                }
            }
        }
    }

    @Test
    fun stripSlotsWithUnknownWordKeepIndicatorLeftAndTwoQuickChips() {
        val unknown = UnknownWordState("palabra", menuOnly)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Empty,
                SuggestionSlot.Empty,
            ),
            stripSlots(emptyList(), unknown),
        )
        val c0 = stripChip("cor", SuggestionKind.CORRECTION)
        val c1 = stripChip("pre", SuggestionKind.PREFIX)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Empty,
            ),
            stripSlots(listOf(c0), unknown),
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c1),
            ),
            stripSlots(listOf(c0, c1), unknown),
        )
        // ADD_WORD fills a free slot but never displaces engine chips.
        val add = stripChip("palabra", SuggestionKind.ADD_WORD)
        val extra = stripChip("extra", SuggestionKind.SPLIT)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c1),
            ),
            stripSlots(listOf(add, c0, c1, extra), unknown),
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(add),
            ),
            stripSlots(listOf(add, c0), unknown),
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            stripSlots(listOf(add), unknown),
        )
        // Three quick chips show only two; duplicate texts are collapsed.
        val dup = stripChip("cor", SuggestionKind.SPLIT)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c1),
            ),
            stripSlots(listOf(c0, dup, c1, extra), unknown),
        )
        // A NEXT_WORD second chip lands right because the left slot is taken.
        val next = stripChip("siguiente", SuggestionKind.NEXT_WORD)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(next),
            ),
            stripSlots(listOf(c0, next), unknown),
        )
        // A 32-scalar word is kept complete in the model; the view picks the width budget.
        val emoji = "\uD83D\uDE00"
        val longWord = "\u00f1".repeat(16) + emoji.repeat(16)
        assertEquals(32, longWord.codePointCount(0, longWord.length))
        val longSlots = stripSlots(emptyList(), UnknownWordState(longWord, menuOnly))
        assertEquals(SuggestionSlot.UnknownWord(longWord), longSlots[0])
    }

    @Test
    fun stripSlotsWithUnknownWordShowsAddWordOnlyInAFreeSlot() {
        val unknown = UnknownWordState("palabra", menuOnly)
        val add = stripChip("palabra", SuggestionKind.ADD_WORD)
        val c0 = stripChip("cor", SuggestionKind.CORRECTION)
        val c1 = stripChip("pre", SuggestionKind.PREFIX)
        val c2 = stripChip("otra", SuggestionKind.PREFIX)
        // No engine chips: the add chip is the only quick chip and sits centre.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            stripSlots(listOf(add), unknown),
        )
        // One engine chip keeps centre and the add chip fills the free right slot.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(add),
            ),
            stripSlots(listOf(c0, add), unknown),
        )
        // Two engine chips leave no room: ADD_WORD never displaces candidates.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c1),
            ),
            stripSlots(listOf(c0, c1, add), unknown),
        )
        // Three engine chips neither show ADD_WORD nor displace the first two.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c1),
            ),
            stripSlots(listOf(c0, c1, c2, add), unknown),
        )
        // Gated callers omit the ADD_WORD chip, so the strip stays without it.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Empty,
            ),
            stripSlots(listOf(c0), unknown),
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Empty,
                SuggestionSlot.Empty,
            ),
            stripSlots(emptyList(), unknown),
        )
        assertEquals("+ A\u00f1adir \u00abpalabra\u00bb", SuggestionPolicy.chipLabel(add))
    }

    @Test
    fun unknownWordIndicatorShowsOnFullStripWithoutChangingOrderOrAddWordRules() {
        val unknown = UnknownWordState("palabra", menuOnly)
        val c = stripChip("cor", SuggestionKind.CORRECTION)
        val s = stripChip("part", SuggestionKind.SPLIT)
        val p = stripChip("pre", SuggestionKind.PREFIX)
        val add = stripChip("palabra", SuggestionKind.ADD_WORD)
        // Full strip: the unknown-word slot is the only menu affordance left, ADD has no room.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c),
                SuggestionSlot.Chip(s),
            ),
            stripSlots(listOf(c, s, add), unknown),
        )
        // Three engine chips keep the first two in C > S order and still show the indicator.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c),
                SuggestionSlot.Chip(s),
            ),
            stripSlots(listOf(c, s, p, add), unknown),
        )
        assertEquals(3, SuggestionPolicy.MAX_SUGGESTIONS)
        assertEquals(3, SuggestionStrip.SLOT_COUNT)
        assertEquals("cor", SuggestionPolicy.chipLabel(c))
        assertEquals("part", SuggestionPolicy.chipLabel(s))
        assertEquals("+ A\u00f1adir \u00abpalabra\u00bb", SuggestionPolicy.chipLabel(add))
        // Non-full strip keeps the existing free-slot ADD_WORD placement untouched.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(c),
                SuggestionSlot.Chip(add),
            ),
            stripSlots(listOf(c, add), unknown),
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            stripSlots(listOf(add), unknown),
        )
        // Without an unknown word there is no indicator and placeInSlots order is unchanged.
        val expected = SuggestionPolicy.placeInSlots(listOf(c, s, p)).map {
            if (it == null) SuggestionSlot.Empty else SuggestionSlot.Chip(it)
        }
        val noUnknown = stripSlots(listOf(c, s, p), null)
        assertEquals(expected, noUnknown)
        assertEquals(listOf(s, c, p), noUnknown.filterIsInstance<SuggestionSlot.Chip>().map { it.chip })
        assertTrue(noUnknown.none { it is SuggestionSlot.UnknownWord })
        // An inactive/empty-menu unknown state never renders the indicator.
        val inactive = UnknownWordState("palabra", emptyList())
        assertEquals(expected, stripSlots(listOf(c, s, p), inactive))
        assertTrue(stripSlots(listOf(c, s, p), inactive).none { it is SuggestionSlot.UnknownWord })
    }

    @Test
    fun visibleStripSlotsGatesSuggestionsAndDelegatesToStripSlots() {
        val unknown = UnknownWordState("palabra", menuOnly)
        val add = stripChip("palabra", SuggestionKind.ADD_WORD)
        val c0 = stripChip("uno", SuggestionKind.CORRECTION)
        val c1 = stripChip("dos", SuggestionKind.SPLIT)
        val c2 = stripChip("tres", SuggestionKind.PREFIX)
        val c3 = stripChip("cuatro", SuggestionKind.NEXT_WORD)
        val chipSets = listOf(
            emptyList(),
            listOf(add),
            listOf(c0),
            listOf(c0, add),
            listOf(c0, c1),
            listOf(c0, c1, c2),
            listOf(c0, c1, c2, c3),
            listOf(add, c0, c1),
        )
        for (chips in chipSets) {
            // With suggestions on it is exactly the rendered strip predicate.
            assertEquals(stripSlots(chips, null), visibleStripSlots(chips, null, suggestionsEnabled = true))
            assertEquals(stripSlots(chips, unknown), visibleStripSlots(chips, unknown, suggestionsEnabled = true))
        }
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("palabra"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            visibleStripSlots(listOf(add), unknown, suggestionsEnabled = true),
        )
        assertEquals(
            listOf(
                SuggestionSlot.Chip(c1),
                SuggestionSlot.Chip(c0),
                SuggestionSlot.Chip(c2),
            ),
            visibleStripSlots(listOf(c0, c1, c2, c3), null, suggestionsEnabled = true),
        )
        assertEquals(
            listOf(SuggestionSlot.Empty, SuggestionSlot.Empty, SuggestionSlot.Empty),
            visibleStripSlots(emptyList(), null, suggestionsEnabled = false),
        )
        // Gating wins over any chip or unknown-word state: the strip shows nothing.
        for (chips in chipSets) {
            assertEquals(
                listOf(SuggestionSlot.Empty, SuggestionSlot.Empty, SuggestionSlot.Empty),
                visibleStripSlots(chips, null, suggestionsEnabled = false),
            )
            assertEquals(
                listOf(SuggestionSlot.Empty, SuggestionSlot.Empty, SuggestionSlot.Empty),
                visibleStripSlots(chips, unknown, suggestionsEnabled = false),
            )
        }
    }

    @Test
    fun stripTouchTargetResolvesUnknownWordAndChipsAtExtremeWidths() {
        val unknown = UnknownWordState("desconocida", menuOnly)
        val c0 = stripChip("cor", SuggestionKind.CORRECTION)
        val c1 = stripChip("pre", SuggestionKind.PREFIX)
        val slots = stripSlots(listOf(c0, c1), unknown)
        val expectedByIndex = listOf(
            SuggestionTouchTarget.UnknownWord("desconocida"),
            SuggestionTouchTarget.Chip(c0),
            SuggestionTouchTarget.Chip(c1),
        )
        for (density in listOf(1f, 2.625f)) {
            val stripHeight = BloodKeyboardMetrics.STRIP_HEIGHT_DP * density
            for (widthDp in listOf(320f, 412f)) {
                val geometry = SuggestionStrip.geometry(widthDp * density, stripHeight)
                val cells = SuggestionStrip.slotRects(geometry)
                assertEquals(SuggestionStrip.SLOT_COUNT, cells.size)
                val y = geometry.total.centerY
                for (i in 0..2) {
                    assertEquals(i, SuggestionStrip.slotIndexAt(geometry, cells[i].left, y))
                    assertEquals(
                        expectedByIndex[i],
                        stripTouchTargetAt(geometry, slots, cells[i].left, y),
                    )
                    assertEquals(
                        expectedByIndex[i],
                        stripTouchTargetAt(geometry, slots, cells[i].centerX, y),
                    )
                    assertEquals(
                        expectedByIndex[i],
                        stripTouchTargetAt(
                            geometry,
                            slots,
                            cells[i].right - 0.01f,
                            cells[i].bottom - 0.01f,
                        ),
                    )
                }
                assertNull(stripTouchTargetAt(geometry, slots, geometry.total.right, y))
                assertNull(stripTouchTargetAt(geometry, slots, cells[0].centerX, geometry.total.bottom))
            }
        }
        // Very narrow strips still map index 0 to the unknown-word target.
        val narrow = SuggestionStrip.geometry(24f, 48f)
        assertEquals(
            SuggestionTouchTarget.UnknownWord("desconocida"),
            stripTouchTargetAt(narrow, slots, 1f, 10f),
        )
        // Empty slots resolve to null.
        val emptySlots = stripSlots(emptyList(), unknown)
        val wide = SuggestionStrip.geometry(1000f, 126f)
        assertEquals(
            SuggestionTouchTarget.UnknownWord("desconocida"),
            stripTouchTargetAt(wide, emptySlots, 10f, 10f),
        )
        assertNull(stripTouchTargetAt(wide, emptySlots, 400f, 10f))
        assertNull(stripTouchTargetAt(wide, emptySlots, 800f, 10f))
    }

    @Test
    fun wordMenuPanelStaysInsideViewWithClampedAnchorAndNoInvertedRects() {
        val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
        val viewDps = listOf(320f to 480f, 412f to 700f, 768f to 1024f, 1080f to 1920f)
        for (density in densities) {
            val metrics = BloodKeyboardMetrics.toMetrics(density)
            for ((widthDp, heightDp) in viewDps) {
                val width = widthDp * density
                val height = heightDp * density
                val margin = WordMenuGeometry.MARGIN_DP * density
                val strip = SuggestionStrip.geometry(width, metrics.stripHeight)
                val stripCells = SuggestionStrip.slotRects(strip)
                val anchor = stripCells[0]
                val slots = stripSlots(listOf(stripChip("cor")), UnknownWordState("palabra", menuOnly))
                assertTrue(slots[0] is SuggestionSlot.UnknownWord)
                assertTrue(anchor.contains(anchor.centerX, anchor.centerY))
                for (itemCount in listOf(0, 1, 4, 12)) {
                    for (scroll in listOf(-50f, 0f, 120f, 100000f)) {
                        val layout = WordMenuGeometry.layout(
                            anchor,
                            itemCount,
                            width,
                            height,
                            density,
                            scroll,
                        )
                        assertTrue(layout.panel.width >= 0f && layout.panel.height >= 0f)
                        assertTrue(layout.panel.left >= -0.001f && layout.panel.top >= -0.001f)
                        assertTrue(layout.panel.right <= width + 0.001f)
                        assertTrue(layout.panel.bottom <= height + 0.001f)
                        assertTrue(layout.panel.left >= margin - 0.001f)
                        assertTrue(layout.panel.right <= width - margin + 0.001f)
                        assertTrue(layout.panel.top >= margin - 0.001f)
                        assertTrue(layout.panel.bottom <= height - margin + 0.001f)
                        assertTrue(layout.maxScroll >= 0f)
                        assertEquals(
                            WordMenuGeometry.clampScroll(scroll, layout.maxScroll),
                            layout.scrollOffset,
                            0.001f,
                        )
                        assertTrue(layout.scrollOffset >= 0f)
                        assertTrue(layout.scrollOffset <= layout.maxScroll + 0.001f)
                        assertEquals(itemCount, layout.totalItems)
                        assertEquals(itemCount, layout.itemCount)
                        assertTrue(layout.title.width >= 0f && layout.title.height >= 0f)
                        assertTrue(layout.title.left >= layout.panel.left - 0.001f)
                        assertTrue(layout.title.right <= layout.panel.right + 0.001f)
                        assertTrue(layout.title.top >= layout.panel.top - 0.001f)
                        assertTrue(layout.title.bottom <= layout.panel.bottom + 0.001f)
                        assertTrue(layout.viewport.width >= 0f && layout.viewport.height >= 0f)
                        assertTrue(layout.viewport.left >= layout.panel.left - 0.001f)
                        assertTrue(layout.viewport.right <= layout.panel.right + 0.001f)
                        assertTrue(layout.viewport.top >= layout.title.bottom - 0.001f)
                        assertTrue(layout.viewport.bottom <= layout.panel.bottom + 0.001f)
                        // At most one partial row beyond the fully visible capacity at each edge.
                        assertTrue(layout.rows.size <= layout.maxVisibleRows + 1)
                        for (i in layout.rows.indices) {
                            val row = layout.rows[i]
                            assertTrue(row.width >= 0f && row.height > 0f)
                            assertTrue(row.left >= layout.viewport.left - 0.001f)
                            assertTrue(row.right <= layout.viewport.right + 0.001f)
                            assertTrue(row.bottom > layout.viewport.top + 0.001f)
                            assertTrue(row.top < layout.viewport.bottom - 0.001f)
                            if (i > 0) {
                                assertFalse(rectsOverlap(row, layout.rows[i - 1]))
                                assertEquals(
                                    layout.rowPitch,
                                    row.top - layout.rows[i - 1].top,
                                    0.02f,
                                )
                            }
                        }
                        if (layout.rows.isNotEmpty()) {
                            assertEquals(
                                layout.rows.size,
                                layout.visibleRange.last - layout.visibleRange.first + 1,
                            )
                            assertTrue(layout.visibleRange.first >= 0)
                            assertTrue(layout.visibleRange.last < itemCount)
                            assertEquals(
                                WordMenuGeometry.ROW_HEIGHT_DP * density,
                                layout.rows[0].height,
                                0.02f,
                            )
                            assertEquals(
                                layout.rows[0].height + WordMenuGeometry.GAP_DP * density,
                                layout.rowPitch,
                                0.02f,
                            )
                            assertTrue(
                                layout.rows.all {
                                    abs(it.height - layout.rows[0].height) <= 0.02f
                                },
                            )
                            // Strip sits at the top, so a panel that fits below opens over the keys.
                            if (anchor.bottom + WordMenuGeometry.ANCHOR_GAP_DP * density +
                                layout.panel.height <= height - margin + 0.001f
                            ) {
                                assertEquals(
                                    anchor.bottom + WordMenuGeometry.ANCHOR_GAP_DP * density,
                                    layout.panel.top,
                                    0.01f,
                                )
                            }
                        } else {
                            assertEquals(IntRange.EMPTY, layout.visibleRange)
                        }
                    }
                }
                // Horizontally anchored to the strip slot and clamped at both edges.
                val six = WordMenuGeometry.layout(anchor, 6, width, height, density)
                assertTrue(
                    abs(six.panel.centerX - anchor.centerX) <= 0.01f ||
                        abs(six.panel.left - margin) <= 0.01f,
                )
                val leftEdge = KeyRect(0f, 0f, 10f, metrics.stripHeight)
                val fromLeft = WordMenuGeometry.layout(leftEdge, 6, width, height, density)
                assertEquals(margin, fromLeft.panel.left, 0.01f)
                val rightEdge = KeyRect(width - 10f, 0f, width, metrics.stripHeight)
                val fromRight = WordMenuGeometry.layout(rightEdge, 6, width, height, density)
                assertEquals(width - margin, fromRight.panel.right, 0.01f)
            }
        }
        // Tiny views degrade without inverted rects.
        for (height in listOf(0f, 1f, 12f, 40f)) {
            val layout = WordMenuGeometry.layout(KeyRect(0f, 0f, 100f, 20f), 10, 100f, height, 2f)
            assertTrue(layout.panel.width >= 0f && layout.panel.height >= 0f)
            assertTrue(layout.title.width >= 0f && layout.title.height >= 0f)
            assertTrue(layout.viewport.width >= 0f && layout.viewport.height >= 0f)
            assertTrue(layout.rows.all { it.width >= 0f && it.height >= 0f })
            assertTrue(layout.panel.top >= -0.001f)
            assertTrue(layout.panel.bottom <= height + 0.001f)
            assertTrue(
                layout.rows.all {
                    it.bottom > layout.viewport.top + 0.001f &&
                        it.top < layout.viewport.bottom - 0.001f
                },
            )
        }
    }

    @Test
    fun wordMenuScrollCoversAllItemsAndHitTestsRowsWithinTheViewport() {
        val density = 2.625f
        val width = 412f * density
        val height = 700f * density
        val anchor = SuggestionStrip.slotRects(SuggestionStrip.geometry(width, 48f * density)).first()
        val itemCount = 40
        val first = WordMenuGeometry.layout(anchor, itemCount, width, height, density)
        assertTrue(first.maxVisibleRows > 0)
        assertEquals(itemCount, first.totalItems)
        assertEquals(itemCount, first.itemCount)
        assertTrue(first.maxScroll > 0f)
        assertEquals(0f, first.scrollOffset, 0.001f)
        assertEquals(0, first.visibleRange.first)
        assertTrue(first.rows.isNotEmpty())

        // Every row is reachable by scrolling in steps no larger than the viewport pitch
        // window; the offset never leaves 0..maxScroll.
        val seen = BooleanArray(itemCount)
        val step = first.rowPitch
        var offset = 0f
        while (offset < first.maxScroll) {
            val layout = WordMenuGeometry.layout(anchor, itemCount, width, height, density, offset)
            assertEquals(offset, layout.scrollOffset, 0.001f)
            assertEquals(first.maxVisibleRows, layout.maxVisibleRows)
            assertEquals(first.maxScroll, layout.maxScroll, 0.001f)
            val range = layout.visibleRange
            assertTrue(range.first >= 0)
            assertTrue(range.last < itemCount)
            assertEquals(layout.rows.size, range.last - range.first + 1)
            layout.rows.forEachIndexed { i, row ->
                val index = range.first + i
                val intersectionTop = maxOf(row.top, layout.viewport.top)
                val intersectionBottom = minOf(row.bottom, layout.viewport.bottom)
                val midY = (intersectionTop + intersectionBottom) / 2f
                assertEquals(index, WordMenuGeometry.itemIndexAt(layout, row.centerX, midY))
                assertEquals(index, WordMenuGeometry.itemIndexAt(layout, row.left, midY))
                assertEquals(
                    index,
                    WordMenuGeometry.itemIndexAt(layout, row.right - 0.01f, midY),
                )
                assertNull(WordMenuGeometry.itemIndexAt(layout, row.right, midY))
                // A row center scrolled outside the viewport is not tappable.
                val centerInside = layout.viewport.contains(row.centerX, row.centerY)
                if (centerInside) {
                    assertEquals(index, WordMenuGeometry.itemIndexAt(layout, row.centerX, row.centerY))
                } else {
                    assertNull(WordMenuGeometry.itemIndexAt(layout, row.centerX, row.centerY))
                }
                seen[index] = true
            }
            // Title, gaps and outside points are never rows.
            assertNull(
                WordMenuGeometry.itemIndexAt(
                    layout,
                    layout.title.centerX,
                    layout.title.centerY,
                ),
            )
            if (layout.rows.size > 1) {
                val gapY = (layout.rows[0].bottom + layout.rows[1].top) / 2f
                if (layout.viewport.contains(layout.rows[0].centerX, gapY)) {
                    assertNull(WordMenuGeometry.itemIndexAt(layout, layout.rows[0].centerX, gapY))
                }
            }
            val titleGapY = (layout.title.bottom + layout.viewport.top) / 2f
            assertNull(WordMenuGeometry.itemIndexAt(layout, layout.title.centerX, titleGapY))
            // Inside the panel keeps it open (outside tap closes); outside never hits.
            assertTrue(WordMenuGeometry.contains(layout, layout.panel.centerX, layout.panel.centerY))
            assertTrue(WordMenuGeometry.contains(layout, layout.title.centerX, layout.title.centerY))
            assertFalse(
                WordMenuGeometry.contains(layout, layout.panel.left - 1f, layout.panel.centerY),
            )
            assertFalse(
                WordMenuGeometry.contains(layout, layout.panel.centerX, layout.panel.bottom),
            )
            assertFalse(WordMenuGeometry.contains(layout, width - 0.5f, height - 0.5f))
            assertNull(
                WordMenuGeometry.itemIndexAt(layout, layout.panel.left - 1f, layout.panel.centerY),
            )
            offset += step
        }
        val end = WordMenuGeometry.layout(anchor, itemCount, width, height, density, first.maxScroll)
        assertEquals(first.maxScroll, end.scrollOffset, 0.001f)
        assertTrue(end.visibleRange.contains(itemCount - 1))
        end.visibleRange.forEach { seen[it] = true }
        assertTrue(seen.all { it })

        // Negative offsets clamp to the top and huge offsets clamp to the last window.
        val top = WordMenuGeometry.layout(anchor, itemCount, width, height, density, 0f)
        val negative = WordMenuGeometry.layout(anchor, itemCount, width, height, density, -7f)
        assertEquals(0f, negative.scrollOffset, 0.001f)
        assertEquals(top.visibleRange, negative.visibleRange)
        val bottom = WordMenuGeometry.layout(
            anchor,
            itemCount,
            width,
            height,
            density,
            first.maxScroll,
        )
        assertEquals(first.maxScroll, bottom.scrollOffset, 0.001f)
        val huge = WordMenuGeometry.layout(anchor, itemCount, width, height, density, 100000f)
        assertEquals(first.maxScroll, huge.scrollOffset, 0.001f)
        assertEquals(bottom.visibleRange, huge.visibleRange)
        assertTrue(bottom.visibleRange.contains(itemCount - 2))
        assertTrue(bottom.visibleRange.contains(itemCount - 1))
        bottom.rows.forEachIndexed { i, row ->
            val index = bottom.visibleRange.first + i
            val midY = (maxOf(row.top, bottom.viewport.top) + minOf(row.bottom, bottom.viewport.bottom)) / 2f
            assertEquals(index, WordMenuGeometry.itemIndexAt(bottom, row.centerX, midY))
        }

        // Every item fits: no scroll at all.
        val single = WordMenuGeometry.layout(anchor, 3, width, height, density)
        assertEquals(0f, single.maxScroll, 0.001f)
        assertEquals(0f, single.scrollOffset, 0.001f)
        assertEquals(0..2, single.visibleRange)
        val clampedSingle = WordMenuGeometry.layout(anchor, 3, width, height, density, 500f)
        assertEquals(0f, clampedSingle.scrollOffset, 0.001f)
        assertEquals(0..2, clampedSingle.visibleRange)
    }

    @Test
    fun stripUnknownWordKeepsDesiredHeightAndKeyLayoutUnchanged() {
        val layouts = listOf(
            LayoutRegistry.QWERTY_ES,
            LayoutRegistry.QWERTY_EN,
            LayoutRegistry.JCYUKEN,
        )
        val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
        val unknown = UnknownWordState(
            "desconocida",
            listOf(
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor", "cor"),
                WordMenuItem(WordMenuItemKind.ADD_WORD, "desconocida", "anadir"),
                WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"),
            ),
        )
        val chips = listOf(
            stripChip("cor", SuggestionKind.CORRECTION),
            stripChip("desconocida", SuggestionKind.ADD_WORD),
        )
        for (layoutId in layouts) {
            for (density in densities) {
                val metrics = BloodKeyboardMetrics.toMetrics(density)
                val width = 412f * density
                val beforeHeight = KeyboardLayout.desiredHeight(metrics, layoutId, true)
                val beforeKeys = KeyboardLayout.keyboardLayout(
                    Layer.LETTERS, width, beforeHeight.toFloat(), 0f, metrics, 1, layoutId, true,
                )
                val slots = stripSlots(chips, unknown)
                assertEquals(SuggestionSlot.UnknownWord("desconocida"), slots[0])
                val afterHeight = KeyboardLayout.desiredHeight(metrics, layoutId, true)
                val afterKeys = KeyboardLayout.keyboardLayout(
                    Layer.LETTERS, width, afterHeight.toFloat(), 0f, metrics, 1, layoutId, true,
                )
                assertEquals(beforeHeight, afterHeight)
                assertEquals(beforeKeys, afterKeys)
                val rowCount = KeyboardLayout.rows(Layer.LETTERS, 1, layoutId, true).size
                assertEquals(
                    (metrics.stripHeight + metrics.paddingTop +
                        rowCount * metrics.rowHeight + (rowCount - 1) * metrics.gapY +
                        metrics.paddingBottom + 0.5f).toInt(),
                    afterHeight,
                )
                assertTrue(afterKeys.isNotEmpty())
                assertTrue(afterKeys.all { it.rect.top >= metrics.stripHeight - 0.001f })
            }
        }
    }

    @Test
    fun ellipsizeCodePointsTruncatesByScalarsWithoutSplittingSurrogates() {
        assertEquals("hola", ellipsizeCodePoints("hola", 4))
        assertEquals("hola", ellipsizeCodePoints("hola", 10))
        assertEquals("", ellipsizeCodePoints("hola", 0))
        assertEquals("", ellipsizeCodePoints("hola", -3))
        // Truncation keeps maxCodePoints - ellipsis scalars plus the ellipsis.
        assertEquals("abc\u2026", ellipsizeCodePoints("abcdef", 4))
        assertEquals("canci\u2026", ellipsizeCodePoints("canci\u00f3n", 6))
        // Budget for the ellipsis alone or less returns the ellipsis prefix.
        assertEquals("\u2026", ellipsizeCodePoints("abcdef", 1))
        assertEquals(".", ellipsizeCodePoints("abcdef", 1, "..."))
        assertEquals("..", ellipsizeCodePoints("abcdef", 2, "..."))
        // Surrogate pairs count as one scalar and are never cut in half.
        val emoji = "\uD83D\uDE00"
        val text = "ab${emoji}cd"
        assertEquals(text, ellipsizeCodePoints(text, 5))
        val truncated = ellipsizeCodePoints(text, 4)
        assertEquals("ab$emoji\u2026", truncated)
        assertEquals(4, truncated.codePointCount(0, truncated.length))
        assertNoLoneSurrogates(truncated)
        val two = ellipsizeCodePoints(emoji.repeat(3), 2)
        assertEquals("$emoji\u2026", two)
        assertEquals(2, two.codePointCount(0, two.length))
        assertNoLoneSurrogates(two)
        // 32-scalar word with enye, accents and emoji stays intact and truncates cleanly.
        val longWord = "\u00f1".repeat(16) + emoji.repeat(16)
        assertEquals(32, longWord.codePointCount(0, longWord.length))
        assertEquals(longWord, ellipsizeCodePoints(longWord, 32))
        val short = ellipsizeCodePoints(longWord, 8)
        assertEquals(8, short.codePointCount(0, short.length))
        assertEquals(7, short.dropLast(1).codePointCount(0, short.dropLast(1).length))
        assertTrue(short.endsWith("\u2026"))
        assertNoLoneSurrogates(short)
    }

    @Test
    fun isTopOneRecommendationOnlyMarksCentreEngineChips() {
        val recommendationKinds = listOf(
            SuggestionKind.CORRECTION,
            SuggestionKind.SPLIT,
            SuggestionKind.PREFIX,
            SuggestionKind.NEXT_WORD,
        )
        for (kind in recommendationKinds) {
            val chip = stripChip("sug", kind)
            // Without unknown word: centre chip from placeInSlots is recommended, sides are not.
            val single = stripSlots(listOf(chip), null)
            assertTrue(isTopOneRecommendation(single, SuggestionStrip.TOP_ONE_INDEX))
            assertFalse(isTopOneRecommendation(single, 0))
            assertFalse(isTopOneRecommendation(single, 2))
            val side = listOf(
                SuggestionSlot.Chip(chip),
                SuggestionSlot.Empty,
                SuggestionSlot.Chip(chip),
            )
            assertFalse(isTopOneRecommendation(side, 0))
            assertFalse(isTopOneRecommendation(side, SuggestionStrip.TOP_ONE_INDEX))
            assertFalse(isTopOneRecommendation(side, 2))
        }
        // Empty, unknown-word and ADD_WORD never qualify even at the centre.
        val empty = List(SuggestionStrip.SLOT_COUNT) { SuggestionSlot.Empty }
        for (index in -1..SuggestionStrip.SLOT_COUNT) {
            assertFalse(isTopOneRecommendation(empty, index))
        }
        val unknownCentre = listOf(
            SuggestionSlot.Empty,
            SuggestionSlot.UnknownWord("palabra"),
            SuggestionSlot.Empty,
        )
        assertFalse(isTopOneRecommendation(unknownCentre, SuggestionStrip.TOP_ONE_INDEX))
        val add = stripChip("palabra", SuggestionKind.ADD_WORD)
        assertFalse(
            isTopOneRecommendation(listOf(SuggestionSlot.Empty, SuggestionSlot.Chip(add), SuggestionSlot.Empty), 1),
        )
        // Strip slots with unknown word: indicator left, top engine chip centre, second right.
        val c0 = stripChip("cor", SuggestionKind.CORRECTION)
        val c1 = stripChip("pre", SuggestionKind.PREFIX)
        val unknown = UnknownWordState("palabra", menuOnly)
        val withUnknown = stripSlots(listOf(c0, c1), unknown)
        assertEquals(SuggestionSlot.UnknownWord("palabra"), withUnknown[0])
        assertFalse(isTopOneRecommendation(withUnknown, 0))
        assertTrue(isTopOneRecommendation(withUnknown, 1))
        assertFalse(isTopOneRecommendation(withUnknown, 2))
        // Unknown word plus only ADD_WORD: centre holds ADD_WORD and is not highlighted.
        val addOnly = stripSlots(listOf(add), unknown)
        assertEquals(SuggestionSlot.Chip(add), addOnly[1])
        assertFalse(isTopOneRecommendation(addOnly, 1))
        // Unknown word alone: no recommendation anywhere.
        val unknownOnly = stripSlots(emptyList(), unknown)
        for (index in 0 until SuggestionStrip.SLOT_COUNT) {
            assertFalse(isTopOneRecommendation(unknownOnly, index))
        }
        // Single NEXT_WORD goes centre and is recommended; a second one on the right is not.
        val nextA = stripChip("nw1", SuggestionKind.NEXT_WORD)
        val nextB = stripChip("nw2", SuggestionKind.NEXT_WORD)
        val nextSlots = stripSlots(listOf(nextA, nextB), null)
        assertTrue(isTopOneRecommendation(nextSlots, 1))
        assertFalse(isTopOneRecommendation(nextSlots, 2))
    }
}
