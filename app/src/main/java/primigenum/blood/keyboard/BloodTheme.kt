package primigenum.blood.keyboard

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

// Pure theme tokens and palettes for BloodBoard. No Android imports so the exact
// values, mode parsing and contrast checks stay testable on the JVM.

enum class KeyboardTheme(val storageValue: String) {
    BLOOD("blood"),
    CLASSIC("classic");

    companion object {
        val DEFAULT: KeyboardTheme = BLOOD

        fun fromStorage(raw: String?): KeyboardTheme {
            val normalized = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
        }
    }
}

object BloodTheme {
    // Backgrounds (blood-lang.org section 7 tokens).
    val PAGE_BACKGROUND = 0xFF090909.toInt()
    val BACKGROUND = 0xFF0A0A0A.toInt()
    val SURFACE = 0xFF0C0C0C.toInt()
    val SURFACE_ALT = 0xFF131211.toInt()

    // Borders and dividers.
    val OUTLINE_SUBTLE = 0xFF1D1D1D.toInt()
    val OUTLINE = 0xFF262626.toInt()
    val OUTLINE_STRONG = 0xFF343230.toInt()
    val OUTLINE_HOVER = 0xFF5A5650.toInt()
    val WINDOW_RING = 0xFF23211E.toInt()

    // Text.
    val TEXT_PRIMARY = 0xFFFFFFFF.toInt()
    val TEXT_SECONDARY = 0xFF8A8A8A.toInt()
    val TEXT_SECONDARY_ALT = 0xFFA2A2A2.toInt()
    val TEXT_TERTIARY = 0xFF686868.toInt()
    val FOOTER = 0xFF909090.toInt()
    val CODE_TEXT = 0xFFE2E2E2.toInt()
    val TITLE_TEXT = 0xFFF2F2F2.toInt()

    // Accent and feedback.
    val ACCENT = 0xFFDC1F3A.toInt()
    val ACCENT_PRESSED = 0xFFF23652.toInt()
    val ON_ACCENT = 0xFF0A0A0A.toInt()
    val DANGER = 0xFFFF4057.toInt()
    val WARNING = 0xFFFF4258.toInt()
    val CONTROL_IDLE = 0xFF5A5A5A.toInt()
    val CONTROL_ACTIVE = 0xFFE6E6E6.toInt()

    // Keycap surface: dry dark fill with pooled blood toward the bottom of the drop.
    val KEY_FILL_TOP = SURFACE_ALT
    val KEY_FILL_MID = 0xFF2A0F13.toInt()
    val KEY_FILL_BASE = 0xFF3A1218.toInt()

    // Gold coin styling for the currency key, kept apart from the blood-red keycaps.
    val CURRENCY_FILL = 0xFFFFD166.toInt()
    val CURRENCY_BORDER = 0xFFFFF1C1.toInt()
    val CURRENCY_TEXT = 0xFF0A0A0A.toInt()
    val CURRENCY_PRESSED_FILL = 0xFFE0A82E.toInt()
    val CURRENCY_PRESSED_BORDER = 0xFFFFF1C1.toInt()

    // Shape and motion tokens.
    const val RADIUS_KEY_DP = 4
    const val RADIUS_CHIP_DP = 2
    const val RADIUS_WINDOW_DP = 6
    const val PRESS_FEEDBACK_MS = 40L
    const val PRESS_SCALE = 0.97f
    const val TRANSITION_MS = 150L

    // Blood drop keycaps: generous corner radius plus a narrow tapered top.
    const val DROP_RADIUS_MIN_DP = 8f
    const val DROP_RADIUS_MAX_DP = 12f

    // Square keycaps keep a light 2.5dp corner so they read as squares, not pills.
    const val SQUARE_RADIUS_DP = 2.5f

    // Press reveal: red bleeds from the touch point over a brief window.
    const val PRESS_REVEAL_MS = 160L
    const val PRESS_REVEAL_UPDATES = 2

    /**
     * Corner radius for the drop bulb, kept between 8 and 12 dp on normal keys and
     * clamped to the key side on very small surfaces.
     */
    fun dropCornerRadius(minSide: Float, density: Float): Float {
        if (minSide <= 0f || density <= 0f) return 0f
        val preferred = (minSide * 0.28f).coerceIn(
            DROP_RADIUS_MIN_DP * density,
            DROP_RADIUS_MAX_DP * density,
        )
        return preferred.coerceAtMost(minSide * 0.42f)
    }

