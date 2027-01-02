package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class SuggestionPolicyTest {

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
    fun textContextKeepsTwoMaxLengthWordsWithinLookbehind() {
        val max = TextContextParser.MAX_WORD_CHARS
        val prev2 = "a".repeat(max)
        val prev1 = "b".repeat(max)
        val current = "c".repeat(max)
        // A 64-char lookbehind truncates prev2; the window must deliver both words whole.
        val boundary = TextContextParser.parse("$prev2 $prev1 ")
        assertEquals("", boundary.currentWord)
        assertEquals(prev1, boundary.lastWord)
        assertEquals(prev2, boundary.prevWord)
        assertFalse(boundary.wordOverflow)

        val accented = TextContextParser.parse("${"é".repeat(max)} ${"ñ".repeat(max)}, ")
        assertEquals("ñ".repeat(max), accented.lastWord)
        assertEquals("é".repeat(max), accented.prevWord)

        // Text beyond the window drops older words only, never the two nearest ones.
        val older = TextContextParser.parse("${"x".repeat(200)} $prev2 $prev1 ")
        assertEquals(prev1, older.lastWord)
        assertEquals(prev2, older.prevWord)

        // The window also holds a full current word next to two full previous words.
        val typing = TextContextParser.parse("$prev2 $prev1 $current")
        assertEquals(current, typing.currentWord)
        assertEquals(prev1, typing.lastWord)
        assertEquals(prev2, typing.prevWord)
        assertFalse(typing.wordOverflow)
    }

    @Test
    fun planCarriesFullPrevWordsAndKeepsOverflowBoundary() {
        val max = TextContextParser.MAX_WORD_CHARS
        val prev2 = "d".repeat(max)
        val prev1 = "e".repeat(max)
        val current = "f".repeat(max)
        val context = TextContextParser.parse("$prev2 $prev1 $current")
        assertEquals(
            SuggestionRequest.ForWord(current, true, prev1, prev2),
            SuggestionPolicy.plan(context, EditorFlags()),
        )

        val overflowWord = "g".repeat(max + 1)
        val overflow = TextContextParser.parse("$prev2 $overflowWord")
        assertTrue(overflow.wordOverflow)
        assertEquals(max, overflow.currentWord.length)
        assertEquals(prev2, overflow.lastWord)
        assertEquals(SuggestionRequest.None, SuggestionPolicy.plan(overflow, EditorFlags()))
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
        // number_password is restricted too; other number variations and classes keep
        // their flags.
        val classNumber = 0x00000002
        assertTrue(EditorFlags.from(0, classNumber or 0x00000010).noSuggestions)
        assertFalse(EditorFlags.from(0, classNumber).noSuggestions)
        assertFalse(EditorFlags.from(0, classNumber or 0x00000080).noSuggestions)
        assertFalse(EditorFlags.from(0, classNumber or 0x00000090).noSuggestions)
        // noPersonalizedLearning still comes from imeOptions only.
        assertTrue(
            EditorFlags.from(EditorFlags.FLAG_NO_PERSONALIZED_LEARNING, classText)
                .noPersonalizedLearning,
        )
        assertFalse(EditorFlags.from(0, flagNoSuggestions).noPersonalizedLearning)
        // A normal text field still plans suggestions and corrections.
        val normal = EditorFlags.from(0, classText)
        assertEquals(
            SuggestionRequest.ForWord("perrro", true),
            SuggestionPolicy.plan(TextContext("perrro", "", ""), normal),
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

    @Test
    fun noPersonalizedLearningFlagKeepsStaticSuggestionsDecisionPure() {
        // Three-scalar words request corrections; noPersonalizedLearning only drops ADD.
        val flags = EditorFlags(noPersonalizedLearning = true)
        val plan = SuggestionPolicy.plan(TextContext("hol", "", ""), flags)
        assertEquals(SuggestionRequest.ForWord("hol", true), plan)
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
            SuggestionPolicy.plan(TextContext("perrro", "", ""), flags),
        )
        assertEquals(
            SuggestionRequest.ForWord("ho", true),
            SuggestionPolicy.plan(TextContext("ho", "", ""), flags),
        )
        assertEquals(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            SuggestionPolicy.plan(TextContext("", "son", "recomendaciones"), flags),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(TextContext("", "", ""), flags),
        )
    }

    @Test
    fun planPassesPreviousCommittedWordForContext() {
        assertEquals(
            SuggestionRequest.ForWord("vion", true, "un"),
            SuggestionPolicy.plan(TextContext("vion", "", "un"), EditorFlags()),
        )
        assertEquals(
            SuggestionRequest.ForWord("vion", true, ""),
            SuggestionPolicy.plan(TextContext("vion", "", ""), EditorFlags()),
        )
    }

    @Test
    fun planPassesBothPreviousWordsForContextualRequests() {
        val context = TextContextParser.parse("hola que t")
        assertEquals("t", context.currentWord)
        assertEquals("que", context.lastWord)
        assertEquals("hola", context.prevWord)
        assertEquals(
            SuggestionRequest.ForWord("t", false, "que", "hola"),
            SuggestionPolicy.plan(context, EditorFlags()),
        )
        // lastWord is the immediately previous word (prev1) and prevWord is two words back (prev2).
        assertEquals(
            SuggestionRequest.ForWord("vion", true, "que", "hola"),
            SuggestionPolicy.plan(TextContext("vion", "hola", "que"), EditorFlags()),
        )
        // Existing two-argument expectations still mean an empty prev2.
        assertEquals(
            SuggestionRequest.ForWord("vion", true, "un", ""),
            SuggestionRequest.ForWord("vion", true, "un"),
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
            EngineResult(nextWords = listOf(NextWord("muy"), NextWord("los"), NextWord("las"), NextWord("muchas"))),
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
            EditorFlags(noPersonalizedLearning = true),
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
    fun buildChipsWithoutRequestedCorrectionsDropsCorrectionsAndKeepsSplitsAndPrefixes() {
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
                SuggestionChip("vion", SuggestionKind.ADD_WORD),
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
    fun wireDecoderParsesSuggestExOriginColumnAndKeepsOldFourFieldLines() {
        val wire = listOf(
            "P\thola\t700\t0\tp",
            "P\tholaa\t600\t0\tu",
            "P\tholaaa\t500\t0\tl",
            "C\totro\t400\t0\tx",
            "S\thola mundo\t300\t0\t",
        ).joinToString("\n") + "\n"
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.PREFIX, "hola", 700, false, ChipOrigin.PACK),
                SuggestExItem(SuggestionKind.PREFIX, "holaa", 600, false, ChipOrigin.USER),
                SuggestExItem(SuggestionKind.PREFIX, "holaaa", 500, false, ChipOrigin.LEARNED),
                SuggestExItem(SuggestionKind.CORRECTION, "otro", 400, false, ChipOrigin.UNKNOWN),
                SuggestExItem(SuggestionKind.SPLIT, "hola mundo", 300, false, ChipOrigin.UNKNOWN),
            ),
            WireDecoder.parseSuggestEx(wire.toByteArray(StandardCharsets.UTF_8)),
        )
        // Old core: four fields, unknown origin.
        assertEquals(
            listOf(SuggestExItem(SuggestionKind.PREFIX, "hola", 700, false, ChipOrigin.UNKNOWN)),
            WireDecoder.parseSuggestEx("P\thola\t700\t0\n".toByteArray(StandardCharsets.UTF_8)),
        )
        // A longer origin code degrades to unknown; three or six fields drop the line.
        val badCounts = "P\thola\t700\t0\tpp\nC\ttres\t90\nP\tholanda\t650\t0\tu\textra\n" +
            "P\tholau\t550\t0\tl\n"
        assertEquals(
            listOf(
                SuggestExItem(SuggestionKind.PREFIX, "hola", 700, false, ChipOrigin.UNKNOWN),
                SuggestExItem(SuggestionKind.PREFIX, "holau", 550, false, ChipOrigin.LEARNED),
            ),
            WireDecoder.parseSuggestEx(badCounts.toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun wireDecoderParsesNextWordsWithOriginAndOldOneFieldLines() {
        val wire = "muy\tu\nlos\tl\nlas\tp\nraro\tx\nsolo\n\nmuy\tp\n\tu\n"
        assertEquals(
            listOf(
                NextWord("muy", ChipOrigin.USER),
                NextWord("los", ChipOrigin.LEARNED),
                NextWord("las", ChipOrigin.PACK),
                NextWord("raro", ChipOrigin.UNKNOWN),
                NextWord("solo", ChipOrigin.UNKNOWN),
            ),
            WireDecoder.parseNextWords(wire.toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            listOf(NextWord("qué"), NextWord("que"), NextWord("cómo")),
            WireDecoder.parseNextWords("qué\nque\ncómo\n".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(emptyList<NextWord>(), WireDecoder.parseNextWords(null))
        assertEquals(emptyList<NextWord>(), WireDecoder.parseNextWords(ByteArray(0)))
        assertEquals(emptyList<NextWord>(), WireDecoder.parseNextWords("\n".toByteArray(StandardCharsets.UTF_8)))
        assertEquals(emptyList<NextWord>(), WireDecoder.parseNextWords(byteArrayOf(0xFF.toByte())))
    }

    @Test
    fun chipOriginMapsWireAndTraceNames() {
        assertEquals(ChipOrigin.PACK, ChipOrigin.fromWire("p"))
        assertEquals(ChipOrigin.USER, ChipOrigin.fromWire("u"))
        assertEquals(ChipOrigin.LEARNED, ChipOrigin.fromWire("l"))
        assertEquals(ChipOrigin.UNKNOWN, ChipOrigin.fromWire("x"))
        assertEquals(ChipOrigin.UNKNOWN, ChipOrigin.fromWire(""))
        assertEquals(ChipOrigin.UNKNOWN, ChipOrigin.fromWire(null))
        assertEquals(
            listOf("pack", "user", "learned", "unknown"),
            ChipOrigin.entries.map { it.traceName },
        )
        assertEquals(ChipOrigin.LEARNED, ChipOrigin.fromTraceName("learned"))
        assertEquals(ChipOrigin.UNKNOWN, ChipOrigin.fromTraceName("bogus"))
        assertEquals(ChipOrigin.UNKNOWN, ChipOrigin.fromTraceName(null))
    }

    @Test
    fun chipAndMenuOriginsFollowEngineItems() {
        val result = EngineResult(
            corrections = listOf(
                SuggestExItem(SuggestionKind.CORRECTION, "perro", 90, true, ChipOrigin.USER),
            ),
            splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "hola que", 80, false, ChipOrigin.PACK)),
            prefixes = listOf(SuggestExItem(SuggestionKind.PREFIX, "holanda", 70, false, ChipOrigin.LEARNED)),
            known = false,
        )
        val chips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", true),
            result,
            allowAddWord = false,
        )
        assertEquals(
            listOf(
                SuggestionChip("perro", SuggestionKind.CORRECTION, 90, true, ChipOrigin.USER),
                SuggestionChip("hola que", SuggestionKind.SPLIT, 80, false, ChipOrigin.PACK),
                SuggestionChip("holanda", SuggestionKind.PREFIX, 70, false, ChipOrigin.LEARNED),
            ),
            chips,
        )
        val add = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("zzz", true),
            EngineResult(known = false),
        )
        assertEquals(listOf(SuggestionChip("zzz", SuggestionKind.ADD_WORD)), add)
        assertEquals(ChipOrigin.UNKNOWN, add.single().origin)

        val next = SuggestionPolicy.buildChips(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            EngineResult(
                nextWords = listOf(
                    NextWord("muy", ChipOrigin.USER),
                    NextWord("muy", ChipOrigin.PACK),
                    NextWord("los", ChipOrigin.LEARNED),
                    NextWord("las", ChipOrigin.UNKNOWN),
                ),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("muy", SuggestionKind.NEXT_WORD, origin = ChipOrigin.USER),
                SuggestionChip("los", SuggestionKind.NEXT_WORD, origin = ChipOrigin.LEARNED),
                SuggestionChip("las", SuggestionKind.NEXT_WORD, origin = ChipOrigin.UNKNOWN),
            ),
            next,
        )

        val menu = SuggestionPolicy.buildWordMenu(
            SuggestionRequest.ForWord("perrro", true),
            result,
            allowAddWord = true,
        )
        assertEquals(
            listOf(
                WordMenuItemKind.ADD_WORD to ChipOrigin.UNKNOWN,
                WordMenuItemKind.CORRECTION to ChipOrigin.USER,
                WordMenuItemKind.SPLIT to ChipOrigin.PACK,
                WordMenuItemKind.PREFIX to ChipOrigin.LEARNED,
                WordMenuItemKind.DISMISS to ChipOrigin.UNKNOWN,
            ),
            menu.map { it.kind to it.origin },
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
    fun attachedSignsAfterPredictionAreExactlyTheClosingSet() {
        val attached = listOf(
            ",", ".", "?", "!", ";", ":", "\u2026", ")", "]", "}", "\u00bb", "\u201d", "\u2019",
        )
        assertEquals(attached.toSet(), SuggestionPolicy.ATTACHED_AFTER_PREDICTION)
        for (sign in attached) {
            assertTrue("sign=$sign", SuggestionPolicy.attachesAfterPrediction(sign))
        }
        val detached = listOf(
            "\u00bf", "\u00a1", "(", "[", "{", "\u00ab", "\u201c", "\u2018", "\"", "'", "-",
            "@", "#", "&", "*", "+", "=", "<", ">", "\\", "/", "_", "|", "~", "^", "\u00b0",
            "\u2022", "\u00f7", "\u00d7", "\u221a", "\u03c0", "%", "0", "\u20ac", " ",
            "", "..", ",,", ". ", " ,",
        )
        for (sign in detached) {
            assertFalse("sign=$sign", SuggestionPolicy.attachesAfterPrediction(sign))
        }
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
        assertEquals(
            listOf(
                SuggestionChip("hola", SuggestionKind.PREFIX),
                SuggestionChip("hol", SuggestionKind.ADD_WORD),
            ),
            hol,
        )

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
        assertEquals(
            listOf(
                SuggestionChip("raras", SuggestionKind.PREFIX),
                SuggestionChip("rar", SuggestionKind.ADD_WORD),
            ),
            rar,
        )

        // A correction that is also the prefix completion stays a correction chip.
        val exact = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixes = prefixes("hola"), corrections = corrections(correction("hola"))),
        )
        assertEquals(
            listOf(
                SuggestionChip("hola", SuggestionKind.CORRECTION),
                SuggestionChip("hol", SuggestionKind.ADD_WORD),
            ),
            exact,
        )

        val completion = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("transcripcione", true),
            EngineResult(
                prefixes = prefixes("transcripciones"),
                corrections = corrections(correction("transcripciones")),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("transcripciones", SuggestionKind.CORRECTION),
                SuggestionChip("transcripcione", SuggestionKind.ADD_WORD),
            ),
            completion,
        )

        // Real typos keep the red correction chip and still offer adding the unknown word.
        val typo = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", true),
            EngineResult(prefixes = prefixes("perro"), corrections = corrections(correction("perro"))),
        )
        assertEquals(
            listOf(
                SuggestionChip("perro", SuggestionKind.CORRECTION),
                SuggestionChip("perrro", SuggestionKind.ADD_WORD),
            ),
            typo,
        )
    }

    @Test
    fun pureExtensionCorrectionsYieldToStrictlyLongerPrefixCompletions() {
        val word = "flurbado"
        assertEquals(8, word.length)
        val completionPrefixes = prefixes("flurbadora", "flurbadores")
        val completions = completionPrefixes.map { it.text }
        val shadowed = listOf("flurbados", "flurbador")
        for (candidate in shadowed) {
            assertTrue(candidate, SuggestionPolicy.isPurePrefixExtension(word, candidate))
            assertTrue(candidate, SuggestionPolicy.isShadowedExtension(word, candidate, completions))
        }
        assertTrue(SuggestionPolicy.isPurePrefixExtension("Flurbado", "flurbados"))
        assertTrue(SuggestionPolicy.isShadowedExtension("Flurbado", "flurbados", completions))

        val result = EngineResult(
            prefixes = completionPrefixes,
            corrections = corrections(
                correction("flurbados", score = 90, auto = true),
                correction("flurbador", score = 80, auto = true),
            ),
        )
        assertNull(SuggestionPolicy.effectiveCorrection(word, result))
        assertEquals(
            listOf(
                SuggestionChip("flurbadora", SuggestionKind.PREFIX),
                SuggestionChip("flurbadores", SuggestionKind.PREFIX),
                SuggestionChip(word, SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(SuggestionRequest.ForWord(word, true), result),
        )

        val menu = SuggestionPolicy.buildWordMenu(
            SuggestionRequest.ForWord(word, true),
            EngineResult(
                prefixes = completionPrefixes,
                corrections = corrections(
                    correction("flurbados", score = 90, auto = true),
                    correction("flurbador", score = 80, auto = true),
                ),
                complete = true,
            ),
        )
        assertTrue(menu.none { it.kind == WordMenuItemKind.CORRECTION })
        assertEquals(
            listOf("flurbadora", "flurbadores"),
            menu.filter { it.kind == WordMenuItemKind.PREFIX }.map { it.text },
        )
        assertEquals(WordMenuItemKind.ADD_WORD, menu[0].kind)
        assertEquals(WordMenuItemKind.DISMISS, menu.last().kind)
    }

    @Test
    fun extensionFilterLeavesInternalEditsAndEqualLengthCompletionsAlone() {
        // Internal edit, not a pure extension: never shadowed even with longer completions.
        assertFalse(SuggestionPolicy.isPurePrefixExtension("flurbado", "flurbdao"))
        assertFalse(
            SuggestionPolicy.isShadowedExtension(
                "flurbado",
                "flurbdao",
                listOf("zumbadora", "zumbadores"),
            ),
        )
        val internalEdit = EngineResult(
            prefixes = prefixes("zumbadora", "zumbadores"),
            corrections = corrections(correction("flurbdao", auto = true)),
        )
        assertEquals(
            correction("flurbdao", auto = true),
            SuggestionPolicy.effectiveCorrection("flurbado", internalEdit),
        )
        assertEquals(
            listOf(
                SuggestionChip("flurbdao", SuggestionKind.CORRECTION, 0, true),
                SuggestionChip("zumbadora", SuggestionKind.PREFIX),
                SuggestionChip("zumbadores", SuggestionKind.PREFIX),
            ),
            SuggestionPolicy.buildChips(SuggestionRequest.ForWord("flurbado", true), internalEdit),
        )
        // Equal-length completion (transcripcione -> transcripciones): not strictly longer.
        assertFalse(
            SuggestionPolicy.isShadowedExtension(
                "transcripcione",
                "transcripciones",
                listOf("transcripciones"),
            ),
        )

        // Without a longer completion a pure extension stays the effective correction.
        val result = EngineResult(
            prefixes = prefixes("flurbados"),
            corrections = corrections(correction("flurbados", auto = true)),
        )
        assertEquals(
            correction("flurbados", auto = true),
            SuggestionPolicy.effectiveCorrection("flurbado", result),
        )
    }

    @Test
    fun buildChipsDropsExactWordPrefixAndKeepsSmartPredictions() {
        val cases = listOf(
            Triple("a", listOf("a", "al", "año", "ante"), listOf("al", "año", "ante")),
            Triple("va", listOf("va", "vale", "vas", "van"), listOf("vale", "vas", "van")),
            Triple("van", listOf("van", "vano"), listOf("vano")),
            Triple("ah", listOf("ah", "ahí", "ahora"), listOf("ahí", "ahora")),
            Triple("rap", listOf("rápido", "rápida", "rápidamente", "rapidez"), listOf("rápido", "rápida", "rápidamente")),
        )
        for ((word, prefixTexts, expected) in cases) {
            val request = SuggestionPolicy.plan(TextContext(word, "", ""), EditorFlags()) as SuggestionRequest.ForWord
            val chips = SuggestionPolicy.buildChips(
                request,
                EngineResult(prefixes = prefixes(*prefixTexts.toTypedArray()), known = true),
            )
            assertEquals(expected, chips.map { it.text })
            assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        }

        // Duplicates and request.word are excluded while other prefixes keep priority order.
        val duplicates = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("van", true),
            EngineResult(prefixes = prefixes("van", "van", "vano", "vanidad", "vanidoso"), known = true),
        )
        assertEquals(listOf("vano", "vanidad", "vanidoso"), duplicates.map { it.text })
        assertTrue(duplicates.all { it.kind == SuggestionKind.PREFIX })
    }

    @Test
    fun buildChipsNeverEmitsPrefixEqualToTypedWordAndKeepsTopCompletionFirst() {
        val noCorrection = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("avión", true),
            EngineResult(prefixes = prefixes("avión", "aviones", "avioneta"), known = true),
        )
        assertEquals(listOf("aviones", "avioneta"), noCorrection.map { it.text })
        assertTrue(noCorrection.all { it.kind == SuggestionKind.PREFIX })

        // "hola" is a pure extension shadowed by the longer completion "holanda" (D8), so it
        // is offered as a prefix chip; the typed word echo is excluded and the top completion
        // stays first.
        val withExtensionCorrection = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(
                prefixes = prefixes("hol", "hola", "holanda"),
                corrections = corrections(correction("hola")),
                known = true,
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("hola", SuggestionKind.PREFIX),
                SuggestionChip("holanda", SuggestionKind.PREFIX),
            ),
            withExtensionCorrection,
        )
        assertTrue(withExtensionCorrection.none { it.text == "hol" })
        assertEquals("hola", withExtensionCorrection.first().text)
        assertTrue(withExtensionCorrection.all { it.kind == SuggestionKind.PREFIX })
    }

    @Test
    fun textContextSentenceTerminatorsClearPreviousWords() {
        val empty = TextContext("", "", "")
        for (text in listOf(
            "Hola. ",
            "Hola! ",
            "Hola? ",
            "Que tal? ",
            "Hola mundo. ",
            "Hola... ",
            "Hola!? ",
            "Hola\u2026 ",
            "Hola.\" ",
            "«Hola.» ",
            "¿Que tal? ",
            "¡Hola! ",
            "Hola\n",
            "Hola\r\n",
        )) {
            assertEquals("terminador en [$text]", empty, TextContextParser.parse(text))
        }
        val nextWord = TextContextParser.parse("Hola. Ho")
        assertEquals(TextContext(currentWord = "Ho", prevWord = "", lastWord = ""), nextWord)
        val afterNewline = TextContextParser.parse("Hola\nmundo ")
        assertEquals(TextContext("", "", "mundo"), afterNewline)

        assertEquals(TextContext("", "", "Hola"), TextContextParser.parse("Hola, "))
        assertEquals(TextContext("", "", "Hola"), TextContextParser.parse("Hola: "))
        assertEquals(TextContext("", "", "Hola"), TextContextParser.parse("Hola; "))
        assertEquals(
            TextContext("", prevWord = "Hola", lastWord = "mundo"),
            TextContextParser.parse("Hola mundo "),
        )
        assertEquals(
            TextContext("", prevWord = "Hola", lastWord = "mundo"),
            TextContextParser.parse("Hola, mundo "),
        )
    }

    @Test
    fun planRequestsCorrectionsFromTwoScalarsWhileAutocorrectKeepsFour() {
        val flags = EditorFlags()
        // Corrections are requested from two scalars; automatic replacement still needs four.
        assertEquals(
            SuggestionRequest.ForWord("h", false),
            SuggestionPolicy.plan(TextContext("h", "", ""), flags),
        )
        for (word in listOf("ho", "hol", "hola")) {
            assertEquals(
                SuggestionRequest.ForWord(word, true),
                SuggestionPolicy.plan(TextContext(word, "", ""), flags),
            )
        }
        assertFalse(
            SuggestionPolicy.shouldApplyCorrection("ho", "hola", true, true, false, flags),
        )
        assertFalse(
            SuggestionPolicy.shouldApplyCorrection("hol", "hola", true, true, false, flags),
        )
        assertTrue(
            SuggestionPolicy.shouldApplyCorrection("hola", "holas", true, true, false, flags),
        )
        assertEquals(2, SuggestionPolicy.MIN_CORRECTION_SCALARS)
        assertEquals(4, SuggestionPolicy.MIN_AUTOCORRECT_LENGTH)
    }

    @Test
    fun buildChipsReservesSlotForVisibleSplit() {
        val request = SuggestionRequest.ForWord("buenosdias", true)
        val correctionItems = corrections(
            correction("buenos días", 900, auto = true),
            correction("buenos dias", 800),
            correction("buenas dias", 700),
        )

        // Splits that duplicate an earlier C text add no visible S; the slot falls to C3.
        val normal = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                corrections = correctionItems,
                splits = listOf(split("buenos dias", 600), split("buenos dias", 500)),
                prefixes = prefixes("buenos", "buenas"),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("buenos días", SuggestionKind.CORRECTION, 900, true),
                SuggestionChip("buenos dias", SuggestionKind.CORRECTION, 800, false),
                SuggestionChip("buenas dias", SuggestionKind.CORRECTION, 700, false),
            ),
            normal,
        )

        val visibleSplit = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                corrections = correctionItems,
                splits = listOf(split("buenos diaz", 600)),
                prefixes = prefixes("buenos", "buenas"),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("buenos días", SuggestionKind.CORRECTION, 900, true),
                SuggestionChip("buenos dias", SuggestionKind.CORRECTION, 800, false),
                SuggestionChip("buenos diaz", SuggestionKind.SPLIT, 600, false),
            ),
            visibleSplit,
        )
        assertFalse(visibleSplit[2].auto)

        // comovamos-style with 3 C and a distinct S shows S in top 3.
        val comovamos = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("comovamos", true),
            EngineResult(
                corrections = corrections(
                    correction("como vamos", 900, auto = true),
                    correction("como vemos", 800),
                    correction("combo vamos", 700),
                ),
                splits = listOf(split("como va mos", 600)),
            ),
            EditorFlags(noPersonalizedLearning = true),
        )
        assertEquals(3, comovamos.size)
        assertEquals(
            listOf(
                SuggestionChip("como vamos", SuggestionKind.CORRECTION, 900, true),
                SuggestionChip("como vemos", SuggestionKind.CORRECTION, 800, false),
                SuggestionChip("como va mos", SuggestionKind.SPLIT, 600, false),
            ),
            comovamos,
        )
        assertFalse(comovamos[2].auto)

        // Wire split auto=true never becomes auto on the chip; S is never auto.
        val autoSplit = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                splits = listOf(split("buenos dias", 600, auto = true)),
            ),
            EditorFlags(noPersonalizedLearning = true),
        )
        assertEquals(listOf(SuggestionChip("buenos dias", SuggestionKind.SPLIT, 600, false)), autoSplit)
    }

    @Test
    fun buildChipsSplitReservationCombinations() {
        val request = SuggestionRequest.ForWord("buenosdias", true)
        val c1 = correction("buen dia", 900)
        val c2 = correction("buen diaz", 800)
        val c3 = correction("buena dia", 700)
        val s1 = split("buenos dias", 600)
        val s2 = split("bueno dias", 500)
        val p1 = SuggestExItem(SuggestionKind.PREFIX, "buenos")
        val p2 = SuggestExItem(SuggestionKind.PREFIX, "buenas")

        fun chips(
            corrections: List<SuggestExItem>,
            splits: List<SuggestExItem>,
            prefixes: List<SuggestExItem>,
        ) = SuggestionPolicy.buildChips(
            request,
            EngineResult(corrections = corrections, splits = splits, prefixes = prefixes),
        )

        // 1 C + S + P -> C, S, P.
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buenos dias", SuggestionKind.SPLIT, 600, false),
                SuggestionChip("buenos", SuggestionKind.PREFIX, 0, false),
            ),
            chips(listOf(c1), listOf(s1), listOf(p1)),
        )
        // 0 C + S -> S first, then remaining split, then prefix.
        assertEquals(
            listOf(
                SuggestionChip("buenos dias", SuggestionKind.SPLIT, 600, false),
                SuggestionChip("bueno dias", SuggestionKind.SPLIT, 500, false),
                SuggestionChip("buenos", SuggestionKind.PREFIX, 0, false),
            ),
            chips(emptyList(), listOf(s1, s2), listOf(p1, p2)),
        )
        // 1 C + 2 S -> C, S, S.
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buenos dias", SuggestionKind.SPLIT, 600, false),
                SuggestionChip("bueno dias", SuggestionKind.SPLIT, 500, false),
            ),
            chips(listOf(c1), listOf(s1, s2), listOf(p1)),
        )
        // 2 C + S -> C, C, S (S reserved, prefix excluded).
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buen diaz", SuggestionKind.CORRECTION, 800, false),
                SuggestionChip("buenos dias", SuggestionKind.SPLIT, 600, false),
            ),
            chips(listOf(c1, c2), listOf(s1), listOf(p1)),
        )
        // No S keeps up to 3 C then P, exactly as before.
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buen diaz", SuggestionKind.CORRECTION, 800, false),
                SuggestionChip("buena dia", SuggestionKind.CORRECTION, 700, false),
            ),
            chips(listOf(c1, c2, c3), emptyList(), listOf(p1)),
        )
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buenos", SuggestionKind.PREFIX, 0, false),
                SuggestionChip("buenas", SuggestionKind.PREFIX, 0, false),
            ),
            chips(listOf(c1), emptyList(), listOf(p1, p2)),
        )
        // Split text equal to a C is deduplicated; no extra S appears and ADD fills the free slot.
        assertEquals(
            listOf(
                SuggestionChip("buen dia", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("buenos", SuggestionKind.PREFIX, 0, false),
                SuggestionChip("buenosdias", SuggestionKind.ADD_WORD),
            ),
            chips(listOf(c1), listOf(split("buen dia", 600)), listOf(p1)),
        )
    }

    @Test
    fun chipCommitReplacesCommittedWordOnlyAtWordEnd() {
        val correction = SuggestionChip("avión", SuggestionKind.CORRECTION, 950, true)
        val splitChip = SuggestionChip("hola mundo", SuggestionKind.SPLIT, 500)
        val prefixChip = SuggestionChip("avión", SuggestionKind.PREFIX)
        val nextChip = SuggestionChip("vamos", SuggestionKind.NEXT_WORD)

        assertEquals(
            ChipTapDecision.Replace(4, "avión "),
            ChipCommit.decide(
                SuggestionRequest.ForWord("vion", true, "un"),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(7, "canción "),
            ChipCommit.decide(
                SuggestionRequest.ForWord("cancion", true),
                SuggestionChip("canción", SuggestionKind.CORRECTION),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(9, "hola mundo "),
            ChipCommit.decide(
                SuggestionRequest.ForWord("holamundo", true),
                splitChip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        // Active composition, selection and non-word chips keep the previous insert path.
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                SuggestionRequest.ForWord("vion", true),
                correction,
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        // A stale correction chip tapped while text is selected must not mutate text.
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("vion", true),
                correction,
                compositionActive = false,
                hasSelection = true,
                cursorAtWordEnd = true,
            ),
        )
        // A PREFIX chip over a committed word goes through the validated replace path.
        assertEquals(
            ChipTapDecision.Replace(5, "deberías "),
            ChipCommit.decide(
                SuggestionRequest.ForWord("deber", true),
                SuggestionChip("deberías", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        // A prefix chip that does not extend the parsed word is ignored, never inserted.
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("vion", true),
                prefixChip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                SuggestionRequest.ForNextWord("", "vion"),
                nextChip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                SuggestionRequest.ForWord("", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        // Mid-word cursor never deletes/inserts over the following letters.
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("vi", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("holamundo", true),
                splitChip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = false,
            ),
        )
    }

    @Test
    fun prefixChipWithoutCompositionReplacesOnlyWhenItExtendsTheWord() {
        val word = SuggestionRequest.ForWord("deber", true)
        val chip = SuggestionChip("deberías", SuggestionKind.PREFIX)
        assertEquals(
            ChipTapDecision.Replace(5, "deberías "),
            ChipCommit.decide(
                word,
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        // Case-insensitive extension and no trailing space before a separator.
        assertEquals(
            ChipTapDecision.Replace(5, "deberías"),
            ChipCommit.decide(
                SuggestionRequest.ForWord("Deber", true),
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
                textAfterCursor = ",",
            ),
        )
        // A chip that does not extend the confirmed word is never inserted.
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                SuggestionChip("cosas", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                SuggestionChip("deber", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        // Unverified previous text, mid-word, missing word end, empty word, non-ForWord
        // requests and words longer than the limit are ignored without editing.
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                midWord = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("", true),
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForNextWord("", "deber"),
                chip,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        val longWord = "a".repeat(33)
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord(longWord, true),
                SuggestionChip(longWord + "b", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        // With an active composition the existing insert path is kept.
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                word,
                chip,
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
    }

    @Test
    fun exactPrefixDuplicateIgnoredWithCompositionWhilePredictionsInsert() {
        val word = SuggestionRequest.ForWord("deber", true)
        val exact = SuggestionChip("deber", SuggestionKind.PREFIX)
        val unrelated = SuggestionChip("cosas", SuggestionKind.PREFIX)
        val extended = SuggestionChip("deberías", SuggestionKind.PREFIX)
        // Only the exact duplicate is rejected with an active composition; any other
        // prefix prediction keeps the 0.1.29 insert path (accent/typo predictions included).
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                word,
                exact,
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        for (chip in listOf(unrelated, extended)) {
            assertEquals(
                ChipTapDecision.Insert,
                ChipCommit.decide(
                    word,
                    chip,
                    compositionActive = true,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                SuggestionRequest.ForWord("rap", true),
                SuggestionChip("rápido", SuggestionKind.PREFIX),
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Insert,
            ChipCommit.decide(
                SuggestionRequest.ForWord("Deber", true),
                extended,
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = null,
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(5, "deberías "),
            ChipCommit.decide(
                word,
                extended,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        for (chip in listOf(exact, unrelated)) {
            assertEquals(
                ChipTapDecision.Ignore,
                ChipCommit.decide(
                    word,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
    }

    @Test
    fun prefixChipEligibilityMatchesChipCommitDecide() {
        val word = "hola"
        val request = SuggestionRequest.ForWord(word, true)
        val result = EngineResult(known = true, prefixes = prefixes("holas", "HOLAS", "hola", "cosas"))

        // Over a committed word (no active composition) only strictly extending prefixes
        // survive; anything ChipCommit.decide would ignore is never offered.
        val committed = SuggestionPolicy.buildChips(request, result, compositionActive = false)
        assertEquals(listOf("holas", "HOLAS"), committed.map { it.text })
        assertTrue(committed.all { it.kind == SuggestionKind.PREFIX })
        for (chip in committed) {
            assertTrue(
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ) is ChipTapDecision.Replace,
            )
        }
        for (text in listOf("hola", "cosas")) {
            val chip = SuggestionChip(text, SuggestionKind.PREFIX)
            assertEquals(
                ChipTapDecision.Ignore,
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
            assertEquals(
                "prefix_not_extending",
                ChipCommit.ignoreReason(
                    request,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }

        // With an active composition only the exact echo is unofferable; any other
        // prefix prediction still inserts on tap.
        val composing = SuggestionPolicy.buildChips(request, result, compositionActive = true)
        assertEquals(listOf("holas", "HOLAS", "cosas"), composing.map { it.text })
        for (chip in composing) {
            assertEquals(
                ChipTapDecision.Insert,
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = true,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
    }

    @Test
    fun wordMenuPrefixEligibilityFollowsCompositionState() {
        val word = "Xkopr"
        val request = SuggestionRequest.ForWord(word, true)
        val result = EngineResult(
            known = false,
            complete = true,
            prefixes = prefixes("XKOPR", "cosas", "xkopra"),
        )

        // Confirmed word (no active composition): equal-length case-insensitive echoes and
        // unrelated prefixes are never rows because ChipCommit.decide ignores the tap.
        val confirmed = SuggestionPolicy.buildWordMenu(request, result, compositionActive = false)
        val confirmedPrefixes = confirmed.filter { it.kind == WordMenuItemKind.PREFIX }
        assertEquals(listOf("xkopra"), confirmedPrefixes.map { it.text })
        for (row in confirmedPrefixes) {
            assertTrue(
                ChipCommit.decide(
                    request,
                    SuggestionChip(row.text, SuggestionKind.PREFIX),
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ) is ChipTapDecision.Replace,
            )
        }
        for (text in listOf("XKOPR", "cosas")) {
            assertEquals(
                ChipTapDecision.Ignore,
                ChipCommit.decide(
                    request,
                    SuggestionChip(text, SuggestionKind.PREFIX),
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
        val onlyIgnorable = SuggestionPolicy.buildWordMenu(
            request,
            EngineResult(known = false, complete = true, prefixes = prefixes("XKOPR")),
            compositionActive = false,
        )
        assertTrue(onlyIgnorable.none { it.kind == WordMenuItemKind.PREFIX })
        assertTrue(onlyIgnorable.any { it.kind == WordMenuItemKind.ADD_WORD })

        // Active composition (menu while typing): unrelated predictions stay because
        // decide inserts them; only the exact echo is dropped.
        val composing = SuggestionPolicy.buildWordMenu(
            request,
            result,
            compositionActive = true,
        )
        val composingPrefixes = composing.filter { it.kind == WordMenuItemKind.PREFIX }
        assertEquals(listOf("XKOPR", "cosas", "xkopra"), composingPrefixes.map { it.text })
        for (row in composingPrefixes) {
            assertEquals(
                ChipTapDecision.Insert,
                ChipCommit.decide(
                    request,
                    SuggestionChip(row.text, SuggestionKind.PREFIX),
                    compositionActive = true,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                request,
                EngineResult(known = false, complete = true, prefixes = prefixes("Xkopr")),
                compositionActive = true,
            ).none { it.kind == WordMenuItemKind.PREFIX },
        )
    }

    @Test
    fun stripShowsOnlyPrefixesEligibleForCompositionState() {
        val word = "Hola"
        val request = SuggestionRequest.ForWord(word, true)
        val result = EngineResult(known = true, prefixes = prefixes("Hola", "cosas", "holanda", "HOLANDA"))

        // Production builds chips first with the session composition state; stripSlots and
        // placeInSlots only lay them out, so no ignorable prefix ever reaches the strip.
        val committed = SuggestionPolicy.buildChips(request, result, compositionActive = false)
        assertEquals(listOf("holanda", "HOLANDA"), committed.map { it.text })
        val committedSlots = stripSlots(committed)
        assertEquals(
            listOf(
                SuggestionSlot.Chip(committed[1]),
                SuggestionSlot.Chip(committed[0]),
                SuggestionSlot.Empty,
            ),
            committedSlots,
        )
        assertEquals(
            SuggestionPolicy.placeInSlots(committed),
            committedSlots.map { (it as? SuggestionSlot.Chip)?.chip },
        )
        for (chip in committed) {
            assertTrue(
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ) is ChipTapDecision.Replace,
            )
        }

        // Active composition keeps unrelated predictions (decide inserts) and drops only
        // the exact echo.
        val composing = SuggestionPolicy.buildChips(request, result, compositionActive = true)
        assertEquals(listOf("cosas", "holanda", "HOLANDA"), composing.map { it.text })
        assertEquals(
            SuggestionPolicy.placeInSlots(composing),
            stripSlots(composing).map { (it as? SuggestionSlot.Chip)?.chip },
        )
        for (chip in composing) {
            assertEquals(
                ChipTapDecision.Insert,
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = true,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
    }

    @Test
    fun unknownWordStripAndMenuOfferOnlyEligiblePrefixes() {
        val word = "Xkopr"
        val request = SuggestionRequest.ForWord(word, true)
        val result = EngineResult(
            known = false,
            complete = true,
            prefixes = prefixes("XKOPR", "cosas", "xkopra"),
        )

        // Typing (composition active): menu rows and strip quick chips insert on tap.
        val typingChips = SuggestionPolicy.buildChips(request, result, compositionActive = true)
        val typingMenu = SuggestionPolicy.buildWordMenu(request, result, compositionActive = true)
        val typingSlots = stripSlots(typingChips, UnknownWordState(word, typingMenu))
        assertEquals(SuggestionSlot.UnknownWord(word), typingSlots[0])
        val typingVisible = typingSlots.drop(1).mapNotNull { (it as? SuggestionSlot.Chip)?.chip }
            .filter { it.kind == SuggestionKind.PREFIX }
        assertTrue(typingVisible.isNotEmpty())
        for (chip in typingVisible) {
            assertEquals(
                ChipTapDecision.Insert,
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = true,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ),
            )
        }
        val typingRows = typingMenu.filter { it.kind == WordMenuItemKind.PREFIX }
        assertEquals(listOf("XKOPR", "cosas", "xkopra"), typingRows.map { it.text })

        // Committed word: strip and menu keep only the strict extension, so every shown
        // PREFIX is one decide replaces in place.
        val committedChips = SuggestionPolicy.buildChips(request, result, compositionActive = false)
        val committedMenu = SuggestionPolicy.buildWordMenu(request, result, compositionActive = false)
        val committedSlots = stripSlots(committedChips, UnknownWordState(word, committedMenu))
        assertEquals(SuggestionSlot.UnknownWord(word), committedSlots[0])
        val committedVisible = committedSlots.mapNotNull { (it as? SuggestionSlot.Chip)?.chip }
            .filter { it.kind == SuggestionKind.PREFIX }
        assertEquals(listOf("xkopra"), committedVisible.map { it.text })
        for (chip in committedVisible) {
            assertTrue(
                ChipCommit.decide(
                    request,
                    chip,
                    compositionActive = false,
                    hasSelection = false,
                    cursorAtWordEnd = true,
                    previousTextMatches = true,
                ) is ChipTapDecision.Replace,
            )
        }
        val committedRows = committedMenu.filter { it.kind == WordMenuItemKind.PREFIX }
        assertEquals(listOf("xkopra"), committedRows.map { it.text })
    }

    @Test
    fun chipCommitIgnoreReasonMatchesDecidePrecedence() {
        val word = SuggestionRequest.ForWord("hola", true)
        val prefixExtending = SuggestionChip("holas", SuggestionKind.PREFIX)
        val prefixExact = SuggestionChip("hola", SuggestionKind.PREFIX)
        val correction = SuggestionChip("hola2", SuggestionKind.CORRECTION)
        val addWord = SuggestionChip("hola", SuggestionKind.ADD_WORD)
        data class Case(
            val label: String,
            val request: SuggestionRequest,
            val chip: SuggestionChip,
            val compositionActive: Boolean,
            val hasSelection: Boolean = false,
            val cursorAtWordEnd: Boolean = true,
            val midWord: Boolean = false,
            val previousTextMatches: Boolean? = true,
            val expected: String,
        )
        val cases = listOf(
            Case("add word", word, addWord, compositionActive = true, expected = "other"),
            Case(
                "selection outranks prefix",
                word,
                prefixExact,
                compositionActive = true,
                hasSelection = true,
                expected = "selection",
            ),
            Case("mid word", word, correction, compositionActive = false, midWord = true, expected = "mid_word"),
            Case("exact echo", word, prefixExact, compositionActive = true, expected = "prefix_not_extending"),
            Case(
                "prefix not at word end",
                word,
                prefixExtending,
                compositionActive = false,
                cursorAtWordEnd = false,
                expected = "cursor_not_word_end",
            ),
            Case(
                "prefix previous mismatch",
                word,
                prefixExtending,
                compositionActive = false,
                previousTextMatches = false,
                expected = "previous_mismatch",
            ),
            Case("prefix equal length", word, prefixExact, compositionActive = false, expected = "prefix_not_extending"),
            Case(
                "prefix unrelated",
                word,
                SuggestionChip("cosas", SuggestionKind.PREFIX),
                compositionActive = false,
                expected = "prefix_not_extending",
            ),
            Case(
                "correction not at word end",
                word,
                correction,
                compositionActive = false,
                cursorAtWordEnd = false,
                expected = "cursor_not_word_end",
            ),
            Case(
                "correction previous mismatch",
                word,
                correction,
                compositionActive = false,
                previousTextMatches = false,
                expected = "previous_mismatch",
            ),
            Case(
                "next word not at word end",
                word,
                SuggestionChip("que", SuggestionKind.NEXT_WORD),
                compositionActive = false,
                cursorAtWordEnd = false,
                expected = "cursor_not_word_end",
            ),
            Case(
                "long prefix",
                SuggestionRequest.ForWord("a".repeat(33), true),
                SuggestionChip("a".repeat(34), SuggestionKind.PREFIX),
                compositionActive = false,
                expected = "other",
            ),
            Case(
                "none request prefix",
                SuggestionRequest.None,
                prefixExtending,
                compositionActive = false,
                expected = "other",
            ),
        )
        for (case in cases) {
            assertEquals(
                case.label,
                ChipTapDecision.Ignore,
                ChipCommit.decide(
                    case.request,
                    case.chip,
                    compositionActive = case.compositionActive,
                    hasSelection = case.hasSelection,
                    cursorAtWordEnd = case.cursorAtWordEnd,
                    midWord = case.midWord,
                    previousTextMatches = case.previousTextMatches,
                ),
            )
            val reason = ChipCommit.ignoreReason(
                case.request,
                case.chip,
                compositionActive = case.compositionActive,
                hasSelection = case.hasSelection,
                cursorAtWordEnd = case.cursorAtWordEnd,
                midWord = case.midWord,
                previousTextMatches = case.previousTextMatches,
            )
            assertEquals(case.label, case.expected, reason)
            assertTrue(case.label, reason in TraceRecorder.TRACE_IGNORE_REASONS)
        }
    }

    @Test
    fun prefixLimitCountsCodePointsWithSurrogatePairs() {
        val word = "a".repeat(31) + "\uD83D\uDE00"
        assertEquals(32, word.codePointCount(0, word.length))
        assertEquals(
            ChipTapDecision.Replace(word.length, word + "b "),
            ChipCommit.decide(
                SuggestionRequest.ForWord(word, true),
                SuggestionChip(word + "b", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        val longWord = "a".repeat(32) + "\uD83D\uDE00"
        assertEquals(33, longWord.codePointCount(0, longWord.length))
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord(longWord, true),
                SuggestionChip(longWord + "b", SuggestionKind.PREFIX),
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
    }

    @Test
    fun cursorAtWordEndRequiresKnownNonWordSuffix() {
        assertFalse(ChipCommit.isCursorAtWordEnd(null))
        assertTrue(ChipCommit.isCursorAtWordEnd(""))
        assertTrue(ChipCommit.isCursorAtWordEnd(" "))
        assertTrue(ChipCommit.isCursorAtWordEnd("."))
        assertFalse(ChipCommit.isCursorAtWordEnd("o"))
        assertFalse(ChipCommit.isCursorAtWordEnd("on"))
        val rules = PackRules.parse("""{"word_chars":"ab'"}""")
        assertTrue(ChipCommit.isCursorAtWordEnd("c", rules))
        assertFalse(ChipCommit.isCursorAtWordEnd("'", rules))
    }

    @Test
    fun requestDeduperOnlySkipsIdenticalCurrentRequestForSameEngine() {
        val context = TextContext("hola", "", "")
        val request = SuggestionRequest.ForWord("hola", true)
        assertTrue(
            RequestDeduper.isDuplicate(request, request, context, context, sameEngine = true),
        )
        assertFalse(
            RequestDeduper.isDuplicate(
                request, request, context, context.copy(prevWord = "otro"), sameEngine = true,
            ),
        )
        assertFalse(
            RequestDeduper.isDuplicate(request, request, context, null, sameEngine = true),
        )
        assertFalse(
            RequestDeduper.isDuplicate(request, request, context, context, sameEngine = false),
        )
        assertFalse(
            RequestDeduper.isDuplicate(request, SuggestionRequest.None, context, context, true),
        )
        assertFalse(
            RequestDeduper.isDuplicate(SuggestionRequest.None, SuggestionRequest.None, context, context, true),
        )
    }

    @Test
    fun requestDeduperDistinguishesPrev2Context() {
        val context = TextContext("vion", "hola", "que")
        val request = SuggestionRequest.ForWord("vion", true, "que", "hola")
        assertTrue(
            RequestDeduper.isDuplicate(request, request, context, context, sameEngine = true),
        )
        // A context with a different prev2 is not a duplicate request.
        assertFalse(
            RequestDeduper.isDuplicate(
                request,
                request,
                context.copy(prevWord = "otra"),
                context,
                sameEngine = true,
            ),
        )
        assertFalse(
            RequestDeduper.isDuplicate(
                SuggestionRequest.ForWord("vion", true, "que", "otra"),
                request,
                context.copy(prevWord = "otra"),
                context,
                sameEngine = true,
            ),
        )
    }

    @Test
    fun addWordChipVisibilityMatrix() {
        val unknown = SuggestionRequest.ForWord("Xkopr", true)
        assertEquals(
            listOf(SuggestionChip("Xkopr", SuggestionKind.ADD_WORD)),
            SuggestionPolicy.buildChips(unknown, EngineResult()),
        )
        assertEquals(
            listOf(SuggestionChip("ab", SuggestionKind.ADD_WORD)),
            SuggestionPolicy.buildChips(SuggestionRequest.ForWord("ab", false), EngineResult()),
        )
        // Each negative condition alone hides the ADD chip.
        assertTrue(SuggestionPolicy.buildChips(unknown, EngineResult(known = true)).isEmpty())
        // Prefixes no longer suppress ADD; both coexist while a slot is free.
        assertEquals(
            listOf(
                SuggestionChip("Xkoprx", SuggestionKind.PREFIX),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(unknown, EngineResult(prefixes = prefixes("Xkoprx"))),
        )
        assertTrue(
            SuggestionPolicy.buildChips(SuggestionRequest.ForWord("x", true), EngineResult()).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("\uD83D\uDE00", true),
                EngineResult(),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("xo pr", true),
                EngineResult(),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("a".repeat(33), true),
                EngineResult(),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(unknown, EngineResult(), EditorFlags(noSuggestions = true)).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(
                unknown,
                EngineResult(),
                EditorFlags(noPersonalizedLearning = true),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildChips(unknown, EngineResult(), suggestionsEnabled = false).isEmpty(),
        )
        // Unavailable engine or missing pack: no ADD, engine chips stay intact.
        assertTrue(
            SuggestionPolicy.buildChips(unknown, EngineResult(), allowAddWord = false).isEmpty(),
        )
        assertEquals(
            listOf(SuggestionChip("Xkoprx", SuggestionKind.PREFIX)),
            SuggestionPolicy.buildChips(
                unknown,
                EngineResult(prefixes = prefixes("Xkoprx")),
                allowAddWord = false,
            ),
        )
        // Next-word and empty requests never carry ADD even with an unknown current word.
        assertEquals(
            listOf(SuggestionChip("muy", SuggestionKind.NEXT_WORD)),
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForNextWord("xkopr", "hola"),
                EngineResult(nextWords = listOf(NextWord("muy"))),
            ),
        )
        assertTrue(SuggestionPolicy.buildChips(SuggestionRequest.None, EngineResult()).isEmpty())
        // The wire never carries ADD_WORD from the engine.
        assertEquals(
            emptyList<SuggestExItem>(),
            WireDecoder.parseSuggestEx("A\tXkopr\t0\t0\n".toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun unknownWordAddWordFillsOnlyFreeStripSlotAndSharesMenuGating() {
        val request = SuggestionRequest.ForWord("tsl", true)
        fun unknownState(result: EngineResult): UnknownWordState {
            val menu = SuggestionPolicy.buildWordMenu(request, result)
            assertTrue(menu.any { it.kind == WordMenuItemKind.ADD_WORD })
            assertEquals(WordMenuItemKind.DISMISS, menu.last().kind)
            return UnknownWordState("tsl", menu)
        }
        val unknown = EngineResult(known = false)
        // No engine chips: the add chip sits centre next to the unknown-word indicator.
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(SuggestionChip("tsl", SuggestionKind.ADD_WORD)),
                SuggestionSlot.Empty,
            ),
            visibleStripSlots(SuggestionPolicy.buildChips(request, unknown), unknownState(unknown), true),
        )
        // One engine chip: the free right slot takes the add chip.
        val oneChip = EngineResult(corrections = corrections(correction("tal", 900)), known = false)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(SuggestionChip("tal", SuggestionKind.CORRECTION, 900)),
                SuggestionSlot.Chip(SuggestionChip("tsl", SuggestionKind.ADD_WORD)),
            ),
            visibleStripSlots(SuggestionPolicy.buildChips(request, oneChip), unknownState(oneChip), true),
        )
        // Two engine chips leave no free slot, even though buildChips still carries ADD_WORD.
        val twoChips = EngineResult(
            corrections = corrections(correction("tal", 900), correction("sal", 800)),
            known = false,
        )
        val twoBuilt = SuggestionPolicy.buildChips(request, twoChips)
        assertEquals(
            listOf(SuggestionChip("tal", SuggestionKind.CORRECTION, 900), SuggestionChip("sal", SuggestionKind.CORRECTION, 800), SuggestionChip("tsl", SuggestionKind.ADD_WORD)),
            twoBuilt,
        )
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(SuggestionChip("tal", SuggestionKind.CORRECTION, 900)),
                SuggestionSlot.Chip(SuggestionChip("sal", SuggestionKind.CORRECTION, 800)),
            ),
            visibleStripSlots(twoBuilt, unknownState(twoChips), true),
        )
        // Gating negatives drop both the strip add chip and the menu/unknown state.
        val editorFlagsNoPersonal = EditorFlags(noPersonalizedLearning = true)
        val editorFlagsNoSuggestions = EditorFlags(noSuggestions = true)
        val gated = listOf(
            SuggestionPolicy.buildChips(request, unknown, flags = editorFlagsNoSuggestions) to
                SuggestionPolicy.buildWordMenu(request, unknown, flags = editorFlagsNoSuggestions),
            SuggestionPolicy.buildChips(request, unknown, flags = editorFlagsNoPersonal) to
                SuggestionPolicy.buildWordMenu(request, unknown, flags = editorFlagsNoPersonal),
            SuggestionPolicy.buildChips(request, unknown, suggestionsEnabled = false) to
                SuggestionPolicy.buildWordMenu(request, unknown, suggestionsEnabled = false),
            SuggestionPolicy.buildChips(request, unknown, allowAddWord = false) to
                SuggestionPolicy.buildWordMenu(request, unknown, allowAddWord = false),
            SuggestionPolicy.buildChips(request, unknown, EditorFlags.from(
                EditorFlags.FLAG_NO_SUGGESTIONS,
                0,
            )) to SuggestionPolicy.buildWordMenu(
                request,
                unknown,
                EditorFlags.from(EditorFlags.FLAG_NO_SUGGESTIONS, 0),
            ),
        )
        for ((chips, menu) in gated) {
            assertTrue(chips.none { it.kind == SuggestionKind.ADD_WORD })
            assertTrue(menu.isEmpty())
            val state = if (menu.isEmpty()) null else UnknownWordState("tsl", menu)
            val slots = visibleStripSlots(chips, state, true)
            assertTrue(slots.none { it is SuggestionSlot.Chip && it.chip.kind == SuggestionKind.ADD_WORD })
        }
    }

    @Test
    fun unknownWordIndicatorStaysOnlyForMenuAddableWordsEvenWithFullStrip() {
        val request = SuggestionRequest.ForWord("tsl", true)
        // Full strip: two engine chips plus ADD make three chips, so the strip keeps the
        // unknown-word indicator and hides ADD_WORD while the menu still offers adding.
        val fullResult = EngineResult(
            corrections = corrections(correction("tal", 900), correction("sal", 800)),
            known = false,
        )
        val fullChips = SuggestionPolicy.buildChips(request, fullResult)
        assertEquals(
            listOf(
                SuggestionChip("tal", SuggestionKind.CORRECTION, 900),
                SuggestionChip("sal", SuggestionKind.CORRECTION, 800),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            fullChips,
        )
        val fullMenu = SuggestionPolicy.buildWordMenu(request, fullResult)
        assertTrue(fullMenu.any { it.kind == WordMenuItemKind.ADD_WORD && it.text == "tsl" })
        val fullSlots = visibleStripSlots(fullChips, UnknownWordState("tsl", fullMenu), true)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(fullChips[0]),
                SuggestionSlot.Chip(fullChips[1]),
            ),
            fullSlots,
        )
        assertTrue(fullSlots.none { it is SuggestionSlot.Chip && it.chip.kind == SuggestionKind.ADD_WORD })
        // Non-full strip keeps the existing ADD_WORD chip next to the indicator.
        val oneResult = EngineResult(prefixes = prefixes("tslx"), known = false)
        val oneChips = SuggestionPolicy.buildChips(request, oneResult)
        val oneMenu = SuggestionPolicy.buildWordMenu(request, oneResult)
        assertTrue(oneMenu.any { it.kind == WordMenuItemKind.ADD_WORD })
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(oneChips[0]),
                SuggestionSlot.Chip(oneChips[1]),
            ),
            visibleStripSlots(oneChips, UnknownWordState("tsl", oneMenu), true),
        )
        // Known word: empty menu, no unknown state and no indicator slot.
        val knownResult = fullResult.copy(known = true)
        assertTrue(SuggestionPolicy.buildWordMenu(request, knownResult).isEmpty())
        assertTrue(
            visibleStripSlots(SuggestionPolicy.buildChips(request, knownResult), null, true)
                .none { it is SuggestionSlot.UnknownWord },
        )
        // Non-addable unknowns share the ADD_WORD/menu gating, so neither menu nor indicator:
        // one scalar, invalid token and known word.
        val notAddable = listOf(
            SuggestionRequest.ForWord("x", true) to EngineResult(known = false),
            SuggestionRequest.ForWord("ts1", true) to EngineResult(known = false),
            request to EngineResult(known = true),
        )
        for ((req, result) in notAddable) {
            assertTrue(SuggestionPolicy.buildWordMenu(req, result).isEmpty())
            assertTrue(SuggestionPolicy.buildChips(req, result).none { it.kind == SuggestionKind.ADD_WORD })
        }
        // Same gating for flags, disabled suggestions, missing pack and incomplete results.
        val gatedMenus = listOf(
            SuggestionPolicy.buildWordMenu(request, EngineResult(known = false), EditorFlags(noPersonalizedLearning = true)),
            SuggestionPolicy.buildWordMenu(request, EngineResult(known = false), EditorFlags(noSuggestions = true)),
            SuggestionPolicy.buildWordMenu(request, EngineResult(known = false), suggestionsEnabled = false),
            SuggestionPolicy.buildWordMenu(request, EngineResult(known = false), allowAddWord = false),
            SuggestionPolicy.buildWordMenu(SuggestionRequest.ForWord("tsl", false), EngineResult(known = false)),
            SuggestionPolicy.buildWordMenu(request, EngineResult(known = false, complete = false)),
        )
        for (menu in gatedMenus) assertTrue(menu.isEmpty())
    }

    @Test
    fun shortContextualCorrectionPairsWithAddWordChip() {
        val request = SuggestionRequest.ForWord("tsl", true, "que", "Hola")
        val correctionResult = EngineResult(
            corrections = corrections(correction("tal", 900, auto = false)),
            known = false,
        )
        val chips = SuggestionPolicy.buildChips(request, correctionResult)
        assertEquals(
            listOf(
                SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertEquals(listOf(null, chips[0], chips[1]), SuggestionPolicy.placeInSlots(chips))
        assertEquals("+ A\u00f1adir \u00abtsl\u00bb", SuggestionPolicy.chipLabel(chips[1]))

        // Known words keep the correction but do not offer adding the word.
        assertEquals(
            listOf(SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false)),
            SuggestionPolicy.buildChips(request, correctionResult.copy(known = true)),
        )
        // Three engine chips fill the strip; ADD never displaces them.
        val threeChips = EngineResult(
            corrections = corrections(
                correction("tal", 900),
                correction("sal", 800),
                correction("mal", 700),
            ),
            known = false,
        )
        val full = SuggestionPolicy.buildChips(request, threeChips)
        assertEquals(listOf("tal", "sal", "mal"), full.map { it.text })
        assertTrue(full.none { it.kind == SuggestionKind.ADD_WORD })
        // Without C/S/P an unknown word leaves only ADD.
        assertEquals(
            listOf(SuggestionChip("tsl", SuggestionKind.ADD_WORD)),
            SuggestionPolicy.buildChips(request, EngineResult(known = false)),
        )
        // A prefix P does not suppress ADD.
        assertEquals(
            listOf(
                SuggestionChip("tslx", SuggestionKind.PREFIX),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(
                request,
                EngineResult(prefixes = prefixes("tslx"), known = false),
            ),
        )
        // Gating: suggestions off or noSuggestions drop the request; noPersonalizedLearning
        // keeps static corrections but hides ADD.
        val context = TextContext("tsl", "Hola", "que")
        assertEquals(request, SuggestionPolicy.plan(context, EditorFlags()))
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(context, EditorFlags(noSuggestions = true)),
        )
        assertEquals(
            SuggestionRequest.None,
            SuggestionPolicy.plan(context, EditorFlags(), suggestionsEnabled = false),
        )
        assertEquals(
            listOf(SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false)),
            SuggestionPolicy.buildChips(
                request,
                correctionResult,
                EditorFlags(noPersonalizedLearning = true),
            ),
        )
    }

    @Test
    fun addWordChipLabelCommitTextAndTapDecisionAreAddSpecific() {
        val chip = SuggestionChip("Xkopr", SuggestionKind.ADD_WORD)
        assertEquals("+ A\u00f1adir \u00abXkopr\u00bb", SuggestionPolicy.chipLabel(chip))
        assertEquals("+ Añadir «Xkopr»", SuggestionPolicy.chipLabel(chip))
        assertEquals("Xkopr", SuggestionPolicy.commitTextForChip(chip))
        assertEquals("hola ", SuggestionPolicy.commitTextForChip(SuggestionChip("hola", SuggestionKind.PREFIX)))
        assertEquals("canción", SuggestionPolicy.chipLabel(SuggestionChip("canción", SuggestionKind.CORRECTION)))
        val requests = listOf(
            SuggestionRequest.ForWord("Xkopr", true),
            SuggestionRequest.ForNextWord("hola", "mundo"),
            SuggestionRequest.None,
        )
        for (request in requests) {
            for (compositionActive in listOf(false, true)) {
                for (selection in listOf(false, true)) {
                    for (cursorAtWordEnd in listOf(false, true)) {
                        assertEquals(
                            "request=$request composition=$compositionActive selection=$selection cursor=$cursorAtWordEnd",
                            ChipTapDecision.Ignore,
                            ChipCommit.decide(
                                request = request,
                                chip = chip,
                                compositionActive = compositionActive,
                                hasSelection = selection,
                                cursorAtWordEnd = cursorAtWordEnd,
                            ),
                        )
                    }
                }
            }
        }
    }

    @Test
    fun engineChipsKeepFullLimitAndAddWordFillsOnlyFreeSlots() {
        val request = SuggestionRequest.ForWord("Xkopr", true)
        // 3 engine chips: all kept, ADD never displaces any of them.
        val threeCorrections = EngineResult(
            corrections = corrections(
                correction("cor1", 30),
                correction("cor2", 20),
                correction("cor3", 10),
            ),
        )
        assertEquals(
            listOf(
                SuggestionChip("cor1", SuggestionKind.CORRECTION, 30, false),
                SuggestionChip("cor2", SuggestionKind.CORRECTION, 20, false),
                SuggestionChip("cor3", SuggestionKind.CORRECTION, 10, false),
            ),
            SuggestionPolicy.buildChips(request, threeCorrections),
        )

        // 2 C + S: the split keeps its reserved slot and ADD has no room.
        val twoCorrectionsPlusSplit = EngineResult(
            corrections = corrections(correction("cor1", 30), correction("cor2", 20)),
            splits = listOf(split("xo pr", 10)),
        )
        assertEquals(
            listOf(
                SuggestionChip("cor1", SuggestionKind.CORRECTION, 30, false),
                SuggestionChip("cor2", SuggestionKind.CORRECTION, 20, false),
                SuggestionChip("xo pr", SuggestionKind.SPLIT, 10, false),
            ),
            SuggestionPolicy.buildChips(request, twoCorrectionsPlusSplit),
        )

        // 1 C + S: two engine chips leave the third slot for ADD.
        val oneCorrectionPlusSplit = EngineResult(
            corrections = corrections(correction("cor1", 30)),
            splits = listOf(split("xo pr", 10)),
        )
        assertEquals(
            listOf(
                SuggestionChip("cor1", SuggestionKind.CORRECTION, 30, false),
                SuggestionChip("xo pr", SuggestionKind.SPLIT, 10, false),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(request, oneCorrectionPlusSplit),
        )

        // 2 C chips keep both and ADD takes the third slot.
        assertEquals(
            listOf(
                SuggestionChip("cor1", SuggestionKind.CORRECTION, 30, false),
                SuggestionChip("cor2", SuggestionKind.CORRECTION, 20, false),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(
                request,
                EngineResult(corrections = corrections(correction("cor1", 30), correction("cor2", 20))),
            ),
        )

        // Split alone plus ADD for the typo: both visible in the three-slot strip.
        val splitOnly = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("Holanque", true),
            EngineResult(splits = listOf(split("Hola que", 10))),
        )
        assertEquals(
            listOf(
                SuggestionChip("Hola que", SuggestionKind.SPLIT, 10, false),
                SuggestionChip("Holanque", SuggestionKind.ADD_WORD),
            ),
            splitOnly,
        )
        assertEquals(
            listOf(null, splitOnly[0], splitOnly[1]),
            SuggestionPolicy.placeInSlots(splitOnly),
        )

        // ADD never duplicates a visible chip that already shows the typed word.
        assertEquals(
            listOf(SuggestionChip("holamundo", SuggestionKind.SPLIT, 5, false)),
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("holamundo", true),
                EngineResult(splits = listOf(split("holamundo", 5))),
            ),
        )

        // Known words never get ADD and the normal chips keep the full limit and order.
        assertEquals(
            listOf("a", "b", "c"),
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("holamundo", true),
                EngineResult(
                    corrections = corrections(correction("a", 3), correction("b", 2), correction("c", 1)),
                    known = true,
                ),
            ).map { it.text },
        )
    }

    @Test
    fun addWordChipCoexistsWithPrefixesWhileASlotIsFree() {
        val request = SuggestionRequest.ForWord("Xkopr", true)
        assertEquals(
            listOf(
                SuggestionChip("Xkoprx", SuggestionKind.PREFIX),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(request, EngineResult(prefixes = prefixes("Xkoprx"))),
        )
        assertEquals(
            listOf(
                SuggestionChip("Xkoprx", SuggestionKind.PREFIX),
                SuggestionChip("Xkopry", SuggestionKind.PREFIX),
                SuggestionChip("Xkopr", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(request, EngineResult(prefixes = prefixes("Xkoprx", "Xkopry"))),
        )
        assertEquals(
            listOf("p1", "p2", "p3"),
            SuggestionPolicy.buildChips(
                request,
                EngineResult(prefixes = prefixes("p1", "p2", "p3")),
            ).map { it.text },
        )
    }

    @Test
    fun placeInSlotsPutsMostLikelyCentreAndNewWordsRight() {
        val n1 = SuggestionChip("next1", SuggestionKind.NEXT_WORD)
        val n2 = SuggestionChip("next2", SuggestionKind.NEXT_WORD)
        val n3 = SuggestionChip("next3", SuggestionKind.NEXT_WORD)
        assertEquals(listOf(n3, n1, n2), SuggestionPolicy.placeInSlots(listOf(n1, n2, n3)))

        val c1 = SuggestionChip("cor1", SuggestionKind.CORRECTION)
        val c2 = SuggestionChip("cor2", SuggestionKind.CORRECTION)
        val c3 = SuggestionChip("cor3", SuggestionKind.CORRECTION)
        assertEquals(listOf(c2, c1, c3), SuggestionPolicy.placeInSlots(listOf(c1, c2, c3)))
        assertEquals(listOf(c2, c1, null), SuggestionPolicy.placeInSlots(listOf(c1, c2)))
        assertEquals(listOf(null, n1, n2), SuggestionPolicy.placeInSlots(listOf(n1, n2)))
    }

    @Test
    fun placeInSlotsKeepsAddWordAndDropsNextWordFromMixedKinds() {
        val c1 = SuggestionChip("cor1", SuggestionKind.CORRECTION)
        val add = SuggestionChip("nueva", SuggestionKind.ADD_WORD)
        assertEquals(listOf(null, c1, add), SuggestionPolicy.placeInSlots(listOf(c1, add)))
        assertEquals(listOf(null, add, null), SuggestionPolicy.placeInSlots(listOf(add)))
        assertEquals(listOf(null, c1, null), SuggestionPolicy.placeInSlots(listOf(c1)))

        val splitChip = SuggestionChip("xo pr", SuggestionKind.SPLIT)
        val prefix = SuggestionChip("holanda", SuggestionKind.PREFIX)
        val next = SuggestionChip("hola", SuggestionKind.NEXT_WORD)
        // Mixed modes keep the word chips only; the next-word prediction is dropped.
        assertEquals(
            listOf(splitChip, prefix, null),
            SuggestionPolicy.placeInSlots(listOf(prefix, splitChip, next)),
        )
        // Adding a prefix turns the list mixed: the next-word chip is dropped too.
        assertEquals(
            listOf(null, prefix, null),
            SuggestionPolicy.placeInSlots(listOf(prefix, next)),
        )
        // Pure next-word lists keep their slots untouched.
        val next2 = SuggestionChip("otra", SuggestionKind.NEXT_WORD)
        assertEquals(
            listOf(null, next, next2),
            SuggestionPolicy.placeInSlots(listOf(next, next2)),
        )
        // Centre keeps the first chip whatever its kind; ADD prefers the right slot.
        val addFirst = SuggestionChip("hola", SuggestionKind.ADD_WORD)
        assertEquals(
            listOf(c1, addFirst, null),
            SuggestionPolicy.placeInSlots(listOf(addFirst, c1)),
        )
    }

    @Test
    fun placeInSlotsIgnoresExtrasAndDoesNotMutateInput() {
        val chips = listOf(
            SuggestionChip("a", SuggestionKind.CORRECTION),
            SuggestionChip("b", SuggestionKind.NEXT_WORD),
            SuggestionChip("c", SuggestionKind.SPLIT),
            SuggestionChip("d", SuggestionKind.ADD_WORD),
        )
        val snapshot = chips.toList()
        // Mixed input drops the next-word chip; word chips fill the strip in order.
        assertEquals(
            listOf(chips[2], chips[0], chips[3]),
            SuggestionPolicy.placeInSlots(chips),
        )
        assertEquals(snapshot, chips)
        assertEquals(listOf(null, null, null), SuggestionPolicy.placeInSlots(emptyList()))
    }

    @Test
    fun relativeConfidenceFiltersLowScorePrefixesWithinKind() {
        val request = SuggestionRequest.ForWord("Xko", true)
        val belowFloor = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", 1000),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", 900),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoru", 40),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(listOf("Xkora", "Xkoro"), belowFloor.map { it.text })

        val atFloor = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", 1000),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", 100),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoru", 50),
                ),
            ),
            allowAddWord = false,
        )
        // 100 is exactly 10% of 1000 (100 * 10 >= 1000) and stays; 50 is dropped.
        assertEquals(listOf("Xkora", "Xkoro"), atFloor.map { it.text })
    }

    @Test
    fun relativeConfidenceLeavesZeroScaleAndKindTopUntouched() {
        val request = SuggestionRequest.ForWord("Xko", true)
        val zeroScores = SuggestionPolicy.buildChips(
            request,
            EngineResult(prefixes = prefixes("Xkora", "Xkoro", "Xkoru")),
            allowAddWord = false,
        )
        assertEquals(3, zeroScores.size)

        // With a scored top, zero-scored candidates fall below the floor; the top stays.
        val mixed = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", 900),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", 0),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoru", 0),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(listOf("Xkora"), mixed.map { it.text })
    }

    @Test
    fun relativeConfidenceKeepsRealCorrectionAndSplitScalesIntact() {
        val request = SuggestionRequest.ForWord("Xkorp", true)
        val corrections = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                corrections = listOf(
                    SuggestExItem(SuggestionKind.CORRECTION, "Xkorpa", 100_000_000_000_000L),
                    SuggestExItem(SuggestionKind.CORRECTION, "Xkorpe", 99_000_000_000_000L),
                    SuggestExItem(SuggestionKind.CORRECTION, "Xkorpi", 98_000_000_000_000L),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(
            listOf("Xkorpa", "Xkorpe", "Xkorpi"),
            corrections.map { it.text },
        )

        val splits = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                splits = listOf(
                    SuggestExItem(SuggestionKind.SPLIT, "Xkor pa", 1_000_000),
                    SuggestExItem(SuggestionKind.SPLIT, "Xkor pe", 990_000),
                    SuggestExItem(SuggestionKind.SPLIT, "Xkor pi", 960_000),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(
            listOf("Xkor pa", "Xkor pe", "Xkor pi"),
            splits.map { it.text },
        )
    }

    @Test
    fun relativeConfidenceDoesNotOverflowNearLongMaxValue() {
        val request = SuggestionRequest.ForWord("Xko", true)
        val mixed = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", Long.MAX_VALUE),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", Long.MAX_VALUE / 2),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoru", Long.MAX_VALUE / 20),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(listOf("Xkora", "Xkoro"), mixed.map { it.text })

        val tied = SuggestionPolicy.buildChips(
            request,
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", Long.MAX_VALUE),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", Long.MAX_VALUE),
                ),
            ),
            allowAddWord = false,
        )
        assertEquals(listOf("Xkora", "Xkoro"), tied.map { it.text })
    }

    @Test
    fun buildChipsKeepsModesSeparateForWordAndNextWordRequests() {
        val mixedResult = EngineResult(
            corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "Xkory", 900)),
            splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "Xko ry", 800)),
            prefixes = listOf(
                SuggestExItem(SuggestionKind.PREFIX, "Xkory", 700),
                SuggestExItem(SuggestionKind.PREFIX, "Xkorz", 650),
            ),
            nextWords = listOf(NextWord("Xsig"), NextWord("Xotra")),
        )
        val wordChips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("Xko", true),
            mixedResult,
            allowAddWord = false,
        )
        assertTrue(wordChips.isNotEmpty())
        assertTrue(wordChips.none { it.kind == SuggestionKind.NEXT_WORD })
        assertEquals(
            listOf(SuggestionKind.CORRECTION, SuggestionKind.SPLIT, SuggestionKind.PREFIX),
            wordChips.map { it.kind },
        )

        val nextChips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForNextWord("Xprev", "Xko"),
            mixedResult,
            allowAddWord = false,
        )
        assertTrue(nextChips.isNotEmpty())
        assertTrue(nextChips.all { it.kind == SuggestionKind.NEXT_WORD })
        assertEquals(listOf("Xsig", "Xotra"), nextChips.map { it.text })
    }

    @Test
    fun relativeConfidenceLeavesEchoOutOfPrefixTopAndAddWordUsesRealSlot() {
        val chips = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("Xko", true),
            EngineResult(
                prefixes = listOf(
                    SuggestExItem(SuggestionKind.PREFIX, "Xko", 1_000_000_000_000_000L),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkora", 1000),
                    SuggestExItem(SuggestionKind.PREFIX, "Xkoro", 50),
                ),
            ),
        )
        // The typed-word echo cannot raise the PREFIX top; Xkoro stays below 10% of Xkora
        // and the freed slot is a real gap that ADD_WORD fills under its unchanged gate.
        assertEquals(
            listOf(
                SuggestionChip("Xkora", SuggestionKind.PREFIX, 1000),
                SuggestionChip("Xko", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
    }

    @Test
    fun placeInSlotsDropsNextWordWhenMixedWithWordChips() {
        val splitChip = SuggestionChip("Xko ra", SuggestionKind.SPLIT)
        val prefix = SuggestionChip("Xkorx", SuggestionKind.PREFIX)
        val next = SuggestionChip("Xsig", SuggestionKind.NEXT_WORD)
        assertEquals(
            listOf(prefix, splitChip, null),
            SuggestionPolicy.placeInSlots(listOf(next, splitChip, prefix)),
        )
    }

    @Test
    fun chipCommitRejectsMidWordStaleOverlongAndMismatchedReplacements() {
        val correction = SuggestionChip("hola2", SuggestionKind.CORRECTION)
        val prefix = SuggestionChip("holax", SuggestionKind.PREFIX)
        val next = SuggestionChip("sig", SuggestionKind.NEXT_WORD)

        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                prefix,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForNextWord("", "hola"),
                next,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                correction,
                compositionActive = true,
                hasSelection = false,
                cursorAtWordEnd = true,
                midWord = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.None,
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = false,
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(4, "hola2 "),
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(4, "hola2"),
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
                textAfterCursor = " ",
            ),
        )
        assertEquals(
            ChipTapDecision.Replace(4, "hola2"),
            ChipCommit.decide(
                SuggestionRequest.ForWord("hola", true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
                textAfterCursor = ",",
            ),
        )
        val longWord = "a".repeat(33)
        assertEquals(
            ChipTapDecision.Ignore,
            ChipCommit.decide(
                SuggestionRequest.ForWord(longWord, true),
                correction,
                compositionActive = false,
                hasSelection = false,
                cursorAtWordEnd = true,
                previousTextMatches = true,
            ),
        )
        assertTrue(ChipCommit.previousWordMatches("hola", "hola"))
        assertTrue(ChipCommit.previousWordMatches(" hola", "hola"))
        assertFalse(ChipCommit.previousWordMatches("xhola", "hola"))
        assertFalse(ChipCommit.previousWordMatches("holo", "hola"))
        assertFalse(ChipCommit.previousWordMatches(null, "hola"))
        assertFalse(ChipCommit.previousWordMatches("hola", ""))
    }

    @Test
    fun requestDeduperTracksCursorPositionBetweenIdenticalOccurrences() {
        val context = TextContext("hola", "", "")
        val request = SuggestionRequest.ForWord("hola", true)
        assertFalse(
            RequestDeduper.isDuplicate(
                request, request, context, context, sameEngine = true,
                position = 9, lastPosition = 4,
            ),
        )
        assertTrue(
            RequestDeduper.isDuplicate(
                request, request, context, context, sameEngine = true,
                position = 9, lastPosition = 9,
            ),
        )
    }

    @Test
    fun compositionSyncUsesExpectedCursorAndValidCandidateRegion() {
        assertTrue(
            CompositionSync.shouldResetOnSelection(
                "hola", 9, 9, "hola", expectedCursor = 4,
            ),
        )
        assertFalse(
            CompositionSync.shouldResetOnSelection(
                "hola", 4, 4, "hola", expectedCursor = 4,
            ),
        )
        assertTrue(
            CompositionSync.shouldResetOnSelection(
                "hola", 4, 4, "hola", 4, 9,
            ),
        )
        assertFalse(
            CompositionSync.shouldResetOnSelection(
                "hola", 4, 4, "hola", 0, 4, expectedCursor = 9,
            ),
        )
    }

    @Test
    fun compositionReconcileKeepsCoherentTextAndRespectsAuthoritativeHost() {
        assertEquals(
            SelectionReconcile.Keep(9, 9, 9),
            CompositionSync.reconcileSelection("hola", 9, 9, "hola", 9, 9, 9),
        )
        assertEquals(
            SelectionReconcile.Keep(9, 9, 9),
            CompositionSync.reconcileSelection("hola", 4, 4, "hola", 9, 9, 9),
        )
        assertEquals(
            SelectionReconcile.Keep(9, 9, 9),
            CompositionSync.reconcileSelection("hola", 0, 4, "hola", 9, 9, 9),
        )
        assertEquals(
            SelectionReconcile.Clear,
            CompositionSync.reconcileSelection("hola", 4, 4, "hola", 9, 4, 4),
        )
        assertEquals(
            SelectionReconcile.Clear,
            CompositionSync.reconcileSelection("hola", 0, 4, "hola", 9, 0, 4),
        )
        assertEquals(
            SelectionReconcile.Clear,
            CompositionSync.reconcileSelection("hola", 9, 9, "holo", 9, 9, 9),
        )
        assertEquals(
            SelectionReconcile.Keep(9, 9, 9),
            CompositionSync.reconcileSelection("hola", 4, 4, "hola", 9, null, null),
        )
        assertEquals(
            SelectionReconcile.Keep(9, 9, 9),
            CompositionSync.reconcileSelection("hola", 3, 3, "hola", 9, null, null),
        )
        assertEquals(
            SelectionReconcile.Clear,
            CompositionSync.reconcileSelection("hola", 0, 4, "hola", 9, null, null),
        )
        assertEquals(
            SelectionReconcile.Clear,
            CompositionSync.reconcileSelection("hola", 4, 4, "holo", 9, null, null),
        )
    }

    @Test
    fun planRejectsOverflowWordsAndParserDetectsMidWord() {
        val longWord = "a".repeat(33)
        val overflow = TextContextParser.parse(longWord)
        assertTrue(overflow.wordOverflow)
        assertEquals(TextContextParser.MAX_WORD_CHARS, overflow.currentWord.length)
        assertEquals(SuggestionRequest.None, SuggestionPolicy.plan(overflow, EditorFlags()))
        assertFalse(TextContextParser.parse("hola").wordOverflow)

        assertTrue(TextContextParser.isMidWord("la"))
        assertFalse(TextContextParser.isMidWord(" la"))
        assertFalse(TextContextParser.isMidWord(""))
        assertFalse(TextContextParser.isMidWord(null))
        val rules = PackRules.parse("""{"word_chars":"ab'"}""")
        assertTrue(TextContextParser.isMidWord("a", rules))
        assertTrue(TextContextParser.isMidWord("'", rules))
        assertFalse(TextContextParser.isMidWord("c", rules))
    }

    @Test
    fun wordMenuListsAllCandidatesDeduplicatedWithAddAndDismissRows() {
        val request = SuggestionRequest.ForWord("Xkopr", true)
        val result = EngineResult(
            corrections = corrections(
                correction("cor1", 50, auto = true),
                correction("cor2", 40),
                correction("cor3", 30),
                correction("cor4", 20),
                correction("cor5", 10),
            ),
            splits = listOf(split("cor1", 9), split("xo pr", 8)),
            prefixes = prefixes("pre1", "xo pr", "pre2"),
            known = false,
            complete = true,
        )
        val menu = SuggestionPolicy.buildWordMenu(request, result)
        assertEquals(
            listOf(
                WordMenuItem(
                    WordMenuItemKind.ADD_WORD,
                    "Xkopr",
                    "A\u00f1adir \u00abXkopr\u00bb al diccionario",
                ),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 50, true),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor2", "cor2", 40, false),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor3", "cor3", 30, false),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor4", "cor4", 20, false),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor5", "cor5", 10, false),
                WordMenuItem(WordMenuItemKind.SPLIT, "xo pr", "xo pr", 8, false),
                WordMenuItem(WordMenuItemKind.PREFIX, "pre1", "pre1", 0, false),
                WordMenuItem(WordMenuItemKind.PREFIX, "pre2", "pre2", 0, false),
                WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"),
            ),
            menu,
        )
        assertEquals("A\u00f1adir \u00abXkopr\u00bb al diccionario", SuggestionPolicy.wordMenuAddLabel("Xkopr"))
        assertEquals("Desistir", SuggestionPolicy.WORD_MENU_DISMISS_LABEL)
        // Candidate texts are unique in engine order C > S > P.
        val candidateTexts = menu
            .filter { it.kind != WordMenuItemKind.ADD_WORD && it.kind != WordMenuItemKind.DISMISS }
            .map { it.text }
        assertEquals(candidateTexts.distinct(), candidateTexts)

        // Chips keep their existing 3-slot limit and order; only the menu is complete.
        val chips = SuggestionPolicy.buildChips(request, result)
        assertEquals(
            listOf(
                SuggestionChip("cor1", SuggestionKind.CORRECTION, 50, true),
                SuggestionChip("cor2", SuggestionKind.CORRECTION, 40, false),
                SuggestionChip("xo pr", SuggestionKind.SPLIT, 8, false),
            ),
            chips,
        )
        // Three chips already fill the strip, yet the menu still offers adding the word.
        assertEquals(3, chips.size)
        assertTrue(chips.none { it.kind == SuggestionKind.ADD_WORD })
        assertTrue(menu.any { it.kind == WordMenuItemKind.ADD_WORD })
    }

    @Test
    fun wordMenuGatingAndEligibilityMatrix() {
        val request = SuggestionRequest.ForWord("tsl", true)
        assertTrue(SuggestionPolicy.buildWordMenu(request, EngineResult()).isNotEmpty())
        // Known, incomplete, wantCorrections off, next-word and None never produce a menu.
        assertTrue(SuggestionPolicy.buildWordMenu(request, EngineResult(known = true)).isEmpty())
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                request,
                EngineResult(complete = false, known = false),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                SuggestionRequest.ForWord("tsl", false),
                EngineResult(),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                SuggestionRequest.ForNextWord("hola", "tsl"),
                EngineResult(nextWords = listOf(NextWord("muy"))),
            ).isEmpty(),
        )
        assertTrue(SuggestionPolicy.buildWordMenu(SuggestionRequest.None, EngineResult()).isEmpty())
        // Length and validity: one scalar, over 32 scalars, whitespace.
        assertTrue(
            SuggestionPolicy.buildWordMenu(SuggestionRequest.ForWord("x", true), EngineResult()).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                SuggestionRequest.ForWord("a".repeat(33), true),
                EngineResult(),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                SuggestionRequest.ForWord("xo pr", true),
                EngineResult(),
            ).isEmpty(),
        )
        // Gating mirrors ADD_WORD: suggestions off, restricted flags, no add permission.
        assertTrue(
            SuggestionPolicy.buildWordMenu(request, EngineResult(), suggestionsEnabled = false).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(request, EngineResult(), allowAddWord = false).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                request,
                EngineResult(),
                flags = EditorFlags(noSuggestions = true),
            ).isEmpty(),
        )
        assertTrue(
            SuggestionPolicy.buildWordMenu(
                request,
                EngineResult(),
                flags = EditorFlags(noPersonalizedLearning = true),
            ).isEmpty(),
        )
        val classText = 0x00000001
        for (inputType in listOf(
            classText or 0x00000080, // password
            classText or 0x00000020, // email address
            classText or 0x00000010, // URI
        )) {
            assertTrue(
                SuggestionPolicy.buildWordMenu(
                    request,
                    EngineResult(),
                    flags = EditorFlags.from(0, inputType),
                ).isEmpty(),
            )
        }
    }

    @Test
    fun wordMenuSkipsPrefixEqualToTypedWord() {
        val request = SuggestionRequest.ForWord("Xkopr", true)
        val result = EngineResult(
            corrections = corrections(correction("cor1", 50)),
            splits = listOf(split("xo pr", 8)),
            prefixes = prefixes("Xkopr", "XkoprPlus", "xkopr", "pre1", "cor1"),
            known = false,
            complete = true,
        )
        val menu = SuggestionPolicy.buildWordMenu(request, result)
        val prefixRows = menu.filter { it.kind == WordMenuItemKind.PREFIX }.map { it.text }
        assertEquals(listOf("XkoprPlus", "xkopr", "pre1"), prefixRows)
        assertTrue(
            menu.none { it.kind == WordMenuItemKind.PREFIX && it.text == request.word },
        )
        // The rest of the rows, order, dedupe and labels stay intact.
        assertEquals(
            listOf(
                WordMenuItem(
                    WordMenuItemKind.ADD_WORD,
                    "Xkopr",
                    "A\u00f1adir \u00abXkopr\u00bb al diccionario",
                ),
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 50, false),
                WordMenuItem(WordMenuItemKind.SPLIT, "xo pr", "xo pr", 8, false),
                WordMenuItem(WordMenuItemKind.PREFIX, "XkoprPlus", "XkoprPlus", 0, false),
                WordMenuItem(WordMenuItemKind.PREFIX, "xkopr", "xkopr", 0, false),
                WordMenuItem(WordMenuItemKind.PREFIX, "pre1", "pre1", 0, false),
                WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"),
            ),
            menu,
        )
        // Only the typed-word prefix row is dropped; add and dismiss rows remain.
        val onlyTyped = SuggestionPolicy.buildWordMenu(
            request,
            EngineResult(prefixes = prefixes("Xkopr"), known = false, complete = true),
        )
        assertEquals(
            listOf(WordMenuItemKind.ADD_WORD, WordMenuItemKind.DISMISS),
            onlyTyped.map { it.kind },
        )
        assertEquals("Xkopr", onlyTyped.first().text)
    }

    @Test
    fun confirmedWordTapSuffixBeforeBoundsWordAndLookbehind() {
        assertNull(ConfirmedWordTap.suffixBefore(null))
        assertNull(ConfirmedWordTap.suffixBefore("hola "))
        assertNull(ConfirmedWordTap.suffixBefore(""))
        assertEquals("Xko", ConfirmedWordTap.suffixBefore("XX Xko"))
        assertEquals("Xkopr", ConfirmedWordTap.suffixBefore(" prefijo Xkopr"))
        val maxWord = "a".repeat(32)
        assertEquals(maxWord, ConfirmedWordTap.suffixBefore(maxWord))
        assertNull(ConfirmedWordTap.suffixBefore("a".repeat(33)))
        assertNull(ConfirmedWordTap.suffixBefore("a".repeat(64)))
        assertNull(ConfirmedWordTap.suffixBefore("a".repeat(TextContextParser.LOOKBEHIND_CHARS)))
        assertEquals("b", ConfirmedWordTap.suffixBefore("a".repeat(63) + " b"))
        val prev2 = "a".repeat(TextContextParser.MAX_WORD_CHARS)
        val prev1 = "b".repeat(TextContextParser.MAX_WORD_CHARS)
        assertEquals(prev1, ConfirmedWordTap.suffixBefore("$prev2 $prev1"))
    }

    @Test
    fun confirmedWordTapMatchesMarkedFragmentCaseInsensitivePrefixOrSuffix() {
        val marked = listOf("Xkopr")
        assertTrue(ConfirmedWordTap.matchesMarkedFragment("xko", marked))
        assertTrue(ConfirmedWordTap.matchesMarkedFragment("OPR", marked))
        assertTrue(ConfirmedWordTap.matchesMarkedFragment("Xkopr", marked))
        assertFalse(ConfirmedWordTap.matchesMarkedFragment("Xz", marked))
        assertFalse(ConfirmedWordTap.matchesMarkedFragment("", marked))
        assertFalse(ConfirmedWordTap.matchesMarkedFragment("rXkopr", marked))
        assertFalse(ConfirmedWordTap.matchesMarkedFragment("Xkopr", emptyList()))
    }

    @Test
    fun confirmedWordTapAfterReadLimitCompletesMarkedWordPlusBoundary() {
        val marked = listOf("Xkopr")
        assertEquals(0, ConfirmedWordTap.afterReadLimit("Xz", marked))
        // +2 proves the boundary: not a word char, and not a hyphen glued to one.
        assertEquals(4, ConfirmedWordTap.afterReadLimit("Xko", marked))
        assertEquals(2, ConfirmedWordTap.afterReadLimit("Xkopr", marked))
        val longer = listOf("Xkopr", "XkoprLonger")
        assertEquals(10, ConfirmedWordTap.afterReadLimit("Xko", longer))
        assertEquals(8, ConfirmedWordTap.afterReadLimit("Xkopr", longer))
        assertEquals(66, ConfirmedWordTap.afterReadLimit("a", listOf("a".repeat(100))))
        // A hyphenated compound needs the character after the hyphen to prove its end.
        val compound = listOf("deep-research")
        assertEquals(0, ConfirmedWordTap.afterReadLimit("deep", listOf("otra")))
        assertEquals(10, ConfirmedWordTap.afterReadLimit("deep-", compound))
        assertEquals(2, ConfirmedWordTap.afterReadLimit("deep-research", compound))
    }

    @Test
    fun confirmedWordTapMatchFullWordRequiresExactWordAndBoundary() {
        val marked = listOf("Xkopr")
        assertEquals("Xkopr", ConfirmedWordTap.matchFullWord("Xko", "pr ", marked))
        assertNull(ConfirmedWordTap.matchFullWord("Xko", "prx ", marked))
        assertNull(ConfirmedWordTap.matchFullWord("Xko", "p", marked))
        assertNull(ConfirmedWordTap.matchFullWord("Xko", null, marked))
        assertNull(ConfirmedWordTap.matchFullWord("Xz", "kopr ", marked))
        assertEquals("aa", ConfirmedWordTap.matchFullWord("a", "a", listOf("aa")))
        assertEquals("XKOPR", ConfirmedWordTap.matchFullWord("XKOPR", "", marked))
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val compound = listOf("deep-research")
        assertEquals("deep-research", ConfirmedWordTap.matchFullWord("deep-", "research ", compound, es))
        // A hyphen glued to a following word char still continues the compound token.
        assertNull(ConfirmedWordTap.matchFullWord("deep-", "research-more ", compound, es))
        assertEquals("deep-research", ConfirmedWordTap.matchFullWord("deep-", "research", compound, es))
        assertNull(ConfirmedWordTap.matchFullWord("deep-", "research", listOf("deep-researchx"), es))
        val apostrophe = listOf("O'Connor")
        assertEquals("O'Connor", ConfirmedWordTap.matchFullWord("O'C", "onnor ", apostrophe, en))
        assertNull(ConfirmedWordTap.matchFullWord("O'C", "onnorx ", apostrophe, en))
        assertEquals("deep-research", ConfirmedWordTap.suffixBefore("hola deep-research", es))
        assertEquals("deep-research", ConfirmedWordTap.suffixBefore("hola deep-research", null))
        assertEquals("research", ConfirmedWordTap.suffixBefore("hola deep- research", null))
    }

    @Test
    fun textContextParserKeepsCompoundsWithPackRules() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        assertEquals("deep-research", TextContextParser.parse("deep-research", es).currentWord)
        assertEquals("a-b-c", TextContextParser.parse("a-b-c", es).currentWord)
        assertEquals("deep-research", TextContextParser.parse("hola deep-research", es).currentWord)
        assertEquals(
            TextContext(currentWord = "", prevWord = "deep-research", lastWord = "deep"),
            TextContextParser.parse("hola deep-research deep ", es),
        )
        assertEquals(
            TextContext(currentWord = "deep-research", prevWord = "", lastWord = "hola"),
            TextContextParser.parse("hola deep-research", es),
        )
        val enApostrophe = TextContextParser.parse("O'Connor", en)
        assertEquals("O'Connor", enApostrophe.currentWord)
        // Without pack rules the apostrophe still splits and only internal hyphens join.
        assertEquals("Connor", TextContextParser.parse("O'Connor", null).currentWord)
        assertEquals("O", TextContextParser.parse("O'Connor", null).lastWord)
        assertEquals("deep-research", TextContextParser.parse("deep-research", null).currentWord)
        // Hyphen placement decides token membership.
        assertTrue(TextContextParser.isTokenCharAt("deep-research ", 4, es))
        assertTrue(TextContextParser.isTokenCharAt("deep-research", 4, null))
        assertFalse(TextContextParser.isTokenCharAt("-deep", 0, es))
        assertFalse(TextContextParser.isTokenCharAt("deep-", 4, es))
        assertFalse(TextContextParser.isTokenCharAt("deep--research", 4, es))
        assertFalse(TextContextParser.isTokenCharAt("deep--research", 5, es))
        assertFalse(TextContextParser.isTokenCharAt("2024-2025", 4, es))
        assertTrue(TextContextParser.isTokenContinuation("-research", 0, es))
        assertFalse(TextContextParser.isTokenContinuation("-", 0, es))
        assertFalse(TextContextParser.isTokenContinuation("- deep", 0, es))
        assertTrue(TextContextParser.isTokenContinuation("research", 0, es))
        assertTrue(TextContextParser.isTokenContinuation("O'Connor", 0, en))
        assertTrue(TextContextParser.isTokenContinuation("'Connor", 0, en))
        assertFalse(TextContextParser.isTokenContinuation("'Connor", 0, es))
        // Mid-word text after the caret continues the token: word char, or hyphen + word char.
        assertTrue(TextContextParser.isMidWord("research", es))
        assertTrue(TextContextParser.isMidWord("-research", es))
        assertFalse(TextContextParser.isMidWord("-", es))
        assertFalse(TextContextParser.isMidWord("- research", es))
        assertFalse(TextContextParser.isMidWord(" research", es))
        // Composition hyphen joins only after a word char.
        assertTrue(TextContextParser.joinsCompositionWithHyphen("deep", es))
        assertTrue(TextContextParser.joinsCompositionWithHyphen("deep", null))
        assertFalse(TextContextParser.joinsCompositionWithHyphen("", es))
        assertFalse(TextContextParser.joinsCompositionWithHyphen("deep-", es))
        assertFalse(TextContextParser.joinsCompositionWithHyphen("deep ", es))
        assertFalse(TextContextParser.joinsCompositionWithHyphen("hola.", es))
        assertTrue(TextContextParser.joinsCompositionWithHyphen("O'C", en))
        // The straight apostrophe is a word char under EN rules, so it also joins.
        assertTrue(TextContextParser.joinsCompositionWithHyphen("O'", en))
        assertFalse(TextContextParser.joinsCompositionWithHyphen("O'", es))
    }

    @Test
    fun buildChipsOffersAddWordOnlyForPackValidTokens() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val compoundRequest = SuggestionRequest.ForWord("deep-research", true)
        val compoundChips = SuggestionPolicy.buildChips(compoundRequest, EngineResult(), rules = es)
        assertEquals(
            listOf(SuggestionChip("deep-research", SuggestionKind.ADD_WORD)),
            compoundChips,
        )
        val esApostrophe = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("O'Connor", true),
            EngineResult(),
            rules = es,
        )
        assertEquals(emptyList<SuggestionChip>(), esApostrophe)
        val enApostrophe = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("O'Connor", true),
            EngineResult(),
            rules = en,
        )
        assertEquals(
            listOf(SuggestionChip("O'Connor", SuggestionKind.ADD_WORD)),
            enApostrophe,
        )
        assertEquals(
            emptyList<SuggestionChip>(),
            SuggestionPolicy.buildChips(SuggestionRequest.ForWord("O'Connor", true), EngineResult()),
        )
        assertEquals(
            emptyList<SuggestionChip>(),
            SuggestionPolicy.buildChips(
                SuggestionRequest.ForWord("deep--research", true),
                EngineResult(),
                rules = es,
            ),
        )
        val withPrefix = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("deep", true),
            EngineResult(prefixes = prefixes("deep-research")),
            rules = es,
        )
        assertEquals(
            listOf(
                SuggestionChip("deep-research", SuggestionKind.PREFIX),
                SuggestionChip("deep", SuggestionKind.ADD_WORD),
            ),
            withPrefix,
        )
    }

    @Test
    fun buildWordMenuAndWordSessionUsePackRules() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val apostrophe = SuggestionRequest.ForWord("O'Connor", true)
        assertEquals(
            emptyList<WordMenuItem>(),
            SuggestionPolicy.buildWordMenu(apostrophe, EngineResult(), rules = es),
        )
        val enMenu = SuggestionPolicy.buildWordMenu(apostrophe, EngineResult(), rules = en)
        assertEquals(
            listOf(
                WordMenuItem(WordMenuItemKind.ADD_WORD, "O'Connor", SuggestionPolicy.wordMenuAddLabel("O'Connor")),
                WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
            ),
            enMenu,
        )
        val compound = SuggestionRequest.ForWord("deep-research", true)
        assertEquals(
            listOf(
                WordMenuItem(
                    WordMenuItemKind.ADD_WORD,
                    "deep-research",
                    SuggestionPolicy.wordMenuAddLabel("deep-research"),
                ),
                WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
            ),
            SuggestionPolicy.buildWordMenu(compound, EngineResult(), rules = es),
        )

        val session = WordSession()
        session.appendLetter("O")
        session.appendLetter("'")
        session.appendLetter("C")
        session.appendLetter("o")
        session.appendLetter("n")
        session.appendLetter("n")
        session.appendLetter("o")
        session.appendLetter("r")
        val request = SuggestionRequest.ForWord("O'Connor", true)
        val token = session.requestFor(TextContext("O'Connor", "", "")).first
        val esChips = session.onResult(token, request, EngineResult(), rules = es)
        assertEquals(emptyList<SuggestionChip>(), esChips)
        assertNull(session.unknownWord)
        val enChips = session.onResult(token, request, EngineResult(), rules = en)
        assertEquals(
            listOf(SuggestionChip("O'Connor", SuggestionKind.ADD_WORD)),
            enChips,
        )
        assertEquals("O'Connor", session.unknownWord?.word)

        // A compound composition keeps its tokens and shows the menu/ADD chip.
        val compoundSession = WordSession()
        for (c in "deep-research") compoundSession.appendLetter(c.toString())
        val request2 = SuggestionRequest.ForWord("deep-research", true)
        val token2 = compoundSession.requestFor(TextContext("deep-research", "", "")).first
        val chips2 = compoundSession.onResult(token2, request2, EngineResult(), rules = es)
        assertEquals(listOf(SuggestionChip("deep-research", SuggestionKind.ADD_WORD)), chips2)
        assertEquals("deep-research", compoundSession.unknownWord?.word)
    }

    @Test
    fun extraKnownResultKeepsPrefixChipWithoutAddChipOrUnknownMenu() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val request = SuggestionRequest.ForWord("deploy", true)

        val knownElsewhere = EngineResult(
            prefixes = prefixes("deploying"),
            known = true,
            complete = true,
        )
        assertEquals(
            listOf(SuggestionChip("deploying", SuggestionKind.PREFIX)),
            SuggestionPolicy.buildChips(request, knownElsewhere, rules = es),
        )
        assertEquals(
            emptyList<WordMenuItem>(),
            SuggestionPolicy.buildWordMenu(request, knownElsewhere, rules = es),
        )

        val unknownEverywhere = EngineResult(
            prefixes = prefixes("deploying"),
            known = false,
            complete = true,
        )
        assertEquals(
            listOf(
                SuggestionChip("deploying", SuggestionKind.PREFIX),
                SuggestionChip("deploy", SuggestionKind.ADD_WORD),
            ),
            SuggestionPolicy.buildChips(request, unknownEverywhere, rules = es),
        )
        assertEquals(
            listOf(
                WordMenuItem(
                    WordMenuItemKind.ADD_WORD,
                    "deploy",
                    SuggestionPolicy.wordMenuAddLabel("deploy"),
                ),
                WordMenuItem(WordMenuItemKind.PREFIX, "deploying", "deploying"),
                WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
            ),
            SuggestionPolicy.buildWordMenu(request, unknownEverywhere, rules = es),
        )
    }
}
