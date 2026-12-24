package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BloodThemeTest {

    @Test
    fun bloodColorTokensMatchBloodSitePalette() {
        assertEquals(0xFF090909.toInt(), BloodTheme.PAGE_BACKGROUND)
        assertEquals(0xFF0A0A0A.toInt(), BloodTheme.BACKGROUND)
        assertEquals(0xFF0C0C0C.toInt(), BloodTheme.SURFACE)
        assertEquals(0xFF131211.toInt(), BloodTheme.SURFACE_ALT)

        assertEquals(0xFF1D1D1D.toInt(), BloodTheme.OUTLINE_SUBTLE)
        assertEquals(0xFF262626.toInt(), BloodTheme.OUTLINE)
        assertEquals(0xFF343230.toInt(), BloodTheme.OUTLINE_STRONG)
        assertEquals(0xFF5A5650.toInt(), BloodTheme.OUTLINE_HOVER)
        assertEquals(0xFF23211E.toInt(), BloodTheme.WINDOW_RING)

        assertEquals(0xFFFFFFFF.toInt(), BloodTheme.TEXT_PRIMARY)
        assertEquals(0xFF8A8A8A.toInt(), BloodTheme.TEXT_SECONDARY)
        assertEquals(0xFFA2A2A2.toInt(), BloodTheme.TEXT_SECONDARY_ALT)
        assertEquals(0xFF686868.toInt(), BloodTheme.TEXT_TERTIARY)
        assertEquals(0xFF909090.toInt(), BloodTheme.FOOTER)
        assertEquals(0xFFE2E2E2.toInt(), BloodTheme.CODE_TEXT)
        assertEquals(0xFFF2F2F2.toInt(), BloodTheme.TITLE_TEXT)

        assertEquals(0xFFDC1F3A.toInt(), BloodTheme.ACCENT)
        assertEquals(0xFFF23652.toInt(), BloodTheme.ACCENT_PRESSED)
        assertEquals(0xFF0A0A0A.toInt(), BloodTheme.ON_ACCENT)
        assertEquals(0xFFFF4057.toInt(), BloodTheme.DANGER)
        assertEquals(0xFFFF4258.toInt(), BloodTheme.WARNING)
        assertEquals(0xFF5A5A5A.toInt(), BloodTheme.CONTROL_IDLE)
        assertEquals(0xFFE6E6E6.toInt(), BloodTheme.CONTROL_ACTIVE)

        assertEquals(0xFF131211.toInt(), BloodTheme.KEY_FILL_TOP)
        assertEquals(0xFF2A0F13.toInt(), BloodTheme.KEY_FILL_MID)
        assertEquals(0xFF3A1218.toInt(), BloodTheme.KEY_FILL_BASE)
    }

    @Test
    fun shapeAndMotionTokensMatchBrief() {
        assertEquals(4, BloodTheme.RADIUS_KEY_DP)
        assertEquals(2, BloodTheme.RADIUS_CHIP_DP)
        assertEquals(6, BloodTheme.RADIUS_WINDOW_DP)
        assertEquals(40L, BloodTheme.PRESS_FEEDBACK_MS)
        assertEquals(0.97f, BloodTheme.PRESS_SCALE, 0f)
        assertEquals(150L, BloodTheme.TRANSITION_MS)
        assertTrue(BloodTheme.RADIUS_KEY_DP in 2..6)
        assertTrue(BloodTheme.RADIUS_CHIP_DP in 2..6)
        assertTrue(BloodTheme.RADIUS_WINDOW_DP in 2..6)
    }

    @Test
    fun deltaDropShapeAndPressRevealTokensMatchBrief() {
        assertEquals(8f, BloodTheme.DROP_RADIUS_MIN_DP, 0f)
        assertEquals(12f, BloodTheme.DROP_RADIUS_MAX_DP, 0f)
        assertEquals(160L, BloodTheme.PRESS_REVEAL_MS)
        assertTrue(BloodTheme.PRESS_REVEAL_MS in 120L..180L)
        assertEquals(2, BloodTheme.PRESS_REVEAL_UPDATES)

        val density = 2.625f
        val letterKeySide = 36f * density
        val letterRadius = BloodTheme.dropCornerRadius(letterKeySide, density)
        assertTrue(letterRadius >= 8f * density - 0.001f)
        assertTrue(letterRadius <= 12f * density + 0.001f)

        // Wide keys clamp to the 12dp ceiling; tiny surfaces stay inside the side.
        assertEquals(12f * density, BloodTheme.dropCornerRadius(190f * density, density), 0.001f)
        val tiny = BloodTheme.dropCornerRadius(4f, density)
        assertTrue(tiny > 0f && tiny <= 4f * 0.42f + 0.001f)
        assertEquals(0f, BloodTheme.dropCornerRadius(0f, density), 0f)
    }

    @Test
    fun keyShapeCornerRadiiMatchSquareAndRoundGeometry() {
        assertTrue(BloodTheme.SQUARE_RADIUS_DP in 2f..3f)
        val density = 2.625f
        val letterMin = 34f * density
        val square = BloodTheme.keyShapeCornerRadius(KeyShape.SQUARE, letterMin, density)
        assertEquals(BloodTheme.SQUARE_RADIUS_DP * density, square, 0.001f)
        val tinySquare = BloodTheme.keyShapeCornerRadius(KeyShape.SQUARE, 4f, density)
        assertEquals(2f, tinySquare, 0.001f)
        // ROUND uses half the short side: circles on square keys and pills on wide keys.
        val roundSquare = BloodTheme.keyShapeCornerRadius(KeyShape.ROUND, 40f, density)
        assertEquals(20f, roundSquare, 0.001f)
        val roundPill = BloodTheme.keyShapeCornerRadius(KeyShape.ROUND, 62f * density, density)
        assertEquals(31f * density, roundPill, 0.001f)
        assertEquals(
            BloodTheme.dropCornerRadius(letterMin, density),
            BloodTheme.keyShapeCornerRadius(KeyShape.DROP, letterMin, density),
            0.001f,
        )
        assertEquals(0f, BloodTheme.keyShapeCornerRadius(KeyShape.ROUND, 0f, density), 0f)
    }

    @Test
    fun bloodPopupUsesDarkSurfaceAccentBorderAndReadableText() {
        val p = KeyboardPalettes.BLOOD
        assertEquals(BloodTheme.SURFACE, p.popupBackground)
        assertEquals(BloodTheme.ACCENT, p.popupBorder)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.popupText)
        assertTrue(BloodTheme.contrastRatio(p.popupText, p.popupBackground) >= 15.0)
        assertEquals(BloodTheme.ACCENT, p.popupSelectedFill)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.popupSelectedText)
        assertTrue(BloodTheme.contrastRatio(p.popupSelectedText, p.popupSelectedFill) >= 4.5)
        // Classic keeps the pre-K5 popup colors untouched.
        val classic = KeyboardPalettes.CLASSIC
        assertEquals(ClassicTheme.SURFACE, classic.popupBackground)
        assertEquals(ClassicTheme.ACCENT, classic.popupBorder)
    }

    @Test
    fun lerpColorInterpolatesAccentRedAndClamps() {
        assertEquals(
            BloodTheme.ACCENT,
            BloodTheme.lerpColor(BloodTheme.ACCENT, BloodTheme.ACCENT_PRESSED, 0f),
        )
        assertEquals(
            BloodTheme.ACCENT_PRESSED,
            BloodTheme.lerpColor(BloodTheme.ACCENT, BloodTheme.ACCENT_PRESSED, 1f),
        )
        assertEquals(
            0xFFE72B46.toInt(),
            BloodTheme.lerpColor(BloodTheme.ACCENT, BloodTheme.ACCENT_PRESSED, 0.5f),
        )
        assertEquals(
            BloodTheme.ACCENT,
            BloodTheme.lerpColor(BloodTheme.ACCENT, BloodTheme.ACCENT_PRESSED, -2f),
        )
        assertEquals(
            BloodTheme.ACCENT_PRESSED,
            BloodTheme.lerpColor(BloodTheme.ACCENT, BloodTheme.ACCENT_PRESSED, 3f),
        )
    }

    @Test
    fun relativeLuminanceAndContrastRatioAreExactForExtremes() {
        assertEquals(0.0, BloodTheme.relativeLuminance(0xFF000000.toInt()), 1e-9)
        assertEquals(1.0, BloodTheme.relativeLuminance(0xFFFFFFFF.toInt()), 1e-9)
        assertEquals(21.0, BloodTheme.contrastRatio(0xFFFFFFFF.toInt(), 0xFF000000.toInt()), 0.01)
        assertEquals(
            BloodTheme.contrastRatio(BloodTheme.ACCENT, BloodTheme.BACKGROUND),
            BloodTheme.contrastRatio(BloodTheme.BACKGROUND, BloodTheme.ACCENT),
            1e-9,
        )
    }

    @Test
    fun bloodTextContrastPassesAaOnSurfaces() {
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_PRIMARY, BloodTheme.SURFACE_ALT) >= 15.0)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_PRIMARY, BloodTheme.BACKGROUND) >= 15.0)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_PRIMARY, BloodTheme.SURFACE) >= 15.0)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_SECONDARY, BloodTheme.BACKGROUND) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_SECONDARY, BloodTheme.SURFACE) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_SECONDARY_ALT, BloodTheme.SURFACE_ALT) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_SECONDARY_ALT, BloodTheme.SURFACE) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.CODE_TEXT, BloodTheme.SURFACE) >= 7.0)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.ACCENT_PRESSED, BloodTheme.SURFACE) >= 4.5)
    }

    @Test
    fun onAccentContrastMatchesMeasuredPairings() {
        // Pressed red with ink text clears AA, and white text clears AA on idle #DC1F3A.
        // Ink on idle #DC1F3A sits around 4.05 and stays only on K5-pinned settings/selected
        // cells; key labels use white when idle and flip to ink once pressed red covers them.
        assertTrue(BloodTheme.contrastRatio(BloodTheme.ON_ACCENT, BloodTheme.ACCENT_PRESSED) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(BloodTheme.TEXT_PRIMARY, BloodTheme.ACCENT) >= 4.5)
        val idleInk = BloodTheme.contrastRatio(BloodTheme.ON_ACCENT, BloodTheme.ACCENT)
        assertTrue(idleInk >= 4.0)
    }

    @Test
    fun bloodKeysKeepAaContrastOnBloodGradientAndPressedRed() {
        val p = KeyboardPalettes.BLOOD
        for (surface in listOf(p.keyFill, BloodTheme.KEY_FILL_MID, BloodTheme.KEY_FILL_BASE)) {
            assertTrue(BloodTheme.contrastRatio(p.keyText, surface) >= 4.5)
        }
        // White letters keep a wide margin on the lightest blood pool.
        assertTrue(BloodTheme.contrastRatio(p.keyText, BloodTheme.KEY_FILL_BASE) >= 7.0)
        // Alternative hints (accents/dieresis) stay readable on the blood base too.
        assertTrue(BloodTheme.contrastRatio(p.hintText, BloodTheme.KEY_FILL_BASE) >= 4.5)
        // White idle labels and ink pressed labels on the two pinned reds clear AA.
        for (label in listOf(p.enterText, p.functionText, p.layerText, p.shiftOnceText)) {
            assertTrue(BloodTheme.contrastRatio(label, BloodTheme.ACCENT) >= 4.5)
        }
        assertTrue(BloodTheme.contrastRatio(p.shiftOnText, BloodTheme.ACCENT_PRESSED) >= 4.5)
        assertTrue(BloodTheme.contrastRatio(p.pressedText!!, BloodTheme.ACCENT_PRESSED) >= 4.5)
    }

    @Test
    fun bloodKeyboardPaletteMapsBriefColors() {
        val p = KeyboardPalettes.BLOOD
        assertEquals(BloodTheme.BACKGROUND, p.background)
        assertEquals(BloodTheme.SURFACE, p.stripBackground)
        assertEquals(BloodTheme.OUTLINE, p.stripBorder)
        assertEquals(BloodTheme.OUTLINE, p.stripDivider)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.stripText)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.stripCorrectionText)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.stripPressedFill)
        assertEquals(BloodTheme.ON_ACCENT, p.stripPressedText)
        assertEquals(BloodTheme.ACCENT, p.settingsFill)
        assertEquals(BloodTheme.ON_ACCENT, p.settingsText)

        assertEquals(BloodTheme.KEY_FILL_TOP, p.keyFill)
        assertEquals(BloodTheme.ACCENT, p.keyBorder)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.keyText)
        assertEquals(BloodTheme.ACCENT, p.functionFill)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.functionBorder)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.functionText)
        assertEquals(BloodTheme.ACCENT, p.layerFill)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.layerBorder)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.layerText)
        assertEquals(BloodTheme.TEXT_SECONDARY_ALT, p.hintText)

        assertEquals(BloodTheme.ACCENT, p.enterFill)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.enterText)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.pressedFill)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.pressedBorder)
        assertEquals(BloodTheme.ON_ACCENT, p.pressedText)
        assertEquals(BloodTheme.ACCENT, p.shiftOnceFill)
        assertEquals(BloodTheme.TEXT_PRIMARY, p.shiftOnceText)
        assertEquals(BloodTheme.ACCENT_PRESSED, p.shiftOnFill)
        assertEquals(BloodTheme.ON_ACCENT, p.shiftOnText)

        assertEquals(BloodTheme.RADIUS_KEY_DP, p.keyRadiusDp)
        assertEquals(BloodTheme.RADIUS_CHIP_DP, p.chipRadiusDp)
        assertEquals(BloodTheme.RADIUS_WINDOW_DP, p.windowRadiusDp)
    }

    @Test
    fun classicPalettePreservesPreK5Look() {
        assertEquals(0xFF090909.toInt(), ClassicTheme.BACKGROUND)
        assertEquals(0xFF131211.toInt(), ClassicTheme.SURFACE_ALT)
        assertEquals(0xFF343230.toInt(), ClassicTheme.KEY_BORDER)
        assertEquals(0xFF343230.toInt(), ClassicTheme.KEY_PRESSED)
        assertEquals(0xFF1A1918.toInt(), ClassicTheme.KEY_ALTERNATE)
        assertEquals(0xFFA2A2A2.toInt(), ClassicTheme.TEXT_MUTED)
        assertEquals(0xFFB8B8B8.toInt(), ClassicTheme.TEXT_SETTINGS_DIM)
        assertEquals(0xFFF23652.toInt(), ClassicTheme.ACCENT_LIGHT)
        assertEquals(0xFFFFD166.toInt(), ClassicTheme.STATUS)

        val p = KeyboardPalettes.CLASSIC
        assertEquals(ClassicTheme.BACKGROUND, p.background)
        assertEquals(ClassicTheme.SURFACE_ALT, p.keyFill)
        assertEquals(ClassicTheme.KEY_BORDER, p.keyBorder)
        assertEquals(ClassicTheme.KEY_PRESSED, p.pressedFill)
        assertEquals(ClassicTheme.ACCENT, p.pressedBorder)
        assertNull(p.pressedText)
        assertEquals(ClassicTheme.SURFACE_ALT, p.enterFill)
        assertEquals(ClassicTheme.TEXT_PRIMARY, p.enterText)
        assertEquals(ClassicTheme.KEY_ALTERNATE, p.layerFill)
        assertEquals(2, p.keyRadiusDp)
        assertEquals(2, p.chipRadiusDp)
        assertEquals(4, p.windowRadiusDp)
    }

    @Test
    fun classicPaletteSharesKeyShapeGeometryWithBlood() {
        val density = 2.625f
        val minSide = 46f * density
        for (shape in KeyShape.entries) {
            assertEquals(shape, KeyShape.forTheme(KeyboardTheme.CLASSIC, shape))
            assertEquals(shape, KeyShape.forTheme(KeyboardTheme.BLOOD, shape))
            val radius = BloodTheme.keyShapeCornerRadius(shape, minSide, density)
            when (shape) {
                KeyShape.DROP -> assertEquals(BloodTheme.dropCornerRadius(minSide, density), radius, 0.001f)
                KeyShape.SQUARE -> assertEquals(BloodTheme.SQUARE_RADIUS_DP * density, radius, 0.001f)
                KeyShape.ROUND -> assertEquals(minSide / 2f, radius, 0.001f)
            }
        }
        assertEquals(ClassicTheme.SURFACE_ALT, KeyboardPalettes.CLASSIC.keyFill)
    }

    @Test
    fun paletteSelectionFollowsThemeEnum() {
        assertEquals(KeyboardPalettes.BLOOD, KeyboardPalettes.forTheme(KeyboardTheme.BLOOD))
        assertEquals(KeyboardPalettes.CLASSIC, KeyboardPalettes.forTheme(KeyboardTheme.CLASSIC))
        assertEquals(SettingsPalettes.BLOOD, SettingsPalettes.forTheme(KeyboardTheme.BLOOD))
        assertEquals(SettingsPalettes.CLASSIC, SettingsPalettes.forTheme(KeyboardTheme.CLASSIC))
    }

    @Test
    fun settingsPalettesUseBloodAndClassicTokens() {
        val blood = SettingsPalettes.BLOOD
        assertEquals(BloodTheme.PAGE_BACKGROUND, blood.pageBackground)
        assertEquals(BloodTheme.SURFACE, blood.cardBackground)
        assertEquals(BloodTheme.OUTLINE, blood.cardBorder)
        assertEquals(BloodTheme.RADIUS_WINDOW_DP, blood.cardRadiusDp)
        assertEquals(BloodTheme.SURFACE_ALT, blood.fieldBackground)
        assertEquals(BloodTheme.OUTLINE_STRONG, blood.fieldBorder)
        assertEquals(BloodTheme.RADIUS_CHIP_DP, blood.fieldRadiusDp)
        assertEquals(BloodTheme.TEXT_PRIMARY, blood.textPrimary)
        assertEquals(BloodTheme.TEXT_SECONDARY, blood.textSecondary)
        assertEquals(BloodTheme.ACCENT, blood.accent)
        assertEquals(BloodTheme.ON_ACCENT, blood.onAccent)
        assertEquals(BloodTheme.OUTLINE, blood.divider)

        val classic = SettingsPalettes.CLASSIC
        assertEquals(ClassicTheme.PAGE_BACKGROUND, classic.pageBackground)
        assertEquals(ClassicTheme.PAGE_BACKGROUND, classic.cardBackground)
        assertEquals(0, classic.cardRadiusDp)
        assertEquals(ClassicTheme.TEXT_SETTINGS_DIM, classic.textSecondary)
        assertEquals(ClassicTheme.ACCENT_LIGHT, classic.accent)
        assertEquals(ClassicTheme.STATUS, classic.status)
        assertEquals(ClassicTheme.DIVIDER, classic.divider)
    }

    @Test
    fun settingsPalettesKeepRequiredContrast() {
        for (palette in listOf(SettingsPalettes.BLOOD, SettingsPalettes.CLASSIC)) {
            assertTrue(BloodTheme.contrastRatio(palette.textPrimary, palette.pageBackground) >= 7.0)
            assertTrue(BloodTheme.contrastRatio(palette.textSecondary, palette.pageBackground) >= 4.5)
            assertNotNull(palette)
        }
    }
}