    /**
     * Corner radius for rounded-rectangle keycap shapes: SQUARE uses a light 2.5dp corner,
     * ROUND uses half the short side so square keys become circles and wide keys pills.
     * DROP keeps the tapered drop outline built separately.
     */
    fun keyShapeCornerRadius(shape: KeyShape, minSide: Float, density: Float): Float {
        if (minSide <= 0f || density <= 0f) return 0f
        return when (shape) {
            KeyShape.DROP -> dropCornerRadius(minSide, density)
            KeyShape.SQUARE -> (SQUARE_RADIUS_DP * density).coerceAtMost(minSide / 2f)
            KeyShape.ROUND -> minSide / 2f
        }
    }

    /** Linear ARGB interpolation, clamped to the 0..1 range. */
    fun lerpColor(start: Int, end: Int, fraction: Float): Int {
        val t = fraction.coerceIn(0f, 1f)
        fun channel(shift: Int): Int {
            val from = (start ushr shift) and 0xFF
            val to = (end ushr shift) and 0xFF
            return (from + ((to - from) * t).roundToInt()).coerceIn(0, 255)
        }
        return (channel(24) shl 24) or (channel(16) shl 16) or
            (channel(8) shl 8) or channel(0)
    }

    fun relativeLuminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val srgb = ((color ushr shift) and 0xFF) / 255.0
            return if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }

    fun contrastRatio(foreground: Int, background: Int): Double {
        val first = relativeLuminance(foreground)
        val second = relativeLuminance(background)
        val lighter = max(first, second)
        val darker = min(first, second)
        return (lighter + 0.05) / (darker + 0.05)
    }
}

// Alternative Classic palette.
object ClassicTheme {
    val PAGE_BACKGROUND = 0xFF090909.toInt()
    val BACKGROUND = 0xFF090909.toInt()
    val SURFACE = 0xFF0C0C0C.toInt()
    val SURFACE_ALT = 0xFF131211.toInt()
    val KEY_ALTERNATE = 0xFF1A1918.toInt()
    val KEY_BORDER = 0xFF343230.toInt()
    val KEY_PRESSED = 0xFF343230.toInt()
    val TEXT_PRIMARY = 0xFFFFFFFF.toInt()
    val TEXT_MUTED = 0xFFA2A2A2.toInt()
    val TEXT_DIM = 0xB8FFFFFF.toInt()
    val TEXT_HINT = 0x8CFFFFFF.toInt()
    val TEXT_SETTINGS_DIM = 0xFFB8B8B8.toInt()
    val ACCENT = 0xFFDC1F3A.toInt()
    val ACCENT_LIGHT = 0xFFF23652.toInt()
    val ON_ACCENT = 0xFF0A0A0A.toInt()
    val SHIFT_ONCE_BG = 0xFF2B1216.toInt()
    val STATUS = 0xFFFFD166.toInt()
    val DIVIDER = 0xFF343230.toInt()
}

data class KeyboardPalette(
    val background: Int,
    val stripBackground: Int,
    val stripBorder: Int,
    val stripDivider: Int,
    val stripText: Int,
    val stripMutedText: Int,
    val stripCorrectionFill: Int,
    val stripCorrectionText: Int,
    val stripPressedFill: Int,
    val stripPressedText: Int,
    val keyFill: Int,
    val keyBorder: Int,
    val keyText: Int,
    val functionFill: Int,
    val functionBorder: Int,
    val functionText: Int,
    val layerFill: Int,
    val layerBorder: Int,
    val layerText: Int,
    val spaceText: Int,
    val hintText: Int,
    val pressedFill: Int,
    val pressedBorder: Int,
    val pressedText: Int?,
    val enterFill: Int,
    val enterBorder: Int,
    val enterText: Int,
    val shiftOnceFill: Int,
    val shiftOnceBorder: Int,
    val shiftOnceText: Int,
    val shiftOnFill: Int,
    val shiftOnBorder: Int,
    val shiftOnText: Int,
    val currencyFill: Int,
    val currencyBorder: Int,
    val currencyText: Int,
    val currencyPressedFill: Int,
    val currencyPressedBorder: Int,
    val popupBackground: Int,
    val popupBorder: Int,
    val popupText: Int,
    val popupSelectedFill: Int,
    val popupSelectedText: Int,
    val keyRadiusDp: Int,
    val chipRadiusDp: Int,
    val windowRadiusDp: Int,
    // Blood press reveal gradient; defaults match the accent pair used before K23.
    val pressRevealStart: Int = BloodTheme.ACCENT,
    val pressRevealEnd: Int = BloodTheme.ACCENT_PRESSED,
    // Unknown-word indicator: dark blood tint with a bright red wavy underline.
    val wordChipFill: Int = BloodTheme.KEY_FILL_MID,
    val wordChipText: Int = BloodTheme.TEXT_PRIMARY,
    val wordUnderline: Int = BloodTheme.DANGER,
)

