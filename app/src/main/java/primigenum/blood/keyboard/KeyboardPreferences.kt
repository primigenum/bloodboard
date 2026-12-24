package primigenum.blood.keyboard

import android.content.Context
import android.content.SharedPreferences

/**
 * Thin Android wrapper around the `bloodboard_settings` SharedPreferences file.
 * Reads tolerate missing or mistyped values by falling back to KeyboardSettings defaults.
 */
class KeyboardPreferences private constructor(
    val sharedPreferences: SharedPreferences,
) {
    fun load(): KeyboardSettings = KeyboardSettings.fromRaw(
        autocorrect = readBoolean(KeyboardSettings.KEY_AUTOCORRECT, KeyboardSettings.DEFAULT_AUTOCORRECT),
        suggestions = readBoolean(KeyboardSettings.KEY_SUGGESTIONS, KeyboardSettings.DEFAULT_SUGGESTIONS),
        theme = readString(KeyboardSettings.KEY_THEME),
        keyShape = readString(KeyboardSettings.KEY_KEY_SHAPE),
        activePack = readString(KeyboardSettings.KEY_ACTIVE_PACK),
        languageKey = readBoolean(KeyboardSettings.KEY_LANGUAGE_KEY, KeyboardSettings.DEFAULT_LANGUAGE_KEY),
    )

    /** Uses commit so an activity or IME restart right after a toggle sees the new values. */
    fun save(settings: KeyboardSettings): Boolean {
        val editor = sharedPreferences.edit()
            .putBoolean(KeyboardSettings.KEY_AUTOCORRECT, settings.autocorrect)
            .putBoolean(KeyboardSettings.KEY_SUGGESTIONS, settings.suggestions)
            .putString(KeyboardSettings.KEY_THEME, settings.theme.storageValue)
            .putString(KeyboardSettings.KEY_KEY_SHAPE, settings.keyShape.storageValue)
            .putBoolean(KeyboardSettings.KEY_LANGUAGE_KEY, settings.languageKey)
        val activePack = settings.activePack
        if (activePack == null) {
            editor.remove(KeyboardSettings.KEY_ACTIVE_PACK)
        } else {
            editor.putString(KeyboardSettings.KEY_ACTIVE_PACK, activePack)
        }
        return editor.commit()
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
        fun open(context: Context): KeyboardPreferences = KeyboardPreferences(
            context.applicationContext.getSharedPreferences(
                KeyboardSettings.PREFS_NAME,
                Context.MODE_PRIVATE,
            ),
        )
    }
}
