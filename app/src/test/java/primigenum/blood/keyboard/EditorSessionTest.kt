package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.abs

private fun defaultResult(request: SuggestionRequest): EngineResult = when (request) {
    is SuggestionRequest.ForWord -> EngineResult(
        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, request.word + "2", 900)),
    )
    is SuggestionRequest.ForNextWord -> EngineResult(nextWords = listOf("sig"))
    SuggestionRequest.None -> EngineResult()
}

private class FakeEditor(initialText: String = "", initialCursor: Int = initialText.length) : Editor {
    var text: String = initialText
    var selStart: Int = initialCursor.coerceIn(0, initialText.length)
    var selEnd: Int = selStart
    var composingStart: Int = -1
    var composingEnd: Int = -1
    var selectedTextNull: Boolean = false
    var extractedNull: Boolean = false
    var beforeNull: Boolean = false
    var afterNull: Boolean = false
    var beforeOversized: Boolean = false
    var setSelectionResult: Boolean = true
    var deleteResult: Boolean = true
    var commitResult: Boolean = true
    var setComposingResult: Boolean = true
    var setComposingRegionResult: Boolean = true
    val commitResults = mutableListOf<Boolean>()
    val commitCalls = mutableListOf<String>()
    val composingTextCalls = mutableListOf<CharSequence>()
    val deleteCalls = mutableListOf<Pair<Int, Int>>()
    val regionCalls = mutableListOf<Pair<Int, Int>>()
    val setSelectionCalls = mutableListOf<Pair<Int, Int>>()
    val dpadCalls = mutableListOf<Int>()
    var deleteKeyCalls: Int = 0
    var finishCalls: Int = 0
    var selectionCallback: ((Int, Int) -> Unit)? = null
    var callbackAfterDelete: Boolean = false
    var callbackAfterCommit: Boolean = false
    var keepComposingOnCommit: Boolean = false

    private fun rangeStart(): Int = minOf(selStart, selEnd).coerceIn(0, text.length)
    private fun rangeEnd(): Int = maxOf(selStart, selEnd).coerceIn(0, text.length)

    private fun replaceRange(start: Int, end: Int, replacement: String) {
        text = text.substring(0, start) + replacement + text.substring(end)
    }

    fun setCursor(position: Int) {
        selStart = position.coerceIn(0, text.length)
        selEnd = selStart
    }

    fun select(start: Int, end: Int) {
        selStart = start.coerceIn(0, text.length)
        selEnd = end.coerceIn(0, text.length)
    }

    override fun textBeforeCursor(length: Int): String? {
        if (beforeNull) return null
        if (beforeOversized) return "x".repeat(1_000_000)
        val boundary = rangeStart()
        val start = maxOf(0, boundary - length.coerceAtLeast(0))
        return text.substring(start, boundary)
    }

    override fun textAfterCursor(length: Int): String? {
        if (afterNull) return null
        val boundary = rangeEnd()
        val end = minOf(text.length, boundary + length.coerceAtLeast(0))
        return text.substring(boundary, end)
    }

    override fun selectedText(): String? {
        if (selectedTextNull) return null
        val start = rangeStart()
        val end = rangeEnd()
        return if (start == end) null else text.substring(start, end)
    }

    override fun extractedSelection(): EditorExtract? {
        if (extractedNull) return null
        return EditorExtract(selStart, selEnd)
    }

    override fun setComposingText(text: CharSequence): Boolean {
        composingTextCalls.add(text)
        if (!setComposingResult) return false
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
        regionCalls.add(start to end)
        if (!setComposingRegionResult) return false
        if (start < 0 || end < start || end > text.length) return false
        composingStart = start
        composingEnd = end
        return true
    }

    override fun finishComposingText(): Boolean {
        finishCalls++
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun commitText(text: String): Boolean {
        commitCalls.add(text)
        if (commitResults.isNotEmpty()) {
            if (!commitResults.removeAt(0)) return false
        } else if (!commitResult) {
            return false
        }
        if (composingStart >= 0 && composingEnd >= composingStart) {
            val start = composingStart
            val end = composingEnd
            replaceRange(start, end, text)
            if (keepComposingOnCommit) {
                composingStart = start
                composingEnd = start + text.length
            } else {
                composingStart = -1
                composingEnd = -1
            }
            val cursor = start + text.length
            selStart = cursor
            selEnd = cursor
        } else if (selStart != selEnd) {
            val start = rangeStart()
            val end = rangeEnd()
            replaceRange(start, end, text)
            val cursor = start + text.length
            selStart = cursor
            selEnd = cursor
        } else {
            val cursor = selStart.coerceIn(0, this.text.length)
            replaceRange(cursor, cursor, text)
            val next = cursor + text.length
            selStart = next
            selEnd = next
        }
        if (callbackAfterCommit) selectionCallback?.invoke(selStart, selEnd)
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        deleteCalls.add(beforeLength to afterLength)
        if (!deleteResult) return false
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor - beforeLength < 0) return false
        val start = cursor - beforeLength
        val end = minOf(text.length, cursor + afterLength)
        replaceRange(start, end, "")
        selStart = start
        selEnd = start
        composingStart = -1
        composingEnd = -1
        if (callbackAfterDelete) selectionCallback?.invoke(selStart, selEnd)
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        setSelectionCalls.add(start to end)
        if (!setSelectionResult) return false
        if (start < 0 || end < 0 || start > text.length || end > text.length) return false
        selStart = start
        selEnd = end
        return true
    }

    override fun sendDpad(steps: Int) {
        dpadCalls.add(steps)
        if (steps == 0) return
        var cursor = if (selStart != selEnd) {
            if (steps > 0) rangeEnd() else rangeStart()
        } else {
            selStart.coerceIn(0, text.length)
        }
        val direction = if (steps > 0) 1 else -1
        for (i in 0 until abs(steps)) {
            cursor = (cursor + direction).coerceIn(0, text.length)
        }
        selStart = cursor
        selEnd = cursor
    }

    override fun sendDeleteKey() {
        deleteKeyCalls++
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor > 0 && selStart == selEnd) {
            replaceRange(cursor - 1, cursor, "")
            selStart = cursor - 1
            selEnd = selStart
        }
    }
}

private class FakeEngine : SuggestionEngine {
    override var ready: Boolean = true
    var handle: (SuggestionRequest) -> EngineResult = { EngineResult() }
    val requests = mutableListOf<SuggestionRequest>()
    var autoRespond: Boolean = true
    private val pending = mutableListOf<Pair<SuggestionRequest, (SuggestionRequest, EngineResult) -> Unit>>()
    private var lastDelivered: Pair<SuggestionRequest, (SuggestionRequest, EngineResult) -> Unit>? = null

    override fun request(
        request: SuggestionRequest,
        onResult: (SuggestionRequest, EngineResult) -> Unit,
    ) {
        requests.add(request)
        if (autoRespond) {
            onResult(request, handle(request))
        } else {
            pending.add(request to onResult)
        }
    }

    fun deliverLatest(result: EngineResult): Boolean {
        val entry = pending.removeLastOrNull() ?: return false
        lastDelivered = entry
        entry.second(entry.first, result)
        return true
    }

    fun deliverOldest(result: EngineResult): Boolean {
        if (pending.isEmpty()) return false
        val entry = pending.removeAt(0)
        lastDelivered = entry
        entry.second(entry.first, result)
        return true
    }

    /** Replays the most recently delivered callback to model a duplicate result. */
    fun replayLast(result: EngineResult): Boolean {
        val entry = lastDelivered ?: return false
        entry.second(entry.first, result)
        return true
    }
}

private class Fixture(text: String = "", cursor: Int = text.length, addWord: Boolean = false) {
    val editor = FakeEditor(text, cursor)
    val engine = FakeEngine()
    var renderCount: Int = 0
    val session = EditorSession(
        editor = editor,
        engineProvider = { engine },
        allowAddWord = { addWord },
        onChipsChanged = { renderCount++ },
    ).apply {
        resetField(EditorFlags())
        autocorrectEnabled = false
        suggestionsEnabled = true
    }

    init {
        engine.handle = { request -> defaultResult(request) }
    }

    fun syncAndRequest() {
        session.syncSelection()
        session.requestSuggestions()
    }

    fun correctionChip(): SuggestionChip? =
        session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
}

