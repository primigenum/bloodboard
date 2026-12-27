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

    fun canLearn(suggestionsEnabled: Boolean, flags: EditorFlags): Boolean =
        suggestionsEnabled && !flags.noSuggestions && !flags.noPersonalizedLearning

    fun commitUpdates(
        word: String,
        prev1: String,
        prev2: String,
        delta: Int = COMMIT_DELTA,
    ): List<LearningUpdate> = buildUpdates(word, prev1, prev2, delta)

    fun tapUpdates(word: String, prev1: String, prev2: String): List<LearningUpdate> =
        buildUpdates(word, prev1, prev2, TAP_DELTA)

    private fun buildUpdates(
        word: String,
        prev1: String,
        prev2: String,
        delta: Int,
    ): List<LearningUpdate> {
        if (delta !in MIN_DELTA..MAX_DELTA) return emptyList()
        if (!LearningStore.isLearnableWord(word)) return emptyList()
        if (!LearningStore.isLearnableWord(prev1)) return emptyList()
        val updates = ArrayList<LearningUpdate>(2)
        updates.add(LearningUpdate("", prev1, word, delta))
        if (LearningStore.isLearnableWord(prev2)) {
            updates.add(LearningUpdate(prev2, prev1, word, delta))
        }
        return updates
    }
}
