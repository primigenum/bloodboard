package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardSettingsTest {

    @Test
    fun defaultsAreAutocorrectOnSuggestionsOnBloodThemeAndDropShape() {
        val defaults = KeyboardSettings()
        assertTrue(defaults.autocorrect)
        assertTrue(defaults.suggestions)
        assertEquals(KeyboardTheme.BLOOD, defaults.theme)
        assertEquals(KeyShape.DROP, defaults.keyShape)
        assertEquals(defaults, KeyboardSettings.DEFAULT)
        assertEquals(KeyboardSettings.DEFAULT_AUTOCORRECT, true)
        assertEquals(KeyboardSettings.DEFAULT_SUGGESTIONS, true)
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.DEFAULT_THEME)
        assertEquals(KeyShape.DROP, KeyboardSettings.DEFAULT_KEY_SHAPE)
        assertEquals(KeyShape.DEFAULT, KeyShape.DROP)
    }

    @Test
    fun storageNamesAreStable() {
        assertEquals("bloodboard_settings", KeyboardSettings.PREFS_NAME)
        assertEquals("autocorrect", KeyboardSettings.KEY_AUTOCORRECT)
        assertEquals("suggestions", KeyboardSettings.KEY_SUGGESTIONS)
        assertEquals("theme", KeyboardSettings.KEY_THEME)
        assertEquals("key_shape", KeyboardSettings.KEY_KEY_SHAPE)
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
        assertEquals(KeyboardTheme.BLOOD, KeyboardSettings.parseTheme("blood"))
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
        assertTrue(toggled.autocorrect)
        assertFalse(toggled.suggestions)
        assertEquals(base.theme, toggled.theme)
        val themed = toggled.copy(theme = KeyboardTheme.CLASSIC)
        assertTrue(themed.autocorrect)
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
        assertTrue(toggled.autocorrect)
        assertTrue(toggled.copy(languageKey = true).languageKey)
        assertTrue(defaults.copy(activePack = "es").languageKey)
    }
}