/**
 * Strict `#RRGGBB` helpers shared by settings, palettes and the K23 color wheel.
 * Only six hex digits after `#` are accepted (no trim, alpha or short forms) and
 * canonical values are uppercase so storage and comparisons stay stable.
 */
object HexColor {
    private val PATTERN = Regex("#[0-9A-Fa-f]{6}")

    fun normalize(raw: String?): String? {
        if (raw == null || !PATTERN.matches(raw)) return null
        return raw.uppercase()
    }

    fun toArgb(raw: String?): Int? {
        val normalized = normalize(raw) ?: return null
        return (0xFF000000L or normalized.substring(1).toLong(16)).toInt()
    }

    fun format(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0xFFFFFF)
}

/** Text/outline emphasis for the centre top-1 suggestion; [bold] keeps a non-color cue. */
data class StripTopOneStyle(
    val textColor: Int,
    val outlineColor: Int,
    val bold: Boolean,
)

/**
 * Style of the highlighted top-1 strip suggestion. The accent (`stripPressedFill`,
 * tinted by custom accents) is used when it clears WCAG AA on the strip background;
 * otherwise the theme strip text takes over and bold plus the outline keep the cue.
 */
object SuggestionStripHighlight {
    const val MIN_TEXT_CONTRAST = 4.5

    fun topOne(palette: KeyboardPalette): StripTopOneStyle {
        val accent = palette.stripPressedFill
        val color = if (BloodTheme.contrastRatio(accent, palette.stripBackground) >=
            MIN_TEXT_CONTRAST
        ) {
            accent
        } else {
            palette.stripText
        }
        return StripTopOneStyle(textColor = color, outlineColor = color, bold = true)
    }
}

object KeyboardPalettes {
    val BLOOD = KeyboardPalette(
        background = BloodTheme.BACKGROUND,
        stripBackground = BloodTheme.SURFACE,
        stripBorder = BloodTheme.OUTLINE,
        stripDivider = BloodTheme.OUTLINE,
        stripText = BloodTheme.TEXT_PRIMARY,
        stripMutedText = BloodTheme.TEXT_SECONDARY_ALT,
        stripCorrectionFill = BloodTheme.SURFACE,
        stripCorrectionText = BloodTheme.ACCENT_PRESSED,
        stripPressedFill = BloodTheme.ACCENT_PRESSED,
        stripPressedText = BloodTheme.ON_ACCENT,
        keyFill = BloodTheme.KEY_FILL_TOP,
        keyBorder = BloodTheme.ACCENT,
        keyText = BloodTheme.TEXT_PRIMARY,
        functionFill = BloodTheme.ACCENT,
        functionBorder = BloodTheme.ACCENT_PRESSED,
        functionText = BloodTheme.TEXT_PRIMARY,
        layerFill = BloodTheme.ACCENT,
        layerBorder = BloodTheme.ACCENT_PRESSED,
        layerText = BloodTheme.TEXT_PRIMARY,
        spaceText = BloodTheme.TEXT_SECONDARY_ALT,
        hintText = BloodTheme.TEXT_SECONDARY_ALT,
        pressedFill = BloodTheme.ACCENT_PRESSED,
        pressedBorder = BloodTheme.ACCENT_PRESSED,
        pressedText = BloodTheme.ON_ACCENT,
        enterFill = BloodTheme.ACCENT,
        enterBorder = BloodTheme.ACCENT_PRESSED,
        enterText = BloodTheme.TEXT_PRIMARY,
        shiftOnceFill = BloodTheme.ACCENT,
        shiftOnceBorder = BloodTheme.ACCENT_PRESSED,
        shiftOnceText = BloodTheme.TEXT_PRIMARY,
        shiftOnFill = BloodTheme.ACCENT_PRESSED,
        shiftOnBorder = BloodTheme.ACCENT_PRESSED,
        shiftOnText = BloodTheme.ON_ACCENT,
        currencyFill = BloodTheme.CURRENCY_FILL,
        currencyBorder = BloodTheme.CURRENCY_BORDER,
        currencyText = BloodTheme.CURRENCY_TEXT,
        currencyPressedFill = BloodTheme.CURRENCY_PRESSED_FILL,
        currencyPressedBorder = BloodTheme.CURRENCY_PRESSED_BORDER,
        popupBackground = BloodTheme.SURFACE,
        popupBorder = BloodTheme.ACCENT,
        popupText = BloodTheme.TEXT_PRIMARY,
        popupSelectedFill = BloodTheme.ACCENT,
        popupSelectedText = BloodTheme.TEXT_PRIMARY,
        keyRadiusDp = BloodTheme.RADIUS_KEY_DP,
        chipRadiusDp = BloodTheme.RADIUS_CHIP_DP,
        windowRadiusDp = BloodTheme.RADIUS_WINDOW_DP,
        wordChipFill = BloodTheme.KEY_FILL_MID,
        wordChipText = BloodTheme.TEXT_PRIMARY,
        wordUnderline = BloodTheme.DANGER,
    )

