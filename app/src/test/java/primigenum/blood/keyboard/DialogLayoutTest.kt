package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Test

class DialogLayoutTest {

    @Test
    fun safeAreaHeightSubtractsSystemBarInsets() {
        // 1280x800 landscape emulator: 74 px top bar and 126 px bottom navigation bar.
        assertEquals(600, DialogLayout.safeAreaHeight(800, 74, 126))
        assertEquals(2194, DialogLayout.safeAreaHeight(2400, 80, 126))
    }

    @Test
    fun safeAreaHeightNeverNegative() {
        assertEquals(0, DialogLayout.safeAreaHeight(600, 700, 0))
        assertEquals(0, DialogLayout.safeAreaHeight(600, 0, 700))
    }

    @Test
    fun legacySafeHeightUsesConservativeRatio() {
        assertEquals(600, DialogLayout.legacySafeHeight(800))
        assertEquals(1800, DialogLayout.legacySafeHeight(2400))
    }

    @Test
    fun dialogHeightFitsInsideSafeAreaWithMarginOnLandscapeEmulator() {
        val safe = DialogLayout.safeAreaHeight(800, 74, 126)
        assertEquals(579, DialogLayout.dialogHeight(800, safe, 21))
    }

    @Test
    fun dialogHeightCapsAtNinetyPercentOfScreenOnTallPhones() {
        val safe = DialogLayout.safeAreaHeight(2400, 80, 126)
        assertEquals(2160, DialogLayout.dialogHeight(2400, safe, 21))
        // Legacy fallback on a tall screen stays bounded by the conservative safe height.
        assertEquals(1779, DialogLayout.dialogHeight(2400, DialogLayout.legacySafeHeight(2400), 21))
    }

    @Test
    fun dialogHeightUsesTightSafeAreaAndNeverGoesNegative() {
        assertEquals(379, DialogLayout.dialogHeight(800, 400, 21))
        assertEquals(0, DialogLayout.dialogHeight(800, 10, 21))
    }
}
