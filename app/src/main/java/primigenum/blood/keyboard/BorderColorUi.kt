package primigenum.blood.keyboard

/** Per-theme color preference edited from the appearance card. */
enum class ColorTarget {
    ACCENT,
    TEXT,
}

/**
 * Pure UI model shared by the settings screen, the color dialogs and the
 * keyboard view. Maps a theme and [ColorTarget] to its persisted override,
 * derives the effective palette/hex/label for the settings row and keeps the
 * dialog draft so the preference is only written when the user actually changed
 * something.
 */
object BorderColorUi {
    /** Canonical #RRGGBB accent override stored for [theme], or null when the theme default applies. */
    fun overrideHex(settings: KeyboardSettings, theme: KeyboardTheme): String? {
        val raw = when (theme) {
            KeyboardTheme.BLOOD -> settings.borderColorBlood
            KeyboardTheme.CLASSIC -> settings.borderColorClassic
        }
        return KeyboardSettings.parseBorderColor(raw)
    }

    /** Canonical #RRGGBB override for [target] in [theme], or null when its default applies. */
    fun overrideHex(settings: KeyboardSettings, theme: KeyboardTheme, target: ColorTarget): String? =
        when (target) {
            ColorTarget.ACCENT -> overrideHex(settings, theme)
            ColorTarget.TEXT -> KeyboardSettings.parseTextColor(
                when (theme) {
                    KeyboardTheme.BLOOD -> settings.textColorBlood
                    KeyboardTheme.CLASSIC -> settings.textColorClassic
                },
            )
        }

    /** Default key border (accent) color of [theme] as canonical hex. */
    fun defaultHex(theme: KeyboardTheme): String =
        HexColor.format(KeyboardPalettes.forTheme(theme).keyBorder)

    /** Default color of [target] in [theme] as canonical hex. */
    fun defaultHex(theme: KeyboardTheme, target: ColorTarget): String =
        when (target) {
            ColorTarget.ACCENT -> defaultHex(theme)
            ColorTarget.TEXT -> HexColor.format(KeyboardPalettes.forTheme(theme).keyText)
        }

    /** Effective accent hex for [theme]: stored override or the theme default. */
    fun effectiveHex(settings: KeyboardSettings, theme: KeyboardTheme): String =
        overrideHex(settings, theme) ?: defaultHex(theme)

    /** Effective hex for [target] in [theme]: stored override or the theme default. */
    fun effectiveHex(settings: KeyboardSettings, theme: KeyboardTheme, target: ColorTarget): String =
        overrideHex(settings, theme, target) ?: defaultHex(theme, target)

    /** Palette for [theme] honoring both overrides; with none valid returns the base palette. */
    fun palette(settings: KeyboardSettings, theme: KeyboardTheme): KeyboardPalette =
        KeyboardPalettes.forSettings(
            theme,
            overrideHex(settings, theme, ColorTarget.ACCENT),
            overrideHex(settings, theme, ColorTarget.TEXT),
        )

    /** Accent settings row value: canonical hex when overridden, otherwise [defaultLabel]. */
    fun rowLabel(settings: KeyboardSettings, theme: KeyboardTheme, defaultLabel: String): String =
        overrideHex(settings, theme) ?: defaultLabel

    /** Settings row value for [target]: canonical hex when overridden, otherwise [defaultLabel]. */
    fun rowLabel(
        settings: KeyboardSettings,
        theme: KeyboardTheme,
        target: ColorTarget,
        defaultLabel: String,
    ): String = overrideHex(settings, theme, target) ?: defaultLabel

    /**
     * Copy of [settings] with the accent override of [theme] replaced by [colorHex]
     * (normalized through [KeyboardSettings.parseBorderColor]; null or invalid removes
     * the override). Every other setting and the other theme's override are kept.
     */
    fun withOverride(
        settings: KeyboardSettings,
        theme: KeyboardTheme,
        colorHex: String?,
    ): KeyboardSettings = withOverride(settings, theme, ColorTarget.ACCENT, colorHex)

