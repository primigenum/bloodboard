package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Scripted ES corrections shared by the sentence flows. Entries mirror the core phrase
// checks in bloodboard-core eval/run_eval.blood and eval/report.md, plus the documented
// outputs for short contextual fixes (tsl, qe, mu, boy); the fake never invents a
// correction outside this table.
private val SCRIPTED_CORRECTIONS = mapOf(
    Triple("tsl", "que", "Hola") to "tal",
    Triple("Tsl", "que", "Hola") to "Tal",
    Triple("qe", "por", "entiendo") to "que",
    Triple("mu", "es", "eso") to "muy",
    Triple("boy", "me", "") to "voy",
    Triple("qeu", "Hola", "") to "que",
    Triple("qeu", "hola", "") to "que",
    Triple("cmo", "hola", "") to "como",
    Triple("perrro", "el", "") to "perro",
    Triple("tambein", "yo", "") to "también",
    Triple("tambein", "yo", "tal") to "también",
    Triple("quieor", "yo", "") to "quiero",
    Triple("mu", "es", "perro") to "muy",
    Triple("qiero", "también", "yo") to "quiero",
)

private class SentenceEditor : Editor {
    var text: String = ""
        private set
    var selStart: Int = 0
    var selEnd: Int = 0
    private var composingStart: Int = -1
    private var composingEnd: Int = -1

    private fun rangeStart(): Int = minOf(selStart, selEnd).coerceIn(0, text.length)
    private fun rangeEnd(): Int = maxOf(selStart, selEnd).coerceIn(0, text.length)

    private fun replaceRange(start: Int, end: Int, replacement: String) {
        text = text.substring(0, start) + replacement + text.substring(end)
    }

    fun select(start: Int, end: Int) {
        selStart = start.coerceIn(0, text.length)
        selEnd = end.coerceIn(0, text.length)
    }

    fun setCursor(position: Int) {
        selStart = position.coerceIn(0, text.length)
        selEnd = selStart
    }

    override fun textBeforeCursor(length: Int): String {
        val boundary = rangeStart()
        return text.substring(maxOf(0, boundary - length.coerceAtLeast(0)), boundary)
    }

    override fun textAfterCursor(length: Int): String {
        val boundary = rangeEnd()
        return text.substring(boundary, minOf(text.length, boundary + length.coerceAtLeast(0)))
    }

    override fun selectedText(): String? {
        val start = rangeStart()
        val end = rangeEnd()
        return if (start == end) null else text.substring(start, end)
    }

    override fun extractedSelection(): EditorExtract = EditorExtract(selStart, selEnd)

    override fun setComposingText(text: CharSequence): Boolean {
        val value = text.toString()
        val start: Int
        val end: Int
        if (composingStart >= 0 && composingEnd >= composingStart) {
            start = composingStart
            end = composingEnd
        } else if (selStart != selEnd) {
            start = rangeStart()
            end = rangeEnd()
        } else {
            start = selStart.coerceIn(0, this.text.length)
            end = start
        }
        replaceRange(start, end, value)
        composingStart = start
        composingEnd = start + value.length
        selStart = composingEnd
        selEnd = composingEnd
        return true
    }

    override fun setComposingRegion(start: Int, end: Int): Boolean {
        if (start < 0 || end < start || end > text.length) return false
        composingStart = start
        composingEnd = end
        return true
    }

    override fun finishComposingText(): Boolean {
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun commitText(text: CharSequence): Boolean {
        val plain = text.toString()
        if (composingStart >= 0 && composingEnd >= composingStart) {
            val start = composingStart
            val end = composingEnd
            replaceRange(start, end, plain)
            composingStart = -1
            composingEnd = -1
            val cursor = start + plain.length
            selStart = cursor
            selEnd = cursor
        } else if (selStart != selEnd) {
            val start = rangeStart()
            val end = rangeEnd()
            replaceRange(start, end, plain)
            val cursor = start + plain.length
            selStart = cursor
            selEnd = cursor
        } else {
            val cursor = selStart.coerceIn(0, this.text.length)
            replaceRange(cursor, cursor, plain)
            val next = cursor + plain.length
            selStart = next
            selEnd = next
        }
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor - beforeLength < 0) return false
        val start = cursor - beforeLength
        val end = minOf(text.length, cursor + afterLength)
        replaceRange(start, end, "")
        selStart = start
        selEnd = start
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        if (start < 0 || end < 0 || start > text.length || end > text.length) return false
        selStart = start
        selEnd = end
        return true
    }

