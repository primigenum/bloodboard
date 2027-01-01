package primigenum.blood.keyboard

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardSettingsTest {

    @Test
    fun defaultsAreAutocorrectOffSuggestionsOnBloodThemeAndDropShape() {
        val defaults = KeyboardSettings()
        assertFalse(defaults.autocorrect)
        assertTrue(defaults.suggestions)
        assertEquals(KeyboardTheme.BLOOD, defaults.theme)
        assertEquals(KeyShape.DROP, defaults.keyShape)
        assertEquals(Currency.EUR, defaults.currency)
        assertEquals(defaults, KeyboardSettings.DEFAULT)
        assertEquals(KeyboardSettings.DEFAULT_AUTOCORRECT, false)
        assertEquals(KeyboardSettings.DEFAULT_SUGGESTIONS, true)
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.DEFAULT_THEME)
        assertEquals(KeyShape.DROP, KeyboardSettings.DEFAULT_KEY_SHAPE)
        assertEquals(KeyShape.DEFAULT, KeyShape.DROP)
        assertEquals(KeyboardSettings.DEFAULT_CURRENCY, Currency.EUR)
        assertEquals(Currency.DEFAULT, Currency.EUR)
    }

    @Test
    fun storageNamesAreStable() {
        assertEquals("bloodboard_settings", KeyboardSettings.PREFS_NAME)
        assertEquals("autocorrect", KeyboardSettings.KEY_AUTOCORRECT)
        assertEquals("suggestions", KeyboardSettings.KEY_SUGGESTIONS)
        assertEquals("theme", KeyboardSettings.KEY_THEME)
        assertEquals("key_shape", KeyboardSettings.KEY_KEY_SHAPE)
        assertEquals("currency", KeyboardSettings.KEY_CURRENCY)
        assertEquals("blood", KeyboardTheme.BLOOD.storageValue)
        assertEquals("classic", KeyboardTheme.CLASSIC.storageValue)
        assertEquals("drop", KeyShape.DROP.storageValue)
        assertEquals("square", KeyShape.SQUARE.storageValue)
        assertEquals("round", KeyShape.ROUND.storageValue)
    }

    @Test
    fun parseKeyShapeNormalizesAndRejectsUnknownValues() {
        assertEquals(KeyShape.DROP, KeyboardSettings.parseKeyShape("drop"))
        assertEquals(KeyShape.SQUARE, KeyboardSettings.parseKeyShape("square"))
        assertEquals(KeyShape.ROUND, KeyboardSettings.parseKeyShape("round"))
        assertEquals(KeyShape.ROUND, KeyboardSettings.parseKeyShape("  ROUND "))
        assertEquals(KeyShape.SQUARE, KeyboardSettings.parseKeyShape("Square"))
        assertEquals(KeyShape.DROP, KeyboardSettings.parseKeyShape(null))
        assertEquals(KeyShape.DROP, KeyboardSettings.parseKeyShape(""))
        assertEquals(KeyShape.DROP, KeyboardSettings.parseKeyShape("circle"))
        assertEquals(KeyShape.DROP, KeyboardSettings.parseKeyShape("gota"))
        for (shape in KeyShape.entries) {
            assertEquals(shape, KeyShape.fromStorage(shape.storageValue))
        }
        assertEquals(KeyShape.DEFAULT, KeyShape.fromStorage("unknown"))
    }

    @Test
    fun keyShapePreferenceAppliesToBothThemes() {
        for (theme in KeyboardTheme.entries) {
            for (shape in KeyShape.entries) {
                assertEquals(shape, KeyShape.forTheme(theme, shape))
            }
        }
        assertEquals(KeyShape.DROP, KeyShape.DEFAULT)
    }

    @Test
    fun fromRawFallsBackToDefaultsWhenValuesAreMissing() {
        val missing = KeyboardSettings.fromRaw(null, null, null)
        assertEquals(KeyboardSettings.DEFAULT, missing)
    }

    @Test
    fun fromRawKeepsExplicitValues() {
        val custom = KeyboardSettings.fromRaw(
            autocorrect = false,
            suggestions = false,
            theme = "classic",
            keyShape = "round",
        )
        assertFalse(custom.autocorrect)
        assertFalse(custom.suggestions)
        assertEquals(KeyboardTheme.CLASSIC, custom.theme)
        assertEquals(KeyShape.ROUND, custom.keyShape)

        val partial = KeyboardSettings.fromRaw(autocorrect = false, suggestions = null, theme = null)
        assertFalse(partial.autocorrect)
        assertTrue(partial.suggestions)
        assertEquals(KeyboardTheme.BLOOD, partial.theme)
        assertEquals(KeyShape.DROP, partial.keyShape)

        val hostile = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = "unknown",
            keyShape = "triangle",
        )
        assertEquals(KeyboardSettings.DEFAULT, hostile)
    }

    @Test
    fun parseThemeNormalizesAndRejectsUnknownValues() {
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme("blood"))
        assertEquals(KeyboardTheme.CLASSIC, KeyboardSettings.parseTheme("classic"))
        assertEquals(KeyboardTheme.CLASSIC, KeyboardSettings.parseTheme("  CLASSIC "))
        assertEquals(KeyboardTheme.CLASSIC, KeyboardSettings.parseTheme("Classic"))
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme(null))
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme(""))
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme("clasico"))
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme("hemo"))
    }

    @Test
    fun themeRoundTripsThroughStorageValue() {
        for (theme in KeyboardTheme.entries) {
            assertEquals(theme, KeyboardTheme.fromStorage(theme.storageValue))
        }
        assertEquals(KeyboardTheme.DEFAULT, KeyboardTheme.fromStorage("unknown"))
        assertEquals(KeyboardTheme.BLOOD, KeyboardTheme.DEFAULT)
    }

    @Test
    fun copyPreservesUnchangedFields() {
        val base = KeyboardSettings()
        val toggled = base.copy(suggestions = false)
        assertFalse(toggled.autocorrect)
        assertFalse(toggled.suggestions)
        assertEquals(base.theme, toggled.theme)
        val themed = toggled.copy(theme = KeyboardTheme.CLASSIC)
        assertFalse(themed.autocorrect)
        assertFalse(themed.suggestions)
        assertEquals(KeyboardTheme.CLASSIC, themed.theme)
        assertEquals(KeyShape.DROP, themed.keyShape)
        val shaped = themed.copy(keyShape = KeyShape.ROUND)
        assertEquals(KeyboardTheme.CLASSIC, shaped.theme)
        assertEquals(KeyShape.ROUND, shaped.keyShape)
        assertFalse(shaped.suggestions)
    }

    @Test
    fun activePackDefaultsToNullAndRoundTripsThroughRawValues() {
        assertNull(KeyboardSettings().activePack)
        assertNull(KeyboardSettings.DEFAULT_ACTIVE_PACK)
        assertEquals("active_pack", KeyboardSettings.KEY_ACTIVE_PACK)
        assertEquals("es", KeyboardSettings.parseActivePack("es"))
        assertEquals("en", KeyboardSettings.parseActivePack("  EN "))
        assertEquals("ru", KeyboardSettings.parseActivePack("Ru"))
        assertNull(KeyboardSettings.parseActivePack(null))
        assertNull(KeyboardSettings.parseActivePack(""))
        assertNull(KeyboardSettings.parseActivePack("   "))
        assertNull(KeyboardSettings.parseActivePack("e"))
        assertNull(KeyboardSettings.parseActivePack("en_US"))
        assertNull(KeyboardSettings.parseActivePack("en1"))
        assertNull(KeyboardSettings.parseActivePack("es es"))

        val enabled = KeyboardSettings.fromRaw(true, true, "blood", "drop", " EN ")
        assertEquals("en", enabled.activePack)
        assertEquals(KeyboardSettings.DEFAULT, KeyboardSettings.fromRaw(null, null, null))
        val copied = enabled.copy(autocorrect = false)
        assertEquals("en", copied.activePack)
        assertNull(copied.copy(activePack = null).activePack)
    }

    @Test
    fun languageKeyDefaultsOnAndRoundTripsThroughRawValues() {
        val defaults = KeyboardSettings()
        assertTrue(defaults.languageKey)
        assertTrue(KeyboardSettings.DEFAULT_LANGUAGE_KEY)
        assertEquals("language_key", KeyboardSettings.KEY_LANGUAGE_KEY)

        val positionalFive = KeyboardSettings.fromRaw(true, true, "blood", "drop", "es")
        assertTrue(positionalFive.languageKey)
        val positionalSix = KeyboardSettings.fromRaw(false, true, "classic", "round", "en", false)
        assertFalse(positionalSix.languageKey)
        assertEquals("en", positionalSix.activePack)

        val disabled = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = null,
            languageKey = false,
        )
        assertFalse(disabled.languageKey)
        assertEquals(KeyboardSettings.DEFAULT.copy(languageKey = false), disabled)
        assertTrue(KeyboardSettings.fromRaw(null, null, null).languageKey)
        assertTrue(KeyboardSettings.fromRaw(null, null, null, null, null, null).languageKey)

        val toggled = defaults.copy(languageKey = false)
        assertFalse(toggled.languageKey)
        assertFalse(toggled.autocorrect)
        assertTrue(toggled.copy(languageKey = true).languageKey)
        assertTrue(defaults.copy(activePack = "es").languageKey)
    }

    @Test
    fun currencyDefaultsToEuroAndRoundTripsThroughStorageValues() {
        assertEquals("currency", KeyboardSettings.KEY_CURRENCY)
        assertEquals(Currency.EUR, Currency.DEFAULT)
        assertEquals(Currency.EUR, KeyboardSettings.DEFAULT_CURRENCY)
        assertEquals("€", Currency.EUR.symbol)
        assertEquals("$", Currency.USD.symbol)
        assertEquals("£", Currency.GBP.symbol)
        assertEquals("¥", Currency.JPY.symbol)
        assertEquals("eur", Currency.EUR.storageValue)
        assertEquals("usd", Currency.USD.storageValue)
        assertEquals("gbp", Currency.GBP.storageValue)
        assertEquals("jpy", Currency.JPY.storageValue)
        for (currency in Currency.entries) {
            assertEquals(currency, Currency.fromStorage(currency.storageValue))
            assertEquals(currency, KeyboardSettings.parseCurrency(currency.storageValue))
        }
    }

    @Test
    fun parseCurrencyNormalizesAndRejectsUnknownValues() {
        assertEquals(Currency.USD, Currency.fromStorage("  USD "))
        assertEquals(Currency.GBP, KeyboardSettings.parseCurrency("Gbp"))
        assertEquals(Currency.JPY, KeyboardSettings.parseCurrency("jpy"))
        assertEquals(Currency.EUR, KeyboardSettings.parseCurrency(null))
        assertEquals(Currency.EUR, KeyboardSettings.parseCurrency(""))
        assertEquals(Currency.EUR, KeyboardSettings.parseCurrency("   "))
        assertEquals(Currency.EUR, KeyboardSettings.parseCurrency("euro"))
        assertEquals(Currency.EUR, KeyboardSettings.parseCurrency("dolar"))
        assertEquals(Currency.EUR, Currency.fromStorage("unknown"))
    }

    @Test
    fun fromRawParsesCurrencyAndKeepsPositionalCompatibility() {
        val positionalSix = KeyboardSettings.fromRaw(false, true, "classic", "round", "en", false)
        assertEquals(Currency.EUR, positionalSix.currency)
        val positionalSeven = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy",
        )
        assertEquals(Currency.JPY, positionalSeven.currency)
        assertEquals("en", positionalSeven.activePack)

        val named = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = null,
            currency = " GBP ",
        )
        assertEquals(Currency.GBP, named.currency)

        val hostile = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = "unknown",
            keyShape = "triangle",
            activePack = "Bad Id",
            currency = "moneda",
        )
        assertEquals(KeyboardSettings.DEFAULT, hostile)
        assertEquals(Currency.EUR, hostile.currency)

        val copied = KeyboardSettings.DEFAULT.copy(currency = Currency.USD)
        assertEquals(Currency.USD, copied.currency)
        assertEquals(Currency.USD, copied.copy(theme = KeyboardTheme.CLASSIC).currency)
        assertEquals(Currency.EUR, KeyboardSettings.DEFAULT.currency)
    }

    @Test
    fun borderColorDefaultsToNullWithStableStorageKeys() {
        val defaults = KeyboardSettings()
        assertNull(defaults.borderColorBlood)
        assertNull(defaults.borderColorClassic)
        assertNull(KeyboardSettings.DEFAULT.borderColorBlood)
        assertNull(KeyboardSettings.DEFAULT.borderColorClassic)
        assertEquals("border_color_blood", KeyboardSettings.KEY_BORDER_COLOR_BLOOD)
        assertEquals("border_color_classic", KeyboardSettings.KEY_BORDER_COLOR_CLASSIC)
        val copied = KeyboardSettings.DEFAULT.copy(borderColorBlood = "#112233")
        assertEquals("#112233", copied.borderColorBlood)
        assertNull(copied.borderColorClassic)
        assertEquals("#112233", copied.copy(theme = KeyboardTheme.CLASSIC).borderColorBlood)
        assertNull(copied.copy(borderColorBlood = null).borderColorBlood)
    }

    @Test
    fun hexColorHelperAcceptsOnlyStrictSixDigitValuesAndFormatsCanonicalHex() {
        assertEquals("#00FF00", HexColor.normalize("#00ff00"))
        assertEquals("#ABCDEF", HexColor.normalize("#AbCdEf"))
        assertEquals("#000000", HexColor.normalize("#000000"))
        assertEquals("#FFFFFF", HexColor.normalize("#FFFFFF"))
        assertEquals("#00FF00", KeyboardSettings.parseBorderColor("#00ff00"))
        assertEquals(0xFF00FF00.toInt(), HexColor.toArgb("#00ff00"))
        assertEquals(0xFFABCDEF.toInt(), HexColor.toArgb("#AbCdEf"))
        assertEquals("#00FF00", HexColor.format(0xFF00FF00.toInt()))
        assertEquals("#ABCDEF", HexColor.format(0xFFABCDEF.toInt()))
        assertEquals("#000000", HexColor.format(0xFF000000.toInt()))

        val invalid = listOf(
            null,
            "",
            "   ",
            "00FF00",
            "#00FF0",
            "#00FF000",
            "#GGGGGG",
            "#00FF0G",
            "#00FF00AA",
            " #00FF00",
            "#00FF00 ",
            "#00F F00",
            "#00ff00\n",
            "green",
        )
        for (raw in invalid) {
            assertNull("raw=$raw", HexColor.normalize(raw))
            assertNull("raw=$raw", KeyboardSettings.parseBorderColor(raw))
            assertNull("raw=$raw", HexColor.toArgb(raw))
        }
    }

    @Test
    fun fromRawParsesBorderColorsAndKeepsPositionalCompatibility() {
        val positionalSeven = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy",
        )
        assertNull(positionalSeven.borderColorBlood)
        assertNull(positionalSeven.borderColorClassic)

        val positionalNine = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy", "#00ff00", "#aBcDeF",
        )
        assertEquals("#00FF00", positionalNine.borderColorBlood)
        assertEquals("#ABCDEF", positionalNine.borderColorClassic)
        assertEquals("en", positionalNine.activePack)
        assertEquals(Currency.JPY, positionalNine.currency)

        val named = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = null,
            borderColorBlood = " #00FF00 ",
            borderColorClassic = "#ff0000",
        )
        assertNull(named.borderColorBlood)
        assertEquals("#FF0000", named.borderColorClassic)

        val hostile = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = "unknown",
            borderColorBlood = "#00FF00AA",
            borderColorClassic = "blue",
        )
        assertEquals(KeyboardSettings.DEFAULT, hostile)
        assertNull(hostile.borderColorBlood)
        assertNull(hostile.borderColorClassic)
    }

    @Test
    fun preferencesPersistBorderColorsNormalizedAndRemoveKeysForNullOrInvalid() {
        val prefs = FakeSharedPreferences()
        val store = KeyboardPreferences(prefs)
        val saved = KeyboardSettings(
            autocorrect = true,
            suggestions = false,
            theme = KeyboardTheme.CLASSIC,
            keyShape = KeyShape.SQUARE,
            activePack = "es",
            languageKey = false,
            currency = Currency.GBP,
            borderColorBlood = "#00ff00",
            borderColorClassic = "#aBcDeF",
        )
        assertTrue(store.save(saved))
        assertEquals("#00FF00", prefs.values[KeyboardSettings.KEY_BORDER_COLOR_BLOOD])
        assertEquals("#ABCDEF", prefs.values[KeyboardSettings.KEY_BORDER_COLOR_CLASSIC])
        val loaded = store.load()
        assertEquals(
            saved.copy(borderColorBlood = "#00FF00", borderColorClassic = "#ABCDEF"),
            loaded,
        )
        assertEquals("#00FF00", loaded.borderColorBlood)
        assertEquals("#ABCDEF", loaded.borderColorClassic)

        val cleared = saved.copy(borderColorBlood = null, borderColorClassic = "not-a-color")
        assertTrue(store.save(cleared))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_BLOOD))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_CLASSIC))
        val loadedCleared = store.load()
        assertNull(loadedCleared.borderColorBlood)
        assertNull(loadedCleared.borderColorClassic)

        assertTrue(store.save(KeyboardSettings(borderColorBlood = "#123456")))
        assertEquals("#123456", prefs.values[KeyboardSettings.KEY_BORDER_COLOR_BLOOD])
        prefs.values[KeyboardSettings.KEY_BORDER_COLOR_BLOOD] = "#123456AA"
        prefs.values[KeyboardSettings.KEY_BORDER_COLOR_CLASSIC] = "green"
        val hostile = store.load()
        assertNull(hostile.borderColorBlood)
        assertNull(hostile.borderColorClassic)
        assertTrue(store.save(hostile))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_BLOOD))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_CLASSIC))
    }

    @Test
    fun textColorDefaultsToNullWithStableStorageKeys() {
        val defaults = KeyboardSettings()
        assertNull(defaults.textColorBlood)
        assertNull(defaults.textColorClassic)
        assertNull(KeyboardSettings.DEFAULT.textColorBlood)
        assertNull(KeyboardSettings.DEFAULT.textColorClassic)
        assertEquals("text_color_blood", KeyboardSettings.KEY_TEXT_COLOR_BLOOD)
        assertEquals("text_color_classic", KeyboardSettings.KEY_TEXT_COLOR_CLASSIC)
        val copied = KeyboardSettings.DEFAULT.copy(textColorBlood = "#112233")
        assertEquals("#112233", copied.textColorBlood)
        assertNull(copied.textColorClassic)
        assertEquals("#112233", copied.copy(theme = KeyboardTheme.CLASSIC).textColorBlood)
        assertNull(copied.copy(textColorBlood = null).textColorBlood)
    }

    @Test
    fun fromRawParsesTextColorsAndKeepsPositionalCompatibility() {
        val positionalNine = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy", "#00ff00", "#aBcDeF",
        )
        assertNull(positionalNine.textColorBlood)
        assertNull(positionalNine.textColorClassic)

        val positionalEleven = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy", "#00ff00", "#aBcDeF",
            "#123abc", "#ffeE00",
        )
        assertEquals("#00FF00", positionalEleven.borderColorBlood)
        assertEquals("#ABCDEF", positionalEleven.borderColorClassic)
        assertEquals("#123ABC", positionalEleven.textColorBlood)
        assertEquals("#FFEE00", positionalEleven.textColorClassic)

        val named = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = null,
            textColorBlood = " #00ff00 ",
            textColorClassic = "#ff0000",
        )
        assertNull(named.textColorBlood)
        assertEquals("#FF0000", named.textColorClassic)
        assertNull(named.borderColorBlood)
        assertNull(named.borderColorClassic)

        val hostile = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = "unknown",
            textColorBlood = "#00FF00AA",
            textColorClassic = "white",
        )
        assertEquals(KeyboardSettings.DEFAULT, hostile)
        assertNull(hostile.textColorBlood)
        assertNull(hostile.textColorClassic)
        for (raw in listOf(null, "", "000000", "#00000", "#GGGGGG", "#000000AA", " #FFFFFF")) {
            assertNull("raw=$raw", KeyboardSettings.parseTextColor(raw))
        }
        assertEquals("#ABCDEF", KeyboardSettings.parseTextColor("#AbCdEf"))
    }

    @Test
    fun preferencesPersistTextColorsNormalizedAndRemoveKeysForNullOrInvalid() {
        val prefs = FakeSharedPreferences()
        val store = KeyboardPreferences(prefs)
        val saved = KeyboardSettings(
            theme = KeyboardTheme.CLASSIC,
            borderColorBlood = "#00ff00",
            textColorBlood = "#00ff00",
            textColorClassic = "#aBcDeF",
        )
        assertTrue(store.save(saved))
        assertEquals("#00FF00", prefs.values[KeyboardSettings.KEY_TEXT_COLOR_BLOOD])
        assertEquals("#ABCDEF", prefs.values[KeyboardSettings.KEY_TEXT_COLOR_CLASSIC])
        assertEquals("#00FF00", prefs.values[KeyboardSettings.KEY_BORDER_COLOR_BLOOD])
        val loaded = store.load()
        assertEquals(
            saved.copy(
                borderColorBlood = "#00FF00",
                textColorBlood = "#00FF00",
                textColorClassic = "#ABCDEF",
            ),
            loaded,
        )
        assertEquals("#00FF00", loaded.textColorBlood)
        assertEquals("#ABCDEF", loaded.textColorClassic)

        val cleared = saved.copy(
            textColorBlood = null,
            textColorClassic = "not-a-color",
            borderColorBlood = null,
            borderColorClassic = null,
        )
        assertTrue(store.save(cleared))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_TEXT_COLOR_BLOOD))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_TEXT_COLOR_CLASSIC))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_BLOOD))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_CLASSIC))
        val loadedCleared = store.load()
        assertNull(loadedCleared.textColorBlood)
        assertNull(loadedCleared.textColorClassic)

        // Border and label overrides stay independent per theme.
        assertTrue(store.save(KeyboardSettings(borderColorBlood = "#123456")))
        assertEquals("#123456", prefs.values[KeyboardSettings.KEY_BORDER_COLOR_BLOOD])
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_TEXT_COLOR_BLOOD))
        assertTrue(store.save(KeyboardSettings(textColorClassic = "#654321")))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_BORDER_COLOR_BLOOD))
        assertEquals("#654321", prefs.values[KeyboardSettings.KEY_TEXT_COLOR_CLASSIC])
        val independent = store.load()
        assertNull(independent.borderColorBlood)
        assertNull(independent.textColorBlood)
        assertEquals("#654321", independent.textColorClassic)

        // Hostile stored values are dropped and cleaned on the next save.
        prefs.values[KeyboardSettings.KEY_TEXT_COLOR_BLOOD] = "#123456AA"
        prefs.values[KeyboardSettings.KEY_TEXT_COLOR_CLASSIC] = "yellow"
        val hostile = store.load()
        assertNull(hostile.textColorBlood)
        assertNull(hostile.textColorClassic)
        assertTrue(store.save(hostile))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_TEXT_COLOR_BLOOD))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_TEXT_COLOR_CLASSIC))
    }

    @Test
    fun traceRecordingPreferenceDefaultsOffAndPersistsToggle() {
        val prefs = FakeSharedPreferences()
        val store = KeyboardPreferences(prefs)
        assertEquals("diag_traces_enabled", KeyboardPreferences.KEY_TRACES_ENABLED)
        assertFalse(KeyboardPreferences.DEFAULT_TRACES_ENABLED)
        assertFalse(store.traceRecordingEnabled)
        assertTrue(prefs.values.isEmpty())

        store.traceRecordingEnabled = true
        assertTrue(store.traceRecordingEnabled)
        assertEquals(true, prefs.values[KeyboardPreferences.KEY_TRACES_ENABLED])
        // Saving the regular settings must not clear the independent trace switch.
        assertTrue(store.save(KeyboardSettings(autocorrect = true)))
        assertTrue(store.traceRecordingEnabled)

        store.traceRecordingEnabled = false
        assertFalse(store.traceRecordingEnabled)
        assertEquals(false, prefs.values[KeyboardPreferences.KEY_TRACES_ENABLED])

        prefs.values[KeyboardPreferences.KEY_TRACES_ENABLED] = "not-a-bool"
        assertFalse(store.traceRecordingEnabled)
    }

    @Test
    fun learningPreferenceDefaultsOnPersistsOffAndSurvivesRegularSaves() {
        val prefs = FakeSharedPreferences()
        val store = KeyboardPreferences(prefs)
        assertEquals("learning_enabled", KeyboardPreferences.KEY_LEARNING_ENABLED)
        assertTrue(KeyboardPreferences.DEFAULT_LEARNING_ENABLED)
        assertTrue(store.learningEnabled)
        assertTrue(prefs.values.isEmpty())

        store.learningEnabled = false
        assertFalse(store.learningEnabled)
        assertEquals(false, prefs.values[KeyboardPreferences.KEY_LEARNING_ENABLED])
        // Saving the regular settings must not clear the independent learning switch.
        assertTrue(store.save(KeyboardSettings(suggestions = true)))
        assertFalse(store.learningEnabled)

        store.learningEnabled = true
        assertTrue(store.learningEnabled)
        assertEquals(true, prefs.values[KeyboardPreferences.KEY_LEARNING_ENABLED])

        prefs.values[KeyboardPreferences.KEY_LEARNING_ENABLED] = "not-a-bool"
        assertTrue(store.learningEnabled)
    }

    @Test
    fun enabledPacksDefaultEmptyAndParseCsvDroppingGarbage() {
        assertEquals("enabled_packs", KeyboardSettings.KEY_ENABLED_PACKS)
        assertEquals(emptySet<String>(), KeyboardSettings().enabledPackIds)
        assertEquals(emptySet<String>(), KeyboardSettings.DEFAULT_ENABLED_PACK_IDS)
        assertEquals(emptySet<String>(), KeyboardSettings.parseEnabledPacks(null))
        assertEquals(emptySet<String>(), KeyboardSettings.parseEnabledPacks(""))
        assertEquals(emptySet<String>(), KeyboardSettings.parseEnabledPacks(" , ,"))
        assertEquals(emptySet<String>(), KeyboardSettings.parseEnabledPacks("es;en"))
        assertEquals(setOf("es"), KeyboardSettings.parseEnabledPacks(" ES "))
        assertEquals(setOf("es", "en"), KeyboardSettings.parseEnabledPacks("es,,EN;x, en"))
        assertEquals(setOf("es", "en"), KeyboardSettings.parseEnabledPacks("es,es,EN,en"))
        assertEquals(
            emptySet<String>(),
            KeyboardSettings.fromRaw(true, true, "blood", "drop", "es").enabledPackIds,
        )
        val positionals = KeyboardSettings.fromRaw(
            false, true, "classic", "round", "en", false, "jpy", "#00ff00", "#aBcDeF",
            "#123abc", "#ffeE00",
        )
        assertEquals(emptySet<String>(), positionals.enabledPackIds)
        val enabled = KeyboardSettings.fromRaw(
            autocorrect = null,
            suggestions = null,
            theme = null,
            enabledPacks = "es, en",
        )
        assertEquals(setOf("es", "en"), enabled.enabledPackIds)
        assertEquals(setOf("es", "en"), enabled.copy(autocorrect = true).enabledPackIds)
    }

    @Test
    fun preferencesPersistEnabledPacksAsSortedCsvAndRemoveEmptyKey() {
        val prefs = FakeSharedPreferences()
        val store = KeyboardPreferences(prefs)
        assertEquals(emptySet<String>(), store.load().enabledPackIds)

        val saved = KeyboardSettings(enabledPackIds = setOf("ru", "es"))
        assertTrue(store.save(saved))
        assertEquals("es,ru", prefs.values[KeyboardSettings.KEY_ENABLED_PACKS])
        assertEquals(setOf("es", "ru"), store.load().enabledPackIds)
        assertEquals(saved, store.load())

        prefs.values[KeyboardSettings.KEY_ENABLED_PACKS] = "es,,EN;x, en"
        assertEquals(setOf("es", "en"), store.load().enabledPackIds)

        assertTrue(store.save(KeyboardSettings(enabledPackIds = setOf("en", "es", "en"))))
        assertEquals("en,es", prefs.values[KeyboardSettings.KEY_ENABLED_PACKS])

        assertTrue(store.save(KeyboardSettings()))
        assertFalse(prefs.values.containsKey(KeyboardSettings.KEY_ENABLED_PACKS))
        assertEquals(emptySet<String>(), store.load().enabledPackIds)
    }

    @Test
    fun legacySettingsWithoutEnabledKeyKeepOnlyActivePackEnabled() {
        val prefs = FakeSharedPreferences()
        prefs.values[KeyboardSettings.KEY_ACTIVE_PACK] = "es"
        val loaded = KeyboardPreferences(prefs).load()
        assertEquals("es", loaded.activePack)
        assertEquals(emptySet<String>(), loaded.enabledPackIds)
        val catalog = listOf("es", "en", "ru")
        assertEquals(
            listOf("es"),
            PackSelection.effectiveEnabled(listOf("es", "en"), catalog, loaded.enabledPackIds, loaded.activePack),
        )
        assertEquals(
            "es",
            PackSelection.resolveActive(listOf("es", "en"), catalog, loaded.enabledPackIds, loaded.activePack),
        )
    }

    private class FakeSharedPreferences : SharedPreferences {
        val values = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = LinkedHashMap(values)

        override fun getString(key: String?, defValue: String?): String? =
            values[key] as? String ?: defValue

        override fun getStringSet(
            key: String?,
            defValues: MutableSet<String>?,
        ): MutableSet<String>? = defValues

        override fun getInt(key: String?, defValue: Int): Int =
            (values[key] as? Int) ?: defValue

        override fun getLong(key: String?, defValue: Long): Long =
            (values[key] as? Long) ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float =
            (values[key] as? Float) ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (values[key] as? Boolean) ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = FakeEditor(values)

        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
    }

    private class FakeEditor(
        private val values: MutableMap<String, Any?>,
    ) : SharedPreferences.Editor {
        private val staged = linkedMapOf<String, Any?>()
        private val removed = mutableSetOf<String>()

        override fun putString(key: String?, value: String?): SharedPreferences.Editor {
            val safeKey = requireNotNull(key)
            if (value == null) {
                removed.add(safeKey)
                staged.remove(safeKey)
            } else {
                removed.remove(safeKey)
                staged[safeKey] = value
            }
            return this
        }

        override fun putStringSet(
            key: String?,
            values: MutableSet<String>?,
        ): SharedPreferences.Editor = putValue(key, values)

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor =
            putValue(key, value)

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor =
            putValue(key, value)

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor =
            putValue(key, value)

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor =
            putValue(key, value)

        override fun remove(key: String?): SharedPreferences.Editor {
            val safeKey = requireNotNull(key)
            removed.add(safeKey)
            staged.remove(safeKey)
            return this
        }

        override fun clear(): SharedPreferences.Editor {
            values.clear()
            staged.clear()
            removed.clear()
            return this
        }

        override fun commit(): Boolean {
            for (key in removed) values.remove(key)
            values.putAll(staged)
            staged.clear()
            removed.clear()
            return true
        }

        override fun apply() {
            commit()
        }

        private fun putValue(key: String?, value: Any?): SharedPreferences.Editor {
            val safeKey = requireNotNull(key)
            removed.remove(safeKey)
            staged[safeKey] = value
            return this
        }
    }
}
