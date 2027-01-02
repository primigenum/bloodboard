package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertEquals(listOf("hola", "hol"), chips.map { it.text })
        assertEquals(SuggestionKind.ADD_WORD, chips.last().kind)
        // Typing another letter changes the word and asks again under a newer token.
        assertEquals("hola", session.appendLetter("a"))
        val (nextToken, nextRequest) = session.requestFor(TextContext("hola", "", ""))
        assertTrue(nextToken > token)
        assertEquals(SuggestionRequest.ForWord("hola", true), nextRequest)
    }

    @Test
    fun requestForReusesAnAlreadyPlannedRequestWithoutReplanning() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hol")
        val planned = SuggestionRequest.ForWord("hol", true, "previo", "")
        val (token, request) = session.requestFor(planned)
        assertEquals(planned, request)
        assertEquals(planned, session.currentRequest)
        assertEquals(token, session.currentToken)
        assertEquals(emptyList<SuggestionChip>(), session.chips)
        val (nextToken, nextRequest) = session.requestFor(planned)
        assertTrue(nextToken > token)
        assertEquals(planned, nextRequest)
    }

    @Test
    fun prefixEligibilityFollowsCompositionState() {
        val result = EngineResult(
            known = true,
            prefixes = prefixes("holas", "hola", "cosas"),
        )
        // Empty composition (request over a committed word): only strict extensions stay.
        val committed = WordSession()
        committed.resetField(EditorFlags())
        val committedChips = committed.onResult(
            committed.currentToken,
            SuggestionRequest.ForWord("hola", true),
            result,
        )
        assertEquals(listOf("holas"), committedChips.map { it.text })

        // Active composition: the exact echo is dropped, other prefix predictions stay.
        val composing = WordSession()
        composing.resetField(EditorFlags())
        typeWord(composing, "hola")
        val (token, request) = composing.requestFor(TextContext("hola", "", ""))
        val chips = composing.onResult(token, request, result)
        assertEquals(listOf("holas", "cosas"), chips.map { it.text })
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
    fun requestForKeepsPrev1AndPrev2WhenCompositionReplacesCurrentWord() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "t")
        val context = TextContextParser.parse("hola que ")
        assertEquals("", context.currentWord)
        assertEquals("que", context.lastWord)
        assertEquals("hola", context.prevWord)
        val (_, request) = session.requestFor(context)
        assertEquals(SuggestionRequest.ForWord("t", false, "que", "hola"), request)
    }

    @Test
    fun contextualChainFromHolaChipQueToTalChip() {
        // Next-word chips after committing "hola " use the engine's next_words wire shape.
        val nextSession = WordSession()
        nextSession.resetField(EditorFlags())
        val nextContext = TextContextParser.parse("hola ")
        val (nextToken, nextRequest) = nextSession.requestFor(nextContext)
        assertEquals(SuggestionRequest.ForNextWord("", "hola"), nextRequest)
        val nextChips = nextSession.onResult(
            nextToken,
            nextRequest,
            EngineResult(
                nextWords = WireDecoder.parseNextWords("qué\nque\ncómo\n".toByteArray(Charsets.UTF_8)),
            ),
        )
        assertEquals("qué", nextChips.first().text)
        assertEquals(SuggestionKind.NEXT_WORD, nextChips.first().kind)
        assertEquals("qué ", nextSession.applyChip(nextChips[0]))

        // After "hola qué " typing "t" sends prev1="qué" and prev2="hola" to the engine.
        val wordSession = WordSession()
        wordSession.resetField(EditorFlags())
        typeWord(wordSession, "t")
        val context = TextContextParser.parse("hola qué t")
        assertEquals("t", context.currentWord)
        assertEquals("qué", context.lastWord)
        assertEquals("hola", context.prevWord)
        val (token, request) = wordSession.requestFor(context)
        assertEquals(SuggestionRequest.ForWord("t", false, "qué", "hola"), request)
        val wire = "P\ttal\t90000000000000\t0\nP\ttú\t100\t0\n".toByteArray(Charsets.UTF_8)
        val chips = wordSession.onResult(
            token,
            request,
            EngineResult(prefixes = WireDecoder.parseSuggestEx(wire)),
        )
        assertEquals("tal", chips.first().text)
        assertEquals(SuggestionKind.PREFIX, chips.first().kind)
        assertEquals("tal ", wordSession.applyChip(chips[0]))
    }

    @Test
    fun uppercaseQInContextShowsQueChips() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "Q")
        val context = TextContextParser.parse("hola qué Q")
        assertEquals("Q", context.currentWord)
        val (token, request) = session.requestFor(context)
        assertEquals(SuggestionRequest.ForWord("Q", false, "qué", "hola"), request)
        val wire = "P\tQUÉ\t90000000000000\t0\nP\tQUE\t89999999999999\t0\nP\tQUIEN\t100\t0\n"
            .toByteArray(Charsets.UTF_8)
        val chips = session.onResult(
            token,
            request,
            EngineResult(prefixes = WireDecoder.parseSuggestEx(wire)),
        )
        // QUIEN scores 100 against a 9e13 top, far below the 10% floor of its kind.
        assertEquals(listOf("QUÉ", "QUE"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
    }

    @Test
    fun cachedAutocorrectionIsBoundToItsContext() {
        val stable = WordSession()
        stable.resetField(EditorFlags())
        stable.autocorrectEnabled = true
        typeWord(stable, "cancion")
        val (token, request) = stable.requestFor(TextContext("cancion", "hola", "que"))
        assertEquals(SuggestionRequest.ForWord("cancion", true, "que", "hola"), request)
        stable.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("canción", score = 950, auto = true))),
        )
        // Re-requesting the same context keeps the cached correction for the boundary.
        val (_, repeated) = stable.requestFor(TextContext("cancion", "hola", "que"))
        assertEquals(SuggestionRequest.ForWord("cancion", true, "que", "hola"), repeated)
        assertEquals("canción ", stable.boundaryCommit(" "))

        // A change in prev1 or prev2 drops the cached correction before any new result arrives.
        for (changed in listOf(
            TextContext("cancion", "otra", "que"),
            TextContext("cancion", "hola", "de"),
        )) {
            val session = WordSession()
            session.resetField(EditorFlags())
            session.autocorrectEnabled = true
            typeWord(session, "cancion")
            val (firstToken, firstRequest) = session.requestFor(TextContext("cancion", "hola", "que"))
            session.onResult(
                firstToken,
                firstRequest,
                EngineResult(corrections = listOf(correction("canción", score = 950, auto = true))),
            )
            val (_, changedRequest) = session.requestFor(changed)
            assertEquals(
                SuggestionRequest.ForWord("cancion", true, changed.lastWord, changed.prevWord),
                changedRequest,
            )
            assertEquals("cancion ", session.boundaryCommit(" "))
        }
    }

    @Test
    fun correctionsRequestedFromTwoScalarsWhileAutocorrectKeepsFour() {
        val one = WordSession()
        one.resetField(EditorFlags())
        typeWord(one, "s")
        val (_, oneRequest) = one.requestFor(TextContext("s", "", ""))
        assertEquals(SuggestionRequest.ForWord("s", false), oneRequest)

        for (word in listOf("so", "sol", "sola")) {
            val session = WordSession()
            session.resetField(EditorFlags())
            typeWord(session, word)
            val (_, request) = session.requestFor(TextContext(word, "", ""))
            assertEquals(SuggestionRequest.ForWord(word, true), request)
        }
    }

    @Test
    fun requestForClearsVisibleChipsAndStaleTokenCannotRestoreThem() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hol")
        val (token1, request1) = session.requestFor(TextContext("hol", "", ""))
        session.onResult(token1, request1, EngineResult(prefixes = prefixes("hola")))
        assertEquals(listOf("hola", "hol"), session.chips.map { it.text })

        val (token2, request2) = session.requestFor(TextContext("hol", "", ""))
        assertTrue(token2 > token1)
        assertTrue(session.chips.isEmpty())

        // A late callback from the old token returns the current (empty) chips, never old ones.
        val stale = session.onResult(token1, request1, EngineResult(prefixes = prefixes("viejo")))
        assertTrue(session.chips.isEmpty())
        assertTrue(stale.none { it.text == "viejo" })

        val fresh = session.onResult(token2, request2, EngineResult(prefixes = prefixes("nuevo")))
        assertEquals(listOf("nuevo", "hol"), fresh.map { it.text })
        assertEquals(listOf("nuevo", "hol"), session.chips.map { it.text })

        // An even older result after the new chips arrive keeps the new chips intact.
        val late = session.onResult(token1, request1, EngineResult(prefixes = prefixes("viejo")))
        assertEquals(listOf("nuevo", "hol"), late.map { it.text })
        assertEquals(listOf("nuevo", "hol"), session.chips.map { it.text })
    }

    @Test
    fun duplicateRequestKeepsChipsWhileNewRequestClearsThem() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hol")
        val context = TextContext("hol", "", "")
        val (token, request) = session.requestFor(context)
        session.onResult(token, request, EngineResult(prefixes = prefixes("hola")))
        assertEquals(listOf("hola", "hol"), session.chips.map { it.text })

        // The service skips a duplicate before requestFor, so visible chips stay put.
        assertTrue(
            RequestDeduper.isDuplicate(
                request,
                session.currentRequest,
                context,
                context,
                sameEngine = true,
            ),
        )
        assertEquals(listOf("hola", "hol"), session.chips.map { it.text })

        // A non-duplicate request enters requestFor and clears the previous chips.
        session.appendLetter("a")
        val nextContext = TextContext("hola", "", "")
        assertFalse(
            RequestDeduper.isDuplicate(
                SuggestionRequest.ForWord("hola", true),
                session.currentRequest,
                nextContext,
                context,
                sameEngine = true,
            ),
        )
        val (_, next) = session.requestFor(nextContext)
        assertEquals(SuggestionRequest.ForWord("hola", true), next)
        assertTrue(session.chips.isEmpty())
    }

    @Test
    fun boundaryAppliesCachedCorrectionAndResetsState() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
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
        assertTrue((request as SuggestionRequest.ForWord).wantCorrections)
        disabled.onResult(token, request, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perrro.", disabled.boundaryCommit("."))

        val short = WordSession()
        short.resetField(EditorFlags())
        typeWord(short, "pe")
        val (token2, request2) = short.requestFor(TextContext("pe", "", ""))
        // Two-scalar words request corrections, but autocorrection still needs four scalars.
        assertEquals(SuggestionRequest.ForWord("pe", true), request2)
        short.onResult(token2, request2, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("pe ", short.boundaryCommit(" "))
    }

    @Test
    fun shortAutoCorrectionNeverAppliesOnBoundaryEvenWithAutoTrue() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
        typeWord(session, "qe")
        val (token, request) = session.requestFor(TextContext("qe", "Hola", "que"))
        assertEquals(SuggestionRequest.ForWord("qe", true, "que", "Hola"), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("que", auto = true))),
        )
        assertEquals(
            listOf(
                SuggestionChip("que", SuggestionKind.CORRECTION, 0, true),
                SuggestionChip("qe", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertFalse(SuggestionPolicy.shouldApplyCorrection("qe", "que", true, true, false, EditorFlags()))
        assertEquals("qe ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
    }

    @Test
    fun autoZeroKeepsWordOnSpaceButShowsCorrectionChip() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = true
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
        session.autocorrectEnabled = true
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
        session.autocorrectEnabled = true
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
        session2.autocorrectEnabled = true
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
        session.autocorrectEnabled = true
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
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = true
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
        val chips = session.onResult(token, request, EngineResult(known = true))
        assertTrue(chips.isEmpty())
        assertEquals("hola ", session.boundaryCommit(" "))
    }

    @Test
    fun deletionSuppressesAutocorrectionUntilBoundary() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = true
        typeWord(session, "perrro")
        assertTrue(session.deleteBackward())
        assertEquals("perrr", session.composition)
        assertTrue(session.autocorrectSuppressed)
        session.appendLetter("o")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("perro", auto = true))),
        )
        assertEquals(listOf("perro"), chips.map { it.text })
        assertEquals("perrro ", session.boundaryCommit(" "))
        assertFalse(session.autocorrectSuppressed)

        // After the boundary the next word can be corrected again.
        typeWord(session, "perrro")
        val (t2, r2) = session.requestFor(TextContext("perrro", "", ""))
        assertTrue((r2 as SuggestionRequest.ForWord).wantCorrections)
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
        // A newer request bumps the token and clears the old chips immediately; an old
        // response cannot expose stale candidates or overwrite the new ones.
        val (token2, request2) = session.requestFor(TextContext("perrro", "", ""))
        assertTrue(session.chips.isEmpty())
        val ignored = session.onResult(
            token,
            request,
            EngineResult(corrections = listOf(correction("perro", auto = true))),
        )
        assertTrue(ignored.isEmpty())
        assertTrue(session.chips.isEmpty())
        session.onResult(token2, request2, EngineResult(prefixes = prefixes("perro")))
        assertEquals(listOf("perro", "perrro"), session.chips.map { it.text })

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
        val chips = session.onResult(
            token,
            request,
            EngineResult(nextWords = listOf(NextWord("muy"), NextWord("los"), NextWord("las"))),
        )
        assertEquals(listOf("muy", "los", "las"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.NEXT_WORD })
        assertEquals("muy ", session.applyChip(chips[0]))
    }

    @Test
    fun nextWordChipsCarryEngineOrigin() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "hola")
        assertEquals("hola ", session.boundaryCommit(" "))
        val (token, request) = session.requestFor(TextContext("", "", "hola"))
        assertEquals(SuggestionRequest.ForNextWord("", "hola"), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                nextWords = WireDecoder.parseNextWords(
                    "muy\tu\nlos\tl\nlas\tp\nmuchas\ts\nsolo\n".toByteArray(Charsets.UTF_8),
                ),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("muy", SuggestionKind.NEXT_WORD, origin = ChipOrigin.USER),
                SuggestionChip("los", SuggestionKind.NEXT_WORD, origin = ChipOrigin.LEARNED),
                SuggestionChip("las", SuggestionKind.NEXT_WORD, origin = ChipOrigin.PACK),
            ),
            chips,
        )
        assertEquals("muy ", session.applyChip(chips[0]))
    }

    @Test
    fun enterCommitsCompositionAsIsWithoutCorrection() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        session.onResult(token, request, EngineResult(corrections = listOf(correction("perro", auto = true))))
        assertEquals("perrro", session.onEnter())
        assertEquals("", session.composition)
        assertNull(session.onEnter())
    }

    @Test
    fun exactWordPrefixIsDroppedAndLongerCompletionCommitsAsPrefixChip() {
        val short = WordSession()
        short.resetField(EditorFlags())
        typeWord(short, "va")
        val (token, request) = short.requestFor(TextContext("va", "", ""))
        // Short words request corrections; without C/S the result stays prefix-only.
        assertEquals(SuggestionRequest.ForWord("va", true), request)
        val chips = short.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("va", "vale", "vas", "van"), known = true),
        )
        assertEquals(listOf("vale", "vas", "van"), chips.map { it.text })
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        assertEquals("vale ", short.applyChip(chips[0]))

        val exact = WordSession()
        exact.resetField(EditorFlags())
        typeWord(exact, "van")
        val (token2, request2) = exact.requestFor(TextContext("van", "", ""))
        assertEquals(SuggestionRequest.ForWord("van", true), request2)
        val exactChips = exact.onResult(
            token2,
            request2,
            EngineResult(prefixes = prefixes("van", "vano"), known = true),
        )
        assertEquals(listOf("vano"), exactChips.map { it.text })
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
            Triple("hola", listOf("holas", "holanda"), "hoy"),
            Triple("esta", listOf("estas", "estaba", "estación"), "es"),
            Triple("rara", listOf("raras"), "dar"),
        )
        for ((word, completions, wrongCorrection) in cases) {
            val session = WordSession()
            session.resetField(EditorFlags())
            session.autocorrectEnabled = true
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
            val expected = completions.map { SuggestionChip(it, SuggestionKind.PREFIX) } +
                if (completions.size < SuggestionPolicy.MAX_SUGGESTIONS) {
                    listOf(SuggestionChip(word, SuggestionKind.ADD_WORD))
                } else {
                    emptyList()
                }
            assertEquals(expected, chips)
            assertEquals("$word ", session.boundaryCommit(" "))
            assertEquals("", session.composition)
        }
    }

    @Test
    fun completionCorrectionForTranscripcioneAppliesOnBoundary() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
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
            listOf(
                SuggestionChip("transcripciones", SuggestionKind.CORRECTION, 0, true),
                SuggestionChip("transcripcione", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertEquals("transcripciones ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
    }

    @Test
    fun salgPrefixCompletionsShadowPureExtensionCorrection() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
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
        // "salgo" is a pure extension of "salg" shadowed by longer completions: it yields
        // to the prefix chips and never autocorrects the boundary.
        assertEquals(
            listOf(
                SuggestionChip("salgo", SuggestionKind.PREFIX),
                SuggestionChip("salga", SuggestionKind.PREFIX),
                SuggestionChip("salgas", SuggestionKind.PREFIX),
            ),
            chips,
        )
        assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        assertEquals("salg ", session.boundaryCommit(" "))
    }

    @Test
    fun pureExtensionCorrectionsYieldToLongerCompletionsInChipsMenuAndBoundary() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
        val word = "flurbado"
        assertEquals(8, word.length)
        typeWord(session, word)
        val (token, request) = session.requestFor(TextContext(word, "", ""))
        assertEquals(SuggestionRequest.ForWord(word, true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("flurbadora", "flurbadores"),
                corrections = listOf(
                    correction("flurbados", score = 90, auto = true),
                    correction("flurbador", score = 80, auto = true),
                ),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("flurbadora", SuggestionKind.PREFIX),
                SuggestionChip("flurbadores", SuggestionKind.PREFIX),
                SuggestionChip(word, SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        val state = session.unknownWord
        assertNotNull(state)
        assertEquals(word, state!!.word)
        assertTrue(state.menu.none { it.kind == WordMenuItemKind.CORRECTION })
        assertEquals(
            listOf("flurbadora", "flurbadores"),
            state.menu.filter { it.kind == WordMenuItemKind.PREFIX }.map { it.text },
        )
        assertEquals("$word ", session.boundaryCommit(" "))
        assertEquals("", session.composition)
    }

    @Test
    fun internalEditCorrectionStillAppliesWithLongerUnrelatedPrefixes() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.autocorrectEnabled = true
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
        val chips = session.onResult(
            token,
            request,
            EngineResult(
                prefixes = prefixes("perro", "perros", "perrona"),
                corrections = listOf(correction("perro", score = 90, auto = true)),
            ),
        )
        assertEquals(SuggestionChip("perro", SuggestionKind.CORRECTION, 90, true), chips.first())
        assertEquals("perro ", session.boundaryCommit(" "))
    }

    @Test
    fun resetCompositionClearsWordStateAndKeepsSettings() {
        val session = WordSession()
        session.resetField(EditorFlags(noPersonalizedLearning = true))
        session.autocorrectEnabled = false
        typeWord(session, "perrro")
        val (token, request) = session.requestFor(TextContext("perrro", "", ""))
        assertEquals(SuggestionRequest.ForWord("perrro", true), request)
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

    @Test
    fun sessionGatingControlsAddWordChip() {
        fun chipsFor(flags: EditorFlags, suggestions: Boolean = true): List<SuggestionChip> {
            val session = WordSession()
            session.resetField(flags)
            session.suggestionsEnabled = suggestions
            typeWord(session, "Xkopr")
            val (token, request) = session.requestFor(TextContext("Xkopr", "", ""))
            return session.onResult(token, request, EngineResult())
        }
        assertEquals(
            listOf(SuggestionChip("Xkopr", SuggestionKind.ADD_WORD)),
            chipsFor(EditorFlags()),
        )
        assertTrue(chipsFor(EditorFlags(noPersonalizedLearning = true)).isEmpty())
        assertTrue(chipsFor(EditorFlags(noSuggestions = true)).isEmpty())
        assertTrue(chipsFor(EditorFlags(), suggestions = false).isEmpty())
    }

    @Test
    fun sessionHidesAddWordWhenEngineOrPackUnavailable() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "Xkopr")
        val (token, request) = session.requestFor(TextContext("Xkopr", "", ""))
        assertTrue(session.onResult(token, request, EngineResult(), allowAddWord = false).isEmpty())
        assertTrue(session.chips.isEmpty())
        val engineChips = session.onResult(
            token,
            request,
            EngineResult(prefixes = prefixes("Xkoprx")),
            allowAddWord = false,
        )
        assertEquals(listOf(SuggestionChip("Xkoprx", SuggestionKind.PREFIX)), engineChips)
        assertEquals(engineChips, session.chips)
    }

    @Test
    fun readoptBuildsFullWordPlusLetterAndClearsEditSuppression() {
        val session = WordSession()
        session.resetField(EditorFlags())
        session.deleteBackward()
        assertTrue(session.autocorrectSuppressed)
        assertEquals("debera", session.readopt("deber", "a"))
        assertEquals("debera", session.composition)
        assertFalse(session.autocorrectSuppressed)
        val (_, request) = session.requestFor(TextContext("debera", "", ""))
        assertEquals(SuggestionRequest.ForWord("debera", true), request)
    }

    private fun markedSession(word: String = "Xkopr"): WordSession {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, word)
        val (token, request) = session.requestFor(TextContext(word, "", ""))
        session.onResult(token, request, EngineResult())
        assertNotNull(session.unknownWord)
        return session
    }

    @Test
    fun unknownWordMarkedWithCompleteMenuAndAddRowEvenWithThreeChips() {
        val session = WordSession()
        session.resetField(EditorFlags())
        typeWord(session, "Xkopr")
        val (token, request) = session.requestFor(TextContext("Xkopr", "", ""))
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), request)
        val result = EngineResult(
            corrections = listOf(
                correction("co1", 50),
                correction("co2", 40),
                correction("co3", 30),
                correction("co4", 20),
            ),
            splits = listOf(split("xo pr", 10)),
            prefixes = prefixes("pre1", "pre2"),
        )
        val chips = session.onResult(token, request, result)
        assertEquals(3, chips.size)
        assertTrue(chips.none { it.kind == SuggestionKind.ADD_WORD })
        assertEquals(
            listOf("co1", "co2", "xo pr"),
            chips.map { it.text },
        )
        val state = session.unknownWord
        assertNotNull(state)
        assertEquals("Xkopr", state!!.word)
        val candidates = state.menu.filter {
            it.kind != WordMenuItemKind.ADD_WORD && it.kind != WordMenuItemKind.DISMISS
        }
        assertEquals(
            listOf("co1", "co2", "co3", "co4", "xo pr", "pre1", "pre2"),
            candidates.map { it.text },
        )
        assertEquals(
            listOf(
                WordMenuItemKind.CORRECTION,
                WordMenuItemKind.CORRECTION,
                WordMenuItemKind.CORRECTION,
                WordMenuItemKind.CORRECTION,
                WordMenuItemKind.SPLIT,
                WordMenuItemKind.PREFIX,
                WordMenuItemKind.PREFIX,
            ),
            candidates.map { it.kind },
        )
        assertEquals(candidates.map { it.text }.distinct(), candidates.map { it.text })
        val add = state.menu.single { it.kind == WordMenuItemKind.ADD_WORD }
        assertEquals("Xkopr", add.text)
        assertEquals("A\u00f1adir \u00abXkopr\u00bb al diccionario", add.label)
        val dismiss = state.menu.last()
        assertEquals(WordMenuItemKind.DISMISS, dismiss.kind)
        assertEquals("Desistir", dismiss.label)
        assertEquals(WordMenuItemKind.ADD_WORD, state.menu.first().kind)
    }

    @Test
    fun unknownWordNotMarkedForKnownIncompleteNextWordNoneOneScalarInvalidOrMismatch() {
        fun assertNoMark(result: EngineResult, word: String = "Xkopr") {
            val session = WordSession()
            session.resetField(EditorFlags())
            typeWord(session, word)
            val (token, request) = session.requestFor(TextContext(word, "", ""))
            session.onResult(token, request, result)
            assertNull(session.unknownWord)
        }
        assertNoMark(EngineResult(known = true))
        assertNoMark(EngineResult(complete = false, known = false))
        assertNoMark(EngineResult(complete = false, known = true))
        assertNoMark(EngineResult(), word = "x")
        assertNoMark(EngineResult(), word = "xo pr")

        val next = WordSession()
        next.resetField(EditorFlags())
        val (nextToken, nextRequest) = next.requestFor(TextContext("", "", "hola"))
        assertEquals(SuggestionRequest.ForNextWord("", "hola"), nextRequest)
        next.onResult(nextToken, nextRequest, EngineResult(nextWords = listOf(NextWord("muy"))))
        assertNull(next.unknownWord)

        val none = WordSession()
        none.resetField(EditorFlags())
        val (noneToken, noneRequest) = none.requestFor(TextContext("", "", ""))
        assertEquals(SuggestionRequest.None, noneRequest)
        none.onResult(noneToken, noneRequest, EngineResult())
        assertNull(none.unknownWord)

        // Request word differs from the current composition: never marks.
        val mismatch = WordSession()
        mismatch.resetField(EditorFlags())
        typeWord(mismatch, "hol")
        val (token, request) = mismatch.requestFor(TextContext("hol", "", ""))
        mismatch.appendLetter("a")
        assertEquals("hola", mismatch.composition)
        mismatch.onResult(token, request, EngineResult())
        assertNull(mismatch.unknownWord)
    }

    @Test
    fun unknownWordClearedOnEveryWordSessionTransitionExceptContinuation() {
        fun assertCleared(action: (WordSession) -> Unit) {
            val session = markedSession()
            action(session)
            assertNull(session.unknownWord)
        }
        // Continuing the marked word keeps the mark while the next result is in flight.
        run {
            val session = markedSession()
            assertEquals("Xkoprx", session.appendLetter("x"))
            assertEquals("Xkopr", session.unknownWord?.word)
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            assertEquals(SuggestionRequest.ForWord("Xkoprx", true), request)
            assertEquals("Xkopr", session.unknownWord?.word)
            assertTrue(session.chips.isEmpty())
            session.onResult(token, request, EngineResult(known = true, complete = true))
            assertNull(session.unknownWord)
        }
        run {
            val session = markedSession()
            // readopt appends prefix+letter, which still starts with the marked word.
            assertEquals("XkoprXkoprx", session.readopt("Xkopr", "x"))
            assertEquals("Xkopr", session.unknownWord?.word)
        }
        run {
            val fresh = WordSession()
            fresh.resetField(EditorFlags())
            val menu = listOf(WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90))
            fresh.setConfirmedUnknownWord("Xkopr", menu)
            assertEquals("Xkoprx", fresh.readopt("Xkopr", "x"))
            assertEquals("Xkopr", fresh.unknownWord?.word)
        }
        run {
            val fresh = WordSession()
            fresh.resetField(EditorFlags())
            val menu = listOf(WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90))
            fresh.setConfirmedUnknownWord("Xkopr", menu)
            assertEquals("Otrax", fresh.readopt("Otra", "x"))
            assertNull(fresh.unknownWord)
        }
        assertCleared { it.deleteBackward() }
        assertCleared { it.adoptComposition("Xkop") }
        assertCleared { it.requestFor(SuggestionRequest.ForWord("otra", true)) }
        assertCleared { it.requestFor(SuggestionRequest.ForNextWord("", "Xkopr")) }
        assertCleared { it.requestFor(SuggestionRequest.None) }
        assertCleared { it.cancelPending() }
        assertCleared { it.discardSuggestions() }
        assertCleared { it.clearChips() }
        assertCleared { it.resetComposition() }
        assertCleared { it.resetField(EditorFlags()) }
        assertCleared { it.boundaryCommit(" ") }
        assertCleared { it.applyChip(SuggestionChip("Xkoprx", SuggestionKind.PREFIX)) }
        assertCleared { it.onEnter() }
        assertCleared { it.suggestionsEnabled = false }
        assertCleared { it.clearUnknownWord() }
    }

    @Test
    fun unknownWordContinuationKeepsMarkUntilNextResult() {
        // A known next result clears the carried mark.
        run {
            val session = markedSession()
            session.appendLetter("x")
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            assertEquals("Xkopr", session.unknownWord?.word)
            assertTrue(session.chips.isEmpty())
            assertEquals(token, session.currentToken)
            session.onResult(token, request, EngineResult(known = true, complete = true))
            assertNull(session.unknownWord)
        }

        // An unknown next result replaces the mark with the longer word.
        run {
            val session = markedSession()
            session.appendLetter("x")
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            val chips = session.onResult(
                token,
                request,
                EngineResult(corrections = listOf(correction("cor1", 90))),
            )
            assertEquals("Xkoprx", session.unknownWord?.word)
            assertEquals(
                "cor1",
                session.unknownWord!!.menu.first { it.kind == WordMenuItemKind.CORRECTION }.text,
            )
            assertTrue(chips.any { it.kind == SuggestionKind.ADD_WORD })
        }

        // Incomplete/error and empty-menu results clear the carried mark.
        run {
            val session = markedSession()
            session.appendLetter("x")
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            session.onResult(token, request, EngineResult(known = false, complete = false))
            assertNull(session.unknownWord)
        }
        run {
            val session = markedSession()
            session.appendLetter("x")
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            session.onResult(token, request, EngineResult(known = true), allowAddWord = false)
            assertNull(session.unknownWord)
        }

        // A stale result for the previous word never overwrites or drops the carried mark.
        run {
            val session = markedSession()
            val (oldToken, oldRequest) = session.requestFor(TextContext("Xkopr", "", ""))
            val (priorToken, priorRequest) = session.requestFor(TextContext("Xkopr", "", ""))
            session.appendLetter("x")
            val (token, request) = session.requestFor(TextContext("Xkoprx", "", ""))
            assertEquals("Xkopr", session.unknownWord?.word)
            session.onResult(oldToken, oldRequest, EngineResult(known = true))
            assertEquals("Xkopr", session.unknownWord?.word)
            session.onResult(priorToken, priorRequest, EngineResult(known = true))
            assertEquals("Xkopr", session.unknownWord?.word)
            session.onResult(token, request, EngineResult(known = true))
            assertNull(session.unknownWord)
        }
    }

    @Test
    fun onResultNeverMarksWithSuggestionsOffStaleTokenAndKeepsCurrentStateOnStale() {
        // Suggestions disabled before the result arrives: no mark.
        val off = WordSession()
        off.resetField(EditorFlags())
        typeWord(off, "Xkopr")
        val (offToken, offRequest) = off.requestFor(TextContext("Xkopr", "", ""))
        off.suggestionsEnabled = false
        off.onResult(offToken, offRequest, EngineResult())
        assertNull(off.unknownWord)

        // Suggestions disabled before requesting: None request, no mark even for a ForWord payload.
        val disabled = WordSession()
        disabled.resetField(EditorFlags())
        typeWord(disabled, "Xkopr")
        disabled.suggestionsEnabled = false
        val (disabledToken, disabledRequest) = disabled.requestFor(TextContext("Xkopr", "", ""))
        assertEquals(SuggestionRequest.None, disabledRequest)
        disabled.onResult(
            disabledToken,
            SuggestionRequest.ForWord("Xkopr", true),
            EngineResult(),
        )
        assertNull(disabled.unknownWord)

        // A stale token cannot create a mark with old data.
        val stale = WordSession()
        stale.resetField(EditorFlags())
        typeWord(stale, "Xkopr")
        val (oldToken, oldRequest) = stale.requestFor(TextContext("Xkopr", "", ""))
        val (newToken, newRequest) = stale.requestFor(TextContext("Xkopr", "", ""))
        stale.onResult(oldToken, oldRequest, EngineResult())
        assertNull(stale.unknownWord)

        // A stale token cannot overwrite the current mark either.
        stale.onResult(
            newToken,
            newRequest,
            EngineResult(corrections = listOf(correction("actual"))),
        )
        val marked = stale.unknownWord
        assertNotNull(marked)
        stale.onResult(
            oldToken,
            oldRequest,
            EngineResult(corrections = listOf(correction("viejo"))),
        )
        assertEquals(marked, stale.unknownWord)
        assertTrue(stale.unknownWord!!.menu.none { it.text == "viejo" })
    }

    @Test
    fun adoptCompositionReplacesWordDropsMenuAndSuppressesAutocorrect() {
        val session = markedSession()
        assertNotNull(session.unknownWord)
        assertTrue(session.chips.any { it.kind == SuggestionKind.ADD_WORD })
        val tokenBefore = session.currentToken
        session.adoptComposition("Xkop")
        assertEquals("Xkop", session.composition)
        assertTrue(session.autocorrectSuppressed)
        assertNull(session.unknownWord)
        assertTrue(session.chips.isEmpty())
        assertEquals(SuggestionRequest.None, session.currentRequest)
        assertTrue(session.currentToken > tokenBefore)
        val (token, request) = session.requestFor(TextContext("Xkop", "", ""))
        assertEquals(SuggestionRequest.ForWord("Xkop", true), request)
        session.onResult(token, request, EngineResult(corrections = listOf(correction("Xko"))))
        assertEquals("Xkop", session.unknownWord?.word)
        session.adoptComposition("hola", suppressAutocorrect = false)
        assertEquals("hola", session.composition)
        assertFalse(session.autocorrectSuppressed)
    }

    @Test
    fun setConfirmedUnknownWordSetsMenuWithoutTouchingCompositionAndHonorsGating() {
        val session = WordSession()
        session.resetField(EditorFlags())
        val menu = listOf(
            WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90),
            WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"),
        )
        val tokenBefore = session.currentToken
        session.setConfirmedUnknownWord("Xkopr", menu)
        assertEquals(UnknownWordState("Xkopr", menu), session.unknownWord)
        assertEquals("", session.composition)
        assertEquals(SuggestionRequest.None, session.currentRequest)
        assertEquals(tokenBefore, session.currentToken)
        session.setConfirmedUnknownWord("", menu)
        assertNull(session.unknownWord)
        session.setConfirmedUnknownWord("Xkopr", emptyList())
        assertNull(session.unknownWord)
        session.setConfirmedUnknownWord("Xkopr", menu)
        assertNotNull(session.unknownWord)
        session.suggestionsEnabled = false
        assertNull(session.unknownWord)
        session.suggestionsEnabled = true
        assertNull(session.unknownWord)
    }

    @Test
    fun nextWordEmptyResultRetainsSameContextAndDropsOtherContexts() {
        fun retained(): WordSession {
            val session = WordSession()
            session.resetField(EditorFlags())
            val (token, request) = session.requestFor(TextContext("", "", "hola"))
            assertEquals(SuggestionRequest.ForNextWord("", "hola"), request)
            assertEquals(
                listOf("que"),
                session.onResult(
                    token,
                    request,
                    EngineResult(nextWords = listOf(NextWord("que"))),
                ).map { it.text },
            )
            return session
        }

        val same = retained()
        val (sameToken, sameRequest) = same.requestFor(TextContext("", "", "hola"))
        assertEquals(
            listOf("que"),
            same.onResult(sameToken, sameRequest, EngineResult()).map { it.text },
        )

        val other = retained()
        val (otherToken, otherRequest) = other.requestFor(TextContext("", "", "adios"))
        assertEquals(SuggestionRequest.ForNextWord("", "adios"), otherRequest)
        assertTrue(other.onResult(otherToken, otherRequest, EngineResult()).isEmpty())

        val word = retained()
        val (wordToken, wordRequest) = word.requestFor(TextContext("ho", "", "hola"))
        assertTrue(wordRequest is SuggestionRequest.ForWord)
        assertTrue(
            word.onResult(wordToken, wordRequest, EngineResult())
                .none { it.kind == SuggestionKind.NEXT_WORD },
        )

        val incomplete = retained()
        val (incToken, incRequest) = incomplete.requestFor(TextContext("", "", "hola"))
        assertTrue(
            incomplete.onResult(
                incToken,
                incRequest,
                EngineResult(complete = false),
            ).isEmpty(),
        )
        val (afterToken, afterRequest) = incomplete.requestFor(TextContext("", "", "hola"))
        assertTrue(incomplete.onResult(afterToken, afterRequest, EngineResult()).isEmpty())
    }

    @Test
    fun nextWordRetentionIgnoresStaleGenerationAndClearsOnTransitions() {
        fun retained(): WordSession {
            val session = WordSession()
            session.resetField(EditorFlags())
            val (token, request) = session.requestFor(TextContext("", "", "hola"))
            assertEquals(SuggestionRequest.ForNextWord("", "hola"), request)
            session.onResult(token, request, EngineResult(nextWords = listOf(NextWord("que"))))
            assertEquals(listOf("que"), session.chips.map { it.text })
            return session
        }

        val stale = retained()
        val (oldToken, oldRequest) = stale.requestFor(TextContext("", "", "adios"))
        assertEquals(SuggestionRequest.ForNextWord("", "adios"), oldRequest)
        val (freshToken, freshRequest) = stale.requestFor(TextContext("", "", "hola"))
        assertTrue(
            stale.onResult(
                oldToken,
                oldRequest,
                EngineResult(nextWords = listOf(NextWord("vieja"))),
            ).isEmpty(),
        )
        assertTrue(stale.chips.isEmpty())
        assertTrue(stale.onResult(freshToken, freshRequest, EngineResult()).isEmpty())

        val appended = retained()
        appended.appendLetter("x")
        val (appendedToken, appendedRequest) = appended.requestFor(TextContext("", "", "hola"))
        assertTrue(appendedRequest is SuggestionRequest.ForWord)
        assertTrue(appended.onResult(appendedToken, appendedRequest, EngineResult()).isEmpty())

        val deleted = retained()
        assertFalse(deleted.deleteBackward())
        val (deletedToken, deletedRequest) = deleted.requestFor(TextContext("", "", "hola"))
        assertTrue(deleted.onResult(deletedToken, deletedRequest, EngineResult()).isEmpty())

        val boundary = retained()
        assertEquals(" ", boundary.boundaryCommit(" "))
        val (boundaryToken, boundaryRequest) = boundary.requestFor(TextContext("", "", "hola"))
        assertTrue(boundary.onResult(boundaryToken, boundaryRequest, EngineResult()).isEmpty())

        val field = retained()
        field.resetField(EditorFlags())
        val (fieldToken, fieldRequest) = field.requestFor(TextContext("", "", "hola"))
        assertTrue(field.onResult(fieldToken, fieldRequest, EngineResult()).isEmpty())

        val autocorrect = retained()
        autocorrect.autocorrectEnabled = true
        val (autoToken, autoRequest) = autocorrect.requestFor(TextContext("", "", "hola"))
        assertTrue(autocorrect.onResult(autoToken, autoRequest, EngineResult()).isEmpty())

        val suggestions = retained()
        suggestions.suggestionsEnabled = false
        suggestions.suggestionsEnabled = true
        val (sugToken, sugRequest) = suggestions.requestFor(TextContext("", "", "hola"))
        assertTrue(suggestions.onResult(sugToken, sugRequest, EngineResult()).isEmpty())

        val cache = retained()
        cache.clearNextWordRetention()
        val (cacheToken, cacheRequest) = cache.requestFor(TextContext("", "", "hola"))
        assertTrue(cache.onResult(cacheToken, cacheRequest, EngineResult()).isEmpty())
    }

    @Test
    fun normalStateNeverEmptiesStripAndStoredChipsNeverMixModes() {
        val wordSession = WordSession()
        wordSession.resetField(EditorFlags())
        typeWord(wordSession, "Xko")
        val (token, request) = wordSession.requestFor(TextContext("Xko", "", ""))
        val chips = wordSession.onResult(
            token,
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkorx", 1000),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkory", 1),
                ),
            ),
            allowAddWord = false,
        )
        // Top of the kind always survives; the low-confidence sibling is dropped.
        assertEquals(listOf("Xkorx"), chips.map { it.text })
        assertEquals(chips, wordSession.chips)

        val nextSession = WordSession()
        nextSession.resetField(EditorFlags())
        val (nextToken, nextRequest) = nextSession.requestFor(TextContext("", "Xprev", "Xhola"))
        assertEquals(SuggestionRequest.ForNextWord("Xprev", "Xhola"), nextRequest)
        val nextChips = nextSession.onResult(
            nextToken,
            nextRequest,
            EngineResult(
                nextWords = listOf(NextWord("Xuno"), NextWord("Xdos"), NextWord("Xtres")),
            ),
        )
        assertEquals(listOf("Xuno", "Xdos", "Xtres"), nextChips.map { it.text })
        assertTrue(nextChips.all { it.kind == SuggestionKind.NEXT_WORD })

        val mixedSession = WordSession()
        mixedSession.resetField(EditorFlags())
        val (mixedToken, mixedRequest) = mixedSession.requestFor(TextContext("", "Xprev", "Xhola"))
        val mixedChips = mixedSession.onResult(
            mixedToken,
            mixedRequest,
            EngineResult(
                corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "Xcorr", 900)),
                nextWords = listOf(NextWord("Xnext")),
            ),
        )
        assertEquals(listOf("Xnext"), mixedChips.map { it.text })
        assertTrue(mixedChips.all { it.kind == SuggestionKind.NEXT_WORD })
        assertEquals(mixedChips, mixedSession.chips)
    }
}
