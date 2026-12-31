package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
                suggestionsEnabled = false,
            ),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("", "son", "recomendaciones"),
                flags,
                suggestionsEnabled = false,
            ),
        )
    }

    @Test
    fun autocorrectDisabledStillRequestsAndShowsCorrectionChips() {
        val flags = EditorFlags()
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(
                TextContext("perrro", "", ""),
                flags,
                suggestionsEnabled = true,
            ),
        )
        val chips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", true),
            EngineResult(prefixes = prefixes("perro", "perros"), corrections = correction("perro", auto = true)),
        )
        assertEquals(
            listOf(
                SuggestionChip("perro", SuggestionKind.CORRECTION, 100, true),
                SuggestionChip("perros", SuggestionKind.PREFIX, 0, false),
                SuggestionChip("perrro", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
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
    fun sessionWithAutocorrectOffShowsCorrectionChipsAndSkipsBoundaryCorrection() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = false
        for (c in "perrro") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("perro", "perros"), corrections = correction("perro", auto = true)),
        )
        assertEquals(
            listOf(
                SuggestionChip("perro", SuggestionKind.CORRECTION, 100, true),
                SuggestionChip("perros", SuggestionKind.PREFIX, 0, false),
                SuggestionChip("perrro", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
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
        assertEquals(
            SuggestionRequest.ForWord("hol", true),
            on,
        )
        val chips = session.onResult(token, on, EngineResult(prefixes = prefixes("hola")))
        assertEquals(listOf("hola", "hol"), chips.map { it.text })
        assertEquals(SuggestionKind.ADD_WORD, chips.last().kind)
    }

    @Test
    fun sessionHidesAddWordChipWhenEngineOrPackUnavailable() {
        val session = WordSession()
        session.resetField(EditorFlags())
        for (c in "Xkopr") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(TextContext("Xkopr", "", ""))
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), request)
        assertTrue(session.onResult(token, request, EngineResult(), allowAddWord = false).isEmpty())
        val unavailable = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("Xkoprx")),
            allowAddWord = false,
        )
        assertEquals(listOf(SuggestionChip("Xkoprx", SuggestionKind.PREFIX)), unavailable)
        val available = session.onResult(token, request, EngineResult(prefixes = prefixes("Xkoprx")))
        assertEquals(
            listOf(
                SuggestionChip("Xkoprx", SuggestionKind.PREFIX),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            available,
        )
    }

    @Test
    fun suggestionsOffTakesPrecedenceOverEditorFlags() {
        val flags = EditorFlags(noSuggestions = false, noPersonalizedLearning = true)
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("canción", "son", "recomendaciones"),
                flags,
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
                ),
            )
            assertEquals(
                SuggestionRequest.None,
                SuggestionPolicy.plan(
                    TextContext("", "son", "recomendaciones"),
                    flags,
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
        // A normal text field keeps planning suggestions and corrections.
        val normal = EditorFlags.from(0, classText)
        assertFalse(normal.noSuggestions)
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(
                TextContext("perrro", "", ""),
                normal,
            ),
        )
    }

    private fun bkenCorrections() = WireDecoder.parseSuggestEx(
        "C\tbien\t90000000000000\t1\nC\tbuen\t80000000000000\t0\n".toByteArray(Charsets.UTF_8),
    )

    @Test
    fun bkenWithAutocorrectOffShowsBienAndBuenAndKeepsRawText() {
        val context = TextContext(currentWord = "bken", prevWord = "ha", lastWord = "funciona")
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = false
        for (c in "bken") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(context)
        assertEquals(SuggestionRequest.ForWord("bken", true, "funciona", "ha"), request)
        val chips = session.onResult(token, request, EngineResult(corrections = bkenCorrections()))
        assertEquals(
            listOf(
                SuggestionChip("bien", SuggestionKind.CORRECTION, 90000000000000L, true),
                SuggestionChip("buen", SuggestionKind.CORRECTION, 80000000000000L, false),
            ),
            chips,
        )
        // The correction is cached but the setting is off, so space commits the raw word.
        assertEquals("bken ", session.boundaryCommit(" "))
        assertEquals("", session.composition)

        // Tapping the chip replaces the word; Enter commits the composition as typed.
        val tap = WordSession()
        tap.resetField(EditorFlags())
        for (c in "bken") tap.appendLetter(c.toString())
        val (tapToken, tapRequest) = tap.requestFor(context)
        val tapChips = tap.onResult(tapToken, tapRequest, EngineResult(corrections = bkenCorrections()))
        assertEquals("bien ", tap.applyChip(tapChips[0]))

        val enter = WordSession()
        enter.resetField(EditorFlags())
        enter.autocorrectEnabled = true
        for (c in "bken") enter.appendLetter(c.toString())
        val (enterToken, enterRequest) = enter.requestFor(context)
        enter.onResult(enterToken, enterRequest, EngineResult(corrections = bkenCorrections()))
        assertEquals("bken", enter.onEnter())
    }

    @Test
    fun bkenWithAutocorrectOnAppliesBienOnSpace() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = true
        for (c in "bken") session.appendLetter(c.toString())
        val (token, request) = session.requestFor(
            TextContext(currentWord = "bken", prevWord = "ha", lastWord = "funciona"),
        )
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = bkenCorrections()),
        )
        assertEquals(listOf("bien", "buen"), chips.map { it.text })
        assertEquals("bien ", session.boundaryCommit(" "))
    }

    @Test
    fun backspaceKeepsCorrectionChipsButSuppressesAutomaticReplacement() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = true
        for (c in "bken") session.appendLetter(c.toString())
        assertTrue(session.deleteBackward())
        session.appendLetter("n")
        assertTrue(session.autocorrectSuppressed)
        val (token, request) = session.requestFor(
            TextContext(currentWord = "bken", prevWord = "ha", lastWord = "funciona"),
        )
        assertEquals(SuggestionRequest.ForWord("bken", true, "funciona", "ha"), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = bkenCorrections()),
        )
        assertEquals(listOf("bien", "buen"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.CORRECTION })
        assertEquals("bken ", session.boundaryCommit(" "))
    }

    @Test
    fun restrictedAndGatedSessionsNeverMarkUnknownWordOrOfferMenu() {
        fun sessionFor(
            flags: EditorFlags,
            suggestions: Boolean = true,
            allowAddWord: Boolean = true,
            result: EngineResult = EngineResult(),
            word: String = "Xkopr",
        ): WordSession {
            val session = WordSession()
            session.resetField(flags)
            session.suggestionsEnabled = suggestions
            for (c in word) session.appendLetter(c.toString())
            val (token, request) = session.requestFor(TextContext(word, "", ""))
            session.onResult(token, request, result, allowAddWord = allowAddWord)
            return session
        }
        val allowed = sessionFor(EditorFlags())
        assertNotNull(allowed.unknownWord)
        assertTrue(
            allowed.unknownWord!!.menu.any { it.kind == WordMenuItemKind.ADD_WORD },
        )

        val gated = listOf(
            "suggestions off" to sessionFor(EditorFlags(), suggestions = false),
            "allowAddWord false" to sessionFor(EditorFlags(), allowAddWord = false),
            "noSuggestions" to sessionFor(EditorFlags(noSuggestions = true)),
            "noPersonalizedLearning" to sessionFor(EditorFlags(noPersonalizedLearning = true)),
            "known" to sessionFor(EditorFlags(), result = EngineResult(known = true)),
            "incomplete" to sessionFor(EditorFlags(), result = EngineResult(complete = false)),
        )
        for ((label, session) in gated) {
            assertNull(label, session.unknownWord)
            assertTrue(label, session.unknownWord?.menu.isNullOrEmpty())
        }
        assertTrue(gated[0].second.chips.isEmpty())
        assertTrue(gated[1].second.chips.isEmpty())
        assertTrue(gated[2].second.chips.isEmpty())
        assertTrue(gated[3].second.chips.isEmpty())
        assertTrue(gated[4].second.chips.isEmpty())

        val classText = 0x00000001
        val restricted = listOf(
            classText or 0x00080000, // no suggestions flag
            classText or 0x00000010, // URI
            classText or 0x00000020, // email address
            classText or 0x00000030, // email subject
            classText or 0x00000080, // password
            classText or 0x00000090, // visible password
            classText or 0x000000d0, // web email address
            classText or 0x000000e0, // web password
        )
        for (inputType in restricted) {
            val flags = EditorFlags.from(0, inputType)
            assertTrue("inputType 0x${inputType.toString(16)}", flags.noSuggestions)
            val session = sessionFor(flags)
            assertNull("inputType 0x${inputType.toString(16)}", session.unknownWord)
            assertTrue(session.chips.isEmpty())
            assertTrue(
                SuggestionPolicy.buildWordMenu(
                    SuggestionRequest.ForWord("Xkopr", true),
                    EngineResult(),
                    flags,
                ).isEmpty(),
            )
        }
    }

    @Test
    fun nonEditableInputTypePlansNothingForWordsAndNextWord() {
        val nullType = EditorFlags.from(0, 0)
        assertFalse(nullType.editable)
        assertFalse(nullType.noSuggestions)
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(TextContext("perrro", "", ""), nullType),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(TextContext("", "son", "recomendaciones"), nullType),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(
                TextContext("", "son", "recomendaciones"),
                EditorFlags(editable = false),
            ),
        )

        val normal = EditorFlags.from(0, 0x00000001)
        assertTrue(normal.editable)
        assertEquals(normal, EditorFlags.fromImeOptions(0))
        assertEquals(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            SuggestionPolicy.plan(TextContext("", "son", "recomendaciones"), normal),
        )
    }
}
