package primigenum.blood.keyboard

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

// JVM latency bench for the app prediction pipeline: the real EditorSession and the
// real BloodEngine over an in-memory BloodBackend that models core cost with a
// nanosecond spin-wait. Constants come from the T4e core bench on the host: ES
// suggest_ex_ctx ~1.2 ms per ForWord, next_words ~0.25 ms per ForNextWord and a
// replay setup of 12-29 ms for 156 user words + 2720 learning rows (10 us and 5 us
// per call here). Pack init is modeled as 12 ms since the core bench did not isolate
// it. The test thread plays the main looper: postToMain enqueues runnables and the
// driver drains the queue after each key, mirroring TecladoBloodService's
// onChipsChanged render (visibleStripSlots + WordMenuInteraction.normalizeStrip) and,
// with traces on, traceState + TraceRecorder.record. The Handler debounce of
// recordTrace is not modeled (no Android runtime in JVM tests). Assertions are
// functional only: timing numbers are printed for the evidence logs, never asserted.
private const val BENCH_WORD_NANOS = 1_200_000L
private const val BENCH_NEXT_NANOS = 250_000L
private const val BENCH_IS_KNOWN_NANOS = 5_000L
private const val BENCH_USER_ADD_NANOS = 10_000L
private const val BENCH_LEARN_NANOS = 5_000L
private const val BENCH_INIT_NANOS = 12_000_000L
private const val BENCH_PACK_NAME = "es 0.2.4"
private const val BENCH_WARMUP_PASSES = 2
private const val BENCH_MEASURED_PASSES = 4
private const val BENCH_REPLAY_WORDS = 156
private const val BENCH_REPLAY_ROWS = 2720
private const val BENCH_MAX_SAMPLES = 8192
private const val BENCH_MAX_TRACE_LATENCIES = 8192
private const val BENCH_TRACE_HEADER_VERSION = "0.1.35-blood"
private const val BENCH_TRACE_HEADER_CODE = 36
private const val BENCH_TRACE_HEADER_API = 35
private const val BENCH_TRACE_HEADER_ABI = "arm64-v8a"
private val BENCH_TRACE_HEADER = TraceHeader(
    BENCH_TRACE_HEADER_VERSION,
    BENCH_TRACE_HEADER_CODE,
    BENCH_TRACE_HEADER_API,
    BENCH_TRACE_HEADER_ABI,
)

private val BENCH_SENTENCE_WORDS = listOf(
    "hola", "casa", "tiempo", "trabajo", "ciudad", "palabra",
    "ventana", "perro", "mundo", "gente", "parte", "ahora",
)
private val BENCH_SENTENCE_LETTERS: List<List<String>> =
    BENCH_SENTENCE_WORDS.map { word -> word.map { ch -> ch.toString() } }
private val BENCH_KNOWN: HashSet<String> =
    (BENCH_SENTENCE_WORDS + listOf("siguiente", "holas", "casas")).toHashSet()
private val BENCH_REPLAY_LEXICON: List<String> =
    List(BENCH_REPLAY_WORDS) { index -> "vocablo$index" }
private val BENCH_REPLAY_ENTRIES: List<LearningEntry> =
    List(BENCH_REPLAY_ROWS) { index ->
        val prev2 = BENCH_SENTENCE_WORDS[index % BENCH_SENTENCE_WORDS.size]
        val prev1 = BENCH_SENTENCE_WORDS[(index / 3 + 1) % BENCH_SENTENCE_WORDS.size]
        val next = BENCH_SENTENCE_WORDS[(index / 7 + 2) % BENCH_SENTENCE_WORDS.size]
        LearningEntry(prev2, prev1, next, (index % 3) + 1, 20_000L)
    }

// parkNanos has ~50 us of timer granularity on Linux, which would dominate the
// 5-1000 us core costs modeled here; spin-waiting keeps the modeled cost faithful
// (the bench trades CPU for timing precision).
private fun benchSimulateNanos(nanos: Long) {
    if (nanos <= 0L) return
    val end = System.nanoTime() + nanos
    while (System.nanoTime() < end) Thread.onSpinWait()
}

