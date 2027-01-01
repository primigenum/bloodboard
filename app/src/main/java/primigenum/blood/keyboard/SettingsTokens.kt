package primigenum.blood.keyboard

import kotlin.math.roundToInt

// Pure-JVM visual tokens for the proposal C settings panel. No Android imports so the
// palette values and their WCAG contrast pairs stay testable on the JVM. The Blood
// theme mirrors .opencode/notes/diseno-ajustes/c.html; Classic keeps the flat,
// radius-free look of its keyboard theme with the same information hierarchy.

data class SettingsPanelTokens(
    val page: Int,
    val halo: Int,
    val topBrand: Int,
    val iconButtonDp: Int,
    val iconButtonRadiusDp: Int,
    val iconButtonFill: Int,
    val iconButtonBorder: Int,
    val iconButtonIcon: Int,
    val heroStart: Int,
    val heroEnd: Int,
    val heroGradient: Boolean,
    val heroBorder: Int,
    val heroRadiusDp: Int,
    val heroEyebrow: Int,
    val heroName: Int,
    val heroMeta: Int,
    val heroCode: Int,
    val sectionTitle: Int,
    val cardFill: Int,
    val cardBorder: Int,
    val cardRadiusDp: Int,
    val divider: Int,
    val rowIconFill: Int,
    val rowIconTint: Int,
    val label: Int,
    val sub: Int,
    val value: Int,
    val badgeFill: Int,
    val badgeText: Int,
    val badgeOnFill: Int,
    val badgeOnText: Int,
    val badgeOnBorder: Int,
    val badgeOffFill: Int,
    val badgeOffText: Int,
    val tonalText: Int,
    val tonalFill: Int,
    val ctaText: Int,
    val ctaFill: Int,
    val segFill: Int,
    val segSelectedFill: Int,
    val segSelectedText: Int,
    val segText: Int,
    val segRadiusDp: Int,
    val buttonRadiusDp: Int,
    val note: Int,
    val footer: Int,
    val chevron: Int,
    val swatchBorder: Int,
    val swatchRadiusDp: Int,
    val dangerText: Int,
    val dangerFill: Int,
    val rowMinHeightDp: Int,
    val iconBoxDp: Int,
    val iconBoxRadiusDp: Int,
    val badgeDp: Int,
    val badgeRadiusDp: Int,
)

object SettingsTokens {
    fun forTheme(theme: KeyboardTheme): SettingsPanelTokens = when (theme) {
        KeyboardTheme.BLOOD -> BLOOD
        KeyboardTheme.CLASSIC -> CLASSIC
    }

