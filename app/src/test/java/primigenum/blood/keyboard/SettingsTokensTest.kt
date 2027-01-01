package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTokensTest {

    private val themes = listOf(
        "BLOOD" to SettingsTokens.BLOOD,
        "CLASSIC" to SettingsTokens.CLASSIC,
    )

    private fun ratio(foreground: Int, background: Int): Double =
        BloodTheme.contrastRatio(foreground, background)

    private fun assertReadable(where: String, foreground: Int, background: Int) {
        val value = ratio(foreground, background)
        assertTrue(
            "$where contrast ${"%.3f".format(java.util.Locale.ROOT, value)} < 4.5",
            value >= 4.5,
        )
    }

    private fun forEachTheme(check: (String, SettingsPanelTokens) -> Unit) {
        themes.forEach { (name, tokens) -> check(name, tokens) }
    }

    // 1. theme selection

    @Test
    fun forThemeReturnsMatchingPanelTokens() {
        assertSame(SettingsTokens.BLOOD, SettingsTokens.forTheme(KeyboardTheme.BLOOD))
        assertSame(SettingsTokens.CLASSIC, SettingsTokens.forTheme(KeyboardTheme.CLASSIC))
    }

    @Test
    fun bloodTokensMatchProposalCMockup() {
        val tokens = SettingsTokens.BLOOD
        assertEquals(0xFF090909.toInt(), tokens.page)
        assertEquals(0xFFF23652.toInt(), tokens.heroCode)
        assertEquals(0xFFDC1F3A.toInt(), tokens.segSelectedFill)
        assertEquals(0xFFFFFFFF.toInt(), tokens.segSelectedText)
        assertEquals(0xFFFF4057.toInt(), tokens.dangerText)
        assertTrue(tokens.heroGradient)
        assertTrue(tokens.heroRadiusDp > 0)
        assertTrue(tokens.cardRadiusDp > 0)
        assertTrue(tokens.swatchRadiusDp > 0)
        assertEquals(999, tokens.buttonRadiusDp)
        assertEquals(38, tokens.iconButtonDp)
        assertEquals(19, tokens.iconButtonRadiusDp)
    }

    @Test
    fun classicTokensKeepFlatSquareLookWithoutGradient() {
        val tokens = SettingsTokens.CLASSIC
        assertFalse(tokens.heroGradient)
        assertEquals(tokens.heroStart, tokens.heroEnd)
        assertEquals(0, tokens.heroRadiusDp)
        assertEquals(0, tokens.cardRadiusDp)
        assertEquals(0, tokens.segRadiusDp)
        assertEquals(0, tokens.buttonRadiusDp)
        assertEquals(0, tokens.iconButtonRadiusDp)
        assertEquals(0, tokens.swatchRadiusDp)
        assertEquals(0, tokens.halo)
    }

    @Test
    fun rowsMeetMinimumTouchHeight() {
        forEachTheme { name, tokens ->
            assertTrue("$name rowMinHeightDp=${tokens.rowMinHeightDp}", tokens.rowMinHeightDp >= 48)
        }
    }

    // 2. composite

    @Test
    fun compositeBlendsAlphaOverOpaqueBackground() {
        assertEquals(0xFFFFFFFF.toInt(), SettingsTokens.composite(0xFFFFFFFF.toInt(), 0xFF000000.toInt()))
        assertEquals(0xFF000000.toInt(), SettingsTokens.composite(0x00000000, 0xFF000000.toInt()))
        assertEquals(0xFF808080.toInt(), SettingsTokens.composite(0x80FFFFFF.toInt(), 0xFF000000.toInt()))
        val blended = SettingsTokens.composite(0x33DC1F3A, 0xFF121010.toInt())
        assertEquals(0xFF shl 24, blended and 0xFF000000.toInt())
    }

    // 3. WCAG contrast on normal-size text pairs (>= 4.5:1)

    @Test
    fun textOnCardsAndPageMeetsContrastInBothThemes() {
        forEachTheme { name, tokens ->
            assertReadable("$name label/card", tokens.label, tokens.cardFill)
            assertReadable("$name sub/card", tokens.sub, tokens.cardFill)
            assertReadable("$name value/card", tokens.value, tokens.cardFill)
            assertReadable("$name label/page", tokens.label, tokens.page)
            assertReadable("$name sub/page", tokens.sub, tokens.page)
            assertReadable("$name value/page", tokens.value, tokens.page)
            assertReadable("$name sectionTitle/page", tokens.sectionTitle, tokens.page)
            assertReadable("$name note/page", tokens.note, tokens.page)
            assertReadable("$name footer/page", tokens.footer, tokens.page)
            assertReadable("$name topBrand/page", tokens.topBrand, tokens.page)
        }
    }

    @Test
    fun heroTextMeetsContrastOnBothGradientEnds() {
        forEachTheme { name, tokens ->
            listOf("heroStart" to tokens.heroStart, "heroEnd" to tokens.heroEnd).forEach { (stop, background) ->
                assertReadable("$name heroEyebrow/$stop", tokens.heroEyebrow, background)
                assertReadable("$name heroName/$stop", tokens.heroName, background)
                assertReadable("$name heroMeta/$stop", tokens.heroMeta, background)
                assertReadable("$name heroCode/$stop", tokens.heroCode, background)
            }
        }
    }

    @Test
    fun badgesAndTonalButtonsMeetContrastOverTheirBlendedFills() {
        forEachTheme { name, tokens ->
            assertReadable("$name badgeText/badgeFill", tokens.badgeText, tokens.badgeFill)
            assertReadable(
                "$name badgeOnText/badgeOnFill",
                tokens.badgeOnText,
                SettingsTokens.composite(tokens.badgeOnFill, tokens.cardFill),
            )
            assertReadable("$name badgeOffText/badgeOffFill", tokens.badgeOffText, tokens.badgeOffFill)
            assertReadable(
                "$name tonalText/tonalFill",
                tokens.tonalText,
                SettingsTokens.composite(tokens.tonalFill, tokens.cardFill),
            )
            assertReadable(
                "$name tonalText/page",
                tokens.tonalText,
                SettingsTokens.composite(tokens.tonalFill, tokens.page),
            )
            assertReadable(
                "$name ctaText/ctaFill",
                tokens.ctaText,
                SettingsTokens.composite(tokens.ctaFill, tokens.cardFill),
            )
            assertReadable(
                "$name ctaText/page",
                tokens.ctaText,
                SettingsTokens.composite(tokens.ctaFill, tokens.page),
            )
        }
    }

    @Test
    fun segmentsSwitchAndDangerRowsMeetContrast() {
        forEachTheme { name, tokens ->
            assertReadable("$name segSelectedText/segSelectedFill", tokens.segSelectedText, tokens.segSelectedFill)
            assertReadable("$name segText/segFill", tokens.segText, tokens.segFill)
            assertReadable(
                "$name dangerText/dangerFill",
                tokens.dangerText,
                SettingsTokens.composite(tokens.dangerFill, tokens.cardFill),
            )
            assertReadable(
                "$name dangerText/page",
                tokens.dangerText,
                SettingsTokens.composite(tokens.dangerFill, tokens.page),
            )
            assertReadable("$name iconButtonIcon/iconButtonFill", tokens.iconButtonIcon, tokens.iconButtonFill)
            assertReadable("$name rowIconTint/rowIconFill", tokens.rowIconTint, tokens.rowIconFill)
        }
    }
}