private class BenchBackend : BloodBackend {
    @Volatile
    var calls: Int = 0

    @Volatile
    var lastStartNs: Long = 0L

    @Volatile
    var lastEndNs: Long = 0L

    private fun begin(): Long {
        val start = System.nanoTime()
        return start
    }

    private fun end(start: Long) {
        lastStartNs = start
        lastEndNs = System.nanoTime()
        calls++
    }

    override fun load(): Boolean = true

    override fun init(packDir: String): Long {
        val start = begin()
        benchSimulateNanos(BENCH_INIT_NANOS)
        end(start)
        return 1L
    }

    override fun predict(handle: Long, prefix: String): List<String> = emptyList()

    override fun nextWords(handle: Long, prev: String, current: String): List<NextWord> {
        val start = begin()
        benchSimulateNanos(BENCH_NEXT_NANOS)
        val base = (prev.hashCode() xor current.hashCode()) and 0x7fffffff
        val first = BENCH_SENTENCE_WORDS[base % BENCH_SENTENCE_WORDS.size]
        val second = BENCH_SENTENCE_WORDS[(base / 7) % BENCH_SENTENCE_WORDS.size]
        val out = ArrayList<NextWord>(2)
        out.add(NextWord(first, ChipOrigin.PACK))
        if (second != first) out.add(NextWord(second, ChipOrigin.PACK))
        end(start)
        return out
    }

    override fun autocorrect(handle: Long, word: String, maxEdits: Int): String? = null