    override fun sendDpad(steps: Int) {
        if (steps == 0) return
        var cursor = if (selStart != selEnd) {
            if (steps > 0) rangeEnd() else rangeStart()
        } else {
            selStart.coerceIn(0, text.length)
        }
        val direction = if (steps > 0) 1 else -1
        for (i in 0 until kotlin.math.abs(steps)) {
            cursor = (cursor + direction).coerceIn(0, text.length)
        }
        selStart = cursor
        selEnd = cursor
    }

    override fun sendDeleteKey() {
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor > 0 && selStart == selEnd) {
            replaceRange(cursor - 1, cursor, "")
            selStart = cursor - 1
            selEnd = selStart
        }
    }
}

private class ScriptedEngine(
    private val corrections: Map<Triple<String, String, String>, String>,
    private val unknownWords: Set<String> = emptySet(),
    private val prefixWords: Map<String, List<String>> = emptyMap(),
) : SuggestionEngine {
    override val ready: Boolean = true
    val requests = mutableListOf<SuggestionRequest>()

    override fun request(
        request: SuggestionRequest,
        onResult: (SuggestionRequest, EngineResult) -> Unit,
    ) {
        requests.add(request)
        onResult(request, resultFor(request))
    }

    private fun resultFor(request: SuggestionRequest): EngineResult = when (request) {
        is SuggestionRequest.ForWord -> {
            val corrected = corrections[Triple(request.word, request.prev, request.prev2)]
            val prefixes = prefixWords[request.word]
            when {
                corrected != null -> EngineResult(
                    corrections = listOf(
                        SuggestExItem(SuggestionKind.CORRECTION, corrected, 900, false),
                    ),
                    known = false,
                )
                request.word in unknownWords -> EngineResult(known = false)
                prefixes != null -> EngineResult(
                    prefixes = prefixes.map { SuggestExItem(SuggestionKind.PREFIX, it, 0, false) },
                    known = true,
                )
                else -> EngineResult(known = true)
            }
        }
        is SuggestionRequest.ForNextWord -> EngineResult()
        SuggestionRequest.None -> EngineResult()
    }
}

private class SentenceHarness(
    unknownWords: Set<String> = setOf("tsl"),
    prefixWords: Map<String, List<String>> = emptyMap(),
) {
    val editor = SentenceEditor()
    val engine = ScriptedEngine(
        SCRIPTED_CORRECTIONS,
        unknownWords = unknownWords,
        prefixWords = prefixWords,
    )
    val session = EditorSession(
        editor = editor,
        engineProvider = { engine },
        allowAddWord = { true },
        onChipsChanged = {},
    ).apply {
        resetField(EditorFlags())
        autocorrectEnabled = false
        suggestionsEnabled = true
    }

    fun typeLetters(word: String) {
        for (ch in word) session.commitLetter(ch.toString())
    }

    fun typePhrase(sentence: String) {
        val words = sentence.split(" ")
        for ((index, word) in words.withIndex()) {
            typeLetters(word)
            val correction = session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
            if (correction != null) {
                assertTrue(session.tapChip(correction) is ChipApplyOutcome.Inserted)
            } else if (index < words.lastIndex) {
                session.commitBoundary(" ")
            }
        }
    }
}

class SentenceTypingTest {

    @Test
    fun positiveSentencesCorrectEachTypoAndEndWithCursorAtEnd() {
        val cases = listOf(
            "Hola que tsl" to "Hola que tal ",
            "no entiendo por qe" to "no entiendo por que ",
            "eso es mu raro" to "eso es muy raro",
            "me boy a casa" to "me voy a casa",
            "Hola qeu tal" to "Hola que tal",
            "hola cmo estas" to "hola como estas",
            "el perrro es grande" to "el perro es grande",
            "yo tambein quiero" to "yo también quiero",
            "yo quieor comer" to "yo quiero comer",
            "el perrro es mu grande" to "el perro es muy grande",
            "hola qeu tal yo tambein qiero" to "hola que tal yo también quiero ",
            "Hola que Tsl" to "Hola que Tal ",
        )
        for ((input, expected) in cases) {
            val h = SentenceHarness()
            h.typePhrase(input)
            assertEquals("input=$input", expected, h.editor.text)
            assertEquals("input=$input", expected.length, h.editor.selStart)
            assertEquals("input=$input", expected.length, h.editor.selEnd)
            assertTrue("input=$input chips=${h.session.chips}", h.session.chips.isEmpty())
        }
    }

