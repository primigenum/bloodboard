package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionGatingTest {

    private fun prefixes(vararg texts: String) =
        texts.map { SuggestExItem(SuggestionKind.PREFIX, it) }

    private fun correction(text: String, auto: Boolean = false) =
        listOf(SuggestExItem(SuggestionKind.CORRECTION, text, 100, auto))

    @Test
    fun suggestionsDisabledPlansNothingForWordsOrNextWord() {
        val flags = EditorFlags()
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("hol", "", ""),
                flags,
                autocorrectEnabled = true,
                autocorrectSuppressed = false,
                suggestionsEnabled = false,
            ),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("", "son", "recomendaciones"),
                flags,
                autocorrectEnabled = true,
                autocorrectSuppressed = false,
                suggestionsEnabled = false,
            ),
        )
    }

    @Test
    fun autocorrectDisabledKeepsPrefixRequests() {
        val flags = EditorFlags()
        assertEquals(
            SuggestionRequest.ForWord("perrro", false),
            SuggestionPolicy.plan(
                TextContext("perrro", "", ""),
                flags,
                autocorrectEnabled = false,
                autocorrectSuppressed = false,
                suggestionsEnabled = true,
            ),
        )
        val chips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", false),
            EngineResult(prefixes = prefixes("perro", "perros"), corrections = correction("perro")),
        )
        assertEquals(listOf("perro", "perros"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
    }

    @Test
    fun sessionWithSuggestionsOffDropsRequestsAndChips() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.suggestionsEnabled = false
        for (c in "perrro") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.None, request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("perro"), corrections = correction("perro")),
        )
        assertTrue(chips.isEmpty())
        assertTrue(session.chips.isEmpty())
        // No correction is applied on a boundary even if a stale correction was cached.
        assertEquals("perrro ", session.boundaryCommit(" "))
    }

    @Test
    fun sessionWithSuggestionsOffIgnoresResultsEvenForValidToken() {
        val session = WordSession()
        session.resetField(EditorFlags())
        for (c in "perrro") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
        session.suggestionsEnabled = false
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("perro"), corrections = correction("perro", auto = true)),
        )
        assertTrue(chips.isEmpty())
        assertTrue(session.chips.isEmpty())
        assertEquals("perrro ", session.boundaryCommit(" "))
    }

    @Test
    fun sessionWithAutocorrectOffKeepsPrefixChipsAndSkipsBoundaryCorrection() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = false
        for (c in "perrro") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", false), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("perro", "perros"), corrections = correction("perro", auto = true)),
        )
        assertEquals(listOf("perro", "perros"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        assertEquals("perrro ", session.boundaryCommit(" "))
    }

    @Test
    fun sessionReenablingSuggestionsResumesNormalPlanning() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.suggestionsEnabled = false
        for (c in "hol") session.appendLetter(c.toString())
        val (_, off) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.None, off)
        session.suggestionsEnabled = true
        val (token, on) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.ForWord("hol", true), on)
        val chips = session.onResult(token, on, EngineResult(prefixes = prefixes("hola")))
        assertEquals(listOf("hola"), chips.map { it.text })
        assertFalse(chips.isEmpty())
    }

    @Test
    fun exactWordChipSurvivesWithAutocorrectDisabled() {
        val flags = EditorFlags()
        val request = SuggestionPolicy.plan(
            TextContext("van", "", ""),
            flags,
            autocorrectEnabled = false,
            autocorrectSuppressed = false,
            suggestionsEnabled = true,
        )
        assertEquals(SuggestionRequest.ForWord("van", false), request)
        val chips = SuggestionPolicy.buildChips(
            request,
            EngineResult(prefixes = prefixes("van", "vano"), corrections = correction("vano")),
        )
        assertEquals(listOf("van", "vano"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
    }

    @Test
    fun suggestionsOffTakesPrecedenceOverEditorFlags() {
        val flags = EditorFlags(noSuggestions = false, noPersonalizedLearning = true)
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("canción", "son", "recomendaciones"),
                flags,
                autocorrectEnabled = true,
                autocorrectSuppressed = false,
                suggestionsEnabled = false,
            ),
        )
    }

    @Test
    fun restrictedInputTypesPlanNothingForWordsAndNextWord() {
        val classText = 0x00000001
        val flagNoSuggestions = 0x00080000
        val restrictedInputTypes = listOf(
            classText or flagNoSuggestions,
            0x00000001 or 0x00000010, // URI
            0x00000001 or 0x00000020, // email address
            0x00000001 or 0x00000030, // email subject
            0x00000001 or 0x00000080, // password
            0x00000001 or 0x00000090, // visible password
            0x00000001 or 0x000000d0, // web email address
            0x00000001 or 0x000000e0, // web password
        )
        for (inputType in restrictedInputTypes) {
            val flags = EditorFlags.from(0, inputType)
            assertTrue("inputType 0x${inputType.toString(16)}", flags.noSuggestions)
            assertEquals(
                SuggestionRequest.None,
                SuggestionPolicy.plan(
                    TextContext("perrro", "", ""),
                    flags,
                    autocorrectEnabled = true,
                    autocorrectSuppressed = false,
                ),
            )
            assertEquals(
                SuggestionRequest.None,
                SuggestionPolicy.plan(
                    TextContext("", "son", "recomendaciones"),
                    flags,
                    autocorrectEnabled = true,
                    autocorrectSuppressed = false,
                ),
            )
            assertFalse(
                SuggestionPolicy.shouldApplyCorrection(
                    word = "perrro",
                    correction = "perro",
                    auto = true,
                    autocorrectEnabled = true,
                    autocorrectSuppressed = false,
                    flags = flags,
                ),
            )
        }
        // A normal text field keeps planning suggestions and autocorrection.
        val normal = EditorFlags.from(0, classText)
        assertFalse(normal.noSuggestions)
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(
                TextContext("perrro", "", ""),
                normal,
                autocorrectEnabled = true,
                autocorrectSuppressed = false,
            ),
        )
    }
}