    override fun suggestEx(
        handle: Long,
        word: String,
        prev: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem> = suggestExCtx(handle, word, prev, "", maxEdits, wantAutocorrect)

    override fun suggestExCtx(
        handle: Long,
        word: String,
        prev1: String,
        prev2: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem> {
        val start = begin()
        benchSimulateNanos(BENCH_WORD_NANOS)
        val out = if (word.length < 2) {
            emptyList()
        } else {
            val items = ArrayList<SuggestExItem>(2)
            if (word.length >= 3 && word.lowercase() !in BENCH_KNOWN) {
                val replacement = if (word.endsWith("a")) "e" else "a"
                items.add(
                    SuggestExItem(
                        SuggestionKind.CORRECTION,
                        word.dropLast(1) + replacement,
                        1_000_000L,
                        false,
                        ChipOrigin.PACK,
                    ),
                )
            }
            items.add(SuggestExItem(SuggestionKind.PREFIX, word + "s", 500_000L, false, ChipOrigin.PACK))
            items
        }
        end(start)
        return out
    }

    override fun close(handle: Long) {}

    override fun isKnown(handle: Long, word: String): Boolean {
        benchSimulateNanos(BENCH_IS_KNOWN_NANOS)
        return word.lowercase() in BENCH_KNOWN
    }

    override fun userAdd(handle: Long, word: String): AddWordResult {
        benchSimulateNanos(BENCH_USER_ADD_NANOS)
        return AddWordResult.ADDED
    }

    override fun userClear(handle: Long): Boolean = true

    override fun learn(handle: Long, prev2: String, prev1: String, next: String, delta: Int): Boolean {
        benchSimulateNanos(BENCH_LEARN_NANOS)
        return true
    }

    override fun learnClear(handle: Long): Boolean = true

    override fun setPersonalization(handle: Long, enabled: Boolean): Boolean = true
}

private class BenchEditor : Editor {
    var text: String = ""
    var selStart: Int = 0
    var selEnd: Int = 0
    var composingStart: Int = -1
    var composingEnd: Int = -1

    private fun rangeStart(): Int = minOf(selStart, selEnd).coerceIn(0, text.length)
    private fun rangeEnd(): Int = maxOf(selStart, selEnd).coerceIn(0, text.length)

    private fun replaceRange(start: Int, end: Int, replacement: String) {
        text = text.substring(0, start) + replacement + text.substring(end)
    }

    override fun textBeforeCursor(length: Int): String? {
        val boundary = rangeStart()
        val start = maxOf(0, boundary - length.coerceAtLeast(0))
        return text.substring(start, boundary)
    }

    override fun textAfterCursor(length: Int): String? {
        val boundary = rangeEnd()
        val end = minOf(text.length, boundary + length.coerceAtLeast(0))
        return text.substring(boundary, end)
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

    override fun sendDpad(steps: Int) {}

    override fun sendDeleteKey() {
        val cursor = selStart.coerceIn(0, text.length)
        if (cursor > 0 && selStart == selEnd) {
            replaceRange(cursor - 1, cursor, "")
            selStart = cursor - 1
            selEnd = selStart
        }
    }
}

// Mirrors TecladoBloodService.traceState/recordTrace on the main thread: the same
// state construction (read-free branch for RESULT/HOST/STOP/WORD_MENU/CHIP_DROPPED,
// TraceTextSnapshot for the rest, BOUNDARY/COMMIT word override) and
// TraceRecorder.record, which sanitizes the state synchronously under its lock.
private class BenchTraceMirror(
    private val recorder: TraceRecorder,
    private val editor: Editor,
    private val session: EditorSession,
    private val engine: BloodEngine,
) {
    var events: Int = 0
    var resultCount: Int = 0
    var resultLatCount: Int = 0
    val resultLatMs = LongArray(BENCH_MAX_TRACE_LATENCIES)

    fun onEvent(event: EditorTraceEvent) {
        val state = traceState(event)
        recorder.record(
            action = event.action,
            state = state,
            char = event.char,
            kind = event.kind,
            slot = event.slot,
            label = event.label,
            requestId = event.requestId,
            latencyMs = event.latencyMs,
            outcome = event.outcome,
            op = event.op,
            hostOk = event.hostOk,
            failed = event.failed,
            decision = event.decision,
            deleteCount = event.deleteCount,
            stopReason = event.stopReason,
            cancelReason = event.cancelReason,
            menuOpen = event.menuOpen,
            reason = event.reason,
            origin = event.origin,
            ignoreReason = event.ignoreReason,
            compositionLen = event.compositionLen,
            wordLen = event.wordLen,
            skippedReason = event.skippedReason,
            plainRewrite = event.plainRewrite,
        )
        events++
        if (event.action == TraceAction.RESULT) {
            resultCount++
            val latency = event.latencyMs
            if (latency != null && resultLatCount < BENCH_MAX_TRACE_LATENCIES) {
                resultLatMs[resultLatCount++] = latency
            }
        }
    }

    private fun traceState(event: EditorTraceEvent): TraceState {
        if (event.action == TraceAction.RESULT || event.action == TraceAction.HOST ||
            event.action == TraceAction.STOP || event.action == TraceAction.WORD_MENU ||
            event.action == TraceAction.CHIP_DROPPED
        ) {
            return TraceState(
                textBefore = "",
                textAfter = "",
                word = event.word.orEmpty(),
                composition = event.composition.orEmpty(),
                prev1 = event.prev1.orEmpty(),
                prev2 = event.prev2.orEmpty(),
                request = event.request.orEmpty(),
                chips = event.chips.orEmpty(),
                pack = BENCH_PACK_NAME,
                engine = engine.status.name,
                autocorrect = false,
                suggestions = true,
                stripKinds = event.stripKinds.orEmpty(),
                unknownWord = event.unknownWord ?: false,
            )
        }
        if (event.action == TraceAction.START) {
            return TraceStateBuilder.build(
                editor = editor,
                session = session,
                pack = null,
                engine = engine,
                autocorrect = false,
                suggestions = true,
                rules = null,
                snapshot = TraceTextSnapshot("", ""),
            )
        }
        val state = TraceStateBuilder.build(
            editor = editor,
            session = session,
            pack = null,
            engine = engine,
            autocorrect = false,
            suggestions = true,
            rules = null,
            snapshot = event.textSnapshot,
        )
        return if (event.word != null) state.copy(word = event.word) else state
    }
}

private class Bucket {
    val values = ArrayList<Long>(64)

    fun add(value: Long) {
        values.add(value)
    }

    fun sorted(): LongArray {
        val out = LongArray(values.size)
        for (i in out.indices) out[i] = values[i]
        out.sort()
        return out
    }

    fun pct(sorted: LongArray, p: Int): Long {
        if (sorted.isEmpty()) return 0L
        val rank = (p * sorted.size + 99) / 100
        return sorted[(rank - 1).coerceIn(0, sorted.size - 1)]
    }

    fun summaryMs(): String {
        if (values.isEmpty()) return "n=0"
        val sorted = sorted()
        return "n=${sorted.size} p50=${benchFmtMs(sorted, pct(sorted, 50))} p95=${benchFmtMs(sorted, pct(sorted, 95))} " +
            "p99=${benchFmtMs(sorted, pct(sorted, 99))} max=${benchFmtMs(sorted, pct(sorted, 100))}"
    }

    fun summaryStagesMs(): String {
        if (values.isEmpty()) return "n=0"
        val sorted = sorted()
        return "p50=${benchFmtMs(sorted, pct(sorted, 50))} p95=${benchFmtMs(sorted, pct(sorted, 95))} " +
            "max=${benchFmtMs(sorted, pct(sorted, 100))}"
    }
}

private fun benchFmtMs(sorted: LongArray, ns: Long): String =
    String.format(Locale.ROOT, "%.3f", ns / 1_000_000.0)

private fun benchFmtMs(value: Double): String = String.format(Locale.ROOT, "%.3f", value)

// The unit-test compile classpath is android.jar, which lacks java.lang.management;
// the unit tests still run on a full JDK, so the allocation counter is resolved by
// reflection at runtime and simply reported as unsupported when absent.
private class BenchAllocCounter {
    private val ownedThreadId = Thread.currentThread().id
    private val bean: Any?
    private val method: java.lang.reflect.Method?

    init {
        var resolvedBean: Any? = null
        var resolvedMethod: java.lang.reflect.Method? = null
        try {
            // Resolve against the public com.sun.management.ThreadMXBean interface so
            // no module of the implementation class needs to be opened.
            val iface = Class.forName("com.sun.management.ThreadMXBean")
            val factory = Class.forName("java.lang.management.ManagementFactory")
            val candidate = factory.getMethod("getThreadMXBean").invoke(null)
            val supported = iface.getMethod("isThreadAllocatedMemorySupported")
                .invoke(candidate) as? Boolean ?: false
            if (supported) {
                iface.getMethod("setThreadAllocatedMemoryEnabled", Boolean::class.javaPrimitiveType)
                    .invoke(candidate, true)
                resolvedBean = candidate
                resolvedMethod = iface.getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
            }
        } catch (_: Throwable) {
            resolvedBean = null
            resolvedMethod = null
        }
        bean = resolvedBean
        method = resolvedMethod
    }

    fun available(): Boolean = bean != null && method != null

    fun bytesNow(): Long = try {
        (method?.invoke(bean, ownedThreadId) as? Long) ?: -1L
    } catch (_: Throwable) {
        -1L
    }
}

private class BenchHarness(val tracesOn: Boolean) {
    private val allocCounter = BenchAllocCounter()

    val backend = BenchBackend()
    val queue = LinkedBlockingQueue<Runnable>()
    val editor = BenchEditor()
    val engine = BloodEngine(backend = backend, postToMain = { queue.add(it) })

    val session: EditorSession
    var recorder: TraceRecorder? = null
    var mirror: BenchTraceMirror? = null
    private var traceDir: File? = null

    val sampleCount: Int
        get() = samples
    val sampleKind = IntArray(BENCH_MAX_SAMPLES)
    val sampleReqNs = LongArray(BENCH_MAX_SAMPLES)
    val sampleEngStartNs = LongArray(BENCH_MAX_SAMPLES)
    val sampleEngEndNs = LongArray(BENCH_MAX_SAMPLES)
    val sampleCbStartNs = LongArray(BENCH_MAX_SAMPLES)
    val sampleCbEndNs = LongArray(BENCH_MAX_SAMPLES)
    val sampleCached = BooleanArray(BENCH_MAX_SAMPLES)
    private var samples: Int = 0

    var requests: Int = 0
        private set
    var delivered: Int = 0
        private set
    var renders: Int = 0
        private set
    private var currentKind: Int = 0
    private var currentReqNs: Long = 0L
    private var currentBackendCalls: Int = 0
    private var runnableNs: Long = 0L
    private var runnableAlloc: Long = 0L

    var keys: Int = 0
    var mainNsTotal: Long = 0L
    var mainNsMax: Long = 0L
    var allocTotal: Long = 0L
    var allocKeys: Int = 0
    val allocSupported: Boolean get() = allocCounter.available()

    init {
        if (tracesOn) {
            val dir = Files.createTempDirectory("blood-bench-traces").toFile()
            traceDir = dir
            val rec = TraceRecorder(dir, header = BENCH_TRACE_HEADER)
            rec.enabled = true
            recorder = rec
        }
        val wrapped = object : SuggestionEngine {
            override val ready: Boolean
                get() = engine.ready

            override fun request(
                request: SuggestionRequest,
                onResult: (SuggestionRequest, EngineResult) -> Unit,
            ) {
                val reqNs = System.nanoTime()
                currentReqNs = reqNs
                currentKind = if (request is SuggestionRequest.ForNextWord) 1 else 0
                currentBackendCalls = backend.calls
                requests++
                engine.request(request) { req, res ->
                    val cbStart = System.nanoTime()
                    val callsAtCb = backend.calls
                    val engStart = backend.lastStartNs
                    val engEnd = backend.lastEndNs
                    onResult(req, res)
                    val cbEnd = System.nanoTime()
                    val index = samples
                    if (index < BENCH_MAX_SAMPLES) {
                        sampleKind[index] = currentKind
                        sampleReqNs[index] = currentReqNs
                        sampleEngStartNs[index] = if (engStart >= currentReqNs) engStart else 0L
                        sampleEngEndNs[index] = engEnd
                        sampleCbStartNs[index] = cbStart
                        sampleCbEndNs[index] = cbEnd
                        sampleCached[index] = callsAtCb == currentBackendCalls
                        samples = index + 1
                    }
                    delivered++
                }
            }
        }
        session = EditorSession(
            editor = editor,
            rulesProvider = { null },
            engineProvider = { wrapped },
            suggestionsSetting = { true },
            allowAddWord = { false },
            onChipsChanged = { benchRender() },
            traceClockMs = { System.nanoTime() / 1_000_000L },
        )
        session.resetField(EditorFlags())
        session.autocorrectEnabled = false
        session.suggestionsEnabled = true
        if (tracesOn) {
            val m = BenchTraceMirror(recorder!!, editor, session, engine)
            mirror = m
            session.traceSink = { event -> m.onEvent(event) }
        }
    }

    // Mirrors TecladoBloodService.renderSuggestions/showStrip + the view's
    // setSuggestionStrip normalization, which is the main-thread UI work per result.
    private fun benchRender() {
        renders++
        val unknown = session.unknownWord
        val slots = visibleStripSlots(session.chips, unknown, true)
        val normalized = List(SuggestionStrip.SLOT_COUNT) { index ->
            slots.getOrNull(index) ?: SuggestionSlot.Empty
        }
        WordMenuInteraction.normalizeStrip(normalized, unknown, true)
    }

    private fun allocNow(): Long = allocCounter.bytesNow()

    private fun awaitDelivery(timeoutMs: Long = 10_000L) {
        val target = delivered + 1
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (delivered < target) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) throw AssertionError("timed out waiting for engine callback")
            val runnable = queue.poll(remaining, TimeUnit.NANOSECONDS)
                ?: throw AssertionError("timed out waiting for engine callback")
            val allocBefore = allocNow()
            val start = System.nanoTime()
            runnable.run()
            runnableNs += System.nanoTime() - start
            val allocAfter = allocNow()
            if (allocBefore >= 0 && allocAfter >= allocBefore) {
                runnableAlloc += allocAfter - allocBefore
            }
        }
    }

    fun awaitReady(timeoutMs: Long = 10_000L) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!engine.ready) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0L) throw AssertionError("engine did not become ready")
            val runnable = queue.poll(remaining, TimeUnit.NANOSECONDS)
                ?: throw AssertionError("engine did not become ready")
            runnable.run()
        }
        while (true) {
            val runnable = queue.poll() ?: break
            runnable.run()
        }
    }

    fun resetKeyStats() {
        keys = 0
        mainNsTotal = 0L
        mainNsMax = 0L
        allocTotal = 0L
        allocKeys = 0
    }

    private fun drive(action: () -> Unit) {
        val requestsBefore = requests
        val allocBefore = allocNow()
        val start = System.nanoTime()
        action()
        val actionNs = System.nanoTime() - start
        val allocAfterAction = allocNow()
        runnableNs = 0L
        runnableAlloc = 0L
        if (requests > requestsBefore) awaitDelivery()
        val mainNs = actionNs + runnableNs
        keys++
        mainNsTotal += mainNs
        if (mainNs > mainNsMax) mainNsMax = mainNs
        if (allocBefore >= 0 && allocAfterAction >= allocBefore) {
            allocTotal += (allocAfterAction - allocBefore) + runnableAlloc
            allocKeys++
        }
    }

    fun pressLetter(letter: String) {
        drive { session.commitLetter(letter) }
    }

    fun pressBoundary(text: String) {
        drive { session.commitBoundary(text) }
    }

    fun typeSentence() {
        for (letters in BENCH_SENTENCE_LETTERS) {
            for (letter in letters) pressLetter(letter)
            pressBoundary(" ")
        }
    }

    fun close() {
        engine.close()
        traceDir?.deleteRecursively()
    }
}

