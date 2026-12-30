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
    fun canLearnTableCoversLearningSwitchSuggestionsAndPrivacyFlags() {
        for (learning in listOf(true, false)) {
            for (suggestions in listOf(true, false)) {
                for (noSuggestions in listOf(true, false)) {
                    for (noPersonalized in listOf(true, false)) {
                        val flags = EditorFlags(
                            noSuggestions = noSuggestions,
                            noPersonalizedLearning = noPersonalized,
                        )
                        val expected = learning && suggestions && !noSuggestions && !noPersonalized
                        assertEquals(
                            "learning=$learning suggestions=$suggestions noSuggestions=$noSuggestions noPersonalized=$noPersonalized",
                            expected,
                            LearningPolicy.canLearn(learning, suggestions, flags),
                        )
                    }
                }
            }
        }
        assertTrue(LearningPolicy.canLearn(true, true, EditorFlags()))
        assertFalse(LearningPolicy.canLearn(false, true, EditorFlags()))
        assertFalse(LearningPolicy.canLearn(true, false, EditorFlags()))
    }

    @Test
    fun canLearnRejectsPrivateFieldsByInputTypeAndImeOptions() {
        val text = 0x00000001
        val number = 0x00000002
        val textPassword = text or 0x00000080
        val textVisiblePassword = text or 0x00000090
        val textWebPassword = text or 0x000000e0
        val numberPassword = number or 0x00000010
        val noPersonalized = EditorFlags.FLAG_NO_PERSONALIZED_LEARNING
        val normalFlags = EditorFlags()
        for ((inputType, imeOptions) in listOf(
            textPassword to 0,
            textVisiblePassword to 0,
            textWebPassword to 0,
            numberPassword to 0,
            text to noPersonalized,
            0 to noPersonalized,
        )) {
            assertFalse(
                "inputType=0x${inputType.toString(16)} imeOptions=0x${imeOptions.toString(16)}",
                LearningPolicy.canLearn(true, true, normalFlags, inputType, imeOptions),
            )
            assertFalse(
                "inputType=0x${inputType.toString(16)} imeOptions=0x${imeOptions.toString(16)}",
                LearningPolicy.personalizationAllowed(true, normalFlags, inputType, imeOptions),
            )
        }
        assertTrue(LearningPolicy.canLearn(true, true, normalFlags, text, 0))
        assertTrue(LearningPolicy.canLearn(true, true, normalFlags, number, 0))
        assertTrue(LearningPolicy.canLearn(true, true, normalFlags, 0, 0))
        assertTrue(LearningPolicy.personalizationAllowed(true, normalFlags, text, 0))
        // The switch is the outer gate for both decisions.
        assertFalse(LearningPolicy.canLearn(false, true, normalFlags, text, 0))
        assertFalse(LearningPolicy.personalizationAllowed(false, normalFlags, text, 0))
        // Flags alone also disable both decisions.
        assertFalse(LearningPolicy.canLearn(true, true, EditorFlags(noSuggestions = true), text, 0))
        assertTrue(LearningPolicy.personalizationAllowed(true, EditorFlags(noSuggestions = true), text, 0))
        assertFalse(
            LearningPolicy.personalizationAllowed(
                true,
                EditorFlags(noPersonalizedLearning = true),
                text,
                0,
            ),
        )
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
        for (word in listOf("hola1", "1", "a--b", "-ab", "ab-", "a_b", "a@b", "😀", "a😀", "½")) {
            assertEquals("word=$word", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates(word, "hola", "que"))
            assertEquals("word=$word", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates(word, "hola", "que"))
        }
        for (prev1 in listOf("hola1", "a--b", "😀", "½")) {
            assertEquals("prev1=$prev1", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.commitUpdates("mundo", prev1, "que"))
            assertEquals("prev1=$prev1", emptyList<LearningPolicy.LearningUpdate>(), LearningPolicy.tapUpdates("mundo", prev1, "que"))
        }
        for (prev2 in listOf("que2", "a--b", "a@b", "😀")) {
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
    fun policyAcceptsCompoundsAndPackApostrophes() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate("", "deep", "deep-research", 1),
                LearningPolicy.LearningUpdate("the", "deep", "deep-research", 1),
            ),
            LearningPolicy.commitUpdates("deep-research", prev1 = "deep", prev2 = "the", rules = es),
        )
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "I", "don't", 1)),
            LearningPolicy.commitUpdates("don't", prev1 = "I", prev2 = "", rules = en),
        )
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningPolicy.commitUpdates("don't", prev1 = "I", prev2 = "", rules = es),
        )
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningPolicy.commitUpdates("don't", prev1 = "I", prev2 = ""),
        )
        assertEquals(
            emptyList<LearningPolicy.LearningUpdate>(),
            LearningPolicy.tapUpdates("O'Connor", prev1 = "deep", prev2 = "", rules = es),
        )
        assertEquals(
            listOf(LearningPolicy.LearningUpdate("", "deep", "O'Connor", 4)),
            LearningPolicy.tapUpdates("O'Connor", prev1 = "deep", prev2 = "", rules = en),
        )
    }

    @Test
    fun policyNeverWritesStoresOrDisk() {
        assertTrue(LearningPolicy.canLearn(true, true, EditorFlags()))
        LearningPolicy.commitUpdates("mundo", "hola", "que")
        LearningPolicy.tapUpdates("mundo", "hola", "que")
        LearningPolicy.commitUpdates("Xkopr", "hola", "")
        assertTrue(temp.root.listFiles().isNullOrEmpty())
        assertFalse(File(temp.root, "teclado_blood").exists())
        assertEquals(emptyList<String>(), UserLexiconStore.load(temp.root, "es"))
        assertEquals(emptyList<LearningEntry>(), LearningStore.load(temp.root, "es"))
    }
}
