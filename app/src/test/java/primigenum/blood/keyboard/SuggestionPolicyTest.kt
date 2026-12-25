package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class SuggestionPolicyTest {

    private fun item(
        kind: SuggestionKind,
        text: String,
        score: Long = 0L,
        auto: Boolean = false,
    ) = SuggestExItem(kind, text, score, auto)

    private fun prefixes(vararg texts: String) =
        texts.map { SuggestExItem(SuggestionKind.PREFIX, it) }

    private fun corrections(vararg entries: SuggestExItem) = entries.toList()

    private fun correction(text: String, score: Long = 0L, auto: Boolean = false) =
        SuggestExItem(SuggestionKind.CORRECTION, text, score, auto)

    private fun split(text: String, score: Long = 0L, auto: Boolean = false) =
        SuggestExItem(SuggestionKind.SPLIT, text, score, auto)

    @Test
    fun textContextParsesCurrentWordAndAccents() {
        val ctx = TextContextParser.parse("hol")
        assertEquals("hol", ctx.currentWord)
        assertEquals("", ctx.lastWord)
        assertEquals("", ctx.prevWord)

        assertEquals("canción", TextContextParser.parse("canción").currentWord)
        assertEquals("niño", TextContextParser.parse("niño").currentWord)
    }

    @Test
    fun textContextAfterBoundaryReturnsLastTwoWords() {
        val ctx = TextContextParser.parse("son recomendaciones ")
        assertEquals("", ctx.currentWord)
        assertEquals("recomendaciones", ctx.lastWord)
        assertEquals("son", ctx.prevWord)

        val oneWord = TextContextParser.parse("hola, ")
        assertEquals("", oneWord.currentWord)
        assertEquals("hola", oneWord.lastWord)
        assertEquals("", oneWord.prevWord)
    }

    @Test
    fun textContextWhileTypingSecondWordKeepsCommittedWords() {
        val ctx = TextContextParser.parse("son recomend")
        assertEquals("recomend", ctx.currentWord)
        assertEquals("son", ctx.lastWord)
        assertEquals("", ctx.prevWord)
    }

    @Test
    fun textContextTruncatesLongWordsAndLookbehind() {
        val longWord = "a".repeat(80)
        val ctx = TextContextParser.parse(longWord)
        assertEquals(TextContextParser.MAX_WORD_CHARS, ctx.currentWord.length)
        val lookbehind = TextContextParser.parse(longWord + " fin")
        assertEquals("fin", lookbehind.currentWord)
    }

    @Test
    fun editorFlagBitsMatchAndroidConstants() {
        assertEquals(0x00080000, EditorFlags.FLAG_NO_SUGGESTIONS)
        assertEquals(0x01000000, EditorFlags.FLAG_NO_PERSONALIZED_LEARNING)
        val noSuggestions = EditorFlags.fromImeOptions(EditorFlags.FLAG_NO_SUGGESTIONS)
        assertTrue(noSuggestions.noSuggestions)
        assertFalse(noSuggestions.noPersonalizedLearning)
        val both = EditorFlags.fromImeOptions(
            EditorFlags.FLAG_NO_SUGGESTIONS or EditorFlags.FLAG_NO_PERSONALIZED_LEARNING,
        )
        assertTrue(both.noSuggestions)
        assertTrue(both.noPersonalizedLearning)
        assertFalse(EditorFlags.fromImeOptions(0).noSuggestions)
    }

    @Test
    fun editorFlagsCombineImeOptionsAndInputType() {
        val classText = 0x00000001
        val flagNoSuggestions = 0x00080000
        assertFalse(EditorFlags.from(0, 0).noSuggestions)
        assertFalse(EditorFlags.from(0, classText).noSuggestions)
        assertTrue(EditorFlags.from(EditorFlags.FLAG_NO_SUGGESTIONS, classText).noSuggestions)
        assertTrue(EditorFlags.from(0, flagNoSuggestions).noSuggestions)
        assertTrue(EditorFlags.from(0, classText or flagNoSuggestions).noSuggestions)
        // Restricted text variations (password, email and URI) hide suggestions too.
        val restricted = listOf(
            0x00000010, // URI
            0x00000020, // email address
            0x00000030, // email subject
            0x00000080, // password
            0x00000090, // visible password
            0x000000d0, // web email address
            0x000000e0, // web password
        )
        for (variation in restricted) {
            val flags = EditorFlags.from(0, classText or variation)
            assertTrue("variation 0x${variation.toString(16)}", flags.noSuggestions)
        }
        // The restriction belongs to the text class; other classes keep their flags.
        assertFalse(EditorFlags.from(0, 0x00000002 or 0x00000080).noSuggestions)
        // noPersonalizedLearning still comes from imeOptions only.
        assertTrue(
            EditorFlags.from(EditorFlags.FLAG_NO_PERSONALIZED_LEARNING, classText)
                .noPersonalizedLearning,
        )
        assertFalse(EditorFlags.from(0, flagNoSuggestions).noPersonalizedLearning)
        // A normal text field still plans suggestions and autocorrection.
        val normal = EditorFlags.from(0, classText)
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(TextContext("perrro", "", ""), normal, true, false),
        )
    }

    @Test
    fun noSuggestionsFlagDisablesAllPlans() {
        val flags = EditorFlags(noSuggestions = true)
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

    @Test
    fun noPersonalizedLearningFlagKeepsStaticSuggestionsDecisionPure() {
        val flags = EditorFlags(noPersonalizedLearning = true)
        val plan = SuggestionPolicy.plan(TextContext("hol", "", ""), flags, true, false)
        assertEquals(SuggestionRequest.ForWord("hol", true), plan)
        // The flag is carried by the session policy, and resetField keeps no history.
        val session = WordSession()
        session.resetField(flags)
        session.appendLetter("h")
        session.appendLetter("o")
        session.appendLetter("l")
        val (_, request) = session.requestFor(TextContext("hol", "", ""))
        assertEquals(SuggestionRequest.ForWord("hol", true), request)
        session.resetField(EditorFlags())
        assertEquals("", session.composition)
        assertTrue(session.chips.isEmpty())
    }

    @Test
    fun planChoosesWordNextWordOrNone() {
        val flags = EditorFlags()
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(TextContext("perrro", "", ""), flags, true, false),
        )
        assertEquals(
            SuggestionRequest.ForWord("ho", false),
            SuggestionPolicy.plan(TextContext("ho", "", ""), flags, true, false),
        )
        assertEquals(
            SuggestionRequest.ForWord("perrro", false),
            SuggestionPolicy.plan(TextContext("perrro", "", ""), flags, true, true),
        )
        assertEquals(
            SuggestionRequest.ForWord("perrro", false),
            SuggestionPolicy.plan(TextContext("perrro", "", ""), flags, false, false),
        )
        assertEquals(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            SuggestionPolicy.plan(TextContext("", "son", "recomendaciones"), flags, true, false),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(TextContext("", "", ""), flags, true, false),
        )
    }

    @Test
    fun planPassesPreviousCommittedWordForContext() {
        assertEquals(
            SuggestionRequest.ForWord("vion", true, "un"),
            SuggestionPolicy.plan(TextContext("vion", "", "un"), EditorFlags(), true, false),
        )
        assertEquals(
            SuggestionRequest.ForWord("vion", true, ""),
            SuggestionPolicy.plan(TextContext("vion", "", ""), EditorFlags(), true, false),
        )
    }

    @Test
    fun buildChipsHighlightsCorrectionThenCapsAtThreeTotal() {
        val request = SuggestionRequest.ForWord("perrro", true)
        val result = EngineResult(
            corrections = corrections(correction("perro", 900, auto = true)),
            prefixes = prefixes("perrro", "perro", "perros", "perrito", "perrera", "perro"),
        )
        val chips = SuggestionPolicy.buildChips(request, result)
        assertEquals(SuggestionKind.CORRECTION, chips[0].kind)
        assertEquals("perro", chips[0].text)
        assertEquals(SuggestionChip("perro", SuggestionKind.CORRECTION, 900, true), chips[0])
        val rest = chips.drop(1)
        assertEquals(2, rest.size)
        assertTrue(rest.all { it.kind == SuggestionKind.PREFIX })
        assertEquals(listOf("perros", "perrito"), rest.map { it.text })
    }

    @Test
    fun buildChipsWithoutCorrectionOnlyPrefixesAndNextWords() {
        val prefixChips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixes = prefixes("hola", "holanda", "hola", "hollar", "holgón")),
        )
        assertEquals(listOf("hola", "holanda", "hollar"), prefixChips.map { it.text })
        assertTrue(prefixChips.all { it.kind == SuggestionKind.PREFIX })

        val next = SuggestionPolicy.buildChips(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            EngineResult(nextWords = listOf("muy", "los", "las", "muchas")),
        )
        assertEquals(listOf("muy", "los", "las"), next.map { it.text })
        assertTrue(next.all { it.kind == SuggestionKind.NEXT_WORD })
        assertTrue(SuggestionPolicy.buildChips(SuggestionRequest.None, EngineResult()).isEmpty())
    }

    @Test
    fun buildChipsOrdersCorrectionSplitPrefixWithMaxThree() {
        val request = SuggestionRequest.ForWord("vion", true)
        val result = EngineResult(
            corrections = corrections(correction("avión", 100, auto = true)),
            splits = listOf(split("vi on", 90)),
            prefixes = prefixes("viento", "vino", "viaje"),
        )
        assertEquals(
            listOf(
                SuggestionChip("avión", SuggestionKind.CORRECTION, 100, true),
                SuggestionChip("vi on", SuggestionKind.SPLIT, 90, false),
                SuggestionChip("viento", SuggestionKind.PREFIX, 0, false),
            ),
            SuggestionPolicy.buildChips(request, result),
        )
    }

    @Test
    fun buildChipsOnlySplitOrOnlyPrefixOrNoCorrection() {
        val splitOnly = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("holamundo", true),
            EngineResult(splits = listOf(split("hola mundo", 500))),
        )
        assertEquals(
            listOf(SuggestionChip("hola mundo", SuggestionKind.SPLIT, 500, false)),
            splitOnly,
        )

        val prefixOnly = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixes = prefixes("hola", "holanda", "hollar", "holgón")),
        )
        assertEquals(
            listOf("hola", "holanda", "hollar"),
            prefixOnly.map { it.text },
        )

        val noCorrection = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("holamundo", true),
            EngineResult(
                splits = listOf(split("hola mundo", 500)),
                prefixes = prefixes("hola", "holanda"),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("hola mundo", SuggestionKind.SPLIT, 500, false),
                SuggestionChip("hola", SuggestionKind.PREFIX, 0, false),
                SuggestionChip("holanda", SuggestionKind.PREFIX, 0, false),
            ),
            noCorrection,
        )
    }

    @Test
    fun buildChipsDedupesByVisibleTextAcrossKinds() {
        val request = SuggestionRequest.ForWord("palabra", true)
        val result = EngineResult(
            corrections = corrections(correction("avión", 10)),
            splits = listOf(split("hola mundo", 20), split("hola mundo", 15)),
            prefixes = prefixes("avión", "aviso", "avión", "aviso"),
        )
        assertEquals(
            listOf(
                SuggestionChip("avión", SuggestionKind.CORRECTION, 10, false),
                SuggestionChip("hola mundo", SuggestionKind.SPLIT, 20, false),
                SuggestionChip("aviso", SuggestionKind.PREFIX, 0, false),
            ),
            SuggestionPolicy.buildChips(request, result),
        )
    }

    @Test
    fun buildChipsWithoutAutocorrectDropsCorrectionsAndKeepsSplitsAndPrefixes() {
        val request = SuggestionRequest.ForWord("vion", false)
        val result = EngineResult(
            corrections = corrections(correction("avión", 100, auto = true)),
            splits = listOf(split("vi on", 10)),
            prefixes = prefixes("viento"),
        )
        assertEquals(
            listOf(
                SuggestionChip("vi on", SuggestionKind.SPLIT, 10, false),
                SuggestionChip("viento", SuggestionKind.PREFIX, 0, false),
            ),
            SuggestionPolicy.buildChips(request, result),
        )
    }

    @Test
    fun shouldApplyCorrectionRequiresValidWordAutoFlagAndNoSuppression() {
        val flags = EditorFlags()
        assertTrue(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", true, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", false, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", null, true, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perrro", true, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("pe", "perro", true, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", true, false, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", true, true, true, flags))
    }

    @Test
    fun wireDecoderParsesUtf8LinesAndRejectsInvalidBytes() {
        val bytes = "hola\ncanción\nniño\nхорошо".toByteArray(StandardCharsets.UTF_8)
        assertEquals(listOf("hola", "canción", "niño", "хорошо"), WireDecoder.parseLines(bytes))
        assertEquals(emptyList<String>(), WireDecoder.parseLines(ByteArray(0)))
        assertEquals(emptyList<String>(), WireDecoder.parseLines(null))
        assertEquals(listOf("hola"), WireDecoder.parseLines("hola\n".toByteArray(StandardCharsets.UTF_8)))
        assertNull(WireDecoder.decodeStrictUtf8(byteArrayOf(0xFF.toByte(), 0xFE.toByte())))
        // Overlong 'a' and a surrogate code point must be rejected, not decoded.
        assertNull(WireDecoder.decodeStrictUtf8(byteArrayOf(0xC1.toByte(), 0xA1.toByte())))
        assertNull(
            WireDecoder.decodeStrictUtf8(byteArrayOf(0xED.toByte(), 0xA0.toByte(), 0x80.toByte())),
        )
        assertEquals(emptyList<String>(), WireDecoder.parseLines(byteArrayOf(0xFF.toByte())))
        assertEquals("perro", WireDecoder.parseWord("perro".toByteArray(StandardCharsets.UTF_8)))
        assertNull(WireDecoder.parseWord(ByteArray(0)))
        assertNull(WireDecoder.parseWord(byteArrayOf(0xC0.toByte())))
    }

    @Test
    fun wireDecoderParsesSuggestExFourFieldRecords() {
        val wire = "C\tavión\t950\t1\nS\thola mundo\t800\t0\nP\thola\t700\t0\nP\tholanda\t650\t0\n"
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.CORRECTION, "avión", 950, true),
                SuggestExItem(SuggestionKind.SPLIT, "hola mundo", 800, false),
                SuggestExItem(SuggestionKind.PREFIX, "hola", 700, false),
                SuggestExItem(SuggestionKind.PREFIX, "holanda", 650, false),
            ),
            WireDecoder.parseSuggestEx(wire.toByteArray(StandardCharsets.UTF_8)),
        )
        // Scores are not required to be sorted; auto 0/1 is preserved per item.
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.CORRECTION, "avión", 10, false),
                SuggestExItem(SuggestionKind.CORRECTION, "vino", 90, false),
                SuggestExItem(SuggestionKind.PREFIX, "hola", 5, true),
            ),
            WireDecoder.parseSuggestEx(
                "C\tavión\t10\t0\nC\tvino\t90\t0\nP\thola\t5\t1\n".toByteArray(StandardCharsets.UTF_8),
            ),
        )
        assertEquals(
            listOf(SuggestExItem(SuggestionKind.SPLIT, "por ejemplo", 1, false)),
            WireDecoder.parseSuggestEx("S\tpor ejemplo\t1\t0\n".toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun wireDecoderAcceptsRealEngineScoresAboveIntRange() {
        val wire = listOf(
            "C\tavión\t99000004505071\t1",
            "C\tvino\t99000004199000\t0",
            "C\tvio\t99000000688000\t0",
            "C\tcanción\t100000003563000\t1",
            "P\thola\t2147483648\t0",
            "S\thola mundo\t2147483647\t0",
            "C\tmax\t9223372036854775807\t0",
        ).joinToString("\n") + "\n"
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.CORRECTION, "avión", 99000004505071L, true),
                SuggestExItem(SuggestionKind.CORRECTION, "vino", 99000004199000L, false),
                SuggestExItem(SuggestionKind.CORRECTION, "vio", 99000000688000L, false),
                SuggestExItem(SuggestionKind.CORRECTION, "canción", 100000003563000L, true),
                SuggestExItem(SuggestionKind.PREFIX, "hola", 2147483648L, false),
                SuggestExItem(SuggestionKind.SPLIT, "hola mundo", 2147483647L, false),
                SuggestExItem(SuggestionKind.CORRECTION, "max", Long.MAX_VALUE, false),
            ),
            WireDecoder.parseSuggestEx(wire.toByteArray(StandardCharsets.UTF_8)),
        )
        // Overflow, signed/plus forms and whitespace are rejected.
        val invalid = "C\tplus\t+5\t0\nC\tover\t9223372036854775808\t0\nC\tspace\t 5\t0\n"
        assertEquals(
            emptyList<SuggestExItem>(),
            WireDecoder.parseSuggestEx(invalid.toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun wireDecoderSkipsMalformedSuggestExLinesAndTruncatedTail() {
        val wire = listOf(
            "C\tavion\t10\t0",
            "X\tbad\t1\t0",
            "C\tonly\tthree",
            "C\t\t10\t0",
            "C\tneg\t-1\t0",
            "C\tnan\tabc\t0",
            "C\tauto\t5\t2",
            "S\thola mundo\t20\t0",
            "",
            "P\thola\t30\t0",
            "C\ttrunc",
        ).joinToString("\n")
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.CORRECTION, "avion", 10, false),
                SuggestExItem(SuggestionKind.SPLIT, "hola mundo", 20, false),
                SuggestExItem(SuggestionKind.PREFIX, "hola", 30, false),
            ),
            WireDecoder.parseSuggestEx(wire.toByteArray(StandardCharsets.UTF_8)),
        )
        // A record without its terminating newline is truncated and dropped.
        assertEquals(
            emptyList<SuggestExItem>(),
            WireDecoder.parseSuggestEx("C\tavion\t10\t0".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            listOf(SuggestExItem(SuggestionKind.PREFIX, "hola", 30, false)),
            WireDecoder.parseSuggestEx("P\thola\t30\t0\nC\tavi".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(emptyList<SuggestExItem>(), WireDecoder.parseSuggestEx(null))
        assertEquals(emptyList<SuggestExItem>(), WireDecoder.parseSuggestEx(ByteArray(0)))
        assertEquals(emptyList<SuggestExItem>(), WireDecoder.parseSuggestEx("\n".toByteArray(StandardCharsets.UTF_8)))
        assertEquals(emptyList<SuggestExItem>(), WireDecoder.parseSuggestEx(byteArrayOf(0xFF.toByte())))
        assertEquals(
            emptyList<SuggestExItem>(),
            WireDecoder.parseSuggestEx(
                "C\tavion\t10\t0\n".toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0xC0.toByte()),
            ),
        )
    }

    @Test
    fun chipCommitTextAppendsSingleTrailingSpace() {
        assertEquals("hola ", SuggestionPolicy.commitTextForChip(SuggestionChip("hola", SuggestionKind.PREFIX)))
        assertEquals("perro ", SuggestionPolicy.commitTextForChip(SuggestionChip("perro", SuggestionKind.CORRECTION)))
        assertEquals("muy ", SuggestionPolicy.commitTextForChip(SuggestionChip("muy", SuggestionKind.NEXT_WORD)))
        assertEquals(
            "hola mundo ",
            SuggestionPolicy.commitTextForChip(SuggestionChip("hola mundo", SuggestionKind.SPLIT)),
        )
        assertEquals(
            "hola mundo ",
            SuggestionPolicy.commitTextForChip(SuggestionChip("hola mundo ", SuggestionKind.SPLIT)),
        )
    }

    @Test
    fun effectiveCorrectionSkipsWordsThatAreValidPrefixes() {
        assertTrue(SuggestionPolicy.hasValidCompletion("hol", listOf("hola")))
        assertTrue(SuggestionPolicy.hasValidCompletion("est", listOf("este", "esta", "estas")))
        assertTrue(SuggestionPolicy.hasValidCompletion("rar", listOf("raras")))
        assertTrue(SuggestionPolicy.hasValidCompletion("Hol", listOf("Hola")))
        assertFalse(SuggestionPolicy.hasValidCompletion("hol", listOf("hol")))
        assertFalse(SuggestionPolicy.hasValidCompletion("perrro", listOf("perro")))

        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "hol",
                EngineResult(prefixes = prefixes("hola"), corrections = corrections(correction("hoy"))),
            ),
        )
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "est",
                EngineResult(prefixes = prefixes("este", "esta", "estas"), corrections = corrections(correction("es"))),
            ),
        )
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "rar",
                EngineResult(prefixes = prefixes("raras"), corrections = corrections(correction("dar"))),
            ),
        )
        // Only the top C correction is eligible; a lower correction does not replace it.
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "hol",
                EngineResult(
                    prefixes = prefixes("hola"),
                    corrections = corrections(correction("hoy"), correction("hola")),
                ),
            ),
        )
        assertEquals(
            correction("perro"),
            SuggestionPolicy.effectiveCorrection(
                "perrro",
                EngineResult(prefixes = prefixes("perro"), corrections = corrections(correction("perro"))),
            ),
        )
        assertEquals(
            correction("perro"),
            SuggestionPolicy.effectiveCorrection(
                "perrro",
                EngineResult(corrections = corrections(correction("perro"))),
            ),
        )
        assertEquals(
            correction("perro", 77, auto = true),
            SuggestionPolicy.effectiveCorrection(
                "perrro",
                EngineResult(corrections = corrections(correction("perro", 77, auto = true))),
            ),
        )
        assertEquals(
            correction("transcripciones"),
            SuggestionPolicy.effectiveCorrection(
                "transcripcione",
                EngineResult(
                    prefixes = prefixes("transcripciones"),
                    corrections = corrections(correction("transcripciones")),
                ),
            ),
        )
        assertEquals(
            correction("hola"),
            SuggestionPolicy.effectiveCorrection(
                "hol",
                EngineResult(prefixes = prefixes("hola"), corrections = corrections(correction("hola"))),
            ),
        )
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "perrro",
                EngineResult(corrections = corrections(correction("perrro"))),
            ),
        )
        assertNull(SuggestionPolicy.effectiveCorrection("perrro", EngineResult()))
    }

    @Test
    fun buildChipsKeepsCompletionCorrectionAndSuppressesUnrelatedOnes() {
        val hol = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixes = prefixes("hola"), corrections = corrections(correction("hoy"))),
        )
        assertEquals(listOf(SuggestionChip("hola", SuggestionKind.PREFIX)), hol)

        val est = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("est", true),
            EngineResult(
                prefixes = prefixes("este", "esta", "estas"),
                corrections = corrections(correction("es")),
            ),
        )
        assertEquals(listOf("este", "esta", "estas"), est.map { it.text })
        assertTrue(est.all { it.kind == SuggestionKind.PREFIX })

        val rar = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("rar", true),
            EngineResult(prefixes = prefixes("raras"), corrections = corrections(correction("dar"))),
        )
        assertEquals(listOf(SuggestionChip("raras", SuggestionKind.PREFIX)), rar)

        // A correction that is also the prefix completion stays a correction chip.
        val exact = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixes = prefixes("hola"), corrections = corrections(correction("hola"))),
        )
        assertEquals(listOf(SuggestionChip("hola", SuggestionKind.CORRECTION)), exact)

        val completion = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("transcripcione", true),
            EngineResult(
                prefixes = prefixes("transcripciones"),
                corrections = corrections(correction("transcripciones")),
            ),
        )
        assertEquals(
            listOf(SuggestionChip("transcripciones", SuggestionKind.CORRECTION)),
            completion,
        )

        // Real typos keep the red correction chip.
        val typo = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", true),
            EngineResult(prefixes = prefixes("perro"), corrections = corrections(correction("perro"))),
        )
        assertEquals(SuggestionChip("perro", SuggestionKind.CORRECTION), typo.first())
    }

    @Test
    fun buildChipsKeepsExactWordAndExpectedSmartPredictions() {
        val cases = listOf(
            Triple("a", listOf("a", "al", "año", "ante"), listOf("a", "al", "año")),
            Triple("va", listOf("va", "vale", "vas", "van"), listOf("va", "vale", "vas")),
            Triple("van", listOf("van", "vano"), listOf("van", "vano")),
            Triple("ah", listOf("ah", "ahí", "ahora"), listOf("ah", "ahí", "ahora")),
            Triple("rap", listOf("rápido", "rápida", "rápidamente", "rapidez"), listOf("rápido", "rápida", "rápidamente")),
        )
        for ((word, prefixTexts, expected) in cases) {
            val request = SuggestionRequest.ForWord(word, word.length >= SuggestionPolicy.MIN_AUTOCORRECT_LENGTH)
            val chips = SuggestionPolicy.buildChips(
                request,
                EngineResult(prefixes = prefixes(*prefixTexts.toTypedArray())),
            )
            assertEquals(expected, chips.map { it.text })
            assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        }

        // Duplicates and request.word are not removed when there is no effective correction.
        val duplicates = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("van", true),
            EngineResult(prefixes = prefixes("van", "van", "vano", "vanidad", "vanidoso")),
        )
        assertEquals(listOf("van", "vano", "vanidad"), duplicates.map { it.text })
    }
}
