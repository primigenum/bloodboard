package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class SuggestionPolicyTest {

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
    fun buildChipsHighlightsCorrectionThenUpToThreePrefixes() {
        val request = SuggestionRequest.ForWord("perrro", true)
        val result = EngineResult(
            prefixSuggestions = listOf("perrro", "perro", "perros", "perrito", "perrera", "perro"),
            correction = "perro",
        )
        val chips = SuggestionPolicy.buildChips(request, result)
        assertEquals(SuggestionKind.CORRECTION, chips[0].kind)
        assertEquals("perro", chips[0].text)
        val prefix = chips.drop(1)
        assertEquals(3, prefix.size)
        assertTrue(prefix.all { it.kind == SuggestionKind.PREFIX })
        assertEquals(listOf("perros", "perrito", "perrera"), prefix.map { it.text })
    }

    @Test
    fun buildChipsWithoutCorrectionOnlyPrefixesAndNextWords() {
        val prefixes = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixSuggestions = listOf("hola", "holanda", "hola", "hollar", "holgón")),
        )
        assertEquals(listOf("hola", "holanda", "hollar"), prefixes.map { it.text })
        assertTrue(prefixes.all { it.kind == SuggestionKind.PREFIX })

        val next = SuggestionPolicy.buildChips(
            SuggestionRequest.ForNextWord("son", "recomendaciones"),
            EngineResult(nextWords = listOf("muy", "los", "las", "muchas")),
        )
        assertEquals(listOf("muy", "los", "las"), next.map { it.text })
        assertTrue(next.all { it.kind == SuggestionKind.NEXT_WORD })
        assertTrue(SuggestionPolicy.buildChips(SuggestionRequest.None, EngineResult()).isEmpty())
    }

    @Test
    fun shouldApplyCorrectionRequiresValidWordAndNoSuppression() {
        val flags = EditorFlags()
        assertTrue(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", null, true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perrro", true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("pe", "perro", true, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", false, false, flags))
        assertFalse(SuggestionPolicy.shouldApplyCorrection("perrro", "perro", true, true, flags))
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
    fun wireDecoderParsesSuggestHeaderWithoutCorrection() {
        assertEquals(
            SuggestResult(prefixSuggestions = listOf("hola"), correction = null),
            WireDecoder.parseSuggest("=\nhola".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = listOf("hola", "hoy"), correction = null),
            WireDecoder.parseSuggest("=\nhola\nhoy".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = listOf("hola"), correction = null),
            WireDecoder.parseSuggest("=\nhola\n\nhola".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = emptyList(), correction = null),
            WireDecoder.parseSuggest("=\n".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = emptyList(), correction = null),
            WireDecoder.parseSuggest("=".toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun wireDecoderParsesSuggestCorrectionHeaderAndEmptyCandidates() {
        assertEquals(
            SuggestResult(prefixSuggestions = emptyList(), correction = "perro"),
            WireDecoder.parseSuggest("=perro\n".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = emptyList(), correction = "perro"),
            WireDecoder.parseSuggest("=perro".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = listOf("hola"), correction = "hoy"),
            WireDecoder.parseSuggest("=hoy\nhola".toByteArray(StandardCharsets.UTF_8)),
        )
        assertEquals(
            SuggestResult(prefixSuggestions = listOf("canción", "cancion"), correction = "canción"),
            WireDecoder.parseSuggest("=canción\ncanción\ncancion".toByteArray(StandardCharsets.UTF_8)),
        )
    }

    @Test
    fun wireDecoderRejectsMalformedSuggestWire() {
        assertEquals(SuggestResult(), WireDecoder.parseSuggest(null))
        assertEquals(SuggestResult(), WireDecoder.parseSuggest(ByteArray(0)))
        assertEquals(SuggestResult(), WireDecoder.parseSuggest("hola\nhola".toByteArray(StandardCharsets.UTF_8)))
        assertEquals(SuggestResult(), WireDecoder.parseSuggest(byteArrayOf(0xFF.toByte())))
        assertEquals(
            SuggestResult(),
            WireDecoder.parseSuggest("=hola\n".toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0xC0.toByte())),
        )
    }

    @Test
    fun chipCommitTextAppendsSpace() {
        assertEquals("hola ", SuggestionPolicy.commitTextForChip(SuggestionChip("hola", SuggestionKind.PREFIX)))
        assertEquals("perro ", SuggestionPolicy.commitTextForChip(SuggestionChip("perro", SuggestionKind.CORRECTION)))
        assertEquals("muy ", SuggestionPolicy.commitTextForChip(SuggestionChip("muy", SuggestionKind.NEXT_WORD)))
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
                EngineResult(prefixSuggestions = listOf("hola"), correction = "hoy"),
            ),
        )
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "est",
                EngineResult(prefixSuggestions = listOf("este", "esta", "estas"), correction = "es"),
            ),
        )
        assertNull(
            SuggestionPolicy.effectiveCorrection(
                "rar",
                EngineResult(prefixSuggestions = listOf("raras"), correction = "dar"),
            ),
        )
        assertEquals(
            "perro",
            SuggestionPolicy.effectiveCorrection(
                "perrro",
                EngineResult(prefixSuggestions = listOf("perro"), correction = "perro"),
            ),
        )
        assertEquals(
            "perro",
            SuggestionPolicy.effectiveCorrection("perrro", EngineResult(correction = "perro")),
        )
        assertEquals(
            "transcripciones",
            SuggestionPolicy.effectiveCorrection(
                "transcripcione",
                EngineResult(
                    prefixSuggestions = listOf("transcripciones"),
                    correction = "transcripciones",
                ),
            ),
        )
        assertEquals(
            "hola",
            SuggestionPolicy.effectiveCorrection(
                "hol",
                EngineResult(prefixSuggestions = listOf("hola"), correction = "hola"),
            ),
        )
        assertNull(SuggestionPolicy.effectiveCorrection("perrro", EngineResult(correction = "perrro")))
        assertNull(SuggestionPolicy.effectiveCorrection("perrro", EngineResult()))
    }

    @Test
    fun buildChipsKeepsCompletionCorrectionAndSuppressesUnrelatedOnes() {
        val hol = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixSuggestions = listOf("hola"), correction = "hoy"),
        )
        assertEquals(listOf(SuggestionChip("hola", SuggestionKind.PREFIX)), hol)

        val est = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("est", true),
            EngineResult(prefixSuggestions = listOf("este", "esta", "estas"), correction = "es"),
        )
        assertEquals(listOf("este", "esta", "estas"), est.map { it.text })
        assertTrue(est.all { it.kind == SuggestionKind.PREFIX })

        val rar = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("rar", true),
            EngineResult(prefixSuggestions = listOf("raras"), correction = "dar"),
        )
        assertEquals(listOf(SuggestionChip("raras", SuggestionKind.PREFIX)), rar)

        // A correction that is also the prefix completion stays a correction chip.
        val exact = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("hol", true),
            EngineResult(prefixSuggestions = listOf("hola"), correction = "hola"),
        )
        assertEquals(listOf(SuggestionChip("hola", SuggestionKind.CORRECTION)), exact)

        val completion = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("transcripcione", true),
            EngineResult(prefixSuggestions = listOf("transcripciones"), correction = "transcripciones"),
        )
        assertEquals(listOf(SuggestionChip("transcripciones", SuggestionKind.CORRECTION)), completion)

        // Real typos keep the red correction chip.
        val typo = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("perrro", true),
            EngineResult(prefixSuggestions = listOf("perro"), correction = "perro"),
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
        for ((word, prefixes, expected) in cases) {
            val request = SuggestionRequest.ForWord(word, word.length >= SuggestionPolicy.MIN_AUTOCORRECT_LENGTH)
            val chips = SuggestionPolicy.buildChips(
                request,
                EngineResult(prefixSuggestions = prefixes, correction = null),
            )
            assertEquals(expected, chips.map { it.text })
            assertTrue(chips.all { it.kind == SuggestionKind.PREFIX })
        }

        // Duplicates and request.word are not removed when there is no effective correction.
        val duplicates = SuggestionPolicy.buildChips(
            SuggestionRequest.ForWord("van", true),
            EngineResult(prefixSuggestions = listOf("van", "van", "vano", "vanidad", "vanidoso")),
        )
        assertEquals(listOf("van", "vano", "vanidad"), duplicates.map { it.text })
    }
}
