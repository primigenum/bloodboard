package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BorderColorUiTest {

    private val customized = KeyboardSettings(
        autocorrect = true,
        suggestions = false,
        theme = KeyboardTheme.CLASSIC,
        keyShape = KeyShape.ROUND,
        activePack = "es",
        languageKey = false,
        currency = Currency.GBP,
        borderColorBlood = "#00FF00",
        borderColorClassic = "#AABBCC",
    )

    @Test
    fun defaultBorderHexMatchesBasePaletteKeyBorder() {
        assertEquals("#DC1F3A", BorderColorUi.defaultHex(KeyboardTheme.BLOOD))
        assertEquals("#343230", BorderColorUi.defaultHex(KeyboardTheme.CLASSIC))
        assertEquals("#DC1F3A", HexColor.format(KeyboardPalettes.BLOOD.keyBorder))
        assertEquals("#343230", HexColor.format(KeyboardPalettes.CLASSIC.keyBorder))

        val defaults = KeyboardSettings()
        assertEquals("#DC1F3A", BorderColorUi.effectiveHex(defaults, KeyboardTheme.BLOOD))
        assertEquals("#343230", BorderColorUi.effectiveHex(defaults, KeyboardTheme.CLASSIC))
        assertNull(BorderColorUi.overrideHex(defaults, KeyboardTheme.BLOOD))
        assertNull(BorderColorUi.overrideHex(defaults, KeyboardTheme.CLASSIC))
    }

    @Test
    fun overrideHexReadsThemeFieldAndNormalizes() {
        val settings = customized.copy(borderColorBlood = "#aBcDeF")
        assertEquals("#ABCDEF", BorderColorUi.overrideHex(settings, KeyboardTheme.BLOOD))
        assertEquals("#AABBCC", BorderColorUi.overrideHex(settings, KeyboardTheme.CLASSIC))
        assertEquals("#ABCDEF", BorderColorUi.effectiveHex(settings, KeyboardTheme.BLOOD))
        assertEquals("#AABBCC", BorderColorUi.effectiveHex(settings, KeyboardTheme.CLASSIC))

        val invalid = KeyboardSettings(
            borderColorBlood = "not-a-color",
            borderColorClassic = "#00FF00AA",
        )
        assertNull(BorderColorUi.overrideHex(invalid, KeyboardTheme.BLOOD))
        assertNull(BorderColorUi.overrideHex(invalid, KeyboardTheme.CLASSIC))
        assertEquals("#DC1F3A", BorderColorUi.effectiveHex(invalid, KeyboardTheme.BLOOD))
        assertEquals("#343230", BorderColorUi.effectiveHex(invalid, KeyboardTheme.CLASSIC))
    }

    @Test
    fun rowLabelShowsHexWhenOverriddenAndDefaultLabelOtherwise() {
        assertEquals("Por defecto", BorderColorUi.rowLabel(KeyboardSettings(), KeyboardTheme.BLOOD, "Por defecto"))
        assertEquals("Por defecto", BorderColorUi.rowLabel(KeyboardSettings(), KeyboardTheme.CLASSIC, "Por defecto"))
        assertEquals("Por defecto", BorderColorUi.rowLabel(customized.copy(borderColorBlood = "bad"), KeyboardTheme.BLOOD, "Por defecto"))
        assertEquals("#00FF00", BorderColorUi.rowLabel(customized, KeyboardTheme.BLOOD, "Por defecto"))
        assertEquals("#AABBCC", BorderColorUi.rowLabel(customized, KeyboardTheme.CLASSIC, "Por defecto"))
    }

    @Test
    fun paletteHonorsOverridePerThemeAndFallsBackToBase() {
        val defaults = KeyboardSettings()
        assertSame(KeyboardPalettes.forTheme(KeyboardTheme.BLOOD), BorderColorUi.palette(defaults, KeyboardTheme.BLOOD))
        assertSame(KeyboardPalettes.forTheme(KeyboardTheme.CLASSIC), BorderColorUi.palette(defaults, KeyboardTheme.CLASSIC))

        assertEquals(
            KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, "#00FF00"),
            BorderColorUi.palette(customized, KeyboardTheme.BLOOD),
        )
        assertEquals(
            KeyboardPalettes.forSettings(KeyboardTheme.CLASSIC, "#AABBCC"),
            BorderColorUi.palette(customized, KeyboardTheme.CLASSIC),
        )
        assertEquals(0xFF00FF00.toInt(), BorderColorUi.palette(customized, KeyboardTheme.BLOOD).keyBorder)
        assertEquals(0xFFAABBCC.toInt(), BorderColorUi.palette(customized, KeyboardTheme.CLASSIC).keyBorder)

        val invalid = KeyboardSettings(borderColorBlood = "bad", borderColorClassic = "#12345")
        assertSame(KeyboardPalettes.forTheme(KeyboardTheme.BLOOD), BorderColorUi.palette(invalid, KeyboardTheme.BLOOD))
        assertSame(KeyboardPalettes.forTheme(KeyboardTheme.CLASSIC), BorderColorUi.palette(invalid, KeyboardTheme.CLASSIC))
    }

    @Test
    fun withOverrideUpdatesOnlyActiveThemeAndPreservesOtherSettings() {
        val updatedBlood = BorderColorUi.withOverride(customized, KeyboardTheme.BLOOD, "#112233")
        assertEquals(customized.copy(borderColorBlood = "#112233"), updatedBlood)
        assertEquals("#AABBCC", updatedBlood.borderColorClassic)

        val updatedClassic = BorderColorUi.withOverride(customized, KeyboardTheme.CLASSIC, "#445566")
        assertEquals(customized.copy(borderColorClassic = "#445566"), updatedClassic)
        assertEquals("#00FF00", updatedClassic.borderColorBlood)

        assertEquals(
            "#FFFFFF",
            BorderColorUi.withOverride(customized, KeyboardTheme.BLOOD, "#ffffff").borderColorBlood,
        )
        assertEquals(
            customized.copy(borderColorBlood = null),
            BorderColorUi.withOverride(customized, KeyboardTheme.BLOOD, null),
        )
        assertEquals(
            customized.copy(borderColorBlood = null),
            BorderColorUi.withOverride(customized, KeyboardTheme.BLOOD, "bad"),
        )
        assertEquals(
            customized.copy(borderColorClassic = null),
            BorderColorUi.withOverride(customized, KeyboardTheme.CLASSIC, "#12345"),
        )

        // The source settings stay untouched.
        assertEquals("#00FF00", customized.borderColorBlood)
        assertEquals("#AABBCC", customized.borderColorClassic)
        assertTrue(customized.autocorrect)
    }

    @Test
    fun initialStateUsesDefaultWithoutOverride() {
        for (theme in KeyboardTheme.entries) {
            val state = BorderColorState.initial(KeyboardSettings(), theme)
            assertEquals(theme, state.theme)
            assertNull(state.persistedOverride)
            assertEquals(BorderColorUi.defaultHex(theme), state.selectedHex)
            assertFalse(state.hasPendingChanges)
            assertNull(state.previewOverride)
            assertNull(state.overrideOnClose)
            assertSame(KeyboardPalettes.forTheme(theme), state.previewPalette())
        }
    }

    @Test
    fun initialStateUsesStoredOverrideForActiveTheme() {
        val blood = BorderColorState.initial(customized, KeyboardTheme.BLOOD)
        assertEquals("#00FF00", blood.persistedOverride)
        assertEquals("#00FF00", blood.selectedHex)
        assertFalse(blood.hasPendingChanges)
        assertEquals("#00FF00", blood.previewOverride)
        assertEquals("#00FF00", blood.overrideOnClose)
        assertEquals(KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, "#00FF00"), blood.previewPalette())

        val classic = BorderColorState.initial(customized, KeyboardTheme.CLASSIC)
        assertEquals("#AABBCC", classic.persistedOverride)
        assertEquals("#AABBCC", classic.selectedHex)
        assertFalse(classic.hasPendingChanges)
        assertEquals(KeyboardPalettes.forSettings(KeyboardTheme.CLASSIC, "#AABBCC"), classic.previewPalette())
    }

    @Test
    fun selectTracksLivePreviewAndPendingChanges() {
        val state = BorderColorState.initial(KeyboardSettings(), KeyboardTheme.BLOOD)
        val selected = state.select("#abcdef")
        assertEquals("#ABCDEF", selected.selectedHex)
        assertTrue(selected.hasPendingChanges)
        assertEquals("#ABCDEF", selected.previewOverride)
        assertEquals("#ABCDEF", selected.overrideOnClose)
        assertNull(selected.persistedOverride)
        assertEquals(KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, "#ABCDEF"), selected.previewPalette())

        assertSame(selected, selected.select("nope"))
        assertSame(selected, selected.select(""))

        val sameAsDefault = state.select(BorderColorUi.defaultHex(KeyboardTheme.BLOOD))
        assertFalse(sameAsDefault.hasPendingChanges)
        assertNull(sameAsDefault.overrideOnClose)
        assertSame(KeyboardPalettes.forTheme(KeyboardTheme.BLOOD), sameAsDefault.previewPalette())
    }

    @Test
    fun commitSelectionPersistsAndClearsPendingFlag() {
        val pending = BorderColorState.initial(KeyboardSettings(), KeyboardTheme.BLOOD).select("#3366CC")
        val committed = pending.commitSelection()
        assertEquals("#3366CC", committed.persistedOverride)
        assertEquals("#3366CC", committed.selectedHex)
        assertFalse(committed.hasPendingChanges)
        assertEquals("#3366CC", committed.overrideOnClose)
        assertEquals("#3366CC", committed.previewOverride)
        assertEquals(KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, "#3366CC"), committed.previewPalette())

        val state = BorderColorState.initial(customized, KeyboardTheme.BLOOD)
        assertEquals(state, state.commitSelection())
    }

    @Test
    fun commitSelectionWithoutOverrideAndWithoutChangesKeepsThemeDefault() {
        for (theme in KeyboardTheme.entries) {
            val initial = BorderColorState.initial(KeyboardSettings(), theme)
            val committed = initial.commitSelection()
            assertSame(initial, committed)
            assertNull(committed.persistedOverride)
            assertNull(committed.overrideOnClose)
            assertNull(committed.previewOverride)
            assertFalse(committed.hasPendingChanges)
            assertEquals(BorderColorUi.defaultHex(theme), committed.selectedHex)
        }
    }

    @Test
    fun commitSelectionAfterResetKeepsThemeDefault() {
        for (theme in KeyboardTheme.entries) {
            val reset = BorderColorState.initial(customized, theme).reset()
            val committed = reset.commitSelection()
            assertSame(reset, committed)
            assertNull(committed.persistedOverride)
            assertNull(committed.overrideOnClose)
            assertNull(committed.previewOverride)
            assertFalse(committed.hasPendingChanges)
            assertSame(KeyboardPalettes.forTheme(theme), committed.previewPalette())
        }
    }

    @Test
    fun selectingDefaultHexAndConfirmingDoesNotCreateOverride() {
        for (theme in KeyboardTheme.entries) {
            val state = BorderColorState.initial(KeyboardSettings(), theme)
            val selected = state.select(BorderColorUi.defaultHex(theme)).commitSelection()
            assertNull(selected.persistedOverride)
            assertNull(selected.overrideOnClose)
            assertNull(selected.previewOverride)
            assertFalse(selected.hasPendingChanges)
            assertSame(KeyboardPalettes.forTheme(theme), selected.previewPalette())
        }
    }

    @Test
    fun resetClearsOverrideAndRestoresThemeDefault() {
        for (theme in KeyboardTheme.entries) {
            val overridden = BorderColorState.initial(customized, theme)
            assertTrue(overridden.persistedOverride != null)

            val reset = overridden.reset()
            assertNull(reset.persistedOverride)
            assertEquals(BorderColorUi.defaultHex(theme), reset.selectedHex)
            assertFalse(reset.hasPendingChanges)
            assertNull(reset.overrideOnClose)
            assertNull(reset.previewOverride)
            assertSame(KeyboardPalettes.forTheme(theme), reset.previewPalette())
            assertNull(reset.select(BorderColorUi.defaultHex(theme)).overrideOnClose)

            val afterResetSelect = reset.select("#123456")
            assertTrue(afterResetSelect.hasPendingChanges)
            assertEquals("#123456", afterResetSelect.overrideOnClose)
            assertEquals("#123456", afterResetSelect.previewOverride)
            assertEquals(KeyboardPalettes.forSettings(theme, "#123456"), afterResetSelect.previewPalette())

            val persistedAgain = afterResetSelect.commitSelection()
            assertEquals("#123456", persistedAgain.persistedOverride)
            assertFalse(persistedAgain.hasPendingChanges)
            assertEquals("#123456", persistedAgain.overrideOnClose)
        }
    }
}
