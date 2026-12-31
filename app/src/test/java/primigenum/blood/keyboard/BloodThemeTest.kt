package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    }

    @Test
    fun deltaDropShapeAndPressRevealTokensMatchBrief() {
        assertEquals(8f, BloodTheme.DROP_RADIUS_MIN_DP, 0f)
        assertEquals(12f, BloodTheme.DROP_RADIUS_MAX_DP, 0f)
        assertEquals(160L, BloodTheme.PRESS_REVEAL_MS)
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
    fun wordMarkTokensKeepRedUnderlineReadableInBothThemes() {
        assertEquals(BloodTheme.KEY_FILL_MID, KeyboardPalettes.BLOOD.wordChipFill)
        assertEquals(BloodTheme.TEXT_PRIMARY, KeyboardPalettes.BLOOD.wordChipText)
        assertEquals(BloodTheme.DANGER, KeyboardPalettes.BLOOD.wordUnderline)
        assertEquals(ClassicTheme.SHIFT_ONCE_BG, KeyboardPalettes.CLASSIC.wordChipFill)
        assertEquals(ClassicTheme.TEXT_PRIMARY, KeyboardPalettes.CLASSIC.wordChipText)
        assertEquals(BloodTheme.DANGER, KeyboardPalettes.CLASSIC.wordUnderline)
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            assertTrue(BloodTheme.contrastRatio(base.wordChipText, base.wordChipFill) >= 4.5)
            assertTrue(BloodTheme.contrastRatio(base.wordUnderline, base.wordChipFill) >= 4.5)
            assertTrue(BloodTheme.contrastRatio(base.wordUnderline, base.stripBackground) >= 4.5)
            assertTrue(BloodTheme.contrastRatio(base.wordUnderline, base.popupBackground) >= 4.5)
            val overridden = KeyboardPalettes.forSettings(theme, "#00ff00")
            assertEquals(base.wordChipFill, overridden.wordChipFill)
            assertEquals(base.wordChipText, overridden.wordChipText)
            assertEquals(base.wordUnderline, overridden.wordUnderline)
        }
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
        }
    }

    @Test
    fun currencyKeyUsesOwnGoldTokensAndReadableTextInBothThemes() {
        assertEquals(0xFFFFD166.toInt(), BloodTheme.CURRENCY_FILL)
        assertEquals(0xFFFFF1C1.toInt(), BloodTheme.CURRENCY_BORDER)
        assertEquals(0xFF0A0A0A.toInt(), BloodTheme.CURRENCY_TEXT)
        assertEquals(0xFFE0A82E.toInt(), BloodTheme.CURRENCY_PRESSED_FILL)
        assertEquals(0xFFFFF1C1.toInt(), BloodTheme.CURRENCY_PRESSED_BORDER)

        for (palette in listOf(KeyboardPalettes.BLOOD, KeyboardPalettes.CLASSIC)) {
            assertEquals(BloodTheme.CURRENCY_FILL, palette.currencyFill)
            assertEquals(BloodTheme.CURRENCY_BORDER, palette.currencyBorder)
            assertEquals(BloodTheme.CURRENCY_TEXT, palette.currencyText)
            assertEquals(BloodTheme.CURRENCY_PRESSED_FILL, palette.currencyPressedFill)
            assertEquals(BloodTheme.CURRENCY_PRESSED_BORDER, palette.currencyPressedBorder)
            assertTrue(BloodTheme.contrastRatio(palette.currencyText, palette.currencyFill) >= 4.5)
            assertTrue(
                BloodTheme.contrastRatio(palette.currencyText, palette.currencyPressedFill) >= 4.5,
            )
        }
    }

    @Test
    fun forSettingsWithoutOverrideReturnsBasePaletteWithCurrentRevealDefaults() {
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.pressRevealStart)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.pressRevealEnd)
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.CLASSIC.pressRevealStart)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.CLASSIC.pressRevealEnd)
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            assertSame(base, KeyboardPalettes.forSettings(theme, null))
            assertSame(base, KeyboardPalettes.forSettings(theme, ""))
            assertSame(base, KeyboardPalettes.forSettings(theme, "not-a-color"))
            assertSame(base, KeyboardPalettes.forSettings(theme, "#00FF00AA"))
            assertSame(base, KeyboardPalettes.forSettings(theme, "00FF00"))
            assertEquals(base, KeyboardPalettes.forSettings(theme, null))
            assertSame(base, KeyboardPalettes.forSettings(theme, null, null))
            assertSame(base, KeyboardPalettes.forSettings(theme, "", ""))
            assertSame(base, KeyboardPalettes.forSettings(theme, "not-a-color", "#GGGGGG"))
            assertSame(base, KeyboardPalettes.forSettings(theme, "#00FF00AA", "00FF00"))
            assertEquals(base, KeyboardPalettes.forSettings(theme, null, null))
        }
    }

    @Test
    fun bloodBorderOverrideDerivesPressedWhitenAndTintsAccentFills() {
        val base = KeyboardPalettes.BLOOD
        val color = 0xFF00FF00.toInt()
        val pressed = BloodTheme.lerpColor(color, 0xFFFFFFFF.toInt(), 0.15f)
        assertEquals(0xFF26FF26.toInt(), pressed)
        val accentText = KeyboardPalettes.contrastTextOn(color)
        val pressedText = KeyboardPalettes.contrastTextOn(pressed)

        val p = KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, "#00ff00")
        assertEquals(color, p.keyBorder)
        for (border in listOf(
            p.functionBorder,
            p.layerBorder,
            p.enterBorder,
            p.shiftOnceBorder,
            p.shiftOnBorder,
            p.pressedBorder,
        )) {
            assertEquals(pressed, border)
        }
        assertEquals(color, p.popupBorder)
        assertEquals(color, p.pressRevealStart)
        assertEquals(pressed, p.pressRevealEnd)
        assertEquals(
            base.copy(
                keyBorder = color,
                functionBorder = pressed,
                layerBorder = pressed,
                enterBorder = pressed,
                shiftOnceBorder = pressed,
                shiftOnBorder = pressed,
                pressedBorder = pressed,
                popupBorder = color,
                pressRevealStart = color,
                pressRevealEnd = pressed,
                functionFill = color,
                layerFill = color,
                enterFill = color,
                shiftOnceFill = color,
                shiftOnFill = pressed,
                stripPressedFill = color,
                popupSelectedFill = color,
                stripCorrectionText = color,
                functionText = accentText,
                layerText = accentText,
                enterText = accentText,
                shiftOnceText = accentText,
                shiftOnText = pressedText,
            ),
            p,
        )
        assertEquals(base.stripBorder, p.stripBorder)
        assertEquals(base.stripMutedText, p.stripMutedText)
        assertEquals(base.currencyBorder, p.currencyBorder)
        assertEquals(base.currencyFill, p.currencyFill)
        assertEquals(base.currencyPressedFill, p.currencyPressedFill)
        assertEquals(base.currencyText, p.currencyText)
        assertEquals(base.keyFill, p.keyFill)
        assertEquals(base.keyText, p.keyText)
        assertEquals(base.spaceText, p.spaceText)
        assertEquals(base.hintText, p.hintText)
        assertEquals(base.popupBackground, p.popupBackground)
        assertEquals(base.popupText, p.popupText)
        assertEquals(base.popupSelectedText, p.popupSelectedText)
        assertEquals(base.wordChipFill, p.wordChipFill)
        assertEquals(base.wordChipText, p.wordChipText)
        assertEquals(base.wordUnderline, p.wordUnderline)

        // Constants stay untouched after deriving any override.
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.keyBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.functionBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.layerBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.enterBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.shiftOnceBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.shiftOnBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.pressedBorder)
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.popupBorder)
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.pressRevealStart)
        assertEquals(BloodTheme.ACCENT_PRESSED, KeyboardPalettes.BLOOD.pressRevealEnd)
    }

    @Test
    fun classicBorderOverrideDerivesPressedAccentWhitenAndTintsAccentFills() {
        val base = KeyboardPalettes.CLASSIC
        val color = 0xFF00FF00.toInt()
        val pressed = BloodTheme.lerpColor(color, 0xFFFFFFFF.toInt(), 0.15f)
        assertEquals(0xFF26FF26.toInt(), pressed)
        val accentText = KeyboardPalettes.contrastTextOn(color)
        val pressedText = KeyboardPalettes.contrastTextOn(pressed)

        val p = KeyboardPalettes.forSettings(KeyboardTheme.CLASSIC, "#00ff00")
        assertEquals(color, p.keyBorder)
        assertEquals(color, p.functionBorder)
        assertEquals(color, p.layerBorder)
        assertEquals(color, p.enterBorder)
        assertEquals(color, p.shiftOnceBorder)
        assertEquals(color, p.shiftOnBorder)
        assertEquals(pressed, p.pressedBorder)
        assertEquals(color, p.popupBorder)
        assertEquals(base.pressRevealStart, p.pressRevealStart)
        assertEquals(base.pressRevealEnd, p.pressRevealEnd)
        assertEquals(
            base.copy(
                keyBorder = color,
                functionBorder = color,
                layerBorder = color,
                enterBorder = color,
                shiftOnceBorder = color,
                shiftOnBorder = color,
                pressedBorder = pressed,
                popupBorder = color,
                functionFill = color,
                layerFill = color,
                enterFill = color,
                shiftOnceFill = color,
                shiftOnFill = pressed,
                stripPressedFill = color,
                popupSelectedFill = color,
                stripCorrectionText = color,
                functionText = accentText,
                layerText = accentText,
                enterText = accentText,
                shiftOnceText = accentText,
                shiftOnText = pressedText,
            ),
            p,
        )
        assertEquals(ClassicTheme.KEY_BORDER, p.stripBorder)
        assertEquals(base.stripMutedText, p.stripMutedText)
        assertEquals(base.currencyBorder, p.currencyBorder)
        assertEquals(base.currencyFill, p.currencyFill)
        assertEquals(base.currencyPressedFill, p.currencyPressedFill)
        assertEquals(base.currencyText, p.currencyText)
        assertEquals(base.keyFill, p.keyFill)
        assertEquals(base.keyText, p.keyText)
        assertEquals(base.pressedFill, p.pressedFill)
        assertEquals(base.spaceText, p.spaceText)
        assertEquals(base.hintText, p.hintText)
        assertEquals(base.popupBackground, p.popupBackground)
        assertEquals(base.popupText, p.popupText)
        assertEquals(base.popupSelectedText, p.popupSelectedText)
        assertEquals(base.wordChipFill, p.wordChipFill)
        assertEquals(base.wordChipText, p.wordChipText)
        assertEquals(base.wordUnderline, p.wordUnderline)

        // Without an override Classic keeps its red pressed/popup borders.
        assertSame(base, KeyboardPalettes.forSettings(KeyboardTheme.CLASSIC, null))
        assertEquals(ClassicTheme.ACCENT, base.pressedBorder)
        assertEquals(ClassicTheme.ACCENT, base.popupBorder)
        assertEquals(ClassicTheme.KEY_BORDER, base.keyBorder)
    }

    @Test
    fun borderOverridesDerivePerThemeForDistinctColorsWithoutMutatingBasePalettes() {
        val bloodBase = KeyboardPalettes.BLOOD
        val classicBase = KeyboardPalettes.CLASSIC
        val colors = listOf("#00FF00", "#3366CC")
        for (raw in colors) {
            val color = HexColor.toArgb(raw)!!
            val pressed = BloodTheme.lerpColor(color, 0xFFFFFFFF.toInt(), 0.15f)
            val blood = KeyboardPalettes.forSettings(KeyboardTheme.BLOOD, raw.lowercase())
            val classic = KeyboardPalettes.forSettings(KeyboardTheme.CLASSIC, raw.lowercase())
            assertEquals(color, blood.keyBorder)
            assertEquals(pressed, blood.functionBorder)
            assertEquals(pressed, blood.pressedBorder)
            assertEquals(color, blood.popupBorder)
            assertEquals(color, blood.pressRevealStart)
            assertEquals(pressed, blood.pressRevealEnd)
            assertEquals(color, classic.keyBorder)
            assertEquals(color, classic.functionBorder)
            assertEquals(pressed, classic.pressedBorder)
            assertEquals(color, classic.popupBorder)
            assertEquals(classicBase.pressRevealStart, classic.pressRevealStart)
            assertEquals(classicBase.pressRevealEnd, classic.pressRevealEnd)
            assertEquals(bloodBase.stripBorder, blood.stripBorder)
            assertEquals(classicBase.stripBorder, classic.stripBorder)
            assertTrue(
                blood.functionBorder != classic.functionBorder ||
                    blood.pressRevealStart != classic.pressRevealStart,
            )
            for (palette in listOf(blood, classic)) {
                assertEquals(bloodBase.currencyFill, palette.currencyFill)
                assertEquals(bloodBase.currencyBorder, palette.currencyBorder)
                assertEquals(bloodBase.currencyPressedFill, palette.currencyPressedFill)
                assertEquals(bloodBase.currencyPressedBorder, palette.currencyPressedBorder)
            }
        }
        assertEquals(KeyboardPalettes.BLOOD, bloodBase)
        assertEquals(KeyboardPalettes.CLASSIC, classicBase)
        assertEquals(BloodTheme.ACCENT, bloodBase.keyBorder)
        assertEquals(BloodTheme.ACCENT_PRESSED, bloodBase.functionBorder)
        assertEquals(ClassicTheme.KEY_BORDER, classicBase.keyBorder)
        assertEquals(ClassicTheme.ACCENT, classicBase.pressedBorder)
        assertEquals(ClassicTheme.ACCENT, classicBase.popupBorder)
    }

    @Test
    fun contrastTextOnPicksWhiteOrBlackByHigherWcagRatio() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        assertEquals(black, KeyboardPalettes.contrastTextOn(white))
        assertEquals(white, KeyboardPalettes.contrastTextOn(black))
        val samples = listOf(
            "#000000", "#FFFFFF", "#FF0000", "#00FF00", "#0000FF",
            "#FFFF00", "#00FFFF", "#FF00FF", "#3366CC", "#808080",
            "#C0C0C0", "#0A0A0A", "#DC1F3A", "#F23652", "#2B1216",
        )
        for (raw in samples) {
            val fill = HexColor.toArgb(raw)!!
            val onWhite = BloodTheme.contrastRatio(white, fill)
            val onBlack = BloodTheme.contrastRatio(black, fill)
            val chosen = KeyboardPalettes.contrastTextOn(fill)
            val chosenRatio = BloodTheme.contrastRatio(chosen, fill)
            assertTrue("fill=$raw ratio=$chosenRatio", chosenRatio >= 4.5)
            assertTrue("fill=$raw chosen=$chosen", chosenRatio >= maxOf(onWhite, onBlack) - 1e-9)
            assertEquals(if (onWhite >= onBlack) white else black, chosen)
        }
    }

    @Test
    fun accentOnlyTintsAccentFillsAndDerivesReadableContrastText() {
        val colors = listOf("#00FF00", "#3366CC", "#FFFF00", "#1A1A1A")
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            for (raw in colors) {
                val accent = HexColor.toArgb(raw)!!
                val pressed = BloodTheme.lerpColor(accent, 0xFFFFFFFF.toInt(), 0.15f)
                val p = KeyboardPalettes.forSettings(theme, raw)
                assertEquals(accent, p.functionFill)
                assertEquals(accent, p.layerFill)
                assertEquals(accent, p.enterFill)
                assertEquals(accent, p.shiftOnceFill)
                assertEquals(pressed, p.shiftOnFill)
                assertEquals(accent, p.stripPressedFill)
                assertEquals(accent, p.popupSelectedFill)
                assertEquals(accent, p.stripCorrectionText)
                assertEquals(KeyboardPalettes.contrastTextOn(accent), p.functionText)
                assertEquals(KeyboardPalettes.contrastTextOn(accent), p.layerText)
                assertEquals(KeyboardPalettes.contrastTextOn(accent), p.enterText)
                assertEquals(KeyboardPalettes.contrastTextOn(accent), p.shiftOnceText)
                assertEquals(KeyboardPalettes.contrastTextOn(pressed), p.shiftOnText)
                for (text in listOf(
                    p.functionText,
                    p.layerText,
                    p.enterText,
                    p.shiftOnceText,
                )) {
                    assertTrue(BloodTheme.contrastRatio(text, accent) >= 4.5)
                }
                assertTrue(BloodTheme.contrastRatio(p.shiftOnText, pressed) >= 4.5)
                // Protected fields stay at their theme values.
                assertEquals(base.keyFill, p.keyFill)
                assertEquals(base.keyText, p.keyText)
                assertEquals(base.spaceText, p.spaceText)
                assertEquals(base.hintText, p.hintText)
                assertEquals(base.stripBackground, p.stripBackground)
                assertEquals(base.stripBorder, p.stripBorder)
                assertEquals(base.stripDivider, p.stripDivider)
                assertEquals(base.stripMutedText, p.stripMutedText)
                assertEquals(base.currencyFill, p.currencyFill)
                assertEquals(base.currencyBorder, p.currencyBorder)
                assertEquals(base.currencyText, p.currencyText)
                assertEquals(base.currencyPressedFill, p.currencyPressedFill)
                assertEquals(base.currencyPressedBorder, p.currencyPressedBorder)
                assertEquals(base.popupBackground, p.popupBackground)
                assertEquals(base.popupText, p.popupText)
                assertEquals(base.popupSelectedText, p.popupSelectedText)
                assertEquals(base.wordChipFill, p.wordChipFill)
                assertEquals(base.wordChipText, p.wordChipText)
                assertEquals(base.wordUnderline, p.wordUnderline)
            }
        }
    }

    @Test
    fun textColorOverrideChangesOnlyKeycapLabelsAndIgnoresInvalidAccent() {
        val label = HexColor.toArgb("#FF8800")!!
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            for (border in listOf(null, "", "not-a-color", "#00FF00AA")) {
                val p = KeyboardPalettes.forSettings(theme, border, "#ff8800")
                assertEquals(
                    base.copy(
                        keyText = label,
                        functionText = label,
                        layerText = label,
                        enterText = label,
                        shiftOnceText = label,
                        shiftOnText = label,
                        spaceText = label,
                        hintText = label,
                    ),
                    p,
                )
                assertEquals(base.stripCorrectionText, p.stripCorrectionText)
                assertEquals(base.stripPressedText, p.stripPressedText)
                assertEquals(base.popupText, p.popupText)
                assertEquals(base.popupSelectedText, p.popupSelectedText)
                assertEquals(base.wordChipText, p.wordChipText)
            }
        }
    }

    @Test
    fun textColorWinsOverDerivedContrastWhileAccentStillTintsFills() {
        val accentRaw = "#00FF00"
        val accent = HexColor.toArgb(accentRaw)!!
        val label = HexColor.toArgb("#FFFFFF")!!
        val derived = KeyboardPalettes.contrastTextOn(accent)
        assertTrue("sample must differ from derived", derived != label)
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            val accentOnly = KeyboardPalettes.forSettings(theme, accentRaw)
            val both = KeyboardPalettes.forSettings(theme, accentRaw, "#ffffff")
            assertEquals(accentOnly.functionFill, both.functionFill)
            assertEquals(accentOnly.layerFill, both.layerFill)
            assertEquals(accentOnly.enterFill, both.enterFill)
            assertEquals(accentOnly.shiftOnceFill, both.shiftOnceFill)
            assertEquals(accentOnly.shiftOnFill, both.shiftOnFill)
            assertEquals(accentOnly.stripPressedFill, both.stripPressedFill)
            assertEquals(accentOnly.popupSelectedFill, both.popupSelectedFill)
            assertEquals(accentOnly.stripCorrectionText, both.stripCorrectionText)
            assertEquals(accentOnly.keyBorder, both.keyBorder)
            assertEquals(accentOnly.functionBorder, both.functionBorder)
            assertEquals(accentOnly.pressedBorder, both.pressedBorder)
            assertEquals(accentOnly.pressRevealStart, both.pressRevealStart)
            assertEquals(accentOnly.pressRevealEnd, both.pressRevealEnd)
            assertEquals(label, both.keyText)
            assertEquals(label, both.functionText)
            assertEquals(label, both.layerText)
            assertEquals(label, both.enterText)
            assertEquals(label, both.shiftOnceText)
            assertEquals(label, both.shiftOnText)
            assertEquals(label, both.spaceText)
            assertEquals(label, both.hintText)
            assertEquals(base.popupText, both.popupText)
            assertEquals(base.popupSelectedText, both.popupSelectedText)
            assertEquals(base.stripPressedText, both.stripPressedText)
            assertEquals(accent, both.stripCorrectionText)
        }
        // Base palettes must never be mutated by override derivation.
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.keyBorder)
        assertEquals(BloodTheme.ACCENT, KeyboardPalettes.BLOOD.functionFill)
        assertEquals(ClassicTheme.KEY_BORDER, KeyboardPalettes.CLASSIC.keyBorder)
        assertEquals(ClassicTheme.SURFACE_ALT, KeyboardPalettes.CLASSIC.functionFill)
        assertNull(KeyboardPalettes.CLASSIC.pressedText)
    }

    @Test
    fun topOneStripHighlightUsesAccentWithAaContrastAndBoldInDefaultPalettes() {
        for (theme in KeyboardTheme.entries) {
            val palette = KeyboardPalettes.forTheme(theme)
            val style = SuggestionStripHighlight.topOne(palette)
            assertTrue(style.bold)
            assertEquals(palette.stripPressedFill, style.textColor)
            assertEquals(style.textColor, style.outlineColor)
            assertTrue(
                BloodTheme.contrastRatio(style.textColor, palette.stripBackground) >=
                    SuggestionStripHighlight.MIN_TEXT_CONTRAST,
            )
        }
    }

    @Test
    fun topOneStripHighlightKeepsAccentWhenCustomAccentHasAaContrast() {
        val accentRaw = "#00FF00"
        val accent = HexColor.toArgb(accentRaw)!!
        for (theme in KeyboardTheme.entries) {
            val palette = KeyboardPalettes.forSettings(theme, accentRaw)
            val style = SuggestionStripHighlight.topOne(palette)
            assertTrue(style.bold)
            assertEquals(accent, style.textColor)
            assertTrue(
                BloodTheme.contrastRatio(style.textColor, palette.stripBackground) >=
                    SuggestionStripHighlight.MIN_TEXT_CONTRAST,
            )
        }
    }

    @Test
    fun topOneStripHighlightFallsBackToThemeTextWhenCustomAccentIsUnreadable() {
        for (theme in KeyboardTheme.entries) {
            val base = KeyboardPalettes.forTheme(theme)
            for (accentRaw in listOf("#000000", "#0C0C0C", "#101010")) {
                val palette = KeyboardPalettes.forSettings(theme, accentRaw)
                val accent = HexColor.toArgb(accentRaw)!!
                assertTrue(
                    BloodTheme.contrastRatio(accent, palette.stripBackground) <
                        SuggestionStripHighlight.MIN_TEXT_CONTRAST,
                )
                val style = SuggestionStripHighlight.topOne(palette)
                assertEquals(base.stripText, style.textColor)
                assertEquals(style.textColor, style.outlineColor)
                // Bold stays as the non-color cue after the accent fallback.
                assertTrue(style.bold)
                assertTrue(
                    BloodTheme.contrastRatio(style.textColor, palette.stripBackground) >=
                        SuggestionStripHighlight.MIN_TEXT_CONTRAST,
                )
            }
        }
    }
}
