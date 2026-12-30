package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

// K31a: counts every Editor callback per action so the typing/backspace read budget,
// callback fast paths and burst behavior stay pinned across trace modes.
private class CountEditor(initialText: String = "", initialCursor: Int = initialText.length) : Editor {
    var text: String = initialText
    var selStart: Int = initialCursor.coerceIn(0, initialText.length)
    var selEnd: Int = selStart
    var composingStart: Int = -1
    var composingEnd: Int = -1
    var extractedNull: Boolean = false
    var beforeNull: Boolean = false
    var afterNull: Boolean = false
    var commitResult: Boolean = true
    var setComposingResult: Boolean = true
    var setComposingRegionResult: Boolean = true
    var deleteResult: Boolean = true
    var textBeforeCalls: Int = 0
    var textAfterCalls: Int = 0
    var selectedTextCalls: Int = 0
    var extractedCalls: Int = 0
    var sctCalls: Int = 0
    var scrCalls: Int = 0
    var fctCalls: Int = 0
    var commitCalls: Int = 0
    var dstCalls: Int = 0
    var setSelectionCalls: Int = 0
    var dpadCalls: Int = 0
    var deleteKeyCalls: Int = 0
    val beforeLengths = mutableListOf<Int>()
    val afterLengths = mutableListOf<Int>()

    fun total(): Int = textBeforeCalls + textAfterCalls + selectedTextCalls + extractedCalls +
        sctCalls + scrCalls + fctCalls + commitCalls + dstCalls + setSelectionCalls +
        dpadCalls + deleteKeyCalls

    fun writes(): Int = sctCalls + scrCalls + fctCalls + commitCalls + dstCalls +
        setSelectionCalls + deleteKeyCalls

