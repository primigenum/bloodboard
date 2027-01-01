package primigenum.blood.keyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * Thin Android wrapper around the `bloodboard_settings` SharedPreferences file.
 * Reads tolerate missing or mistyped values by falling back to KeyboardSettings defaults.
 */
class KeyboardPreferences internal constructor(
    val sharedPreferences: SharedPreferences,
) {
    fun load(): KeyboardSettings = KeyboardSettings.fromRaw(
        autocorrect = readBoolean(KeyboardSettings.KEY_AUTOCORRECT, KeyboardSettings.DEFAULT_AUTOCORRECT),
        suggestions = readBoolean(KeyboardSettings.KEY_SUGGESTIONS, KeyboardSettings.DEFAULT_SUGGESTIONS),
        theme = readString(KeyboardSettings.KEY_THEME),
        keyShape = readString(KeyboardSettings.KEY_KEY_SHAPE),
        activePack = readString(KeyboardSettings.KEY_ACTIVE_PACK),
        languageKey = readBoolean(KeyboardSettings.KEY_LANGUAGE_KEY, KeyboardSettings.DEFAULT_LANGUAGE_KEY),
        currency = readString(KeyboardSettings.KEY_CURRENCY),
        borderColorBlood = readString(KeyboardSettings.KEY_BORDER_COLOR_BLOOD),
        borderColorClassic = readString(KeyboardSettings.KEY_BORDER_COLOR_CLASSIC),
        textColorBlood = readString(KeyboardSettings.KEY_TEXT_COLOR_BLOOD),
        textColorClassic = readString(KeyboardSettings.KEY_TEXT_COLOR_CLASSIC),
        enabledPacks = readString(KeyboardSettings.KEY_ENABLED_PACKS),
    )

    /** Uses commit so an activity or IME restart right after a toggle sees the new values. */
    fun save(settings: KeyboardSettings): Boolean {
        val editor = sharedPreferences.edit()
            .putBoolean(KeyboardSettings.KEY_AUTOCORRECT, settings.autocorrect)
            .putBoolean(KeyboardSettings.KEY_SUGGESTIONS, settings.suggestions)
            .putString(KeyboardSettings.KEY_THEME, settings.theme.storageValue)
            .putString(KeyboardSettings.KEY_KEY_SHAPE, settings.keyShape.storageValue)
            .putBoolean(KeyboardSettings.KEY_LANGUAGE_KEY, settings.languageKey)
            .putString(KeyboardSettings.KEY_CURRENCY, settings.currency.storageValue)
        val activePack = settings.activePack
        if (activePack == null) {
            editor.remove(KeyboardSettings.KEY_ACTIVE_PACK)
        } else {
            editor.putString(KeyboardSettings.KEY_ACTIVE_PACK, activePack)
        }
        putColorOverride(editor, KeyboardSettings.KEY_BORDER_COLOR_BLOOD, settings.borderColorBlood)
        putColorOverride(editor, KeyboardSettings.KEY_BORDER_COLOR_CLASSIC, settings.borderColorClassic)
        putColorOverride(editor, KeyboardSettings.KEY_TEXT_COLOR_BLOOD, settings.textColorBlood)
        putColorOverride(editor, KeyboardSettings.KEY_TEXT_COLOR_CLASSIC, settings.textColorClassic)
        val enabledPacks = settings.enabledPackIds.sorted().joinToString(",")
        if (enabledPacks.isEmpty()) {
            editor.remove(KeyboardSettings.KEY_ENABLED_PACKS)
        } else {
            editor.putString(KeyboardSettings.KEY_ENABLED_PACKS, enabledPacks)
        }
        return editor.commit()
    }

    /** Opt-in typing trace capture; kept outside KeyboardSettings so saves never clear it. */
    var traceRecordingEnabled: Boolean
        get() = readBoolean(KEY_TRACES_ENABLED, DEFAULT_TRACES_ENABLED)
        set(value) {
            sharedPreferences.edit().putBoolean(KEY_TRACES_ENABLED, value).commit()
        }

    /** "Aprender de como escribes" switch (on by default); independent from Sugerencias. */
    var learningEnabled: Boolean
        get() = readBoolean(KEY_LEARNING_ENABLED, DEFAULT_LEARNING_ENABLED)
        set(value) {
            sharedPreferences.edit().putBoolean(KEY_LEARNING_ENABLED, value).commit()
        }

    /** Stores canonical #RRGGBB or removes the key so the theme default stays implicit. */
    private fun putColorOverride(editor: SharedPreferences.Editor, key: String, raw: String?) {
        val normalized = HexColor.normalize(raw)
        if (normalized == null) {
            editor.remove(key)
        } else {
            editor.putString(key, normalized)
        }
    }

    private fun readBoolean(key: String, defaultValue: Boolean): Boolean = try {
        sharedPreferences.getBoolean(key, defaultValue)
    } catch (e: ClassCastException) {
        defaultValue
    }

    private fun readString(key: String): String? = try {
        sharedPreferences.getString(key, null)
    } catch (e: ClassCastException) {
        null
    }

    companion object {
        const val KEY_TRACES_ENABLED = "diag_traces_enabled"
        const val DEFAULT_TRACES_ENABLED = false
        const val KEY_LEARNING_ENABLED = "learning_enabled"
        const val DEFAULT_LEARNING_ENABLED = true

        fun open(context: Context): KeyboardPreferences = KeyboardPreferences(
            context.applicationContext.getSharedPreferences(
                KeyboardSettings.PREFS_NAME,
                Context.MODE_PRIVATE,
            ),
        )
    }
}