    /**
     * Copy of [settings] with only [target]'s override for [theme] replaced by
     * [colorHex] (null or invalid removes it). The other target, the other theme and
     * every other setting are kept, so resetting one color never clears the other.
     */
    fun withOverride(
        settings: KeyboardSettings,
        theme: KeyboardTheme,
        target: ColorTarget,
        colorHex: String?,
    ): KeyboardSettings {
        val normalized = HexColor.normalize(colorHex)
        return when (target) {
            ColorTarget.ACCENT -> when (theme) {
                KeyboardTheme.BLOOD -> settings.copy(borderColorBlood = normalized)
                KeyboardTheme.CLASSIC -> settings.copy(borderColorClassic = normalized)
            }
            ColorTarget.TEXT -> when (theme) {
                KeyboardTheme.BLOOD -> settings.copy(textColorBlood = normalized)
                KeyboardTheme.CLASSIC -> settings.copy(textColorClassic = normalized)
            }
        }
    }
}

/**
 * Draft state of a color dialog for one theme and [target]. [selectedHex] is the
 * live color shown in the wheel, preview and sample; [persistedOverride] is what
 * is currently stored for that target and theme, and [otherOverride] is the
 * already stored override of the other target so the preview paints both.
 * Pending changes are written only on release, Reset or close so opening and
 * closing the dialog never creates preference keys.
 */
data class BorderColorState(
    val theme: KeyboardTheme,
    val persistedOverride: String?,
    val selectedHex: String,
    val target: ColorTarget = ColorTarget.ACCENT,
    val otherOverride: String? = null,
) {
    /** True when the live selection differs from the stored override (or theme default). */
    val hasPendingChanges: Boolean
        get() = selectedHex != (persistedOverride ?: BorderColorUi.defaultHex(theme, target))

    /** Preview override: live color when pending or overridden, null for the untouched default. */
    val previewOverride: String?
        get() = if (persistedOverride != null || hasPendingChanges) selectedHex else null

    /** Override to store when the dialog closes; null keeps the theme default implicit. */
    val overrideOnClose: String?
        get() = if (hasPendingChanges) selectedHex else persistedOverride

    /** Live preview palette honoring this draft selection and the other target's override. */
    fun previewPalette(): KeyboardPalette {
        val accent = if (target == ColorTarget.ACCENT) previewOverride else otherOverride
        val text = if (target == ColorTarget.TEXT) previewOverride else otherOverride
        return KeyboardPalettes.forSettings(theme, accent, text)
    }

    /** Updates the live selection; invalid hex leaves the state untouched. */
    fun select(colorHex: String): BorderColorState {
        val normalized = HexColor.normalize(colorHex) ?: return this
        return copy(selectedHex = normalized)
    }

    /**
     * Marks the current selection as the persisted override after a release (UP).
     * A release without pending changes keeps the state as-is so touching the
     * wheel or brightness slider at the theme default never creates an override.
     */
    fun commitSelection(): BorderColorState =
        if (hasPendingChanges) copy(persistedOverride = selectedHex) else this

    /** Back to the theme default: clears only this target's override and selects its default color. */
    fun reset(): BorderColorState = copy(
        persistedOverride = null,
        selectedHex = BorderColorUi.defaultHex(theme, target),
    )

    companion object {
        fun initial(settings: KeyboardSettings, theme: KeyboardTheme): BorderColorState =
            initial(settings, theme, ColorTarget.ACCENT)

        fun initial(
            settings: KeyboardSettings,
            theme: KeyboardTheme,
            target: ColorTarget,
        ): BorderColorState {
            val override = BorderColorUi.overrideHex(settings, theme, target)
            val other = BorderColorUi.overrideHex(
                settings,
                theme,
                if (target == ColorTarget.ACCENT) ColorTarget.TEXT else ColorTarget.ACCENT,
            )
            return BorderColorState(
                theme = theme,
                persistedOverride = override,
                selectedHex = override ?: BorderColorUi.defaultHex(theme, target),
                target = target,
                otherOverride = other,
            )
        }
    }
}
