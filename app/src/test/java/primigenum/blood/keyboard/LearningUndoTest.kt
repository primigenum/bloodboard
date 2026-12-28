package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LearningUndoTest {

    private val updates = listOf(
        LearningPolicy.LearningUpdate("", "hola", "mundo", LearningPolicy.TAP_DELTA),
        LearningPolicy.LearningUpdate("que", "hola", "mundo", LearningPolicy.TAP_DELTA),
    )

    private fun pending(text: String = "mundo ") = LearningUndo.Pending(updates, text)

    @Test
    fun firstBackspaceOverInsertedChipTextReturnsUpdatesToPenalize() {
        assertEquals(
            updates,
            LearningUndo.decide(pending(), LearningUndo.Signal.BACKSPACE, "mundo "),
        )
        // Replace-style text without trailing space also matches exactly.
        assertEquals(
            updates,
            LearningUndo.decide(pending("tal"), LearningUndo.Signal.BACKSPACE, "tal"),
        )
        assertTrue(updates.all { it.delta == 4 })
    }

    @Test
    fun anyOtherSignalNeverPenalizes() {
        for (signal in LearningUndo.Signal.entries) {
            if (signal == LearningUndo.Signal.BACKSPACE) continue
            assertEquals(
                "signal=$signal",
                emptyList<LearningPolicy.LearningUpdate>(),
                LearningUndo.decide(pending(), signal, "mundo "),
            )
        }
    }

    @Test
    fun backspaceWithDifferentTextBeforeCursorNeverPenalizes() {
        // Cursor moved elsewhere, host edited the text, or only a prefix matches.
        for (before in listOf(
            null,
            "",
            "mun",
            "mundo",
            "hola mundo!",
            "xmun",
            "Mundo ",
        )) {
            assertEquals(
                "before=$before",
                emptyList<LearningPolicy.LearningUpdate>(),
                LearningUndo.decide(pending(), LearningUndo.Signal.BACKSPACE, before),
            )
        }
    }

    @Test
    fun absentEmptyPendingNeverPenalizesAndDecisionIsDeterministic() {
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningUndo.decide(null, LearningUndo.Signal.BACKSPACE, "mundo "),
        )
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningUndo.decide(LearningUndo.Pending(emptyList(), "mundo "), LearningUndo.Signal.BACKSPACE, "mundo "),
        )
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningUndo.decide(pending(""), LearningUndo.Signal.BACKSPACE, ""),
        )
        assertEquals(
            LearningUndo.decide(pending(), LearningUndo.Signal.BACKSPACE, "mundo "),
            LearningUndo.decide(pending(), LearningUndo.Signal.BACKSPACE, "mundo "),
        )
    }
}