    fun resetCounters() {
        textBeforeCalls = 0
        textAfterCalls = 0
        selectedTextCalls = 0
        extractedCalls = 0
        sctCalls = 0
        scrCalls = 0
        fctCalls = 0
        commitCalls = 0
        dstCalls = 0
        setSelectionCalls = 0
        dpadCalls = 0
        deleteKeyCalls = 0
        beforeLengths.clear()
        afterLengths.clear()
    }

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
        beforeLengths.add(length)
        if (beforeNull) return null
        val boundary = rangeStart()
        val start = maxOf(0, boundary - length.coerceAtLeast(0))
        return text.substring(start, boundary)
    }

    override fun textAfterCursor(length: Int): String? {
        textAfterCalls++
        afterLengths.add(length)
        if (afterNull) return null
        val boundary = rangeEnd()
        val end = minOf(text.length, boundary + length.coerceAtLeast(0))
        return text.substring(boundary, end)
    }

    override fun selectedText(): String? {
        selectedTextCalls++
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
        sctCalls++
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
        scrCalls++
        if (!setComposingRegionResult) return false
        if (start < 0 || end < start || end > text.length) return false
        composingStart = start
        composingEnd = end
        return true
    }

    override fun finishComposingText(): Boolean {
        fctCalls++
        composingStart = -1
        composingEnd = -1
        return true
    }

    override fun commitText(text: CharSequence): Boolean {
        val plain = text.toString()
        commitCalls++
        if (!commitResult) return false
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
        dstCalls++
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
        return true
    }

    override fun setSelection(start: Int, end: Int): Boolean {
        setSelectionCalls++
        if (start < 0 || end < 0 || start > text.length || end > text.length) return false
        selStart = start
        selEnd = end
        return true
    }

    override fun sendDpad(steps: Int) {
        dpadCalls++
        if (steps == 0) return
        var cursor = selStart.coerceIn(0, text.length)
        val direction = if (steps > 0) 1 else -1
        for (i in 0 until abs(steps)) cursor = (cursor + direction).coerceIn(0, text.length)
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

private fun defaultCountResult(request: SuggestionRequest): EngineResult = when (request) {
    is SuggestionRequest.ForWord -> EngineResult(
        corrections = listOf(SuggestExItem(SuggestionKind.CORRECTION, request.word + "2", 900)),
    )
    is SuggestionRequest.ForNextWord -> EngineResult(nextWords = listOf(NextWord("sig")))
    SuggestionRequest.None -> EngineResult()
}

private fun unknownCountResult(): EngineResult = EngineResult(
    corrections = listOf(
        SuggestExItem(SuggestionKind.CORRECTION, "cor1", 90),
        SuggestExItem(SuggestionKind.CORRECTION, "cor2", 80),
        SuggestExItem(SuggestionKind.CORRECTION, "cor3", 70),
        SuggestExItem(SuggestionKind.CORRECTION, "cor4", 60),
    ),
    known = false,
    complete = true,
)

private class CountEngine : SuggestionEngine {
    override var ready: Boolean = true
    val requests = mutableListOf<SuggestionRequest>()
    var autoRespond: Boolean = true
    var handle: (SuggestionRequest) -> EngineResult = { request -> defaultCountResult(request) }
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

    fun replayLast(result: EngineResult): Boolean {
        val entry = lastDelivered ?: return false
        entry.second(entry.first, result)
        return true
    }
}

private class CountSession(
    text: String = "",
    cursor: Int = text.length,
    suggestionsSetting: () -> Boolean = { true },
    allowAddWord: Boolean = false,
) {
    val editor = CountEditor(text, cursor)
    val engine = CountEngine()
    var renderCount: Int = 0
    val session = EditorSession(
        editor = editor,
        engineProvider = { engine },
        suggestionsSetting = suggestionsSetting,
        allowAddWord = { allowAddWord },
        onChipsChanged = { renderCount++ },
    ).apply {
        resetField(EditorFlags())
        autocorrectEnabled = false
        suggestionsEnabled = true
    }

    fun type(value: String) {
        for (c in value) session.commitLetter(c.toString())
    }

    fun notifyHost() {
        session.onUpdateSelection(
            editor.selStart,
            editor.selEnd,
            editor.composingStart,
            editor.composingEnd,
        )
    }
}

private class Scenario(
    val session: CountSession,
    val events: List<EditorTraceEvent>,
    val beforeLengths: List<Int>,
    val afterLengths: List<Int>,
) {
    val editor: CountEditor get() = session.editor
    val calls: Int get() = editor.total()
    val writes: Int get() = editor.writes()
    val requests: Int get() = session.engine.requests.size
    val renders: Int get() = session.renderCount
    val maxReads: Int
        get() = beforeLengths.count { it == TraceRecorder.MAX_BEFORE_SCALARS } +
            afterLengths.count { it == TraceRecorder.MAX_AFTER_SCALARS }
}

private fun scenario(
    mode: String,
    text: String = "",
    cursor: Int = text.length,
    setup: (CountSession) -> Unit = {},
    action: (CountSession) -> Unit,
): Scenario {
    val f = CountSession(text, cursor)
    val events = mutableListOf<EditorTraceEvent>()
    if (mode == "ON") f.session.traceSink = { events.add(it) }
    setup(f)
    f.editor.resetCounters()
    f.engine.requests.clear()
    f.renderCount = 0
    events.clear()
    action(f)
    return Scenario(f, events.toList(), f.editor.beforeLengths.toList(), f.editor.afterLengths.toList())
}

private fun chipState(f: CountSession, snapshot: TraceTextSnapshot): TraceState =
    TraceStateBuilder.build(
        editor = f.editor,
        session = f.session,
        pack = null,
        engine = null,
        autocorrect = false,
        suggestions = true,
        rules = null,
        snapshot = snapshot,
    )

class K31ReadCacheTest {

    @Test
    fun confirmedLetterAndBackspaceStayWithinThreeEditorCallsOffAndOn() {
        val results = mutableMapOf<String, Scenario>()
        for (mode in listOf("OFF", "ON")) {
            val letter = scenario(
                mode,
                "Por ",
                5,
                {
                    it.type("c")
                    it.notifyHost()
                },
                { it.session.commitLetter("u") },
            )
            assertEquals("letter calls $mode", 3, letter.calls)
            assertEquals("letter ext $mode", 0, letter.editor.extractedCalls)
            assertEquals("letter writes $mode", 1, letter.writes)
            assertEquals("letter tb $mode", 1, letter.editor.textBeforeCalls)
            assertEquals("letter ta $mode", 1, letter.editor.textAfterCalls)
            assertEquals("letter requests $mode", 1, letter.requests)
            results["letter_$mode"] = letter

            val composedDelete = scenario(
                mode,
                "Por ",
                5,
                {
                    it.type("cuerto")
                    it.notifyHost()
                },
                { it.session.deleteBackward() },
            )
            assertEquals("backspace calls $mode", 3, composedDelete.calls)
            assertEquals("backspace ext $mode", 0, composedDelete.editor.extractedCalls)
            assertEquals("backspace writes $mode", 1, composedDelete.writes)
            assertEquals("backspace tb $mode", 1, composedDelete.editor.textBeforeCalls)
            assertEquals("backspace ta $mode", 1, composedDelete.editor.textAfterCalls)
            results["backspace_$mode"] = composedDelete

            val plainDelete = scenario(
                mode,
                "hola",
                4,
                {
                    it.session.deleteBackward()
                    it.notifyHost()
                },
                { it.session.deleteBackward() },
            )
            assertEquals("plain calls $mode", 3, plainDelete.calls)
            assertEquals("plain ext $mode", 0, plainDelete.editor.extractedCalls)
            assertEquals("plain writes $mode", 1, plainDelete.writes)
            assertEquals("plain tb $mode", 1, plainDelete.editor.textBeforeCalls)
            assertEquals("plain ta $mode", 1, plainDelete.editor.textAfterCalls)
            results["plain_$mode"] = plainDelete
        }
        for (prefix in listOf("letter", "backspace", "plain")) {
            assertEquals(
                results["${prefix}_OFF"]!!.calls,
                results["${prefix}_ON"]!!.calls,
            )
            assertEquals(0, results["${prefix}_OFF"]!!.maxReads)
            assertEquals(2, results["${prefix}_ON"]!!.maxReads)
            assertTrue(results["${prefix}_OFF"]!!.events.isEmpty())
        }
        assertEquals(
            TraceTextSnapshot("Por cu", ""),
            results["letter_ON"]!!.events.single { it.action == TraceAction.LETTER }.textSnapshot,
        )
        assertEquals(
            TraceTextSnapshot("Por cuert", ""),
            results["backspace_ON"]!!.events.single { it.action == TraceAction.BACKSPACE }.textSnapshot,
        )
    }

    @Test
    fun coldOrUnknownLetterAndBackspaceStayWithinFourEditorCallsWithOneReconcileExt() {
        for (mode in listOf("OFF", "ON")) {
            val coldLetter = scenario(
                mode,
                "Por ",
                5,
                { it.type("c") },
                { it.session.commitLetter("u") },
            )
            assertEquals("cold letter calls $mode", 4, coldLetter.calls)
            assertEquals("cold letter ext $mode", 1, coldLetter.editor.extractedCalls)
            assertEquals(1, coldLetter.writes)
            assertEquals(1, coldLetter.editor.textBeforeCalls)
            assertEquals(1, coldLetter.editor.textAfterCalls)

            val coldDelete = scenario(mode, "Por ", 5, { it.type("cuerto") }, {
                it.session.deleteBackward()
            })
            assertEquals("cold delete calls $mode", 4, coldDelete.calls)
            assertEquals("cold delete ext $mode", 1, coldDelete.editor.extractedCalls)
            assertEquals(1, coldDelete.writes)
            assertEquals(1, coldDelete.editor.textBeforeCalls)
            assertEquals(1, coldDelete.editor.textAfterCalls)

            val coldPlain = scenario(mode, "hola", 4, {}, { it.session.deleteBackward() })
            assertEquals("cold plain calls $mode", 4, coldPlain.calls)
            assertEquals("cold plain ext $mode", 1, coldPlain.editor.extractedCalls)
            assertEquals(1, coldPlain.writes)
            assertEquals(1, coldPlain.editor.textBeforeCalls)
            assertEquals(1, coldPlain.editor.textAfterCalls)
        }
    }

    @Test
    fun syncSelectionReadsExtractedOnlyWhenSelectionIsNotConfirmed() {
        val cold = CountSession("hola", 4)
        cold.session.syncSelection()
        cold.session.requestSuggestions()
        cold.editor.resetCounters()
        assertTrue(cold.session.syncSelection())
        assertEquals(1, cold.editor.extractedCalls)
        assertEquals(1, cold.editor.total())

        val confirmed = CountSession("hola", 4)
        confirmed.session.deleteBackward()
        confirmed.notifyHost()
        confirmed.editor.resetCounters()
        assertTrue(confirmed.session.syncSelection())
        assertEquals(0, confirmed.editor.extractedCalls)
        assertEquals(0, confirmed.editor.total())
    }

    @Test
    fun ackAndDuplicateCallbacksCostNoEditorCallsRequestsOrRenders() {
        for (mode in listOf("OFF", "ON")) {
            val ack = scenario(
                mode,
                "Por ",
                5,
                { it.type("cuerto") },
                { it.notifyHost() },
            )
            assertEquals("ack calls $mode", 0, ack.calls)
            assertEquals("ack ext $mode", 0, ack.editor.extractedCalls)
            assertEquals("ack requests $mode", 0, ack.requests)
            assertEquals("ack renders $mode", 0, ack.renders)
            assertTrue(ack.beforeLengths.isEmpty())
            assertTrue(ack.afterLengths.isEmpty())
            if (mode == "OFF") {
                assertTrue(ack.events.isEmpty())
            } else {
                val event = ack.events.single()
                assertEquals(TraceAction.SELECTION, event.action)
                assertEquals(TraceTextSnapshot("Por cuerto", ""), event.textSnapshot)
            }

            val duplicate = scenario(
                mode,
                "Por ",
                5,
                {
                    it.type("cuerto")
                    it.notifyHost()
                },
                { it.notifyHost() },
            )
            assertEquals("duplicate calls $mode", 0, duplicate.calls)
            assertEquals("duplicate requests $mode", 0, duplicate.requests)
            assertEquals("duplicate renders $mode", 0, duplicate.renders)
            assertTrue(duplicate.beforeLengths.isEmpty())
            assertTrue(duplicate.afterLengths.isEmpty())
            assertTrue(duplicate.events.isEmpty())
        }
    }

    @Test
    fun realSelectionCallbacksShareOneReadPairAndReconcileOnlyOnce() {
        for (mode in listOf("OFF", "ON")) {
            val range = scenario(mode, "hola", 4, {}, {
                it.session.onUpdateSelection(1, 3, -1, -1)
            })
            assertEquals("range calls $mode", 2, range.calls)
            assertEquals(0, range.editor.extractedCalls)
            assertEquals(1, range.editor.textBeforeCalls)
            assertEquals(1, range.editor.textAfterCalls)
            assertEquals(0, range.requests)
            assertEquals(1, range.renders)
            if (mode == "ON") {
                val event = range.events.single { it.action == TraceAction.SELECTION }
                assertEquals("range", event.kind)
                assertEquals(TraceTextSnapshot("hola", ""), event.textSnapshot)
                assertEquals(2, range.maxReads)
            } else {
                assertEquals(0, range.maxReads)
                assertTrue(range.events.isEmpty())
            }

            val mismatch = scenario(
                mode,
                "Por ",
                5,
                { it.type("cuerto") },
                { it.session.onUpdateSelection(3, 3, -1, -1) },
            )
            assertEquals("stale callback keeps composition", "cuerto", mismatch.session.session.composition)
            assertEquals(10, mismatch.session.session.selEnd)
            assertEquals("mismatch calls $mode", 3, mismatch.calls)
            assertEquals(1, mismatch.editor.extractedCalls)
            assertEquals(1, mismatch.editor.textBeforeCalls)
            assertEquals(1, mismatch.editor.textAfterCalls)
            assertEquals(0, mismatch.requests)
            assertEquals(0, mismatch.renders)
            if (mode == "ON") {
                val event = mismatch.events.single { it.action == TraceAction.SELECTION }
                assertEquals(TraceTextSnapshot("Por cuerto", ""), event.textSnapshot)
            }

            val reset = scenario(
                mode,
                "Por ",
                5,
                { it.type("cuerto") },
                {
                    it.editor.setCursor(3)
                    it.session.onUpdateSelection(3, 3, -1, -1)
                },
            )
            assertEquals("reset clears composition $mode", "", reset.session.session.composition)
            assertEquals(1, reset.editor.extractedCalls)
            assertEquals(1, reset.editor.fctCalls)
            // The strict-reset path writes finishComposingText, invalidating the shared
            // prefetch pair; the post-write request reads one refreshed pair.
            assertEquals(2, reset.editor.textBeforeCalls)
            assertEquals(2, reset.editor.textAfterCalls)
            if (mode == "OFF") {
                assertTrue(reset.events.isEmpty())
            } else {
                val selection = reset.events.first { it.action == TraceAction.SELECTION }
                assertNotNull(selection.textSnapshot)
                assertTrue(
                    reset.events.any { it.action == TraceAction.HOST && it.op == "reset_composition" },
                )
                assertTrue(
                    reset.events.filter {
                        it.action == TraceAction.HOST || it.action == TraceAction.RESULT
                    }.all { it.textSnapshot == null },
                )
            }
        }
    }

    @Test
    fun burstOfTenInterleavedDeletesStaysWithinBudgetAndMatchesAcrossTraceModes() {
        val results = mutableMapOf<String, Scenario>()
        for (mode in listOf("OFF", "ON")) {
            val confirmed = scenario(
                mode,
                "Por ",
                5,
                {
                    it.type("abcdefghij")
                    it.notifyHost()
                },
                { f ->
                    repeat(10) {
                        f.session.deleteBackward()
                        f.notifyHost()
                    }
                },
            )
            assertEquals("interleaved confirmed calls $mode", 30, confirmed.calls)
            assertEquals("interleaved confirmed ext $mode", 0, confirmed.editor.extractedCalls)
            assertEquals(10, confirmed.writes)
            assertEquals(10, confirmed.editor.textBeforeCalls)
            assertEquals(10, confirmed.editor.textAfterCalls)
            assertEquals("no duplicate request from acks $mode", 10, confirmed.requests)
            assertEquals(20, confirmed.renders)
            results["interleaved_confirmed_$mode"] = confirmed
            if (mode == "ON") {
                assertEquals(30, confirmed.events.size)
                assertEquals(20, confirmed.events.count { it.textSnapshot != null })
                assertEquals(
                    10,
                    confirmed.events.count {
                        it.action == TraceAction.BACKSPACE && it.textSnapshot != null
                    },
                )
                assertEquals(
                    10,
                    confirmed.events.count {
                        it.action == TraceAction.SELECTION && it.textSnapshot != null
                    },
                )
                assertEquals(
                    10,
                    confirmed.events.count {
                        it.action == TraceAction.RESULT && it.textSnapshot == null
                    },
                )
            } else {
                assertTrue(confirmed.events.isEmpty())
            }

            val cold = scenario(
                mode,
                "Por ",
                5,
                { it.type("abcdefghij") },
                { f ->
                    repeat(10) {
                        f.session.deleteBackward()
                        f.notifyHost()
                    }
                },
            )
            results["interleaved_cold_$mode"] = cold
            assertEquals(31, cold.calls)
            assertEquals(1, cold.editor.extractedCalls)
            assertEquals("interleaved cold requests $mode", 10, cold.requests)
        }
        for (name in listOf("interleaved_confirmed", "interleaved_cold")) {
            val off = results["${name}_OFF"]!!
            val on = results["${name}_ON"]!!
            assertEquals("$name calls OFF/ON", off.calls, on.calls)
            assertEquals(off.editor.writes(), on.editor.writes())
            assertEquals(off.requests, on.requests)
            assertEquals(0, off.maxReads)
            assertTrue(on.maxReads > 0)
        }
    }

    @Test
    fun delayedCallbacksAddNoReconcileExtAndAckAfterBurstIsFree() {
        val summaries = mutableMapOf<String, Pair<Int, Int>>()
        val coldTotals = mutableMapOf<String, Int>()
        for (mode in listOf("OFF", "ON")) {
            val f = CountSession("Por ", 5)
            val events = mutableListOf<EditorTraceEvent>()
            if (mode == "ON") f.session.traceSink = { events.add(it) }
            f.type("abcdefghij")
            f.notifyHost()
            f.editor.resetCounters()
            f.engine.requests.clear()
            f.renderCount = 0
            events.clear()
            val pending = mutableListOf<Pair<Int, Int>>()
            repeat(10) {
                f.session.deleteBackward()
                pending.add(f.editor.selStart to f.editor.selEnd)
            }
            val callsAfterDeletes = f.editor.total()
            val extAfterDeletes = f.editor.extractedCalls
            assertEquals("warm burst keeps three calls per delete $mode", 30, callsAfterDeletes)
            assertEquals("warm burst has no reconcile ext $mode", 0, extAfterDeletes)
            for ((start, end) in pending) {
                f.session.onUpdateSelection(start, end, -1, -1)
            }
            val extDuringCallbacks = f.editor.extractedCalls - extAfterDeletes
            assertEquals("delayed callback ext $mode", 0, extDuringCallbacks)
            summaries[mode] = callsAfterDeletes to (f.editor.total() - callsAfterDeletes)

            // A host that never acked a write cannot grant own-write trust: the burst
            // keeps the safe EXT resync per delete, and the late callbacks add none.
            val cold = CountSession("Por ", 5)
            cold.type("abcdefghij")
            cold.editor.resetCounters()
            val coldPending = mutableListOf<Pair<Int, Int>>()
            repeat(10) {
                cold.session.deleteBackward()
                coldPending.add(cold.editor.selStart to cold.editor.selEnd)
            }
            val coldExt = cold.editor.extractedCalls
            for ((start, end) in coldPending) {
                cold.session.onUpdateSelection(start, end, -1, -1)
            }
            assertEquals("unconfirmed burst ext $mode", 10, coldExt)
            assertEquals("unconfirmed callback ext $mode", 0, cold.editor.extractedCalls - coldExt)
            coldTotals[mode] = cold.editor.total()

            val ack = CountSession("Por ", 5)
            val ackEvents = mutableListOf<EditorTraceEvent>()
            if (mode == "ON") ack.session.traceSink = { ackEvents.add(it) }
            ack.type("abcdefghij")
            ack.notifyHost()
            repeat(10) { ack.session.deleteBackward() }
            ack.editor.resetCounters()
            ack.engine.requests.clear()
            ack.renderCount = 0
            ackEvents.clear()
            ack.notifyHost()
            assertEquals("ack after burst calls $mode", 0, ack.editor.total())
            assertEquals("ack after burst requests $mode", 0, ack.engine.requests.size)
            assertEquals("ack after burst renders $mode", 0, ack.renderCount)
            if (mode == "OFF") {
                assertTrue(ackEvents.isEmpty())
            } else {
                val event = ackEvents.single()
                assertEquals(TraceAction.SELECTION, event.action)
                assertEquals(TraceTextSnapshot("Por ", ""), event.textSnapshot)
            }
        }
        val offTotal = summaries["OFF"]!!.first + summaries["OFF"]!!.second
        val onTotal = summaries["ON"]!!.first + summaries["ON"]!!.second
        assertEquals(offTotal, onTotal)
        assertEquals(coldTotals["OFF"], coldTotals["ON"])
    }

    @Test
    fun startStateBuilderWithEmptySnapshotIsReadFree() {
        val f = CountSession("hola", 4)
        f.session.syncSelection()
        f.session.requestSuggestions()
        f.editor.resetCounters()
        val state = TraceStateBuilder.build(
            editor = f.editor,
            session = f.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
            snapshot = TraceTextSnapshot("", ""),
        )
        assertEquals(0, f.editor.total())
        assertEquals(0, f.editor.textBeforeCalls)
        assertEquals(0, f.editor.textAfterCalls)
        assertEquals("", state.textBefore)
        assertEquals("", state.textAfter)
    }

    @Test
    fun traceOffNeverReadsSnapshotLengths() {
        val f = scenario("OFF", "Por ", 5, {}, { it.session.commitLetter("a") })
        assertTrue(f.events.isEmpty())
        assertEquals(0, f.maxReads)
        assertTrue(f.beforeLengths.none { it == TraceRecorder.MAX_BEFORE_SCALARS })
        assertTrue(f.afterLengths.none { it == TraceRecorder.MAX_AFTER_SCALARS })
    }

    @Test
    fun cachedTextBeforeCursorServesAutoCapitalizeWithoutEditorReads() {
        val f = CountSession("hola", 4)
        assertNull(f.session.cachedTextBeforeCursor(64))
        f.session.syncSelection()
        f.session.requestSuggestions()
        f.editor.resetCounters()
        assertEquals("hola", f.session.cachedTextBeforeCursor(64))
        assertEquals(0, f.editor.total())
        f.editor.setCursor(2)
        assertTrue(f.session.syncSelection())
        assertNull(f.session.cachedTextBeforeCursor(64))
    }

    @Test
    fun applyAutoCapitalizeOnlyReportsStateChanges() {
        val controller = KeyboardController()
        assertTrue(controller.applyAutoCapitalize(true))
        assertEquals(ShiftState.ONCE, controller.shift)
        assertTrue(controller.autoShift)
        assertFalse(controller.applyAutoCapitalize(true))
        assertTrue(controller.applyAutoCapitalize(false))
        assertEquals(ShiftState.OFF, controller.shift)
        assertFalse(controller.autoShift)
        assertFalse(controller.applyAutoCapitalize(false))
    }

    @Test
    fun unconfirmedExternalCacheDoesNotLeakIntoNextAction() {
        val f = CountSession("hola", 4)
        f.session.syncSelection()
        f.session.requestSuggestions()
        // Host text changes silently with the same selection after an unconfirmed read.
        f.editor.text = "casa"
        f.editor.setCursor(4)
        f.editor.resetCounters()
        f.session.commitLetter("s")
        assertEquals("casas", f.editor.text)
        assertEquals("casas", f.session.composition)
    }

    @Test
    fun noSuggestionsAndDisabledSuggestionsCallbacksStayReadFree() {
        for (suggestionsSettingOn in listOf(true, false)) {
            // The service wires settings.suggestions through suggestionsSetting; mirror
            // that for the suggestions-off case instead of only the local flag.
            val f = CountSession("Por ", 5, suggestionsSetting = { suggestionsSettingOn })
            if (suggestionsSettingOn) {
                f.session.resetField(EditorFlags(noSuggestions = true))
            }
            f.session.commitLetter("c")
            f.editor.resetCounters()
            f.engine.requests.clear()
            f.renderCount = 0
            val args = arrayOf(
                f.editor.selStart,
                f.editor.selEnd,
                f.editor.composingStart,
                f.editor.composingEnd,
            )
            assertTrue(
                "ack callback is a no-op (suggestionsSettingOn=$suggestionsSettingOn)",
                f.session.onUpdateSelection(args[0] as Int, args[1] as Int, args[2] as Int, args[3] as Int),
            )
            assertEquals(0, f.editor.total())
            assertEquals(0, f.engine.requests.size)
            assertEquals(0, f.renderCount)
            assertNull(f.session.cachedTextBeforeCursor(64))
            assertTrue(
                "duplicate callback is a no-op (suggestionsSettingOn=$suggestionsSettingOn)",
                f.session.onUpdateSelection(args[0] as Int, args[1] as Int, args[2] as Int, args[3] as Int),
            )
            assertEquals(0, f.editor.total())
            assertEquals(0, f.engine.requests.size)
            assertEquals(0, f.renderCount)
            assertFalse(f.session.onUpdateSelection(1, 1, -1, -1))
        }
    }

    @Test
    fun directHostWriteInvalidatesCacheBeforeNextRequestAndAutoCap() {
        val f = CountSession("Por ", 5)
        f.type("hola")
        f.notifyHost()
        assertEquals("Por hola", f.session.cachedTextBeforeCursor(64))
        assertEquals("hola", f.session.onEnter())
        // The service commits the pending word and the newline fallback outside wrappers.
        f.editor.commitText("hola")
        f.session.noteDirectHostWrite()
        assertNull(f.session.cachedTextBeforeCursor(64))
        assertTrue(f.session.selStart < 0 && f.session.selEnd < 0)
        f.editor.commitText("\n")
        f.session.noteDirectHostWrite()
        assertNull(f.session.cachedTextBeforeCursor(64))
        f.editor.resetCounters()
        f.session.requestSuggestions()
        assertEquals("Por hola\n", f.session.cachedTextBeforeCursor(64))
        assertEquals("Por hola\n", f.editor.text)
        assertEquals(9, f.session.selEnd)
    }

    @Test
    fun chipTraceSnapshotKeepsContextForReplaceInsertAndNextWord() {
        val prefix = "Esto es una frase bastante larga con "
        val long = CountSession(prefix + "hola", (prefix + "hola").length)
        long.session.syncSelection()
        long.session.requestSuggestions()
        val correction = long.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        val longEvents = mutableListOf<EditorTraceEvent>()
        long.session.traceSink = { longEvents.add(it) }
        assertTrue(long.session.tapChip(correction) is ChipApplyOutcome.Replaced)
        val longChipSnap = longEvents.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals(prefix + "hola", longChipSnap.before)
        assertEquals("", longChipSnap.after)
        val longState = TraceStateBuilder.build(
            editor = long.editor,
            session = long.session,
            pack = null,
            engine = null,
            autocorrect = false,
            suggestions = true,
            rules = null,
            snapshot = longChipSnap,
        )
        assertEquals("hola", longState.word)
        val longActions = longEvents.map { it.action }
        assertTrue(longActions.indexOf(TraceAction.CHIP) < longActions.indexOf(TraceAction.HOST))
        assertTrue(longActions.indexOf(TraceAction.HOST) < longActions.indexOf(TraceAction.RESULT))
        assertTrue(longActions.indexOf(TraceAction.RESULT) < longActions.indexOf(TraceAction.COMMIT))
        val longCommitSnap = longEvents.first { it.action == TraceAction.COMMIT }.textSnapshot!!
        assertEquals(longChipSnap.after, longCommitSnap.after)
        assertEquals(prefix + "hola2 ", longCommitSnap.before)

        // Mid-sentence with trailing text: the chip snapshot keeps the text after the caret.
        val mid = CountSession("Esto hola y mas texto largo", 9)
        mid.session.syncSelection()
        mid.session.requestSuggestions()
        val midChip = mid.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        val midEvents = mutableListOf<EditorTraceEvent>()
        mid.session.traceSink = { midEvents.add(it) }
        assertTrue(mid.session.tapChip(midChip) is ChipApplyOutcome.Replaced)
        val midSnap = midEvents.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertTrue(midSnap.before.endsWith("hola"))
        assertEquals(" y mas texto largo", midSnap.after)
        assertEquals(
            "hola",
            TraceStateBuilder.build(
                editor = mid.editor,
                session = mid.session,
                pack = null,
                engine = null,
                autocorrect = false,
                suggestions = true,
                rules = null,
                snapshot = midSnap,
            ).word,
        )

        // NEXT_WORD insert on committed text with a trailing space keeps previous context.
        val next = CountSession("hola ", 5)
        next.session.syncSelection()
        next.session.requestSuggestions()
        val nextChip = next.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
        val nextEvents = mutableListOf<EditorTraceEvent>()
        next.session.traceSink = { nextEvents.add(it) }
        assertTrue(next.session.tapChip(nextChip) is ChipApplyOutcome.Inserted)
        val nextSnap = nextEvents.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("hola ", nextSnap.before)
        val nextCommitSnap = nextEvents.first { it.action == TraceAction.COMMIT }.textSnapshot!!
        assertEquals("hola sig ", nextCommitSnap.before)
        assertEquals(nextSnap.after, nextCommitSnap.after)

        // NEXT_WORD with trailing text after the caret keeps the suffix in the snapshot.
        val trail = CountSession("hola  y mas texto", 5)
        trail.session.syncSelection()
        trail.session.requestSuggestions()
        val trailChip = trail.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
        val trailEvents = mutableListOf<EditorTraceEvent>()
        trail.session.traceSink = { trailEvents.add(it) }
        assertTrue(trail.session.tapChip(trailChip) is ChipApplyOutcome.Inserted)
        val trailSnap = trailEvents.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("hola ", trailSnap.before)
        assertEquals(" y mas texto", trailSnap.after)

        // Start of document (active composition): snapshot keeps the full typed word.
        val start = CountSession()
        start.type("hola")
        val startChip = start.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        val startEvents = mutableListOf<EditorTraceEvent>()
        start.session.traceSink = { startEvents.add(it) }
        assertTrue(start.session.tapChip(startChip) is ChipApplyOutcome.Inserted)
        val startSnap = startEvents.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("hola", startSnap.before)
        assertEquals("", startSnap.after)

        // OFF and ON keep the same editor call count; tracing only raises read lengths.
        fun chipCalls(traceOn: Boolean, text: String, cursor: Int): Int {
            val f = CountSession(text, cursor)
            f.session.syncSelection()
            f.session.requestSuggestions()
            val chip = f.session.chips.first {
                it.kind == SuggestionKind.CORRECTION || it.kind == SuggestionKind.NEXT_WORD
            }
            if (traceOn) f.session.traceSink = { }
            f.editor.resetCounters()
            f.session.tapChip(chip)
            return f.editor.total()
        }
        assertTrue(chipCalls(false, "hola", 4) > 0)
        assertEquals(chipCalls(false, "hola", 4), chipCalls(true, "hola", 4))
        assertEquals(chipCalls(false, "hola ", 5), chipCalls(true, "hola ", 5))
        assertEquals(
            chipCalls(false, prefix + "hola", (prefix + "hola").length),
            chipCalls(true, prefix + "hola", (prefix + "hola").length),
        )
    }

    @Test
    fun chipIgnoreSnapshotKeepsLiveBeforeAcrossPaths() {
        // NEXT_WORD chip requested on "hola " and ignored as mid-word after a silent host edit.
        val mid = CountSession("hola ", 5)
        mid.session.syncSelection()
        mid.session.requestSuggestions()
        val midChip = mid.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
        mid.editor.text = "hola x"
        val midEvents = mutableListOf<EditorTraceEvent>()
        mid.session.traceSink = { midEvents.add(it) }
        assertTrue(mid.session.tapChip(midChip) is ChipApplyOutcome.Ignored)
        val midChipEvent = midEvents.first { it.action == TraceAction.CHIP }
        val midSnap = midChipEvent.textSnapshot!!
        assertEquals("hola ", midSnap.before)
        assertEquals("x", midSnap.after)
        val midState = chipState(mid, midSnap)
        assertEquals("hola ", midState.textBefore)
        assertEquals("", midState.word)
        assertEquals(1, midEvents.count { it.action == TraceAction.CHIP })
        val midHost = midEvents.first { it.action == TraceAction.HOST }
        assertNull(midHost.textSnapshot)
        assertEquals("Ignore", midHost.decision)
        assertTrue(midEvents.indexOf(midChipEvent) < midEvents.indexOf(midHost))
        assertFalse(midEvents.any { it.action == TraceAction.COMMIT })

        // NEXT_WORD chip ignored because a selection appeared while it was still current.
        val sel = CountSession("hola ", 5)
        sel.session.syncSelection()
        sel.session.requestSuggestions()
        val selChip = sel.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
        sel.editor.select(0, 2)
        val selEvents = mutableListOf<EditorTraceEvent>()
        sel.session.traceSink = { selEvents.add(it) }
        assertTrue(sel.session.tapChip(selChip) is ChipApplyOutcome.Ignored)
        val selChipEvent = selEvents.first { it.action == TraceAction.CHIP }
        val selSnap = selChipEvent.textSnapshot!!
        assertEquals("hola ", selSnap.before)
        assertEquals("la ", selSnap.after)
        val selState = chipState(sel, selSnap)
        assertEquals("hola ", selState.textBefore)
        assertEquals("", selState.word)
        assertEquals(1, selEvents.count { it.action == TraceAction.CHIP })
        val selHost = selEvents.first { it.action == TraceAction.HOST }
        assertNull(selHost.textSnapshot)
        assertEquals("Ignore", selHost.decision)
        assertTrue(selEvents.indexOf(selChipEvent) < selEvents.indexOf(selHost))
        assertFalse(selEvents.any { it.action == TraceAction.COMMIT })

        // CORRECTION on a long sentence ignored because a selection appeared.
        val prefix = "Esto es una frase bastante larga con "
        val longText = prefix + "hola"
        val corr = CountSession(longText, longText.length)
        corr.session.syncSelection()
        corr.session.requestSuggestions()
        val corrChip = corr.session.chips.first { it.kind == SuggestionKind.CORRECTION }
        corr.editor.select(0, 2)
        val corrEvents = mutableListOf<EditorTraceEvent>()
        corr.session.traceSink = { corrEvents.add(it) }
        assertTrue(corr.session.tapChip(corrChip) is ChipApplyOutcome.Ignored)
        val corrChipEvent = corrEvents.first { it.action == TraceAction.CHIP }
        val corrSnap = corrChipEvent.textSnapshot!!
        assertEquals(longText, corrSnap.before)
        assertEquals(longText.substring(2), corrSnap.after)
        val corrState = chipState(corr, corrSnap)
        assertEquals(longText, corrState.textBefore)
        assertEquals("hola", corrState.word)
        assertEquals(1, corrEvents.count { it.action == TraceAction.CHIP })
        val corrHost = corrEvents.first { it.action == TraceAction.HOST }
        assertNull(corrHost.textSnapshot)
        assertEquals("Ignore", corrHost.decision)
        assertTrue(corrEvents.indexOf(corrChipEvent) < corrEvents.indexOf(corrHost))
        assertFalse(corrEvents.any { it.action == TraceAction.COMMIT })

        // Ignored chips keep OFF/ON call parity; OFF never asks for trace-length reads.
        fun ignoreRun(
            traceOn: Boolean,
            text: String,
            cursor: Int,
            kind: SuggestionKind,
            mutate: (CountSession) -> Unit,
        ): CountSession {
            val f = CountSession(text, cursor)
            f.session.syncSelection()
            f.session.requestSuggestions()
            val chip = f.session.chips.first { it.kind == kind }
            mutate(f)
            if (traceOn) f.session.traceSink = { }
            f.editor.resetCounters()
            assertTrue(f.session.tapChip(chip) is ChipApplyOutcome.Ignored)
            return f
        }
        fun parity(
            text: String,
            cursor: Int,
            kind: SuggestionKind,
            mutate: (CountSession) -> Unit,
        ) {
            val off = ignoreRun(false, text, cursor, kind, mutate)
            val on = ignoreRun(true, text, cursor, kind, mutate)
            assertTrue(off.editor.total() > 0)
            assertEquals(off.editor.total(), on.editor.total())
            assertTrue(off.editor.beforeLengths.none { it == TraceRecorder.MAX_BEFORE_SCALARS })
            assertTrue(off.editor.afterLengths.none { it == TraceRecorder.MAX_AFTER_SCALARS })
        }
        parity("hola ", 5, SuggestionKind.NEXT_WORD) { it.editor.text = "hola x" }
        parity("hola ", 5, SuggestionKind.NEXT_WORD) { it.editor.select(0, 2) }
        parity(longText, longText.length, SuggestionKind.CORRECTION) { it.editor.select(0, 2) }
    }

    @Test
    fun chipIgnoreSnapshotRebuildsCaretContextAcrossSelectionEdges() {
        fun ignoreAfterSelection(
            traceOn: Boolean,
            text: String,
            caret: Int,
            selectionStart: Int,
            selectionEnd: Int,
            afterNull: Boolean = false,
        ): Pair<CountSession, List<EditorTraceEvent>> {
            val f = CountSession("hola ", 5)
            f.session.syncSelection()
            f.session.requestSuggestions()
            val chip = f.session.chips.first { it.kind == SuggestionKind.NEXT_WORD }
            f.editor.text = text
            f.editor.setCursor(caret)
            assertTrue(f.session.syncSelection())
            f.editor.select(selectionStart, selectionEnd)
            val events = mutableListOf<EditorTraceEvent>()
            if (traceOn) f.session.traceSink = { events.add(it) }
            f.editor.afterNull = afterNull
            f.editor.resetCounters()
            assertTrue(f.session.tapChip(chip) is ChipApplyOutcome.Ignored)
            return f to events
        }

        // Selection ahead of the caret: before must end at the caret, never keep the
        // text between the caret and the selection start.
        val ahead = ignoreAfterSelection(true, "abcdef", 2, 4, 6)
        val aheadSnap = ahead.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("ab", aheadSnap.before)
        assertEquals("", aheadSnap.after)
        assertFalse(aheadSnap.before.contains("c"))
        assertEquals("ab", chipState(ahead.first, aheadSnap).textBefore)

        // Moderately far selection still rebuilds the exact text before the caret.
        val near = ignoreAfterSelection(true, "ab" + "c".repeat(500) + "tail", 2, 502, 504)
        val nearSnap = near.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("ab", nearSnap.before)
        assertEquals("il", nearSnap.after)

        // Gap larger than MAX_AFTER after the selection range reaches the caret.
        val doc = "a".repeat(150) + "hola" + "b".repeat(100)
        val gap = ignoreAfterSelection(true, doc, 154, 0, 2)
        val gapSnap = gap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertTrue(gapSnap.before.endsWith("hola"))
        assertEquals(doc.substring(0, 154), gapSnap.before)
        assertTrue(gapSnap.before.length <= TraceRecorder.MAX_BEFORE_SCALARS)
        assertEquals(
            doc.substring(2, 2 + TraceRecorder.MAX_AFTER_SCALARS),
            gapSnap.after,
        )
        val gapState = chipState(gap.first, gapSnap)
        assertTrue(gapState.word.endsWith("hola"))
        assertEquals(doc.substring(0, 154), gapState.textBefore)
        val spaced = "a".repeat(150) + " hola" + "b".repeat(100)
        val spacedGap = ignoreAfterSelection(true, spaced, 155, 0, 2)
        val spacedSnap = spacedGap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals(spaced.substring(0, 155), spacedSnap.before)
        assertEquals("hola", chipState(spacedGap.first, spacedSnap).word)

        // Huge gap before the caret exceeds the bounded scan: no post-caret text leaks.
        val far = "ab" + "c".repeat(6000)
        val farGap = ignoreAfterSelection(true, far, 2, 5000, 5002)
        val farSnap = farGap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertTrue(farSnap.before.isEmpty())
        assertEquals(64, farSnap.after.length)
        assertTrue(farSnap.after.all { it == 'c' })

        // Gap after the selection larger than the bounded scan still covers the caret
        // when the host returns the full gap.
        val wide = "ab" + "c".repeat(5000) + "hola" + "z".repeat(1000)
        val wideCaret = 2 + 5000 + 4
        val wideGap = ignoreAfterSelection(true, wide, wideCaret, 0, 2)
        val wideSnap = wideGap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        val wideExpected = wide.substring(0, wideCaret).takeLast(TraceRecorder.MAX_BEFORE_SCALARS)
        assertEquals(wideExpected, wideSnap.before)
        assertTrue(wideSnap.before.endsWith("hola"))
        assertEquals(TraceRecorder.MAX_BEFORE_SCALARS, wideSnap.before.length)
        assertEquals(
            wide.substring(2, 2 + TraceRecorder.MAX_AFTER_SCALARS),
            wideSnap.after,
        )
        val wideState = chipState(wideGap.first, wideSnap)
        assertEquals(wideExpected, wideState.textBefore)
        assertTrue(wideState.word.endsWith("hola"))
        val wideOnReads = wideGap.first.editor.beforeLengths + wideGap.first.editor.afterLengths
        assertTrue(wideOnReads.any { it == 5004 })
        assertTrue(wideOnReads.maxOrNull()!! <= 16384)
        assertTrue(wideOnReads.none { it >= 1_000_000 })

        // Same 5004-char gap with a separator before the word parses as "hola".
        val wideSpaced = "ab" + "c".repeat(5000) + " hola" + "z".repeat(1000)
        val wideSpacedCaret = 2 + 5000 + 1 + 4
        val wideSpacedGap = ignoreAfterSelection(true, wideSpaced, wideSpacedCaret, 0, 2)
        val wideSpacedSnap =
            wideSpacedGap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals(
            wideSpaced.substring(0, wideSpacedCaret).takeLast(TraceRecorder.MAX_BEFORE_SCALARS),
            wideSpacedSnap.before,
        )
        assertEquals("hola", chipState(wideSpacedGap.first, wideSpacedSnap).word)

        // Gap after the selection beyond SELECTION_GAP_SCAN: the bounded read cannot
        // reach the caret, so the prefix degrades to empty instead of stale text.
        val beyondText = "ab" + "c".repeat(20000) + "hola" + "z".repeat(100)
        val beyondCaret = 2 + 20000 + 4
        val beyondGap = ignoreAfterSelection(true, beyondText, beyondCaret, 0, 2)
        val beyondSnap = beyondGap.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("", beyondSnap.before)
        assertEquals(64, beyondSnap.after.length)
        assertTrue(beyondSnap.after.all { it == 'c' })
        val beyondState = chipState(beyondGap.first, beyondSnap)
        assertEquals("", beyondState.textBefore)
        assertEquals("", beyondState.word)
        val beyondOnReads =
            beyondGap.first.editor.beforeLengths + beyondGap.first.editor.afterLengths
        assertTrue(beyondOnReads.maxOrNull()!! <= 16384)
        assertTrue(beyondOnReads.none { it >= 1_000_000 })

        // A null after read cannot cover the gap: the prefix degrades to empty.
        val noAfterText = "ab" + "c".repeat(20) + "hola" + "z".repeat(10)
        val noAfterCaret = 2 + 20 + 4
        val noAfter = ignoreAfterSelection(
            true,
            noAfterText,
            noAfterCaret,
            0,
            2,
            afterNull = true,
        )
        val noAfterSnap = noAfter.second.first { it.action == TraceAction.CHIP }.textSnapshot!!
        assertEquals("", noAfterSnap.before)
        assertEquals("", noAfterSnap.after)
        val noAfterState = chipState(noAfter.first, noAfterSnap)
        assertEquals("", noAfterState.textBefore)
        assertEquals("", noAfterState.word)

        // OFF/ON call parity and no trace-length reads while tracing is off.
        fun parity(
            text: String,
            caret: Int,
            selectionStart: Int,
            selectionEnd: Int,
            afterNull: Boolean = false,
        ) {
            val off = ignoreAfterSelection(false, text, caret, selectionStart, selectionEnd, afterNull)
            val on = ignoreAfterSelection(true, text, caret, selectionStart, selectionEnd, afterNull)
            assertTrue(off.first.editor.total() > 0)
            assertEquals(off.first.editor.total(), on.first.editor.total())
            assertTrue(
                off.first.editor.beforeLengths.none { it == TraceRecorder.MAX_BEFORE_SCALARS },
            )
            assertTrue(
                off.first.editor.afterLengths.none { it == TraceRecorder.MAX_AFTER_SCALARS },
            )
            val offReads = off.first.editor.beforeLengths + off.first.editor.afterLengths
            assertTrue(offReads.none { it >= 1_000_000 })
            val onReads = on.first.editor.beforeLengths + on.first.editor.afterLengths
            assertTrue(onReads.none { it >= 1_000_000 })
            assertTrue(
                (on.first.editor.afterLengths.maxOrNull() ?: 0) <= 16384,
            )
        }
        parity("abcdef", 2, 4, 6)
        parity(doc, 154, 0, 2)
        parity(far, 2, 5000, 5002)
        parity(wide, wideCaret, 0, 2)
        parity(beyondText, beyondCaret, 0, 2)
        parity(noAfterText, noAfterCaret, 0, 2, afterNull = true)
    }

    @Test
    fun hostWithoutCallbacksAndNullExtractStaysSafe() {
        val f = CountSession("hola", 4)
        assertTrue(f.session.syncSelection())
        f.editor.extractedNull = true
        f.editor.beforeNull = true
        assertFalse(f.session.syncSelection())
        assertEquals(-1, f.session.selStart)
        assertEquals(-1, f.session.selEnd)
        f.editor.extractedNull = false
        f.editor.beforeNull = false
        assertTrue(f.session.syncSelection())
        f.session.commitLetter("s")
        assertEquals("holas", f.editor.text)
        // A stale late callback must not crash or double-apply text.
        f.session.onUpdateSelection(2, 2, -1, -1)
        assertEquals("holas", f.editor.text)
    }

    @Test
    fun longFieldWithValidExtractUsesOffsetsWithoutTextReads() {
        val text = "x".repeat(6000) + "hola"
        val f = CountSession(text, text.length)
        f.editor.resetCounters()
        assertTrue(f.session.syncSelection())
        assertEquals(text.length, f.session.selStart)
        assertEquals(text.length, f.session.selEnd)
        assertEquals(1, f.editor.extractedCalls)
        assertTrue(f.editor.beforeLengths.isEmpty())
        assertTrue(f.editor.afterLengths.isEmpty())

        // Host ignoring the hints still returns full-document offsets, including a range.
        f.editor.select(5000, 5004)
        f.editor.resetCounters()
        assertTrue(f.session.syncSelection())
        assertEquals(5000, f.session.selStart)
        assertEquals(5004, f.session.selEnd)
        assertEquals(1, f.editor.extractedCalls)
        assertTrue(f.editor.beforeLengths.isEmpty())
        assertTrue(f.editor.afterLengths.isEmpty())
    }

    @Test
    fun nullExtractOnLongFieldLeavesUnknownSelectionWithinBoundedReads() {
        val text = "x".repeat(6000) + "hola"
        val f = CountSession(text, text.length)
        f.editor.extractedNull = true
        f.editor.resetCounters()
        assertFalse(f.session.syncSelection())
        assertEquals(-1, f.session.selStart)
        assertEquals(-1, f.session.selEnd)
        val reads = f.editor.beforeLengths + f.editor.afterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096)
        assertTrue(reads.none { it >= 1_000_000 })
        assertEquals(0, f.editor.writes())
    }

    @Test
    fun nullExtractOnShortFieldKeepsBoundedFallbackSelection() {
        val f = CountSession("hola", 4)
        f.editor.extractedNull = true
        f.editor.resetCounters()
        assertTrue(f.session.syncSelection())
        assertEquals(4, f.session.selStart)
        assertEquals(4, f.session.selEnd)
        assertEquals(1, f.editor.extractedCalls)
        val reads = f.editor.beforeLengths + f.editor.afterLengths
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.maxOrNull()!! <= 4096)
        assertTrue(reads.none { it >= 1_000_000 })
    }

    @Test
    fun identicalUnderlinedPresentationAndDedupedRequestsStayReadFreeAcrossTraceModes() {
        fun setup(f: CountSession) {
            f.engine.autoRespond = false
            f.type("Xkopr")
            assertTrue(f.engine.deliverLatest(unknownCountResult()))
            f.notifyHost()
        }
        fun unknownScenario(
            mode: String,
            action: (CountSession) -> Unit,
        ): Scenario {
            val f = CountSession(allowAddWord = true)
            val events = mutableListOf<EditorTraceEvent>()
            if (mode == "ON") f.session.traceSink = { events.add(it) }
            setup(f)
            f.editor.resetCounters()
            f.engine.requests.clear()
            f.renderCount = 0
            events.clear()
            action(f)
            return Scenario(
                f,
                events.toList(),
                f.editor.beforeLengths.toList(),
                f.editor.afterLengths.toList(),
            )
        }

        val replay = mutableMapOf<String, Scenario>()
        val transition = mutableMapOf<String, Scenario>()
        val deduped = mutableMapOf<String, Scenario>()
        for (mode in listOf("OFF", "ON")) {
            replay[mode] = unknownScenario(mode) { f ->
                assertTrue(f.engine.replayLast(unknownCountResult()))
            }
            assertEquals("replay calls $mode", 0, replay[mode]!!.calls)
            assertEquals("replay writes $mode", 0, replay[mode]!!.writes)
            assertEquals("replay requests $mode", 0, replay[mode]!!.requests)
            // The duplicate callback belongs to an already finished request: no RESULT retrace.
            assertTrue("replay events $mode", replay[mode]!!.events.isEmpty())

            transition[mode] = unknownScenario(mode) { f ->
                assertTrue(f.engine.replayLast(EngineResult(known = true, complete = true)))
            }
            assertEquals("transition reads $mode", 1, transition[mode]!!.editor.textBeforeCalls)
            assertEquals("transition sct $mode", 1, transition[mode]!!.editor.sctCalls)
            assertEquals("transition writes $mode", 1, transition[mode]!!.writes)
            assertEquals("transition requests $mode", 0, transition[mode]!!.requests)
            if (mode == "ON") {
                val host = transition[mode]!!.events.single()
                assertEquals(TraceAction.HOST, host.action)
                assertEquals("sync_composition", host.op)
                assertEquals(true, host.hostOk)
                assertTrue(host.failed.isEmpty())
                assertNull(host.textSnapshot)
            } else {
                assertTrue(transition[mode]!!.events.isEmpty())
            }

            deduped[mode] = unknownScenario(mode) { f ->
                f.session.requestSuggestions()
            }
            assertEquals("dedupe writes $mode", 0, deduped[mode]!!.writes)
            assertEquals("dedupe sct $mode", 0, deduped[mode]!!.editor.sctCalls)
            assertEquals("dedupe requests $mode", 0, deduped[mode]!!.requests)
        }
        val groups = mapOf("replay" to replay, "transition" to transition, "deduped" to deduped)
        for ((name, group) in groups) {
            val off = group.getValue("OFF")
            val on = group.getValue("ON")
            assertEquals("$name before reads OFF/ON", off.editor.textBeforeCalls, on.editor.textBeforeCalls)
            assertEquals("$name after reads OFF/ON", off.editor.textAfterCalls, on.editor.textAfterCalls)
            assertEquals("$name calls OFF/ON", off.calls, on.calls)
            assertEquals("$name writes OFF/ON", off.writes, on.writes)
        }
    }
}