private fun benchFormatTyping(
    scenario: String,
    h: BenchHarness,
    start: Int,
    end: Int,
    renders: Int,
): List<String> {
    val total = Bucket()
    val wordTotal = Bucket()
    val nextTotal = Bucket()
    val wordQueue = Bucket()
    val wordEngine = Bucket()
    val wordDispatch = Bucket()
    val wordCb = Bucket()
    val nextQueue = Bucket()
    val nextEngine = Bucket()
    val nextDispatch = Bucket()
    val nextCb = Bucket()
    var wordCount = 0
    var nextCount = 0
    var cached = 0
    for (i in start until end) {
        val reqNs = h.sampleReqNs[i]
        val cbEndNs = h.sampleCbEndNs[i]
        total.add(cbEndNs - reqNs)
        val cachedSample = h.sampleCached[i]
        if (cachedSample) cached++
        val isNext = h.sampleKind[i] == 1
        if (isNext) nextCount++ else wordCount++
        (if (isNext) nextTotal else wordTotal).add(cbEndNs - reqNs)
        if (!cachedSample) {
            val engStart = h.sampleEngStartNs[i]
            val engEnd = h.sampleEngEndNs[i]
            val cbStart = h.sampleCbStartNs[i]
            val queueNs = if (engStart >= reqNs) engStart - reqNs else 0L
            val engineNs = if (engEnd >= engStart) engEnd - engStart else 0L
            val dispatchNs = if (cbStart >= engEnd) cbStart - engEnd else 0L
            val cbNs = if (cbEndNs >= cbStart) cbEndNs - cbStart else 0L
            if (isNext) {
                nextQueue.add(queueNs)
                nextEngine.add(engineNs)
                nextDispatch.add(dispatchNs)
                nextCb.add(cbNs)
            } else {
                wordQueue.add(queueNs)
                wordEngine.add(engineNs)
                wordDispatch.add(dispatchNs)
                wordCb.add(cbNs)
            }
        }
    }
    val out = ArrayList<String>()
    val n = end - start
    out.add(
        "BENCH scenario=$scenario keys=${h.keys} requests=$n forword=$wordCount " +
            "nextword=$nextCount cached=$cached renders=$renders",
    )
    out.add("BENCH   total_ms all: ${total.summaryMs()}")
    out.add(
        "BENCH   forword total_ms: ${wordTotal.summaryMs()} | stages_ms queue {${wordQueue.summaryStagesMs()}} " +
            "engine {${wordEngine.summaryStagesMs()}} dispatch {${wordDispatch.summaryStagesMs()}} " +
            "callback {${wordCb.summaryStagesMs()}}",
    )
    out.add(
        "BENCH   nextword total_ms: ${nextTotal.summaryMs()} | stages_ms queue {${nextQueue.summaryStagesMs()}} " +
            "engine {${nextEngine.summaryStagesMs()}} dispatch {${nextDispatch.summaryStagesMs()}} " +
            "callback {${nextCb.summaryStagesMs()}}",
    )
    val meanMainMs = if (h.keys > 0) h.mainNsTotal.toDouble() / h.keys / 1_000_000.0 else 0.0
    val meanAlloc = if (h.allocKeys > 0) h.allocTotal.toDouble() / h.allocKeys else -1.0
    val allocText = if (meanAlloc >= 0.0) {
        String.format(Locale.ROOT, "%.1fB", meanAlloc)
    } else {
        "unsupported"
    }
    out.add(
        "BENCH   main_thread ms/key: mean=${benchFmtMs(meanMainMs)} " +
            "max=${benchFmtMs(h.mainNsMax / 1_000_000.0)} alloc_per_key=$allocText",
    )
    return out
}

