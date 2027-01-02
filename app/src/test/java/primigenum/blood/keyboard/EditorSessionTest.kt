package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.nio.file.Files
import kotlin.math.abs

private fun defaultResult(request: SuggestionRequest): EngineResult = when (request) {
    is SuggestionRequest.ForWord -> EngineResult(
        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, request.word + "2", 900)),
    )
    is SuggestionRequest.ForNextWord -> EngineResult(nextWords = listOf(NextWord("sig")))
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
    var extractedNullAfterDelete: Boolean = false
    var beforeNull: Boolean = false
    var afterNull: Boolean = false
    var beforeOversized: Boolean = false
    var textBeforeCalls: Int = 0
    var textAfterCalls: Int = 0
    var extractedCalls: Int = 0
    val textBeforeLengths = mutableListOf<Int>()
    val textAfterLengths = mutableListOf<Int>()
    var setSelectionResult: Boolean = true
    var deleteResult: Boolean = true
    var commitResult: Boolean = true
    var setComposingResult: Boolean = true
    var setComposingRegionResult: Boolean = true
    val commitResults = mutableListOf<Boolean>()
    val commitCalls = mutableListOf<String>()
    val commitTextCalls = mutableListOf<CharSequence>()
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
    // Contract variants for hosts that ignore setComposingRegion, keep a surviving
    // composing span after deleteSurroundingText, or remove more than requested.
    var ignoreComposingRegion: Boolean = false
    var keepComposingOnDelete: Boolean = false
    // AOSP BaseInputConnection.deleteSurroundingText widens the deletion to a composing
    // span left of the caret; real EditText hosts (Messages) behave this way.
    var deleteAnchorsAtComposingSpan: Boolean = false
    var deleteExtraBefore: Int = 0
    // Contract variants for hosts that reject finishComposingText or return true
    // while keeping the composing span alive.
    var finishResult: Boolean = true
    var finishKeepsComposing: Boolean = false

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
        textBeforeCalls++
        textBeforeLengths.add(length)
        if (beforeNull) return null
        if (beforeOversized) return "x".repeat(1_000_000)
        val boundary = rangeStart()
        val start = maxOf(0, boundary - length.coerceAtLeast(0))
        return text.substring(start, boundary)
    }

    override fun textAfterCursor(length: Int): String? {
        textAfterCalls++
        textAfterLengths.add(length)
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
        extractedCalls++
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
        if (ignoreComposingRegion) return true
        composingStart = start
        composingEnd = end
        return true
    }

    override fun finishComposingText(): Boolean {
        finishCalls++
        if (!finishResult) return false
        if (!finishKeepsComposing) {
            composingStart = -1
            composingEnd = -1
        }
        return true
    }

    override fun commitText(text: CharSequence): Boolean {
        val plain = text.toString()
        commitCalls.add(plain)
        commitTextCalls.add(text)
        if (commitResults.isNotEmpty()) {
            if (!commitResults.removeAt(0)) return false
        } else if (!commitResult) {
            return false
        }
        if (composingStart >= 0 && composingEnd >= composingStart) {
            val start = composingStart
            val end = composingEnd
            replaceRange(start, end, plain)
            if (keepComposingOnCommit) {
                composingStart = start
                composingEnd = start + plain.length
            } else {
                composingStart = -1
                composingEnd = -1
            }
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
        if (callbackAfterCommit) selectionCallback?.invoke(selStart, selEnd)
        return true
    }

    override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        deleteCalls.add(beforeLength to afterLength)
        if (!deleteResult) return false
        val actuallyBefore = beforeLength + deleteExtraBefore
        if (deleteAnchorsAtComposingSpan) {
            val oldLen = text.length
            var a = minOf(selStart, selEnd).coerceIn(0, oldLen)
            var b = maxOf(selStart, selEnd).coerceIn(0, oldLen)
            if (composingStart >= 0 && composingEnd >= composingStart) {
                val ca = composingStart.coerceIn(0, oldLen)
                val cb = composingEnd.coerceIn(0, oldLen)
                if (ca < a) a = ca
                if (cb > b) b = cb
            }
            val removed = mutableListOf<Pair<Int, Int>>()
            if (beforeLength > 0) {
                val start = (a - actuallyBefore).coerceAtLeast(0)
                if (a > start) {
                    replaceRange(start, a, "")
                    removed.add(start to a)
                }
            }
            if (afterLength > 0) {
                val shift = removed.sumOf { it.second - it.first }
                val base = (b - shift).coerceIn(0, text.length)
                val end = minOf(text.length, base + afterLength)
                if (end > base) {
                    replaceRange(base, end, "")
                    removed.add(base to end)
                }
            }
            fun adjust(pos: Int): Int {
                var p = pos.coerceIn(0, oldLen)
                for ((s, e) in removed) {
                    p = when {
                        p <= s -> p
                        p <= e -> s
                        else -> p - (e - s)
                    }
                }
                return p
            }
            selStart = adjust(selStart)
            selEnd = adjust(selEnd)
            if (composingStart >= 0 && composingEnd >= composingStart) {
                composingStart = adjust(composingStart)
                composingEnd = adjust(composingEnd)
            }
            if (extractedNullAfterDelete) extractedNull = true
            if (callbackAfterDelete) selectionCallback?.invoke(selStart, selEnd)
            return true
        }
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor - actuallyBefore < 0) return false
        val start = cursor - actuallyBefore
        val end = minOf(text.length, cursor + afterLength)
        replaceRange(start, end, "")
        selStart = start
        selEnd = start
        if (!keepComposingOnDelete || composingStart < 0 || composingEnd < composingStart ||
            start <= composingStart
        ) {
            composingStart = -1
            composingEnd = -1
        } else {
            composingEnd = minOf(composingEnd, start)
        }
        if (extractedNullAfterDelete) extractedNull = true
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

    /** Delivers the most recent pending request equal to [request]. */
    fun deliverRequest(request: SuggestionRequest, result: EngineResult): Boolean {
        val index = pending.indexOfLast { it.first == request }
        if (index < 0) return false
        val entry = pending.removeAt(index)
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

private class Fixture(
    text: String = "",
    cursor: Int = text.length,
    addWord: Boolean = false,
    traceClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    rules: PackRules? = null,
    confirmedTapMode: ConfirmedWordTapMode = ConfirmedWordTapMode.OPEN_MENU,
) {
    val editor = FakeEditor(text, cursor)
    val engine = FakeEngine()
    var renderCount: Int = 0
    val session = EditorSession(
        editor = editor,
        rulesProvider = { rules },
        engineProvider = { engine },
        allowAddWord = { addWord },
        onChipsChanged = { renderCount++ },
        traceClockMs = traceClockMs,
        confirmedTapMode = confirmedTapMode,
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
    val spanLength: Int = value.length,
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
    confirmedTapMode: ConfirmedWordTapMode = ConfirmedWordTapMode.OPEN_MENU,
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
        compositionStyler = { text, underline, spanLength ->
            StyledComposition(text, underline, spanLength)
        },
        confirmedTapMode = confirmedTapMode,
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
            EngineResult(nextWords = listOf(NextWord("que")))
        } else {
            defaultResult(request)
        }
    }
    for (c in "Hola") f.session.commitLetter(c.toString())
    f.session.commitBoundary(" ")
    return f
}

private fun setPrivateBoolean(target: Any, fieldName: String, value: Boolean) {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    field.setBoolean(target, value)
}

private fun readPrivateBoolean(target: Any, fieldName: String): Boolean {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    return field.getBoolean(target)
}

private fun readPrivateInt(target: Any, fieldName: String): Int {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    return field.getInt(target)
}

private fun readPrivateString(target: Any, fieldName: String): String? {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    return field.get(target) as String?
}

private fun setPrivateInt(target: Any, fieldName: String, value: Int) {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    field.setInt(target, value)
}

private fun setPrivateField(target: Any, fieldName: String, value: Any?) {
    val field = target.javaClass.getDeclaredField(fieldName)
    field.isAccessible = true
    field.set(target, value)
}

private fun clearHostWriteLogs(editor: FakeEditor) {
    editor.deleteCalls.clear()
    editor.commitCalls.clear()
    editor.commitTextCalls.clear()
    editor.composingTextCalls.clear()
    editor.regionCalls.clear()
    editor.setSelectionCalls.clear()
    editor.dpadCalls.clear()
    editor.finishCalls = 0
    editor.deleteKeyCalls = 0
}

private fun assertNoHostWrites(editor: FakeEditor) {
    assertTrue("deleteCalls=${editor.deleteCalls}", editor.deleteCalls.isEmpty())
    assertTrue("commitCalls=${editor.commitCalls}", editor.commitCalls.isEmpty())
    assertTrue("commitTextCalls=${editor.commitTextCalls}", editor.commitTextCalls.isEmpty())
    assertTrue("composingTextCalls=${editor.composingTextCalls}", editor.composingTextCalls.isEmpty())
    assertTrue("regionCalls=${editor.regionCalls}", editor.regionCalls.isEmpty())
    assertTrue("setSelectionCalls=${editor.setSelectionCalls}", editor.setSelectionCalls.isEmpty())
    assertTrue("dpadCalls=${editor.dpadCalls}", editor.dpadCalls.isEmpty())
    assertEquals(0, editor.deleteKeyCalls)
    assertEquals(0, editor.finishCalls)
}

private fun pendingPlainRewrite(session: EditorSession): Pair<String?, Int> =
    readPrivateString(session, "pendingPlainRewrite") to
        readPrivateInt(session, "plainRewriteRetriesLeft")

private fun underlineSyncPending(session: EditorSession): Boolean =
    readPrivateBoolean(session, "underlineSyncRetryPending")

private fun underlineSyncBudget(session: EditorSession): Int =
    readPrivateInt(session, "underlineSyncRetriesLeft")

// Mirrors TecladoBloodService.addWordToDictionary's post-save rewrite step.
private fun addWordFlow(f: StylingFixture, target: String): PlainRewriteOutcome {
    val outcome = f.session.rewriteConfirmedWordPlainOutcome(target)
    if (outcome != PlainRewriteOutcome.OK) {
        f.session.forgetMarkedUnknownWord(target)
        f.session.schedulePlainRewriteRetry(target, outcome)
    }
    f.session.cancelPending()
    return outcome
}