    @Test
    fun shortCorrectionRequestCarriesContextAndChipSlots() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")

        assertEquals(
            SuggestionRequest.ForWord("tsl", true, "que", "Hola"),
            h.engine.requests.last(),
        )
        val chips = h.session.chips
        assertEquals(
            listOf(
                SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertEquals(listOf(null, chips[0], chips[1]), SuggestionPolicy.placeInSlots(chips))
        assertEquals("Añadir chip label", "+ Añadir «tsl»", SuggestionPolicy.chipLabel(chips[1]))

        assertEquals(ChipApplyOutcome.Inserted("tal "), h.session.tapChip(chips[0]))
        assertEquals("Hola que tal ", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selEnd)
        assertTrue(h.session.chips.isEmpty())

        // The next typed word receives the corrected context as prev1/prev2.
        h.session.commitLetter("s")
        assertEquals(
            SuggestionRequest.ForWord("s", false, "tal", "que"),
            h.engine.requests.last(),
        )
    }

    @Test
    fun addWordChipTapDoesNotMutateTextOrCursor() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")
        val add = h.session.chips.first { it.kind == SuggestionKind.ADD_WORD }
        val textBefore = h.editor.text
        val cursorBefore = h.editor.selEnd
        val chipsBefore = h.session.chips

        assertEquals(ChipApplyOutcome.Ignored, h.session.tapChip(add))
        assertEquals(textBefore, h.editor.text)
        assertEquals(cursorBefore, h.editor.selEnd)
        assertEquals(chipsBefore, h.session.chips)
    }

    @Test
    fun knownWordPhraseHasNoCorrectionAndKeepsText() {
        val h = SentenceHarness()
        val words = listOf("hola", "si", "que", "tal")
        for ((index, word) in words.withIndex()) {
            h.typeLetters(word)
            assertTrue("word=$word", h.session.chips.isEmpty())
            if (index < words.lastIndex) h.session.commitBoundary(" ")
        }
        assertEquals("hola si que tal", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selStart)
        assertEquals(h.editor.text.length, h.editor.selEnd)
    }

    @Test
    fun contextlessTslOffersOnlyAddWordAndKeepsText() {
        val h = SentenceHarness()
        h.typeLetters("tsl")
        assertEquals(
            SuggestionRequest.ForWord("tsl", true, "", ""),
            h.engine.requests.last(),
        )
        assertEquals(
            listOf(SuggestionChip("tsl", SuggestionKind.ADD_WORD)),
            h.session.chips,
        )
        assertTrue(h.session.chips.none { it.kind == SuggestionKind.CORRECTION })
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tal")
        assertEquals("tsl que tal", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selEnd)
        assertTrue(h.session.chips.isEmpty())
    }

    @Test
    fun unknownWordShowsAddChipInFreeStripSlotAndKeepsMenu() {
        // No engine chips: UnknownWord + "Añadir" share the strip, menu keeps Add/Dismiss.
        val h = SentenceHarness()
        h.typeLetters("tsl")
        val state = h.session.unknownWord ?: error("unknown word expected")
        val add = h.session.chips.single { it.kind == SuggestionKind.ADD_WORD }
        assertEquals("+ A\u00f1adir \u00abtsl\u00bb", SuggestionPolicy.chipLabel(add))
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            visibleStripSlots(h.session.chips, state, true),
        )
        assertTrue(WordMenuInteraction.open(state, true).open)
        assertEquals(WordMenuItemKind.DISMISS, state.menu.last().kind)
        assertTrue(state.menu.any { it.kind == WordMenuItemKind.ADD_WORD })
        // The add chip never edits text from the session; the service runs the add flow.
        assertEquals(ChipApplyOutcome.Ignored, h.session.tapChip(add))
        assertEquals("tsl", h.editor.text)
        assertEquals("tsl", h.session.composition)