    val CLASSIC = KeyboardPalette(
        background = ClassicTheme.BACKGROUND,
        stripBackground = ClassicTheme.SURFACE,
        stripBorder = ClassicTheme.KEY_BORDER,
        stripDivider = ClassicTheme.KEY_BORDER,
        stripText = ClassicTheme.TEXT_PRIMARY,
        stripMutedText = ClassicTheme.TEXT_MUTED,
        stripCorrectionFill = ClassicTheme.ACCENT,
        stripCorrectionText = ClassicTheme.ON_ACCENT,
        stripPressedFill = ClassicTheme.ACCENT_LIGHT,
        stripPressedText = ClassicTheme.ON_ACCENT,
        keyFill = ClassicTheme.SURFACE_ALT,
        keyBorder = ClassicTheme.KEY_BORDER,
        keyText = ClassicTheme.TEXT_PRIMARY,
        functionFill = ClassicTheme.SURFACE_ALT,
        functionBorder = ClassicTheme.KEY_BORDER,
        functionText = ClassicTheme.TEXT_PRIMARY,
        layerFill = ClassicTheme.KEY_ALTERNATE,
        layerBorder = ClassicTheme.KEY_BORDER,
        layerText = ClassicTheme.TEXT_MUTED,
        spaceText = ClassicTheme.TEXT_DIM,
        hintText = ClassicTheme.TEXT_HINT,
        pressedFill = ClassicTheme.KEY_PRESSED,
        pressedBorder = ClassicTheme.ACCENT,
        pressedText = null,
        enterFill = ClassicTheme.SURFACE_ALT,
        enterBorder = ClassicTheme.KEY_BORDER,
        enterText = ClassicTheme.TEXT_PRIMARY,
        shiftOnceFill = ClassicTheme.SHIFT_ONCE_BG,
        shiftOnceBorder = ClassicTheme.ACCENT,
        shiftOnceText = ClassicTheme.ACCENT_LIGHT,
        shiftOnFill = ClassicTheme.ACCENT,
        shiftOnBorder = ClassicTheme.ACCENT_LIGHT,
        shiftOnText = ClassicTheme.ON_ACCENT,
        currencyFill = BloodTheme.CURRENCY_FILL,
        currencyBorder = BloodTheme.CURRENCY_BORDER,
        currencyText = BloodTheme.CURRENCY_TEXT,
        currencyPressedFill = BloodTheme.CURRENCY_PRESSED_FILL,
        currencyPressedBorder = BloodTheme.CURRENCY_PRESSED_BORDER,
        popupBackground = ClassicTheme.SURFACE,
        popupBorder = ClassicTheme.ACCENT,
        popupText = ClassicTheme.TEXT_PRIMARY,
        popupSelectedFill = ClassicTheme.ACCENT,
        popupSelectedText = ClassicTheme.ON_ACCENT,
        keyRadiusDp = 2,
        chipRadiusDp = 2,
        windowRadiusDp = 4,
        wordChipFill = ClassicTheme.SHIFT_ONCE_BG,
        wordChipText = ClassicTheme.TEXT_PRIMARY,
        wordUnderline = BloodTheme.DANGER,
    )

    fun forTheme(theme: KeyboardTheme): KeyboardPalette = when (theme) {
        KeyboardTheme.BLOOD -> BLOOD
        KeyboardTheme.CLASSIC -> CLASSIC
    }

    // Accent pressed variant: lighten the chosen accent 15% toward white.
    private const val ACCENT_PRESSED_WHITEN_FRACTION = 0.15f

