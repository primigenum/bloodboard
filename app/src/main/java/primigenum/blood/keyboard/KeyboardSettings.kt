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
        fun forTheme(theme: KeyboardTheme, stored: KeyShape): KeyShape = stored
    }
}

enum class Currency(val symbol: String, val storageValue: String) {
    EUR("€", "eur"),
    USD("$", "usd"),
    GBP("£", "gbp"),
    JPY("¥", "jpy");

    companion object {
        val DEFAULT: Currency = EUR

        fun fromStorage(raw: String?): Currency {
            val normalized = raw?.trim()?.lowercase()
            return entries.firstOrNull { it.storageValue == normalized } ?: DEFAULT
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
    val currency: Currency = DEFAULT_CURRENCY,
    val borderColorBlood: String? = null,
    val borderColorClassic: String? = null,
    val textColorBlood: String? = null,
    val textColorClassic: String? = null,
    val enabledPackIds: Set<String> = emptySet(),
) {
    companion object {
        const val PREFS_NAME = "bloodboard_settings"
        const val KEY_AUTOCORRECT = "autocorrect"
        const val KEY_SUGGESTIONS = "suggestions"
        const val KEY_THEME = "theme"
        const val KEY_KEY_SHAPE = "key_shape"
        const val KEY_ACTIVE_PACK = "active_pack"
        const val KEY_LANGUAGE_KEY = "language_key"
        const val KEY_CURRENCY = "currency"
        const val KEY_BORDER_COLOR_BLOOD = "border_color_blood"
        const val KEY_BORDER_COLOR_CLASSIC = "border_color_classic"
        const val KEY_TEXT_COLOR_BLOOD = "text_color_blood"
        const val KEY_TEXT_COLOR_CLASSIC = "text_color_classic"
        const val KEY_ENABLED_PACKS = "enabled_packs"

        const val DEFAULT_AUTOCORRECT = false
        const val DEFAULT_SUGGESTIONS = true
        val DEFAULT_THEME: KeyboardTheme = KeyboardTheme.BLOOD
        val DEFAULT_KEY_SHAPE: KeyShape = KeyShape.DEFAULT
        val DEFAULT_ACTIVE_PACK: String? = null
        const val DEFAULT_LANGUAGE_KEY = true
        val DEFAULT_CURRENCY: Currency = Currency.EUR
        val DEFAULT_ENABLED_PACK_IDS: Set<String> = emptySet()
        val DEFAULT = KeyboardSettings()

        fun fromRaw(
            autocorrect: Boolean?,
            suggestions: Boolean?,
            theme: String?,
            keyShape: String? = null,
            activePack: String? = null,
            languageKey: Boolean? = null,
            currency: String? = null,
            borderColorBlood: String? = null,
            borderColorClassic: String? = null,
            textColorBlood: String? = null,
            textColorClassic: String? = null,
            enabledPacks: String? = null,
        ): KeyboardSettings = KeyboardSettings(
            autocorrect = autocorrect ?: DEFAULT_AUTOCORRECT,
            suggestions = suggestions ?: DEFAULT_SUGGESTIONS,
            theme = parseTheme(theme),
            keyShape = parseKeyShape(keyShape),
            activePack = parseActivePack(activePack),
            languageKey = languageKey ?: DEFAULT_LANGUAGE_KEY,
            currency = parseCurrency(currency),
            borderColorBlood = parseBorderColor(borderColorBlood),
            borderColorClassic = parseBorderColor(borderColorClassic),
            textColorBlood = parseTextColor(textColorBlood),
            textColorClassic = parseTextColor(textColorClassic),
            enabledPackIds = parseEnabledPacks(enabledPacks),
        )

        fun parseTheme(raw: String?): KeyboardTheme = KeyboardTheme.fromStorage(raw)

        fun parseKeyShape(raw: String?): KeyShape = KeyShape.fromStorage(raw)

        fun parseCurrency(raw: String?): Currency = Currency.fromStorage(raw)

        /** Canonical `#RRGGBB` override or null (default theme border); see [HexColor]. */
        fun parseBorderColor(raw: String?): String? = HexColor.normalize(raw)

        /** Canonical `#RRGGBB` label-color override or null (theme default text); see [HexColor]. */
        fun parseTextColor(raw: String?): String? = HexColor.normalize(raw)

        /** Pack ids share the catalog id shape; unknown or malformed values fall back to null. */
        fun parseActivePack(raw: String?): String? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return normalized.takeIf { PackCatalog.ID_PATTERN.matches(it) }
        }

        /**
         * CSV of enabled pack ids; malformed tokens are dropped instead of throwing so
         * garbage persisted by an older or hostile writer never breaks loading.
         */
        fun parseEnabledPacks(raw: String?): Set<String> {
            if (raw == null) return DEFAULT_ENABLED_PACK_IDS
            return raw.split(',')
                .map { it.trim().lowercase() }
                .filter { it.isNotEmpty() && PackCatalog.ID_PATTERN.matches(it) }
                .toSet()
        }
    }
}