class PredictionLatencyBenchTest {
    private fun runTyping(tracesOn: Boolean): List<String> {
        val scenario = if (tracesOn) "typing_traces_on" else "typing_traces_off"
        val h = BenchHarness(tracesOn)
        try {
            h.engine.start({ "/bench/pack" }) { }
            h.awaitReady()
            repeat(BENCH_WARMUP_PASSES) { h.typeSentence() }
            val start = h.sampleCount
            val renderStart = h.renders
            h.resetKeyStats()
            repeat(BENCH_MEASURED_PASSES) { h.typeSentence() }
            val end = h.sampleCount
            val lines = ArrayList<String>()
            lines.addAll(benchFormatTyping(scenario, h, start, end, h.renders - renderStart))
            assertTrue("requests were delivered", end > start)
            if (tracesOn) {
                val mirror = h.mirror!!
                val recorder = h.recorder!!
                lines.add(
                    "BENCH   traces events=${mirror.events} result_events=${mirror.resultCount} " +
                        "recorder_events=${recorder.eventCount()}",
                )
                val latencies = Bucket()
                for (i in 0 until mirror.resultLatCount) latencies.add(mirror.resultLatMs[i])
                lines.add("BENCH   session_result_latency_ms: ${latencies.summaryMs()}")
                assertTrue("RESULT traces must be recorded", mirror.resultCount > 0)
                val exported = recorder.exportText(BENCH_TRACE_HEADER)
                assertTrue("export carries RESULT lines", exported.contains("\"action\":\"RESULT\""))
                assertTrue("export carries LETTER lines", exported.contains("\"action\":\"LETTER\""))
            }
            return lines
        } finally {
            h.close()
        }
    }

