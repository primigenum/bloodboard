package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SuggestionGatingTest {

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
            EngineResult(prefixSuggestions = listOf("perro", "perros"), correction = "perro"),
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
            EngineResult(prefixSuggestions = listOf("perro"), correction = "perro"),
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
            EngineResult(prefixSuggestions = listOf("perro"), correction = "perro"),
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
            EngineResult(prefixSuggestions = listOf("perro", "perros"), correction = "perro"),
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
        val chips = session.onResult(token, on, EngineResult(prefixSuggestions = listOf("hola")))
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
            EngineResult(prefixSuggestions = listOf("van", "vano"), correction = "vano"),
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
}
