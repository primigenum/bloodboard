package primigenum.blood.keyboard

// Pure persisted settings model shared by the IME service and the settings screen.
// Android SharedPreferences access stays in KeyboardPreferences so defaults, theme and
// key shape validation are testable on the JVM.

enum class KeyShape(val storageValue: String) {
    DROP("drop"),
    SQUARE("square"),
    ROUND("round");

    companion object {
        val DEFAULT: KeyShape = DROP

        fun fromStorage(raw: String?): KeyShape {
            val normalized = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
        }

        /** Effective drawing shape: both themes share the persisted key_shape preference. */
        fun forTheme(theme: KeyboardTheme, stored: KeyShape): KeyShape = when (theme) {
            KeyboardTheme.BLOOD, KeyboardTheme.CLASSIC -> stored
        }
    }
}

data class KeyboardSettings(
    val autocorrect: Boolean = DEFAULT_AUTOCORRECT,
    val suggestions: Boolean = DEFAULT_SUGGESTIONS,
    val theme: KeyboardTheme = DEFAULT_THEME,
    val keyShape: KeyShape = DEFAULT_KEY_SHAPE,
    val activePack: String? = null,
    val languageKey: Boolean = DEFAULT_LANGUAGE_KEY,
) {
    companion object {
        const val PREFS_NAME = "bloodboard_settings"
        const val KEY_AUTOCORRECT = "autocorrect"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_THEME = "theme"
        const val KEY_KEY_SHAPE = "key_shape"
        const val KEY_ACTIVE_PACK = "active_pack"
        const val KEY_LANGUAGE_KEY = "language_key"

        const val DEFAULT_AUTOCORRECT = true
        const val DEFAULT_SUGGESTIONS = true
        val DEFAULT_THEME: KeyboardTheme = KeyboardTheme.BLOOD
        val DEFAULT_KEY_SHAPE: KeyShape = KeyShape.DEFAULT
        val DEFAULT_ACTIVE_PACK: String? = null
        const val DEFAULT_LANGUAGE_KEY = true
        val DEFAULT = KeyboardSettings()

        fun fromRaw(
            autocorrect: Boolean?,
            suggestions: Boolean?,
            theme: String?,
            keyShape: String? = null,
            activePack: String? = null,
            languageKey: Boolean? = null,
        ): KeyboardSettings = KeyboardSettings(
            autocorrect = autocorrect ?: DEFAULT_AUTOCORRECT,
            suggestions = suggestions ?: DEFAULT_SUGGESTIONS,
            theme = parseTheme(theme),
            keyShape = parseKeyShape(keyShape),
            activePack = parseActivePack(activePack),
            languageKey = languageKey ?: DEFAULT_LANGUAGE_KEY,
        )

        fun parseTheme(raw: String?): KeyboardTheme = KeyboardTheme.fromStorage(raw)

        fun parseKeyShape(raw: String?): KeyShape = KeyShape.fromStorage(raw)

        /** Pack ids share the catalog id shape; unknown or malformed values fall back to null. */
        fun parseActivePack(raw: String?): String? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return normalized.takeIf { PackCatalog.ID_PATTERN.matches(it) }
        }
    }
}