private data class StyledComposition(
    val value: String,
    val underline: Boolean,
) : CharSequence {
    override val length: Int
        get() = value.length

    override fun get(index: Int): Char = value[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        StyledComposition(value.substring(startIndex, endIndex), underline)

    override fun toString(): String = value
}

private class StylingFixture(
    initialText: String = "",
    initialCursor: Int = initialText.length,
    addWord: Boolean = true,
    flags: EditorFlags = EditorFlags(),
    suggestionsEnabledFlag: Boolean = true,
    suggestionsSettingFlag: Boolean = true,
) {
    val editor = FakeEditor(initialText, initialCursor)
    val engine = FakeEngine()
    var renderCount: Int = 0
    var addWordAllowed: Boolean = addWord
    var suggestionsAllowed: Boolean = suggestionsSettingFlag
    val session = EditorSession(
        editor = editor,
        engineProvider = { engine },
        suggestionsSetting = { suggestionsAllowed },
        allowAddWord = { addWordAllowed },
        onChipsChanged = { renderCount++ },
        compositionStyler = { text, underline -> StyledComposition(text, underline) },
    ).apply {
        resetField(flags)
        autocorrectEnabled = false
        suggestionsEnabled = suggestionsEnabledFlag
    }

    init {
        engine.autoRespond = false
        engine.handle = { request -> defaultResult(request) }
    }

    fun type(text: String) {
        for (c in text) session.commitLetter(c.toString())
    }

    fun styledCalls(): List<StyledComposition> =
        editor.composingTextCalls.map { it as StyledComposition }
}

private fun prefixResult(request: SuggestionRequest, text: String): EngineResult =
    if (request is SuggestionRequest.ForWord) {
        EngineResult(
            prefixes = listOf(SuggestExItem(SuggestionKind.PREFIX, text, 0)),
            known = true,
        )
    } else {
        EngineResult()
    }

private fun prefixHarness(): Fixture {
    val f = Fixture()
    f.engine.handle = { request ->
        if (request is SuggestionRequest.ForWord && request.word == "deber") {
            prefixResult(request, "deberías")
        } else {
            defaultResult(request)
        }
    }
    return f
}

private fun nextWordHarness(): Fixture {
    val f = Fixture()
    f.engine.handle = { request ->
        if (request is SuggestionRequest.ForNextWord) {
            EngineResult(nextWords = listOf("que"))
        } else {
            defaultResult(request)
        }
    }
    for (c in "Hola") f.session.commitLetter(c.toString())
    f.session.commitBoundary(" ")
    return f
}

class EditorSessionTest {

    @Test
    fun selectionClearsChipsAndStaleChipTapDoesNotMutateText() {
        val f = Fixture("hola")
        f.syncAndRequest()
        val stale = f.correctionChip()
        assertNotNull(stale)
        assertTrue(f.session.chips.isNotEmpty())

        f.editor.select(0, 4)
        f.editor.selectedTextNull = true
        f.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(f.session.hasSelection(syncIfUnknown = false))
        assertTrue(f.session.chips.isEmpty())
        assertEquals(SuggestionRequest.None, f.session.currentRequest)
        assertEquals("", f.session.composition)
        assertTrue(f.renderCount > 0)

        val outcome = f.session.tapChip(stale!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("hola", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
    }

    @Test
    fun staleChipTapWithSelectionAndNullSelectedTextIsIgnored() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val stale = f.correctionChip()
        assertNotNull(stale)

        f.editor.select(0, 4)
        f.editor.selectedTextNull = true
        val outcome = f.session.tapChip(stale!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("hola", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.session.chips.isEmpty())
    }

    @Test
    fun selectionIsDetectedFromOffsetsWhenSelectedTextIsNull() {
        val f = Fixture("hola")
        f.editor.selectedTextNull = true
        f.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(f.session.hasSelection())
        assertTrue(f.session.hasSelection(syncIfUnknown = false))
        f.session.requestSuggestions()
        assertTrue(f.session.chips.isEmpty())
        assertEquals(0, f.engine.requests.size)
    }

    @Test
    fun startInputViewWithSelectionShowsNoChipsAndCollapseRequestsAgain() {
        val f = Fixture("hola")
        f.editor.select(0, 4)
        f.editor.selectedTextNull = true
        f.session.resetField(EditorFlags())
        f.session.syncSelection()
        f.session.requestSuggestions()
        assertTrue(f.session.chips.isEmpty())
        assertEquals(0, f.engine.requests.size)

        f.editor.setCursor(4)
        f.session.onUpdateSelection(4, 4, -1, -1)
        assertFalse(f.session.hasSelection(syncIfUnknown = false))
        assertEquals(1, f.engine.requests.size)
        assertNotNull(f.correctionChip())
    }

    @Test
    fun deleteWithSelectionDoesNotDeleteSingleCharacterWhenSelectedTextNull() {
        val f = Fixture("hola")
        f.editor.select(0, 4)
        f.editor.selectedTextNull = true
        f.editor.extractedNull = true
        f.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(f.session.hasSelection(syncIfUnknown = false))

        f.session.deleteBackward()
        assertEquals("", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(listOf(""), f.editor.commitCalls)
    }

    @Test
    fun lateEngineResultAfterSelectionIsDiscarded() {
        val f = Fixture("hola")
        f.engine.autoRespond = false
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)

        f.editor.select(0, 4)
        f.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(f.engine.deliverLatest(EngineResult(
            corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola2", 900)),
        )))
        assertTrue(f.session.chips.isEmpty())
    }

    @Test
    fun cursorMoveBetweenIdenticalOccurrencesRefreshesDespiteDedupe() {
        val f = Fixture("hola hola", 4)
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)
        assertNotNull(f.correctionChip())

        f.editor.setCursor(9)
        f.session.onUpdateSelection(9, 9, -1, -1)
        assertEquals(2, f.engine.requests.size)
        assertNotNull(f.correctionChip())

        f.editor.setCursor(4)
        f.session.syncSelection()
        f.session.requestSuggestions()
        assertEquals(3, f.engine.requests.size)
        assertNotNull(f.correctionChip())
    }

    @Test
    fun onCursorMoveSyncsRealSelectionInsteadOfStaleCache() {
        val f = Fixture("hola hola", 9)
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)
        assertEquals(9, f.session.selStart)

        // Host moved without an onUpdateSelection callback; cached offsets still say 9.
        f.editor.setCursor(8)
        f.session.moveCursor(1)
        assertEquals(9, f.editor.selStart)
        assertEquals(9, f.session.selStart)
        assertEquals(9, f.session.selEnd)
        assertEquals(2, f.engine.requests.size)
        assertTrue(f.editor.dpadCalls.isEmpty())
        assertNotNull(f.correctionChip())
    }

    @Test
    fun cursorMoveAcrossIdenticalOccurrencesRefreshesChips() {
        val f = Fixture("hola hola", 4)
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)
        f.session.moveCursor(5)
        assertEquals(9, f.editor.selStart)
        assertEquals(9, f.session.selStart)
        assertEquals(2, f.engine.requests.size)
        assertNotNull(f.correctionChip())
    }

    @Test
    fun dpadFallbackResyncsSelectionUpdatesCacheAndRequests() {
        val f = Fixture("hola hola", 9)
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)
        f.editor.setCursor(8)
        f.editor.setSelectionResult = false

        f.session.moveCursor(1)
        assertEquals(listOf(1), f.editor.dpadCalls)
        assertEquals(9, f.editor.selStart)
        assertEquals(9, f.session.selStart)
        assertEquals(2, f.engine.requests.size)
        assertTrue(f.session.chips.isNotEmpty())
    }

    @Test
    fun syncSelectionFailureResetsStaleCache() {
        val f = Fixture("hola", 4)
        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(4, f.session.selStart)
        f.editor.extractedNull = true
        f.editor.beforeNull = true
        assertFalse(f.session.syncSelection())
        assertEquals(-1, f.session.selStart)
        assertEquals(-1, f.session.selEnd)

        f.editor.beforeNull = false
        f.editor.beforeOversized = true
        assertFalse(f.session.syncSelection())
        assertEquals(-1, f.session.selStart)
        assertEquals(-1, f.session.selEnd)
    }

    @Test
    fun compositionResetWhenCursorJumpsToIdenticalOccurrence() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        f.session.commitBoundary(" ")
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("hola hola", f.editor.text)
        assertEquals("hola", f.session.composition)

        f.editor.setCursor(4)
        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals("", f.session.composition)
        assertTrue(f.editor.finishCalls > 0)
        assertEquals("hola hola", f.editor.text)

        f.session.commitLetter("s")
        assertEquals("holas hola", f.editor.text)
        // The letter readopts the confirmed word at the caret end as the new composition.
        assertEquals("holas", f.session.composition)
        assertEquals(listOf(0 to 4), f.editor.regionCalls)
    }

    @Test
    fun compositionKeptWithValidCandidateRegionAndResetWithInvalid() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        f.session.commitBoundary(" ")
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("hola", f.session.composition)

        f.session.onUpdateSelection(9, 9, 5, 9)
        assertEquals("hola", f.session.composition)

        f.session.onUpdateSelection(9, 9, 4, 9)
        assertEquals("", f.session.composition)
    }

    @Test
    fun midWordSuppressesChipsAndInsertsLettersWithoutCorruptingText() {
        val f = Fixture("hola", 2)
        f.syncAndRequest()
        assertEquals(0, f.engine.requests.size)
        assertTrue(f.session.chips.isEmpty())

        f.session.commitLetter("x")
        assertEquals("hoxla", f.editor.text)
        assertEquals(0, f.engine.requests.size)
        assertTrue(f.session.chips.isEmpty())

        f.session.commitLetter("y")
        assertEquals("hoxyla", f.editor.text)
        assertEquals("xy", f.session.composition)
        assertEquals(0, f.engine.requests.size)
        assertTrue(f.session.chips.isEmpty())
    }

    @Test
    fun midWordStaleChipIsIgnored() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val stale = f.correctionChip()
        assertNotNull(stale)

        f.editor.setCursor(2)
        val outcome = f.session.tapChip(stale!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("hola", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.session.chips.isEmpty())
    }

    @Test
    fun replaceCommitValidatesPreviousWordAndRefreshesOnMismatch() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)

        f.editor.text = "holo"
        f.editor.setCursor(4)
        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("holo", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(2, f.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("holo", true), f.engine.requests.last())
    }

    @Test
    fun replaceCommitValidatesRealPreviousWordAndAppliesAtEnd() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        var applied: SuggestionChip? = null

        val outcome = f.session.tapChip(chip!!) { applied = it }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), outcome)
        assertEquals(chip, applied)
        assertEquals("hola2 ", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertEquals(listOf("hola2 "), f.editor.commitCalls)
        assertEquals("", f.session.composition)
    }

    @Test
    fun replaceCommitAvoidsDoubleSpaceBeforeSeparatorAndKeepsSpaceAtEnd() {
        val space = Fixture("hola ", 4)
        space.syncAndRequest()
        val spaceChip = space.correctionChip()
        assertNotNull(spaceChip)
        assertEquals(
            ChipApplyOutcome.Replaced("hola2"),
            space.session.tapChip(spaceChip!!),
        )
        assertEquals("hola2 ", space.editor.text)

        val comma = Fixture("hola,", 4)
        comma.syncAndRequest()
        val commaChip = comma.correctionChip()
        assertNotNull(commaChip)
        assertEquals(
            ChipApplyOutcome.Replaced("hola2"),
            comma.session.tapChip(commaChip!!),
        )
        assertEquals("hola2,", comma.editor.text)

        val end = Fixture("hola", 4)
        end.syncAndRequest()
        val endChip = end.correctionChip()
        assertNotNull(endChip)
        assertEquals(
            ChipApplyOutcome.Replaced("hola2 "),
            end.session.tapChip(endChip!!),
        )
        assertEquals("hola2 ", end.editor.text)

        val next = Fixture("hola ,", 5)
        next.syncAndRequest()
        val nextChip = next.session.chips.firstOrNull { it.kind == SuggestionKind.NEXT_WORD }
        assertNotNull(nextChip)
        assertEquals(ChipApplyOutcome.Inserted("sig"), next.session.tapChip(nextChip!!))
        assertEquals("hola sig,", next.editor.text)
    }

    @Test
    fun longWordOverflowOffersNoChipsAndNeverReplacesPartially() {
        val f = Fixture()
        for (i in 0 until 32) f.session.commitLetter("a")
        assertEquals(32, f.session.composition.length)
        val chipsAt32 = f.session.chips
        assertTrue(chipsAt32.isNotEmpty())
        val requestsAt32 = f.engine.requests.size

        f.session.commitLetter("a")
        assertEquals(33, f.session.composition.length)
        assertEquals("a".repeat(33), f.editor.text)
        assertTrue(f.session.chips.isEmpty())
        assertEquals(requestsAt32, f.engine.requests.size)

        val stale = chipsAt32.first()
        val outcome = f.session.tapChip(stale)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("a".repeat(33), f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())

        val outcomeBoundary = f.session.commitBoundary(" ")
        assertEquals("a".repeat(33) + " ", outcomeBoundary.committed)
        assertEquals("a".repeat(33), outcomeBoundary.word)
        assertEquals("a".repeat(33) + " ", f.editor.text)

        val committed = Fixture("a".repeat(33), 33)
        committed.syncAndRequest()
        assertEquals(0, committed.engine.requests.size)
        assertTrue(committed.session.chips.isEmpty())
    }

    @Test
    fun deleteSurroundingFailureLeavesTextAndStateConsistent() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.editor.deleteResult = false

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("hola", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.session.chips.contains(chip))
        assertEquals(SuggestionRequest.ForWord("hola", true), f.session.currentRequest)
    }

    @Test
    fun reentrantSelectionCallbackDuringChipDoesNotCorruptState() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        val requestsBefore = f.engine.requests.size
        f.editor.selectionCallback = { start, end ->
            f.session.onUpdateSelection(start, end, -1, -1)
        }
        f.editor.callbackAfterDelete = true
        f.editor.callbackAfterCommit = true

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), outcome)
        assertEquals("hola2 ", f.editor.text)
        assertEquals("", f.session.composition)
        assertEquals(6, f.session.selStart)
        assertEquals(6, f.session.selEnd)
        val newRequests = f.engine.requests.drop(requestsBefore)
        assertEquals(1, newRequests.size)
        assertEquals(SuggestionRequest.ForNextWord("", "hola"), newRequests.single())
    }

    @Test
    fun prefixChipReplacesConfirmedWordWithoutDuplicating() {
        val f = Fixture("deber", 5)
        f.engine.handle = { request -> prefixResult(request, "deberías") }
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Replaced("deberías "), outcome)
        assertEquals("deberías ", f.editor.text)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("deberías "), f.editor.commitCalls)
    }

    @Test
    fun delayedSelectionCallbackThenPrefixChipStillReplaces() {
        val f = prefixHarness()
        for (c in "deber") f.session.commitLetter(c.toString())
        f.session.deleteBackward()
        f.session.commitLetter("r")
        assertEquals("deber", f.editor.text)
        assertEquals("deber", f.session.composition)

        // Stale callback from the previous composition: region 0..4, cursor 4.
        f.session.onUpdateSelection(4, 4, 0, 4)
        assertEquals("", f.session.composition)
        assertEquals("deber", f.editor.text)
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Replaced("deberías "), outcome)
        assertEquals("deberías ", f.editor.text)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
    }

    @Test
    fun hostWithoutCompositionRegionDoesNotDuplicateOnPrefixChip() {
        val f = prefixHarness()
        for (c in "deber") f.session.commitLetter(c.toString())
        assertEquals("deber", f.session.composition)
        // The host drops the composing region without notifying the session.
        f.editor.finishComposingText()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Inserted("deberías "), outcome)
        assertEquals("deberías ", f.editor.text)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
    }

    @Test
    fun staleLocalCompositionIsClearedWhenRealTextDiffers() {
        val f = prefixHarness()
        for (c in "deber") f.session.commitLetter(c.toString())
        assertEquals("deber", f.session.composition)
        f.editor.text = "debe"
        f.editor.setCursor(4)
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("debe", f.editor.text)
        assertEquals("", f.session.composition)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
    }

    @Test
    fun replaceRestoresWordWhenCommitFailsAfterDelete() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.editor.commitResults.addAll(listOf(false, true))

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertEquals("hola", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertEquals(listOf("hola2 ", "hola"), f.editor.commitCalls)
    }

    @Test
    fun prefixChipIgnoredWhenRealTextDoesNotMatchOrChipDoesNotExtend() {
        val mismatch = Fixture("hola", 4)
        mismatch.engine.handle = { request -> prefixResult(request, "holanda") }
        mismatch.syncAndRequest()
        val chip = mismatch.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)
        mismatch.editor.text = "otra"
        mismatch.editor.setCursor(4)
        assertEquals(ChipApplyOutcome.Ignored, mismatch.session.tapChip(chip!!))
        assertEquals("otra", mismatch.editor.text)
        assertTrue(mismatch.editor.deleteCalls.isEmpty())
        assertTrue(mismatch.editor.commitCalls.isEmpty())

        val nonExtending = Fixture("hola", 4)
        nonExtending.engine.handle = { request -> prefixResult(request, "cosas") }
        nonExtending.syncAndRequest()
        val other = nonExtending.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(other)
        assertEquals(ChipApplyOutcome.Ignored, nonExtending.session.tapChip(other!!))
        assertEquals("hola", nonExtending.editor.text)
        assertTrue(nonExtending.editor.deleteCalls.isEmpty())
        assertTrue(nonExtending.editor.commitCalls.isEmpty())
    }

    @Test
    fun commitLetterReadoptsConfirmedWordAtEnd() {
        val f = Fixture("deber", 5)
        f.session.commitLetter("a")
        assertEquals("debera", f.editor.text)
        assertEquals("debera", f.session.composition)
        assertEquals(listOf(0 to 5), f.editor.regionCalls)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(SuggestionRequest.ForWord("debera", true), f.engine.requests.last())
        assertEquals("debera2", f.correctionChip()?.text)
        assertEquals(6, f.session.selStart)
        assertEquals(6, f.session.selEnd)
    }

    @Test
    fun commitLetterAfterDelayedSelectionCallbackReadoptsWord() {
        val f = Fixture()
        for (c in "deber") f.session.commitLetter(c.toString())
        f.session.onUpdateSelection(4, 4, 0, 4)
        assertEquals("", f.session.composition)
        assertEquals("deber", f.editor.text)

        f.session.commitLetter("a")
        assertEquals("debera", f.editor.text)
        assertEquals("debera", f.session.composition)
        assertEquals(SuggestionRequest.ForWord("debera", true), f.engine.requests.last())
    }

    @Test
    fun commitLetterWithoutComposingRegionSupportFallsBack() {
        val f = Fixture("deber", 5)
        f.editor.setComposingRegionResult = false
        f.session.commitLetter("a")
        assertEquals("debera", f.editor.text)
        assertEquals("a", f.session.composition)
        assertEquals(listOf(0 to 5), f.editor.regionCalls)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(SuggestionRequest.ForWord("a", false), f.engine.requests.last())
    }

    @Test
    fun commitLetterRestoresStateWhenComposingTextFailsAfterRegion() {
        val f = Fixture("deber", 5)
        f.editor.setComposingResult = false
        f.session.commitLetter("a")
        assertEquals("deber", f.editor.text)
        assertEquals("", f.session.composition)
        assertEquals(listOf(0 to 5), f.editor.regionCalls)
        assertEquals(1, f.editor.finishCalls)
        assertEquals(SuggestionRequest.ForWord("deber", true), f.engine.requests.last())
        assertEquals(5, f.session.selStart)
        assertEquals(5, f.session.selEnd)
    }

    @Test
    fun commitLetterMidWordOrAfterSeparatorDoesNotReadopt() {
        val mid = Fixture("hola", 2)
        mid.session.commitLetter("x")
        assertEquals("hoxla", mid.editor.text)
        assertEquals("x", mid.session.composition)
        assertTrue(mid.editor.regionCalls.isEmpty())
        assertEquals(0, mid.engine.requests.size)

        val afterSpace = Fixture("hola ", 5)
        afterSpace.session.commitLetter("a")
        assertEquals("hola a", afterSpace.editor.text)
        assertEquals("a", afterSpace.session.composition)
        assertTrue(afterSpace.editor.regionCalls.isEmpty())
        assertEquals(SuggestionRequest.ForWord("a", false, "hola"), afterSpace.engine.requests.last())
    }

    @Test
    fun deleteBackwardResyncsWhenHostRejectsComposingEdit() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("hola", f.session.composition)
        f.editor.setComposingResult = false

        f.session.deleteBackward()
        assertEquals("hola", f.editor.text)
        assertEquals("hola", f.session.composition)
        assertEquals(4, f.session.selStart)
        assertEquals(4, f.session.selEnd)
        assertEquals(SuggestionRequest.ForWord("hola", true), f.engine.requests.last())
        assertEquals("hola2", f.correctionChip()?.text)
    }

    @Test
    fun deleteBackwardDropsLocalCompositionWhenHostTextDiffers() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        f.editor.text = "otra"
        f.editor.setCursor(4)
        f.editor.setComposingResult = false

        f.session.deleteBackward()
        assertEquals("otra", f.editor.text)
        assertEquals("", f.session.composition)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(SuggestionRequest.ForWord("otra", true), f.engine.requests.last())
    }

    @Test
    fun fieldStartTrackerKeepsStateOnlyOnSameConnectionRestart() {
        val tracker = FieldStartTracker()
        assertTrue(tracker.shouldReset("conn-a", restarting = false))
        assertFalse(tracker.shouldReset("conn-a", restarting = true))
        assertTrue(tracker.shouldReset("conn-a", restarting = false))
        assertTrue(tracker.shouldReset("conn-b", restarting = true))
        assertFalse(tracker.shouldReset("conn-b", restarting = true))
        assertTrue(tracker.shouldReset("conn-a", restarting = true))
        assertTrue(tracker.shouldReset(null, restarting = true))
        tracker.clear()
        assertTrue(tracker.shouldReset("conn-a", restarting = true))
    }

    @Test
    fun boundaryCommitWithSelectionResetsCompositionFirst() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("hola", f.editor.text)
        assertEquals("hola", f.session.composition)

        f.editor.select(0, 4)
        val outcome = f.session.commitBoundary(" ")
        assertTrue(outcome.hadSelection)
        assertEquals(" ", outcome.committed)
        assertEquals("", outcome.word)
        assertEquals(" ", f.editor.text)
        assertEquals("", f.session.composition)
        assertEquals(1, f.session.selStart)
        assertTrue(f.editor.finishCalls > 0)
    }

    @Test
    fun nextWordChipAfterBoundaryInsertsAfterCommittedWord() {
        val f = nextWordHarness()
        assertEquals("Hola ", f.editor.text)
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.NEXT_WORD }
        assertNotNull(chip)
        assertEquals("que", chip!!.text)

        val outcome = f.session.tapChip(chip)
        assertEquals(ChipApplyOutcome.Inserted("que "), outcome)
        assertEquals("Hola que ", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(-1, f.editor.composingStart)
    }

    @Test
    fun nextWordChipClosesResidualHostCompositionBeforeInsert() {
        val f = nextWordHarness()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.NEXT_WORD }
        assertNotNull(chip)
        // Host keeps a stale composing region over "la " after the boundary commit.
        f.editor.composingStart = 2
        f.editor.composingEnd = 5

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Inserted("que "), outcome)
        assertEquals("Hola que ", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(-1, f.editor.composingStart)
        assertEquals("que ", f.editor.commitCalls.last())
    }

    @Test
    fun commitBoundaryFinishesResidualHostCompositionAfterCommit() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        f.editor.keepComposingOnCommit = true

        f.session.commitBoundary(" ")
        assertEquals("Hola ", f.editor.text)
        assertEquals(-1, f.editor.composingStart)
        assertTrue(f.editor.finishCalls >= 1)
    }

    @Test
    fun updateSelectionClosesResidualHostCandidatesRegionWithoutLocalComposition() {
        val f = Fixture("Hola ", 5)
        f.editor.composingStart = 2
        f.editor.composingEnd = 5

        f.session.onUpdateSelection(5, 5, 2, 5)
        assertEquals(-1, f.editor.composingStart)
        assertTrue(f.editor.finishCalls >= 1)
        assertEquals("Hola ", f.editor.text)
    }

    @Test
    fun chipWithActiveCompositionKeepsDeleteAndSkipsFinishComposing() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        assertEquals("Hola", f.session.composition)
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals("Hola2", chip!!.text)

        val outcome = f.session.tapChip(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), outcome)
        assertEquals("Hola2 ", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertEquals(0, f.editor.finishCalls)
    }

    @Test
    fun traceSinkIsSilentWhenNullAndStopsWhenCleared() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        f.session.commitBoundary(" ")
        assertEquals("hola ", f.editor.text)

        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.session.commitLetter("x")
        assertEquals(listOf(TraceAction.LETTER), events.map { it.action })
        assertEquals("x", events.single().char)
        assertEquals("hola x", f.editor.text)

        events.clear()
        f.session.traceSink = null
        f.session.commitLetter("y")
        f.session.deleteBackward()
        f.session.commitBoundary(" ")
        assertTrue(events.isEmpty())
        assertEquals("hola x ", f.editor.text)
    }

    @Test
    fun traceEmitsLettersAndBoundariesWithTypedCharacters() {
        val f = Fixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }

        f.session.commitLetter("H")
        f.session.commitLetter("o")
        f.session.commitBoundary(" ")
        f.session.commitBoundary(".")
        f.session.commitBoundary("\n")
        f.session.onEnter()

        assertEquals(
            listOf(
                TraceAction.LETTER,
                TraceAction.LETTER,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
            ),
            events.map { it.action },
        )
        assertEquals(listOf("H", "o"), events.take(2).map { it.char })
        assertEquals(" ", events[2].char)
        assertEquals("space", events[2].kind)
        assertEquals(".", events[3].char)
        assertEquals("punct", events[3].kind)
        assertEquals("\n", events[4].char)
        assertEquals("enter", events[4].kind)
        assertEquals("\n", events[5].char)
        assertEquals("enter", events[5].kind)
    }

    @Test
    fun traceEmitsBackspaceOnCompositionSelectionAndPlainDeletes() {
        val f = Fixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }

        f.session.commitLetter("a")
        f.session.deleteBackward()
        assertEquals(1, events.count { it.action == TraceAction.BACKSPACE })

        f.editor.text = "abc"
        f.editor.select(0, 2)
        f.session.deleteBackward()
        assertEquals(2, events.count { it.action == TraceAction.BACKSPACE })

        f.editor.setCursor(1)
        f.session.deleteBackward()
        assertEquals(3, events.count { it.action == TraceAction.BACKSPACE })
        assertTrue(
            events.filter { it.action == TraceAction.BACKSPACE }
                .all { it.char == null && it.kind == null && it.slot == null && it.label == null },
        )
    }

    @Test
    fun traceChipTapReplaceEmitsChipThenCommit() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        assertEquals(SuggestionKind.CORRECTION, chip.kind)
        assertEquals(1, SuggestionPolicy.placeInSlots(f.session.chips).indexOf(chip))

        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val outcome = f.session.tapChip(chip)
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), outcome)
        assertEquals(listOf(TraceAction.CHIP, TraceAction.COMMIT), events.map { it.action })
        assertEquals("CORRECTION", events[0].kind)
        assertEquals(1, events[0].slot)
        assertEquals("hola2", events[0].label)
        assertEquals("replace", events[1].kind)
        assertEquals("hola2", events[1].label)
    }

    @Test
    fun traceChipTapInsertEmitsChipThenCommit() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(1, SuggestionPolicy.placeInSlots(f.session.chips).indexOf(chip))

        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), outcome)
        assertEquals(listOf(TraceAction.CHIP, TraceAction.COMMIT), events.map { it.action })
        assertEquals("CORRECTION", events[0].kind)
        assertEquals(1, events[0].slot)
        assertEquals("Hola2", events[0].label)
        assertEquals("insert", events[1].kind)
        assertEquals("Hola2", events[1].label)
    }

    @Test
    fun traceChipTapIgnoredStillEmitsChipWithoutCommit() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        f.editor.select(0, 1)

        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip))
        assertEquals(listOf(TraceAction.CHIP), events.map { it.action })
        assertEquals("CORRECTION", events[0].kind)
        assertEquals(1, events[0].slot)
        assertEquals("hola2", events[0].label)
        assertEquals("hola", f.editor.text)
    }

    @Test
    fun traceStaleChipTapAndAddWordChipTapEmitNothingFromTapChip() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val stale = f.session.chips.first()
        f.session.commitLetter("s")
        assertFalse(f.session.isCurrentChip(stale))
        val staleEvents = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { staleEvents.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(stale))
        assertTrue(staleEvents.isEmpty())

        val g = Fixture(addWord = true)
        g.engine.handle = { EngineResult() }
        for (c in "ca") g.session.commitLetter(c.toString())
        val addChip = g.session.chips.first { it.kind == SuggestionKind.ADD_WORD }
        val addEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { addEvents.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, g.session.tapChip(addChip))
        assertTrue(addEvents.isEmpty())
    }

    @Test
    fun traceAddWordEmitsAddWordWithSlotAndLabelWithoutTouchingText() {
        val f = Fixture(addWord = true)
        f.engine.handle = { EngineResult() }
        for (c in "ca") f.session.commitLetter(c.toString())
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.ADD_WORD }
        assertNotNull(chip)
        assertEquals(1, SuggestionPolicy.placeInSlots(f.session.chips).indexOf(chip))

        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.session.traceAddWord(chip!!)
        assertEquals(listOf(TraceAction.ADD_WORD), events.map { it.action })
        assertEquals(1, events[0].slot)
        assertEquals("ca", events[0].label)
        assertNull(events[0].char)
        assertNull(events[0].kind)
        assertEquals("ca", f.editor.text)
        assertEquals("ca", f.session.composition)
    }

    @Test
    fun traceSinkFailureNeverBreaksEditing() {
        val f = Fixture("hola", 4)
        f.session.traceSink = { throw IllegalStateException("trace boom") }
        f.session.commitLetter("s")
        assertEquals("holas", f.editor.text)
        f.session.deleteBackward()
        assertEquals("hola", f.editor.text)
        f.session.commitBoundary(" ")
        f.session.commitLetter("x")
        assertEquals("hola x", f.editor.text)

        val g = Fixture("hola", 4)
        g.syncAndRequest()
        val chip = g.session.chips.first()
        g.session.traceSink = { throw IllegalStateException("trace boom") }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), g.session.tapChip(chip))
        assertEquals("hola2 ", g.editor.text)
    }

    @Test
    fun traceSelectionEmitsOnlyWhenSelectionChanges() {
        val f = Fixture("hola", 4)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }

        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(1, events.size)
        assertEquals(TraceAction.SELECTION, events[0].action)
        assertEquals("collapse", events[0].kind)

        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(1, events.size)

        f.session.onUpdateSelection(1, 3, -1, -1)
        assertEquals(2, events.size)
        assertEquals(TraceAction.SELECTION, events[1].action)
        assertEquals("range", events[1].kind)
    }

    @Test
    fun traceStateBuilderCapturesWordCompositionContextChipsPackAndFlags() {
        val f = Fixture("uno dos ", 8)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "tres", 900)),
                )
            } else {
                defaultResult(request)
            }
        }
        for (c in "tr") f.session.commitLetter(c.toString())
        assertEquals("uno dos tr", f.editor.text)
        val pack = InstalledPack(
            id = "es",
            version = "0.2.3",
            layout = "es_layout",
            dir = File("/nonexistent"),
            signature = PackSignature("es", "0.2.3", 1L, 1L),
        )
        val state = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            shownChips = SuggestionPolicy.placeInSlots(f.session.chips),
            pack = pack,
            engine = null,
            autocorrect = true,
            suggestions = false,
            rules = null,
        )
        assertEquals("uno dos tr", state.textBefore)
        assertEquals("", state.textAfter)
        assertEquals("tr", state.word)
        assertEquals("tr", state.composition)
        assertEquals("dos", state.prev1)
        assertEquals("uno", state.prev2)
        assertEquals("ForWord", state.request)
        assertEquals(listOf(TraceChip("CORRECTION", 1, "tres")), state.chips)
        assertEquals("es 0.2.3", state.pack)
        assertEquals("", state.engine)
        assertTrue(state.autocorrect)
        assertFalse(state.suggestions)
    }

    @Test
    fun traceStateBuilderUsesParsedWordAndNextWordRequestWithoutComposition() {
        val f = Fixture("hola mundo", 4)
        f.syncAndRequest()
        val engine = BloodEngine()
        try {
            val parsed = TraceStateBuilder.build(
                editor = f.editor,
                session = f.session,
                shownChips = SuggestionPolicy.placeInSlots(f.session.chips),
                pack = null,
                engine = engine,
                autocorrect = false,
                suggestions = true,
                rules = null,
            )
            assertEquals("hola", parsed.textBefore)
            assertEquals(" mundo", parsed.textAfter)
            assertEquals("hola", parsed.word)
            assertEquals("", parsed.composition)
            assertEquals("", parsed.prev1)
            assertEquals("", parsed.prev2)
            assertEquals("ForWord", parsed.request)
            assertEquals("", parsed.pack)
            assertEquals("IDLE", parsed.engine)
        } finally {
            engine.close()
        }

        val g = Fixture()
        for (c in "Hola") g.session.commitLetter(c.toString())
        g.session.commitBoundary(" ")
        assertEquals("Hola ", g.editor.text)
        val next = TraceStateBuilder.build(
            editor = g.editor,
            session = g.session,
            shownChips = SuggestionPolicy.placeInSlots(g.session.chips),
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
        )
        assertEquals("", next.word)
        assertEquals("", next.composition)
        assertEquals("Hola", next.prev1)
        assertEquals("", next.prev2)
        assertEquals("ForNextWord", next.request)
        assertEquals(listOf(TraceChip("NEXT_WORD", 1, "sig")), next.chips)
    }

    @Test
    fun traceSinkFeedsTraceRecorderWithStateAndChipEvents() {
        val dir = Files.createTempDirectory("trace-hook").toFile()
        try {
            val f = Fixture("hola", 4)
            f.syncAndRequest()
            val chip = f.session.chips.first()
            val recorder = TraceRecorder(
                dir,
                header = TraceHeader("0.1.25-blood", 26, 35, "arm64-v8a"),
            )
            recorder.load()
            recorder.enabled = true
            f.session.traceSink = { event ->
                recorder.record(
                    action = event.action,
                    state = TraceStateBuilder.build(
                        editor = f.editor,
                        session = f.session,
                        shownChips = SuggestionPolicy.placeInSlots(f.session.chips),
                        pack = null,
                        engine = null,
                        autocorrect = false,
                        suggestions = true,
                        rules = null,
                    ),
                    char = event.char,
                    kind = event.kind,
                    slot = event.slot,
                    label = event.label,
                )
            }
            assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))
            f.session.commitLetter("a")
            recorder.flush()

            val file = File(File(File(dir, TraceRecorder.ROOT_DIR), TraceRecorder.TRACES_DIR), TraceRecorder.FILE_NAME)
            val lines = file.readLines()
            assertEquals(4, lines.size)
            assertTrue(lines[0].contains("\"format\":\"bloodboard-traces-v1\""))
            assertTrue(lines[1].contains("\"action\":\"CHIP\""))
            assertTrue(lines[1].contains("\"kind\":\"CORRECTION\""))
            assertTrue(lines[1].contains("\"slot\":1"))
            assertTrue(lines[1].contains("\"label\":\"hola2\""))
            assertTrue(lines[1].contains("\"request\":\"ForWord\""))
            assertTrue(lines[1].contains("\"before\":\"hola\""))
            assertTrue(lines[1].contains("{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola2\"}"))
            assertTrue(lines[2].contains("\"action\":\"COMMIT\""))
            assertTrue(lines[2].contains("\"kind\":\"replace\""))
            assertTrue(lines[3].contains("\"action\":\"LETTER\""))
            assertTrue(lines[3].contains("\"char\":\"a\""))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun unknownMenuResult(): EngineResult = EngineResult(
        corrections = listOf(
            SuggestExItem(SuggestionKind.CORRECTION, "cor1", 90),
            SuggestExItem(SuggestionKind.CORRECTION, "cor2", 80),
            SuggestExItem(SuggestionKind.CORRECTION, "cor3", 70),
            SuggestExItem(SuggestionKind.CORRECTION, "cor4", 60),
        ),
        known = false,
        complete = true,
    )

    private fun unknownMenuFixture(): Fixture {
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) unknownMenuResult() else defaultResult(request)
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        return f
    }

    private fun deliverCurrentUnknown(f: Fixture) {
        val request = f.session.currentRequest
        assertTrue(request is SuggestionRequest.ForWord)
        assertTrue(f.engine.deliverLatest(f.engine.handle(request)))
        assertNotNull(f.session.unknownWord)
    }

    private fun fullUnknownMenuResult(): EngineResult = EngineResult(
        corrections = listOf(
            SuggestExItem(SuggestionKind.CORRECTION, "cor1", 90),
            SuggestExItem(SuggestionKind.CORRECTION, "cor2", 80),
        ),
        splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "Xko pr", 70)),
        prefixes = listOf(SuggestExItem(SuggestionKind.PREFIX, "Xkopra", 60)),
        known = false,
        complete = true,
    )

    private fun fullUnknownMenuFixture(): Fixture {
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else defaultResult(request)
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        return f
    }

    private fun deliverFullUnknownMenu(f: Fixture) {
        val request = f.session.currentRequest
        assertTrue(request is SuggestionRequest.ForWord)
        assertTrue(f.engine.deliverLatest(f.engine.handle(request)))
        assertNotNull(f.session.unknownWord)
    }

    // No extending prefix, so corrections stay in both the strip chips and the menu.
    private fun comparableMenuFixture(): Fixture {
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "corta", 90)),
                    splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "Xko pr", 70)),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        return f
    }

    @Test
    fun unknownWordSessionMarksAndExposesMenuAlongsideThreeChips() {
        val f = unknownMenuFixture()
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        deliverCurrentUnknown(f)
        val state = f.session.unknownWord
        assertNotNull(state)
        assertEquals("Xkopr", state!!.word)
        assertEquals(state.menu, f.session.wordMenu)
        assertEquals(
            listOf("cor1", "cor2", "cor3", "cor4"),
            state.menu.filter { it.kind == WordMenuItemKind.CORRECTION }.map { it.text },
        )
        val add = state.menu.single { it.kind == WordMenuItemKind.ADD_WORD }
        assertEquals("Xkopr", add.text)
        assertEquals(WordMenuItemKind.DISMISS, state.menu.last().kind)
        assertEquals("Xkopr", f.editor.text)
        assertEquals(3, f.session.chips.size)
        assertTrue(f.session.chips.none { it.kind == SuggestionKind.ADD_WORD })
    }

    @Test
    fun engineErrorsAndKnownResultsNeverMarkUnknownWord() {
        for (result in listOf(
            EngineResult(known = false, complete = false),
            EngineResult(known = true, complete = true),
            EngineResult(known = true, complete = false),
        )) {
            val f = Fixture(addWord = true)
            f.engine.handle = { request ->
                if (request is SuggestionRequest.ForWord) result else defaultResult(request)
            }
            for (c in "Xkopr") f.session.commitLetter(c.toString())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
    }

    @Test
    fun unknownWordInvalidatesOnEveryEditorSessionTransition() {
        fun marked(): Fixture {
            val f = unknownMenuFixture()
            deliverCurrentUnknown(f)
            return f
        }
        run {
            val f = marked()
            f.session.commitLetter("x")
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.deleteBackward()
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.commitBoundary(" ")
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.editor.select(0, 3)
            f.session.onUpdateSelection(0, 3, -1, -1)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.editor.setCursor(0)
            f.session.onUpdateSelection(0, 0, -1, -1)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.resetField(EditorFlags())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.resetComposition()
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.invalidateRequestCache()
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.cancelPending()
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            f.session.clearChips()
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = marked()
            val chip = f.session.chips.first()
            f.session.tapChip(chip)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
    }

    @Test
    fun staleDelayedResultNeverMarksOrOverwritesUnknownWord() {
        val f = unknownMenuFixture()
        // Mark the current word, then ask again: the older pending callbacks are now stale.
        deliverCurrentUnknown(f)
        f.session.commitLetter("x")
        assertNull(f.session.unknownWord)
        assertTrue(f.engine.deliverOldest(unknownMenuResult()))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())

        // Deliver the current response, then a stale one: the current mark must stay intact.
        val current = f.session.currentRequest
        assertTrue(current is SuggestionRequest.ForWord)
        assertTrue(f.engine.deliverLatest(f.engine.handle(current)))
        val marked = f.session.unknownWord
        assertNotNull(marked)
        assertEquals("Xkoprx", marked!!.word)
        assertTrue(
            f.engine.deliverOldest(
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "viejo", 1)),
                ),
            ),
        )
        assertEquals(marked, f.session.unknownWord)
        assertTrue(f.session.wordMenu.none { it.text == "viejo" })
    }

    @Test
    fun unknownMenuItemValidationCoversCurrentStaleAndEmptyMenus() {
        val empty = Fixture()
        assertNull(empty.session.unknownWord)
        assertTrue(empty.session.wordMenu.isEmpty())
        val ghost = WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90)
        assertFalse(empty.session.isCurrentMenuItem(ghost))
        assertEquals(ChipApplyOutcome.Ignored, empty.session.tapWordMenuItem(ghost))

        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val state = f.session.unknownWord!!
        assertEquals("Xkopr", state.word)
        assertEquals(state.menu, f.session.wordMenu)
        val kinds = f.session.wordMenu.map { it.kind }
        assertTrue(kinds.contains(WordMenuItemKind.CORRECTION))
        assertTrue(kinds.contains(WordMenuItemKind.SPLIT))
        assertTrue(kinds.contains(WordMenuItemKind.PREFIX))
        assertTrue(kinds.contains(WordMenuItemKind.ADD_WORD))
        assertEquals(WordMenuItemKind.DISMISS, f.session.wordMenu.last().kind)
        for (item in f.session.wordMenu) assertTrue(f.session.isCurrentMenuItem(item))

        val invented = WordMenuItem(WordMenuItemKind.CORRECTION, "inventada", "inventada", 1)
        assertFalse(f.session.isCurrentMenuItem(invented))
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(invented))
        assertEquals("Xkopr", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())

        val staleItem = state.menu.first { it.kind == WordMenuItemKind.CORRECTION }
        f.session.commitLetter("x")
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isCurrentMenuItem(staleItem))
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(staleItem))
        assertEquals("Xkoprx", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
    }

    @Test
    fun menuCorrectionAndSplitApplyLikeEquivalentChips() {
        for (kind in listOf(WordMenuItemKind.CORRECTION, WordMenuItemKind.SPLIT)) {
            val byChip = comparableMenuFixture()
            deliverFullUnknownMenu(byChip)
            val chip = byChip.session.chips.first { it.kind.name == kind.name }
            var chipApplied: SuggestionChip? = null
            val chipOutcome = byChip.session.tapChip(chip) { chipApplied = it }

            val byMenu = comparableMenuFixture()
            deliverFullUnknownMenu(byMenu)
            val item = byMenu.session.wordMenu.first { it.kind == kind && it.text == chip.text }
            var menuApplied: SuggestionChip? = null
            val menuOutcome = byMenu.session.tapWordMenuItem(item) { menuApplied = it }

            assertEquals(SuggestionChip(item.text, chip.kind, item.score, item.auto), menuApplied)
            assertEquals(chipApplied, menuApplied)
            assertEquals(chipOutcome, menuOutcome)
            assertTrue(menuOutcome is ChipApplyOutcome.Inserted)
            assertEquals(byChip.editor.text, byMenu.editor.text)
            assertEquals(byChip.editor.deleteCalls, byMenu.editor.deleteCalls)
            assertEquals(byChip.editor.commitCalls, byMenu.editor.commitCalls)
            assertEquals(byChip.engine.requests.last(), byMenu.engine.requests.last())
            assertEquals("", byMenu.session.composition)
            assertNull(byMenu.session.unknownWord)
            assertTrue(byMenu.session.wordMenu.isEmpty())
        }
    }

    @Test
    fun menuPrefixAppliesAsPrefixChipAndNonEditingRowsAreIgnored() {
        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val prefix = f.session.wordMenu.single { it.kind == WordMenuItemKind.PREFIX }
        var applied: SuggestionChip? = null
        val outcome = f.session.tapWordMenuItem(prefix) { applied = it }
        assertEquals(ChipApplyOutcome.Inserted("Xkopra "), outcome)
        assertEquals("Xkopra ", f.editor.text)
        assertEquals(SuggestionChip("Xkopra", SuggestionKind.PREFIX, prefix.score, prefix.auto), applied)

        val add = fullUnknownMenuFixture()
        deliverFullUnknownMenu(add)
        val addItem = add.session.wordMenu.single { it.kind == WordMenuItemKind.ADD_WORD }
        val dismissItem = add.session.wordMenu.single { it.kind == WordMenuItemKind.DISMISS }
        assertEquals(ChipApplyOutcome.Ignored, add.session.tapWordMenuItem(addItem))
        assertEquals(ChipApplyOutcome.Ignored, add.session.tapWordMenuItem(dismissItem))
        assertEquals("Xkopr", add.editor.text)
        assertTrue(add.editor.deleteCalls.isEmpty())
        assertTrue(add.editor.commitCalls.isEmpty())
        assertNotNull(add.session.unknownWord)
    }

    @Test
    fun menuItemIgnoredWithSelectionMidWordOrStaleComposition() {
        val selected = fullUnknownMenuFixture()
        deliverFullUnknownMenu(selected)
        val selItem = selected.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        selected.editor.select(0, 3)
        assertEquals(ChipApplyOutcome.Ignored, selected.session.tapWordMenuItem(selItem))
        assertEquals("Xkopr", selected.editor.text)
        assertTrue(selected.editor.deleteCalls.isEmpty())
        assertTrue(selected.editor.commitCalls.isEmpty())
        assertNull(selected.session.unknownWord)

        val mid = fullUnknownMenuFixture()
        deliverFullUnknownMenu(mid)
        val midItem = mid.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        mid.editor.setCursor(2)
        assertEquals(ChipApplyOutcome.Ignored, mid.session.tapWordMenuItem(midItem))
        assertEquals("Xkopr", mid.editor.text)
        assertTrue(mid.editor.deleteCalls.isEmpty())
        assertTrue(mid.editor.commitCalls.isEmpty())
        assertNull(mid.session.unknownWord)

        val stale = fullUnknownMenuFixture()
        deliverFullUnknownMenu(stale)
        val staleItem = stale.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        stale.editor.text = "debe"
        stale.editor.setCursor(4)
        assertEquals(ChipApplyOutcome.Ignored, stale.session.tapWordMenuItem(staleItem))
        assertEquals("debe", stale.editor.text)
        assertTrue(stale.editor.deleteCalls.isEmpty())
        assertTrue(stale.editor.commitCalls.isEmpty())
        assertEquals("", stale.session.composition)
        assertNull(stale.session.unknownWord)
    }

    @Test
    fun menuInsertAdjustsCommitTextBeforeSeparatorLikeChip() {
        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        f.editor.text = "Xkopr,"
        f.editor.setCursor(5)
        val outcome = f.session.tapWordMenuItem(item)
        assertEquals(ChipApplyOutcome.Inserted("cor1"), outcome)
        assertEquals("cor1,", f.editor.text)
        assertEquals(listOf("cor1"), f.editor.commitCalls)
    }

    @Test
    fun menuInsertRestoresCompositionWhenCommitFails() {
        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        f.editor.commitResults.addAll(listOf(false, true))
        var applied = false
        val outcome = f.session.tapWordMenuItem(item) { applied = true }
        assertEquals(ChipApplyOutcome.Ignored, outcome)
        assertFalse(applied)
        assertEquals("Xkopr", f.editor.text)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("cor1 ", "Xkopr"), f.editor.commitCalls)
    }

    @Test
    fun reentrantSelectionCallbackDuringMenuItemDoesNotCorruptState() {
        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        val requestsBefore = f.engine.requests.size
        f.editor.selectionCallback = { start, end ->
            f.session.onUpdateSelection(start, end, -1, -1)
        }
        f.editor.callbackAfterDelete = true
        f.editor.callbackAfterCommit = true
        var applied: SuggestionChip? = null
        val outcome = f.session.tapWordMenuItem(item) { applied = it }
        assertEquals(ChipApplyOutcome.Inserted("cor1 "), outcome)
        assertEquals("cor1 ", f.editor.text)
        assertEquals("", f.session.composition)
        val newRequests = f.engine.requests.drop(requestsBefore)
        assertEquals(1, newRequests.size)
        // The candidate text ends in a digit, so the next-word context parses only its letters.
        assertEquals(SuggestionRequest.ForNextWord("", "cor"), newRequests.single())
        assertEquals(SuggestionChip("cor1", SuggestionKind.CORRECTION, item.score, item.auto), applied)
    }

    @Test
    fun menuCandidateAndAddWordEmitTracesWithoutSlot() {
        val f = fullUnknownMenuFixture()
        deliverFullUnknownMenu(f)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        assertEquals(ChipApplyOutcome.Inserted("cor1 "), f.session.tapWordMenuItem(item))
        val chipEvent = events.first { it.action == TraceAction.CHIP }
        assertEquals("CORRECTION", chipEvent.kind)
        assertNull(chipEvent.slot)
        assertEquals("cor1", chipEvent.label)
        val commitEvent = events.first { it.action == TraceAction.COMMIT }
        assertEquals("insert", commitEvent.kind)
        assertEquals("cor1", commitEvent.label)
        assertNull(commitEvent.slot)

        val add = fullUnknownMenuFixture()
        deliverFullUnknownMenu(add)
        val addEvents = mutableListOf<EditorTraceEvent>()
        add.session.traceSink = { addEvents.add(it) }
        val addItem = add.session.wordMenu.single { it.kind == WordMenuItemKind.ADD_WORD }
        add.session.traceAddWordMenu(addItem)
        val addEvent = addEvents.single()
        assertEquals(TraceAction.ADD_WORD, addEvent.action)
        assertNull(addEvent.slot)
        assertEquals("Xkopr", addEvent.label)
    }

    @Test
    fun lettersReadoptAndActiveCompositionDeleteStayPlain() {
        val typed = StylingFixture()
        typed.type("Xko")
        assertEquals(
            listOf(
                StyledComposition("X", false),
                StyledComposition("Xk", false),
                StyledComposition("Xko", false),
            ),
            typed.editor.composingTextCalls,
        )
        typed.session.deleteBackward()
        typed.session.deleteBackward()
        typed.session.deleteBackward()
        assertEquals(
            listOf("X", "Xk", "Xko", "Xk", "X"),
            typed.styledCalls().map { it.value },
        )
        assertTrue(typed.styledCalls().none { it.underline })
        assertTrue(typed.styledCalls().none { it.value.isEmpty() })

        val readopt = StylingFixture("hola", 4)
        readopt.session.commitLetter("x")
        assertEquals(listOf(0 to 4), readopt.editor.regionCalls)
        assertEquals(
            listOf(StyledComposition("holax", false)),
            readopt.editor.composingTextCalls,
        )
    }

    @Test
    fun unknownResultResendsUnderlinedCompositionAndNotifiesStrip() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        val beforeDeliver = f.renderCount
        val callsBefore = f.editor.composingTextCalls.size
        val request = f.session.currentRequest
        assertTrue(request is SuggestionRequest.ForWord)
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals(callsBefore + 1, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        assertTrue(f.styledCalls().dropLast(1).none { it.underline })
        assertTrue(f.renderCount > beforeDeliver)
        assertEquals("Xkopr", f.editor.text)
        assertEquals(listOf(0, 5), listOf(f.editor.composingStart, f.editor.composingEnd))

        val callsAfterMark = f.editor.composingTextCalls.size
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        assertEquals(callsAfterMark, f.editor.composingTextCalls.size)
        // A stale pending result for an older word never underlines a different word.
        assertTrue(f.engine.deliverOldest(unknownMenuResult()))
        assertEquals(callsAfterMark, f.editor.composingTextCalls.size)
        assertEquals(
            listOf(StyledComposition("Xkopr", true)),
            f.styledCalls().filter { it.underline },
        )
    }

    @Test
    fun knownOrEmptyMenuResultRestoresPlainAndNeverSendsEmpty() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        val callsMarked = f.editor.composingTextCalls.size
        val known = EngineResult(known = true, complete = true)
        assertTrue(f.engine.replayLast(known))
        assertNull(f.session.unknownWord)
        assertEquals(callsMarked + 1, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", false), f.editor.composingTextCalls.last())
        assertEquals("Xkopr", f.editor.text)
        assertTrue(f.engine.replayLast(known))
        assertEquals(callsMarked + 1, f.editor.composingTextCalls.size)

        val g = StylingFixture(addWord = true)
        g.type("Xkopr")
        assertTrue(g.engine.deliverLatest(unknownMenuResult()))
        assertNotNull(g.session.unknownWord)
        val callsBeforeEmpty = g.editor.composingTextCalls.size
        g.addWordAllowed = false
        assertTrue(g.engine.replayLast(unknownMenuResult()))
        assertNull(g.session.unknownWord)
        assertTrue(g.session.wordMenu.isEmpty())
        assertEquals(callsBeforeEmpty + 1, g.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", false), g.editor.composingTextCalls.last())
        assertTrue(g.styledCalls().none { it.value.isEmpty() })
    }

    @Test
    fun compositionEditsAndClearPathsDropUnderlinedPresentation() {
        fun marked(): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.type("Xkopr")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
            return f
        }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            f.session.commitLetter("x")
            assertEquals(before + 1, f.editor.composingTextCalls.size)
            assertEquals(
                StyledComposition("Xkoprx", false),
                f.editor.composingTextCalls.last(),
            )
            assertNull(f.session.unknownWord)
            assertEquals("Xkoprx", f.editor.text)
        }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            f.session.deleteBackward()
            assertEquals(before + 1, f.editor.composingTextCalls.size)
            assertEquals(StyledComposition("Xkop", false), f.editor.composingTextCalls.last())
            assertNull(f.session.unknownWord)
            assertEquals("Xkop", f.editor.text)
            repeat(4) { f.session.deleteBackward() }
            assertEquals("", f.session.composition)
            assertEquals("", f.editor.text)
            assertTrue(f.styledCalls().none { it.value.isEmpty() })
        }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            val outcome = f.session.commitBoundary(" ")
            assertEquals("Xkopr ", outcome.committed)
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(before, f.editor.composingTextCalls.size)
            f.session.commitLetter("z")
            assertEquals(StyledComposition("z", false), f.editor.composingTextCalls.last())
            assertFalse(f.styledCalls().drop(before).any { it.underline })
        }

        fun assertClearsPlain(name: String, clear: (EditorSession) -> Unit) {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            clear(f.session)
            assertNull(name, f.session.unknownWord)
            assertEquals(name, before + 1, f.editor.composingTextCalls.size)
            assertEquals(
                name,
                StyledComposition("Xkopr", false),
                f.editor.composingTextCalls.last(),
            )
            assertEquals(name, "Xkopr", f.editor.text)
            clear(f.session)
            assertEquals(name, before + 1, f.editor.composingTextCalls.size)
        }
        assertClearsPlain("cancelPending") { it.cancelPending() }
        assertClearsPlain("clearChips") { it.clearChips() }
        assertClearsPlain("invalidateRequestCache") { it.invalidateRequestCache() }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            f.session.suggestionsEnabled = false
            assertNull(f.session.unknownWord)
            assertEquals(before + 1, f.editor.composingTextCalls.size)
            assertEquals(StyledComposition("Xkopr", false), f.editor.composingTextCalls.last())
            f.session.suggestionsEnabled = true
            assertEquals(before + 1, f.editor.composingTextCalls.size)
        }
    }

    @Test
    fun chipSelectionAndFieldResetNeverLeaveStaleUnderline() {
        fun marked(): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.type("Xkopr")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
            return f
        }

        run {
            val f = marked()
            val chip = f.session.chips.first()
            assertEquals(SuggestionKind.CORRECTION, chip.kind)
            val before = f.editor.composingTextCalls.size
            val outcome = f.session.tapChip(chip)
            assertTrue(outcome is ChipApplyOutcome.Inserted)
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            assertEquals(before, f.editor.composingTextCalls.size)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf("cor1 "), f.editor.commitCalls)
            assertTrue(f.styledCalls().none { it.value.isEmpty() })
        }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            f.editor.select(0, 3)
            f.session.onUpdateSelection(0, 3, -1, -1)
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            assertEquals(-1, f.editor.composingStart)
            assertEquals(before, f.editor.composingTextCalls.size)
            f.session.commitLetter("z")
            assertEquals(StyledComposition("z", false), f.editor.composingTextCalls.last())
            assertFalse(f.styledCalls().drop(before).any { it.underline })
        }

        run {
            val f = marked()
            val before = f.editor.composingTextCalls.size
            f.session.resetField(EditorFlags())
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            assertEquals(before, f.editor.composingTextCalls.size)
            f.session.commitLetter("z")
            assertEquals(
                StyledComposition("Xkoprz", false),
                f.editor.composingTextCalls.last(),
            )
            assertFalse(f.styledCalls().drop(before).any { it.underline })
        }
    }

    @Test
    fun gatingFlagsAndDisabledSuggestionsNeverUnderlineComposition() {
        fun assertGated(name: String, f: StylingFixture) {
            f.type("Xkopr")
            while (f.engine.deliverOldest(unknownMenuResult())) {
                // Drain any pending results so a missing gate would mark the word.
            }
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertTrue(name, f.editor.composingTextCalls.isNotEmpty())
            assertTrue(name, f.styledCalls().none { it.underline })
            assertTrue(name, f.styledCalls().none { it.value.isEmpty() })
        }
        assertGated(
            "noSuggestions",
            StylingFixture(flags = EditorFlags.from(EditorFlags.FLAG_NO_SUGGESTIONS, 0)),
        )
        assertGated(
            "noPersonalizedLearning",
            StylingFixture(
                flags = EditorFlags.from(EditorFlags.FLAG_NO_PERSONALIZED_LEARNING, 0),
            ),
        )
        assertGated(
            "password",
            StylingFixture(flags = EditorFlags.from(0, 0x00000081)),
        )
        assertGated(
            "restricted",
            StylingFixture(flags = EditorFlags.from(0, 0x00000021)),
        )
        assertGated("suggestionsEnabledFalse", StylingFixture(suggestionsEnabledFlag = false))
        assertGated("suggestionsSettingFalse", StylingFixture(suggestionsSettingFlag = false))
    }

    @Test
    fun failedSetComposingTextDoesNotMarkPresentedAndRetries() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        val plainCalls = f.editor.composingTextCalls.size
        f.editor.setComposingResult = false
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertNotNull(f.session.unknownWord)
        assertEquals(plainCalls + 1, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        assertEquals("Xkopr", f.editor.text)
        f.editor.setComposingResult = true
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        assertEquals(plainCalls + 2, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        assertEquals(plainCalls + 2, f.editor.composingTextCalls.size)

        val g = StylingFixture(addWord = true)
        g.type("Xkopr")
        assertTrue(g.engine.deliverLatest(unknownMenuResult()))
        assertEquals(StyledComposition("Xkopr", true), g.editor.composingTextCalls.last())
        val markedCalls = g.editor.composingTextCalls.size
        g.editor.setComposingResult = false
        val known = EngineResult(known = true, complete = true)
        assertTrue(g.engine.replayLast(known))
        assertEquals(markedCalls + 1, g.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", false), g.editor.composingTextCalls.last())
        g.editor.setComposingResult = true
        assertTrue(g.engine.replayLast(known))
        assertEquals(markedCalls + 2, g.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", false), g.editor.composingTextCalls.last())
        assertTrue(g.engine.replayLast(known))
        assertEquals(markedCalls + 2, g.editor.composingTextCalls.size)

        val h = StylingFixture(addWord = true)
        h.type("Xkopr")
        assertTrue(h.engine.deliverLatest(unknownMenuResult()))
        h.editor.setComposingResult = false
        h.session.deleteBackward()
        assertEquals("Xkopr", h.session.composition)
        assertEquals("Xkopr", h.editor.text)
        assertNull(h.session.unknownWord)
        h.session.commitLetter("x")
        assertEquals("Xkoprx", h.session.composition)
        assertEquals("Xkopr", h.editor.text)
        assertTrue(h.styledCalls().none { it.value.isEmpty() })
    }
}
