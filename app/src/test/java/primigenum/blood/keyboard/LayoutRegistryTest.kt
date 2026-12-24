package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutRegistryTest {

    private val metrics = KeyboardMetrics(
        rowHeight = 46f,
        stripHeight = 48f,
        paddingX = 6f,
        paddingTop = 8f,
        paddingBottom = 8f,
        gapX = 10f,
        gapY = 16f,
    )

    private fun key(layoutId: String, layer: Layer, id: String, symbolsPage: Int = 1): KeySpec =
        KeyboardLayout.rows(layer, symbolsPage, layoutId).flatten().first { it.id == id }

    @Test
    fun englishLayoutHasQwertyRowsAndLocalizedSpaceAndSwitch() {
        val spec = LayoutRegistry.spec(LayoutRegistry.QWERTY_EN)
        assertEquals("qwerty_en", spec.id)
        assertEquals("English", spec.spaceLabel)
        assertEquals("EN", spec.languageCode)
        val rows = KeyboardLayout.rows(Layer.LETTERS, layoutId = LayoutRegistry.QWERTY_EN)
        assertEquals(4, rows.size)
        assertEquals("qwertyuiop", rows[0].joinToString("") { it.label })
        assertEquals("asdfghjkl", rows[1].joinToString("") { it.label })
        assertEquals(9, rows[2].size)
        assertEquals(KeyAction.SHIFT, rows[2].first().action)
        assertEquals("zxcvbnm", rows[2].subList(1, 8).joinToString("") { it.label })
        assertEquals(KeyAction.DELETE, rows[2].last().action)
        val bottom = rows[3]
        assertEquals(listOf("?123", "EN", ",", " ", ".", "Enter"), bottom.map { it.label })
        assertEquals(
            listOf(
                KeyAction.LAYER,
                KeyAction.SWITCH_LANGUAGE,
                KeyAction.TEXT,
                KeyAction.TEXT,
                KeyAction.TEXT,
                KeyAction.ENTER,
            ),
            bottom.map { it.action },
        )
        assertEquals(listOf(1.5f, 0.9f, 1f, 5.0f, 1f, 1.6f), bottom.map { it.weight })
        assertTrue(rows.take(3).flatten().filter { it.isLetter }.all { it.alternatives.isEmpty() })

        val controller = KeyboardController()
        assertEquals("English", controller.labelFor(key(LayoutRegistry.QWERTY_EN, Layer.LETTERS, "space")))
        for (page in listOf(1, 2)) {
            assertEquals(
                "English",
                controller.labelFor(key(LayoutRegistry.QWERTY_EN, Layer.SYMBOLS, "space", page)),
            )
        }
        val switch = key(LayoutRegistry.QWERTY_EN, Layer.LETTERS, "switch_language")
        assertEquals(InputAction.SwitchLanguage, controller.tap(switch))
        assertEquals(Layer.LETTERS, controller.layer)
        assertEquals(LongPressAction.NONE, controller.longPressAction(switch))
        assertEquals(
            InputAction.Commit(" "),
            controller.tap(key(LayoutRegistry.QWERTY_EN, Layer.LETTERS, "space")),
        )
    }

    @Test
    fun russianLayoutUsesJcukenRowsWithYoLongPress() {
        val spec = LayoutRegistry.spec(LayoutRegistry.JCYUKEN)
        assertEquals("jcyuken", spec.id)
        assertEquals("Русский", spec.spaceLabel)
        assertEquals("RU", spec.languageCode)
        val rows = KeyboardLayout.rows(Layer.LETTERS, layoutId = LayoutRegistry.JCYUKEN)
        assertEquals(4, rows.size)
        assertEquals("йцукенгшщзхъ", rows[0].joinToString("") { it.label })
        assertEquals("фывапролджэ", rows[1].joinToString("") { it.label })
        assertEquals(11, rows[2].size)
        assertEquals(KeyAction.SHIFT, rows[2].first().action)
        assertEquals("ячсмитьбю", rows[2].subList(1, 10).joinToString("") { it.label })
        assertEquals(KeyAction.DELETE, rows[2].last().action)
        val bottom = rows[3]
        assertEquals(listOf("?123", "RU", ",", " ", ".", "Enter"), bottom.map { it.label })
        assertTrue(rows.take(3).flatten().filter { it.isLetter }.none { it.id == "letter_ё" })
        assertTrue(rows.take(3).flatten().filter { it.isLetter }.all { it.label.length == 1 })

        val controller = KeyboardController()
        assertEquals("Русский", controller.labelFor(key(LayoutRegistry.JCYUKEN, Layer.LETTERS, "space")))
        for (page in listOf(1, 2)) {
            assertEquals(
                "Русский",
                controller.labelFor(key(LayoutRegistry.JCYUKEN, Layer.SYMBOLS, "space", page)),
            )
        }
        val e = key(LayoutRegistry.JCYUKEN, Layer.LETTERS, "letter_е")
        assertEquals(listOf("ё"), e.alternatives)
        assertEquals(listOf("Ё"), e.alternativesUpper)
        assertEquals("е", controller.labelFor(e))
        assertEquals(InputAction.Commit("е"), controller.tap(e))

        controller.applyAutoCapitalize(true)
        assertEquals("Е", controller.labelFor(e))
        assertEquals(listOf("Ё"), controller.alternativesFor(e))
        assertEquals("Ё", controller.alternativeHint(e))
        assertEquals(InputAction.Commit("Ё"), controller.commitAlternative(e, 0))
        assertEquals(ShiftState.OFF, controller.shift)

        val switch = key(LayoutRegistry.JCYUKEN, Layer.LETTERS, "switch_language")
        assertEquals(InputAction.SwitchLanguage, controller.tap(switch))
        assertEquals("RU", controller.labelFor(switch))
    }

    @Test
    fun unknownLayoutFallsBackToSpanishQwerty() {
        assertEquals(LayoutRegistry.QWERTY_ES, LayoutRegistry.FALLBACK_ID)
        assertEquals(LayoutRegistry.QWERTY_ES, LayoutRegistry.resolveId("unknown"))
        assertEquals(LayoutRegistry.QWERTY_ES, LayoutRegistry.resolveId(null))
        assertEquals(LayoutRegistry.spec(LayoutRegistry.QWERTY_ES), LayoutRegistry.spec("unknown"))
        assertEquals(
            KeyboardLayout.rows(Layer.LETTERS),
            KeyboardLayout.rows(Layer.LETTERS, layoutId = "nope"),
        )
        assertEquals(
            KeyboardLayout.keyboardLayout(Layer.SYMBOLS, 1080f, 300f, 0f, metrics, symbolsPage = 2),
            KeyboardLayout.keyboardLayout(
                Layer.SYMBOLS, 1080f, 300f, 0f, metrics, symbolsPage = 2, layoutId = "nope",
            ),
        )
        assertEquals(
            KeyboardLayout.desiredHeight(metrics),
            KeyboardLayout.desiredHeight(metrics, "nope"),
        )
    }

    @Test
    fun everyLayoutKeepsFourRowsWithUniqueIdsSharedSymbolsAndSameHeight() {
        val layouts = listOf(LayoutRegistry.QWERTY_ES, LayoutRegistry.QWERTY_EN, LayoutRegistry.JCYUKEN)
        val expectedLetterCounts = mapOf(
            LayoutRegistry.QWERTY_ES to 35,
            LayoutRegistry.QWERTY_EN to 34,
            LayoutRegistry.JCYUKEN to 40,
        )
        for (id in layouts) {
            val rows = KeyboardLayout.rows(Layer.LETTERS, layoutId = id)
            assertEquals(4, rows.size)
            val keys = rows.flatten()
            assertEquals(expectedLetterCounts.getValue(id), keys.size)
            assertEquals(keys.size, keys.map { it.id }.toSet().size)
            val bottom = rows[3]
            assertEquals(6, bottom.size)
            val switch = bottom.single { it.id == "switch_language" }
            assertEquals(KeyAction.SWITCH_LANGUAGE, switch.action)
            assertEquals(LayoutRegistry.spec(id).languageCode, switch.label)
            val space = bottom.single { it.id == KeyboardController.KEY_SPACE }
            assertEquals(LayoutRegistry.spec(id).spaceLabel, space.displayLabel)
            val controller = KeyboardController()
            assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(space))
            assertTrue(controller.alternativesFor(space).isEmpty())
            assertEquals(KeyboardLayout.desiredHeight(metrics), KeyboardLayout.desiredHeight(metrics, id))

            val positioned = KeyboardLayout.keyboardLayout(Layer.LETTERS, 1080f, 300f, 0f, metrics, layoutId = id)
            assertEquals(keys.size, positioned.size)
            for (p in positioned) {
                val hit = KeyboardLayout.hitTest(positioned, p.rect.centerX, p.rect.centerY)
                assertEquals(p.key.id, hit?.key?.id)
                assertNull(KeyboardLayout.hitTest(positioned, p.rect.right + 0.5f, p.rect.centerY))
            }
        }
        val esPage1 = KeyboardLayout.rows(Layer.SYMBOLS, 1, LayoutRegistry.QWERTY_ES).flatten().map { it.id }
        val esPage2 = KeyboardLayout.rows(Layer.SYMBOLS, 2, LayoutRegistry.QWERTY_ES).flatten().map { it.id }
        for (id in layouts.drop(1)) {
            assertEquals(esPage1, KeyboardLayout.rows(Layer.SYMBOLS, 1, id).flatten().map { it.id })
            assertEquals(esPage2, KeyboardLayout.rows(Layer.SYMBOLS, 2, id).flatten().map { it.id })
        }
    }

    @Test
    fun hiddenLanguageKeyKeepsFiveBottomKeysWithWiderSpaceAndSameLabels() {
        data class Expected(val layoutId: String, val label: String, val count: Int)
        val layouts = listOf(
            Expected(LayoutRegistry.QWERTY_ES, "Español", 34),
            Expected(LayoutRegistry.QWERTY_EN, "English", 33),
            Expected(LayoutRegistry.JCYUKEN, "Русский", 39),
        )
        for (expected in layouts) {
            val rows = KeyboardLayout.rows(
                Layer.LETTERS,
                layoutId = expected.layoutId,
                showLanguageKey = false,
            )
            assertEquals(4, rows.size)
            val keys = rows.flatten()
            assertEquals(expected.count, keys.size)
            assertEquals(keys.size, keys.map { it.id }.toSet().size)
            assertTrue(keys.none { it.id == "switch_language" })
            val bottom = rows[3]
            assertEquals(listOf("layer", "comma", "space", "period", "enter"), bottom.map { it.id })
            assertEquals(listOf("?123", ",", " ", ".", "Enter"), bottom.map { it.label })
            assertEquals(
                listOf(
                    KeyAction.LAYER,
                    KeyAction.TEXT,
                    KeyAction.TEXT,
                    KeyAction.TEXT,
                    KeyAction.ENTER,
                ),
                bottom.map { it.action },
            )
            assertEquals(listOf(1.5f, 1.0f, 5.9f, 1.0f, 1.6f), bottom.map { it.weight })
            assertEquals(11f, bottom.sumOf { it.weight.toDouble() }.toFloat(), 0.0001f)
            val space = bottom.single { it.id == KeyboardController.KEY_SPACE }
            assertEquals(expected.label, space.displayLabel)
            val controller = KeyboardController()
            assertEquals(expected.label, controller.labelFor(space))
            assertEquals(InputAction.Commit(" "), controller.tap(space))
            assertEquals(LongPressAction.SWITCH_IME, controller.longPressAction(space))
            assertEquals(
                KeyboardLayout.desiredHeight(metrics, expected.layoutId),
                KeyboardLayout.desiredHeight(metrics, expected.layoutId, showLanguageKey = false),
            )

            val hiddenSpec = LayoutRegistry.spec(expected.layoutId, showLanguageKey = false)
            assertEquals(expected.layoutId, hiddenSpec.id)
            assertEquals(expected.label, hiddenSpec.spaceLabel)
            assertEquals(LayoutRegistry.spec(expected.layoutId).languageCode, hiddenSpec.languageCode)
            assertEquals(
                expected.layoutId,
                LayoutRegistry.resolveId(expected.layoutId, showLanguageKey = false),
            )
            assertEquals(
                LayoutRegistry.QWERTY_ES,
                LayoutRegistry.resolveId("nope", showLanguageKey = false),
            )

            val positioned = KeyboardLayout.keyboardLayout(
                Layer.LETTERS,
                1080f,
                300f,
                0f,
                metrics,
                layoutId = expected.layoutId,
                showLanguageKey = false,
            )
            assertEquals(keys.size, positioned.size)
            for (i in 1 until positioned.size) {
                val prev = positioned[i - 1].rect
                val cur = positioned[i].rect
                if (kotlin.math.abs(prev.top - cur.top) < 0.01f) {
                    assertTrue(prev.right <= cur.left + 0.001f)
                    assertTrue(kotlin.math.abs(prev.bottom - cur.bottom) < 0.001f)
                } else {
                    assertTrue(prev.bottom <= cur.top + 0.001f)
                }
            }
            for (p in positioned) {
                assertEquals(
                    p.key.id,
                    KeyboardLayout.hitTest(positioned, p.rect.left + 0.5f, p.rect.top + 0.5f)?.key?.id,
                )
                assertEquals(
                    p.key.id,
                    KeyboardLayout.hitTest(positioned, p.rect.right - 0.5f, p.rect.bottom - 0.5f)?.key?.id,
                )
            }
        }
        for (id in listOf(LayoutRegistry.QWERTY_ES, LayoutRegistry.QWERTY_EN, LayoutRegistry.JCYUKEN)) {
            for (page in listOf(1, 2)) {
                assertEquals(
                    KeyboardLayout.rows(Layer.SYMBOLS, page, id),
                    KeyboardLayout.rows(Layer.SYMBOLS, page, id, showLanguageKey = false),
                )
            }
            assertEquals(
                KeyboardLayout.rows(Layer.LETTERS, layoutId = id),
                KeyboardLayout.rows(Layer.LETTERS, layoutId = id, showLanguageKey = true),
            )
        }
    }
}