private fun assertTraceReadDelta(
    create: () -> Fixture,
    action: (Fixture) -> Unit,
    expectedEvents: Int,
) {
    val off = create()
    val offBefore = off.editor.textBeforeCalls
    val offAfter = off.editor.textAfterCalls
    action(off)
    val baseBefore = off.editor.textBeforeCalls - offBefore
    val baseAfter = off.editor.textAfterCalls - offAfter

    val on = create()
    val events = mutableListOf<EditorTraceEvent>()
    on.session.traceSink = { events.add(it) }
    val onBefore = on.editor.textBeforeCalls
    val onAfter = on.editor.textAfterCalls
    action(on)
    val readFree = setOf(
        TraceAction.RESULT,
        TraceAction.HOST,
        TraceAction.STOP,
        TraceAction.WORD_MENU,
        TraceAction.CHIP_DROPPED,
    )
    val snapshotted = events.filter { it.action !in readFree }
    assertEquals(expectedEvents, snapshotted.size)
    snapshotted.forEach { assertNotNull(it.textSnapshot) }
    events.filter { it.action in readFree }.forEach { assertNull(it.textSnapshot) }
    // Snapshots derive from the action's cached pair: tracing adds no extra calls.
    assertEquals(0, (on.editor.textBeforeCalls - onBefore) - baseBefore)
    assertEquals(0, (on.editor.textAfterCalls - onAfter) - baseAfter)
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
        // The first letter also bounds the span that may survive finish after boundary commit.
        assertEquals("holas", f.session.composition)
        assertEquals(listOf(5 to 5, 0 to 4), f.editor.regionCalls)
    }

    @Test
    fun compositionKeptWithWiderCandidateRegionAndResetOnRealMove() {
        val f = Fixture()
        for (c in "hola") f.session.commitLetter(c.toString())
        f.session.commitBoundary(" ")
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("hola", f.session.composition)

        f.session.onUpdateSelection(9, 9, 5, 9)
        assertEquals("hola", f.session.composition)

        // Wider/invalid host candidates region while text and caret still match: keep.
        f.session.onUpdateSelection(9, 9, 4, 9)
        assertEquals("hola", f.session.composition)

        // Real caret move to the earlier identical occurrence: reset.
        f.editor.setCursor(4)
        f.session.onUpdateSelection(4, 4, -1, -1)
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
    fun twoEditCorrectionForFourToSixScalarWordsIsOfferedAsChipAndOnlyAppliesOnTap() {
        // The core emits two-edit corrections with auto=false; the app trusts that flag,
        // so the chip is offered and only a tap applies it, never the boundary.
        for ((typed, corrected) in listOf("pala" to "cola", "perla" to "perro", "pelaar" to "palmar")) {
            val result = EngineResult(
                corrections = listOf(
                    SuggestExItem(SuggestionKind.CORRECTION, corrected, 900, auto = false),
                ),
                known = false,
            )
            val handler: (SuggestionRequest) -> EngineResult = { request ->
                if (request is SuggestionRequest.ForWord && request.word == typed) {
                    result
                } else {
                    defaultResult(request)
                }
            }
            val auto = Fixture()
            auto.session.autocorrectEnabled = true
            auto.engine.handle = handler
            for (c in typed) auto.session.commitLetter(c.toString())
            val chip = auto.correctionChip()
            assertEquals("word=$typed", SuggestionChip(corrected, SuggestionKind.CORRECTION, 900, false), chip)
            auto.session.commitBoundary(" ")
            // A two-edit correction is never applied at the boundary without a tap.
            assertEquals("word=$typed", "$typed ", auto.editor.text)

            val tap = Fixture()
            tap.engine.handle = handler
            for (c in typed) tap.session.commitLetter(c.toString())
            val tappedChip = tap.correctionChip()
            assertEquals("word=$typed", SuggestionChip(corrected, SuggestionKind.CORRECTION, 900, false), tappedChip)
            assertEquals("word=$typed", ChipApplyOutcome.Inserted("$corrected "), tap.session.tapChip(tappedChip!!))
            assertEquals("word=$typed", "$corrected ", tap.editor.text)
        }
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
    fun delayedSelectionCallbackKeepsCompositionAndPrefixChipApplies() {
        val f = prefixHarness()
        for (c in "deber") f.session.commitLetter(c.toString())
        f.session.deleteBackward()
        f.session.commitLetter("r")
        assertEquals("deber", f.editor.text)
        assertEquals("deber", f.session.composition)

        // Stale callback from the previous composition: region 0..4, cursor 4 while the
        // real host text still ends with "deber" at the caret.
        f.session.onUpdateSelection(4, 4, 0, 4)
        assertEquals("deber", f.session.composition)
        assertEquals(5, f.session.selEnd)
        assertEquals("deber", f.editor.text)
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)

        val outcome = f.session.tapChip(chip!!)
        assertEquals(ChipApplyOutcome.Inserted("deberías "), outcome)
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

        // Over a committed word (no active composition) a PREFIX that does not strictly
        // extend the typed word is not offered at all: ChipCommit.decide would ignore it.
        val nonExtending = Fixture("hola", 4)
        nonExtending.engine.handle = { request -> prefixResult(request, "cosas") }
        nonExtending.syncAndRequest()
        assertTrue(nonExtending.session.chips.none { it.kind == SuggestionKind.PREFIX })
        assertEquals("hola", nonExtending.editor.text)
        assertTrue(nonExtending.editor.deleteCalls.isEmpty())
        assertTrue(nonExtending.editor.commitCalls.isEmpty())
    }

    @Test
    fun compositionActivePrefixChipIgnoresExactDuplicateAndInsertsPredictions() {
        // Prefix predictions that are not the typed word keep the 0.1.29 insert path
        // with an active composition (accent/typo predictions stay insertable).
        val prediction = Fixture()
        prediction.engine.handle = { request -> prefixResult(request, "cosas") }
        for (c in "deber") prediction.session.commitLetter(c.toString())
        assertEquals("deber", prediction.session.composition)
        val other = prediction.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(other)
        assertEquals(ChipApplyOutcome.Inserted("cosas "), prediction.session.tapChip(other!!))
        assertEquals("cosas ", prediction.editor.text)

        val exactHarness = Fixture()
        exactHarness.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    prefixes = listOf(
                        SuggestExItem(SuggestionKind.PREFIX, "deber", 0),
                        SuggestExItem(SuggestionKind.PREFIX, "deberías", 0),
                    ),
                    known = true,
                )
            } else {
                EngineResult()
            }
        }
        for (c in "deber") exactHarness.session.commitLetter(c.toString())
        assertEquals("deber", exactHarness.session.composition)
        assertTrue(
            exactHarness.session.chips.none {
                it.kind == SuggestionKind.PREFIX && it.text == "deber"
            },
        )
        val exactRegions = exactHarness.editor.regionCalls.size
        assertEquals(
            ChipApplyOutcome.Ignored,
            exactHarness.session.tapChip(SuggestionChip("deber", SuggestionKind.PREFIX)),
        )
        assertEquals("deber", exactHarness.editor.text)
        assertEquals("deber", exactHarness.session.composition)
        assertTrue(exactHarness.editor.deleteCalls.isEmpty())
        assertTrue(exactHarness.editor.commitCalls.isEmpty())
        assertEquals(exactRegions, exactHarness.editor.regionCalls.size)

        val extended = exactHarness.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(extended)
        assertEquals("deberías", extended!!.text)
        assertEquals(ChipApplyOutcome.Inserted("deberías "), exactHarness.session.tapChip(extended))
        assertEquals("deberías ", exactHarness.editor.text)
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
    fun commitLetterAfterDelayedSelectionCallbackKeepsWord() {
        val f = Fixture()
        for (c in "deber") f.session.commitLetter(c.toString())
        f.session.onUpdateSelection(4, 4, 0, 4)
        assertEquals("deber", f.session.composition)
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
    fun commitLetterWithIgnoredComposingRegionRollsBackDuplicate() {
        val f = Fixture("deber", 5)
        f.editor.ignoreComposingRegion = true
        f.session.commitLetter("a")
        assertEquals("debera", f.editor.text)
        assertEquals("a", f.session.composition)
        // The rollback close leaves the span pending; the fallback letter bounds it at the caret.
        assertEquals(listOf(0 to 5, 5 to 5), f.editor.regionCalls)
        assertTrue(f.editor.deleteCalls.contains(6 to 0))
        assertEquals(SuggestionRequest.ForWord("a", false), f.engine.requests.last())
        assertEquals(6, f.session.selStart)
        assertEquals(6, f.session.selEnd)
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
    fun fieldStartTrackerKeepsStateOnSameConnectionRegardlessOfRestartFlag() {
        val tracker = FieldStartTracker()
        assertTrue(tracker.shouldReset("conn-a", restarting = false))
        assertFalse(tracker.shouldReset("conn-a", restarting = true))
        // onStartInput followed by onStartInputView on the same connection is one field.
        assertFalse(tracker.shouldReset("conn-a", restarting = false))
        assertTrue(tracker.shouldReset("conn-b", restarting = true))
        assertFalse(tracker.shouldReset("conn-b", restarting = true))
        assertFalse(tracker.shouldReset("conn-b", restarting = false))
        assertTrue(tracker.shouldReset("conn-a", restarting = true))
        assertTrue(tracker.shouldReset(null, restarting = true))
        assertTrue(tracker.shouldReset(null, restarting = false))
        tracker.clear()
        assertTrue(tracker.shouldReset("conn-a", restarting = true))
        assertFalse(tracker.shouldReset("conn-a", restarting = true))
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
    fun chipWithActiveCompositionClosesCompositionThenDeletes() {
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
        assertEquals(1, f.editor.finishCalls)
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
        assertEquals(listOf(TraceAction.RESULT, TraceAction.LETTER), events.map { it.action })
        assertEquals("x", events.last().char)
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
        f.session.traceEnter()

        val typed = events.filter { it.action != TraceAction.RESULT && it.action != TraceAction.HOST }
        assertEquals(
            listOf(
                TraceAction.LETTER,
                TraceAction.LETTER,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
                TraceAction.BOUNDARY,
            ),
            typed.map { it.action },
        )
        assertEquals(listOf("H", "o"), typed.take(2).map { it.char })
        assertEquals(" ", typed[2].char)
        assertEquals("space", typed[2].kind)
        assertEquals(".", typed[3].char)
        assertEquals("punct", typed[3].kind)
        assertEquals("\n", typed[4].char)
        assertEquals("enter", typed[4].kind)
        assertEquals("\n", typed[5].char)
        assertEquals("enter", typed[5].kind)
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
        val tap = events.filter { it.textSnapshot != null }
        assertEquals(listOf(TraceAction.CHIP, TraceAction.COMMIT), tap.map { it.action })
        assertEquals("CORRECTION", tap[0].kind)
        assertEquals(1, tap[0].slot)
        assertEquals("hola2", tap[0].label)
        assertEquals("replace", tap[1].kind)
        assertEquals("hola2", tap[1].label)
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
        val tap = events.filter { it.textSnapshot != null }
        assertEquals(listOf(TraceAction.CHIP, TraceAction.COMMIT), tap.map { it.action })
        assertEquals("CORRECTION", tap[0].kind)
        assertEquals(1, tap[0].slot)
        assertEquals("Hola2", tap[0].label)
        assertEquals("insert", tap[1].kind)
        assertEquals("Hola2", tap[1].label)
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
        val snap = events.filter { it.textSnapshot != null }
        assertEquals(listOf(TraceAction.CHIP), snap.map { it.action })
        assertEquals("CORRECTION", snap[0].kind)
        assertEquals(1, snap[0].slot)
        assertEquals("hola2", snap[0].label)
        assertEquals("hola", f.editor.text)
    }

    @Test
    fun traceStaleChipTapAndAddWordChipTapEmitDroppedDiagnosticsOnly() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val stale = f.session.chips.first()
        f.session.commitLetter("s")
        assertFalse(f.session.isCurrentChip(stale))
        val staleEvents = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { staleEvents.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(stale))
        val drop = staleEvents.single()
        assertEquals(TraceAction.CHIP_DROPPED, drop.action)
        assertEquals("CORRECTION", drop.kind)
        // A stale chip no longer occupies any current strip slot.
        assertNull(drop.slot)
        assertEquals("not_current", drop.reason)
        assertNull(drop.label)
        assertNull(drop.textSnapshot)
        assertEquals("holas", f.session.composition)
        assertEquals(5L, drop.compositionLen)
        assertEquals(5L, drop.wordLen)

        val g = Fixture(addWord = true)
        g.engine.handle = { EngineResult() }
        for (c in "ca") g.session.commitLetter(c.toString())
        val addChip = g.session.chips.first { it.kind == SuggestionKind.ADD_WORD }
        val addEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { addEvents.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, g.session.tapChip(addChip))
        val addDrop = addEvents.single()
        assertEquals(TraceAction.CHIP_DROPPED, addDrop.action)
        assertEquals("ADD_WORD", addDrop.kind)
        assertNull(addDrop.slot)
        assertEquals("other", addDrop.reason)
        assertNull(addDrop.label)
        assertNull(addDrop.textSnapshot)
    }

    @Test
    fun traceAddWordEmitsAddWordWithVisibleSlotLabelAndSnapshotWithoutTouchingText() {
        val f = Fixture(addWord = true)
        f.engine.handle = { EngineResult() }
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "ca") f.session.commitLetter(c.toString())
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.ADD_WORD }
        assertNotNull(chip)
        // The unknown word takes slot 0 and the free slot shows the visible ADD_WORD chip.
        assertNotNull(f.session.unknownWord)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("ca"),
                SuggestionSlot.Chip(SuggestionChip("ca", SuggestionKind.ADD_WORD)),
                SuggestionSlot.Empty,
            ),
            visibleStripSlots(f.session.chips, f.session.unknownWord, suggestionsEnabled = true),
        )

        events.clear()
        val beforeCalls = f.editor.textBeforeCalls
        val afterCalls = f.editor.textAfterCalls
        f.session.traceAddWord(chip!!)
        assertEquals(beforeCalls, f.editor.textBeforeCalls)
        assertEquals(afterCalls, f.editor.textAfterCalls)
        assertEquals(listOf(TraceAction.ADD_WORD), events.map { it.action })
        assertEquals(1, events[0].slot)
        assertEquals("ca", events[0].label)
        assertEquals(TraceTextSnapshot("ca", ""), events[0].textSnapshot)
        assertNull(events[0].char)
        assertNull(events[0].kind)
        assertEquals("ca", f.editor.text)
        assertEquals("ca", f.session.composition)
    }

    @Test
    fun unknownWordWithOneEngineChipShowsAddWordRightAndKeepsMenu() {
        val f = Fixture(addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "casa", 900)),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "ca") f.session.commitLetter(c.toString())
        val state = f.session.unknownWord ?: error("unknown word expected")
        val add = f.session.chips.single { it.kind == SuggestionKind.ADD_WORD }
        val slots = visibleStripSlots(f.session.chips, state, f.session.suggestionsEnabled)
        assertEquals(
            listOf(
                SuggestionSlot.UnknownWord("ca"),
                SuggestionSlot.Chip(SuggestionChip("casa", SuggestionKind.CORRECTION, 900)),
                SuggestionSlot.Chip(add),
            ),
            slots,
        )
        assertEquals("+ A\u00f1adir \u00abca\u00bb", SuggestionPolicy.chipLabel(add))
        val resultEvent = events.last { it.action == TraceAction.RESULT }
        assertEquals(
            listOf(TraceChip("CORRECTION", 1, "casa", score = 900), TraceChip("ADD_WORD", 2, "ca")),
            resultEvent.chips,
        )
        // The unknown-word chip still opens the menu with Add and Dismiss rows.
        assertTrue(WordMenuInteraction.open(state, suggestionsEnabled = true).open)
        val addRow = state.menu.single { it.kind == WordMenuItemKind.ADD_WORD }
        assertEquals("ca", addRow.text)
        assertEquals(WordMenuItemKind.DISMISS, state.menu.last().kind)
        // Tapping ADD_WORD in the session never edits text; the service runs the add flow.
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(add))
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(addRow))
        assertEquals("ca", f.editor.text)
        assertEquals("ca", f.session.composition)
        assertEquals(state, f.session.unknownWord)
        // The add word trace reports the visible strip slot.
        events.clear()
        f.session.traceAddWord(add)
        assertEquals(listOf(TraceAction.ADD_WORD), events.map { it.action })
        assertEquals(2, events[0].slot)
        assertEquals("ca", events[0].label)
    }

    @Test
    fun traceChipsMatchVisibleStripSlotsAcrossChipAndUnknownStates() {
        fun stripChips(f: Fixture, suggestions: Boolean = f.session.suggestionsEnabled): List<TraceChip> =
            visibleStripSlots(f.session.chips, f.session.unknownWord, suggestions)
                .mapIndexedNotNull { slot, cell ->
                    val chip = (cell as? SuggestionSlot.Chip)?.chip ?: return@mapIndexedNotNull null
                    TraceChip(chip.kind.name, slot, chip.text, chip.origin.traceName, chip.score)
                }

        fun deliver(f: Fixture, result: EngineResult): List<TraceChip> {
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            f.syncAndRequest()
            assertTrue(f.engine.deliverLatest(result))
            val resultEvent = events.last { it.action == TraceAction.RESULT }
            val state = TraceStateBuilder.build(
                editor = f.editor,
                session = f.session,
                pack = null,
                engine = null,
                autocorrect = false,
                suggestions = f.session.suggestionsEnabled,
                rules = null,
            )
            val expected = stripChips(f)
            assertEquals(expected, resultEvent.chips)
            assertEquals(expected, state.chips)
            return resultEvent.chips!!
        }

        run {
            val f = Fixture("hola", 4)
            f.engine.autoRespond = false
            assertTrue(deliver(f, EngineResult()).isEmpty())
            assertTrue(stripChips(f).isEmpty())
        }
        run {
            val f = Fixture("hola", 4)
            f.engine.autoRespond = false
            assertEquals(
                listOf(TraceChip("CORRECTION", 1, "hola2", score = 900)),
                deliver(f, correctionResult("hola")),
            )
        }
        run {
            val f = Fixture("hola", 4)
            f.engine.autoRespond = false
            val result = EngineResult(
                corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "cor1", 900)),
                splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "ho la", 800)),
            )
            assertEquals(
                listOf(
                    TraceChip("SPLIT", 0, "ho la", score = 800),
                    TraceChip("CORRECTION", 1, "cor1", score = 900),
                ),
                deliver(f, result),
            )
        }
        run {
            val f = Fixture("hola", 4)
            f.engine.autoRespond = false
            val result = EngineResult(
                corrections = listOf("cor1", "cor2", "cor3", "cor4").map {
                    SuggestExItem(SuggestionKind.CORRECTION, it, 900)
                },
            )
            // The chip list overflows: only three chips reach both the strip and the trace.
            assertEquals(
                listOf(
                    TraceChip("CORRECTION", 0, "cor2", score = 900),
                    TraceChip("CORRECTION", 1, "cor1", score = 900),
                    TraceChip("CORRECTION", 2, "cor3", score = 900),
                ),
                deliver(f, result),
            )
        }
        run {
            val f = Fixture(addWord = true)
            f.engine.autoRespond = false
            f.engine.handle = { request ->
                if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else EngineResult()
            }
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            for (c in "Xkopr") f.session.commitLetter(c.toString())
            assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
            val resultEvent = events.last { it.action == TraceAction.RESULT }
            assertEquals(
                listOf(
                    TraceChip("SPLIT", 1, "Xko pr", score = 70),
                    TraceChip("PREFIX", 2, "Xkopra", score = 60),
                ),
                resultEvent.chips,
            )
            assertEquals(
                listOf(
                    SuggestionSlot.UnknownWord("Xkopr"),
                    SuggestionSlot.Chip(SuggestionChip("Xko pr", SuggestionKind.SPLIT, 70, false)),
                    SuggestionSlot.Chip(SuggestionChip("Xkopra", SuggestionKind.PREFIX, 60, false)),
                ),
                visibleStripSlots(f.session.chips, f.session.unknownWord, true),
            )
            // ADD_WORD stays in the menu even though it is present in the session chip list.
            assertTrue(f.session.chips.any { it.kind == SuggestionKind.ADD_WORD })
            assertEquals(stripChips(f), resultEvent.chips)
        }
        run {
            // Unknown word with no engine chips: the free slot shows ADD_WORD in both the
            // strip and the trace state.
            val f = Fixture(addWord = true)
            f.engine.handle = { EngineResult() }
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            for (c in "ca") f.session.commitLetter(c.toString())
            val resultEvent = events.last { it.action == TraceAction.RESULT }
            assertEquals(listOf(TraceChip("ADD_WORD", 1, "ca")), resultEvent.chips)
            assertEquals(
                listOf(
                    SuggestionSlot.UnknownWord("ca"),
                    SuggestionSlot.Chip(SuggestionChip("ca", SuggestionKind.ADD_WORD)),
                    SuggestionSlot.Empty,
                ),
                visibleStripSlots(f.session.chips, f.session.unknownWord, true),
            )
            assertTrue(f.session.chips.any { it.kind == SuggestionKind.ADD_WORD })
            assertEquals(stripChips(f), resultEvent.chips)
        }
        run {
            // Suggestions disabled gates both the strip and the trace state to no chips.
            val f = Fixture("hola", 4)
            f.engine.autoRespond = false
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            f.syncAndRequest()
            assertTrue(f.engine.deliverLatest(correctionResult("hola")))
            assertFalse(f.session.chips.isEmpty())
            f.session.suggestionsEnabled = false
            val state = TraceStateBuilder.build(
                editor = f.editor,
                session = f.session,
                pack = null,
                engine = null,
                autocorrect = false,
                suggestions = false,
                rules = null,
            )
            assertTrue(state.chips.isEmpty())
            assertEquals(
                listOf(SuggestionSlot.Empty, SuggestionSlot.Empty, SuggestionSlot.Empty),
                visibleStripSlots(f.session.chips, f.session.unknownWord, false),
            )
            assertTrue(stripChips(f).isEmpty())
        }
    }

    @Test
    fun traceEnterBoundaryEmitsAfterCommitWithPostCommitTextAndNoExtraReads() {
        val f = Fixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "hola") f.session.commitLetter(c.toString())
        events.clear()

        val pending = f.session.onEnter()
        assertEquals("hola", pending)
        // No BOUNDARY until the service has committed and traced the Enter.
        assertTrue(events.none { it.action == TraceAction.BOUNDARY })
        val payload = f.session.enterCommitText(pending!!)
        assertTrue(f.editor.commitText(payload))
        f.session.confirmEnterCommit(pending)
        f.session.noteDirectHostWrite()
        // Fallback newline when the host does not honor the editor action.
        assertTrue(f.editor.commitText("\n"))
        f.session.noteDirectHostWrite()
        f.session.requestSuggestions()
        assertEquals("hola\n", f.editor.text)

        val beforeCalls = f.editor.textBeforeCalls
        val afterCalls = f.editor.textAfterCalls
        f.session.traceEnter()
        assertEquals(beforeCalls, f.editor.textBeforeCalls)
        assertEquals(afterCalls, f.editor.textAfterCalls)
        val boundary = events.single { it.action == TraceAction.BOUNDARY }
        assertEquals("\n", boundary.char)
        assertEquals("enter", boundary.kind)
        assertEquals("hola", boundary.word)
        assertEquals(TraceTextSnapshot("hola\n", ""), boundary.textSnapshot)
        // A second traceEnter without a new Enter never duplicates the event.
        f.session.traceEnter()
        assertEquals(1, events.count { it.action == TraceAction.BOUNDARY })
    }

    @Test
    fun traceBoundaryCommitCapturesCompositionWord() {
        val f = Fixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "hola") f.session.commitLetter(c.toString())
        events.clear()

        f.session.commitBoundary(" ")
        val boundary = events.single { it.action == TraceAction.BOUNDARY }
        assertEquals(" ", boundary.char)
        assertEquals("space", boundary.kind)
        assertEquals("hola", boundary.word)

        events.clear()
        f.session.commitBoundary(".")
        val punct = events.single { it.action == TraceAction.BOUNDARY }
        assertEquals(".", punct.char)
        assertEquals("", punct.word)
    }

    @Test
    fun traceEnterBoundaryWithoutCompositionKeepsWordEmpty() {
        val f = Fixture("hola ", 5)
        f.syncAndRequest()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        events.clear()

        assertNull(f.session.onEnter())
        f.session.traceEnter()
        val boundary = events.single { it.action == TraceAction.BOUNDARY }
        assertEquals("\n", boundary.char)
        assertEquals("enter", boundary.kind)
        assertEquals("", boundary.word)
    }

    @Test
    fun traceChipReplaceCommitCarriesCommittedWord() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))
        val commit = events.single { it.action == TraceAction.COMMIT }
        assertEquals("replace", commit.kind)
        assertEquals("hola2", commit.word)
    }

    @Test
    fun traceChipInsertCommitCarriesCommittedWord() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
        val commit = events.single { it.action == TraceAction.COMMIT }
        assertEquals("insert", commit.kind)
        assertEquals("Hola2", commit.word)
    }

    @Test
    fun committedTraceWordStripsTrailingBoundaryAndKeepsTrailingToken() {
        assertEquals("a", committedTraceWord("a"))
        assertEquals("", committedTraceWord(" "))
        assertEquals("", committedTraceWord("."))
        assertEquals("hola", committedTraceWord("hola "))
        assertEquals("hola", committedTraceWord("hola"))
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
        val first = events.filter { it.action == TraceAction.SELECTION }
        assertEquals(1, first.size)
        assertEquals("collapse", first[0].kind)

        events.clear()
        f.session.onUpdateSelection(1, 3, -1, -1)
        val second = events.filter { it.action == TraceAction.SELECTION }
        assertEquals(1, second.size)
        assertEquals("range", second[0].kind)
    }

    @Test
    fun traceTextReadsShareOneCachedSnapshotPairPerAction() {
        assertTraceReadDelta({ Fixture("Por ", 5) }, { it.session.commitLetter("a") }, 1)
        assertTraceReadDelta({ Fixture("hola", 4) }, { it.session.commitBoundary(" ") }, 1)
        assertTraceReadDelta({ Fixture("hola", 4) }, { it.session.deleteBackward() }, 1)
        assertTraceReadDelta(
            { Fixture("hola", 4) },
            {
                it.session.onEnter()
                it.session.traceEnter()
            },
            1,
        )
        assertTraceReadDelta(
            { Fixture("hola", 4) },
            { it.session.onUpdateSelection(1, 3, -1, -1) },
            1,
        )
        assertTraceReadDelta(
            {
                Fixture(addWord = true).also { f ->
                    f.engine.handle = { EngineResult() }
                    for (c in "ca") f.session.commitLetter(c.toString())
                }
            },
            { f ->
                val chip = f.session.chips.first { it.kind == SuggestionKind.ADD_WORD }
                f.session.traceAddWord(chip)
            },
            1,
        )
        assertTraceReadDelta(
            { Fixture("hola", 4).also { it.syncAndRequest() } },
            { f -> f.session.tapChip(f.session.chips.first()) },
            2,
        )
    }

    @Test
    fun traceOffNeverRequestsSnapshotTextLengths() {
        val f = Fixture("Por ", 5)
        f.session.commitLetter("a")
        f.session.commitBoundary(" ")
        f.session.deleteBackward()
        f.session.onEnter()
        f.session.traceEnter()
        f.session.onUpdateSelection(1, 3, -1, -1)
        assertNull(f.editor.textBeforeLengths.firstOrNull { it == TraceRecorder.MAX_BEFORE_SCALARS })
        assertNull(f.editor.textAfterLengths.firstOrNull { it == TraceRecorder.MAX_AFTER_SCALARS })

        val g = Fixture("hola", 4)
        g.syncAndRequest()
        val chip = g.session.chips.first()
        g.editor.textBeforeLengths.clear()
        g.editor.textAfterLengths.clear()
        g.session.tapChip(chip)
        assertNull(g.editor.textBeforeLengths.firstOrNull { it == TraceRecorder.MAX_BEFORE_SCALARS })
        assertNull(g.editor.textAfterLengths.firstOrNull { it == TraceRecorder.MAX_AFTER_SCALARS })
    }

    @Test
    fun traceChipSnapshotsUseLiveReadPairsAndMatchLiveText() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val beforeSnapshots = f.editor.textBeforeLengths.count {
            it == TraceRecorder.MAX_BEFORE_SCALARS
        }
        val afterSnapshots = f.editor.textAfterLengths.count {
            it == TraceRecorder.MAX_AFTER_SCALARS
        }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))
        val tap = events.filter { it.textSnapshot != null }
        assertEquals(listOf(TraceAction.CHIP, TraceAction.COMMIT), tap.map { it.action })
        // One max-sized pair seeds the live pre-chip snapshot and one feeds the post-commit
        // request; both reuse the action's existing call sites (OFF keeps minimal lengths).
        assertEquals(
            beforeSnapshots + 2,
            f.editor.textBeforeLengths.count { it == TraceRecorder.MAX_BEFORE_SCALARS },
        )
        assertEquals(
            afterSnapshots + 2,
            f.editor.textAfterLengths.count { it == TraceRecorder.MAX_AFTER_SCALARS },
        )
        val chipSnapshot = tap[0].textSnapshot!!
        val commitSnapshot = tap[1].textSnapshot!!
        assertEquals(TraceTextSnapshot("hola", ""), chipSnapshot)
        assertEquals(TraceTextSnapshot("hola2 ", ""), commitSnapshot)
        assertEquals(chipSnapshot.after, commitSnapshot.after)
        val live = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
        )
        assertEquals(live.textBefore, commitSnapshot.before)
        assertEquals(live.textAfter, commitSnapshot.after)

        val g = Fixture()
        for (c in "Hola") g.session.commitLetter(c.toString())
        val insertChip = g.correctionChip()
        assertNotNull(insertChip)
        val insertEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { insertEvents.add(it) }
        val insertBeforeSnapshots = g.editor.textBeforeLengths.count {
            it == TraceRecorder.MAX_BEFORE_SCALARS
        }
        val insertAfterSnapshots = g.editor.textAfterLengths.count {
            it == TraceRecorder.MAX_AFTER_SCALARS
        }
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), g.session.tapChip(insertChip!!))
        val insertTap = insertEvents.filter { it.textSnapshot != null }
        assertEquals(2, insertTap.size)
        assertEquals(
            insertBeforeSnapshots + 2,
            g.editor.textBeforeLengths.count { it == TraceRecorder.MAX_BEFORE_SCALARS },
        )
        assertEquals(
            insertAfterSnapshots + 2,
            g.editor.textAfterLengths.count { it == TraceRecorder.MAX_AFTER_SCALARS },
        )
        assertEquals(TraceTextSnapshot("Hola", ""), insertTap[0].textSnapshot)
        assertEquals(TraceTextSnapshot("Hola2 ", ""), insertTap[1].textSnapshot)
        val liveInsert = TraceStateBuilder.build(
            editor = g.editor,
            session = g.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
        )
        assertEquals(liveInsert.textBefore, insertTap[1].textSnapshot!!.before)
        assertEquals(liveInsert.textAfter, insertTap[1].textSnapshot!!.after)
    }

    @Test
    fun traceSnapshotUsesBoundedBeforeAndAfterLengths() {
        val f = Fixture("x".repeat(400), 400)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.session.commitLetter("a")
        val first = events.filter { it.textSnapshot != null }.single().textSnapshot!!
        assertEquals("x".repeat(255) + "a", first.before)
        assertEquals("", first.after)

        val g = Fixture("a".repeat(300) + "b".repeat(100), 300)
        val selectionEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { selectionEvents.add(it) }
        g.session.onUpdateSelection(299, 299, -1, -1)
        val second = selectionEvents.filter { it.textSnapshot != null }.single().textSnapshot!!
        assertEquals("a".repeat(256), second.before)
        assertEquals("b".repeat(64), second.after)
    }

    @Test
    fun traceStateBuilderWithSnapshotSkipsReadsAndKeepsOldSignature() {
        val f = Fixture("hola mundo", 4)
        f.syncAndRequest()
        f.editor.textBeforeCalls = 0
        f.editor.textAfterCalls = 0
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        val snapshot = TraceTextSnapshot("hola", " mundo")
        val fromSnapshot = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
            snapshot = snapshot,
        )
        assertEquals(0, f.editor.textBeforeCalls)
        assertEquals(0, f.editor.textAfterCalls)
        assertTrue(f.editor.textBeforeLengths.isEmpty())
        assertTrue(f.editor.textAfterLengths.isEmpty())
        val live = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
        )
        assertEquals(live, fromSnapshot)
        assertEquals(1, f.editor.textBeforeCalls)
        assertEquals(1, f.editor.textAfterCalls)
        f.editor.beforeNull = true
        f.editor.afterNull = true
        val withNullEditor = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
            snapshot = snapshot,
        )
        assertEquals(live, withNullEditor)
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
        val gated = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = pack,
            engine = null,
            autocorrect = true,
            suggestions = false,
            rules = null,
        )
        assertEquals("uno dos tr", gated.textBefore)
        assertEquals("", gated.textAfter)
        assertEquals("tr", gated.word)
        assertEquals("tr", gated.composition)
        assertEquals("dos", gated.prev1)
        assertEquals("uno", gated.prev2)
        assertEquals("ForWord", gated.request)
        // Same predicate as the strip: suggestions disabled shows no chips at all.
        assertTrue(gated.chips.isEmpty())
        assertEquals("es 0.2.3", gated.pack)
        assertEquals("", gated.engine)
        assertTrue(gated.autocorrect)
        assertFalse(gated.suggestions)

        val state = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = pack,
            engine = null,
            autocorrect = true,
            suggestions = true,
            rules = null,
        )
        assertEquals(listOf(TraceChip("CORRECTION", 1, "tres", score = 900)), state.chips)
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
            assertTrue(lines[0].contains("\"format\":\"bloodboard-traces-v2\""))
            assertTrue(lines[1].contains("\"action\":\"CHIP\""))
            assertTrue(lines[1].contains("\"kind\":\"CORRECTION\""))
            assertTrue(lines[1].contains("\"slot\":1"))
            assertTrue(lines[1].contains("\"label\":\"hola2\""))
            assertTrue(lines[1].contains("\"request\":\"ForWord\""))
            assertTrue(lines[1].contains("\"before\":\"hola\""))
            assertTrue(
                lines[1].contains(
                    "{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola2\"," +
                        "\"origin\":\"unknown\",\"score\":900}",
                ),
            )
            assertTrue(lines[2].contains("\"action\":\"COMMIT\""))
            assertTrue(lines[2].contains("\"kind\":\"replace\""))
            assertTrue(lines[3].contains("\"action\":\"LETTER\""))
            assertTrue(lines[3].contains("\"char\":\"a\""))
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun porCuertoFixture(configure: (FakeEditor) -> Unit = {}): Fixture {
        val f = Fixture("Por ", 5)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "cuerto") {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "cierto", 900)),
                    known = false,
                )
            } else {
                defaultResult(request)
            }
        }
        for (c in "cuerto") f.session.commitLetter(c.toString())
        configure(f.editor)
        return f
    }

    @Test
    fun porCuertoChipLeavesPorCiertoOnStandardWiderAndRegionIgnoringHosts() {
        val standard = porCuertoFixture()
        assertEquals("Por cuerto", standard.editor.text)
        assertEquals("cuerto", standard.session.composition)
        val standardChip = standard.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(standardChip)
        assertEquals(
            ChipApplyOutcome.Inserted("cierto "),
            standard.session.tapChip(standardChip!!),
        )
        assertEquals("Por cierto ", standard.editor.text)
        assertEquals(listOf(6 to 0), standard.editor.deleteCalls)
        assertEquals(listOf("cierto "), standard.editor.commitCalls)
        assertTrue(standard.editor.finishCalls >= 1)
        assertEquals("", standard.session.composition)

        val wider = porCuertoFixture { editor ->
            editor.composingStart = 0
            editor.composingEnd = 10
            editor.keepComposingOnDelete = true
        }
        val widerChip = wider.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(widerChip)
        assertEquals(
            ChipApplyOutcome.Inserted("cierto "),
            wider.session.tapChip(widerChip!!),
        )
        assertEquals("Por cierto ", wider.editor.text)
        assertTrue(wider.editor.finishCalls >= 1)

        val ignoring = porCuertoFixture { editor ->
            editor.ignoreComposingRegion = true
            editor.composingStart = 0
            editor.composingEnd = 10
            editor.keepComposingOnDelete = true
        }
        val ignoringChip = ignoring.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(ignoringChip)
        assertEquals(
            ChipApplyOutcome.Inserted("cierto "),
            ignoring.session.tapChip(ignoringChip!!),
        )
        assertEquals("Por cierto ", ignoring.editor.text)
    }

    @Test
    fun chipAbortsAndRestoresTextWhenHostDeletesMoreOrLessThanRequested() {
        val over = porCuertoFixture { it.deleteExtraBefore = 2 }
        val overChip = over.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(overChip)
        assertEquals(ChipApplyOutcome.Ignored, over.session.tapChip(overChip!!))
        assertEquals("Por cuerto", over.editor.text)
        assertEquals(listOf(6 to 0), over.editor.deleteCalls)
        assertEquals(listOf("r cuerto"), over.editor.commitCalls)
        assertEquals("", over.session.composition)

        val under = porCuertoFixture { it.deleteExtraBefore = -2 }
        val underChip = under.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(underChip)
        assertEquals(ChipApplyOutcome.Ignored, under.session.tapChip(underChip!!))
        assertEquals("Por cuerto", under.editor.text)
        assertEquals(listOf(6 to 0), under.editor.deleteCalls)
        assertEquals(listOf("erto"), under.editor.commitCalls)
        assertEquals("", under.session.composition)
    }

    @Test
    fun chipAbortsAndRestoresTextWhenExtractedSelectionIsNull() {
        for (extra in listOf(2, -2)) {
            val insert = porCuertoFixture {
                it.deleteExtraBefore = extra
                it.extractedNull = true
            }
            val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
            assertNotNull(insertChip)
            val insertEvents = mutableListOf<EditorTraceEvent>()
            insert.session.traceSink = { insertEvents.add(it) }
            var insertApplied = false
            assertEquals(
                ChipApplyOutcome.Ignored,
                insert.session.tapChip(insertChip!!) { insertApplied = true },
            )
            assertFalse(insertApplied)
            assertEquals("Por cuerto", insert.editor.text)
            assertEquals(listOf(6 to 0), insert.editor.deleteCalls)
            assertEquals("", insert.session.composition)
            assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })

            val replace = Fixture("Por hola", 8)
            replace.syncAndRequest()
            replace.editor.deleteExtraBefore = extra
            replace.editor.extractedNull = true
            val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(replaceChip)
            val replaceEvents = mutableListOf<EditorTraceEvent>()
            replace.session.traceSink = { replaceEvents.add(it) }
            var replaceApplied = false
            assertEquals(
                ChipApplyOutcome.Ignored,
                replace.session.tapChip(replaceChip!!) { replaceApplied = true },
            )
            assertFalse(replaceApplied)
            assertEquals("Por hola", replace.editor.text)
            assertEquals(listOf(4 to 0), replace.editor.deleteCalls)
            assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
        }
    }

    @Test
    fun chipAbortsWithoutEditingWhenFinishComposingTextFails() {
        val insert = porCuertoFixture {
            it.composingStart = 0
            it.composingEnd = 10
            it.keepComposingOnDelete = true
            it.finishResult = false
        }
        val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
        assertNotNull(insertChip)
        val insertComposingCalls = insert.editor.composingTextCalls.size
        val insertEvents = mutableListOf<EditorTraceEvent>()
        insert.session.traceSink = { insertEvents.add(it) }
        var insertApplied = false
        assertEquals(
            ChipApplyOutcome.Ignored,
            insert.session.tapChip(insertChip!!) { insertApplied = true },
        )
        assertFalse(insertApplied)
        assertEquals("Por cuerto", insert.editor.text)
        assertEquals(insertComposingCalls, insert.editor.composingTextCalls.size)
        assertTrue(insert.editor.deleteCalls.isEmpty())
        assertTrue(insert.editor.commitCalls.isEmpty())
        assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })

        val replace = Fixture("Por hola", 8)
        replace.syncAndRequest()
        replace.editor.composingStart = 0
        replace.editor.composingEnd = 8
        replace.editor.keepComposingOnDelete = true
        replace.editor.finishResult = false
        val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(replaceChip)
        val replaceComposingCalls = replace.editor.composingTextCalls.size
        val replaceEvents = mutableListOf<EditorTraceEvent>()
        replace.session.traceSink = { replaceEvents.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, replace.session.tapChip(replaceChip!!))
        assertEquals("Por hola", replace.editor.text)
        assertEquals(replaceComposingCalls, replace.editor.composingTextCalls.size)
        assertTrue(replace.editor.deleteCalls.isEmpty())
        assertTrue(replace.editor.commitCalls.isEmpty())
        assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
    }

    @Test
    fun chipAbortAfterFinishFailureWithActiveUnderlineLeavesHostUntouched() {
        val f = Fixture("Por ", 5, addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "cuerto") {
                unknownMenuResult()
            } else {
                defaultResult(request)
            }
        }
        for (c in "cuerto") f.session.commitLetter(c.toString())
        assertEquals("Por cuerto", f.editor.text)
        assertEquals("cuerto", f.session.composition)
        assertNotNull(f.session.unknownWord)

        val composingCalls = f.editor.composingTextCalls.size
        f.editor.composingStart = 0
        f.editor.composingEnd = 10
        f.editor.keepComposingOnDelete = true
        f.editor.finishResult = false
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
        assertNotNull(chip)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("Por cuerto", f.editor.text)
        assertEquals(composingCalls, f.editor.composingTextCalls.size)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(events.none { it.action == TraceAction.COMMIT })
        assertEquals("cuerto", f.session.composition)

        // The authoritative host callback releases the suspended underline sync.
        f.editor.composingStart = -1
        f.editor.composingEnd = -1
        f.editor.finishResult = true
        f.editor.keepComposingOnDelete = false
        f.session.onUpdateSelection(10, 10, -1, -1)
        assertEquals("Por cuerto", f.editor.text)
    }

    @Test
    fun chipRestoresFullLongPrefixAfterWideRegionCommitMismatch() {
        val original = "x".repeat(100) + " Por hola"
        for (ignoreRegion in listOf(false, true)) {
            val f = Fixture(original, original.length)
            f.syncAndRequest()
            f.editor.composingStart = 0
            f.editor.composingEnd = original.length
            f.editor.keepComposingOnDelete = true
            f.editor.finishKeepsComposing = true
            f.editor.ignoreComposingRegion = ignoreRegion
            val chip = f.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(chip)
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            var applied = false
            if (ignoreRegion) {
                // A host that ignores the bound keeps the wide span alive: the commit
                // replaces the prefix and the mismatch path must restore the original.
                assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
                assertFalse(applied)
                assertEquals(original, f.editor.text)
                assertEquals(listOf("hola2 ", original), f.editor.commitCalls)
                assertTrue(events.none { it.action == TraceAction.COMMIT })
            } else {
                // With a host that accepts the bound, the surviving span narrows to the
                // caret and the chip commits without touching the prefix.
                assertEquals(
                    ChipApplyOutcome.Replaced("hola2 "),
                    f.session.tapChip(chip!!) { applied = true },
                )
                assertTrue(applied)
                assertEquals("x".repeat(100) + " Por hola2 ", f.editor.text)
                assertEquals(listOf(109 to 109), f.editor.regionCalls)
                assertEquals(listOf("hola2 "), f.editor.commitCalls)
                assertEquals(-1, f.editor.composingStart)
                assertFalse(f.session.hostCompositionUnsafe)
                assertTrue(events.any { it.action == TraceAction.COMMIT })
            }
        }
    }

    @Test
    fun chipRestoresFullLongPrefixAfterOverDeleteBeyondOldWindow() {
        val original = "x".repeat(100) + " Por hola"
        for (extractedNull in listOf(false, true)) {
            val f = Fixture(original, original.length)
            f.syncAndRequest()
            f.editor.deleteExtraBefore = 70
            f.editor.extractedNull = extractedNull
            val chip = f.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(chip)
            val events = mutableListOf<EditorTraceEvent>()
            f.session.traceSink = { events.add(it) }
            var applied = false
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
            assertFalse(applied)
            assertEquals(original, f.editor.text)
            assertTrue(events.none { it.action == TraceAction.COMMIT })
        }
    }

    private fun activeUnderlineFixture(): Fixture {
        val f = Fixture("Por ", 5, addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "cuerto") {
                unknownMenuResult()
            } else {
                defaultResult(request)
            }
        }
        for (c in "cuerto") f.session.commitLetter(c.toString())
        assertEquals("Por cuerto", f.editor.text)
        assertNotNull(f.session.unknownWord)
        return f
    }

    private fun activeUnderlineStylingFixture(): StylingFixture {
        val f = StylingFixture(initialText = "Por ", initialCursor = 5, addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) unknownMenuResult() else defaultResult(request)
        }
        f.type("cuerto")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Por cuerto", f.editor.text)
        assertEquals(StyledComposition("cuerto", true), f.editor.composingTextCalls.last())
        return f
    }

    private fun abortActiveUnderlineChip(f: Fixture, regionStart: Int = 0, regionEnd: Int = 10) {
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
        assertNotNull(chip)
        f.editor.composingStart = regionStart
        f.editor.composingEnd = regionEnd
        f.editor.keepComposingOnDelete = true
        f.editor.finishResult = false
        val composingCalls = f.editor.composingTextCalls.size
        val requests = f.engine.requests.size
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("Por cuerto", f.editor.text)
        assertEquals(composingCalls, f.editor.composingTextCalls.size)
        assertEquals(requests, f.engine.requests.size)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(events.none { it.action == TraceAction.COMMIT })
    }

    @Test
    fun activeUnderlineAbortThenLetterKeepsPrefix() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        f.session.commitLetter("a")
        assertEquals("Por cuertoa", f.editor.text)
        assertEquals("cuertoa", f.session.composition)
        assertEquals(11, f.session.selEnd)
        assertEquals(4 to 10, f.editor.regionCalls.last())
    }

    @Test
    fun activeUnderlineAbortThenBoundaryKeepsPrefix() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        val outcome = f.session.commitBoundary(" ")
        assertEquals("cuerto ", outcome.committed)
        assertEquals("Por cuerto ", f.editor.text)
        assertEquals(4 to 10, f.editor.regionCalls.last())
    }

    @Test
    fun activeUnderlineAbortThenDeleteBackwardKeepsPrefix() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        f.session.deleteBackward()
        assertEquals("Por cuert", f.editor.text)
        assertEquals("cuert", f.session.composition)
        assertEquals(4 to 10, f.editor.regionCalls.last())
    }

    @Test
    fun activeUnderlineResumesAfterAbortWithoutCallback() {
        val f = activeUnderlineStylingFixture()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
        assertNotNull(chip)
        f.editor.composingStart = 4
        f.editor.composingEnd = 10
        f.editor.keepComposingOnDelete = true
        f.editor.finishResult = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!))
        assertEquals("Por cuerto", f.editor.text)
        val callsAfterAbort = f.editor.composingTextCalls.size

        // The host keeps a normal 4..10 region and accepts finish; no callback arrives.
        f.editor.finishResult = true
        f.editor.keepComposingOnDelete = false
        f.session.commitLetter("a")
        assertEquals("Por cuertoa", f.editor.text)
        assertEquals("cuertoa", f.session.composition)
        assertTrue(f.editor.composingTextCalls.size > callsAfterAbort)
        assertEquals(StyledComposition("cuertoa", false), f.editor.composingTextCalls.last())
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("cuertoa", f.session.unknownWord?.word)
        assertEquals(StyledComposition("cuertoa", true), f.styledCalls().last())
    }

    @Test
    fun activeUnderlineRejectedRegionSkipsWritesAndKeepsFlag() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        f.editor.setComposingRegionResult = false
        val composingCalls = f.editor.composingTextCalls.size
        val commitCalls = f.editor.commitCalls.size
        val deleteCalls = f.editor.deleteCalls.size
        val regions = f.editor.regionCalls.size
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }

        f.session.commitLetter("a")
        val outcome = f.session.commitBoundary(" ")
        assertEquals(BoundaryOutcome("", "", false), outcome)
        assertEquals("Por cuerto", f.editor.text)
        assertEquals("cuerto", f.session.composition)
        assertEquals(composingCalls, f.editor.composingTextCalls.size)
        assertEquals(commitCalls, f.editor.commitCalls.size)
        assertEquals(deleteCalls, f.editor.deleteCalls.size)
        assertEquals(regions + 2, f.editor.regionCalls.size)
        assertEquals(4 to 10, f.editor.regionCalls.last())
        assertTrue(
            events.none {
                it.action == TraceAction.LETTER || it.action == TraceAction.BOUNDARY
            },
        )

        // The flag stayed active: once the host accepts regions the next letter resolves it.
        f.editor.setComposingRegionResult = true
        f.session.commitLetter("a")
        assertEquals("Por cuertoa", f.editor.text)

        // onUpdateSelection clears the suspended state even while regions stay rejected.
        val g = activeUnderlineFixture()
        abortActiveUnderlineChip(g)
        g.editor.setComposingRegionResult = false
        g.session.commitLetter("a")
        assertEquals("Por cuerto", g.editor.text)
        g.editor.composingStart = 4
        g.editor.composingEnd = 10
        g.editor.finishResult = true
        g.editor.keepComposingOnDelete = false
        g.session.onUpdateSelection(10, 10, -1, -1)
        g.session.commitLetter("a")
        assertEquals("Por cuertoa", g.editor.text)

        // resetField clears the suspended state for a new field.
        val h = activeUnderlineFixture()
        abortActiveUnderlineChip(h)
        h.editor.setComposingRegionResult = false
        h.session.commitLetter("a")
        assertEquals("Por cuerto", h.editor.text)
        h.editor.text = ""
        h.editor.setCursor(0)
        h.editor.composingStart = -1
        h.editor.composingEnd = -1
        h.editor.finishResult = true
        h.session.resetField(EditorFlags())
        h.session.commitLetter("a")
        assertEquals("a", h.editor.text)
    }

    @Test
    fun activeUnderlineAbortThenChipResolvesOrAbortsSafely() {
        val resolved = activeUnderlineFixture()
        abortActiveUnderlineChip(resolved)
        resolved.editor.finishResult = true
        resolved.editor.keepComposingOnDelete = false
        val resolvedChip = resolved.session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
        assertNotNull(resolvedChip)
        val resolvedOutcome = resolved.session.tapChip(resolvedChip!!)
        assertTrue(resolvedOutcome is ChipApplyOutcome.Inserted)
        val inserted = (resolvedOutcome as ChipApplyOutcome.Inserted).text
        assertEquals("Por " + inserted, resolved.editor.text)
        assertEquals(10 to 10, resolved.editor.regionCalls.last())

        val rejected = activeUnderlineFixture()
        abortActiveUnderlineChip(rejected)
        val rejectedChip = rejected.session.chips.firstOrNull { it.kind == SuggestionKind.CORRECTION }
        assertNotNull(rejectedChip)
        rejected.editor.setComposingRegionResult = false
        val composingCalls = rejected.editor.composingTextCalls.size
        val commitCalls = rejected.editor.commitCalls.size
        val deleteCalls = rejected.editor.deleteCalls.size
        val events = mutableListOf<EditorTraceEvent>()
        rejected.session.traceSink = { events.add(it) }
        var applied = false
        assertEquals(
            ChipApplyOutcome.Ignored,
            rejected.session.tapChip(rejectedChip!!) { applied = true },
        )
        assertFalse(applied)
        assertEquals("Por cuerto", rejected.editor.text)
        assertEquals("cuerto", rejected.session.composition)
        assertEquals(composingCalls, rejected.editor.composingTextCalls.size)
        assertEquals(commitCalls, rejected.editor.commitCalls.size)
        assertEquals(deleteCalls, rejected.editor.deleteCalls.size)
        assertTrue(events.none { it.action == TraceAction.CHIP || it.action == TraceAction.COMMIT })
        assertEquals(4 to 10, rejected.editor.regionCalls.last())

        rejected.editor.setComposingRegionResult = true
        rejected.editor.finishResult = true
        rejected.editor.keepComposingOnDelete = false
        val retried = rejected.session.tapChip(rejectedChip)
        assertTrue(retried is ChipApplyOutcome.Inserted)
        assertEquals("Por " + (retried as ChipApplyOutcome.Inserted).text, rejected.editor.text)
    }

    @Test
    fun activeUnderlineAbortThenMoveCursorAndLetterKeepsPrefix() {
        val control = activeUnderlineFixture()
        abortActiveUnderlineChip(control)
        control.editor.composingStart = 4
        control.editor.composingEnd = 10
        control.editor.finishResult = true
        control.editor.keepComposingOnDelete = false
        control.session.moveCursor(-1)
        assertEquals("Por cuerto", control.editor.text)
        assertEquals(9, control.session.selEnd)
        // The close after the move leaves the bound pending until the next write.
        assertTrue(control.session.hostCompositionUnsafe)
        control.session.commitLetter("x")
        assertEquals("Por cuertxo", control.editor.text)
        assertEquals(10, control.session.selEnd)
        assertFalse(control.session.hostCompositionUnsafe)

        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        assertTrue(f.session.hostCompositionUnsafe)
        f.session.moveCursor(-1)
        assertEquals("Por cuerto", f.editor.text)
        assertEquals(9, f.session.selEnd)
        assertEquals(4 to 10, f.editor.regionCalls.last())
        assertTrue(f.session.hostCompositionUnsafe)
        f.session.commitLetter("x")
        assertEquals("Por cuertxo", f.editor.text)
        assertEquals("x", f.session.composition)
        assertEquals(10, f.session.selEnd)
        assertEquals(10, f.editor.selStart)
        assertEquals(10, f.editor.selEnd)
        assertFalse(f.session.hostCompositionUnsafe)

        val keeps = activeUnderlineFixture()
        abortActiveUnderlineChip(keeps)
        keeps.editor.finishResult = true
        keeps.editor.finishKeepsComposing = true
        keeps.session.moveCursor(-1)
        assertEquals("Por cuerto", keeps.editor.text)
        assertEquals(9, keeps.session.selEnd)
        assertEquals(9, keeps.editor.selStart)
        assertEquals(9, keeps.editor.selEnd)
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.session.commitLetter("x")
        assertEquals("Por cuertxo", keeps.editor.text)
        assertEquals("x", keeps.session.composition)
        assertEquals(10, keeps.session.selEnd)
        assertEquals(10, keeps.editor.selStart)
        assertEquals(10, keeps.editor.selEnd)
        assertEquals(9, keeps.editor.composingStart)
        assertEquals(10, keeps.editor.composingEnd)
        assertFalse(keeps.session.hostCompositionUnsafe)
    }

    @Test
    fun replaceAbortThenMoveCursorAndLetterKeepsCaretCoherent() {
        for (finishAfter in listOf(false, true)) {
            val f = Fixture("Por hola", 8)
            f.syncAndRequest()
            f.editor.composingStart = 0
            f.editor.composingEnd = 8
            f.editor.keepComposingOnDelete = true
            f.editor.finishResult = false
            val chip = f.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(chip)
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!))
            assertEquals("Por hola", f.editor.text)
            assertTrue(f.session.hostCompositionUnsafe)

            f.editor.finishResult = finishAfter
            f.session.moveCursor(-1)
            assertEquals("Por hola", f.editor.text)
            assertEquals(7, f.session.selEnd)
            assertEquals(7, f.editor.selStart)
            // A rejected finish stays uncertain and an accepted finish stays pending.
            assertTrue(f.session.hostCompositionUnsafe)
            f.session.commitLetter("x")
            assertEquals("Por holxa", f.editor.text)
            assertEquals(8, f.session.selEnd)
            assertEquals(8, f.editor.selStart)
            assertFalse(f.session.hostCompositionUnsafe)
        }

        val keeps = Fixture("Por hola", 8)
        keeps.syncAndRequest()
        keeps.editor.composingStart = 0
        keeps.editor.composingEnd = 8
        keeps.editor.keepComposingOnDelete = true
        keeps.editor.finishResult = false
        val keepsChip = keeps.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(keepsChip)
        assertEquals(ChipApplyOutcome.Ignored, keeps.session.tapChip(keepsChip!!))
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.editor.finishResult = true
        keeps.editor.finishKeepsComposing = true
        keeps.session.moveCursor(-1)
        assertEquals("Por hola", keeps.editor.text)
        assertEquals(7, keeps.session.selEnd)
        assertEquals(7, keeps.editor.selStart)
        assertEquals(7, keeps.editor.selEnd)
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.session.commitLetter("x")
        assertEquals("Por holxa", keeps.editor.text)
        assertEquals("x", keeps.session.composition)
        assertEquals(8, keeps.session.selEnd)
        assertEquals(8, keeps.editor.selStart)
        assertEquals(8, keeps.editor.selEnd)
        assertEquals(7, keeps.editor.composingStart)
        assertEquals(8, keeps.editor.composingEnd)
        assertFalse(keeps.session.hostCompositionUnsafe)
    }

    @Test
    fun selectionCollapseAfterAbortDoesNotOverwriteSelectedRange() {
        for (finishAfter in listOf(false, true)) {
            val f = activeUnderlineFixture()
            abortActiveUnderlineChip(f)
            f.editor.select(4, 9)
            f.editor.finishResult = finishAfter
            f.session.moveCursor(-1)
            assertEquals("Por cuerto", f.editor.text)
            assertEquals(4, f.session.selEnd)
            assertEquals(4, f.editor.selStart)
            f.session.commitLetter("x")
            assertEquals("Por xcuerto", f.editor.text)
            assertEquals("x", f.session.composition)
            assertEquals(5, f.session.selEnd)
            assertEquals(5, f.editor.selStart)
        }

        val keeps = activeUnderlineFixture()
        abortActiveUnderlineChip(keeps)
        keeps.editor.select(4, 9)
        keeps.editor.finishResult = true
        keeps.editor.finishKeepsComposing = true
        keeps.session.moveCursor(-1)
        assertEquals("Por cuerto", keeps.editor.text)
        assertEquals(4, keeps.session.selEnd)
        assertEquals(4, keeps.editor.selStart)
        assertEquals(4, keeps.editor.selEnd)
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.session.commitLetter("x")
        assertEquals("Por xcuerto", keeps.editor.text)
        assertEquals("x", keeps.session.composition)
        assertEquals(5, keeps.session.selEnd)
        assertEquals(5, keeps.editor.selStart)
        assertEquals(5, keeps.editor.selEnd)
        assertEquals(4, keeps.editor.composingStart)
        assertEquals(5, keeps.editor.composingEnd)
        assertFalse(keeps.session.hostCompositionUnsafe)
    }

    @Test
    fun hostCompositionUnsafeTracksAbortResolveAndCallbacks() {
        val f = activeUnderlineFixture()
        assertFalse(f.session.hostCompositionUnsafe)
        abortActiveUnderlineChip(f)
        assertTrue(f.session.hostCompositionUnsafe)

        f.editor.setComposingRegionResult = false
        f.session.commitLetter("a")
        assertEquals("Por cuerto", f.editor.text)
        assertTrue(f.session.hostCompositionUnsafe)

        f.editor.setComposingRegionResult = true
        f.session.commitLetter("a")
        assertEquals("Por cuertoa", f.editor.text)
        assertFalse(f.session.hostCompositionUnsafe)

        val g = activeUnderlineFixture()
        abortActiveUnderlineChip(g)
        g.session.moveCursor(-1)
        assertTrue(g.session.hostCompositionUnsafe)
        g.session.commitLetter("x")
        assertEquals("Por cuertxo", g.editor.text)
        assertFalse(g.session.hostCompositionUnsafe)

        val h = activeUnderlineFixture()
        abortActiveUnderlineChip(h)
        h.session.onUpdateSelection(10, 10, -1, -1)
        assertFalse(h.session.hostCompositionUnsafe)

        val k = activeUnderlineFixture()
        abortActiveUnderlineChip(k)
        k.session.resetField(EditorFlags())
        assertFalse(k.session.hostCompositionUnsafe)

        val boundary = Fixture("Por ", 5)
        for (c in "hola") boundary.session.commitLetter(c.toString())
        boundary.session.commitBoundary(" ")
        assertTrue(boundary.session.hostCompositionUnsafe)
        boundary.session.commitLetter("a")
        assertEquals("Por hola a", boundary.editor.text)
        assertFalse(boundary.session.hostCompositionUnsafe)

        val keeps = activeUnderlineFixture()
        abortActiveUnderlineChip(keeps)
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.editor.finishResult = true
        keeps.editor.finishKeepsComposing = true
        keeps.session.moveCursor(-1)
        assertEquals("Por cuerto", keeps.editor.text)
        assertEquals(9, keeps.session.selEnd)
        // New semantics: a pending bound keeps hostCompositionUnsafe raised until the
        // next write bounds the surviving span at the moved caret.
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.session.onUpdateSelection(9, 9, -1, -1)
        assertTrue(keeps.session.hostCompositionUnsafe)
        keeps.session.commitLetter("x")
        assertEquals("Por cuertxo", keeps.editor.text)
        assertEquals(9, keeps.editor.composingStart)
        assertEquals(10, keeps.editor.composingEnd)
        assertFalse(keeps.session.hostCompositionUnsafe)
    }

    @Test
    fun deleteVerifiedRestoresPrefixWithSurvivingComposing() {
        for (extra in listOf(2, -2)) {
            for (extractedNull in listOf(false, true)) {
                val insert = porCuertoFixture {
                    it.composingStart = 0
                    it.composingEnd = 10
                    it.keepComposingOnDelete = true
                    it.finishKeepsComposing = true
                    it.deleteExtraBefore = extra
                    it.extractedNull = extractedNull
                }
                val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
                assertNotNull(insertChip)
                val insertEvents = mutableListOf<EditorTraceEvent>()
                insert.session.traceSink = { insertEvents.add(it) }
                var insertApplied = false
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    insert.session.tapChip(insertChip!!) { insertApplied = true },
                )
                assertFalse(insertApplied)
                assertEquals("Por cuerto", insert.editor.text)
                assertEquals("", insert.session.composition)
                assertEquals(listOf(6 to 0), insert.editor.deleteCalls)
                assertEquals(
                    listOf(if (extra > 0) "r cuerto" else "erto"),
                    insert.editor.commitCalls,
                )
                assertEquals(10, insert.session.selEnd)
                assertEquals(10, insert.editor.selStart)
                assertEquals(10, insert.editor.selEnd)
                assertEquals(-1, insert.editor.composingStart)
                assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })

                val replace = Fixture("Por hola", 8)
                replace.syncAndRequest()
                replace.editor.composingStart = 0
                replace.editor.composingEnd = 8
                replace.editor.keepComposingOnDelete = true
                replace.editor.finishKeepsComposing = true
                replace.editor.deleteExtraBefore = extra
                replace.editor.extractedNull = extractedNull
                val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
                assertNotNull(replaceChip)
                val replaceEvents = mutableListOf<EditorTraceEvent>()
                replace.session.traceSink = { replaceEvents.add(it) }
                var replaceApplied = false
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    replace.session.tapChip(replaceChip!!) { replaceApplied = true },
                )
                assertFalse(replaceApplied)
                assertEquals("Por hola", replace.editor.text)
                assertEquals("", replace.session.composition)
                assertEquals(listOf(4 to 0), replace.editor.deleteCalls)
                assertEquals(
                    listOf(if (extra > 0) "r hola" else "la"),
                    replace.editor.commitCalls,
                )
                assertEquals(8, replace.session.selEnd)
                assertEquals(8, replace.editor.selStart)
                assertEquals(8, replace.editor.selEnd)
                assertEquals(-1, replace.editor.composingStart)
                assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
            }
        }
    }

    @Test
    fun deleteVerifiedRestoresPrefixWhenFinishFailsButRegionAccepted() {
        // finishComposingText starts accepted so the chip reaches deleteVerifiedBeforeCursor;
        // the callback flips it to rejected right after the host deletion, and the bound
        // setComposingRegion is still accepted and must restore the captured prefix.
        for (extra in listOf(2, -2)) {
            for (extractedNull in listOf(false, true)) {
                val insert = porCuertoFixture {
                    it.composingStart = 0
                    it.composingEnd = 10
                    it.keepComposingOnDelete = true
                    it.finishKeepsComposing = true
                    it.deleteExtraBefore = extra
                    it.extractedNull = extractedNull
                }
                insert.editor.callbackAfterDelete = true
                insert.editor.selectionCallback = { _, _ -> insert.editor.finishResult = false }
                val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
                assertNotNull(insertChip)
                val insertEvents = mutableListOf<EditorTraceEvent>()
                insert.session.traceSink = { insertEvents.add(it) }
                var insertApplied = false
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    insert.session.tapChip(insertChip!!) { insertApplied = true },
                )
                assertFalse(insertApplied)
                assertEquals("Por cuerto", insert.editor.text)
                assertEquals("", insert.session.composition)
                assertEquals(listOf(6 to 0), insert.editor.deleteCalls)
                assertEquals(
                    listOf(if (extra > 0) "r cuerto" else "erto"),
                    insert.editor.commitCalls,
                )
                assertEquals(
                    listOf(10 to 10, if (extra > 0) (2 to 2) else (6 to 6)),
                    insert.editor.regionCalls,
                )
                assertEquals(10, insert.session.selEnd)
                assertEquals(10, insert.editor.selStart)
                assertEquals(10, insert.editor.selEnd)
                assertEquals(-1, insert.editor.composingStart)
                assertFalse(insert.session.hostCompositionUnsafe)
                assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })

                val replace = Fixture("Por hola", 8)
                replace.syncAndRequest()
                replace.editor.composingStart = 0
                replace.editor.composingEnd = 8
                replace.editor.keepComposingOnDelete = true
                replace.editor.finishKeepsComposing = true
                replace.editor.deleteExtraBefore = extra
                replace.editor.extractedNull = extractedNull
                replace.editor.callbackAfterDelete = true
                replace.editor.selectionCallback = { _, _ -> replace.editor.finishResult = false }
                val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
                assertNotNull(replaceChip)
                val replaceEvents = mutableListOf<EditorTraceEvent>()
                replace.session.traceSink = { replaceEvents.add(it) }
                var replaceApplied = false
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    replace.session.tapChip(replaceChip!!) { replaceApplied = true },
                )
                assertFalse(replaceApplied)
                assertEquals("Por hola", replace.editor.text)
                assertEquals("", replace.session.composition)
                assertEquals(listOf(4 to 0), replace.editor.deleteCalls)
                assertEquals(
                    listOf(if (extra > 0) "r hola" else "la"),
                    replace.editor.commitCalls,
                )
                assertEquals(
                    listOf(8 to 8, if (extra > 0) (2 to 2) else (6 to 6)),
                    replace.editor.regionCalls,
                )
                assertEquals(8, replace.session.selEnd)
                assertEquals(8, replace.editor.selStart)
                assertEquals(8, replace.editor.selEnd)
                assertEquals(-1, replace.editor.composingStart)
                assertFalse(replace.session.hostCompositionUnsafe)
                assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
            }
        }
    }

    @Test
    fun deleteVerifiedAbortsWithoutExtraWritesWhenFinishAndRegionFail() {
        // Both close calls rejected after the host already deleted: the restore must not
        // write anything extra and the uncertain flag stays raised for a later resolve.
        for (extra in listOf(2, -2)) {
            val insert = porCuertoFixture {
                it.composingStart = 0
                it.composingEnd = 10
                it.keepComposingOnDelete = true
                it.finishKeepsComposing = true
                it.deleteExtraBefore = extra
            }
            insert.editor.setComposingRegionResult = false
            insert.editor.callbackAfterDelete = true
            insert.editor.selectionCallback = { _, _ -> insert.editor.finishResult = false }
            val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
            assertNotNull(insertChip)
            val insertEvents = mutableListOf<EditorTraceEvent>()
            insert.session.traceSink = { insertEvents.add(it) }
            var insertApplied = false
            assertEquals(
                ChipApplyOutcome.Ignored,
                insert.session.tapChip(insertChip!!) { insertApplied = true },
            )
            assertFalse(insertApplied)
            assertEquals(if (extra > 0) "Po" else "Por cu", insert.editor.text)
            assertEquals("", insert.session.composition)
            assertEquals(listOf(6 to 0), insert.editor.deleteCalls)
            assertTrue(insert.editor.commitCalls.isEmpty())
            assertEquals(
                listOf(10 to 10, if (extra > 0) (2 to 2) else (6 to 6)),
                insert.editor.regionCalls,
            )
            assertTrue(insert.session.hostCompositionUnsafe)
            assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })

            val replace = Fixture("Por hola", 8)
            replace.syncAndRequest()
            replace.editor.composingStart = 0
            replace.editor.composingEnd = 8
            replace.editor.keepComposingOnDelete = true
            replace.editor.finishKeepsComposing = true
            replace.editor.deleteExtraBefore = extra
            replace.editor.setComposingRegionResult = false
            replace.editor.callbackAfterDelete = true
            replace.editor.selectionCallback = { _, _ -> replace.editor.finishResult = false }
            val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(replaceChip)
            val replaceEvents = mutableListOf<EditorTraceEvent>()
            replace.session.traceSink = { replaceEvents.add(it) }
            var replaceApplied = false
            assertEquals(
                ChipApplyOutcome.Ignored,
                replace.session.tapChip(replaceChip!!) { replaceApplied = true },
            )
            assertFalse(replaceApplied)
            assertEquals(if (extra > 0) "Po" else "Por ho", replace.editor.text)
            assertEquals("", replace.session.composition)
            assertEquals(listOf(4 to 0), replace.editor.deleteCalls)
            assertTrue(replace.editor.commitCalls.isEmpty())
            assertEquals(
                listOf(8 to 8, if (extra > 0) (2 to 2) else (6 to 6)),
                replace.editor.regionCalls,
            )
            assertTrue(replace.session.hostCompositionUnsafe)
            assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
        }
    }

    @Test
    fun normalHostWithoutComposingRegionSupportKeepsTypingAfterBoundary() {
        val f = Fixture("Por ", 5)
        f.editor.setComposingRegionResult = false
        for (c in "hola") f.session.commitLetter(c.toString())
        assertEquals("Por hola", f.editor.text)
        assertEquals("hola ", f.session.commitBoundary(" ").committed)
        assertEquals("Por hola ", f.editor.text)
        // The pending bound stays flagged after a finish-only close until a write settles it.
        assertTrue(f.session.hostCompositionUnsafe)

        f.session.commitLetter("a")
        assertEquals("Por hola a", f.editor.text)
        assertEquals("a ", f.session.commitBoundary(" ").committed)
        assertEquals("Por hola a ", f.editor.text)
        f.session.deleteBackward()
        assertEquals("Por hola a", f.editor.text)
        assertFalse(f.session.hostCompositionUnsafe)
    }

    @Test
    fun normalHostWithoutComposingRegionSupportMoveCursorAndLetter() {
        val f = Fixture("Por ", 5)
        f.editor.setComposingRegionResult = false
        for (c in "hola") f.session.commitLetter(c.toString())
        f.session.moveCursor(-1)
        assertEquals(7, f.session.selEnd)
        assertEquals("Por hola", f.editor.text)
        assertTrue(f.session.hostCompositionUnsafe)

        f.session.commitLetter("x")
        assertEquals("Por holxa", f.editor.text)
        assertFalse(f.session.hostCompositionUnsafe)
    }

    @Test
    fun updateSelectionKeepsPendingSpanBoundOnNextWrite() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        f.editor.finishResult = true
        f.editor.finishKeepsComposing = true
        f.session.moveCursor(-1)
        assertEquals(9, f.session.selEnd)
        assertTrue(f.session.hostCompositionUnsafe)

        // The callback clears the failed-finish flag but not the pending bound.
        f.session.onUpdateSelection(9, 9, -1, -1)
        assertTrue(f.session.hostCompositionUnsafe)
        f.session.commitLetter("x")
        assertEquals("Por cuertxo", f.editor.text)
        assertFalse(f.session.hostCompositionUnsafe)
    }

    @Test
    fun onEnterBoundsPendingSpanBeforeDirectNewline() {
        val f = activeUnderlineFixture()
        abortActiveUnderlineChip(f)
        f.editor.finishResult = true
        f.editor.finishKeepsComposing = true
        f.session.moveCursor(-1)
        assertEquals(9, f.session.selEnd)
        assertNull(f.session.onEnter())
        assertFalse(f.session.hostCompositionUnsafe)
        assertEquals(9 to 9, f.editor.regionCalls.last())
        // Service fallback after a failed default editor action: direct newline at caret.
        f.editor.commitText("\n")
        assertEquals("Por cuert\no", f.editor.text)

        val blocked = activeUnderlineFixture()
        abortActiveUnderlineChip(blocked)
        blocked.editor.finishResult = true
        blocked.editor.finishKeepsComposing = true
        blocked.session.moveCursor(-1)
        blocked.editor.setComposingRegionResult = false
        blocked.editor.finishResult = false
        assertNull(blocked.session.onEnter())
        assertTrue(blocked.session.hostCompositionUnsafe)
    }

    @Test
    fun prepareHostForDirectWriteBoundsSurvivingSpanBeforeResetField() {
        val keeps = activeUnderlineFixture()
        abortActiveUnderlineChip(keeps)
        keeps.editor.finishResult = true
        keeps.editor.finishKeepsComposing = true
        assertTrue(keeps.session.prepareHostForDirectWrite())
        keeps.session.resetField(EditorFlags())
        keeps.editor.commitText(" ")
        assertEquals("Por cuerto ", keeps.editor.text)

        val finishFails = activeUnderlineFixture()
        abortActiveUnderlineChip(finishFails)
        finishFails.editor.finishResult = false
        finishFails.editor.setComposingRegionResult = true
        assertTrue(finishFails.session.prepareHostForDirectWrite())
        finishFails.session.resetField(EditorFlags())
        finishFails.editor.commitText(" ")
        assertEquals("Por cuerto ", finishFails.editor.text)

        val bothReject = activeUnderlineFixture()
        abortActiveUnderlineChip(bothReject)
        bothReject.editor.finishResult = false
        bothReject.editor.setComposingRegionResult = false
        assertFalse(bothReject.session.prepareHostForDirectWrite())
        assertTrue(bothReject.session.hostCompositionUnsafe)
        assertEquals("Por cuerto", bothReject.editor.text)
        assertTrue(bothReject.editor.commitCalls.isEmpty())
    }

    @Test
    fun prepareHostForDirectWriteRejectsUnknownSelectionWithSpanOrComposition() {
        val live = activeUnderlineFixture()
        abortActiveUnderlineChip(live)
        live.editor.finishResult = true
        live.editor.finishKeepsComposing = true
        live.editor.extractedNull = true
        live.editor.beforeNull = true
        assertFalse(live.session.prepareHostForDirectWrite())
        assertTrue(live.session.hostCompositionUnsafe)
        assertEquals("Por cuerto", live.editor.text)
        assertTrue(live.editor.commitCalls.isEmpty())

        val pending = Fixture("Por ", 5)
        for (c in "hola") pending.session.commitLetter(c.toString())
        pending.session.commitBoundary(" ")
        assertTrue(pending.session.hostCompositionUnsafe)
        val commitsBefore = pending.editor.commitCalls.size
        val regionsBefore = pending.editor.regionCalls.size
        pending.editor.extractedNull = true
        pending.editor.beforeNull = true
        assertFalse(pending.session.prepareHostForDirectWrite())
        assertTrue(pending.session.hostCompositionUnsafe)
        assertEquals("Por hola ", pending.editor.text)
        assertEquals(commitsBefore, pending.editor.commitCalls.size)
        assertEquals(regionsBefore, pending.editor.regionCalls.size)

        val localOnly = Fixture("Por ", 5)
        for (c in "cuerto") localOnly.session.commitLetter(c.toString())
        assertEquals("cuerto", localOnly.session.composition)
        assertFalse(localOnly.session.hostCompositionUnsafe)
        localOnly.editor.extractedNull = true
        localOnly.editor.beforeNull = true
        assertFalse(localOnly.session.prepareHostForDirectWrite())
        assertTrue(localOnly.session.hostCompositionUnsafe)
        assertEquals("Por cuerto", localOnly.editor.text)
        assertTrue(localOnly.editor.commitCalls.isEmpty())

        val clean = Fixture("Por ", 5)
        clean.editor.extractedNull = true
        clean.editor.beforeNull = true
        assertTrue(clean.session.prepareHostForDirectWrite())
        assertFalse(clean.session.hostCompositionUnsafe)
        assertTrue(clean.editor.commitCalls.isEmpty())
        assertEquals("Por ", clean.editor.text)

        val cleanFinishFails = Fixture("Por ", 5)
        cleanFinishFails.editor.extractedNull = true
        cleanFinishFails.editor.beforeNull = true
        cleanFinishFails.editor.finishResult = false
        assertFalse(cleanFinishFails.session.prepareHostForDirectWrite())
        assertTrue(cleanFinishFails.session.hostCompositionUnsafe)
        assertEquals("Por ", cleanFinishFails.editor.text)
    }

    @Test
    fun resetFieldPreservesHostFlagsAfterFailedPrepareAndBlocksNewline() {
        val settings = activeUnderlineFixture()
        abortActiveUnderlineChip(settings)
        settings.editor.finishResult = false
        settings.editor.setComposingRegionResult = false
        assertFalse(settings.session.prepareHostForDirectWrite())
        settings.session.resetField(EditorFlags(), keepHostCompositionFlags = true)
        assertEquals("", settings.session.composition)
        assertTrue(settings.session.hostCompositionUnsafe)
        assertNull(settings.session.onEnter())
        assertTrue(settings.session.hostCompositionUnsafe)
        if (!settings.session.hostCompositionUnsafe) settings.editor.commitText("\n")
        assertEquals("Por cuerto", settings.editor.text)
        assertTrue(settings.editor.commitCalls.isEmpty())

        val pack = activeUnderlineFixture()
        abortActiveUnderlineChip(pack)
        pack.editor.finishResult = false
        pack.editor.setComposingRegionResult = false
        val safe = pack.session.prepareHostForDirectWrite()
        assertFalse(safe)
        pack.session.resetField(pack.session.flags, keepHostCompositionFlags = !safe)
        assertTrue(pack.session.hostCompositionUnsafe)
        assertNull(pack.session.onEnter())
        if (!pack.session.hostCompositionUnsafe) pack.editor.commitText("\n")
        assertEquals("Por cuerto", pack.editor.text)
        assertTrue(pack.editor.commitCalls.isEmpty())

        val ok = activeUnderlineFixture()
        abortActiveUnderlineChip(ok)
        ok.editor.finishResult = true
        ok.editor.finishKeepsComposing = true
        val okSafe = ok.session.prepareHostForDirectWrite()
        assertTrue(okSafe)
        ok.session.resetField(EditorFlags(), keepHostCompositionFlags = !okSafe)
        assertFalse(ok.session.hostCompositionUnsafe)
        assertNull(ok.session.onEnter())
        if (!ok.session.hostCompositionUnsafe) ok.editor.commitText("\n")
        assertEquals("Por cuerto\n", ok.editor.text)
    }

    @Test
    fun chipRestoresOriginalWhenFinishLeavesComposingRegionAlive() {
        for (ignoreRegion in listOf(false, true)) {
            val insert = porCuertoFixture {
                it.composingStart = 0
                it.composingEnd = 10
                it.keepComposingOnDelete = true
                it.finishKeepsComposing = true
                it.ignoreComposingRegion = ignoreRegion
            }
            val insertChip = insert.session.chips.firstOrNull { it.text == "cierto" }
            assertNotNull(insertChip)
            val insertComposingCalls = insert.editor.composingTextCalls.size
            val insertEvents = mutableListOf<EditorTraceEvent>()
            insert.session.traceSink = { insertEvents.add(it) }
            var insertApplied = false
            if (ignoreRegion) {
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    insert.session.tapChip(insertChip!!) { insertApplied = true },
                )
                assertFalse(insertApplied)
                assertEquals("Por cuerto", insert.editor.text)
                assertEquals(listOf("cierto ", "Por cuerto"), insert.editor.commitCalls)
                assertTrue(insertEvents.none { it.action == TraceAction.COMMIT })
                assertEquals("", insert.session.composition)
            } else {
                // The bound narrows the surviving span to the caret, so the subsequent
                // write touches only the deleted composition and leaves no residual
                // underline behind.
                assertEquals(
                    ChipApplyOutcome.Inserted("cierto "),
                    insert.session.tapChip(insertChip!!) { insertApplied = true },
                )
                assertTrue(insertApplied)
                assertEquals("Por cierto ", insert.editor.text)
                assertEquals(listOf("cierto "), insert.editor.commitCalls)
                assertEquals(listOf(10 to 10), insert.editor.regionCalls)
                assertEquals(insertComposingCalls, insert.editor.composingTextCalls.size)
                assertEquals(-1, insert.editor.composingStart)
                assertFalse(insert.session.hostCompositionUnsafe)
                assertEquals("", insert.session.composition)
                assertTrue(insertEvents.any { it.action == TraceAction.COMMIT })
            }

            val replace = Fixture("Por hola", 8)
            replace.syncAndRequest()
            replace.editor.composingStart = 0
            replace.editor.composingEnd = 8
            replace.editor.keepComposingOnDelete = true
            replace.editor.finishKeepsComposing = true
            replace.editor.ignoreComposingRegion = ignoreRegion
            val replaceChip = replace.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(replaceChip)
            val replaceEvents = mutableListOf<EditorTraceEvent>()
            replace.session.traceSink = { replaceEvents.add(it) }
            var replaceApplied = false
            if (ignoreRegion) {
                assertEquals(
                    ChipApplyOutcome.Ignored,
                    replace.session.tapChip(replaceChip!!) { replaceApplied = true },
                )
                assertFalse(replaceApplied)
                assertEquals("Por hola", replace.editor.text)
                assertEquals(listOf("hola2 ", "Por hola"), replace.editor.commitCalls)
                assertTrue(replaceEvents.none { it.action == TraceAction.COMMIT })
            } else {
                assertEquals(
                    ChipApplyOutcome.Replaced("hola2 "),
                    replace.session.tapChip(replaceChip!!) { replaceApplied = true },
                )
                assertTrue(replaceApplied)
                assertEquals("Por hola2 ", replace.editor.text)
                assertEquals(listOf("hola2 "), replace.editor.commitCalls)
                assertEquals(listOf(8 to 8), replace.editor.regionCalls)
                assertEquals(-1, replace.editor.composingStart)
                assertFalse(replace.session.hostCompositionUnsafe)
                assertTrue(replaceEvents.any { it.action == TraceAction.COMMIT })
            }
        }
    }

    @Test
    fun staleSelectionCallbackWithExtractedSelectionNullKeepsComposition() {
        val f = porCuertoFixture { it.extractedNull = true }
        assertEquals("Por cuerto", f.editor.text)
        assertEquals("cuerto", f.session.composition)
        assertEquals(10, f.session.selEnd)

        f.session.onUpdateSelection(3, 3, -1, -1)
        assertEquals("cuerto", f.session.composition)
        assertEquals("Por cuerto", f.editor.text)
        assertEquals(10, f.session.selStart)
        assertEquals(10, f.session.selEnd)

        f.session.onUpdateSelection(0, 4, -1, -1)
        assertEquals("", f.session.composition)
        assertEquals("Por cuerto", f.editor.text)
    }

    @Test
    fun underlineSyncSkipsWiderHostRegionOrDesyncedCaret() {
        fun typingFixture(): StylingFixture {
            val f = StylingFixture(initialText = "Por ", initialCursor = 4, addWord = true)
            f.engine.handle = { request ->
                if (request is SuggestionRequest.ForWord) {
                    unknownMenuResult()
                } else {
                    defaultResult(request)
                }
            }
            f.type("cuerto")
            assertEquals("Por cuerto", f.editor.text)
            assertEquals("cuerto", f.session.composition)
            return f
        }

        val wider = typingFixture()
        wider.editor.composingStart = 0
        wider.editor.composingEnd = 10
        wider.session.onUpdateSelection(10, 10, 0, 10)
        assertEquals("cuerto", wider.session.composition)
        val widerCalls = wider.editor.composingTextCalls.size
        assertTrue(wider.engine.deliverLatest(unknownMenuResult()))
        assertEquals("cuerto", wider.session.unknownWord?.word)
        assertEquals(widerCalls, wider.editor.composingTextCalls.size)
        assertEquals("Por cuerto", wider.editor.text)

        val desynced = typingFixture()
        desynced.editor.setCursor(9)
        val desyncedCalls = desynced.editor.composingTextCalls.size
        assertTrue(desynced.engine.deliverLatest(unknownMenuResult()))
        assertEquals("cuerto", desynced.session.unknownWord?.word)
        assertEquals(desyncedCalls, desynced.editor.composingTextCalls.size)
        assertEquals("Por cuerto", desynced.editor.text)
    }

    @Test
    fun staleSelectionCallbacksDuringFastTypingKeepComposition() {
        val f = porCuertoFixture()
        assertEquals("Por cuerto", f.editor.text)
        assertEquals("cuerto", f.session.composition)
        val bursts = listOf(
            Triple(9, 9, 3 to 9),
            Triple(4, 4, 0 to 4),
            Triple(8, 8, -1 to -1),
            Triple(3, 5, -1 to -1),
            Triple(10, 10, 0 to 10),
        )
        for ((start, end, candidates) in bursts) {
            f.session.onUpdateSelection(start, end, candidates.first, candidates.second)
            assertEquals("cuerto", f.session.composition)
            assertEquals("Por cuerto", f.editor.text)
            assertEquals(10, f.session.selEnd)
        }
        assertEquals(10, f.session.selStart)
        f.editor.select(0, 4)
        f.session.onUpdateSelection(0, 4, -1, -1)
        assertEquals("", f.session.composition)
        assertEquals("Por cuerto", f.editor.text)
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
    fun unknownWordInvalidatesOnEveryEditorSessionTransitionExceptContinuation() {
        fun marked(): Fixture {
            val f = unknownMenuFixture()
            deliverCurrentUnknown(f)
            return f
        }
        run {
            val f = marked()
            f.session.commitLetter("x")
            // Continuing the marked word keeps the mark until the next result.
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals("Xkoprx", f.session.composition)
            assertTrue(f.session.wordMenu.isNotEmpty())
            assertFalse(f.session.isCurrentMenuItem(f.session.wordMenu.first()))
            assertTrue(f.session.chips.isEmpty())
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
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertTrue(f.session.chips.isEmpty())
        assertFalse(f.session.isCurrentMenuItem(f.session.wordMenu.first()))
        assertTrue(f.engine.deliverOldest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertFalse(f.session.isCurrentMenuItem(f.session.wordMenu.first()))

        // A stale result never creates a mark out of an unmarked composition either.
        f.session.deleteBackward()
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
        assertEquals("Xkopr", marked!!.word)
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
        // The carried mark still names the previous word, so the old rows stay stale.
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals("Xkoprx", f.session.composition)
        assertTrue(f.session.wordMenu.isNotEmpty())
        assertFalse(f.session.isCurrentMenuItem(staleItem))
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(staleItem))
        assertEquals("Xkoprx", f.editor.text)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        // Once the continuation result settles the longer word its rows become current.
        assertTrue(f.engine.deliverLatest(f.engine.handle(f.session.currentRequest)))
        assertEquals("Xkoprx", f.session.unknownWord?.word)
        val fresh = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        assertTrue(f.session.isCurrentMenuItem(fresh))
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
        val addEvents = mutableListOf<EditorTraceEvent>()
        add.session.traceSink = { addEvents.add(it) }
        deliverFullUnknownMenu(add)
        addEvents.clear()
        val addItem = add.session.wordMenu.single { it.kind == WordMenuItemKind.ADD_WORD }
        val beforeCalls = add.editor.textBeforeCalls
        val afterCalls = add.editor.textAfterCalls
        add.session.traceAddWordMenu(addItem)
        assertEquals(beforeCalls, add.editor.textBeforeCalls)
        assertEquals(afterCalls, add.editor.textAfterCalls)
        val addEvent = addEvents.single()
        assertEquals(TraceAction.ADD_WORD, addEvent.action)
        assertNull(addEvent.slot)
        assertEquals("Xkopr", addEvent.label)
        assertEquals(TraceTextSnapshot("Xkopr", ""), addEvent.textSnapshot)

        // The confirmed-word menu keeps the pre-validation snapshot for its ADD_WORD row.
        val confirmed = confirmedMarkedFixture()
        val confirmedEvents = mutableListOf<EditorTraceEvent>()
        confirmed.session.traceSink = { confirmedEvents.add(it) }
        tapConfirmedWord(confirmed, 3)
        assertTrue(confirmed.engine.deliverLatest(fullUnknownMenuResult()))
        confirmedEvents.clear()
        val confirmedItem = confirmed.session.wordMenu.single { it.kind == WordMenuItemKind.ADD_WORD }
        confirmed.session.traceAddWordMenu(confirmedItem)
        val confirmedEvent = confirmedEvents.single()
        assertEquals(TraceAction.ADD_WORD, confirmedEvent.action)
        assertNull(confirmedEvent.slot)
        assertEquals("Xkopr", confirmedEvent.label)
        // The tap left the caret at the end of the word, before the trailing space.
        assertEquals(TraceTextSnapshot("Xkopr", " "), confirmedEvent.textSnapshot)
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
                StyledComposition("Xkoprx", true),
                f.editor.composingTextCalls.last(),
            )
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals("Xkoprx", f.editor.text)
            // A known continuation settles the word and restores the plain presentation.
            assertTrue(f.session.currentRequest is SuggestionRequest.ForWord)
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            assertNull(f.session.unknownWord)
            assertEquals(
                StyledComposition("Xkoprx", false),
                f.editor.composingTextCalls.last(),
            )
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
            val commitsBefore = f.editor.commitTextCalls.size
            val outcome = f.session.commitBoundary(" ")
            assertEquals("Xkopr ", outcome.committed)
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(before, f.editor.composingTextCalls.size)
            assertEquals(commitsBefore + 1, f.editor.commitTextCalls.size)
            // Spans cover only the word: the boundary space is appended plain.
            assertEquals(
                StyledComposition("Xkopr ", true, 5),
                f.editor.commitTextCalls.last(),
            )
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            f.session.commitLetter("z")
            assertEquals(StyledComposition("z", false), f.editor.composingTextCalls.last())
            assertFalse(f.styledCalls().drop(before).any { it.underline })
        }

        run {
            val f = marked()
            assertEquals("Xkopr", f.session.onEnter())
            val payload = f.session.enterCommitText("Xkopr")
            assertEquals(StyledComposition("Xkopr", true, 5), payload)
            assertNull(f.session.unknownWord)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            f.session.confirmEnterCommit("Xkopr")
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        }

        run {
            val f = StylingFixture()
            f.type("hola")
            assertEquals("hola", f.session.onEnter())
            assertTrue(f.session.enterCommitText("hola") is String)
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
    fun unknownWordContinuationKeepsUnderlineAndCarriesMarkUntilNextResult() {
        fun marked(): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.type("Xkopr")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
            return f
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            assertEquals(StyledComposition("Xkoprx", true), f.editor.composingTextCalls.last())
            // The mark still names the previous word so the underline covers the whole continuation.
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertTrue(f.session.chips.isEmpty())
            assertEquals(SuggestionRequest.ForWord("Xkoprx", true), f.session.currentRequest)
            // Rows of the previous menu are stale while the continuation request is in flight.
            assertFalse(f.session.isCurrentMenuItem(f.session.wordMenu.first()))

            val calls = f.editor.composingTextCalls.size
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals("Xkoprx", f.session.unknownWord?.word)
            // The underline already covers the continued word, so the result needs no resend.
            assertEquals(calls, f.editor.composingTextCalls.size)

            assertTrue(f.engine.replayLast(EngineResult(known = true, complete = true)))
            assertNull(f.session.unknownWord)
            assertEquals(StyledComposition("Xkoprx", false), f.editor.composingTextCalls.last())
            assertEquals("Xkoprx", f.editor.text)
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            val before = f.editor.composingTextCalls.size
            assertTrue(f.engine.deliverOldest(unknownMenuResult()))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals("Xkoprx", f.session.composition)
            assertEquals(before, f.editor.composingTextCalls.size)
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            assertTrue(f.engine.deliverLatest(EngineResult(known = false, complete = false)))
            assertNull(f.session.unknownWord)
            assertEquals(StyledComposition("Xkoprx", false), f.editor.composingTextCalls.last())
            assertEquals("Xkoprx", f.editor.text)
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            val before = f.editor.composingTextCalls.size
            f.session.suggestionsEnabled = false
            assertNull(f.session.unknownWord)
            assertEquals(before + 1, f.editor.composingTextCalls.size)
            assertEquals(StyledComposition("Xkoprx", false), f.editor.composingTextCalls.last())
        }
    }

    @Test
    fun continuedUnknownWordBoundaryAndEnterKeepFullWordSpansAndMarks() {
        fun marked(): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.type("Xkopr")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            return f
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            assertEquals(StyledComposition("Xkoprx", true), f.editor.composingTextCalls.last())
            f.editor.regionCalls.clear()
            val styledBefore = f.editor.composingTextCalls.size
            val outcome = f.session.commitBoundary(" ")
            assertEquals(BoundaryOutcome("Xkoprx ", "Xkoprx", false), outcome)
            assertEquals(listOf("Xkoprx "), f.editor.commitCalls)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(payload is StyledComposition)
            assertEquals(StyledComposition("Xkoprx ", true, 6), payload)
            assertEquals("Xkoprx ", f.editor.text)
            assertTrue(f.session.isMarkedUnknownWord("Xkoprx"))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(f.editor.regionCalls.isEmpty())
            assertEquals(styledBefore, f.editor.composingTextCalls.size)
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            val pending = f.session.onEnter()
            assertEquals("Xkoprx", pending)
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
            val payload = f.session.enterCommitText(pending!!)
            assertTrue(payload is StyledComposition)
            assertEquals(StyledComposition("Xkoprx", true), payload)
            assertEquals("otro", f.session.enterCommitText("otro"))
            assertTrue(f.editor.commitText(payload))
            assertEquals("Xkoprx", f.editor.text)
            f.session.confirmEnterCommit(pending)
            assertTrue(f.session.isMarkedUnknownWord("Xkoprx"))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            assertNull(f.session.unknownWord)
            assertEquals(StyledComposition("Xkoprx", false), f.editor.composingTextCalls.last())
            f.editor.commitTextCalls.clear()
            val outcome = f.session.commitBoundary(" ")
            assertEquals(BoundaryOutcome("Xkoprx ", "Xkoprx", false), outcome)
            assertTrue(f.editor.commitTextCalls.single() is String)
            assertEquals("Xkoprx ", f.editor.text)
            assertFalse(f.session.isMarkedUnknownWord("Xkoprx"))
        }

        run {
            val f = marked()
            f.session.commitLetter("x")
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            assertNull(f.session.unknownWord)
            val pending = f.session.onEnter()
            assertEquals("Xkoprx", pending)
            assertTrue(f.session.enterCommitText(pending!!) is String)
            f.session.confirmEnterCommit(pending)
            assertFalse(f.session.isMarkedUnknownWord("Xkoprx"))
        }
    }

    @Test
    fun gatedContinuedUnknownWordsNeverUnderlineMarkOrSpan() {
        val cases = listOf(
            GateCase("settingOff", suggestionsSetting = false),
            GateCase("noSuggestions", flags = EditorFlags(noSuggestions = true)),
            GateCase(
                "noPersonalizedLearning",
                flags = EditorFlags(noPersonalizedLearning = true),
                result = unknownMenuResult(),
            ),
            GateCase("password", flags = EditorFlags.from(0, 0x81)),
            GateCase("email", flags = EditorFlags.from(0, 0x21)),
            GateCase("emptyMenu", addWord = false, result = unknownMenuResult()),
            GateCase("knownWord", result = EngineResult(known = true, complete = true)),
            GateCase("suggestionsOff", suggestionsEnabled = false),
        )
        fun prepare(gate: GateCase): StylingFixture {
            val f = StylingFixture(
                addWord = gate.addWord,
                flags = gate.flags,
                suggestionsEnabledFlag = gate.suggestionsEnabled,
                suggestionsSettingFlag = gate.suggestionsSetting,
            )
            f.type("Xkopr")
            val result = gate.result
            if (result == null) {
                assertTrue(gate.name, f.engine.requests.isEmpty())
                assertFalse(gate.name, f.engine.deliverLatest(unknownMenuResult()))
            } else {
                assertTrue(gate.name, f.engine.requests.isNotEmpty())
                assertTrue(gate.name, f.engine.deliverLatest(result))
            }
            assertNull(gate.name, f.session.unknownWord)
            f.session.commitLetter("x")
            if (result == null) {
                assertFalse(gate.name, f.engine.deliverLatest(unknownMenuResult()))
            } else {
                assertTrue(gate.name, f.engine.deliverLatest(result))
            }
            assertNull(gate.name, f.session.unknownWord)
            assertTrue(gate.name, f.session.wordMenu.isEmpty())
            assertEquals(gate.name, "Xkoprx", f.session.composition)
            assertTrue(gate.name, f.styledCalls().none { it.underline })
            return f
        }
        for (gate in cases) {
            val f = prepare(gate)
            val outcome = f.session.commitBoundary(" ")
            assertEquals(gate.name, BoundaryOutcome("Xkoprx ", "Xkoprx", false), outcome)
            assertEquals(gate.name, listOf("Xkoprx "), f.editor.commitCalls)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(gate.name, payload is String)
            assertEquals(gate.name, "Xkoprx ", payload.toString())
            assertEquals(gate.name, "Xkoprx ", f.editor.text)
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkoprx"))
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(gate.name, f.session.consumeWordMenuOpenRequest())
            assertTrue(gate.name, f.styledCalls().none { it.underline })
        }
        for (gate in cases) {
            val f = prepare(gate)
            val pending = f.session.onEnter()
            assertNotNull(gate.name, pending)
            assertEquals(gate.name, "Xkoprx", pending)
            val enterText = pending!!
            val enterPayload = f.session.enterCommitText(enterText)
            assertTrue(gate.name, enterPayload is String)
            assertEquals(gate.name, "Xkoprx", enterPayload.toString())
            assertTrue(gate.name, f.editor.commitText(enterPayload))
            f.session.confirmEnterCommit(enterText)
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkoprx"))
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(gate.name, f.styledCalls().none { it.underline })
        }
    }

    @Test
    fun continuedMarkedUnknownWordsKeepBoundedFifoOf64() {
        val f = StylingFixture(addWord = true)
        val words = (0 until 65).map { i ->
            "Xk" + ('a' + i / 26) + ('a' + i % 26)
        }
        for (word in words) {
            val head = word.dropLast(1)
            f.type(head)
            assertTrue(word, f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(word, head, f.session.unknownWord?.word)
            f.session.commitLetter(word.last().toString())
            assertTrue(word, f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(word, word, f.session.unknownWord?.word)
            val outcome = f.session.commitBoundary(" ")
            assertEquals(word, BoundaryOutcome("$word ", word, false), outcome)
            assertTrue(word, f.session.isMarkedUnknownWord(word))
        }
        assertFalse(f.session.isMarkedUnknownWord(words.first()))
        assertTrue(f.session.isMarkedUnknownWord(words[1]))
        assertTrue(f.session.isMarkedUnknownWord(words.last()))
        var kept = 0
        for (word in words) if (f.session.isMarkedUnknownWord(word)) kept++
        assertEquals(64, kept)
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
        // The rejected edit never advanced the local word, so its mark stays.
        assertEquals("Xkopr", h.session.unknownWord?.word)
        h.session.commitLetter("x")
        assertEquals("Xkoprx", h.session.composition)
        assertEquals("Xkopr", h.editor.text)
        assertTrue(h.styledCalls().none { it.value.isEmpty() })
    }

    private fun correctionResult(word: String): EngineResult = EngineResult(
        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, word + "2", 900)),
    )

    @Test
    fun traceResultOkReportsExactLatencyRequestWordChipsAndNoExtraReads() {
        var now = 1_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        val readsBefore = f.editor.textBeforeCalls
        val afterBefore = f.editor.textAfterCalls
        now = 1_042L
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))

        val result = events.single()
        assertEquals(TraceAction.RESULT, result.action)
        assertEquals("ForWord", result.request)
        assertEquals(1L, result.requestId)
        assertEquals(42L, result.latencyMs)
        assertEquals("ok", result.outcome)
        assertEquals("hola", result.word)
        assertEquals("", result.composition)
        assertEquals(listOf(TraceChip("CORRECTION", 1, "hola2", score = 900)), result.chips)
        assertNull(result.textSnapshot)
        assertEquals(readsBefore, f.editor.textBeforeCalls)
        assertEquals(afterBefore, f.editor.textAfterCalls)
    }

    @Test
    fun traceResultForNextWordUsesEmptyWordAndPreviousContext() {
        var now = 2_000L
        val f = Fixture("Hola ", 5, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        now = 2_025L
        assertTrue(f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("que")))))

        val result = events.single()
        assertEquals("ForNextWord", result.request)
        assertEquals(1L, result.requestId)
        assertEquals(25L, result.latencyMs)
        assertEquals("ok", result.outcome)
        assertEquals("", result.word)
        assertEquals("", result.composition)
        assertEquals("Hola", result.prev1)
        assertEquals("", result.prev2)
        assertEquals(listOf(TraceChip("NEXT_WORD", 1, "que")), result.chips)
    }

    @Test
    fun traceResultChipsCarryEngineOriginAndAddWordStaysUnknown() {
        var now = 1_000L
        val word = Fixture("hola", 4, traceClockMs = { now })
        word.engine.autoRespond = false
        val wordEvents = mutableListOf<EditorTraceEvent>()
        word.session.traceSink = { wordEvents.add(it) }
        word.syncAndRequest()
        now = 1_010L
        assertTrue(
            word.engine.deliverLatest(
                EngineResult(
                    corrections = listOf(
                        SuggestExItem(SuggestionKind.CORRECTION, "holla", 900, false, ChipOrigin.USER),
                    ),
                ),
            ),
        )
        assertEquals(
            listOf(TraceChip("CORRECTION", 1, "holla", "user", 900)),
            wordEvents.single().chips,
        )

        var nextNow = 2_000L
        val next = Fixture("Hola ", 5, traceClockMs = { nextNow })
        next.engine.autoRespond = false
        val nextEvents = mutableListOf<EditorTraceEvent>()
        next.session.traceSink = { nextEvents.add(it) }
        next.syncAndRequest()
        nextNow = 2_025L
        assertTrue(
            next.engine.deliverLatest(
                EngineResult(
                    nextWords = listOf(
                        NextWord("que", ChipOrigin.LEARNED),
                        NextWord("como", ChipOrigin.PACK),
                    ),
                ),
            ),
        )
        assertEquals(
            listOf(
                TraceChip("NEXT_WORD", 1, "que", "learned"),
                TraceChip("NEXT_WORD", 2, "como", "pack"),
            ),
            nextEvents.single().chips,
        )

        var addNow = 3_000L
        val add = Fixture("Xkopr", 5, addWord = true, traceClockMs = { addNow })
        add.engine.autoRespond = false
        val addEvents = mutableListOf<EditorTraceEvent>()
        add.session.traceSink = { addEvents.add(it) }
        add.syncAndRequest()
        addNow = 3_010L
        assertTrue(add.engine.deliverLatest(EngineResult(known = false)))
        val addChip = requireNotNull(addEvents.single().chips).single()
        assertEquals("ADD_WORD", addChip.kind)
        assertEquals("unknown", addChip.origin)
    }

    @Test
    fun menuItemRebuildsChipWithItemOrigin() {
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    corrections = listOf(
                        SuggestExItem(SuggestionKind.CORRECTION, "corta", 90, false, ChipOrigin.USER),
                    ),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        deliverCurrentUnknown(f)
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        assertEquals(ChipOrigin.USER, item.origin)
        var applied: SuggestionChip? = null
        val outcome = f.session.tapWordMenuItem(item) { applied = it }
        assertEquals(ChipApplyOutcome.Inserted("corta "), outcome)
        assertEquals(SuggestionChip("corta", SuggestionKind.CORRECTION, 90, false, ChipOrigin.USER), applied)
    }

    @Test
    fun traceResultStaleUsesCallbackLatencyAndEmptyChips() {
        var now = 3_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        now = 3_050L
        f.session.resetComposition()
        now = 3_080L
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))

        val result = events.single()
        assertEquals("stale", result.outcome)
        assertEquals(1L, result.requestId)
        assertEquals(80L, result.latencyMs)
        assertEquals("ForWord", result.request)
        assertEquals("hola", result.word)
        assertEquals("", result.composition)
        assertTrue(result.chips!!.isEmpty())
    }

    @Test
    fun traceResultErrorWhenCurrentCallbackIsIncomplete() {
        var now = 4_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        now = 4_030L
        assertTrue(f.engine.deliverLatest(EngineResult(complete = false)))

        val result = events.single()
        assertEquals("error", result.outcome)
        assertEquals(30L, result.latencyMs)
        assertTrue(result.chips!!.isEmpty())
    }

    @Test
    fun traceResultCancelledOnReplacementAndOldCallbackDoesNotDuplicate() {
        var now = 5_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        now = 5_100L
        f.session.commitLetter("s")

        val cancelled = events.single { it.action == TraceAction.RESULT }
        assertEquals("cancelled", cancelled.outcome)
        assertEquals(1L, cancelled.requestId)
        assertEquals(100L, cancelled.latencyMs)
        assertEquals("ForWord", cancelled.request)
        assertEquals("hola", cancelled.word)
        assertEquals("holas", cancelled.composition)
        assertTrue(cancelled.chips!!.isEmpty())
        assertEquals("newer_request", cancelled.cancelReason)

        val oldResult = correctionResult("hola")
        now = 5_150L
        assertTrue(f.engine.deliverOldest(oldResult))
        assertTrue(f.engine.replayLast(oldResult))
        assertEquals(1, events.count { it.action == TraceAction.RESULT })

        now = 5_300L
        assertTrue(f.engine.deliverLatest(correctionResult("holas")))
        val results = events.filter { it.action == TraceAction.RESULT }
        assertEquals(2, results.size)
        val fresh = results[1]
        assertEquals("ok", fresh.outcome)
        assertEquals(2L, fresh.requestId)
        assertEquals(200L, fresh.latencyMs)
        assertEquals("holas", fresh.word)
        assertEquals("holas", fresh.composition)
        assertEquals(listOf(TraceChip("CORRECTION", 1, "holas2", score = 900)), fresh.chips)
        assertNull(fresh.cancelReason)
    }

    @Test
    fun traceStripKindsAndUnknownWordMirrorVisibleStripSlots() {
        val f = Fixture(addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "casa", 900)),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "ca") f.session.commitLetter(c.toString())
        assertNotNull(f.session.unknownWord)
        val result = events.last { it.action == TraceAction.RESULT }
        assertEquals(listOf("UNKNOWN", "CORRECTION", "ADD"), result.stripKinds)
        assertEquals(true, result.unknownWord)
        val state = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
        )
        assertEquals(listOf("UNKNOWN", "CORRECTION", "ADD"), state.stripKinds)
        assertEquals(true, state.unknownWord)

        // Known word without chips: three EMPTY slots and no unknown flag.
        val g = Fixture("hola", 4)
        g.engine.autoRespond = false
        g.engine.handle = { EngineResult(known = true) }
        val knownEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { knownEvents.add(it) }
        g.syncAndRequest()
        assertTrue(g.engine.deliverLatest(EngineResult(known = true)))
        val knownResult = knownEvents.last { it.action == TraceAction.RESULT }
        assertEquals("ok", knownResult.outcome)
        assertEquals(listOf("EMPTY", "EMPTY", "EMPTY"), knownResult.stripKinds)
        assertEquals(false, knownResult.unknownWord)

        // Host snapshots carry the closed strip tokens without text.
        val h = Fixture("hola", 4)
        h.engine.handle = {
            EngineResult(
                corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola2", 900)),
                known = true,
            )
        }
        h.syncAndRequest()
        val chip = h.correctionChip()
        assertNotNull(chip)
        val hostEvents = mutableListOf<EditorTraceEvent>()
        h.session.traceSink = { hostEvents.add(it) }
        h.session.tapChip(chip!!)
        val host = hostEvents.first { it.action == TraceAction.HOST }
        val hostStrip = host.stripKinds!!
        assertEquals(3, hostStrip.size)
        assertTrue(hostStrip.all { it in TraceRecorder.TRACE_STRIP_KINDS })
        assertEquals(h.session.unknownWord != null, host.unknownWord)
    }

    @Test
    fun traceResultIdsAreMonotonicAndNotConsumedWhileSinkIsAbsent() {
        var now = 6_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        f.syncAndRequest()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))
        assertTrue(events.isEmpty())

        f.session.commitLetter("s")
        now = 6_050L
        assertTrue(f.engine.deliverLatest(correctionResult("holas")))
        val first = events.single { it.action == TraceAction.RESULT }
        assertEquals(1L, first.requestId)

        f.session.commitLetter("a")
        f.session.traceSink = null
        events.clear()
        now = 6_100L
        assertTrue(f.engine.deliverLatest(correctionResult("holasa")))
        assertTrue(events.isEmpty())

        f.session.traceSink = { events.add(it) }
        f.session.commitLetter("b")
        now = 6_150L
        assertTrue(f.engine.deliverLatest(correctionResult("holasab")))
        val third = events.single { it.action == TraceAction.RESULT }
        assertEquals(3L, third.requestId)
        assertTrue(third.requestId!! > first.requestId!!)
    }

    @Test
    fun traceResultPendingIsDiscardedOnResetFieldWithoutEmission() {
        var now = 7_000L
        val f = Fixture("hola", 4, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        f.session.resetField(EditorFlags())
        f.session.autocorrectEnabled = false
        f.session.suggestionsEnabled = true
        now = 7_050L
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))
        assertTrue(events.isEmpty())

        f.session.syncSelection()
        f.session.requestSuggestions()
        now = 7_060L
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))
        val result = events.single { it.action == TraceAction.RESULT }
        assertEquals(2L, result.requestId)
    }

    @Test
    fun traceHostChipApplyReplaceReportsDecisionDeleteCountOrderAndSuccess() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))

        val host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals("Replace", host.decision)
        assertEquals(4L, host.deleteCount)
        assertEquals("ForWord", host.request)
        assertNull(host.textSnapshot)
        assertEquals("", host.word)
        assertEquals("", host.composition)
        assertTrue(host.chips!!.isEmpty())
        val actions = events.map { it.action }
        assertTrue(actions.indexOf(TraceAction.CHIP) < actions.indexOf(TraceAction.HOST))
        assertTrue(actions.indexOf(TraceAction.HOST) < actions.lastIndexOf(TraceAction.COMMIT))
        assertEquals(
            listOf(TraceAction.CHIP, TraceAction.COMMIT),
            events.filter { it.textSnapshot != null }.map { it.action },
        )
    }

    @Test
    fun traceHostChipApplyInsertReportsCompositionDeletionAndSuccess() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

        val host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals("Insert", host.decision)
        assertEquals(4L, host.deleteCount)
        assertEquals("ForWord", host.request)
        assertNull(host.textSnapshot)
    }

    @Test
    fun traceHostChipApplyIgnoreReportsZeroDeleteCountWithoutCommit() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        f.editor.select(0, 1)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip))

        val host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals("Ignore", host.decision)
        assertEquals(0L, host.deleteCount)
        assertEquals("ForWord", host.request)
        assertTrue(events.none { it.action == TraceAction.COMMIT })
    }

    @Test
    fun traceHostChipApplyReplaceFailuresRecordFailedOps() {
        val finish = Fixture("hola", 4)
        finish.syncAndRequest()
        val chip = finish.session.chips.first()
        finish.editor.finishResult = false
        var events = mutableListOf<EditorTraceEvent>()
        finish.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, finish.session.tapChip(chip))
        var host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(false, host.hostOk)
        assertEquals(listOf("finish_composing"), host.failed)
        assertEquals("Replace", host.decision)
        assertEquals(0L, host.deleteCount)
        assertTrue(events.none { it.action == TraceAction.COMMIT })

        val delete = Fixture("hola", 4)
        delete.syncAndRequest()
        val deleteChip = delete.session.chips.first()
        delete.editor.deleteResult = false
        events = mutableListOf()
        delete.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, delete.session.tapChip(deleteChip))
        host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(false, host.hostOk)
        assertEquals(listOf("delete_surrounding"), host.failed)
        assertEquals(4L, host.deleteCount)
        assertTrue(events.none { it.action == TraceAction.COMMIT })

        val commit = Fixture("hola", 4)
        commit.syncAndRequest()
        val commitChip = commit.session.chips.first()
        commit.editor.commitResults.addAll(listOf(false, true))
        events = mutableListOf()
        commit.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, commit.session.tapChip(commitChip))
        host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(false, host.hostOk)
        assertEquals(listOf("commit_text"), host.failed)
        assertEquals("Replace", host.decision)
        assertEquals(4L, host.deleteCount)
        assertEquals(listOf("hola2 ", "hola"), commit.editor.commitCalls)
        assertEquals("hola", commit.editor.text)
        assertTrue(events.none { it.action == TraceAction.COMMIT })
    }

    @Test
    fun traceHostChipApplyInsertCommitFailureRestoresComposition() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        val priorCommits = f.editor.commitCalls.size
        f.editor.commitResults.addAll(listOf(false, true))
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!))

        val host = events.single { it.action == TraceAction.HOST && it.op == "chip_apply" }
        assertEquals(false, host.hostOk)
        assertEquals(listOf("commit_text"), host.failed)
        assertEquals("Insert", host.decision)
        assertEquals(4L, host.deleteCount)
        assertEquals("Hola", f.editor.text)
        assertEquals(listOf("Hola2 ", "Hola"), f.editor.commitCalls.drop(priorCommits))
        assertTrue(events.none { it.action == TraceAction.COMMIT })
    }

    @Test
    fun traceHostSyncCompositionReportsSetComposingSuccessAndFailure() {
        val ok = Fixture(addWord = true)
        ok.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        ok.session.traceSink = { events.add(it) }
        ok.session.commitLetter("h")
        ok.session.commitLetter("o")
        events.clear()
        assertTrue(ok.engine.deliverLatest(
            EngineResult(corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola", 900))),
        ))
        assertEquals(listOf(TraceAction.RESULT, TraceAction.HOST), events.map { it.action })
        val host = events[1]
        assertEquals("sync_composition", host.op)
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals("ForWord", host.request)
        assertNull(host.textSnapshot)

        val fail = Fixture(addWord = true)
        fail.engine.autoRespond = false
        val failEvents = mutableListOf<EditorTraceEvent>()
        fail.session.traceSink = { failEvents.add(it) }
        fail.session.commitLetter("h")
        fail.session.commitLetter("o")
        failEvents.clear()
        fail.editor.setComposingResult = false
        assertTrue(fail.engine.deliverLatest(
            EngineResult(corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola", 900))),
        ))
        val failedHost = failEvents.single { it.action == TraceAction.HOST }
        assertEquals("sync_composition", failedHost.op)
        assertEquals(false, failedHost.hostOk)
        assertEquals(listOf("set_composing"), failedHost.failed)
    }

    @Test
    fun traceHostSyncCompositionRecordsRegionBoundSuccessAndFailure() {
        val ok = Fixture(addWord = true)
        ok.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        ok.session.traceSink = { events.add(it) }
        ok.session.commitLetter("h")
        ok.session.commitLetter("o")
        events.clear()
        setPrivateBoolean(ok.session, "hostSpanNeedsBound", true)
        assertTrue(ok.engine.deliverLatest(
            EngineResult(corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola", 900))),
        ))
        val host = events.single { it.action == TraceAction.HOST }
        assertEquals("sync_composition", host.op)
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals(2 to 2, ok.editor.regionCalls.last())

        val fail = Fixture(addWord = true)
        fail.engine.autoRespond = false
        val failEvents = mutableListOf<EditorTraceEvent>()
        fail.session.traceSink = { failEvents.add(it) }
        fail.session.commitLetter("h")
        fail.session.commitLetter("o")
        failEvents.clear()
        setPrivateBoolean(fail.session, "hostSpanNeedsBound", true)
        fail.editor.setComposingRegionResult = false
        assertTrue(fail.engine.deliverLatest(
            EngineResult(corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola", 900))),
        ))
        val failedHost = failEvents.single { it.action == TraceAction.HOST }
        assertEquals("sync_composition", failedHost.op)
        assertEquals(false, failedHost.hostOk)
        assertEquals(listOf("set_composing_region"), failedHost.failed)
        assertEquals("ho", fail.editor.composingTextCalls.last().toString())
    }

    @Test
    fun traceHostResetCompositionReportsFinishSuccessAndFailure() {
        val ok = Fixture()
        for (c in "hola") ok.session.commitLetter(c.toString())
        ok.editor.select(0, 2)
        ok.session.syncSelection()
        val events = mutableListOf<EditorTraceEvent>()
        ok.session.traceSink = { events.add(it) }
        val finishesBefore = ok.editor.finishCalls
        ok.session.requestSuggestions()
        val host = events.single { it.action == TraceAction.HOST && it.op == "reset_composition" }
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals("None", host.request)
        assertNull(host.textSnapshot)
        assertEquals(1, ok.editor.finishCalls - finishesBefore)

        val fail = Fixture()
        for (c in "hola") fail.session.commitLetter(c.toString())
        fail.editor.select(0, 2)
        fail.session.syncSelection()
        fail.editor.finishResult = false
        val failEvents = mutableListOf<EditorTraceEvent>()
        fail.session.traceSink = { failEvents.add(it) }
        fail.session.requestSuggestions()
        val failedHost = failEvents.single {
            it.action == TraceAction.HOST && it.op == "reset_composition"
        }
        assertEquals(false, failedHost.hostOk)
        assertEquals(listOf("finish_composing"), failedHost.failed)
        assertEquals("hola", fail.session.composition)
        assertTrue(fail.session.hostCompositionUnsafe)

        failEvents.clear()
        fail.editor.setComposingRegionResult = false
        fail.session.requestSuggestions()
        val regionHost = failEvents.single {
            it.action == TraceAction.HOST && it.op == "reset_composition"
        }
        assertEquals(false, regionHost.hostOk)
        assertEquals(listOf("set_composing_region"), regionHost.failed)
    }

    @Test
    fun traceHostResetCompositionEmitsForStaleSelectionRegionOnly() {
        val f = Fixture("hola", 4)
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.session.onUpdateSelection(4, 4, 0, 4)
        val host = events.single { it.action == TraceAction.HOST && it.op == "reset_composition" }
        assertEquals(true, host.hostOk)
        assertTrue(host.failed.isEmpty())
        assertEquals(1, f.editor.finishCalls)
        assertNull(host.textSnapshot)
    }

    @Test
    fun traceHostEventsAreNotEmittedWhenNoHostCallIsAttempted() {
        val f = Fixture("hola", 4)
        f.editor.select(0, 2)
        f.session.syncSelection()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.session.requestSuggestions()
        assertTrue(events.none { it.action == TraceAction.HOST })

        val g = Fixture()
        g.engine.handle = { EngineResult() }
        val gEvents = mutableListOf<EditorTraceEvent>()
        g.session.traceSink = { gEvents.add(it) }
        g.session.commitLetter("h")
        assertTrue(gEvents.none { it.action == TraceAction.HOST })
    }

    @Test
    fun traceV2EventsDoNotAddSnapshotReadsDuringChipHostAndCallbacks() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.session.chips.first()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val beforeMax = f.editor.textBeforeLengths.count {
            it == TraceRecorder.MAX_BEFORE_SCALARS
        }
        val afterMax = f.editor.textAfterLengths.count {
            it == TraceRecorder.MAX_AFTER_SCALARS
        }
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))
        // Pre-chip and post-commit snapshots reuse existing read call sites at trace
        // maxima; tracing still adds no editor calls beyond the OFF path.
        assertEquals(
            beforeMax + 2,
            f.editor.textBeforeLengths.count { it == TraceRecorder.MAX_BEFORE_SCALARS },
        )
        assertEquals(
            afterMax + 2,
            f.editor.textAfterLengths.count { it == TraceRecorder.MAX_AFTER_SCALARS },
        )
        assertTrue(events.any { it.action == TraceAction.HOST })
        events.filter { it.action == TraceAction.HOST || it.action == TraceAction.RESULT }
            .forEach { assertNull(it.textSnapshot) }
    }

    @Test
    fun longFieldReplaceChipAppliesWithBoundedSuffixReads() {
        val prefix = "x".repeat(5000) + " Por "
        val original = prefix + "hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        var applied = false
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip!!) { applied = true })
        assertTrue(applied)
        assertEquals(prefix + "hola2 ", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertEquals(listOf("hola2 "), f.editor.commitCalls)
        assertFalse(f.session.hostCompositionUnsafe)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096 + 64)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun longFieldInsertChipWithCompositionAppliesWithinBoundedReads() {
        val prefix = "x".repeat(6000) + " "
        val f = Fixture(prefix, prefix.length)
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals("Hola", f.session.composition)
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        var applied = false
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!) { applied = true })
        assertTrue(applied)
        assertEquals(prefix + "Hola2 ", f.editor.text)
        assertEquals("", f.session.composition)
        assertFalse(f.session.hostCompositionUnsafe)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096 + 64)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun longFieldChipRestoresUnderAndOverDeleteWithinWindow() {
        val original = "x".repeat(5000) + " Por hola"
        for ((extra, restore) in listOf(70 to original.takeLast(74), -2 to "la")) {
            val f = Fixture(original, original.length)
            f.syncAndRequest()
            f.editor.deleteExtraBefore = extra
            val chip = f.session.chips.firstOrNull { it.text == "hola2" }
            assertNotNull(chip)
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!))
            assertEquals(original, f.editor.text)
            assertEquals(listOf(4 to 0), f.editor.deleteCalls)
            assertEquals(listOf(restore), f.editor.commitCalls)
            assertFalse(f.session.hostCompositionUnsafe)
            val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
            assertTrue(reads.isNotEmpty())
            assertTrue(reads.maxOrNull()!! <= 4096 + 64)
            assertTrue(reads.none { it >= 1_000_000 })
        }
    }

    @Test
    fun longFieldMismatchedCommitRestoresCapturedSuffix() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val regionStart = original.length - "Por hola".length
        f.editor.composingStart = regionStart
        f.editor.composingEnd = original.length
        f.editor.keepComposingOnDelete = true
        f.editor.finishKeepsComposing = true
        // A host ignoring the bound keeps the wider surviving span alive, exercising the
        // mismatched-commit restore path in a long field.
        f.editor.ignoreComposingRegion = true
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals(original, f.editor.text)
        assertEquals(listOf("hola2 ", "Por hola"), f.editor.commitCalls)
        assertEquals(listOf(4 to 0, 6 to 0), f.editor.deleteCalls)
        assertEquals(listOf(5009 to 5009, 5007 to 5007), f.editor.regionCalls)
        assertFalse(f.session.hostCompositionUnsafe)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096 + 64)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun uncertainCompositionOnLongFieldAbortsTypingAndDeleteWithinBoundedReads() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        // A rejected finish leaves the host composition uncertain without writing.
        f.editor.finishResult = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!))
        assertTrue(f.session.hostCompositionUnsafe)
        assertEquals(original, f.editor.text)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.editor.deleteCalls.isEmpty())
        val commits = f.editor.commitCalls.size
        val composing = f.editor.composingTextCalls.size
        val regions = f.editor.regionCalls.size
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()

        f.session.commitLetter("a")
        f.session.deleteBackward()
        assertEquals(original, f.editor.text)
        assertEquals(commits, f.editor.commitCalls.size)
        assertEquals(composing, f.editor.composingTextCalls.size)
        assertEquals(regions, f.editor.regionCalls.size)
        assertTrue(f.session.hostCompositionUnsafe)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun longFieldOverDeleteBeyondWindowWithExtractNullAfterDeleteDoesNotWriteBlindRestore() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        // The host removes 5004 chars (count 4 + 5000 extra, beyond the truncated 4096
        // window) and extractedSelection() turns null after the delete.
        f.editor.deleteExtraBefore = 5000
        f.editor.extractedNullAfterDelete = true
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("x".repeat(5), f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(listOf(5009 to 5009), f.editor.regionCalls)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun longFieldOverDeleteWithinWindowWithExtractNullAfterDeleteAbortsWithoutRestore() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        f.editor.deleteExtraBefore = 70
        f.editor.extractedNullAfterDelete = true
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("x".repeat(4935), f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(listOf(5009 to 5009), f.editor.regionCalls)
    }

    @Test
    fun longFieldExactDeleteWithExtractNullAfterDeleteStillAppliesChip() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        f.editor.extractedNullAfterDelete = true
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        var applied = false
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip!!) { applied = true })
        assertTrue(applied)
        assertEquals("x".repeat(5000) + " Por hola2 ", f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertEquals(listOf("hola2 "), f.editor.commitCalls)
        assertEquals(listOf(5009 to 5009), f.editor.regionCalls)
        assertFalse(f.session.hostCompositionUnsafe)
        val reads = f.editor.textBeforeLengths + f.editor.textAfterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096 + 64)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun longFieldOverDeleteBeyondWindowWithRealAfterCaretAbortsWithoutWriting() {
        val original = "x".repeat(5000) + " Por hola"
        val f = Fixture(original, original.length)
        f.syncAndRequest()
        val chip = f.session.chips.firstOrNull { it.text == "hola2" }
        assertNotNull(chip)
        // A real post-delete caret is still not enough to restore when the host removed
        // more chars than the captured truncated window.
        f.editor.deleteExtraBefore = 5000
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("x".repeat(5), f.editor.text)
        assertEquals(listOf(4 to 0), f.editor.deleteCalls)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(listOf(5009 to 5009), f.editor.regionCalls)
    }

    private fun confirmedMarkedFixture(): Fixture {
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else defaultResult(request)
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        val outcome = f.session.commitBoundary(" ")
        assertEquals("Xkopr ", outcome.committed)
        assertEquals("Xkopr ", f.editor.text)
        assertEquals("", f.session.composition)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        return f
    }

    // Same marked word behind an 81-char prefix (word end at 86, inside the current
    // LOOKBEHIND_CHARS window): stale callback offsets still disagree with the real
    // host selection and are never treated as a tap.
    private fun longConfirmedMarkedFixture(): Fixture {
        val prefix = "a".repeat(80) + " "
        val f = Fixture(prefix, prefix.length, addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else defaultResult(request)
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        val outcome = f.session.commitBoundary(" ")
        assertEquals("Xkopr ", outcome.committed)
        assertEquals(prefix + "Xkopr ", f.editor.text)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        return f
    }

    private fun tapConfirmedWord(f: Fixture, cursor: Int) {
        f.editor.setCursor(cursor)
        f.session.onUpdateSelection(cursor, cursor)
    }

    private fun tapConfirmedWord(f: StylingFixture, cursor: Int) {
        f.editor.setCursor(cursor)
        f.session.onUpdateSelection(cursor, cursor)
    }

    private fun openConfirmedMenu(f: Fixture, cursor: Int = 3): Fixture {
        tapConfirmedWord(f, cursor)
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        return f
    }

    private fun markedStylingFixture(): StylingFixture {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        val outcome = f.session.commitBoundary(" ")
        assertEquals("Xkopr ", outcome.committed)
        assertEquals("Xkopr ", f.editor.text)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        return f
    }

    // Styled host tap on the marked word: the confirmed result must keep the
    // plain presentation (no composition to underline) and open the full menu.
    private fun openStyledConfirmedMenu(cursor: Int = 3): StylingFixture {
        val f = markedStylingFixture()
        tapConfirmedWord(f, cursor)
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        return f
    }

    @Test
    fun confirmedWordTapMovesToEndRequestsContextAndOpensMenu() {
        val f = confirmedMarkedFixture()
        f.editor.setSelectionCalls.clear()
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        val requestsBefore = f.engine.requests.size
        tapConfirmedWord(f, 3)
        assertEquals(listOf(5 to 5), f.editor.setSelectionCalls)
        assertEquals(requestsBefore + 1, f.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), f.session.currentRequest)
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), f.engine.requests.last())
        assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS, TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
        assertEquals(listOf(2, 4, 2), f.editor.textAfterLengths)
        assertTrue(f.editor.textAfterLengths.maxOrNull()!! <= 4)
        assertNull(f.session.unknownWord)
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        val state = f.session.unknownWord
        assertNotNull(state)
        assertEquals("Xkopr", state!!.word)
        val expected = listOf(
            WordMenuItem(
                WordMenuItemKind.ADD_WORD,
                "Xkopr",
                "Añadir «Xkopr» al diccionario",
            ),
            WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90),
            WordMenuItem(WordMenuItemKind.CORRECTION, "cor2", "cor2", 80),
            WordMenuItem(WordMenuItemKind.SPLIT, "Xko pr", "Xko pr", 70),
            WordMenuItem(WordMenuItemKind.PREFIX, "Xkopra", "Xkopra", 60),
            WordMenuItem(WordMenuItemKind.DISMISS, "", "Desistir"),
        )
        assertEquals(expected, state.menu)
        assertEquals(expected, f.session.wordMenu)
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        assertTrue(f.session.isConfirmedWord("xkopr"))
        assertFalse(f.session.isConfirmedWord("otra"))
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        for (row in expected) assertTrue(f.session.isCurrentMenuItem(row))
        assertFalse(
            f.session.isCurrentMenuItem(
                WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 1, false),
            ),
        )
        assertTrue(f.session.consumeWordMenuOpenRequest())
        assertFalse(f.session.consumeWordMenuOpenRequest())

        val g = confirmedMarkedFixture()
        g.editor.setSelectionCalls.clear()
        val gRequestsBefore = g.engine.requests.size
        tapConfirmedWord(g, 5)
        assertTrue(g.editor.setSelectionCalls.isEmpty())
        assertEquals(gRequestsBefore + 1, g.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), g.engine.requests.last())
    }

    @Test
    fun stripOnlyModeTapOnMarkedWordLeavesMenuClosedAndKeepsMark() {
        val f = StylingFixture(addWord = true, confirmedTapMode = ConfirmedWordTapMode.STRIP_ONLY)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else defaultResult(request)
        }
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals("Xkopr ", f.session.commitBoundary(" ").committed)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        assertNull(f.session.unknownWord)
        f.editor.setSelectionCalls.clear()
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        val requestsBefore = f.engine.requests.size
        val extractedBefore = f.editor.extractedCalls
        tapConfirmedWord(f, 3)
        // Mode B: no cursor jump to the word end, no confirmed ForWord request, no
        // menu-open flag and the mark stays so the strip path remains the only entry.
        // The callback keeps the single shared read pair and never asks the host for
        // the extracted selection (that hosts the confirmed-tap path only).
        assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
        assertEquals(listOf(2), f.editor.textAfterLengths)
        assertEquals(extractedBefore, f.editor.extractedCalls)
        assertTrue(f.editor.setSelectionCalls.isEmpty())
        assertEquals(3, f.session.selEnd)
        assertEquals(requestsBefore, f.engine.requests.size)
        assertTrue(
            f.engine.requests.drop(requestsBefore)
                .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" },
        )
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))

        // Mode A on the same fixture does pay the extraction and the confirmed request.
        val open = StylingFixture(addWord = true, confirmedTapMode = ConfirmedWordTapMode.OPEN_MENU)
        open.engine.autoRespond = false
        open.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) fullUnknownMenuResult() else defaultResult(request)
        }
        open.type("Xkopr")
        assertTrue(open.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr ", open.session.commitBoundary(" ").committed)
        assertTrue(open.session.isMarkedUnknownWord("Xkopr"))
        open.editor.setSelectionCalls.clear()
        open.editor.textBeforeLengths.clear()
        open.editor.textAfterLengths.clear()
        val openRequestsBefore = open.engine.requests.size
        val openExtractedBefore = open.editor.extractedCalls
        tapConfirmedWord(open, 3)
        assertEquals(listOf(5 to 5), open.editor.setSelectionCalls)
        assertEquals(openRequestsBefore + 1, open.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), open.engine.requests.last())
        assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS, TextContextParser.LOOKBEHIND_CHARS), open.editor.textBeforeLengths)
        assertEquals(listOf(2, 4, 2), open.editor.textAfterLengths)
        assertEquals(openExtractedBefore + 1, open.editor.extractedCalls)
        assertTrue(open.engine.deliverLatest(fullUnknownMenuResult()))
        assertTrue(open.session.isConfirmedWord("Xkopr"))
        assertTrue(open.session.consumeWordMenuOpenRequest())
    }

    @Test
    fun unmarkedTapKeepsSingleReadPairAndNeverOpensMenu() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        f.editor.setSelectionCalls.clear()
        tapConfirmedWord(f, 2)
        assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
        assertEquals(listOf(2), f.editor.textAfterLengths)
        assertTrue(f.editor.setSelectionCalls.isEmpty())
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertEquals(2, f.session.selEnd)
    }

    @Test
    fun widerLookbehindDeliversFullPrevWordsOnTypingBoundaryAndCaretPaths() {
        val max = TextContextParser.MAX_WORD_CHARS
        val prev2 = "á".repeat(max)
        val prev1 = "ñ".repeat(max)
        val current = "z".repeat(max)

        // Boundary: the host read covers both max-length previous words for ForNextWord.
        val boundary = Fixture("$prev2 $prev1 ")
        boundary.editor.textBeforeLengths.clear()
        boundary.syncAndRequest()
        assertEquals(
            listOf(TextContextParser.LOOKBEHIND_CHARS),
            boundary.editor.textBeforeLengths,
        )
        assertEquals(SuggestionRequest.ForNextWord(prev2, prev1), boundary.engine.requests.last())

        // Caret at the end of a max-length committed word: ForWord carries both prev words.
        val committed = Fixture("$prev2 $prev1 $current")
        committed.syncAndRequest()
        assertEquals(
            SuggestionRequest.ForWord(current, true, prev1, prev2),
            committed.engine.requests.last(),
        )

        // Live composition of a max-length word strips the composition before parsing.
        val composed = Fixture("$prev2 $prev1 ")
        composed.syncAndRequest()
        for (c in current) composed.session.commitLetter(c.toString())
        assertEquals(
            SuggestionRequest.ForWord(current, true, prev1, prev2),
            composed.engine.requests.last(),
        )

        // Range selection still clears chips and issues no suggestion request.
        val selected = Fixture("$prev2 $prev1 $current", max + 1)
        selected.editor.select(max + 1, max + max + 1)
        selected.session.syncSelection()
        selected.session.requestSuggestions()
        assertTrue(selected.session.chips.isEmpty())
        assertTrue(selected.engine.requests.isEmpty())

        // Mid-word caret (text after cursor continues the word) still requests nothing.
        val mid = Fixture("$prev2 $prev1 $current", max + 1 + max + 1 + 4)
        mid.syncAndRequest()
        assertTrue(mid.engine.requests.isEmpty())
    }

    @Test
    fun confirmedWordTapGatingResetFieldAndDisabledSuggestionsNeverOpen() {
        run {
            val f = markedStylingFixture()
            f.suggestionsAllowed = false
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, 3)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(requestsBefore, f.engine.requests.size)
        }
        run {
            val f = markedStylingFixture()
            f.editor.setSelectionCalls.clear()
            f.session.resetField(EditorFlags.from(0, 0x00000081))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            tapConfirmedWord(f, 3)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = markedStylingFixture()
            val requestsBefore = f.engine.requests.size
            f.editor.setSelectionCalls.clear()
            f.session.suggestionsEnabled = false
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            f.session.suggestionsEnabled = true
            tapConfirmedWord(f, 3)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(requestsBefore, f.engine.requests.size)
        }
    }

    @Test
    fun genuineSelectionOnMarkedWordRequestsAndOpensMenu() {
        val f = confirmedMarkedFixture()
        f.editor.setSelectionCalls.clear()
        val requestsBefore = f.engine.requests.size
        tapConfirmedWord(f, 2)
        assertEquals(listOf(5 to 5), f.editor.setSelectionCalls)
        assertEquals(requestsBefore + 1, f.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("Xkopr", true), f.engine.requests.last())
        assertNull(f.session.unknownWord)
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertFalse(f.session.wordMenu.isEmpty())
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        assertTrue(f.session.consumeWordMenuOpenRequest())
        assertFalse(f.session.consumeWordMenuOpenRequest())
    }

    @Test
    fun confirmedPendingCancelledByEditsBoundaryCursorAndEnter() {
        val confirmedRequest = SuggestionRequest.ForWord("Xkopr", true)
        fun assertCancelled(name: String, action: (Fixture) -> Unit) {
            val f = confirmedMarkedFixture()
            tapConfirmedWord(f, 3)
            assertEquals(name, confirmedRequest, f.session.currentRequest)
            action(f)
            assertTrue(name, f.engine.deliverRequest(confirmedRequest, fullUnknownMenuResult()))
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertFalse(name, f.session.isConfirmedWord("Xkopr"))
            assertFalse(name, f.session.consumeWordMenuOpenRequest())
        }
        assertCancelled("letter") { it.session.commitLetter("x") }
        assertCancelled("backspace") { it.session.deleteBackward() }
        assertCancelled("boundary") { it.session.commitBoundary(" ") }
        assertCancelled("enter") { it.session.onEnter() }
        assertCancelled("backCursor") { it.session.moveCursor(-1) }
        assertCancelled("forwardCursor") { it.session.moveCursor(1) }
    }

    @Test
    fun asyncConfirmedResultRejectedAfterHostSelectionRoundTrip() {
        val f = confirmedMarkedFixture()
        val confirmedRequest = SuggestionRequest.ForWord("Xkopr", true)
        tapConfirmedWord(f, 3)
        assertEquals(5, f.session.selEnd)
        assertEquals(confirmedRequest, f.engine.requests.last())
        // The host moves the caret away and back before the engine answers; the word
        // and caret look identical again, but the issued tap state is stale.
        f.editor.setCursor(4)
        f.session.syncSelection()
        f.editor.setCursor(5)
        f.session.syncSelection()
        assertEquals(5, f.session.selEnd)
        assertTrue(f.engine.deliverRequest(confirmedRequest, fullUnknownMenuResult()))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
    }

    @Test
    fun acksDuplicatesAndStaleSelectionCallbacksNeverOpenConfirmedMenu() {
        run {
            val f = confirmedMarkedFixture()
            val requestsBefore = f.engine.requests.size
            f.editor.setSelectionCalls.clear()
            // Exact ack of the boundary commit is the read-free fast path.
            assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
            assertEquals(requestsBefore, f.engine.requests.size)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
            // A repeated duplicate of the settled state is dropped the same way.
            assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
            assertEquals(requestsBefore, f.engine.requests.size)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = confirmedMarkedFixture()
            val requestsBefore = f.engine.requests.size
            f.editor.setSelectionCalls.clear()
            // Ack with mismatched candidates falls into the slow path with the same
            // selection, which is not a fresh selection change and never a tap.
            assertFalse(f.session.onUpdateSelection(6, 6, 0, 5))
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertTrue(
                f.engine.requests.drop(requestsBefore)
                    .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" && it.wantCorrections },
            )
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            // Late callback behind the real host caret: its offsets disagree with the
            // text the host returns at that caret.
            val f = confirmedMarkedFixture()
            val requestsBefore = f.engine.requests.size
            f.editor.setCursor(6)
            f.editor.setSelectionCalls.clear()
            f.session.onUpdateSelection(0, 0)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertTrue(
                f.engine.requests.drop(requestsBefore)
                    .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" && it.wantCorrections },
            )
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            // Callback ahead of the real host caret (3) mismatches its text too.
            val f = confirmedMarkedFixture()
            val requestsBefore = f.engine.requests.size
            f.editor.setCursor(3)
            f.editor.setSelectionCalls.clear()
            f.session.onUpdateSelection(5, 5)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertTrue(
                f.engine.requests.drop(requestsBefore)
                    .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" && it.wantCorrections },
            )
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            f.editor.setSelectionCalls.clear()
            assertTrue(f.session.onUpdateSelection(5, 5, -1, -1))
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertTrue(f.editor.textBeforeLengths.isEmpty())
            assertTrue(f.editor.textAfterLengths.isEmpty())
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertTrue(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun longFieldStaleCallbacksNeverOpenConfirmedMenu() {
        val textEnd = 86
        run {
            // Real caret at the word end (86); stale callback behind it (81, 81): never a tap.
            val f = longConfirmedMarkedFixture()
            f.editor.setCursor(textEnd)
            f.editor.setSelectionCalls.clear()
            f.session.onUpdateSelection(81, 81)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            // The normal suggestion flow may still ask the engine at the host's real caret,
            // but the stale callback never confirms a word nor requests the menu.
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            // Real caret inside the word (84); stale callbacks behind (81) and ahead (90)
            // touch nothing and never ask a tap ForWord.
            for (stale in listOf(81, 90)) {
                val f = longConfirmedMarkedFixture()
                val requestsBefore = f.engine.requests.size
                f.editor.setCursor(84)
                f.editor.setSelectionCalls.clear()
                f.session.onUpdateSelection(stale, stale)
                assertTrue(f.editor.setSelectionCalls.isEmpty())
                assertEquals(requestsBefore, f.engine.requests.size)
                assertTrue(
                    f.engine.requests.drop(requestsBefore)
                        .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" && it.wantCorrections },
                )
                // Even if an earlier pending result lands now, it never confirms nor opens.
                f.engine.deliverLatest(fullUnknownMenuResult())
                assertFalse(f.session.isConfirmedWord("Xkopr"))
                assertFalse(f.session.consumeWordMenuOpenRequest())
            }
        }
        run {
            // Genuine tap inside the word in the long field: real and reported offsets match.
            val f = longConfirmedMarkedFixture()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, 84)
            assertEquals(listOf(textEnd to textEnd), f.editor.setSelectionCalls)
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            val tapRequest = f.engine.requests.last() as SuggestionRequest.ForWord
            assertEquals("Xkopr", tapRequest.word)
            assertTrue(tapRequest.wantCorrections)
            assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.consumeWordMenuOpenRequest())
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            // Genuine tap at the word end in the long field (no selection move needed).
            val f = longConfirmedMarkedFixture()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, textEnd)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            val endRequest = f.engine.requests.last() as SuggestionRequest.ForWord
            assertEquals("Xkopr", endRequest.word)
            assertTrue(endRequest.wantCorrections)
            assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun uncertainHostCompositionCallbackNeverOpensConfirmedMenu() {
        val f = confirmedMarkedFixture()
        val requestsBefore = f.engine.requests.size
        setPrivateBoolean(f.session, "hostCompositionUncertain", true)
        f.editor.setSelectionCalls.clear()
        tapConfirmedWord(f, 3)
        assertTrue(f.editor.setSelectionCalls.isEmpty())
        assertNull(f.session.unknownWord)
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(
            f.engine.requests.drop(requestsBefore)
                .none { it is SuggestionRequest.ForWord && it.word == "Xkopr" && it.wantCorrections },
        )
        // The callback resolved the uncertainty; a later genuine selection still works.
        f.editor.setSelectionCalls.clear()
        tapConfirmedWord(f, 2)
        assertEquals(listOf(5 to 5), f.editor.setSelectionCalls)
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertTrue(f.session.consumeWordMenuOpenRequest())
    }

    @Test
    fun callbacksDuringOwnHostWritesNeverOpenConfirmedMenu() {
        run {
            val f = confirmedMarkedFixture()
            f.editor.setSelectionCalls.clear()
            f.editor.selectionCallback = { start, end ->
                f.session.onUpdateSelection(start, end, -1, -1)
            }
            f.editor.callbackAfterDelete = true
            f.session.deleteBackward()
            assertEquals("Xkopr", f.editor.text)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = confirmedMarkedFixture()
            f.editor.setSelectionCalls.clear()
            f.editor.selectionCallback = { start, end ->
                f.session.onUpdateSelection(start, end, -1, -1)
            }
            f.editor.callbackAfterCommit = true
            f.session.commitBoundary(" ")
            assertEquals("Xkopr  ", f.editor.text)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            f.engine.deliverLatest(fullUnknownMenuResult())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun tapOnOtherUnmarkedWordWithMarksPresentDoesNotOpen() {
        val f = confirmedMarkedFixture()
        for (c in "otro") f.session.commitLetter(c.toString())
        val outcome = f.session.commitBoundary(" ")
        assertEquals("Xkopr otro ", f.editor.text)
        assertEquals("otro ", outcome.committed)
        assertEquals("otro", outcome.word)
        f.editor.setSelectionCalls.clear()
        val requestsBefore = f.engine.requests.size
        tapConfirmedWord(f, 8)
        assertTrue(f.editor.setSelectionCalls.isEmpty())
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertEquals(8, f.session.selEnd)
        assertEquals(requestsBefore, f.engine.requests.size)
    }

    @Test
    fun knownOrEmptyMenuConfirmedResultRetiresMarkWithoutOpening() {
        val f = confirmedMarkedFixture()
        tapConfirmedWord(f, 3)
        assertNull(f.session.unknownWord)
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertEquals(5, f.session.selEnd)
        assertEquals("Xkopr ", f.editor.text)

        val g = markedStylingFixture()
        g.addWordAllowed = false
        g.editor.setSelectionCalls.clear()
        tapConfirmedWord(g, 3)
        assertEquals(listOf(5 to 5), g.editor.setSelectionCalls)
        assertNull(g.session.unknownWord)
        assertFalse(g.session.consumeWordMenuOpenRequest())
        assertTrue(g.engine.deliverLatest(unknownMenuResult()))
        assertNull(g.session.unknownWord)
        assertTrue(g.session.wordMenu.isEmpty())
        assertFalse(g.session.isConfirmedWord("Xkopr"))
        assertFalse(g.session.isMarkedUnknownWord("Xkopr"))
        assertFalse(g.session.consumeWordMenuOpenRequest())
        assertEquals(5, g.session.selEnd)
        assertEquals("Xkopr ", g.editor.text)
    }

    @Test
    fun staleConfirmedResultDropsMenuAndTracesStale() {
        val f = confirmedMarkedFixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        tapConfirmedWord(f, 3)
        f.editor.setCursor(1)
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        val stale = events.filter { it.action == TraceAction.RESULT }.lastOrNull()
        assertNotNull(stale)
        assertEquals("stale", stale!!.outcome)
        assertEquals("ForWord", stale.request)
        assertEquals("Xkopr", stale.word)
    }

    @Test
    fun confirmedMenuCandidatesReplaceWordInPlainText() {
        data class Case(
            val kind: WordMenuItemKind,
            val text: String,
            val score: Long,
            val expectedText: String,
        )
        val cases = listOf(
            Case(WordMenuItemKind.CORRECTION, "cor1", 90, "cor1 "),
            Case(WordMenuItemKind.SPLIT, "Xko pr", 70, "Xko pr "),
            Case(WordMenuItemKind.PREFIX, "Xkopra", 60, "Xkopra "),
        )
        for (case in cases) {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            val item = f.session.wordMenu.first { it.kind == case.kind && it.text == case.text }
            assertEquals(case.score, item.score)
            var applied: SuggestionChip? = null
            val outcome = f.session.tapWordMenuItem(item) { applied = it }
            val expectedKind = when (case.kind) {
                WordMenuItemKind.CORRECTION -> SuggestionKind.CORRECTION
                WordMenuItemKind.SPLIT -> SuggestionKind.SPLIT
                else -> SuggestionKind.PREFIX
            }
            assertEquals(ChipApplyOutcome.Replaced(item.text), outcome)
            assertEquals(
                SuggestionChip(item.text, expectedKind, item.score, item.auto),
                applied,
            )
            assertEquals(case.expectedText, f.editor.text)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf(item.text), f.editor.commitCalls)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isCurrentMenuItem(item))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("", f.session.composition)
        }
    }

    @Test
    fun confirmedMenuOmitsPrefixesChipCommitWouldIgnore() {
        val result = EngineResult(
            corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "cor1", 90)),
            prefixes = listOf(
                SuggestExItem(SuggestionKind.PREFIX, "XKOPR", 80),
                SuggestExItem(SuggestionKind.PREFIX, "cosas", 70),
                SuggestExItem(SuggestionKind.PREFIX, "Xkopra", 60),
            ),
            known = false,
            complete = true,
        )
        val f = Fixture(addWord = true)
        f.engine.autoRespond = false
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord) result else defaultResult(request)
        }
        for (c in "Xkopr") f.session.commitLetter(c.toString())
        assertTrue(f.engine.deliverLatest(result))
        assertEquals("Xkopr ", f.session.commitBoundary(" ").committed)
        tapConfirmedWord(f, 3)
        assertTrue(f.engine.deliverLatest(result))
        val menu = f.session.wordMenu
        val prefixRows = menu.filter { it.kind == WordMenuItemKind.PREFIX }
        // The equal-length case-insensitive echo and the unrelated prediction are ignored
        // by ChipCommit.decide over a committed word, so neither becomes a menu row.
        assertEquals(listOf("Xkopra"), prefixRows.map { it.text })
        val request = SuggestionRequest.ForWord("Xkopr", true)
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
        val row = prefixRows.single()
        assertEquals("Xkopra", row.text)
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
        // No PREFIX chip visible in the strip can be ignored either.
        val slots = visibleStripSlots(f.session.chips, f.session.unknownWord)
        for (slot in slots) {
            val chip = (slot as? SuggestionSlot.Chip)?.chip ?: continue
            if (chip.kind != SuggestionKind.PREFIX) continue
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
        assertEquals(ChipApplyOutcome.Replaced("Xkopra"), f.session.tapWordMenuItem(row))
        assertEquals("Xkopra ", f.editor.text)
    }

    @Test
    fun confirmedMenuRejectsSelectionHalfOtherWordAndNonEditingRows() {
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.select(0, 3)
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(item))
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertEquals("Xkopr ", f.editor.text)
            assertNull(f.session.unknownWord)
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.setCursor(2)
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(item))
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertEquals("Xkopr ", f.editor.text)
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.text = "otra "
            f.editor.setCursor(5)
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(item))
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertEquals("otra ", f.editor.text)
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.consumeWordMenuOpenRequest())
            val menu = f.session.wordMenu
            val add = menu.first { it.kind == WordMenuItemKind.ADD_WORD }
            val dismiss = menu.first { it.kind == WordMenuItemKind.DISMISS }
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(add))
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(dismiss))
            assertEquals(menu, f.session.wordMenu)
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals("Xkopr ", f.editor.text)
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun rewriteConfirmedWordPlainVerifiesTargetAndHostFinish() {
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            assertFalse(f.session.rewriteConfirmedWordPlain("otra"))
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertEquals("Xkopr ", f.editor.text)
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf("Xkopr"), f.editor.commitCalls)
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("", f.session.composition)
        }
        run {
            val g = openConfirmedMenu(confirmedMarkedFixture())
            g.editor.deleteCalls.clear()
            g.editor.commitCalls.clear()
            g.editor.finishResult = false
            assertFalse(g.session.rewriteConfirmedWordPlain("Xkopr"))
            assertTrue(g.editor.deleteCalls.isEmpty())
            assertTrue(g.editor.commitCalls.isEmpty())
            assertTrue(g.session.hostCompositionUnsafe)
            assertEquals("Xkopr ", g.editor.text)
            assertFalse(g.session.isConfirmedWord("Xkopr"))
            assertFalse(g.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(g.session.consumeWordMenuOpenRequest())
        }
        run {
            val h = markedStylingFixture()
            tapConfirmedWord(h, 3)
            assertTrue(h.engine.deliverLatest(unknownMenuResult()))
            assertTrue(h.session.isConfirmedWord("Xkopr"))
            h.editor.deleteCalls.clear()
            h.editor.commitCalls.clear()
            h.suggestionsAllowed = false
            assertFalse(h.session.rewriteConfirmedWordPlain("Xkopr"))
            assertTrue(h.session.isConfirmedWord("Xkopr"))
            assertTrue(h.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(h.editor.deleteCalls.isEmpty())
            assertTrue(h.editor.commitCalls.isEmpty())
            assertEquals("Xkopr ", h.editor.text)
        }
    }

    @Test
    fun confirmedMenuInvalidatesOnEditsSelectionsAndClearPaths() {
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.regionCalls.clear()
            f.editor.composingTextCalls.clear()
            f.session.commitLetter("x")
            assertEquals("Xkoprx ", f.editor.text)
            assertEquals("Xkoprx", f.session.composition)
            assertEquals(listOf(0 to 5), f.editor.regionCalls)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.regionCalls.clear()
            f.editor.composingTextCalls.clear()
            f.session.deleteBackward()
            assertEquals("Xkop ", f.editor.text)
            assertEquals("Xkop", f.session.composition)
            assertEquals(listOf(0 to 5), f.editor.regionCalls)
            assertEquals("Xkop", f.editor.composingTextCalls.last().toString())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.regionCalls.clear()
            f.session.commitBoundary(" ")
            assertEquals("Xkopr  ", f.editor.text)
            assertEquals(listOf(5 to 5), f.editor.regionCalls)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.select(0, 3)
            f.session.onUpdateSelection(0, 3)
            assertEquals("Xkopr ", f.editor.text)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.session.moveCursor(1)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(6, f.session.selEnd)
        }
        fun assertClears(name: String, clear: (Fixture) -> Unit) {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            clear(f)
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertFalse(name, f.session.isConfirmedWord("Xkopr"))
            assertFalse(name, f.session.consumeWordMenuOpenRequest())
        }
        assertClears("resetField") { it.session.resetField(EditorFlags()) }
        assertClears("resetComposition") { it.session.resetComposition() }
        assertClears("cancelPending") { it.session.cancelPending() }
        assertClears("clearChips") { it.session.clearChips() }
        assertClears("invalidateRequestCache") { it.session.invalidateRequestCache() }
        assertClears("suggestionsEnabled") { it.session.suggestionsEnabled = false }
    }

    @Test
    fun backspaceOverConfirmedRedWordReadoptsOrFallsBack() {
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.ignoreComposingRegion = true
            f.editor.deleteCalls.clear()
            f.editor.regionCalls.clear()
            f.session.deleteBackward()
            assertEquals("Xkop ", f.editor.text)
            assertEquals("", f.session.composition)
            assertEquals(listOf(4 to 0, 1 to 0), f.editor.deleteCalls)
            assertEquals(listOf(0 to 5, 5 to 5), f.editor.regionCalls)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            f.editor.setComposingRegionResult = false
            f.editor.deleteCalls.clear()
            f.editor.regionCalls.clear()
            f.session.deleteBackward()
            assertEquals("Xkop ", f.editor.text)
            assertEquals(listOf(1 to 0), f.editor.deleteCalls)
            assertEquals(listOf(0 to 5, 5 to 5), f.editor.regionCalls)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertEquals("", f.session.composition)
        }
    }

    private data class GateCase(
        val name: String,
        val flags: EditorFlags = EditorFlags(),
        val suggestionsSetting: Boolean = true,
        val addWord: Boolean = true,
        val suggestionsEnabled: Boolean = true,
        val result: EngineResult? = null,
    )

    private fun instanceFieldNames(cls: Class<*>): Set<String> =
        cls.declaredFields
            .filterNot { it.isSynthetic || Modifier.isStatic(it.modifiers) }
            .map { it.name }
            .toSet()

    @Test
    fun unknownWordBoundaryAndEnterKeepExactSpan() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        f.editor.regionCalls.clear()
        val styledBefore = f.editor.composingTextCalls.size
        val outcome = f.session.commitBoundary(" ")
        assertEquals(BoundaryOutcome("Xkopr ", "Xkopr", false), outcome)
        assertEquals(listOf("Xkopr "), f.editor.commitCalls)
        val payload = f.editor.commitTextCalls.single()
        assertTrue(payload is StyledComposition)
        assertEquals(StyledComposition("Xkopr ", true, 5), payload)
        assertEquals("Xkopr ", f.editor.text)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        assertTrue(f.editor.regionCalls.isEmpty())
        assertEquals(styledBefore, f.editor.composingTextCalls.size)

        val enterFixture = StylingFixture(addWord = true)
        enterFixture.type("Xkopr")
        assertTrue(enterFixture.engine.deliverLatest(unknownMenuResult()))
        val pending = enterFixture.session.onEnter()
        assertEquals("Xkopr", pending)
        assertNull(enterFixture.session.unknownWord)
        assertEquals("", enterFixture.session.composition)
        val enterPayload = enterFixture.session.enterCommitText(pending!!)
        assertTrue(enterPayload is StyledComposition)
        assertEquals(StyledComposition("Xkopr", true, 5), enterPayload)
        assertEquals("otro", enterFixture.session.enterCommitText("otro"))
        assertTrue(enterFixture.editor.commitText(enterPayload))
        assertEquals("Xkopr", enterFixture.editor.text)
        enterFixture.session.confirmEnterCommit(pending)
        assertTrue(enterFixture.session.isMarkedUnknownWord("Xkopr"))
        val plain = enterFixture.session.enterCommitText("Xkopr")
        assertTrue(plain is String)
        assertEquals("Xkopr", plain.toString())
    }

    @Test
    fun gatedWordsNeverMarkOrSpanOnBoundaryAndEnter() {
        val cases = listOf(
            GateCase("settingOff", suggestionsSetting = false),
            GateCase("noSuggestions", flags = EditorFlags(noSuggestions = true)),
            GateCase(
                "noPersonalizedLearning",
                flags = EditorFlags(noPersonalizedLearning = true),
                result = unknownMenuResult(),
            ),
            GateCase("password", flags = EditorFlags.from(0, 0x81)),
            GateCase("email", flags = EditorFlags.from(0, 0x21)),
            GateCase("emptyMenu", addWord = false, result = unknownMenuResult()),
            GateCase("knownWord", result = EngineResult(known = true, complete = true)),
            GateCase("suggestionsOff", suggestionsEnabled = false),
        )
        for (gate in cases) {
            val f = StylingFixture(
                addWord = gate.addWord,
                flags = gate.flags,
                suggestionsEnabledFlag = gate.suggestionsEnabled,
                suggestionsSettingFlag = gate.suggestionsSetting,
            )
            f.type("Xkopr")
            val result = gate.result
            if (result == null) {
                assertTrue(gate.name, f.engine.requests.isEmpty())
                assertFalse(gate.name, f.engine.deliverLatest(unknownMenuResult()))
            } else {
                assertTrue(gate.name, f.engine.requests.isNotEmpty())
                assertTrue(gate.name, f.engine.deliverLatest(result))
            }
            assertNull(gate.name, f.session.unknownWord)
            assertTrue(gate.name, f.session.wordMenu.isEmpty())
            val outcome = f.session.commitBoundary(" ")
            assertEquals(gate.name, BoundaryOutcome("Xkopr ", "Xkopr", false), outcome)
            assertEquals(gate.name, listOf("Xkopr "), f.editor.commitCalls)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(gate.name, payload is String)
            assertEquals(gate.name, "Xkopr ", payload.toString())
            assertEquals(gate.name, "Xkopr ", f.editor.text)
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(gate.name, f.session.consumeWordMenuOpenRequest())
            assertTrue(gate.name, f.styledCalls().none { it.underline })
        }
        for (gate in cases) {
            val f = StylingFixture(
                addWord = gate.addWord,
                flags = gate.flags,
                suggestionsEnabledFlag = gate.suggestionsEnabled,
                suggestionsSettingFlag = gate.suggestionsSetting,
            )
            f.type("Xkopr")
            val result = gate.result
            if (result != null) {
                assertTrue(gate.name, f.engine.deliverLatest(result))
            } else {
                assertFalse(gate.name, f.engine.deliverLatest(unknownMenuResult()))
            }
            val pending = f.session.onEnter()
            assertNotNull(gate.name, pending)
            assertEquals(gate.name, "Xkopr", pending)
            val enterText = pending!!
            val enterPayload = f.session.enterCommitText(enterText)
            assertTrue(gate.name, enterPayload is String)
            assertEquals(gate.name, "Xkopr", enterPayload.toString())
            assertTrue(gate.name, f.editor.commitText(enterPayload))
            f.session.confirmEnterCommit(enterText)
            assertFalse(gate.name, f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(gate.name, f.styledCalls().none { it.underline })
        }
    }

    @Test
    fun confirmedTapHalfAndEndPositionsOnStyledSession() {
        run {
            val f = markedStylingFixture()
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            val requestsBefore = f.engine.requests.size
            val styledBefore = f.editor.composingTextCalls.size
            tapConfirmedWord(f, 3)
            assertEquals(listOf(5 to 5), f.editor.setSelectionCalls)
            assertEquals(5, f.session.selEnd)
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS, TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2, 4, 2), f.editor.textAfterLengths)
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            assertEquals(SuggestionRequest.ForWord("Xkopr", true), f.engine.requests.last())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals(
                listOf(
                    WordMenuItem(
                        WordMenuItemKind.ADD_WORD,
                        "Xkopr",
                        SuggestionPolicy.wordMenuAddLabel("Xkopr"),
                    ),
                    WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90),
                    WordMenuItem(WordMenuItemKind.CORRECTION, "cor2", "cor2", 80),
                    WordMenuItem(WordMenuItemKind.SPLIT, "Xko pr", "Xko pr", 70),
                    WordMenuItem(WordMenuItemKind.PREFIX, "Xkopra", "Xkopra", 60),
                    WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
                ),
                f.session.wordMenu,
            )
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.isConfirmedWord("xkopr"))
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(f.session.consumeWordMenuOpenRequest())
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(styledBefore, f.editor.composingTextCalls.size)
        }
        run {
            val f = markedStylingFixture()
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, 5)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2), f.editor.textAfterLengths)
            assertEquals(5, f.session.selEnd)
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            assertEquals(SuggestionRequest.ForWord("Xkopr", true), f.engine.requests.last())
            assertNull(f.session.unknownWord)
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(5, f.session.selEnd)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(requestsBefore + 1, f.engine.requests.size)
        }
    }

    @Test
    fun unmarkedWordAndRangeTapsNeverOpenConfirmedMenu() {
        run {
            val f = StylingFixture(addWord = true)
            f.type("hola")
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            val outcome = f.session.commitBoundary(" ")
            assertEquals(BoundaryOutcome("hola ", "hola", false), outcome)
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            tapConfirmedWord(f, 2)
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2), f.editor.textAfterLengths)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("hola"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(2, f.session.selEnd)
            assertEquals("hola ", f.editor.text)
        }
        run {
            val f = markedStylingFixture()
            f.type("otro")
            val outcome = f.session.commitBoundary(" ")
            assertEquals(BoundaryOutcome("otro ", "otro", false), outcome)
            assertEquals("Xkopr otro ", f.editor.text)
            assertEquals(11, f.session.selEnd)
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            tapConfirmedWord(f, 10)
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2), f.editor.textAfterLengths)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("otro"))
            assertEquals(10, f.session.selEnd)
            assertEquals("Xkopr otro ", f.editor.text)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("otro"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            f.editor.select(0, 3)
            f.session.onUpdateSelection(0, 3)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(requestsBefore, f.engine.requests.size)
            assertEquals(0, f.session.selStart)
            assertEquals(3, f.session.selEnd)
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("Xkopr ", f.editor.text)
        }
    }

    @Test
    fun confirmedMenuCandidatesReplacePlainTextOnStyledSession() {
        val cases = listOf(
            Triple(WordMenuItemKind.CORRECTION, SuggestionKind.CORRECTION, "cor1"),
            Triple(WordMenuItemKind.SPLIT, SuggestionKind.SPLIT, "Xko pr"),
            Triple(WordMenuItemKind.PREFIX, SuggestionKind.PREFIX, "Xkopra"),
        )
        for ((menuKind, chipKind, text) in cases) {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            val item = f.session.wordMenu.first { it.kind == menuKind && it.text == text }
            var applied: SuggestionChip? = null
            val outcome = f.session.tapWordMenuItem(item) { applied = it }
            assertEquals(ChipApplyOutcome.Replaced(item.text), outcome)
            assertEquals(SuggestionChip(item.text, chipKind, item.score, item.auto), applied)
            assertEquals(item.text + " ", f.editor.text)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf(item.text), f.editor.commitCalls)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(payload is String)
            assertEquals(item.text, payload.toString())
            assertEquals(item.text.length, f.session.selEnd)
            assertEquals("", f.session.composition)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isCurrentMenuItem(item))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertEquals(listOf(5 to 5), f.editor.regionCalls)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
        }
    }

    @Test
    fun dismissAndAddRowsNeverMutateConfirmedMenuState() {
        val f = openStyledConfirmedMenu()
        assertTrue(f.session.consumeWordMenuOpenRequest())
        val menu = f.session.wordMenu
        val add = menu.first { it.kind == WordMenuItemKind.ADD_WORD }
        val dismiss = menu.first { it.kind == WordMenuItemKind.DISMISS }
        assertEquals(
            WordMenuItem(WordMenuItemKind.ADD_WORD, "Xkopr", SuggestionPolicy.wordMenuAddLabel("Xkopr")),
            add,
        )
        assertEquals(
            WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
            dismiss,
        )
        assertTrue(f.session.isCurrentMenuItem(add))
        assertTrue(f.session.isCurrentMenuItem(dismiss))
        for (row in listOf(add, dismiss)) {
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            var applied: SuggestionChip? = null
            val outcome = f.session.tapWordMenuItem(row) { applied = it }
            assertEquals(ChipApplyOutcome.Ignored, outcome)
            assertNull(applied)
            assertEquals(menu, f.session.wordMenu)
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.editor.commitTextCalls.isEmpty())
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertTrue(f.editor.regionCalls.isEmpty())
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(requestsBefore, f.engine.requests.size)
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun confirmedMenuReplacementDeleteAndCommitFailuresKeepText() {
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.deleteResult = false
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            var applied: SuggestionChip? = null
            val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
            val outcome = f.session.tapWordMenuItem(item) { applied = it }
            assertEquals(ChipApplyOutcome.Ignored, outcome)
            assertNull(applied)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.editor.commitTextCalls.isEmpty())
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertEquals(listOf(5 to 5), f.editor.regionCalls)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("", f.session.composition)
            assertEquals(requestsBefore, f.engine.requests.size)
            assertFalse(f.session.hostCompositionUnsafe)
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.commitResults.addAll(listOf(false, true))
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            var applied: SuggestionChip? = null
            val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
            val outcome = f.session.tapWordMenuItem(item) { applied = it }
            assertEquals(ChipApplyOutcome.Ignored, outcome)
            assertNull(applied)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf("cor1", "Xkopr"), f.editor.commitCalls)
            assertEquals(2, f.editor.commitTextCalls.size)
            assertTrue(f.editor.commitTextCalls[0] is String)
            assertTrue(f.editor.commitTextCalls[1] is String)
            assertEquals(listOf("cor1", "Xkopr"), f.editor.commitTextCalls.map { it.toString() })
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("", f.session.composition)
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertEquals(listOf(5 to 5), f.editor.regionCalls)
        }
    }

    @Test
    fun rewriteConfirmedWordPlainStyledSuccessAndFailures() {
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf("Xkopr"), f.editor.commitCalls)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(payload is String)
            assertEquals("Xkopr", payload.toString())
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertTrue(f.editor.regionCalls.isEmpty())
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertFalse(f.session.hostCompositionUnsafe)
            assertEquals("", f.session.composition)
        }
        run {
            val f = openStyledConfirmedMenu()
            val menu = f.session.wordMenu
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            assertFalse(f.session.rewriteConfirmedWordPlain("otro"))
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals(menu, f.session.wordMenu)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.deleteResult = false
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            assertFalse(f.session.rewriteConfirmedWordPlain("Xkopr"))
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.editor.commitTextCalls.isEmpty())
            assertEquals("Xkopr ", f.editor.text)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals(5, f.session.selEnd)
            assertFalse(f.session.hostCompositionUnsafe)
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.commitResults.addAll(listOf(false, true))
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            assertFalse(f.session.rewriteConfirmedWordPlain("Xkopr"))
            assertEquals(listOf(5 to 0), f.editor.deleteCalls)
            assertEquals(listOf("Xkopr", "Xkopr"), f.editor.commitCalls)
            assertEquals(2, f.editor.commitTextCalls.size)
            assertTrue(f.editor.commitTextCalls[0] is String)
            assertTrue(f.editor.commitTextCalls[1] is String)
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertFalse(f.session.hostCompositionUnsafe)
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertTrue(f.editor.regionCalls.isEmpty())
        }
    }

    @Test
    fun backspaceReadoptRequestsRemainingWordAndDropsOldMenu() {
        val f = openStyledConfirmedMenu()
        assertTrue(f.session.consumeWordMenuOpenRequest())
        f.editor.deleteCalls.clear()
        f.editor.commitCalls.clear()
        f.editor.commitTextCalls.clear()
        f.editor.composingTextCalls.clear()
        f.editor.regionCalls.clear()
        f.editor.setSelectionCalls.clear()
        val requestsBefore = f.engine.requests.size
        f.session.deleteBackward()
        assertEquals(listOf(0 to 5), f.editor.regionCalls)
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.editor.commitTextCalls.isEmpty())
        assertTrue(f.editor.setSelectionCalls.isEmpty())
        assertEquals(
            listOf<CharSequence>(StyledComposition("Xkop", false, 4)),
            f.editor.composingTextCalls,
        )
        assertEquals("Xkop ", f.editor.text)
        assertEquals("Xkop", f.session.composition)
        assertEquals(4, f.session.selEnd)
        assertEquals(requestsBefore + 1, f.engine.requests.size)
        assertEquals(SuggestionRequest.ForWord("Xkop", true), f.engine.requests.last())
        assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        assertFalse(f.session.isMarkedUnknownWord("Xkop"))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(
            f.engine.deliverLatest(
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "Xkor", 95)),
                    known = false,
                    complete = true,
                ),
            ),
        )
        assertEquals("Xkop", f.session.unknownWord?.word)
        assertEquals(
            listOf(
                WordMenuItem(
                    WordMenuItemKind.ADD_WORD,
                    "Xkop",
                    SuggestionPolicy.wordMenuAddLabel("Xkop"),
                ),
                WordMenuItem(WordMenuItemKind.CORRECTION, "Xkor", "Xkor", 95),
                WordMenuItem(WordMenuItemKind.DISMISS, "", SuggestionPolicy.WORD_MENU_DISMISS_LABEL),
            ),
            f.session.wordMenu,
        )
        assertEquals(StyledComposition("Xkop", true, 4), f.styledCalls().last())
        assertEquals("Xkop ", f.editor.text)
        assertEquals(4, f.session.selEnd)
    }

    @Test
    fun backspaceFallbacksForgetMarkAndKeepStyledPlain() {
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.ignoreComposingRegion = true
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            f.session.deleteBackward()
            assertEquals("Xkop ", f.editor.text)
            assertEquals("", f.session.composition)
            assertEquals(4, f.session.selEnd)
            assertEquals(listOf(4 to 0, 1 to 0), f.editor.deleteCalls)
            assertEquals(listOf(0 to 5, 5 to 5), f.editor.regionCalls)
            assertEquals(
                listOf<CharSequence>(StyledComposition("Xkop", false, 4)),
                f.editor.composingTextCalls,
            )
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            assertEquals(SuggestionRequest.ForWord("Xkop", true), f.engine.requests.last())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("Xkop"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.editor.commitTextCalls.isEmpty())
            assertTrue(f.editor.setSelectionCalls.isEmpty())
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.setComposingRegionResult = false
            f.editor.deleteCalls.clear()
            f.editor.commitCalls.clear()
            f.editor.commitTextCalls.clear()
            f.editor.composingTextCalls.clear()
            f.editor.regionCalls.clear()
            f.editor.setSelectionCalls.clear()
            val requestsBefore = f.engine.requests.size
            f.session.deleteBackward()
            assertEquals("Xkop ", f.editor.text)
            assertEquals("", f.session.composition)
            assertEquals(4, f.session.selEnd)
            assertEquals(listOf(1 to 0), f.editor.deleteCalls)
            assertEquals(listOf(0 to 5, 5 to 5), f.editor.regionCalls)
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertEquals(requestsBefore + 1, f.engine.requests.size)
            assertEquals(SuggestionRequest.ForWord("Xkop", true), f.engine.requests.last())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertFalse(f.session.isMarkedUnknownWord("Xkop"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun resetFieldAndSuggestionsOffDropMarksAndOldTapDoesNotOpen() {
        run {
            val f = openStyledConfirmedMenu()
            f.session.resetField(EditorFlags.from(EditorFlags.FLAG_NO_SUGGESTIONS, 0))
            assertEquals(EditorFlags(noSuggestions = true, editable = false), f.session.flags)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, 3)
            assertEquals(requestsBefore, f.engine.requests.size)
            assertEquals(3, f.session.selEnd)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2), f.editor.textAfterLengths)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("Xkopr ", f.editor.text)
        }
        run {
            val f = openStyledConfirmedMenu()
            f.session.resetField(EditorFlags(noPersonalizedLearning = true))
            assertEquals(EditorFlags(noPersonalizedLearning = true), f.session.flags)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            f.session.resetField(EditorFlags())
            assertEquals(EditorFlags(), f.session.flags)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            assertEquals("Xkopr ", f.editor.text)
        }
        run {
            val f = openStyledConfirmedMenu()
            f.session.suggestionsEnabled = false
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
            f.session.suggestionsEnabled = true
            f.editor.setSelectionCalls.clear()
            f.editor.textBeforeLengths.clear()
            f.editor.textAfterLengths.clear()
            val requestsBefore = f.engine.requests.size
            tapConfirmedWord(f, 3)
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals(3, f.session.selEnd)
            assertEquals(listOf(TextContextParser.LOOKBEHIND_CHARS), f.editor.textBeforeLengths)
            assertEquals(listOf(2), f.editor.textAfterLengths)
            assertEquals(requestsBefore, f.engine.requests.size)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun confirmedClearsKeepMarksWhileSelectionDropsCoveredOnes() {
        fun assertClearKeepsMark(name: String, clear: (StylingFixture) -> Unit) {
            val f = openStyledConfirmedMenu()
            assertEquals(name, true, f.session.consumeWordMenuOpenRequest())
            clear(f)
            assertTrue(name, f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals(name, "Xkopr ", f.editor.text)
            assertEquals(name, 5, f.session.selEnd)
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertFalse(name, f.session.isConfirmedWord("Xkopr"))
            assertFalse(name, f.session.consumeWordMenuOpenRequest())
            assertEquals(name, "", f.session.composition)
        }
        assertClearKeepsMark("resetComposition") { it.session.resetComposition() }
        assertClearKeepsMark("cancelPending") { it.session.cancelPending() }
        assertClearKeepsMark("clearChips") { it.session.clearChips() }
        assertClearKeepsMark("invalidateRequestCache") { it.session.invalidateRequestCache() }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.select(0, 2)
            f.session.onUpdateSelection(0, 2)
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals(0, f.session.selStart)
            assertEquals(2, f.session.selEnd)
            assertEquals("Xkopr ", f.editor.text)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
        run {
            val f = openStyledConfirmedMenu()
            assertTrue(f.session.consumeWordMenuOpenRequest())
            f.editor.select(0, 5)
            f.session.onUpdateSelection(0, 5)
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals(0, f.session.selStart)
            assertEquals(5, f.session.selEnd)
            assertEquals("Xkopr ", f.editor.text)
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isConfirmedWord("Xkopr"))
            assertFalse(f.session.consumeWordMenuOpenRequest())
        }
    }

    @Test
    fun staleMenuItemOtherWordDistinctRowAndClosedMenuAreIgnored() {
        val f = openStyledConfirmedMenu()
        assertTrue(f.session.consumeWordMenuOpenRequest())
        f.editor.deleteCalls.clear()
        f.editor.commitCalls.clear()
        f.editor.commitTextCalls.clear()
        f.editor.composingTextCalls.clear()
        f.editor.regionCalls.clear()
        f.editor.setSelectionCalls.clear()
        val menu = f.session.wordMenu
        val item = menu.first { it.kind == WordMenuItemKind.CORRECTION }
        assertEquals(WordMenuItem(WordMenuItemKind.CORRECTION, "cor1", "cor1", 90), item)
        assertTrue(f.session.isCurrentMenuItem(item))
        assertTrue(f.session.isCurrentMenuItem(item.copy()))
        val staleRows = listOf(
            WordMenuItem(WordMenuItemKind.CORRECTION, "otra", "otra", 90),
            item.copy(score = item.score + 1),
            item.copy(label = item.label + "!"),
            item.copy(kind = WordMenuItemKind.SPLIT),
            item.copy(auto = !item.auto),
            WordMenuItem(WordMenuItemKind.PREFIX, "Xko pr", "Xko pr", 70),
        )
        for (row in staleRows) {
            assertFalse(f.session.isCurrentMenuItem(row))
            var applied: SuggestionChip? = null
            assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(row) { applied = it })
            assertNull(applied)
            assertTrue(f.editor.deleteCalls.isEmpty())
            assertTrue(f.editor.commitCalls.isEmpty())
            assertTrue(f.editor.commitTextCalls.isEmpty())
            assertTrue(f.editor.regionCalls.isEmpty())
            assertTrue(f.editor.composingTextCalls.isEmpty())
            assertTrue(f.editor.setSelectionCalls.isEmpty())
            assertEquals("Xkopr ", f.editor.text)
            assertEquals(5, f.session.selEnd)
            assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
            assertEquals("Xkopr", f.session.unknownWord?.word)
            assertEquals(menu, f.session.wordMenu)
            assertTrue(f.session.isConfirmedWord("Xkopr"))
            assertTrue(f.session.isCurrentMenuItem(item))
        }
        f.session.clearChips()
        assertFalse(f.session.isCurrentMenuItem(item))
        var applied: SuggestionChip? = null
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapWordMenuItem(item) { applied = it })
        assertNull(applied)
        assertNull(f.session.unknownWord)
        assertTrue(f.session.wordMenu.isEmpty())
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        assertEquals("Xkopr ", f.editor.text)
        assertEquals(5, f.session.selEnd)
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
        assertTrue(f.editor.commitTextCalls.isEmpty())
        assertTrue(f.editor.regionCalls.isEmpty())
        assertTrue(f.editor.composingTextCalls.isEmpty())
        assertTrue(f.editor.setSelectionCalls.isEmpty())
    }

    @Test
    fun redWordMenuTapFlowTracesExistingActionsOnly() {
        assertEquals(
            setOf(
                "action", "char", "kind", "slot", "label", "textSnapshot", "requestId",
                "latencyMs", "outcome", "op", "hostOk", "failed", "decision", "deleteCount",
                "stopReason", "word", "composition", "prev1", "prev2", "request", "chips",
                "stripKinds", "unknownWord", "cancelReason", "menuOpen", "reason", "origin",
                "ignoreReason", "compositionLen", "wordLen", "skippedReason", "plainRewrite",
            ),
            instanceFieldNames(EditorTraceEvent::class.java),
        )
        assertEquals(
            setOf(
                "tMs", "action", "char", "kind", "slot", "label", "requestId", "latencyMs",
                "outcome", "op", "hostOk", "failed", "decision", "deleteCount", "stopReason",
                "cancelReason", "menuOpen", "reason", "origin", "ignoreReason",
                "compositionLen", "wordLen", "skippedReason", "plainRewrite",
            ),
            instanceFieldNames(TraceEvent::class.java),
        )
        assertEquals(
            setOf("kind", "slot", "label", "origin", "score"),
            instanceFieldNames(TraceChip::class.java),
        )
        assertEquals(
            setOf("before", "after"),
            instanceFieldNames(TraceTextSnapshot::class.java),
        )
        assertEquals(
            listOf(
                "START", "LETTER", "BOUNDARY", "BACKSPACE", "CHIP", "ADD_WORD",
                "COMMIT", "SELECTION", "STOP", "RESULT", "HOST", "WORD_MENU", "CHIP_DROPPED",
            ),
            TraceAction.values().map { it.name },
        )

        val f = confirmedMarkedFixture()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.editor.textBeforeLengths.clear()
        f.editor.textAfterLengths.clear()
        tapConfirmedWord(f, 3)
        assertEquals(1, events.size)
        assertEquals(
            EditorTraceEvent(
                action = TraceAction.SELECTION,
                kind = "collapse",
                textSnapshot = TraceTextSnapshot("Xko", "pr "),
            ),
            events[0],
        )
        assertEquals(
            listOf(TraceRecorder.MAX_BEFORE_SCALARS, TraceRecorder.MAX_BEFORE_SCALARS),
            f.editor.textBeforeLengths,
        )
        assertEquals(
            listOf(TraceRecorder.MAX_AFTER_SCALARS, TraceRecorder.MAX_AFTER_SCALARS),
            f.editor.textAfterLengths,
        )
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals(2, events.size)
        val resultEvent = events[1]
        assertEquals(TraceAction.RESULT, resultEvent.action)
        assertEquals(1L, resultEvent.requestId)
        assertNotNull(resultEvent.latencyMs)
        assertTrue((resultEvent.latencyMs ?: -1L) >= 0L)
        assertEquals("ok", resultEvent.outcome)
        assertEquals("Xkopr", resultEvent.word)
        assertEquals("", resultEvent.composition)
        assertEquals("", resultEvent.prev1)
        assertEquals("", resultEvent.prev2)
        assertEquals("ForWord", resultEvent.request)
        // The unknown-word slot holds the word (not a chip) and hides ADD_WORD from
        // the strip, so the trace reports only the two quick chips the strip shows.
        assertEquals(
            listOf(
                TraceChip("SPLIT", 1, "Xko pr", score = 70),
                TraceChip("PREFIX", 2, "Xkopra", score = 60),
            ),
            resultEvent.chips,
        )
        assertNull(resultEvent.textSnapshot)
        assertTrue(f.session.consumeWordMenuOpenRequest())
        assertFalse(f.session.consumeWordMenuOpenRequest())

        events.clear()
        val item = f.session.wordMenu.first { it.kind == WordMenuItemKind.CORRECTION }
        assertEquals(ChipApplyOutcome.Replaced("cor1"), f.session.tapWordMenuItem(item))
        assertEquals(3, events.size)
        val chipEvent = events[0]
        assertEquals(TraceAction.CHIP, chipEvent.action)
        assertEquals("CORRECTION", chipEvent.kind)
        assertNull(chipEvent.slot)
        assertEquals("cor1", chipEvent.label)
        assertEquals(TraceTextSnapshot("Xkopr", " "), chipEvent.textSnapshot)
        assertNull(chipEvent.char)
        val hostEvent = events[1]
        assertEquals(TraceAction.HOST, hostEvent.action)
        assertEquals("chip_apply", hostEvent.op)
        assertEquals(true, hostEvent.hostOk)
        assertTrue(hostEvent.failed.isEmpty())
        assertEquals("Replace", hostEvent.decision)
        assertEquals(5L, hostEvent.deleteCount)
        assertEquals("", hostEvent.word)
        assertEquals("", hostEvent.composition)
        assertEquals("", hostEvent.prev1)
        assertEquals("", hostEvent.prev2)
        assertEquals("ForWord", hostEvent.request)
        assertEquals(emptyList<TraceChip>(), hostEvent.chips)
        assertNull(hostEvent.textSnapshot)
        val commitEvent = events[2]
        assertEquals(TraceAction.COMMIT, commitEvent.action)
        assertEquals("replace", commitEvent.kind)
        assertEquals("cor1", commitEvent.label)
        assertEquals(TraceTextSnapshot("cor1", " "), commitEvent.textSnapshot)
        assertNull(commitEvent.slot)

        val s = confirmedMarkedFixture()
        val staleEvents = mutableListOf<EditorTraceEvent>()
        s.session.traceSink = { staleEvents.add(it) }
        tapConfirmedWord(s, 3)
        assertEquals(1, staleEvents.size)
        assertEquals(TraceAction.SELECTION, staleEvents[0].action)
        assertEquals(TraceTextSnapshot("Xko", "pr "), staleEvents[0].textSnapshot)
        s.editor.setCursor(1)
        assertTrue(s.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals(2, staleEvents.size)
        val stale = staleEvents[1]
        assertEquals(TraceAction.RESULT, stale.action)
        assertEquals("stale", stale.outcome)
        assertEquals(1L, stale.requestId)
        assertEquals("Xkopr", stale.word)
        assertEquals("", stale.composition)
        assertEquals("", stale.prev1)
        assertEquals("", stale.prev2)
        assertEquals("ForWord", stale.request)
        assertEquals(emptyList<TraceChip>(), stale.chips)
        assertNotNull(stale.latencyMs)
        assertTrue((stale.latencyMs ?: -1L) >= 0L)
        assertNull(stale.textSnapshot)
        assertFalse(s.session.consumeWordMenuOpenRequest())
        assertNull(s.session.unknownWord)
        assertTrue(s.session.wordMenu.isEmpty())
        assertFalse(s.session.isConfirmedWord("Xkopr"))
        assertTrue(s.session.isMarkedUnknownWord("Xkopr"))
        assertEquals("Xkopr ", s.editor.text)
    }

    @Test
    fun compoundCompositionJoinsInternalHyphenAndCommitsOneWord() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val f = Fixture("el ", 3, rules = es, addWord = true)
        for (c in "deep") f.session.commitLetter(c.toString())
        assertEquals("deep", f.session.composition)
        f.session.commitLetter("-")
        assertEquals("deep-", f.session.composition)
        assertEquals("el deep-", f.editor.text)
        assertEquals(
            SuggestionRequest.ForWord("deep-", true, "el", ""),
            f.engine.requests.last(),
        )
        for (c in "research") f.session.commitLetter(c.toString())
        assertEquals("deep-research", f.session.composition)
        assertEquals("el deep-research", f.editor.text)
        val outcome = f.session.commitBoundary(" ")
        assertEquals("el deep-research ", f.editor.text)
        assertEquals("deep-research ", outcome.committed)
        assertEquals("deep-research", outcome.word)
        assertFalse(outcome.hadSelection)
        assertEquals("", f.session.composition)
        assertEquals(
            listOf(
                LearningPolicy.LearningUpdate(
                    "",
                    "el",
                    "deep-research",
                    LearningPolicy.COMMIT_DELTA,
                ),
            ),
            LearningPolicy.commitUpdates(outcome.word, "el", "", rules = es),
        )
    }

    @Test
    fun trailingHyphenBoundaryCommitsPlainTextWithoutLearning() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        val f = Fixture(rules = es, addWord = true)
        for (c in "deep") f.session.commitLetter(c.toString())
        f.session.commitLetter("-")
        val outcome = f.session.commitBoundary(" ")
        assertEquals("deep- ", f.editor.text)
        assertEquals("deep- ", outcome.committed)
        assertEquals("deep-", outcome.word)
        assertEquals("", f.session.composition)
        assertTrue(LearningPolicy.commitUpdates(outcome.word, "", "", rules = es).isEmpty())
    }

    @Test
    fun hyphenWithoutLiveWordStaysBoundaryAndNeverReadopts() {
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        // The service joins a hyphen only when the composition ends in a word char; a
        // committed word before the caret must stay a finished word, never be readopted.
        val idle = Fixture("hola deep", 9, rules = es)
        assertFalse(TextContextParser.joinsCompositionWithHyphen(idle.session.composition, es))
        val outcome = idle.session.commitBoundary("-")
        assertEquals("hola deep-", idle.editor.text)
        assertEquals("-", outcome.committed)
        assertEquals("", outcome.word)
        assertEquals("", idle.session.composition)

        // A second hyphen after a trailing hyphen is punctuation: "deep--" never grows
        // into a token even though the first hyphen joined the composition.
        val double = Fixture(rules = es)
        for (c in "deep") double.session.commitLetter(c.toString())
        double.session.commitLetter("-")
        assertFalse(TextContextParser.joinsCompositionWithHyphen(double.session.composition, es))
        val doubleOutcome = double.session.commitBoundary("-")
        assertEquals("deep--", double.editor.text)
        assertEquals("deep--", doubleOutcome.committed)
        assertEquals("deep-", doubleOutcome.word)
        assertEquals("", double.session.composition)
        assertTrue(LearningPolicy.commitUpdates(doubleOutcome.word, "", "", rules = es).isEmpty())
    }

    @Test
    fun apostropheCompositionFollowsPackRulesForAddWordChip() {
        val en = PackRules.load(repoFile("teclado_blood_core/packs/en/rules.json"))!!
        val es = PackRules.load(repoFile("teclado_blood_core/packs/es/rules.json"))!!
        fun typeApostrophe(rules: PackRules?): Fixture {
            val f = Fixture(addWord = true, rules = rules)
            f.engine.handle = { EngineResult() }
            for (c in "O'Connor") f.session.commitLetter(c.toString())
            return f
        }
        val enFixture = typeApostrophe(en)
        assertEquals("O'Connor", enFixture.session.composition)
        assertEquals(
            SuggestionRequest.ForWord("O'Connor", true, "", ""),
            enFixture.engine.requests.last(),
        )
        assertEquals(
            listOf(SuggestionChip("O'Connor", SuggestionKind.ADD_WORD)),
            enFixture.session.chips,
        )
        val esFixture = typeApostrophe(es)
        assertEquals("O'Connor", esFixture.session.composition)
        assertEquals(emptyList<SuggestionChip>(), esFixture.session.chips)
        val fallback = typeApostrophe(null)
        assertEquals("O'Connor", fallback.session.composition)
        assertEquals(emptyList<SuggestionChip>(), fallback.session.chips)
    }

    @Test
    fun identicalPresentationNeverResendsComposingTextOnRepeatsAndTransitions() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        val plainCalls = f.editor.composingTextCalls.size
        val requestsBefore = f.engine.requests.size
        // A duplicate request for the same state launches nothing and rewrites nothing.
        f.session.requestSuggestions()
        assertEquals(requestsBefore, f.engine.requests.size)
        assertEquals(plainCalls, f.editor.composingTextCalls.size)

        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals(plainCalls + 1, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        // Repeated identical RESULT and duplicate request never resend the underline.
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        f.session.requestSuggestions()
        assertEquals(plainCalls + 1, f.editor.composingTextCalls.size)
        assertEquals(requestsBefore, f.engine.requests.size)

        // Underline -> plain transition is written once; replays stay silent.
        val known = EngineResult(known = true, complete = true)
        assertTrue(f.engine.replayLast(known))
        assertEquals(plainCalls + 2, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", false), f.editor.composingTextCalls.last())
        assertTrue(f.engine.replayLast(known))
        f.session.requestSuggestions()
        assertEquals(plainCalls + 2, f.editor.composingTextCalls.size)
        assertEquals(requestsBefore, f.engine.requests.size)

        // Plain -> underline transition again writes once; repeats stay silent.
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        assertEquals(plainCalls + 3, f.editor.composingTextCalls.size)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        f.session.requestSuggestions()
        assertEquals(plainCalls + 3, f.editor.composingTextCalls.size)
        assertTrue(f.styledCalls().none { it.value.isEmpty() })
    }

    @Test
    fun emptyCompositionAfterUnderlinedWordNeverSendsEmptyComposingText() {
        val f = StylingFixture(addWord = true)
        f.type("Xk")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals(StyledComposition("Xk", true), f.editor.composingTextCalls.last())
        val afterMark = f.editor.composingTextCalls.size

        f.session.deleteBackward()
        assertEquals(StyledComposition("X", false), f.editor.composingTextCalls.last())
        f.session.deleteBackward()
        assertEquals("", f.session.composition)
        assertEquals("", f.editor.text)
        assertEquals(afterMark + 1, f.editor.composingTextCalls.size)
        // Replaying the old result neither resurrects the underline nor sends "".
        assertTrue(f.engine.replayLast(unknownMenuResult()))
        assertEquals(afterMark + 1, f.editor.composingTextCalls.size)
        assertTrue(f.styledCalls().none { it.value.isEmpty() })
    }

    @Test
    fun equivalentRequestsStayDedupedUntilTokenEditOrReselection() {
        val f = Fixture("hola", 4)
        f.engine.autoRespond = false
        f.syncAndRequest()
        assertEquals(1, f.engine.requests.size)
        f.session.requestSuggestions()
        f.session.requestSuggestions()
        assertEquals(1, f.engine.requests.size)
        // A delivered RESULT for the current request leaves the state equivalent.
        assertTrue(f.engine.deliverLatest(correctionResult("hola")))
        f.session.requestSuggestions()
        assertEquals(1, f.engine.requests.size)

        // Token invalidation always forces a new request even without an edit.
        f.session.invalidateRequestCache()
        f.session.requestSuggestions()
        assertEquals(2, f.engine.requests.size)

        // An edit changes the word/context and its token.
        val tokenBeforeEdit = f.session.currentToken
        f.session.commitLetter("s")
        assertTrue(f.session.currentToken > tokenBeforeEdit)
        assertEquals(3, f.engine.requests.size)

        // A real selection change and collapse back requests again for the same word.
        val reselect = Fixture("hola hola", 4)
        reselect.engine.autoRespond = false
        reselect.syncAndRequest()
        assertEquals(1, reselect.engine.requests.size)
        reselect.editor.select(0, 4)
        reselect.session.onUpdateSelection(0, 4, -1, -1)
        assertTrue(reselect.session.hasSelection(syncIfUnknown = false))
        reselect.editor.setCursor(4)
        reselect.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(2, reselect.engine.requests.size)
    }

    @Test
    fun restoreUnknownWordRemarksWordAndRequestsWithoutOpeningMenu() {
        val f = openConfirmedMenu(confirmedMarkedFixture())
        assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        f.engine.requests.clear()

        assertTrue(f.session.restoreUnknownWord("Xkopr"))
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))
        assertFalse(f.session.isConfirmedWord("Xkopr"))
        val request = f.engine.requests.last()
        assertTrue(request is SuggestionRequest.ForWord)
        val forWord = request as SuggestionRequest.ForWord
        assertEquals("Xkopr", forWord.word)
        assertTrue(forWord.wantCorrections)
        assertFalse(f.session.consumeWordMenuOpenRequest())

        // The restored word keeps the unknown chip/menu state but never pops the modal
        // menu on its own after an undo.
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        assertFalse(f.session.consumeWordMenuOpenRequest())
        assertEquals("Xkopr ", f.editor.text)
    }

    @Test
    fun restoreUnknownWordRejectsGatedOrMismatchedStates() {
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord(""))
            assertFalse(f.session.restoreUnknownWord("Otro"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
        run {
            // Caret in the middle of the word is not a confirmed-word position.
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.editor.setCursor(2)
            f.session.onUpdateSelection(2, 2, -1, -1)
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord("Xkopr"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
        run {
            // Caret after the trailing boundary no longer has the word before it.
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.editor.setCursor(6)
            f.session.onUpdateSelection(6, 6, -1, -1)
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord("Xkopr"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.editor.select(0, 3)
            f.session.onUpdateSelection(0, 3, -1, -1)
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord("Xkopr"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
        run {
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.session.suggestionsEnabled = false
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord("Xkopr"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
        run {
            // A live composition owns the request path; undo must not rewrite the word.
            val f = openConfirmedMenu(confirmedMarkedFixture())
            assertTrue(f.session.rewriteConfirmedWordPlain("Xkopr"))
            f.session.commitLetter("x")
            assertTrue(f.session.composition.isNotEmpty())
            f.engine.requests.clear()
            assertFalse(f.session.restoreUnknownWord("Xkopr"))
            assertTrue(f.engine.requests.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        }
    }

    @Test
    fun rapidLetterTypingRequestsNextWordOnlyAfterBoundary() {
        val f = Fixture()
        f.engine.autoRespond = false
        for (c in "hola") {
            f.session.commitLetter(c.toString())
            assertTrue(f.engine.requests.none { it is SuggestionRequest.ForNextWord })
        }
        assertTrue(f.session.chips.isEmpty())
        f.session.commitBoundary(" ")
        assertEquals(SuggestionRequest.ForNextWord("", "hola"), f.engine.requests.last())
        assertTrue(f.session.chips.isEmpty())
        assertTrue(f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("que")))))
        assertEquals(listOf("que"), f.session.chips.map { it.text })
    }

    @Test
    fun restrictedFieldsAndSelectionNeverRequestNextWord() {
        fun assertNoRequest(flags: EditorFlags? = null, select: (Fixture) -> Unit = {}) {
            val f = Fixture("Hola ", 5)
            flags?.let {
                f.session.resetField(it)
                f.session.autocorrectEnabled = false
                f.session.suggestionsEnabled = true
            }
            select(f)
            f.syncAndRequest()
            assertTrue("flags=$flags", f.engine.requests.isEmpty())
        }
        assertNoRequest(EditorFlags.from(0, 0x81)) // password
        assertNoRequest(EditorFlags.from(0, 0x21)) // email address
        assertNoRequest(EditorFlags(noSuggestions = true))
        assertNoRequest(EditorFlags(editable = false))
        assertNoRequest(EditorFlags.from(0, 0))
        assertNoRequest(select = { it.editor.select(0, 4) })
        assertNoRequest(select = { it.session.suggestionsEnabled = false })
    }

    @Test
    fun staleGenerationResultDoesNotPaintChipsOrNotify() {
        val f = Fixture("hola", 4)
        f.engine.autoRespond = false
        f.syncAndRequest()
        f.session.commitLetter("s")
        val renders = f.renderCount
        assertTrue(f.engine.deliverOldest(correctionResult("hola")))
        assertTrue(f.session.chips.isEmpty())
        assertEquals(renders, f.renderCount)
        assertTrue(f.engine.replayLast(correctionResult("hola")))
        assertTrue(f.session.chips.isEmpty())
        assertEquals(renders, f.renderCount)

        assertTrue(f.engine.deliverLatest(correctionResult("holas")))
        assertEquals(listOf("holas2"), f.session.chips.map { it.text })
        assertEquals(renders + 1, f.renderCount)
    }

    @Test
    fun pendingNextWordCancellationTracesNewerRequestWithoutDuplicate() {
        var now = 2_000L
        val f = Fixture("Hola ", 5, traceClockMs = { now })
        f.engine.autoRespond = false
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        f.syncAndRequest()
        now = 2_040L
        f.session.commitLetter("a")

        val cancelled = events.single { it.action == TraceAction.RESULT }
        assertEquals("cancelled", cancelled.outcome)
        assertEquals("newer_request", cancelled.cancelReason)
        assertEquals("ForNextWord", cancelled.request)
        assertEquals("", cancelled.word)
        assertEquals("Hola", cancelled.prev1)
        assertEquals("", cancelled.prev2)
        assertEquals(40L, cancelled.latencyMs)
        assertTrue(cancelled.chips!!.isEmpty())

        val oldResult = EngineResult(nextWords = listOf(NextWord("que")))
        now = 2_090L
        assertTrue(f.engine.deliverOldest(oldResult))
        assertTrue(f.engine.replayLast(oldResult))
        assertEquals(1, events.count { it.action == TraceAction.RESULT })
        assertTrue(f.session.chips.isEmpty())

        now = 2_150L
        assertTrue(f.engine.deliverLatest(correctionResult("a")))
        val results = events.filter { it.action == TraceAction.RESULT }
        assertEquals(2, results.size)
        assertEquals("ok", results[1].outcome)
        assertEquals("ForWord", results[1].request)
    }

    @Test
    fun emptyNextWordResultForSameContextKeepsPreviousChips() {
        val f = Fixture("Hola  ", 6)
        f.engine.autoRespond = false
        f.syncAndRequest()
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), f.engine.requests.last())
        assertTrue(f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("que")))))
        assertEquals(listOf("que"), f.session.chips.map { it.text })

        // Same words around the boundary, different caret position: a new request.
        f.session.moveCursor(-1)
        assertEquals(2, f.engine.requests.count { it is SuggestionRequest.ForNextWord })
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), f.session.currentRequest)
        assertTrue(f.session.chips.isEmpty())
        assertTrue(f.engine.deliverLatest(EngineResult()))
        assertEquals(listOf("que"), f.session.chips.map { it.text })

        // A fresh non-empty strip becomes the new retained one.
        f.session.moveCursor(1)
        assertTrue(f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("otra")))))
        assertEquals(listOf("otra"), f.session.chips.map { it.text })
        f.session.moveCursor(-1)
        assertTrue(f.engine.deliverLatest(EngineResult()))
        assertEquals(listOf("otra"), f.session.chips.map { it.text })
    }

    @Test
    fun nextWordRetentionClearsOnTransitions() {
        fun retained(): Fixture {
            val f = Fixture("Hola  ", 6)
            f.engine.autoRespond = false
            f.syncAndRequest()
            assertEquals(SuggestionRequest.ForNextWord("", "Hola"), f.engine.requests.last())
            assertTrue(f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("que")))))
            assertEquals(listOf("que"), f.session.chips.map { it.text })
            return f
        }

        val letter = retained()
        letter.session.commitLetter("x")
        letter.session.deleteBackward()
        val backRequest = letter.engine.requests.last()
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), backRequest)
        assertTrue(letter.engine.deliverRequest(backRequest, EngineResult()))
        assertTrue(letter.session.chips.isEmpty())

        val boundary = retained()
        boundary.session.commitBoundary(" ")
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), boundary.engine.requests.last())
        assertTrue(boundary.engine.deliverLatest(EngineResult()))
        assertTrue(boundary.session.chips.isEmpty())

        val field = retained()
        field.session.resetField(EditorFlags())
        field.session.autocorrectEnabled = false
        field.session.suggestionsEnabled = true
        field.syncAndRequest()
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), field.engine.requests.last())
        assertTrue(field.engine.deliverLatest(EngineResult()))
        assertTrue(field.session.chips.isEmpty())

        val mode = retained()
        mode.session.suggestionsEnabled = false
        mode.syncAndRequest()
        mode.session.suggestionsEnabled = true
        mode.syncAndRequest()
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), mode.engine.requests.last())
        assertTrue(mode.engine.deliverLatest(EngineResult()))
        assertTrue(mode.session.chips.isEmpty())

        val cache = retained()
        cache.session.invalidateRequestCache()
        cache.syncAndRequest()
        assertEquals(SuggestionRequest.ForNextWord("", "Hola"), cache.engine.requests.last())
        assertTrue(cache.engine.deliverLatest(EngineResult()))
        assertTrue(cache.session.chips.isEmpty())
    }

    @Test
    fun addWordPlainRewriteOutcomesForgetMarkArmRetryAndTraceClosedTokens() {
        assertTrue(
            PlainRewriteOutcome.entries.all { it.token in TraceRecorder.TRACE_PLAIN_REWRITES },
        )

        val f = openStyledConfirmedMenu()
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val item = f.session.wordMenu.single { it.kind == WordMenuItemKind.ADD_WORD }
        assertEquals("Xkopr", item.text)
        val context = f.session.addWordMenuTrace(item)
        clearHostWriteLogs(f.editor)
        val ok = addWordFlow(f, "Xkopr")
        assertEquals(PlainRewriteOutcome.OK, ok)
        assertEquals("Xkopr ", f.editor.text)
        assertEquals(5, f.session.selEnd)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("Xkopr"), f.editor.commitCalls)
        assertTrue(f.editor.composingTextCalls.isEmpty())
        assertTrue(f.editor.commitTextCalls.single() is String)
        assertEquals("Xkopr", f.editor.commitTextCalls.single().toString())
        assertEquals(null to 0, pendingPlainRewrite(f.session))
        assertFalse(f.session.isMarkedUnknownWord("Xkopr"))

        events.clear()
        f.session.traceAddWord(context, ok.token)
        val event = events.single()
        assertEquals(TraceAction.ADD_WORD, event.action)
        assertEquals("ok", event.plainRewrite)
        assertNull(event.slot)
        assertEquals("Xkopr", event.label)
        assertNotNull(event.textSnapshot)

        events.clear()
        for (outcome in PlainRewriteOutcome.entries) {
            f.session.traceAddWord(context, outcome.token)
        }
        assertEquals(
            PlainRewriteOutcome.entries.map { it.token },
            events.map { it.plainRewrite },
        )
        assertTrue(events.all { it.action == TraceAction.ADD_WORD && it.label == "Xkopr" })

        val failedDelete = openStyledConfirmedMenu()
        failedDelete.editor.deleteResult = false
        clearHostWriteLogs(failedDelete.editor)
        val deleteOutcome = addWordFlow(failedDelete, "Xkopr")
        assertEquals(PlainRewriteOutcome.FAILED_DELETE, deleteOutcome)
        assertEquals(listOf(5 to 0), failedDelete.editor.deleteCalls)
        assertTrue(failedDelete.editor.commitCalls.isEmpty())
        assertEquals("Xkopr ", failedDelete.editor.text)
        assertEquals("Xkopr" to 1, pendingPlainRewrite(failedDelete.session))
        assertFalse(failedDelete.session.isMarkedUnknownWord("Xkopr"))

        val failedCommit = openStyledConfirmedMenu()
        failedCommit.editor.commitResults.addAll(listOf(false, true))
        clearHostWriteLogs(failedCommit.editor)
        val commitOutcome = addWordFlow(failedCommit, "Xkopr")
        assertEquals(PlainRewriteOutcome.FAILED_COMMIT, commitOutcome)
        assertEquals(listOf(5 to 0), failedCommit.editor.deleteCalls)
        assertEquals(listOf("Xkopr", "Xkopr"), failedCommit.editor.commitCalls)
        assertEquals("Xkopr ", failedCommit.editor.text)
        assertEquals("Xkopr" to 1, pendingPlainRewrite(failedCommit.session))
        assertFalse(failedCommit.session.isMarkedUnknownWord("Xkopr"))

        val retryable = setOf(
            PlainRewriteOutcome.FAILED_HOST_UNCERTAIN,
            PlainRewriteOutcome.FAILED_FINISH,
            PlainRewriteOutcome.FAILED_DELETE,
            PlainRewriteOutcome.FAILED_COMMIT,
            PlainRewriteOutcome.FAILED_UNVERIFIED,
        )
        for (outcome in PlainRewriteOutcome.entries) {
            val fresh = Fixture()
            fresh.session.schedulePlainRewriteRetry("Xkopr", outcome)
            if (outcome in retryable) {
                assertEquals("Xkopr" to 1, pendingPlainRewrite(fresh.session))
            } else {
                assertEquals(null to 0, pendingPlainRewrite(fresh.session))
            }
        }
    }

    @Test
    fun addWordPlainRewriteRetryIsBoundedAndClearsAfterSingleAttempt() {
        val f = openStyledConfirmedMenu()
        f.editor.deleteResult = false
        clearHostWriteLogs(f.editor)
        assertEquals(PlainRewriteOutcome.FAILED_DELETE, addWordFlow(f, "Xkopr"))
        assertEquals("Xkopr" to 1, pendingPlainRewrite(f.session))

        f.editor.deleteResult = true
        clearHostWriteLogs(f.editor)
        assertFalse(f.session.onUpdateSelection(5, 5, 5, 5))
        assertEquals("Xkopr ", f.editor.text)
        assertEquals(5, f.session.selEnd)
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("Xkopr"), f.editor.commitCalls)
        assertTrue(f.editor.commitTextCalls.single() is String)
        assertTrue(f.editor.regionCalls.isEmpty())
        assertEquals(null to 0, pendingPlainRewrite(f.session))

        clearHostWriteLogs(f.editor)
        assertFalse(f.session.onUpdateSelection(5, 5, 5, 5))
        assertNoHostWrites(f.editor)

        val stuck = openStyledConfirmedMenu()
        stuck.editor.deleteResult = false
        clearHostWriteLogs(stuck.editor)
        assertEquals(PlainRewriteOutcome.FAILED_DELETE, addWordFlow(stuck, "Xkopr"))
        assertEquals("Xkopr" to 1, pendingPlainRewrite(stuck.session))

        clearHostWriteLogs(stuck.editor)
        assertFalse(stuck.session.onUpdateSelection(5, 5, 5, 5))
        assertTrue(stuck.editor.commitCalls.isEmpty())
        assertEquals(null to 0, pendingPlainRewrite(stuck.session))

        stuck.editor.deleteResult = true
        clearHostWriteLogs(stuck.editor)
        assertFalse(stuck.session.onUpdateSelection(5, 5, 5, 5))
        assertNoHostWrites(stuck.editor)
    }

    @Test
    fun addWordTraceOmitsTokenOnEarlyReturnAndKeepsClosedTokenWhenAttempted() {
        val f = Fixture(addWord = true)
        f.engine.handle = { EngineResult() }
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        for (c in "ca") f.session.commitLetter(c.toString())
        val chip = f.session.chips.first { it.kind == SuggestionKind.ADD_WORD }
        events.clear()

        val context = f.session.addWordChipTrace(chip)
        f.session.traceAddWord(context, null)
        val early = events.single()
        assertEquals(TraceAction.ADD_WORD, early.action)
        assertNull(early.plainRewrite)
        assertEquals(1, early.slot)
        assertEquals("ca", early.label)
        assertEquals(TraceTextSnapshot("ca", ""), early.textSnapshot)
        assertNull(early.char)
        assertNull(early.kind)
        assertEquals("ca", f.editor.text)
        assertEquals("ca", f.session.composition)

        events.clear()
        for (outcome in PlainRewriteOutcome.entries) {
            f.session.traceAddWord(context, outcome.token)
        }
        assertEquals(
            PlainRewriteOutcome.entries.map { it.token },
            events.map { it.plainRewrite },
        )
        assertTrue(
            events.all {
                it.action == TraceAction.ADD_WORD &&
                    it.slot == 1 &&
                    it.label == "ca" &&
                    it.plainRewrite in TraceRecorder.TRACE_PLAIN_REWRITES
            },
        )
    }

    @Test
    fun underlineSyncRetryAfterUnverifiedHostDowngradesOnceAndStops() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals(StyledComposition("Xkopr", true), f.editor.composingTextCalls.last())
        assertTrue(readPrivateBoolean(f.session, "presentedUnderline"))
        assertFalse(underlineSyncPending(f.session))
        val callsBeforeSkip = f.editor.composingTextCalls.size

        f.editor.setCursor(4)
        events.clear()
        assertTrue(f.engine.replayLast(EngineResult(known = true, complete = true)))
        assertNull(f.session.unknownWord)
        assertEquals(callsBeforeSkip, f.editor.composingTextCalls.size)
        assertTrue(readPrivateBoolean(f.session, "presentedUnderline"))
        assertTrue(underlineSyncPending(f.session))
        assertEquals(2, underlineSyncBudget(f.session))
        val skip = events.filter { it.action == TraceAction.HOST }.single()
        assertEquals("sync_composition", skip.op)
        assertEquals(true, skip.hostOk)
        assertTrue(skip.failed.isEmpty())
        assertEquals("host_unverified", skip.skippedReason)
        assertTrue(skip.skippedReason in TraceRecorder.TRACE_SKIPPED_REASONS)

        f.editor.setCursor(5)
        clearHostWriteLogs(f.editor)
        events.clear()
        assertFalse(f.session.onUpdateSelection(5, 5, -1, -1))
        assertEquals(listOf(StyledComposition("Xkopr", false)), f.styledCalls())
        assertFalse(readPrivateBoolean(f.session, "presentedUnderline"))
        assertFalse(underlineSyncPending(f.session))
        assertEquals(0, underlineSyncBudget(f.session))
        val retryHost = events.filter { it.action == TraceAction.HOST }.single()
        assertEquals("sync_composition", retryHost.op)
        assertEquals(true, retryHost.hostOk)
        assertTrue(retryHost.failed.isEmpty())
        assertNull(retryHost.skippedReason)
        assertEquals("Xkopr", f.session.composition)
        assertEquals("Xkopr", f.editor.text)

        clearHostWriteLogs(f.editor)
        events.clear()
        assertFalse(f.session.onUpdateSelection(5, 5, -1, -1))
        assertNoHostWrites(f.editor)
        assertTrue(events.isEmpty())
    }

    @Test
    fun underlineSyncRetryBudgetStopsAtZeroAfterFailedHostWrites() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        val events = mutableListOf<EditorTraceEvent>()
        f.session.traceSink = { events.add(it) }
        val callsAfterType = f.editor.composingTextCalls.size
        f.editor.setComposingResult = false
        events.clear()
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals(callsAfterType + 1, f.editor.composingTextCalls.size)
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals("Xkopr", f.session.composition)
        assertFalse(readPrivateBoolean(f.session, "presentedUnderline"))
        assertTrue(underlineSyncPending(f.session))
        assertEquals(2, underlineSyncBudget(f.session))
        val first = events.filter { it.action == TraceAction.HOST }.single()
        assertEquals("sync_composition", first.op)
        assertEquals(false, first.hostOk)
        assertEquals(listOf("set_composing"), first.failed)
        assertNull(first.skippedReason)

        assertFalse(f.session.onUpdateSelection(5, 5, -1, -1))
        assertEquals(callsAfterType + 2, f.editor.composingTextCalls.size)
        assertTrue(underlineSyncPending(f.session))
        assertEquals(1, underlineSyncBudget(f.session))
        assertEquals(2, events.count { it.action == TraceAction.HOST && it.hostOk == false })

        assertFalse(f.session.onUpdateSelection(5, 5, 0, 5))
        assertEquals(callsAfterType + 3, f.editor.composingTextCalls.size)
        assertFalse(underlineSyncPending(f.session))
        assertEquals(0, underlineSyncBudget(f.session))
        val hostEvents = events.filter { it.action == TraceAction.HOST }
        assertEquals(3, hostEvents.size)
        assertTrue(
            hostEvents.all {
                it.op == "sync_composition" &&
                    it.hostOk == false &&
                    it.failed == listOf("set_composing") &&
                    it.skippedReason == null
            },
        )
        assertEquals("Xkopr", f.session.unknownWord?.word)
        assertEquals("Xkopr", f.session.composition)
        assertEquals("Xkopr", f.editor.text)

        clearHostWriteLogs(f.editor)
        events.clear()
        assertFalse(f.session.onUpdateSelection(5, 5, -1, -1))
        assertNoHostWrites(f.editor)
        assertTrue(events.isEmpty())

        f.editor.setComposingResult = true
        clearHostWriteLogs(f.editor)
        events.clear()
        assertFalse(f.session.onUpdateSelection(5, 5, 0, 5))
        assertNoHostWrites(f.editor)
        assertTrue(events.isEmpty())
    }

    @Test
    fun chipReplaceAfterKeptHostCompositionLeavesNoResidualRegion() {
        val f = StylingFixture(addWord = true)
        f.editor.keepComposingOnCommit = true
        f.editor.finishKeepsComposing = true
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        val outcome = f.session.commitBoundary(" ")
        assertEquals("Xkopr ", outcome.committed)
        assertEquals("Xkopr ", f.editor.text)
        assertEquals(0 to 6, f.editor.composingStart to f.editor.composingEnd)
        assertEquals(6, f.editor.selEnd)
        assertTrue(f.session.isMarkedUnknownWord("Xkopr"))

        tapConfirmedWord(f, 3)
        assertTrue(f.engine.deliverLatest(fullUnknownMenuResult()))
        assertTrue(f.session.isConfirmedWord("Xkopr"))
        assertEquals(0 to 6, f.editor.composingStart to f.editor.composingEnd)

        clearHostWriteLogs(f.editor)
        val item = f.session.wordMenu.first {
            it.kind == WordMenuItemKind.CORRECTION && it.text == "cor1"
        }
        val applied = f.session.tapWordMenuItem(item)
        assertEquals(ChipApplyOutcome.Replaced("cor1"), applied)
        assertEquals("cor1 ", f.editor.text)
        assertEquals(listOf(5 to 5), f.editor.regionCalls)
        assertTrue(f.editor.composingTextCalls.isEmpty())
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("cor1"), f.editor.commitCalls)
        assertTrue(f.editor.commitTextCalls.single() is String)
        assertEquals(-1, f.editor.composingStart)
        assertEquals(-1, f.editor.composingEnd)
        assertFalse(readPrivateBoolean(f.session, "presentedUnderline"))
        assertFalse(f.session.isMarkedUnknownWord("Xkopr"))
        assertNull(f.session.unknownWord)
        assertEquals("", f.session.composition)
    }

    @Test
    fun chipInsertWithCompositionAfterKeptHostRecordLeavesNoResidualRegion() {
        val f = StylingFixture(addWord = true)
        f.type("Xkopr")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertEquals(0 to 5, f.editor.composingStart to f.editor.composingEnd)
        val chip = f.session.chips.first { it.kind == SuggestionKind.CORRECTION }

        f.editor.keepComposingOnCommit = true
        f.editor.finishKeepsComposing = true
        clearHostWriteLogs(f.editor)
        val outcome = f.session.tapChip(chip)
        assertEquals(ChipApplyOutcome.Inserted("cor1 "), outcome)
        assertEquals("cor1 ", f.editor.text)
        assertEquals(listOf(5 to 5), f.editor.regionCalls)
        assertTrue(f.editor.composingTextCalls.isEmpty())
        assertEquals(listOf(5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("cor1 "), f.editor.commitCalls)
        assertTrue(f.editor.commitTextCalls.single() is String)
        assertEquals(-1, f.editor.composingStart)
        assertEquals(-1, f.editor.composingEnd)
        assertFalse(readPrivateBoolean(f.session, "presentedUnderline"))
        assertNull(f.session.unknownWord)
        assertEquals("", f.session.composition)
    }

    @Test
    fun chipInsertWithoutCompositionBoundsHostRegionAndClearsPresentation() {
        val f = StylingFixture("Hola ", 5, addWord = true)
        f.session.syncSelection()
        f.session.requestSuggestions()
        assertTrue(
            f.engine.deliverLatest(EngineResult(nextWords = listOf(NextWord("que")))),
        )
        val chip = f.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
        assertEquals("que", chip.text)

        f.editor.keepComposingOnCommit = true
        f.editor.finishKeepsComposing = true
        clearHostWriteLogs(f.editor)
        val outcome = f.session.tapChip(chip)
        assertEquals(ChipApplyOutcome.Inserted("que "), outcome)
        assertEquals("Hola que ", f.editor.text)
        assertEquals(listOf(5 to 5), f.editor.regionCalls)
        assertTrue(f.editor.composingTextCalls.isEmpty())
        assertTrue(f.editor.deleteCalls.isEmpty())
        assertEquals(listOf("que "), f.editor.commitCalls)
        assertTrue(f.editor.commitTextCalls.single() is String)
        assertEquals(5, f.editor.composingStart)
        assertEquals(9, f.editor.composingEnd)
        assertFalse(readPrivateBoolean(f.session, "presentedUnderline"))
        assertNull(f.session.unknownWord)
        assertEquals("", f.session.composition)
    }

    private fun perrroHarness(): Fixture {
        val f = Fixture("Hola ", 5)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "perrro") {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "perro", 900)),
                    known = false,
                )
            } else {
                defaultResult(request)
            }
        }
        f.editor.deleteAnchorsAtComposingSpan = true
        return f
    }

    @Test
    fun chipInsertWithCompositionSucceedsOnHostAnchoringDeleteAtComposingSpan() {
        for (keepsSpan in listOf(false, true)) {
            val f = perrroHarness()
            f.editor.finishKeepsComposing = keepsSpan
            for (c in "perrro") f.session.commitLetter(c.toString())
            assertEquals("Hola perrro", f.editor.text)
            assertEquals(5 to 11, f.editor.composingStart to f.editor.composingEnd)
            assertEquals("perrro", f.session.composition)
            val chip = f.session.chips.firstOrNull { it.text == "perro" }
            assertNotNull(chip)
            clearHostWriteLogs(f.editor)
            var applied = false
            assertEquals(
                ChipApplyOutcome.Inserted("perro "),
                f.session.tapChip(chip!!) { applied = true },
            )
            assertTrue(applied)
            assertEquals("Hola perro ", f.editor.text)
            assertEquals(11, f.editor.selEnd)
            assertEquals(listOf(11 to 11), f.editor.regionCalls)
            assertEquals(listOf(6 to 0), f.editor.deleteCalls)
            assertEquals(listOf("perro "), f.editor.commitCalls)
            assertFalse(f.session.hostCompositionUnsafe)
            assertEquals("", f.session.composition)
        }
    }

    @Test
    fun chipPrefixWithCompositionSucceedsOnHostAnchoringDeleteAtComposingSpan() {
        val f = Fixture()
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "Hol") {
                EngineResult(
                    prefixes = listOf(SuggestExItem(SuggestionKind.PREFIX, "Hola", 900)),
                    known = false,
                )
            } else {
                defaultResult(request)
            }
        }
        f.editor.deleteAnchorsAtComposingSpan = true
        for (c in "Hol") f.session.commitLetter(c.toString())
        assertEquals("Hol", f.editor.text)
        assertEquals(0 to 3, f.editor.composingStart to f.editor.composingEnd)
        val chip = f.session.chips.firstOrNull { it.text == "Hola" }
        assertNotNull(chip)
        clearHostWriteLogs(f.editor)
        assertEquals(ChipApplyOutcome.Inserted("Hola "), f.session.tapChip(chip!!))
        assertEquals("Hola ", f.editor.text)
        assertEquals(listOf(3 to 3), f.editor.regionCalls)
        assertEquals(listOf(3 to 0), f.editor.deleteCalls)
        assertEquals(listOf("Hola "), f.editor.commitCalls)
        assertFalse(f.session.hostCompositionUnsafe)
    }

    @Test
    fun chipReplaceSucceedsOnHostAnchoringDeleteAtComposingSpan() {
        for (keepsSpan in listOf(false, true)) {
            val f = Fixture("Hola perrro", 11)
            f.engine.handle = { request ->
                if (request is SuggestionRequest.ForWord && request.word == "perrro") {
                    EngineResult(
                        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "perro", 900)),
                        known = false,
                    )
                } else {
                    defaultResult(request)
                }
            }
            f.syncAndRequest()
            f.editor.deleteAnchorsAtComposingSpan = true
            f.editor.finishKeepsComposing = keepsSpan
            f.editor.composingStart = 5
            f.editor.composingEnd = 11
            assertEquals("", f.session.composition)
            val chip = f.session.chips.firstOrNull { it.text == "perro" }
            assertNotNull(chip)
            clearHostWriteLogs(f.editor)
            var applied = false
            assertEquals(
                ChipApplyOutcome.Replaced("perro "),
                f.session.tapChip(chip!!) { applied = true },
            )
            assertTrue(applied)
            assertEquals("Hola perro ", f.editor.text)
            assertEquals(listOf(11 to 11), f.editor.regionCalls)
            assertEquals(listOf(6 to 0), f.editor.deleteCalls)
            assertEquals(listOf("perro "), f.editor.commitCalls)
            assertFalse(f.session.hostCompositionUnsafe)
        }
    }

    @Test
    fun chipAbortsWithoutCorruptingTextWhenHostAnchorsDeleteAtUnnarrowedSpan() {
        val f = perrroHarness()
        f.editor.finishKeepsComposing = true
        f.editor.ignoreComposingRegion = true
        for (c in "perrro") f.session.commitLetter(c.toString())
        assertEquals(5 to 11, f.editor.composingStart to f.editor.composingEnd)
        val chip = f.session.chips.firstOrNull { it.text == "perro" }
        assertNotNull(chip)
        clearHostWriteLogs(f.editor)
        var applied = false
        assertEquals(ChipApplyOutcome.Ignored, f.session.tapChip(chip!!) { applied = true })
        assertFalse(applied)
        assertEquals("Hola perrro", f.editor.text)
        assertEquals(listOf(11 to 11, 6 to 6, 5 to 5), f.editor.regionCalls)
        assertEquals(listOf(6 to 0, 5 to 0), f.editor.deleteCalls)
        assertEquals(listOf("errro", "Hola perrro"), f.editor.commitCalls)
        assertEquals("", f.session.composition)
        assertNull(f.session.unknownWord)
    }

    @Test
    fun extraKnownResultClearsUnknownStateAndUnderlineWhileKeepingPrefix() {
        val f = StylingFixture(addWord = true)
        f.type("deploy")
        assertTrue(f.engine.deliverLatest(unknownMenuResult()))
        assertNotNull(f.session.unknownWord)
        assertEquals(StyledComposition("deploy", true), f.editor.composingTextCalls.last())

        val knownElsewhere = EngineResult(
            prefixes = listOf(SuggestExItem(SuggestionKind.PREFIX, "deploying", 0)),
            known = true,
            complete = true,
        )
        assertTrue(f.engine.replayLast(knownElsewhere))
        assertNull(f.session.unknownWord)
        assertEquals(listOf(SuggestionChip("deploying", SuggestionKind.PREFIX)), f.session.chips)
        assertTrue(f.session.chips.none { it.kind == SuggestionKind.ADD_WORD })
        assertEquals(StyledComposition("deploy", false), f.editor.composingTextCalls.last())
    }

    @Test
    fun attachedSignsAfterInsertChipRemoveItsTrailingSpace() {
        val attached = listOf(
            ",", ".", "?", "!", ";", ":", "\u2026", ")", "]", "}", "\u00bb", "\u201d", "\u2019",
        )
        for (sign in attached) {
            val f = Fixture()
            for (c in "Hola") f.session.commitLetter(c.toString())
            val chip = f.correctionChip()
            assertNotNull("sign=$sign", chip)
            assertEquals("sign=$sign", ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
            assertEquals("sign=$sign", "Hola2 ", f.editor.text)

            val outcome = f.session.commitBoundary(sign)
            assertEquals("sign=$sign", "Hola2$sign", f.editor.text)
            assertEquals("sign=$sign", sign, outcome.committed)
            assertEquals("sign=$sign", "Hola2$sign".length, f.editor.selStart)
            assertEquals("sign=$sign", "Hola2$sign".length, f.editor.selEnd)
        }
    }

    @Test
    fun attachedSignAfterReplaceChipRemovesItsTrailingSpace() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip!!))
        assertEquals("hola2 ", f.editor.text)

        val outcome = f.session.commitBoundary(".")
        assertEquals("hola2.", f.editor.text)
        assertEquals(".", outcome.committed)
        assertEquals("hola2.".length, f.editor.selStart)
        assertEquals("hola2.".length, f.editor.selEnd)
    }

    @Test
    fun attachedSignAfterNextWordChipJoinsPrediction() {
        val f = nextWordHarness()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.NEXT_WORD }
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("que "), f.session.tapChip(chip!!))
        assertEquals("Hola que ", f.editor.text)

        val outcome = f.session.commitBoundary("?")
        assertEquals("Hola que?", f.editor.text)
        assertEquals("?", outcome.committed)
        assertEquals("Hola que?".length, f.editor.selStart)
        assertEquals("Hola que?".length, f.editor.selEnd)
    }

    @Test
    fun attachedSignAfterMultiWordSplitChipKeepsInternalSpace() {
        val f = Fixture()
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "holamundo") {
                EngineResult(splits = listOf(SuggestExItem(SuggestionKind.SPLIT, "hola mundo", 800)))
            } else {
                defaultResult(request)
            }
        }
        for (c in "holamundo") f.session.commitLetter(c.toString())
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.SPLIT }
        assertNotNull(chip)
        assertEquals("hola mundo", chip!!.text)
        assertEquals(ChipApplyOutcome.Inserted("hola mundo "), f.session.tapChip(chip))
        assertEquals("hola mundo ", f.editor.text)

        val outcome = f.session.commitBoundary(".")
        assertEquals("hola mundo.", f.editor.text)
        assertEquals(".", outcome.committed)
        assertEquals("hola mundo.".length, f.editor.selEnd)
    }

    @Test
    fun detachedSignsAfterChipKeepTheirSpace() {
        val detached = listOf(
            "\u00bf", "\u00a1", "(", "[", "{", "\u00ab", "\u201c", "\u2018", "\"", "'", "-",
            "@", "#", "&", "*", "+", "=", "<", ">", "\\", "/", "_", "|", "~", "^", "\u00b0",
            "\u2022", "\u00f7", "\u00d7", "\u221a", "\u03c0", "%", "0", "\u20ac", " ",
        )
        for (sign in detached) {
            val f = Fixture()
            for (c in "Hola") f.session.commitLetter(c.toString())
            val chip = f.correctionChip()
            assertNotNull("sign=$sign", chip)
            assertEquals("sign=$sign", ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

            f.session.commitBoundary(sign)
            assertEquals("sign=$sign", "Hola2 $sign", f.editor.text)
            assertEquals("sign=$sign", "Hola2 $sign".length, f.editor.selEnd)
        }
    }

    @Test
    fun manualSignsWithoutChipKeepCurrentBehavior() {
        val typed = Fixture()
        for (c in "hola") typed.session.commitLetter(c.toString())
        typed.session.commitBoundary(",")
        assertEquals("hola,", typed.editor.text)
        assertEquals("hola,".length, typed.editor.selEnd)

        val spaced = Fixture("hola ", 5)
        spaced.session.commitBoundary(",")
        assertEquals("hola ,", spaced.editor.text)
        assertEquals("hola ,".length, spaced.editor.selEnd)
    }

    @Test
    fun letterAfterAttachedChipSignContinuesAtJoinedCaret() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.session.tapChip(chip!!)
        f.session.commitBoundary(".")
        assertEquals("Hola2.", f.editor.text)

        f.session.commitLetter("x")
        assertEquals("Hola2.x", f.editor.text)
        assertEquals("x", f.session.composition)
        assertEquals("Hola2.x".length, f.editor.selStart)
        assertEquals("Hola2.x".length, f.editor.selEnd)
    }

    @Test
    fun backspaceInvalidatesPendingChipSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.session.tapChip(chip!!)
        assertEquals("Hola2 ", f.editor.text)

        f.session.deleteBackward()
        assertEquals("Hola2", f.editor.text)
        f.session.commitBoundary(" ")
        f.session.commitBoundary(",")
        assertEquals("Hola2 ,", f.editor.text)
    }

    @Test
    fun cursorMovementInvalidatesPendingChipSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.session.tapChip(chip!!)
        assertEquals("Hola2 ", f.editor.text)

        f.session.moveCursor(-1)
        f.session.moveCursor(1)
        assertEquals("Hola2 ".length, f.editor.selEnd)
        f.session.commitBoundary(",")
        assertEquals("Hola2 ,", f.editor.text)
    }

    @Test
    fun selectionInvalidatesPendingChipSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.session.tapChip(chip!!)
        assertEquals("Hola2 ", f.editor.text)

        f.editor.select(2, 4)
        f.session.onUpdateSelection(2, 4, -1, -1)
        f.editor.setCursor(6)
        f.session.onUpdateSelection(6, 6, -1, -1)
        assertEquals("Hola2 ", f.editor.text)
        f.session.commitBoundary(",")
        assertEquals("Hola2 ,", f.editor.text)
    }

    @Test
    fun duplicateSelectionAckKeepsPendingChipSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.session.tapChip(chip!!)
        assertEquals("Hola2 ", f.editor.text)

        assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
        f.session.commitBoundary(",")
        assertEquals("Hola2,", f.editor.text)
    }

    @Test
    fun asyncSelectionEchoAfterInsertChipKeepsAttachedSign() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
        assertEquals("Hola2 ", f.editor.text)
        val requestsAfterChip = f.engine.requests.size
        val tokenAfterChip = f.session.currentToken

        // Host replays the intermediate carets of the chip write after applyChip returned.
        f.session.onUpdateSelection(4, 4, -1, -1)
        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.onUpdateSelection(2, 2, -1, -1)
        assertEquals(requestsAfterChip, f.engine.requests.size)
        assertEquals(tokenAfterChip, f.session.currentToken)
        assertEquals(6, f.session.selStart)
        assertEquals(6, f.session.selEnd)

        val outcome = f.session.commitBoundary(",")
        assertEquals("Hola2,", f.editor.text)
        assertEquals(",", outcome.committed)
    }

    @Test
    fun asyncSelectionEchoAfterReplaceChipKeepsAttachedSign() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip!!))
        assertEquals("hola2 ", f.editor.text)
        val requestsAfterChip = f.engine.requests.size
        val tokenAfterChip = f.session.currentToken

        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(requestsAfterChip, f.engine.requests.size)
        assertEquals(tokenAfterChip, f.session.currentToken)
        assertEquals(6, f.session.selEnd)

        f.session.commitBoundary(".")
        assertEquals("hola2.", f.editor.text)
    }

    @Test
    fun lateAsyncSelectionEchoAfterDuplicateAckStillKeepsAttachedSign() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
        // Order only, no timers: final ack and extra work arrive before the late echo.
        assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
        f.session.syncSelection()
        f.session.requestSuggestions()
        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.onUpdateSelection(3, 3, -1, -1)

        f.session.commitBoundary("?")
        assertEquals("Hola2?", f.editor.text)
    }

    @Test
    fun asyncSelectionEchoAfterPrefixChipKeepsAttachedSign() {
        val f = prefixHarness()
        for (c in "deber") f.session.commitLetter(c.toString())
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.PREFIX }
        assertNotNull(chip)
        assertEquals("deberías", chip!!.text)
        assertEquals(ChipApplyOutcome.Inserted("deberías "), f.session.tapChip(chip))
        assertEquals("deberías ", f.editor.text)

        f.session.onUpdateSelection(6, 6, -1, -1)
        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.commitBoundary(".")
        assertEquals("deberías.", f.editor.text)
    }

    @Test
    fun asyncSelectionEchoAfterNextWordChipKeepsAttachedSign() {
        val f = nextWordHarness()
        val chip = f.session.chips.firstOrNull { it.kind == SuggestionKind.NEXT_WORD }
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("que "), f.session.tapChip(chip!!))
        assertEquals("Hola que ", f.editor.text)

        f.session.onUpdateSelection(5, 5, -1, -1)
        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.commitBoundary("?")
        assertEquals("Hola que?", f.editor.text)
    }

    @Test
    fun realCursorMoveAfterChipClearsPendingSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

        f.editor.setCursor(2)
        assertFalse(f.session.onUpdateSelection(2, 2, -1, -1))
        f.editor.setCursor(6)
        f.session.onUpdateSelection(6, 6, -1, -1)

        f.session.commitBoundary(",")
        assertEquals("Hola2 ,", f.editor.text)
    }

    @Test
    fun rangeSelectionAfterChipClearsPendingSpaceEvenAfterEcho() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

        f.session.onUpdateSelection(0, 0, -1, -1)
        assertEquals(6, f.session.selEnd)
        f.editor.select(2, 4)
        assertFalse(f.session.onUpdateSelection(2, 4, -1, -1))
        f.editor.setCursor(6)
        f.session.onUpdateSelection(6, 6, -1, -1)

        f.session.commitBoundary(",")
        assertEquals("Hola2 ,", f.editor.text)
    }

    @Test
    fun hostTextChangeAfterChipDoesNotAttachSign() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
        assertEquals("Hola2 ", f.editor.text)

        f.editor.text = "Otra cosa "
        f.editor.setCursor(10)
        assertFalse(f.session.onUpdateSelection(10, 10, -1, -1))

        f.session.commitBoundary(",")
        assertEquals("Otra cosa ,", f.editor.text)
    }

    @Test
    fun hostTextChangeWithSameCaretAfterChipDoesNotAttachSign() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))
        assertEquals("Hola2 ", f.editor.text)

        // Same length and caret, different host text: the chip suffix is no longer there.
        f.editor.text = "Adios "
        f.editor.setCursor(6)
        assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))

        f.session.commitBoundary(",")
        assertEquals("Adios ,", f.editor.text)
    }

    @Test
    fun twoSignsAfterChipConsumeOnlyOneSpace() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

        f.session.commitBoundary(".")
        assertEquals("Hola2.", f.editor.text)
        f.session.commitBoundary(".")
        assertEquals("Hola2..", f.editor.text)
    }

    @Test
    fun duplicateAckAndEchoAfterChipKeepPendingSpaceForSign() {
        val f = Fixture()
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.correctionChip()
        assertNotNull(chip)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip!!))

        assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
        assertTrue(f.session.onUpdateSelection(6, 6, -1, -1))
        assertTrue(f.session.onUpdateSelection(0, 0, -1, -1))

        f.session.commitBoundary(",")
        assertEquals("Hola2,", f.editor.text)
    }

    @Test
    fun selectionEchoAfterChipDoesNotTriggerSpuriousRequests() {
        val f = Fixture("hola", 4)
        f.syncAndRequest()
        val chip = f.correctionChip()
        assertNotNull(chip)
        f.engine.autoRespond = false
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip!!))
        val requestsAfterChip = f.engine.requests.size
        val tokenAfterChip = f.session.currentToken

        f.session.onUpdateSelection(0, 0, -1, -1)
        f.session.onUpdateSelection(4, 4, -1, -1)
        assertEquals(requestsAfterChip, f.engine.requests.size)
        assertEquals(tokenAfterChip, f.session.currentToken)

        f.session.commitBoundary(".")
        assertEquals("hola2.", f.editor.text)
    }

    @Test
    fun signWithoutChipKeepsExistingSpaceAndBehavior() {
        val f = Fixture("hola ", 5)
        f.session.commitBoundary(",")
        assertEquals("hola ,", f.editor.text)
        assertEquals("hola ,".length, f.editor.selEnd)
    }

    @Test
    fun chipInsertKeepsSpaceBeforeLetterAndStartsNewComposition() {
        val f = Fixture(addWord = true)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "Hola") {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "Hola2", 900, auto = true)),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        for (c in "Hola") f.session.commitLetter(c.toString())
        val chip = f.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        assertEquals("Hola2", chip.text)
        assertTrue(chip.auto)
        assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip))
        assertEquals("Hola2 ", f.editor.text)
        assertEquals(6, f.session.selEnd)
        f.editor.commitCalls.clear()
        f.editor.commitTextCalls.clear()
        f.editor.composingTextCalls.clear()

        val reqBefore = f.engine.requests.size
        f.session.commitLetter("x")
        assertEquals("Hola2 x", f.editor.text)
        assertEquals("x", f.session.composition)
        assertEquals(7, f.session.selStart)
        assertEquals(7, f.session.selEnd)
        assertEquals(7, f.editor.selStart)
        assertEquals(7, f.editor.selEnd)
        assertEquals(
            SuggestionRequest.ForWord("x", false, "Hola", ""),
            f.engine.requests.drop(reqBefore).single(),
        )
        assertTrue(f.session.chips.isEmpty())
        assertNull(f.session.unknownWord)
        assertTrue(f.editor.commitCalls.isEmpty())
        assertEquals(listOf("x"), f.editor.composingTextCalls.map { it.toString() })
    }

    @Test
    fun chipReplaceKeepsSpaceBeforeLetterAndStartsNewComposition() {
        val f = Fixture("hola", 4)
        f.engine.handle = { request ->
            if (request is SuggestionRequest.ForWord && request.word == "hola") {
                EngineResult(
                    corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "hola2", 900, auto = true)),
                    known = false,
                    complete = true,
                )
            } else {
                defaultResult(request)
            }
        }
        f.syncAndRequest()
        val chip = f.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        assertEquals("hola2", chip.text)
        assertTrue(chip.auto)
        assertEquals(ChipApplyOutcome.Replaced("hola2 "), f.session.tapChip(chip))
        assertEquals("hola2 ", f.editor.text)
        assertEquals(6, f.session.selEnd)
        f.editor.commitCalls.clear()
        f.editor.commitTextCalls.clear()

        val reqBefore = f.engine.requests.size
        f.session.commitLetter("x")
        assertEquals("hola2 x", f.editor.text)
        assertEquals("x", f.session.composition)
        assertEquals(7, f.session.selStart)
        assertEquals(7, f.session.selEnd)
        assertEquals(
            SuggestionRequest.ForWord("x", false, "hola", ""),
            f.engine.requests.drop(reqBefore).single(),
        )
        assertTrue(f.session.chips.isEmpty())
        assertTrue(f.editor.commitCalls.isEmpty())
    }

    @Test
    fun autoChipThenSignAttachesAndIgnoresAutocorrectSetting() {
        fun chipFixture(autoOn: Boolean): Fixture {
            val f = Fixture(addWord = true)
            f.session.autocorrectEnabled = autoOn
            f.engine.handle = { request ->
                if (request is SuggestionRequest.ForWord && request.word == "Hola") {
                    EngineResult(
                        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "Hola2", 900, auto = true)),
                        known = false,
                        complete = true,
                    )
                } else {
                    defaultResult(request)
                }
            }
            for (c in "Hola") f.session.commitLetter(c.toString())
            val chip = f.session.chips.first { it.kind == SuggestionKind.CORRECTION }
            assertTrue(chip.auto)
            assertEquals(ChipApplyOutcome.Inserted("Hola2 "), f.session.tapChip(chip))
            f.editor.commitTextCalls.clear()
            f.editor.commitCalls.clear()
            return f
        }
        for (autoOn in listOf(false, true)) {
            for (sign in listOf(",", ".")) {
                val f = chipFixture(autoOn)
                val label = "autoOn=$autoOn sign=$sign"
                assertEquals(label, BoundaryOutcome(sign, "", false), f.session.commitBoundary(sign))
                assertEquals(label, "Hola2$sign", f.editor.text)
                assertEquals(label, 6, f.session.selEnd)
                assertEquals(label, listOf(sign), f.editor.commitCalls)
                val payload = f.editor.commitTextCalls.single()
                assertTrue(label, payload is String)
                assertEquals(label, sign, payload.toString())
                assertNull(label, f.session.unknownWord)
                assertFalse(label, f.session.isMarkedUnknownWord("Hola2"))
                f.editor.commitTextCalls.clear()
                f.editor.commitCalls.clear()
                assertEquals(label, BoundaryOutcome(sign, "", false), f.session.commitBoundary(sign))
                assertEquals(label, "Hola2$sign$sign", f.editor.text)
            }
            val f = chipFixture(autoOn)
            f.session.commitBoundary(",")
            f.session.commitBoundary(".")
            assertEquals("autoOn=$autoOn", "Hola2,.", f.editor.text)
        }
    }

    @Test
    fun manualUnknownWordBoundaryFollowsAutocorrectSettingAndCachedAutoFlag() {
        fun perrroFixture(autoOn: Boolean): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.session.autocorrectEnabled = autoOn
            f.type("perrro")
            assertTrue(
                f.engine.deliverLatest(
                    EngineResult(
                        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, "perro", 900, auto = true)),
                        known = false,
                        complete = true,
                    ),
                ),
            )
            assertEquals("perrro", f.session.composition)
            assertEquals(listOf("perro", "perrro"), f.session.chips.map { it.text })
            assertTrue(f.session.chips.first().auto)
            assertEquals("perrro", f.session.unknownWord?.word)
            assertEquals(
                listOf(WordMenuItemKind.ADD_WORD, WordMenuItemKind.CORRECTION, WordMenuItemKind.DISMISS),
                f.session.wordMenu.map { it.kind },
            )
            assertEquals(StyledComposition("perrro", true), f.styledCalls().last())
            return f
        }
        for (sign in listOf(",", ".")) {
            val off = perrroFixture(false)
            off.editor.commitTextCalls.clear()
            assertEquals(BoundaryOutcome("perrro$sign", "perrro", false), off.session.commitBoundary(sign))
            assertEquals("perrro$sign", off.editor.text)
            assertEquals(
                StyledComposition("perrro$sign", true, 6),
                off.editor.commitTextCalls.single(),
            )
            assertTrue(off.session.isMarkedUnknownWord("perrro"))
            assertFalse(off.session.isMarkedUnknownWord("perro"))
            assertEquals("", off.session.composition)
            assertTrue(off.session.chips.isEmpty())
            assertNull(off.session.unknownWord)
            assertTrue(off.session.wordMenu.isEmpty())

            val on = perrroFixture(true)
            on.editor.commitTextCalls.clear()
            assertEquals(BoundaryOutcome("perro$sign", "perro", false), on.session.commitBoundary(sign))
            assertEquals("perro$sign", on.editor.text)
            val payload = on.editor.commitTextCalls.single()
            assertTrue(payload is String)
            assertEquals("perro$sign", payload.toString())
            assertFalse(on.session.isMarkedUnknownWord("perrro"))
            assertFalse(on.session.isMarkedUnknownWord("perro"))
            assertEquals("", on.session.composition)
            assertTrue(on.session.chips.isEmpty())
            assertNull(on.session.unknownWord)
            assertTrue(on.session.wordMenu.isEmpty())
        }
    }

    @Test
    fun knownWordBoundaryWithPunctuationStaysPlainWithoutMark() {
        for (autoOn in listOf(false, true)) {
            for (sign in listOf(",", ".")) {
                val f = StylingFixture(addWord = true)
                f.session.autocorrectEnabled = autoOn
                f.type("hola")
                assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
                assertTrue(f.session.chips.isEmpty())
                assertNull(f.session.unknownWord)
                assertFalse(f.styledCalls().any { it.underline })
                f.editor.commitTextCalls.clear()
                assertEquals(BoundaryOutcome("hola$sign", "hola", false), f.session.commitBoundary(sign))
                assertEquals("hola$sign", f.editor.text)
                val payload = f.editor.commitTextCalls.single()
                assertTrue(payload is String)
                assertEquals("hola$sign", payload.toString())
                assertFalse(f.session.isMarkedUnknownWord("hola"))
                assertTrue(f.session.chips.isEmpty())
                assertNull(f.session.unknownWord)
                assertFalse(f.styledCalls().any { it.underline })
            }
        }
    }

    @Test
    fun continuedUnknownWordBoundaryAppliesOnlyCachedAutoCorrectionWhenEnabled() {
        fun holamFixture(autoOn: Boolean, correction: SuggestExItem): StylingFixture {
            val f = StylingFixture(addWord = true)
            f.session.autocorrectEnabled = autoOn
            f.type("hola")
            assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
            assertEquals("hola", f.session.composition)
            assertTrue(f.session.chips.isEmpty())
            assertFalse(f.styledCalls().any { it.underline })
            f.session.commitLetter("m")
            assertEquals(SuggestionRequest.ForWord("holam", true), f.engine.requests.last())
            assertEquals("holam", f.session.composition)
            assertTrue(f.session.chips.isEmpty())
            assertNull(f.session.unknownWord)
            assertFalse(f.styledCalls().last().underline)
            assertEquals("holam", f.styledCalls().last().value)
            assertTrue(
                f.engine.deliverLatest(
                    EngineResult(corrections = listOf(correction), known = false, complete = true),
                ),
            )
            assertEquals("holam", f.session.unknownWord?.word)
            assertEquals(StyledComposition("holam", true), f.styledCalls().last())
            return f
        }
        val autoTrue = SuggestExItem(SuggestionKind.CORRECTION, "hola", 900, auto = true)
        val autoFalse = SuggestExItem(SuggestionKind.CORRECTION, "hogar", 900, auto = false)

        for (sign in listOf(" ", ",", ".")) {
            val f = holamFixture(true, autoTrue)
            assertEquals(listOf("hola", "holam"), f.session.chips.map { it.text })
            assertTrue(f.session.chips.first().auto)
            f.editor.commitTextCalls.clear()
            val outcome = f.session.commitBoundary(sign)
            assertEquals(BoundaryOutcome("hola$sign", "hola", false), outcome)
            assertEquals("hola$sign", f.editor.text)
            val payload = f.editor.commitTextCalls.single()
            assertTrue(payload is String)
            assertEquals("hola$sign", payload.toString())
            assertFalse(f.session.isMarkedUnknownWord("holam"))
            assertFalse(f.session.isMarkedUnknownWord("hola"))
        }
        for (sign in listOf(" ", ",", ".")) {
            val f = holamFixture(false, autoTrue)
            assertEquals(listOf("hola", "holam"), f.session.chips.map { it.text })
            f.editor.commitTextCalls.clear()
            val outcome = f.session.commitBoundary(sign)
            assertEquals(BoundaryOutcome("holam$sign", "holam", false), outcome)
            assertEquals("holam$sign", f.editor.text)
            assertEquals(
                StyledComposition("holam$sign", true, 5),
                f.editor.commitTextCalls.single(),
            )
            assertTrue(f.session.isMarkedUnknownWord("holam"))
        }
        for (sign in listOf(" ", ",", ".")) {
            val f = holamFixture(true, autoFalse)
            assertEquals(listOf("hogar", "holam"), f.session.chips.map { it.text })
            assertFalse(f.session.chips.first().auto)
            f.editor.commitTextCalls.clear()
            val outcome = f.session.commitBoundary(sign)
            assertEquals(BoundaryOutcome("holam$sign", "holam", false), outcome)
            assertEquals("holam$sign", f.editor.text)
            assertEquals(
                StyledComposition("holam$sign", true, 5),
                f.editor.commitTextCalls.single(),
            )
            assertTrue(f.session.isMarkedUnknownWord("holam"))
        }

        val tap = holamFixture(true, autoFalse)
        val chip = tap.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        assertEquals(ChipApplyOutcome.Inserted("hogar "), tap.session.tapChip(chip))
        assertEquals("hogar ", tap.editor.text)
        tap.editor.commitTextCalls.clear()
        assertEquals(BoundaryOutcome(",", "", false), tap.session.commitBoundary(","))
        assertEquals("hogar,", tap.editor.text)
        val payload = tap.editor.commitTextCalls.single()
        assertTrue(payload is String)
        assertEquals(",", payload.toString())
    }

    @Test
    fun incompleteUnknownWordResultOffersAddWordWithoutMarkOrUnderline() {
        for (autoOn in listOf(false, true)) {
            for (sign in listOf(" ", ",")) {
                val f = StylingFixture(addWord = true)
                f.session.autocorrectEnabled = autoOn
                f.type("hola")
                assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
                f.session.commitLetter("m")
                assertTrue(f.engine.deliverLatest(EngineResult(known = false, complete = false)))
                assertEquals("holam", f.session.composition)
                assertEquals(listOf("holam"), f.session.chips.map { it.text })
                assertEquals(SuggestionKind.ADD_WORD, f.session.chips.single().kind)
                assertNull(f.session.unknownWord)
                assertTrue(f.session.wordMenu.isEmpty())
                assertFalse(f.styledCalls().any { it.underline })
                f.editor.commitTextCalls.clear()
                f.editor.commitCalls.clear()
                val outcome = f.session.commitBoundary(sign)
                assertEquals(BoundaryOutcome("holam$sign", "holam", false), outcome)
                assertEquals("holam$sign", f.editor.text)
                assertEquals(listOf("holam$sign"), f.editor.commitCalls)
                val payload = f.editor.commitTextCalls.single()
                assertTrue(payload is String)
                assertEquals("holam$sign", payload.toString())
                assertFalse(f.session.isMarkedUnknownWord("holam"))
                assertTrue(f.session.chips.isEmpty())
                assertNull(f.session.unknownWord)
            }
        }
    }

    @Test
    fun scriptedContinuationMatrixAcrossKnownAndUnknownLetters() {
        val letters = listOf('s', 'z', 'x', 'c', 'v', 'b', 'n', 'm')
        for (letter in letters) {
            val word = "hola$letter"
            val known = letter == 's'
            val result = if (known) {
                EngineResult(known = true, complete = true)
            } else {
                EngineResult(known = false, complete = true)
            }
            for (autoOn in listOf(false, true)) {
                val f = StylingFixture(addWord = true)
                f.session.autocorrectEnabled = autoOn
                f.type("hola")
                assertTrue(f.engine.deliverLatest(EngineResult(known = true, complete = true)))
                assertEquals("hola", f.session.composition)
                assertTrue(f.session.chips.isEmpty())
                assertFalse(f.styledCalls().any { it.underline })
                f.session.commitLetter(letter.toString())
                assertEquals(word, f.session.composition)
                assertEquals(
                    "request $word",
                    SuggestionRequest.ForWord(word, true, "", ""),
                    f.engine.requests.last(),
                )
                assertTrue("in-flight $word", f.session.chips.isEmpty())
                assertNull("in-flight $word", f.session.unknownWord)
                assertEquals(StyledComposition(word, false), f.styledCalls().last())
                assertTrue(f.engine.deliverLatest(result))
                if (known) {
                    assertEquals(word, f.session.composition)
                    assertTrue("known $word", f.session.chips.isEmpty())
                    assertNull("known $word", f.session.unknownWord)
                    assertTrue("known $word", f.session.wordMenu.isEmpty())
                    assertFalse("known $word", f.styledCalls().any { it.underline })
                } else {
                    assertEquals(word, f.session.composition)
                    assertEquals(word, f.session.unknownWord?.word)
                    assertEquals(listOf(word), f.session.chips.map { it.text })
                    assertEquals(SuggestionKind.ADD_WORD, f.session.chips.single().kind)
                    assertEquals(
                        listOf(WordMenuItemKind.ADD_WORD, WordMenuItemKind.DISMISS),
                        f.session.wordMenu.map { it.kind },
                    )
                    assertEquals(StyledComposition(word, true), f.styledCalls().last())
                }
                for (sign in listOf(" ", ",", ".")) {
                    val b = StylingFixture(addWord = true)
                    b.session.autocorrectEnabled = autoOn
                    b.type("hola")
                    assertTrue(b.engine.deliverLatest(EngineResult(known = true, complete = true)))
                    b.session.commitLetter(letter.toString())
                    assertTrue(b.engine.deliverLatest(result))
                    b.editor.commitTextCalls.clear()
                    b.editor.commitCalls.clear()
                    val outcome = b.session.commitBoundary(sign)
                    val label = "$word autoOn=$autoOn sign=$sign"
                    assertEquals(label, BoundaryOutcome("$word$sign", word, false), outcome)
                    assertEquals(label, "$word$sign", b.editor.text)
                    assertEquals(label, listOf("$word$sign"), b.editor.commitCalls)
                    val payload = b.editor.commitTextCalls.single()
                    if (known) {
                        assertTrue(label, payload is String)
                        assertEquals(label, "$word$sign", payload.toString())
                        assertFalse(label, b.session.isMarkedUnknownWord(word))
                        assertFalse(label, b.styledCalls().any { it.underline })
                    } else {
                        assertEquals(
                            label,
                            StyledComposition("$word$sign", true, word.length),
                            payload,
                        )
                        assertTrue(label, b.session.isMarkedUnknownWord(word))
                    }
                    assertEquals(label, "", b.session.composition)
                    assertTrue(label, b.session.chips.isEmpty())
                    assertNull(label, b.session.unknownWord)
                }
            }
        }
    }

    @Test
    fun markedUnknownContinuationKeepsUnderlineUntilKnownResult() {
        val f = StylingFixture(addWord = true)
        f.type("hola")
        assertTrue(f.engine.deliverLatest(EngineResult(known = false, complete = true)))
        assertEquals("hola", f.session.unknownWord?.word)
        assertEquals(StyledComposition("hola", true), f.styledCalls().last())
        f.session.commitLetter("m")
        assertEquals("holam", f.session.composition)
        assertEquals("hola", f.session.unknownWord?.word)
        assertEquals(StyledComposition("holam", true), f.styledCalls().last())
        assertTrue(f.engine.deliverLatest(EngineResult(known = false, complete = true)))
        assertEquals("holam", f.session.unknownWord?.word)
        assertEquals(StyledComposition("holam", true), f.styledCalls().last())
        assertTrue(f.engine.replayLast(EngineResult(known = true, complete = true)))
        assertNull(f.session.unknownWord)
        assertTrue(f.session.chips.isEmpty())
        assertEquals(StyledComposition("holam", false), f.styledCalls().last())
    }

    @Test
    fun markedHolamClearsOnSelectionAndFieldReset() {
        run {
            val f = StylingFixture(addWord = true)
            f.type("holam")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals("holam", f.session.unknownWord?.word)
            f.editor.select(0, 3)
            assertFalse(f.session.onUpdateSelection(0, 3, -1, -1))
            assertEquals("", f.session.composition)
            assertTrue(f.session.chips.isEmpty())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
        }
        run {
            val f = StylingFixture(addWord = true)
            f.type("holam")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            f.session.resetField(EditorFlags())
            assertEquals("", f.session.composition)
            assertTrue(f.session.chips.isEmpty())
            assertNull(f.session.unknownWord)
            assertTrue(f.session.wordMenu.isEmpty())
            assertFalse(f.session.isMarkedUnknownWord("holam"))
        }
        run {
            val f = StylingFixture(addWord = true)
            f.type("holam")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(BoundaryOutcome("holam ", "holam", false), f.session.commitBoundary(" "))
            assertTrue(f.session.isMarkedUnknownWord("holam"))
            f.editor.select(0, 5)
            assertFalse(f.session.onUpdateSelection(0, 5, -1, -1))
            assertFalse(f.session.isMarkedUnknownWord("holam"))
        }
        run {
            val f = StylingFixture(addWord = true)
            f.type("holam")
            assertTrue(f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(BoundaryOutcome("holam ", "holam", false), f.session.commitBoundary(" "))
            assertTrue(f.session.isMarkedUnknownWord("holam"))
            f.session.resetField(EditorFlags())
            assertFalse(f.session.isMarkedUnknownWord("holam"))
        }
    }

    @Test
    fun gatedHolamNeverRequestsMarksOrUnderlinesAcrossBoundary() {
        val suppressed = listOf(
            "settingOff" to StylingFixture(addWord = true, suggestionsSettingFlag = false),
            "noSuggestions" to StylingFixture(flags = EditorFlags(noSuggestions = true)),
            "password" to StylingFixture(flags = EditorFlags.from(0, 0x81)),
            "restricted" to StylingFixture(flags = EditorFlags.from(0, 0x21)),
            "suggestionsOff" to StylingFixture(suggestionsEnabledFlag = false),
        )
        for ((name, f) in suppressed) {
            f.type("holam")
            assertTrue(name, f.engine.requests.isEmpty())
            assertFalse(name, f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(name, "holam", f.session.composition)
            assertTrue(name, f.session.chips.isEmpty())
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertFalse(name, f.styledCalls().any { it.underline })
            f.editor.commitTextCalls.clear()
            assertEquals(name, BoundaryOutcome("holam,", "holam", false), f.session.commitBoundary(","))
            val payload = f.editor.commitTextCalls.single()
            assertTrue(name, payload is String)
            assertEquals(name, "holam,", payload.toString())
            assertFalse(name, f.session.isMarkedUnknownWord("holam"))
            assertEquals(name, "holam,", f.editor.text)
        }
        val allowedButUnmarked = listOf(
            "noPersonalizedLearning" to StylingFixture(flags = EditorFlags(noPersonalizedLearning = true)),
            "addWordOff" to StylingFixture(addWord = false),
        )
        for ((name, f) in allowedButUnmarked) {
            f.type("holam")
            assertTrue(name, f.engine.requests.isNotEmpty())
            assertTrue(name, f.engine.deliverLatest(unknownMenuResult()))
            assertEquals(name, "holam", f.session.composition)
            assertEquals(name, listOf("cor1", "cor2", "cor3"), f.session.chips.map { it.text })
            assertTrue(name, f.session.chips.all { it.kind == SuggestionKind.CORRECTION })
            assertNull(name, f.session.unknownWord)
            assertTrue(name, f.session.wordMenu.isEmpty())
            assertFalse(name, f.styledCalls().any { it.underline })
            f.editor.commitTextCalls.clear()
            assertEquals(name, BoundaryOutcome("holam,", "holam", false), f.session.commitBoundary(","))
            val payload = f.editor.commitTextCalls.single()
            assertTrue(name, payload is String)
            assertEquals(name, "holam,", payload.toString())
            assertFalse(name, f.session.isMarkedUnknownWord("holam"))
            assertEquals(name, "holam,", f.editor.text)
        }
    }
}