    /** Alpha-blends [overlay] over an opaque [background] in sRGB; result is opaque. */
    fun composite(overlay: Int, background: Int): Int {
        val alpha = ((overlay ushr 24) and 0xFF) / 255f
        fun channel(shift: Int): Int {
            val over = (overlay ushr shift) and 0xFF
            val under = (background ushr shift) and 0xFF
            return (over * alpha + under * (1f - alpha)).roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
    }

    val BLOOD = SettingsPanelTokens(
        page = 0xFF090909.toInt(),
        halo = 0x24DC1F3A, // rgba(220,31,58,.14)
        topBrand = 0xFF8A8A8A.toInt(),
        iconButtonDp = 38,
        iconButtonRadiusDp = 19,
        iconButtonFill = 0xFF151011.toInt(),
        iconButtonBorder = 0xFF2A1D1F.toInt(),
        iconButtonIcon = 0xFFD8C4C6.toInt(),
        heroStart = 0xFF2A1117.toInt(),
        heroEnd = 0xFF150D0E.toInt(),
        heroGradient = true,
        heroBorder = 0x61DC1F3A, // rgba(220,31,58,.38)
        heroRadiusDp = 16,
        heroEyebrow = 0xFFFF8B9A.toInt(),
        heroName = 0xFFFFFFFF.toInt(),
        heroMeta = 0xFFD7C2C5.toInt(),
        // The mock paints the watermark at 55% alpha; that drops below 3:1 on the
        // hero gradient, so the opaque accent keeps it readable (>= 4.5:1).
        heroCode = 0xFFF23652.toInt(),
        sectionTitle = 0xFFB9868D.toInt(),
        cardFill = 0xFF121010.toInt(),
        cardBorder = 0xFF241A1C.toInt(),
        cardRadiusDp = 14,
        divider = 0xFF201718.toInt(),
        rowIconFill = 0xFF1E1315.toInt(),
        rowIconTint = 0xFFF07F8E.toInt(),
        label = 0xFFFFFFFF.toInt(),
        sub = 0xFF9C888B.toInt(),
        value = 0xFFA89699.toInt(),
        badgeFill = 0xFF1E1315.toInt(),
        badgeText = 0xFFE6D2D5.toInt(),
        badgeOnFill = 0x33DC1F3A, // 20%
        badgeOnText = 0xFFFF6E80.toInt(),
        badgeOnBorder = 0x8CDC1F3A.toInt(), // 55%
        badgeOffFill = 0xFF141212.toInt(),
        badgeOffText = 0xFF8A8A8A.toInt(),
        tonalText = 0xFFFF6276.toInt(),
        tonalFill = 0x29DC1F3A, // 16%
        ctaText = 0xFFFF6E80.toInt(),
        ctaFill = 0x26DC1F3A, // 15%
        segFill = 0xFF1C1415.toInt(),
        segSelectedFill = 0xFFDC1F3A.toInt(),
        segSelectedText = 0xFFFFFFFF.toInt(),
        segText = 0xFFA89699.toInt(),
        segRadiusDp = 999,
        buttonRadiusDp = 999,
        note = 0xFF8A8A8A.toInt(),
        footer = 0xFF7C7C7C.toInt(),
        chevron = 0xFF7A7A7A.toInt(),
        swatchBorder = 0xFF3A2C2E.toInt(),
        swatchRadiusDp = 6,
        dangerText = 0xFFFF4057.toInt(),
        dangerFill = 0x14FF4057, // 8%
        rowMinHeightDp = 56,
        iconBoxDp = 34,
        iconBoxRadiusDp = 10,
        badgeDp = 34,
        badgeRadiusDp = 10,
    )

    val CLASSIC = SettingsPanelTokens(
        page = 0xFF090909.toInt(),
        halo = 0x00000000,
        topBrand = 0xFFB8B8B8.toInt(),
        iconButtonDp = 38,
        iconButtonRadiusDp = 0,
        iconButtonFill = 0xFF131211.toInt(),
        iconButtonBorder = 0xFF343230.toInt(),
        iconButtonIcon = 0xFFFFFFFF.toInt(),
        heroStart = 0xFF131211.toInt(),
        heroEnd = 0xFF131211.toInt(),
        heroGradient = false,
        heroBorder = 0xFF343230.toInt(),
        heroRadiusDp = 0,
        heroEyebrow = 0xFFF23652.toInt(),
        heroName = 0xFFFFFFFF.toInt(),
        heroMeta = 0xFFB8B8B8.toInt(),
        heroCode = 0xFFF23652.toInt(),
        sectionTitle = 0xFFB8B8B8.toInt(),
        cardFill = 0xFF0C0C0C.toInt(),
        cardBorder = 0x00000000,
        cardRadiusDp = 0,
        divider = 0xFF343230.toInt(),
        rowIconFill = 0xFF131211.toInt(),
        rowIconTint = 0xFFF23652.toInt(),
        label = 0xFFFFFFFF.toInt(),
        sub = 0xFFB8B8B8.toInt(),
        value = 0xFFB8B8B8.toInt(),
        badgeFill = 0xFF131211.toInt(),
        badgeText = 0xFFE2E2E2.toInt(),
        badgeOnFill = 0x33DC1F3A,
        badgeOnText = 0xFFFF6E80.toInt(),
        badgeOnBorder = 0x8CDC1F3A.toInt(),
        badgeOffFill = 0xFF131211.toInt(),
        badgeOffText = 0xFFB8B8B8.toInt(),
        tonalText = 0xFFFF6276.toInt(),
        tonalFill = 0x29DC1F3A,
        ctaText = 0xFFFF6E80.toInt(),
        ctaFill = 0x26DC1F3A,
        segFill = 0xFF131211.toInt(),
        segSelectedFill = 0xFFDC1F3A.toInt(),
        segSelectedText = 0xFFFFFFFF.toInt(),
        segText = 0xFFB8B8B8.toInt(),
        segRadiusDp = 0,
        buttonRadiusDp = 0,
        note = 0xFF8A8A8A.toInt(),
        footer = 0xFF7C7C7C.toInt(),
        chevron = 0xFF8A8A8A.toInt(),
        swatchBorder = 0xFF343230.toInt(),
        swatchRadiusDp = 0,
        dangerText = 0xFFFF4258.toInt(),
        dangerFill = 0x14FF4258,
        rowMinHeightDp = 56,
        iconBoxDp = 34,
        iconBoxRadiusDp = 0,
        badgeDp = 34,
        badgeRadiusDp = 0,
    )
}
