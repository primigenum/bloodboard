package primigenum.blood.keyboard

/**
 * Pure UI model shared by the settings screen, the border-color dialog and the
 * keyboard view. Maps a theme to its persisted border override, derives the
 * effective palette/hex/label for the settings row and keeps the dialog draft so
 * the preference is only written when the user actually changed something.
 */
object BorderColorUi {
    /** Canonical #RRGGBB override stored for [theme], or null when the theme default applies. */
    fun overrideHex(settings: KeyboardSettings, theme: KeyboardTheme): String? {
        val raw = when (theme) {
            KeyboardTheme.BLOOD -> settings.borderColorBlood
            KeyboardTheme.CLASSIC -> settings.borderColorClassic
        }
        return KeyboardSettings.parseBorderColor(raw)
    }

    /** Default key border color of [theme] (the base palette keyBorder) as canonical hex. */
    fun defaultHex(theme: KeyboardTheme): String =
        HexColor.format(KeyboardPalettes.forTheme(theme).keyBorder)

    /** Effective border hex for [theme]: stored override or the theme default. */
    fun effectiveHex(settings: KeyboardSettings, theme: KeyboardTheme): String =
        overrideHex(settings, theme) ?: defaultHex(theme)

    /** Palette for [theme] honoring its override; null or invalid override returns the base palette. */
    fun palette(settings: KeyboardSettings, theme: KeyboardTheme): KeyboardPalette =
        KeyboardPalettes.forSettings(theme, overrideHex(settings, theme))

    /** Settings row value: canonical hex when overridden, otherwise [defaultLabel]. */
    fun rowLabel(settings: KeyboardSettings, theme: KeyboardTheme, defaultLabel: String): String =
        overrideHex(settings, theme) ?: defaultLabel

    /**
     * Copy of [settings] with the border override of [theme] replaced by [colorHex]
     * (normalized through [KeyboardSettings.parseBorderColor]; null or invalid removes
     * the override). Every other setting and the other theme's override are kept.
     */
    fun withOverride(
        settings: KeyboardSettings,
        theme: KeyboardTheme,
        colorHex: String?,
    ): KeyboardSettings {
        val normalized = KeyboardSettings.parseBorderColor(colorHex)
        return when (theme) {
            KeyboardTheme.BLOOD -> settings.copy(borderColorBlood = normalized)
            KeyboardTheme.CLASSIC -> settings.copy(borderColorClassic = normalized)
        }
    }
}

/**
 * Draft state of the border-color dialog for one theme. [selectedHex] is the live
 * color shown in the wheel, preview and sample; [persistedOverride] is what is
 * currently stored for the theme. Pending changes are written only on release,
 * Reset or close so opening and closing the dialog never creates preference keys.
 */
data class BorderColorState(
    val theme: KeyboardTheme,
    val persistedOverride: String?,
    val selectedHex: String,
) {
    /** True when the live selection differs from the stored override (or theme default). */
    val hasPendingChanges: Boolean
        get() = selectedHex != (persistedOverride ?: BorderColorUi.defaultHex(theme))

    /** Preview override: live color when pending or overridden, null for the untouched base. */
    val previewOverride: String?
        get() = if (persistedOverride != null || hasPendingChanges) selectedHex else null

    /** Override to store when the dialog closes; null keeps the theme default implicit. */
    val overrideOnClose: String?
        get() = if (hasPendingChanges) selectedHex else persistedOverride

    /** Live preview palette honoring the draft selection. */
    fun previewPalette(): KeyboardPalette =
        KeyboardPalettes.forSettings(theme, previewOverride)

    /** Updates the live selection; invalid hex leaves the state untouched. */
    fun select(colorHex: String): BorderColorState {
        val normalized = KeyboardSettings.parseBorderColor(colorHex) ?: return this
        return copy(selectedHex = normalized)
    }

    /**
     * Marks the current selection as the persisted override after a release (UP).
     * A release without pending changes keeps the state as-is so touching the
     * wheel or brightness slider at the theme default never creates an override.
     */
    fun commitSelection(): BorderColorState =
        if (hasPendingChanges) copy(persistedOverride = selectedHex) else this

    /** Back to the theme default: clears the override and selects the default border color. */
    fun reset(): BorderColorState = copy(
        persistedOverride = null,
        selectedHex = BorderColorUi.defaultHex(theme),
    )

    companion object {
        fun initial(settings: KeyboardSettings, theme: KeyboardTheme): BorderColorState {
            val override = BorderColorUi.overrideHex(settings, theme)
            return BorderColorState(
                theme = theme,
                persistedOverride = override,
                selectedHex = override ?: BorderColorUi.defaultHex(theme),
            )
        }
    }
}
