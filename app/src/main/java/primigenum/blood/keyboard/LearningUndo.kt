package primigenum.blood.keyboard

// Conservative undo signal for a just-applied chip. Only the first action after a
// chip apply can revert its reinforcement, and only when that action is a backspace
// whose text before the cursor is exactly the inserted chip text. Any other action
// (letter, boundary, chip, enter, cursor move, field change) disarms the pending undo
// in the caller. Pure logic; the IME service owns the pending state and applies the
// returned rows through LearningStore.penalize.

object LearningUndo {
    data class Pending(
        val updates: List<LearningPolicy.LearningUpdate>,
        val insertedText: String,
    )

    enum class Signal { BACKSPACE, LETTER, BOUNDARY, CHIP, FIELD, CURSOR }

    // Returns the updates to penalize; empty when there is no pending undo, the signal
    // is not a backspace, or the cursor is not right after the inserted chip text.
    fun decide(
        pending: Pending?,
        signal: Signal,
        textBeforeCursor: String?,
    ): List<LearningPolicy.LearningUpdate> {
        if (pending == null || signal != Signal.BACKSPACE) return emptyList()
        if (pending.updates.isEmpty()) return emptyList()
        val inserted = pending.insertedText
        if (inserted.isEmpty() || textBeforeCursor != inserted) return emptyList()
        return pending.updates
    }
}
