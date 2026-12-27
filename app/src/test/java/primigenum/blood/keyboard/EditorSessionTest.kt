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

    override fun setComposingText(text: String): Boolean {
        if (!setComposingResult) return false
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
        replaceRange(start, end, text)
        composingStart = start
        composingEnd = start + text.length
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
}
