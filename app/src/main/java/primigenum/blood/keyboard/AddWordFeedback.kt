package primigenum.blood.keyboard

// User-facing result of adding a word to the local dictionary. Covers both the IME
// chip/menu path (where the engine result is always available) and Settings, which
// may persist a word before any engine is bound (PENDING_VALIDATION). Pure JVM so
// the outcome-to-message mapping is unit-testable without Android.
enum class AddWordOutcome {
    ADDED,
    ALREADY_USER,
    ALREADY_LANGUAGE,
    INVALID,
    FULL,
    PERSONALIZATION_OFF,
    SAVE_FAILED,
    PENDING_VALIDATION,
}

object AddWordFeedback {
    // String resources take the word as %1$s so callers show the same messages from
    // the IME service (Toast) and from Settings.
    fun messageRes(outcome: AddWordOutcome): Int = when (outcome) {
        AddWordOutcome.ADDED -> R.string.add_word_added
        AddWordOutcome.ALREADY_USER -> R.string.add_word_already_user
        AddWordOutcome.ALREADY_LANGUAGE -> R.string.add_word_already_language
        AddWordOutcome.INVALID -> R.string.add_word_invalid
        AddWordOutcome.FULL -> R.string.add_word_full
        AddWordOutcome.PERSONALIZATION_OFF -> R.string.add_word_personalization_off
        AddWordOutcome.SAVE_FAILED -> R.string.add_word_save_failed
        AddWordOutcome.PENDING_VALIDATION -> R.string.add_word_pending_validation
    }
}