    private fun runReplay(tracesOn: Boolean): List<String> {
        val scenario = if (tracesOn) "replay_restart_traces_on" else "replay_restart_traces_off"
        val h = BenchHarness(tracesOn)
        try {
            // Restart sequence: init, then the personalization replay queued by
            // PersonalizationSync, then the first typed key behind them on the single
            // engine thread (TecladoBloodService cold start while the user types).
            val replayStartNs = System.nanoTime()
            h.engine.start({ "/bench/pack" }) { }
            var replayDoneNs = 0L
            var replayOk = false
            h.engine.replayPersonal(BENCH_REPLAY_LEXICON, BENCH_REPLAY_ENTRIES) { ok ->
                replayDoneNs = System.nanoTime()
                replayOk = ok
            }
            val start = h.sampleCount
            h.resetKeyStats()
            h.pressLetter("h")
            h.pressLetter("o")
            h.pressLetter("l")
            h.pressLetter("a")
            h.pressBoundary(" ")
            h.pressLetter("c")
            h.pressLetter("a")
            h.pressLetter("s")
            h.pressLetter("a")
            h.pressBoundary(" ")
            val end = h.sampleCount
            assertTrue("replay completed", replayOk)
            assertTrue("requests were delivered", end > start)
            val lines = ArrayList<String>()
            val replayWallMs = if (replayDoneNs > 0) (replayDoneNs - replayStartNs) / 1_000_000.0 else -1.0
            lines.add(
                "BENCH scenario=$scenario replay_words=${BENCH_REPLAY_LEXICON.size} " +
                    "replay_rows=${BENCH_REPLAY_ENTRIES.size} init_modeled_ms=${benchFmtMs(BENCH_INIT_NANOS / 1_000_000.0)} " +
                    "replay_wall_ms=${benchFmtMs(replayWallMs)}",
            )
            val first = start
            val firstTotal = (h.sampleCbEndNs[first] - h.sampleReqNs[first]) / 1_000_000.0
            val firstQueue = (h.sampleEngStartNs[first] - h.sampleReqNs[first]) / 1_000_000.0
            val firstEngine = (h.sampleEngEndNs[first] - h.sampleEngStartNs[first]) / 1_000_000.0
            val firstDispatch = (h.sampleCbStartNs[first] - h.sampleEngEndNs[first]) / 1_000_000.0
            val firstCb = (h.sampleCbEndNs[first] - h.sampleCbStartNs[first]) / 1_000_000.0
            lines.add(
                "BENCH   first_request total_ms=${benchFmtMs(firstTotal)} queue_ms=${benchFmtMs(firstQueue)} " +
                    "engine_ms=${benchFmtMs(firstEngine)} dispatch_ms=${benchFmtMs(firstDispatch)} " +
                    "callback_ms=${benchFmtMs(firstCb)}",
            )
            val later = Bucket()
            for (i in start + 1 until end) {
                later.add(h.sampleCbEndNs[i] - h.sampleReqNs[i])
            }
            lines.add("BENCH   rest_requests total_ms: ${later.summaryMs()}")
            if (tracesOn) {
                val mirror = h.mirror!!
                lines.add(
                    "BENCH   traces events=${mirror.events} result_events=${mirror.resultCount} " +
                        "recorder_events=${h.recorder!!.eventCount()}",
                )
                val latencies = Bucket()
                for (i in 0 until mirror.resultLatCount) latencies.add(mirror.resultLatMs[i])
                lines.add("BENCH   session_result_latency_ms: ${latencies.summaryMs()}")
                assertTrue("RESULT traces recorded", mirror.resultCount > 0)
            }
            return lines
        } finally {
            h.close()
        }
    }

    private fun report(lines: List<String>) {
        println(lines.joinToString("\n"))
    }

    @Test
    fun typingTracesOff() {
        report(runTyping(false))
    }

    @Test
    fun typingTracesOn() {
        report(runTyping(true))
    }

    @Test
    fun replayRestartTracesOff() {
        report(runReplay(false))
    }

    @Test
    fun replayRestartTracesOn() {
        report(runReplay(true))
    }
}