    // Pure extremes keep the higher-contrast pick at or above WCAG AA (4.5:1).
    private val TEXT_ON_FILL_LIGHT = 0xFFFFFFFF.toInt()
    private val TEXT_ON_FILL_DARK = 0xFF000000.toInt()

    /** Picks white or black text for [fill] by higher WCAG contrast ratio. */
    fun contrastTextOn(fill: Int): Int =
        if (BloodTheme.contrastRatio(TEXT_ON_FILL_LIGHT, fill) >=
            BloodTheme.contrastRatio(TEXT_ON_FILL_DARK, fill)
        ) {
            TEXT_ON_FILL_LIGHT
        } else {
            TEXT_ON_FILL_DARK
        }

    /**
     * Theme palette with optional per-theme accent (`borderColor`) and label
     * (`textColor`) overrides (`#RRGGBB`). With neither override valid the untouched
     * base palette is returned.
     *
     * A valid accent is the full accent color: besides the existing borders and press
     * reveal it tints the function, layer, enter, shift-once and shift-on fills, the
     * strip pressed fill, the selected popup row and the strip correction text; fills,
     * backgrounds, currency, word-chip and popup text colors stay untouched. Without a
     * valid label color the labels on those tinted fills pick their black/white
     * contrast automatically. A valid label color overrides every keycap label (key,
     * function, layer, enter, shift, space and hints) and always wins over the
     * automatic contrast; popup, menu and remaining strip texts keep the theme colors.
     */
    fun forSettings(
        theme: KeyboardTheme,
        borderColor: String?,
        textColor: String? = null,
    ): KeyboardPalette {
        val base = forTheme(theme)
        val accent = HexColor.toArgb(borderColor)
        val label = HexColor.toArgb(textColor)
        if (accent == null && label == null) return base
        val accentPressed = accent?.let {
            BloodTheme.lerpColor(it, TEXT_ON_FILL_LIGHT, ACCENT_PRESSED_WHITEN_FRACTION)
        }
        var palette = base
        if (accent != null && accentPressed != null) {
            val accentText = contrastTextOn(accent)
            val pressedText = contrastTextOn(accentPressed)
            palette = when (theme) {
                KeyboardTheme.BLOOD -> palette.copy(
                    keyBorder = accent,
                    functionBorder = accentPressed,
                    layerBorder = accentPressed,
                    enterBorder = accentPressed,
                    shiftOnceBorder = accentPressed,
                    shiftOnBorder = accentPressed,
                    pressedBorder = accentPressed,
                    popupBorder = accent,
                    pressRevealStart = accent,
                    pressRevealEnd = accentPressed,
                )
                KeyboardTheme.CLASSIC -> palette.copy(
                    keyBorder = accent,
                    functionBorder = accent,
                    layerBorder = accent,
                    enterBorder = accent,
                    shiftOnceBorder = accent,
                    shiftOnBorder = accent,
                    pressedBorder = accentPressed,
                    popupBorder = accent,
                )
            }
            palette = palette.copy(
                functionFill = accent,
                layerFill = accent,
                enterFill = accent,
                shiftOnceFill = accent,
                shiftOnFill = accentPressed,
                stripPressedFill = accent,
                popupSelectedFill = accent,
                stripCorrectionText = accent,
            )
            if (label == null) {
                palette = palette.copy(
                    functionText = accentText,
                    layerText = accentText,
                    enterText = accentText,
                    shiftOnceText = accentText,
                    shiftOnText = pressedText,
                )
            }
        }
        if (label != null) {
            palette = palette.copy(
                keyText = label,
                functionText = label,
                layerText = label,
                enterText = label,
                shiftOnceText = label,
                shiftOnText = label,
                spaceText = label,
                hintText = label,
            )
        }
        return palette
    }
}

data class SettingsPalette(
    val pageBackground: Int,
    val cardBackground: Int,
    val cardBorder: Int,
    val cardRadiusDp: Int,
    val fieldBackground: Int,
    val fieldBorder: Int,
    val fieldRadiusDp: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val sectionTitle: Int,
    val wordmark: Int,
    val accent: Int,
    val accentPressed: Int,
    val onAccent: Int,
    val divider: Int,
    val status: Int,
    val notice: Int,
    val buttonFill: Int,
    val buttonBorder: Int,
    val buttonText: Int,
    val buttonPressedFill: Int,
    val buttonPressedText: Int,
    val sealFill: Int,
    val sealText: Int,
    val switchTrackOn: Int,
    val switchTrackOff: Int,
    val switchThumb: Int,
    val radioChecked: Int,
    val radioUnchecked: Int,
    val licenseText: Int,
)

