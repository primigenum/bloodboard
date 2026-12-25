package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordSessionTest {

    private fun prefixes(vararg texts: String) =
        texts.map { SuggestExItem(SuggestionKind.PREFIX, it) }

    private fun correction(text: String, score: Long = 0L, auto: Boolean = false) =
        SuggestExItem(SuggestionKind.CORRECTION, text, score, auto)

    private fun split(text: String, score: Long = 0L) =
        SuggestExItem(SuggestionKind.SPLIT, text, score, false)

    private fun typeWord(session: WordSession, word: String) {
        for (c in word) session.appendLetter(c.toString())
    }

    @Test
    fun appendLetterBuildsCompositionAndNewRequestsGetNewTokens() {
        val session = WordSession()
        session.resetField(EditorFlags())
        assertEquals("h", session.appendLetter("h"))
        assertEquals("ho", session.appendLetter("o"))
        assertEquals("hol", session.appendLetter("l"))
        val (token, request) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.ForWord("hol", true), request)
        val chips = session.onResult(token, request, EngineResult(prefixes = prefixes("hola")))
        assertEquals(listOf("hola"), chips.map { it.text })
        // Typing another letter changes the word and asks again under a newer token.
        assertEquals("hola", session.appendLetter("a"))
        val (nextToken, nextRequest) = session.requestFor(TextContext("hola", "", ""))
        assertTrue(nextToken > token)
        assertEquals(SuggestionRequest.ForWord("hola", true), nextRequest)
    }

    @Test
    fun requestPassesPreviousCommittedWordFromContext() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "vion")
        val (_, request) = session.requestFor(TextContext("vion", "", "un"))
        assertEquals(SuggestionRequest.ForWord("vion", true, "un"), request)
    }

    @Test
    fun boundaryAppliesCachedCorrectionAndResetsState() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("perro"),
                corrections = listOf(correction("perro", auto = true)),
            ),
        )
        assertEquals(SuggestionKind.CORRECTION, chips[0].kind)
        assertEquals("perro ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
        // The cache is gone after the boundary.
        assertEquals(" ", session.boundaryCommit(" "))
    }

    @Test
    fun boundaryKeepsWordWhenCorrectionDisabledOrTooShort() {
        val disabled = WordSession()
        disabled.resetField(EditorFlags())
        disabled.autocorrectEnabled = false
        typeWord(disabled, "perrro")
        val (token, request) = disabled.requestFor(TextContext("perrro", "", ""))
        assertFalse((request as SuggestionRequest.ForWord).autocorrect)
        disabled.onResult(token, request, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perrro.", disabled.boundaryCommit("."))

        val short = WordSession()
        short.resetField(EditorFlags())
        typeWord(short, "pe")
        val (token2, request2) = short.requestFor(TextContext("pe", "", ""))
        assertEquals(SuggestionRequest.ForWord("pe", false), request2)
        short.onResult(token2, request2, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("pe ", short.boundaryCommit(" "))
    }

    @Test
    fun autoZeroKeepsWordOnSpaceButShowsCorrectionChip() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "vion")
        val (token, request) = session.requestFor(TextContext("vion", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("avión", score = 950, auto = false))),
        )
        assertEquals(
            listOf(SuggestionChip("avión", SuggestionKind.CORRECTION, 950, false)),
            chips,
        )
        assertEquals("vion ", session.boundaryCommit(" "))
        assertTrue(session.chips.isEmpty())
    }

    @Test
    fun autoOneTopCorrectionAppliesOnSpace() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "cancion")
        val (token, request) = session.requestFor(TextContext("cancion", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("canción", score = 950, auto = true))),
        )
        assertEquals(SuggestionKind.CORRECTION, chips.first().kind)
        assertTrue(chips.first().auto)
        assertEquals("canción ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
    }

    @Test
    fun realVionWireWithPrevContextShowsChipAndAutocorrectsOnSpace() {
        val wire = "C\tavión\t99000004505071\t1\nC\tvino\t99000004199000\t0\n" +
            "C\tvio\t99000000688000\t0\nP\tviento\t500\t0\n"
        val result = WireDecoder.parseSuggestEx(wire.toByteArray(Charsets.UTF_8))
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "vion")
        val (token, request) = session.requestFor(TextContext("vion", "", "un"))
        assertEquals(SuggestionRequest.ForWord("vion", true, "un"), request)
        val chips = session.onResult(token, request, EngineResult(corrections = result))
        assertEquals(
            SuggestionChip("avión", SuggestionKind.CORRECTION, 99000004505071L, true),
            chips.first(),
        )
        assertEquals("avión ", session.boundaryCommit(" "))
        assertEquals("", session.composition)

        // Without prev context the real wire carries auto=0: chip stays, space keeps vion.
        val noContext = WireDecoder.parseSuggestEx(
            "C\tavión\t99000004505071\t0\nC\tvino\t99000004199000\t0\n".toByteArray(Charsets.UTF_8),
        )
        val session2 = WordSession()
        session2.resetField(EditorFlags())
        typeWord(session2, "vion")
        val (token2, request2) = session2.requestFor(TextContext("vion", "", ""))
        assertEquals(SuggestionRequest.ForWord("vion", true, ""), request2)
        val chips2 = session2.onResult(token2, request2, EngineResult(corrections = noContext))
        assertEquals(
            SuggestionChip("avión", SuggestionKind.CORRECTION, 99000004505071L, false),
            chips2.first(),
        )
        assertEquals("vion ", session2.boundaryCommit(" "))
    }

    @Test
    fun onlyTopCorrectionAutoFlagCanApply() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "vion")
        val (token, request) = session.requestFor(TextContext("vion", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                corrections = listOf(
                    correction("avión", auto = false),
                    // A lower correction never carries auto in the wire; even if it did it must not apply.
                    correction("vino", auto = true),
                ),
            ),
        )
        assertEquals("avión", chips.first().text)
        assertFalse(chips.first().auto)
        assertTrue(chips.drop(1).none { it.auto })
        assertEquals("vion ", session.boundaryCommit(" "))
    }

    @Test
    fun splitChipNeverAppliesAutomaticallyOnSpace() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "holamundo")
        val (token, request) = session.requestFor(TextContext("holamundo", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(splits = listOf(split("hola mundo", 500))),
        )
        assertEquals(listOf(SuggestionChip("hola mundo", SuggestionKind.SPLIT, 500, false)), chips)
        assertEquals("holamundo ", session.boundaryCommit(" "))
    }

    @Test
    fun splitChipInsertsWordsWithSingleTrailingSpace() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "holamundo")
        val (token, request) = session.requestFor(TextContext("holamundo", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(splits = listOf(split("hola mundo", 500))),
        )
        assertEquals("hola mundo ", session.applyChip(chips[0]))
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
        // A text already ending with a space does not gain a second one.
        assertEquals(
            "hola mundo ",
            SuggestionPolicy.commitTextForChip(SuggestionChip("hola mundo ", SuggestionKind.SPLIT)),
        )
    }

    @Test
    fun tappingCorrectionChipReplacesWordAndAddsSpace() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "vion")
        val (token, request) = session.requestFor(TextContext("vion", "", "un"))
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("avión", score = 950, auto = true))),
        )
        assertEquals("avión ", session.applyChip(chips[0]))
        assertEquals("", session.composition)
    }

    @Test
    fun validWordWithoutItemsKeepsTextAndHasNoChips() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hola")
        val (token, request) = session.requestFor(TextContext("hola", "", ""))
        val chips = session.onResult(token, request, EngineResult())
        assertTrue(chips.isEmpty())
        assertEquals("hola ", session.boundaryCommit(" "))
    }

    @Test
    fun deletionSuppressesAutocorrectionUntilBoundary() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "perrro")
        assertTrue(session.deleteBackward())
        assertEquals("perrr", session.composition)
        assertTrue(session.autocorrectSuppressed)
        session.appendLetter("o")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", false), request)
        session.onResult(token, request, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perrro ", session.boundaryCommit(" "))
        assertFalse(session.autocorrectSuppressed)

        // After the boundary the next word can be corrected again.
        typeWord(session, "perrro")
        val (t2, r2) = session.requestFor(TextContext("perrro", "", ""))
        assertTrue((r2 as SuggestionRequest.ForWord).autocorrect)
        session.onResult(t2, r2, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perro ", session.boundaryCommit(" "))
    }

    @Test
    fun deletionWithoutCompositionSuppressesUntilTheNextWordStarts() {
        val session = WordSession()
        session.resetField(EditorFlags())
        assertFalse(session.deleteBackward())
        assertTrue(session.autocorrectSuppressed)
        // Starting a new word with an empty composition clears the edit suppression.
        session.appendLetter("h")
        assertFalse(session.autocorrectSuppressed)
        val (_, shortRequest) = session.requestFor(TextContext("h", "", ""))
        assertEquals(SuggestionRequest.ForWord("h", false), shortRequest)
        session.appendLetter("o")
        session.appendLetter("l")
        val (token, request) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.ForWord("hol", true), request)
        session.onResult(token, request, EngineResult(prefixes = prefixes("hola")))
        assertEquals("hol ", session.boundaryCommit(" "))
    }

    @Test
    fun correctionCacheOnlyAppliesToExactWordAndLatestToken() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        // A stale token is ignored and leaves chips untouched.
        val stale = session.onResult(
            token - 1,
            request,
            EngineResult(corrections = listOf(correction("perro", auto = true))),
        )
        assertTrue(stale.isEmpty())
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("perro", auto = true))),
        )
        assertEquals("perro", chips[0].text)
        // A newer request bumps the token; an old response cannot overwrite chips.
        val (token2, request2) = session.requestFor(TextContext("perrro", "", ""))
        val ignored = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("perro", auto = true))),
        )
        assertEquals(listOf("perro"), ignored.map { it.text })
        session.onResult(token2, request2, EngineResult(prefixes = prefixes("perro")))
        assertEquals(listOf("perro"), session.chips.map { it.text })

        // Editing the word clears the cached correction for the old word.
        session.appendLetter("x")
        val (t3, r3) = session.requestFor(TextContext("perrrox", "", ""))
        session.onResult(t3, r3, EngineResult())
        assertEquals("perrrox ", session.boundaryCommit(" "))
    }

    @Test
    fun selectingChipCommitsCandidateWithSpaceAndResetsWord() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hol")
        val (token, request) = session.requestFor(TextContext("hol", "", ""))
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("hola", "holanda")),
        )
        assertEquals("hola ", session.applyChip(chips[0]))
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
        assertFalse(session.autocorrectSuppressed)
    }

    @Test
    fun nextWordPlanUsesCommittedContextAndChips() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "son")
        assertEquals("son ", session.boundaryCommit(" "))
        typeWord(session, "recomendaciones")
        assertEquals("recomendaciones ", session.boundaryCommit(" "))
        val (token, request) = session.requestFor(TextContext("", "son", "recomendaciones"))
        assertEquals(SuggestionRequest.ForNextWord("son", "recomendaciones"), request)
        val chips = session.onResult(token, request, EngineResult(nextWords = listOf("muy", "los", "las")))
        assertEquals(listOf("muy", "los", "las"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.NEXT_WORD })
        assertEquals("muy ", session.applyChip(chips[0]))
    }

    @Test
    fun enterCommitsCompositionAsIsWithoutCorrection() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        session.onResult(token, request, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perrro", session.onEnter())
        assertEquals("", session.composition)
        assertNull(session.onEnter())
    }

    @Test
    fun exactPrefixWordStaysVisibleAndCommitsAsPrefixChip() {
        val short = WordSession()
        short.resetField(EditorFlags())
        typeWord(short, "va")
        val (token, request) = short.requestFor(TextContext("va", "", ""))
        assertEquals(SuggestionRequest.ForWord("va", false), request)
        val chips = short.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("va", "vale", "vas", "van")),
        )
        assertEquals(listOf("va", "vale", "vas"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        assertEquals("va ", short.applyChip(chips[0]))

        val exact = WordSession()
        exact.resetField(EditorFlags())
        typeWord(exact, "van")
        val (token2, request2) = exact.requestFor(TextContext("van", "", ""))
        assertEquals(SuggestionRequest.ForWord("van", true), request2)
        val exactChips = exact.onResult(
            token2,
            request2,
            EngineResult(prefixes = prefixes("van", "vano")),
        )
        assertEquals(listOf("van", "vano"), exactChips.map { it.text })
        assertTrue(exactChips.all { it.kind == SuggestionKind.PREFIX })
        assertEquals("van ", exact.boundaryCommit(" "))
    }

    @Test
    fun resetFieldClearsCompositionChipsAndFlags() {
        val session = WordSession()
        session.resetField(EditorFlags(noSuggestions = true, noPersonalizedLearning = true))
        typeWord(session, "hol")
        session.resetField(EditorFlags())
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
        assertFalse(session.flags.noSuggestions)
        assertFalse(session.flags.noPersonalizedLearning)
        val (_, request) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.ForWord("hol", true), request)
    }

    @Test
    fun cancelPendingDropsChipsAndStaleResults() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hol")
        val (token, request) = session.requestFor(TextContext("hol", "", ""))
        val before = session.currentToken
        assertTrue(session.cancelPending().isEmpty())
        assertTrue(session.currentToken > before)
        val late = session.onResult(token, request, EngineResult(prefixes = prefixes("hola")))
        assertTrue(late.isEmpty())
        assertTrue(session.chips.isEmpty())
    }

    @Test
    fun noSuggestionsSessionNeverPlansPredictions() {
        val session = WordSession()
        session.resetField(EditorFlags(noSuggestions = true))
        typeWord(session, "hol")
        val (_, request) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.None, request)
        val chips = session.onResult(
            session.currentToken,
            request,
            EngineResult(prefixes = prefixes("hola")),
        )
        assertTrue(chips.isEmpty())
        assertEquals("hol ", session.boundaryCommit(" "))
    }

    @Test
    fun prefixCompletionSuppressesCorrectionChipAndBoundaryCommit() {
        val cases = listOf(
            Triple("hol", listOf("hola"), "hoy"),
            Triple("est", listOf("este", "esta", "estas"), "es"),
            Triple("rar", listOf("raras"), "dar"),
        )
        for ((word, completions, wrongCorrection) in cases) {
            val session = WordSession()
            session.resetField(EditorFlags())
            typeWord(session, word)
            val (token, request) = session.requestFor(TextContext(word, "", ""))
            assertEquals(SuggestionRequest.ForWord(word, true), request)
            val chips = session.onResult(
                token,
                request,
                EngineResult(
                    prefixes = prefixes(*completions.toTypedArray()),
                    corrections = listOf(correction(wrongCorrection, auto = true)),
                ),
            )
            assertEquals(completions, chips.map { it.text })
            assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
            assertEquals("$word ", session.boundaryCommit(" "))
            assertEquals("", session.composition)
        }
    }

    @Test
    fun typoWithoutPrefixCompletionStillShowsChipAndCorrectsOnAuto() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("perro"),
                corrections = listOf(correction("perro", auto = true)),
            ),
        )
        assertEquals(SuggestionChip("perro", SuggestionKind.CORRECTION, 0, true), chips.first())
        assertEquals("perro ", session.boundaryCommit(" "))
    }

    @Test
    fun completionCorrectionForTranscripcioneAppliesOnBoundary() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "transcripcione")
        val (token, request) = session.requestFor(TextContext("transcripcione", "", ""))
        assertEquals(SuggestionRequest.ForWord("transcripcione", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("transcripciones"),
                corrections = listOf(correction("transcripciones", auto = true)),
            ),
        )
        assertEquals(
            listOf(SuggestionChip("transcripciones", SuggestionKind.CORRECTION, 0, true)),
            chips,
        )
        assertEquals("transcripciones ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
    }

    @Test
    fun salgKeepsUpToTwoPrefixesAfterCorrectionForThreeChipsTotal() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "salg")
        val (token, request) = session.requestFor(TextContext("salg", "", ""))
        assertEquals(SuggestionRequest.ForWord("salg", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("salgo", "salga", "salgas", "salgan"),
                corrections = listOf(correction("salgo", auto = true)),
            ),
        )
        assertEquals(SuggestionChip("salgo", SuggestionKind.CORRECTION, 0, true), chips.first())
        assertEquals(listOf("salga", "salgas"), chips.drop(1).map { it.text })
        assertTrue(chips.drop(1).all { it.kind == SuggestionKind.PREFIX })
        assertEquals("salgo ", session.boundaryCommit(" "))
    }

    @Test
    fun resetCompositionClearsWordStateAndKeepsSettings() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = false
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", false), request)
        session.onResult(token, request, EngineResult(prefixes = prefixes("perro")))
        assertEquals(listOf("perro"), session.chips.map { it.text })
        val oldToken = session.currentToken

        session.resetComposition()
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
        assertEquals(SuggestionRequest.None, session.currentRequest)
        assertTrue(session.currentToken > oldToken)
        assertFalse(session.autocorrectSuppressed)
        assertTrue(session.flags.noPersonalizedLearning)
        assertFalse(session.autocorrectEnabled)
        assertTrue(session.suggestionsEnabled)
        // A late result from the previous word is ignored after the reset.
        assertTrue(
            session.onResult(token, request, EngineResult(prefixes = prefixes("perro"))).isEmpty(),
        )
    }

    @Test
    fun compositionSyncMatchesEqualSuffixAndResetsOnMovedCursorOrSelection() {
        assertFalse(CompositionSync.shouldReset("", false, "hol"))
        assertFalse(CompositionSync.shouldReset("hol", false, "hol"))
        assertFalse(CompositionSync.shouldResetOnSelection("hol", 3, 3, "hol"))

        assertTrue(CompositionSync.shouldReset("hol", false, "hola"))
        assertTrue(CompositionSync.shouldReset("hol", false, "ho"))
        assertTrue(CompositionSync.shouldReset("hol", false, null))
        assertTrue(CompositionSync.shouldResetOnSelection("hol", 1, 1, "ho"))
        assertTrue(CompositionSync.shouldResetOnSelection("hol", 0, 3, "hol"))
        assertTrue(CompositionSync.shouldResetOnSelection("hol", 4, 4, "otro"))
        assertTrue(CompositionSync.shouldReset("hol", true, "hol"))

        // Own composition callbacks keep the cursor at the end of the host composing region.
        assertFalse(CompositionSync.shouldResetOnSelection("hola", 4, 4, "hola", 0, 4))
        // Tapping an identical earlier word matches the suffix but leaves the cursor outside
        // the old composing region, so the stale composition must be dropped.
        assertTrue(CompositionSync.shouldResetOnSelection("hola", 9, 9, "hola", 0, 4))
        assertTrue(CompositionSync.shouldResetOnSelection("hola", 2, 2, "ho", 0, 4))
        assertTrue(CompositionSync.shouldResetOnSelection("hola", 3, 3, "hol", 0, 4))
        assertFalse(CompositionSync.shouldResetOnSelection("hola", 4, 4, "hola", -1, -1))
        assertFalse(CompositionSync.shouldResetOnSelection("hola", 4, 4, "hola"))
    }
}
