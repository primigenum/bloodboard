package primigenum.blood.keyboard

// Pure learning gating and row planning. No Android imports, no file or store writes:
// callers decide when to persist the returned updates.

object LearningPolicy {
    const val COMMIT_DELTA = 1

    // A prediction chip tap keeps its base commit delta plus a bonus of 3.
    const val TAP_DELTA = 4

    private const val MIN_DELTA = 1
    private const val MAX_DELTA = 1_000_000

    data class LearningUpdate(
        val prev2: String,
        val prev1: String,
        val next: String,
        val delta: Int,
    )

    // The global learning switch, the suggestions setting, editor flags and private
    // fields (password/number_password/IME_FLAG_NO_PERSONALIZED_LEARNING) must all
    // allow learning before any row is recorded or replayed.
    fun canLearn(
        learningEnabled: Boolean,
        suggestionsEnabled: Boolean,
        flags: EditorFlags,
        inputType: Int = 0,
        imeOptions: Int = 0,
    ): Boolean = learningEnabled &&
        suggestionsEnabled &&
        !flags.noSuggestions &&
        !flags.noPersonalizedLearning &&
        !TracePrivacy.isPasswordField(inputType, imeOptions)

    // Whether the engine may use personalization (user lexicon + learning) in the field.
    fun personalizationAllowed(
        learningEnabled: Boolean,
        flags: EditorFlags,
        inputType: Int = 0,
        imeOptions: Int = 0,
    ): Boolean = learningEnabled &&
        !flags.noPersonalizedLearning &&
        !TracePrivacy.isPasswordField(inputType, imeOptions)

    fun commitUpdates(
        word: String,
        prev1: String,
        prev2: String,
        delta: Int = COMMIT_DELTA,
        rules: PackRules? = null,
    ): List<LearningUpdate> = buildUpdates(word, prev1, prev2, delta, rules)

    fun tapUpdates(
        word: String,
        prev1: String,
        prev2: String,
        rules: PackRules? = null,
    ): List<LearningUpdate> = buildUpdates(word, prev1, prev2, TAP_DELTA, rules)

    private fun buildUpdates(
        word: String,
        prev1: String,
        prev2: String,
        delta: Int,
        rules: PackRules?,
    ): List<LearningUpdate> {
        if (delta !in MIN_DELTA..MAX_DELTA) return emptyList()
        if (!LearningStore.isLearnableWord(word, rules)) return emptyList()
        if (!LearningStore.isLearnableWord(prev1, rules)) return emptyList()
        val updates = ArrayList<LearningUpdate>(2)
        updates.add(LearningUpdate("", prev1, word, delta))
        if (LearningStore.isLearnableWord(prev2, rules)) {
            updates.add(LearningUpdate(prev2, prev1, word, delta))
        }
        return updates
    }
}
