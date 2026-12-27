package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LearningPolicyTest {

    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun canLearnTableCoversSuggestionsAndPrivacyFlags() {
        for (suggestions in listOf(true, false)) {
            for (noSuggestions in listOf(true, false)) {
                for (noPersonalized in listOf(true, false)) {
                    val flags = EditorFlags(
                        noSuggestions = noSuggestions,
                        noPersonalizedLearning = noPersonalized,
                    )
                    val expected = suggestions && !noSuggestions && !noPersonalized
                    assertEquals(
                        "suggestions=$suggestions noSuggestions=$noSuggestions noPersonalized=$noPersonalized",
                        expected,
                        LearningPolicy.canLearn(suggestions, flags),
                    )
                }
            }
        }
        assertTrue(LearningPolicy.canLearn(true, EditorFlags()))
        assertFalse(LearningPolicy.canLearn(false, EditorFlags()))
    }

    @Test
    fun commitUpdatesEmitsBigramThenTrigramWithCommitDelta() {
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "hola", "mundo", 1),
                LearningPolicy.LearningUpdate("que", "hola", "mundo", 1),
            ),
            LearningPolicy.commitUpdates("mundo", prev1 = "hola", prev2 = "que"),
        )
        assertEquals(1, LearningPolicy.COMMIT_DELTA)
    }

    @Test
    fun commitUpdatesOnlyBigramWhenPrev2IsEmptyOrInvalid() {
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 1)),
            LearningPolicy.commitUpdates("mundo", prev1 = "hola", prev2 = ""),
        )
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 1)),
            LearningPolicy.commitUpdates("mundo", prev1 = "hola", prev2 = "dos palabras"),
        )
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 1)),
            LearningPolicy.commitUpdates("mundo", prev1 = "hola", prev2 = "a\tb"),
        )
    }

    @Test
    fun updatesAreEmptyWithoutValidPrev1OrWord() {
        for (prev1 in listOf("", " ", "dos palabras", "a\tb")) {
            assertEquals(emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates("mundo", prev1, "que"))
            assertEquals(emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates("mundo", prev1, "que"))
        }
        for (word in listOf("", " ", "dos palabras", "a\nb", "a".repeat(33), "\uD83D\uDE00".repeat(33))) {
            assertEquals(emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates(word, "hola", "que"))
            assertEquals(emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates(word, "hola", "que"))
        }
    }

    @Test
    fun policyRejectsNonAlphabeticTokensForWordPrev1AndPrev2() {
        for (word in listOf("hola1", "1", "a-b", "a_b", "a@b", "😀", "a😀", "½")) {
            assertEquals("word=$word", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates(word, "hola", "que"))
            assertEquals("word=$word", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates(word, "hola", "que"))
        }
        for (prev1 in listOf("hola1", "a-b", "😀", "½")) {
            assertEquals("prev1=$prev1", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates("mundo", prev1, "que"))
            assertEquals("prev1=$prev1", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates("mundo", prev1, "que"))
        }
        for (prev2 in listOf("que2", "a-b", "a@b", "😀")) {
            assertEquals(
                "prev2=$prev2",
                listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 1)),
                LearningPolicy.commitUpdates("mundo", "hola", prev2),
            )
            assertEquals(
                "prev2=$prev2",
                listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 4)),
                LearningPolicy.tapUpdates("mundo", "hola", prev2),
            )
        }
    }

    @Test
    fun policyAcceptsUnicodeLettersAndSingleLetterWords() {
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "y", "a", 1),
                LearningPolicy.LearningUpdate("привет", "y", "a", 1),
            ),
            LearningPolicy.commitUpdates("a", prev1 = "y", prev2 = "привет"),
        )
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "canción", "niña", 4),
                LearningPolicy.LearningUpdate("über", "canción", "niña", 4),
            ),
            LearningPolicy.tapUpdates("niña", prev1 = "canción", prev2 = "über"),
        )
    }

    @Test
    fun tapUpdatesUsesTapDelta() {
        assertEquals(4, LearningPolicy.TAP_DELTA)
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "hola", "mundo", 4),
                LearningPolicy.LearningUpdate("que", "hola", "mundo", 4),
            ),
            LearningPolicy.tapUpdates("mundo", prev1 = "hola", prev2 = "que"),
        )
    }

    @Test
    fun outOfRangeDeltaReturnsEmptyList() {
        for (delta in listOf(0, -1, -100, 1_000_001)) {
            assertEquals(
                "delta=$delta",
                emptyList<LearningPolicy.LearningUpdate>(),
                LearningPolicy.commitUpdates("mundo", "hola", "que", delta),
            )
        }
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "hola", "mundo", 1_000_000),
                LearningPolicy.LearningUpdate("que", "hola", "mundo", 1_000_000),
            ),
            LearningPolicy.commitUpdates("mundo", "hola", "que", 1_000_000),
        )
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "hola", "mundo", 3)),
            LearningPolicy.commitUpdates("mundo", "hola", "", 3),
        )
    }

    @Test
    fun policyNeverWritesStoresOrDisk() {
        assertTrue(LearningPolicy.canLearn(true, EditorFlags()))
        LearningPolicy.commitUpdates("mundo", "hola", "que")
        LearningPolicy.tapUpdates("mundo", "hola", "que")
        LearningPolicy.commitUpdates("Xkopr", "hola", "")
        assertTrue(temp.root.listFiles().isNullOrEmpty())
        assertFalse(File(temp.root, "teclado_blood").exists())
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
        assertEquals(emptyList<LearningEntry>(), LearningStore.load(temp.root, "es"))
    }
}