object SettingsPalettes {
    val BLOOD = SettingsPalette(
        pageBackground = BloodTheme.PAGE_BACKGROUND,
        cardBackground = BloodTheme.SURFACE,
        cardBorder = BloodTheme.OUTLINE,
        cardRadiusDp = BloodTheme.RADIUS_WINDOW_DP,
        fieldBackground = BloodTheme.SURFACE_ALT,
        fieldBorder = BloodTheme.OUTLINE_STRONG,
        fieldRadiusDp = BloodTheme.RADIUS_CHIP_DP,
        textPrimary = BloodTheme.TEXT_PRIMARY,
        textSecondary = BloodTheme.TEXT_SECONDARY,
        textTertiary = BloodTheme.TEXT_TERTIARY,
        sectionTitle = BloodTheme.TITLE_TEXT,
        wordmark = BloodTheme.ACCENT,
        accent = BloodTheme.ACCENT,
        accentPressed = BloodTheme.ACCENT_PRESSED,
        onAccent = BloodTheme.ON_ACCENT,
        divider = BloodTheme.OUTLINE,
        status = BloodTheme.WARNING,
        notice = BloodTheme.ACCENT_PRESSED,
        buttonFill = BloodTheme.SURFACE_ALT,
        buttonBorder = BloodTheme.OUTLINE_STRONG,
        buttonText = BloodTheme.TEXT_PRIMARY,
        buttonPressedFill = BloodTheme.ACCENT_PRESSED,
        buttonPressedText = BloodTheme.ON_ACCENT,
        sealFill = BloodTheme.ACCENT,
        sealText = BloodTheme.ON_ACCENT,
        switchTrackOn = BloodTheme.ACCENT,
        switchTrackOff = BloodTheme.OUTLINE,
        switchThumb = BloodTheme.CONTROL_ACTIVE,
        radioChecked = BloodTheme.ACCENT,
        radioUnchecked = BloodTheme.CONTROL_IDLE,
        licenseText = BloodTheme.CODE_TEXT,
    )

    val CLASSIC = SettingsPalette(
        pageBackground = ClassicTheme.PAGE_BACKGROUND,
        cardBackground = ClassicTheme.PAGE_BACKGROUND,
        cardBorder = ClassicTheme.PAGE_BACKGROUND,
        cardRadiusDp = 0,
        fieldBackground = ClassicTheme.PAGE_BACKGROUND,
        fieldBorder = ClassicTheme.PAGE_BACKGROUND,
        fieldRadiusDp = 0,
        textPrimary = ClassicTheme.TEXT_PRIMARY,
        textSecondary = ClassicTheme.TEXT_SETTINGS_DIM,
        textTertiary = ClassicTheme.TEXT_SETTINGS_DIM,
        sectionTitle = ClassicTheme.TEXT_PRIMARY,
        wordmark = ClassicTheme.TEXT_PRIMARY,
        accent = ClassicTheme.ACCENT_LIGHT,
        accentPressed = ClassicTheme.ACCENT,
        onAccent = ClassicTheme.ON_ACCENT,
        divider = ClassicTheme.DIVIDER,
        status = ClassicTheme.STATUS,
        notice = ClassicTheme.ACCENT_LIGHT,
        buttonFill = ClassicTheme.SURFACE_ALT,
        buttonBorder = ClassicTheme.KEY_BORDER,
        buttonText = ClassicTheme.TEXT_PRIMARY,
        buttonPressedFill = ClassicTheme.KEY_PRESSED,
        buttonPressedText = ClassicTheme.TEXT_PRIMARY,
        sealFill = ClassicTheme.ACCENT_LIGHT,
        sealText = ClassicTheme.ON_ACCENT,
        switchTrackOn = ClassicTheme.ACCENT_LIGHT,
        switchTrackOff = ClassicTheme.KEY_BORDER,
        switchThumb = BloodTheme.CONTROL_ACTIVE,
        radioChecked = ClassicTheme.ACCENT_LIGHT,
        radioUnchecked = BloodTheme.CONTROL_IDLE,
        licenseText = ClassicTheme.TEXT_PRIMARY,
    )

    fun forTheme(theme: KeyboardTheme): SettingsPalette = when (theme) {
        KeyboardTheme.BLOOD -> BLOOD
        KeyboardTheme.CLASSIC -> CLASSIC
    }
}