        // One engine chip: the correction keeps centre and ADD_WORD fills the right slot.
        val withCorrection = SentenceHarness()
        withCorrection.typeLetters("Hola")
        withCorrection.session.commitBoundary(" ")
        withCorrection.typeLetters("que")
        withCorrection.session.commitBoundary(" ")
        withCorrection.typeLetters("tsl")
        val correction = withCorrection.session.chips
            .single { it.kind == SuggestionKind.CORRECTION }
        val addRight = withCorrection.session.chips
            .single { it.kind == SuggestionKind.ADD_WORD }
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("tsl"),
                SuggestionSlot.Chip(correction),
                SuggestionSlot.Chip(addRight),
            ),
            visibleStripSlots(withCorrection.session.chips, withCorrection.session.unknownWord, true),
        )
        // The correction tap still wins and clears the strip.
        assertEquals(ChipApplyOutcome.Inserted("tal "), withCorrection.session.tapChip(correction))
        assertEquals("Hola que tal ", withCorrection.editor.text)
        assertTrue(withCorrection.session.chips.isEmpty())
    }

    @Test
    fun restrictedFieldsAndDisabledSuggestionsShowNoAddChip() {
        val flags = listOf(
            EditorFlags(noSuggestions = true),
            EditorFlags(noPersonalizedLearning = true),
            EditorFlags.from(0, 0x00000081), // TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_PASSWORD
            EditorFlags.from(0, 0x00000012), // TYPE_CLASS_NUMBER | TYPE_NUMBER_VARIATION_PASSWORD
        )
        for (flag in flags) {
            val h = SentenceHarness()
            h.session.resetField(flag)
            h.typeLetters("tsl")
            assertTrue("flags=$flag", h.session.unknownWord == null)
            assertTrue("flags=$flag", h.session.chips.none { it.kind == SuggestionKind.ADD_WORD })
            assertTrue(
                "flags=$flag",
                visibleStripSlots(h.session.chips, h.session.unknownWord, true)
                    .all { it == SuggestionSlot.Empty },
            )
        }
        val off = SentenceHarness()
        off.session.suggestionsEnabled = false
        off.typeLetters("tsl")
        assertTrue(off.session.unknownWord == null)
        assertTrue(off.session.chips.none { it.kind == SuggestionKind.ADD_WORD })
        assertTrue(
            visibleStripSlots(off.session.chips, null, false).all { it == SuggestionSlot.Empty },
        )
    }

    @Test
    fun cursorInsideWordClearsChipsAndReturningToEndCorrects() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")
        assertTrue(h.session.chips.any { it.kind == SuggestionKind.CORRECTION })

        h.session.moveCursor(-1)
        assertEquals(11, h.editor.selStart)
        assertEquals("Hola que tsl", h.editor.text)
        assertTrue(h.session.chips.isEmpty())

        h.session.moveCursor(1)
        assertEquals(12, h.editor.selEnd)
        assertEquals(
            SuggestionRequest.ForWord("tsl", true, "que", "Hola"),
            h.engine.requests.last(),
        )
        val correction = h.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        assertEquals(ChipApplyOutcome.Replaced("tal "), h.session.tapChip(correction))
        assertEquals("Hola que tal ", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selEnd)
        assertTrue(h.session.chips.isEmpty())
    }

    @Test
    fun selectionClearsChipsStaleChipIgnoredAndCollapseRefreshes() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")
        val stale = h.session.chips.first { it.kind == SuggestionKind.CORRECTION }

        h.editor.select(0, 4)
        h.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(h.session.chips.isEmpty())
        assertEquals(SuggestionRequest.None, h.session.currentRequest)
        assertEquals("Hola que tsl", h.editor.text)

        assertEquals(ChipApplyOutcome.Ignored, h.session.tapChip(stale))
        assertEquals("Hola que tsl", h.editor.text)
        assertEquals(0, h.editor.selStart)
        assertEquals(4, h.editor.selEnd)

        h.editor.setCursor(12)
        h.session.onUpdateSelection(12, 12, -1, -1)
        val chips = h.session.chips
        assertEquals(
            listOf(
                SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertEquals(ChipApplyOutcome.Replaced("tal "), h.session.tapChip(chips[0]))
        assertEquals("Hola que tal ", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selEnd)
        assertTrue(h.session.chips.isEmpty())
    }

    @Test
    fun backspaceAndRetypingRestoresCorrectionChips() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")
        assertTrue(h.session.chips.any { it.kind == SuggestionKind.CORRECTION })

        h.session.deleteBackward()
        assertEquals("ts", h.session.composition)
        assertEquals("Hola que ts", h.editor.text)
        assertTrue(h.session.chips.isEmpty())

        h.session.commitLetter("l")
        val chips = h.session.chips
        assertEquals(
            listOf(
                SuggestionChip("tal", SuggestionKind.CORRECTION, 900, false),
                SuggestionChip("tsl", SuggestionKind.ADD_WORD),
            ),
            chips,
        )
        assertEquals(ChipApplyOutcome.Inserted("tal "), h.session.tapChip(chips[0]))
        assertEquals("Hola que tal ", h.editor.text)
        assertEquals(h.editor.text.length, h.editor.selEnd)
        assertFalse(h.session.autocorrectSuppressed)
    }

    @Test
    fun wordKnownByAnotherPackShowsPrefixWithoutUnknownOrAddOrAutocorrect() {
        val h = SentenceHarness(prefixWords = mapOf("deploy" to listOf("deploying")))
        h.session.autocorrectEnabled = true
        h.typeLetters("deploy")

        assertNull(h.session.unknownWord)
        assertEquals(listOf(SuggestionChip("deploying", SuggestionKind.PREFIX)), h.session.chips)
        assertTrue(h.session.chips.none { it.kind == SuggestionKind.ADD_WORD })
        assertEquals(listOf(SuggestionSlot.Empty, SuggestionSlot.Chip(SuggestionChip("deploying", SuggestionKind.PREFIX)), SuggestionSlot.Empty), visibleStripSlots(h.session.chips, h.session.unknownWord, true))

        h.session.commitBoundary(" ")
        assertEquals("deploy ", h.editor.text)
        assertTrue(h.session.chips.isEmpty())
    }

    @Test
    fun wordUnknownInEveryPackStillShowsUnknownStateRedAndAddChip() {
        val h = SentenceHarness(unknownWords = setOf("zzqqx"))
        h.typeLetters("zzqqx")

        val state = h.session.unknownWord ?: error("unknown word expected")
        assertEquals("zzqqx", state.word)
        val add = h.session.chips.single { it.kind == SuggestionKind.ADD_WORD }
        assertEquals("+ A\u00f1adir \u00abzzqqx\u00bb", SuggestionPolicy.chipLabel(add))
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("zzqqx"),
                SuggestionSlot.Chip(add),
                SuggestionSlot.Empty,
            ),
            visibleStripSlots(h.session.chips, state, true),
        )
    }

    @Test
    fun attachedSignAfterInsertedCorrectionChipJoinsPredictedWord() {
        for (sign in listOf(",", ".", "?", "!")) {
            val h = SentenceHarness()
            h.typeLetters("Hola")
            h.session.commitBoundary(" ")
            h.typeLetters("que")
            h.session.commitBoundary(" ")
            h.typeLetters("tsl")
            val chip = h.session.chips.first { it.kind == SuggestionKind.CORRECTION }
            assertEquals(ChipApplyOutcome.Inserted("tal "), h.session.tapChip(chip))
            assertEquals("Hola que tal ", h.editor.text)
            val outcome = h.session.commitBoundary(sign)
            assertEquals("sign=$sign", "Hola que tal$sign", h.editor.text)
            assertEquals("sign=$sign", sign, outcome.committed)
            assertEquals("sign=$sign", "Hola que tal$sign".length, h.editor.selStart)
            assertEquals("sign=$sign", "Hola que tal$sign".length, h.editor.selEnd)
            assertTrue("sign=$sign", h.session.chips.isEmpty())
        }
    }

    @Test
    fun letterAfterAttachedPeriodContinuesWithFreshSentenceContext() {
        val h = SentenceHarness()
        h.typeLetters("Hola")
        h.session.commitBoundary(" ")
        h.typeLetters("que")
        h.session.commitBoundary(" ")
        h.typeLetters("tsl")
        val chip = h.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        h.session.tapChip(chip)
        h.session.commitBoundary(".")
        h.typeLetters("x")
        assertEquals("Hola que tal.x", h.editor.text)
        assertEquals(
            SuggestionRequest.ForWord("x", false, "", ""),
            h.engine.requests.last(),
        )
    }
}
