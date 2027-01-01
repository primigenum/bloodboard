package primigenum.blood.keyboard

import java.util.concurrent.Callable
import java.util.concurrent.Future
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// Tri-state contract of the native user_add operation: 1 adds a new user word,
// 0 is a no-op (already known by the active pack folded, or a folded duplicate of
// a user word) and -1 rejects the token, its limits or a disabled personalization.
enum class AddWordResult {
    ADDED,
    NOOP,
    REJECTED;

    companion object {
        fun fromNative(code: Int): AddWordResult = when (code) {
            1 -> ADDED
            0 -> NOOP
            else -> REJECTED
        }
    }
}

// Native bridge: every call is issued on the engine's single background thread.
interface BloodBackend {
    fun load(): Boolean
    fun init(packDir: String): Long
    fun predict(handle: Long, prefix: String): List<String>
    fun nextWords(handle: Long, prev: String, current: String): List<NextWord>
    fun autocorrect(handle: Long, word: String, maxEdits: Int): String?
    fun suggestEx(
        handle: Long,
        word: String,
        prev: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem>
    fun suggestExCtx(
        handle: Long,
        word: String,
        prev1: String,
        prev2: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem>
    fun close(handle: Long)
    fun isKnown(handle: Long, word: String): Boolean
    fun userAdd(handle: Long, word: String): AddWordResult
    fun userClear(handle: Long): Boolean
    fun learn(handle: Long, prev2: String, prev1: String, next: String, delta: Int): Boolean
    fun learnClear(handle: Long): Boolean
    fun setPersonalization(handle: Long, enabled: Boolean): Boolean
}

// JNI methods map to jni/blood_jni.c (Java_primigenum_blood_keyboard_BloodNative_*).
// Words travel as standard UTF-8 byte arrays; handles are raw, potentially negative Longs.
object BloodNative {
    external fun init(dirUtf8: ByteArray): Long
    external fun predict(handle: Long, prefixUtf8: ByteArray): ByteArray?
    external fun nextWords(handle: Long, prevUtf8: ByteArray, currentUtf8: ByteArray): ByteArray?
    external fun autocorrect(handle: Long, wordUtf8: ByteArray, maxEdits: Int): ByteArray?
    external fun suggestEx(
        handle: Long,
        wordUtf8: ByteArray,
        prevUtf8: ByteArray,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): ByteArray?
    external fun suggestExCtx(
        handle: Long,
        wordUtf8: ByteArray,
        prev1Utf8: ByteArray,
        prev2Utf8: ByteArray,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): ByteArray?
    external fun close(handle: Long)
    external fun isKnown(handle: Long, wordUtf8: ByteArray): Int
    external fun userAdd(handle: Long, wordUtf8: ByteArray): Int
    external fun userClear(handle: Long): Int
    external fun learn(
        handle: Long,
        prev2Utf8: ByteArray,
        prev1Utf8: ByteArray,
        nextUtf8: ByteArray,
        delta: Int,
    ): Int
    external fun learnClear(handle: Long): Int
    external fun setPersonalization(handle: Long, enabled: Boolean): Int
}

class JniBloodBackend : BloodBackend {
    private var loaded = false

    override fun load(): Boolean {
        if (loaded) return true
        return try {
            System.loadLibrary("teclado_blood")
            System.loadLibrary("blood_jni")
            loaded = true
            true
        } catch (t: Throwable) {
            false
        }
    }

    override fun init(packDir: String): Long =
        BloodNative.init(packDir.toByteArray(Charsets.UTF_8))

    override fun predict(handle: Long, prefix: String): List<String> =
        WireDecoder.parseLines(BloodNative.predict(handle, prefix.toByteArray(Charsets.UTF_8)))

    override fun nextWords(handle: Long, prev: String, current: String): List<NextWord> =
        WireDecoder.parseNextWords(
            BloodNative.nextWords(
                handle,
                prev.toByteArray(Charsets.UTF_8),
                current.toByteArray(Charsets.UTF_8),
            )
        )

    override fun autocorrect(handle: Long, word: String, maxEdits: Int): String? =
        WireDecoder.parseWord(BloodNative.autocorrect(handle, word.toByteArray(Charsets.UTF_8), maxEdits))

    override fun suggestEx(
        handle: Long,
        word: String,
        prev: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem> =
        WireDecoder.parseSuggestEx(
            BloodNative.suggestEx(
                handle,
                word.toByteArray(Charsets.UTF_8),
                prev.toByteArray(Charsets.UTF_8),
                maxEdits,
                wantAutocorrect,
            )
        )

    override fun suggestExCtx(
        handle: Long,
        word: String,
        prev1: String,
        prev2: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem> =
        WireDecoder.parseSuggestEx(
            BloodNative.suggestExCtx(
                handle,
                word.toByteArray(Charsets.UTF_8),
                prev1.toByteArray(Charsets.UTF_8),
                prev2.toByteArray(Charsets.UTF_8),
                maxEdits,
                wantAutocorrect,
            )
        )

    override fun close(handle: Long) {
        try {
            BloodNative.close(handle)
        } catch (t: Throwable) {
            // Closing must never throw into the engine thread.
        }
    }

    override fun isKnown(handle: Long, word: String): Boolean =
        BloodNative.isKnown(handle, word.toByteArray(Charsets.UTF_8)) == 1

    override fun userAdd(handle: Long, word: String): AddWordResult =
        AddWordResult.fromNative(BloodNative.userAdd(handle, word.toByteArray(Charsets.UTF_8)))

    override fun userClear(handle: Long): Boolean =
        BloodNative.userClear(handle) == 0

    override fun learn(
        handle: Long,
        prev2: String,
        prev1: String,
        next: String,
        delta: Int,
    ): Boolean =
        BloodNative.learn(
            handle,
            prev2.toByteArray(Charsets.UTF_8),
            prev1.toByteArray(Charsets.UTF_8),
            next.toByteArray(Charsets.UTF_8),
            delta,
        ) == 0

    override fun learnClear(handle: Long): Boolean =
        BloodNative.learnClear(handle) == 0

    override fun setPersonalization(handle: Long, enabled: Boolean): Boolean =
        BloodNative.setPersonalization(handle, enabled) == 0
}

/**
 * Serialized single-thread engine owner. Requests are generation-tagged: a newer
 * request cancels the trailing queued prediction task (native calls already running
 * are never interrupted), makes older in-flight results stale, and results older
 * than MAX_RESULT_AGE_NANOS are dropped. Mutations (`learn`, user dictionary, replay)
 * are never cancelled and keep their FIFO order relative to requests. The UI never
 * waits on this thread except for the bounded synchronous [isKnown] query, which
 * waits at most IS_KNOWN_TIMEOUT_MS and returns false conservatively on timeout,
 * interruption or rejection; the IME service only calls it from its promotion worker.
 */
class BloodEngine(
    private val backend: BloodBackend = JniBloodBackend(),
    private val postToMain: (Runnable) -> Unit = { it.run() },
    private val clockNanos: () -> Long = { System.nanoTime() },
    // Diagnostic sink: event code plus two integers, never text. Best effort only.
    private val onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
) : PersonalizationSync.Engine {
    enum class Status { IDLE, LOADING, READY, UNAVAILABLE }

    @Volatile
    var status: Status = Status.IDLE
        private set

    override val ready: Boolean
        get() = status == Status.READY

    @Volatile
    private var handle: Long = 0L

    data class ReplayPersonalStats(val added: Int, val noop: Int, val rejected: Int)

    // Outcome counters of the last replayPersonal run, exposed for diagnostics/tests.
    @Volatile
    var lastReplayStats: ReplayPersonalStats? = null
        private set

    // Desired personalization state, applied natively after init and on every change.
    @Volatile
    private var personalizationEnabled: Boolean = true

    // Known words from every installed pack; read on the engine thread. Swapping the
    // snapshot invalidates the result cache because `known` and correction/split
    // suppression depend on it.
    @Volatile
    private var extraKnownWords: InstalledKnownWords? = null

    private val generation = AtomicLong(0L)
    private val closeStarted = AtomicBoolean(false)

    // Last submitted prediction task; a newer request cancels it only if it has not
    // started yet. Guarded by requestLock to pair a task with its own generation.
    private val requestLock = Any()
    private var pendingRequest: Future<*>? = null

    @Volatile
    private var closed = false

    // Engine loop thread, used by isKnown to run inline instead of deadlocking itself.
    @Volatile
    private var engineThread: Thread? = null

    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
    ) { runnable ->
        Thread(runnable, "blood-engine").apply {
            isDaemon = true
            engineThread = this
        }
    }

    private enum class CacheKind { WORD, NEXT }

    private data class CacheKey(
        val kind: CacheKind,
        val text: String,
        val prev: String,
        val wantAutocorrect: Boolean,
        val maxEdits: Int,
        val prev2: String = "",
    )

    private data class CacheEntry(val result: EngineResult, val bytes: Long)

    // Engine-thread-confined LRU cache; entries and byte accounting are cleared on
    // start/close and on explicit clearCache (field boundaries), never persisted to disk.
    private val cache = LinkedHashMap<CacheKey, CacheEntry>()
    private var cacheBytes = 0L
    private val cacheHits = AtomicLong(0L)
    private val cacheMisses = AtomicLong(0L)

    internal data class CacheStats(val hits: Long, val misses: Long)

    internal fun cacheStats(): CacheStats = CacheStats(cacheHits.get(), cacheMisses.get())

    /** Keeps `start { packDir }` trailing-lambda callers working when no callback is needed. */
    fun start(packDirProvider: () -> String?) {
        start(packDirProvider, {})
    }

    /**
     * Loads the backend and pack on the engine thread. [onReady] is invoked once via
     * [postToMain] with whether the engine reached READY. Calling start on a closed
     * engine reports false without touching the backend; a duplicate start while the
     * engine is not IDLE is ignored without callback.
     */
    fun start(packDirProvider: () -> String?, onReady: (Boolean) -> Unit = {}) {
        if (closed) {
            postToMain { onReady(false) }
            return
        }
        if (status != Status.IDLE) return
        status = Status.LOADING
        submit {
            if (closed) {
                postToMain { onReady(false) }
                return@submit
            }
            clearCacheInternal()
            var exceptionStage = EXCEPTION_STAGE_LOAD
            try {
                if (!backend.load()) {
                    status = Status.UNAVAILABLE
                    emitDiag(DiagEvent.ENGINE_UNAVAILABLE_LOAD)
                } else {
                    exceptionStage = EXCEPTION_STAGE_PACK
                    val packDir = packDirProvider()
                    if (packDir.isNullOrEmpty()) {
                        status = Status.UNAVAILABLE
                        emitDiag(DiagEvent.ENGINE_UNAVAILABLE_PACK)
                    } else {
                        exceptionStage = EXCEPTION_STAGE_INIT
                        val initialized = backend.init(packDir)
                        if (initialized == 0L) {
                            status = Status.UNAVAILABLE
                            emitDiag(DiagEvent.ENGINE_UNAVAILABLE_INIT)
                        } else {
                            handle = initialized
                            exceptionStage = EXCEPTION_STAGE_PERSONALIZATION
                            if (!applyPersonalization(initialized, personalizationEnabled) && !personalizationEnabled) {
                                status = Status.UNAVAILABLE
                            } else {
                                status = Status.READY
                                emitDiag(DiagEvent.ENGINE_READY)
                            }
                        }
                    }
                }
            } catch (t: Throwable) {
                status = Status.UNAVAILABLE
                emitDiag(DiagEvent.ENGINE_UNAVAILABLE_EXCEPTION, exceptionStage)
            }
            val ready = status == Status.READY && !closed
            postToMain { onReady(ready) }
        }
    }

    fun request(request: SuggestionRequest, callback: (SuggestionRequest, EngineResult) -> Unit) {
        val gen = synchronized(requestLock) { invalidatePendingLocked() }
        if (closed || request == SuggestionRequest.None || status == Status.IDLE || status == Status.UNAVAILABLE) {
            postToMain {
                if (generation.get() == gen) callback(request, EngineResult(complete = false))
            }
            return
        }
        val startedAt = clockNanos()
        submitRequest(gen, Runnable {
            if (generation.get() != gen) return@Runnable
            val result = if (status == Status.READY) runRequest(request) else EngineResult(complete = false)
            val elapsed = clockNanos() - startedAt
            if (generation.get() != gen || elapsed > MAX_RESULT_AGE_NANOS) return@Runnable
            postToMain {
                if (generation.get() == gen) callback(request, result)
            }
        })
    }

    /**
     * Closes the engine on its own thread and stops accepting work. Repeated calls are
     * no-ops; the native close never runs on the caller thread, so a dead executor only
     * drops the task instead of blocking the UI.
     */
    fun close() {
        if (!closeStarted.compareAndSet(false, true)) return
        synchronized(requestLock) {
            closed = true
            invalidatePendingLocked()
        }
        val closeTask = Runnable {
            val activeHandle = handle
            handle = 0L
            if (activeHandle != 0L) {
                try {
                    backend.close(activeHandle)
                } catch (t: Throwable) {
                    // Closing must be safe even when the native library is broken.
                }
            }
            clearCacheInternal()
            status = Status.IDLE
        }
        val queued = try {
            executor.execute(closeTask)
            true
        } catch (t: Throwable) {
            false
        }
        try {
            executor.shutdown()
        } catch (ignored: Throwable) {
            // Already shut down.
        }
        if (!queued) {
            clearCacheInternal()
            status = Status.IDLE
        }
    }

    fun clearCache() {
        submit { clearCacheInternal() }
    }

    /**
     * Replaces the multi-pack known-word index used by word requests and isKnown.
     * A different snapshot clears cached results on the engine thread so older
     * known flags or correction chips are never served again.
     */
    fun setExtraKnownWords(words: InstalledKnownWords?) {
        if (extraKnownWords === words) return
        extraKnownWords = words
        if (!closed) submit { clearCacheInternal() }
    }

    // Read-only pack membership query. Every backend call runs on the engine thread
    // because the native layer shares static buffers with suggest/learn; callers off
    // that thread wait at most IS_KNOWN_TIMEOUT_MS and get false on timeout,
    // interruption or rejection. False is conservative when closed, not READY, without
    // a handle, or when the backend throws. Does not touch the result cache.
    fun isKnown(word: String): Boolean {
        if (closed || status != Status.READY) return false
        val activeHandle = handle
        if (activeHandle == 0L) return false
        if (Thread.currentThread() === engineThread) return queryKnown(word)
        val future = try {
            executor.submit(Callable { queryKnown(word) })
        } catch (t: Throwable) {
            return false
        }
        return try {
            future.get(IS_KNOWN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            future.cancel(false)
            if (t is InterruptedException) Thread.currentThread().interrupt()
            false
        }
    }

    // Runs on the engine thread and revalidates state after dequeueing, so a close or
    // status change queued ahead of this task still yields false.
    private fun queryKnown(word: String): Boolean {
        if (closed || status != Status.READY) return false
        val activeHandle = handle
        if (activeHandle == 0L) return false
        val engineKnown = try {
            backend.isKnown(activeHandle, word)
        } catch (t: Throwable) {
            false
        }
        return engineKnown || extraKnownWords?.isKnown(word) == true
    }

    override fun userAdd(word: String, onDone: (AddWordResult) -> Unit) {
        if (closed) {
            postToMain { onDone(AddWordResult.REJECTED) }
            return
        }
        submit {
            val result = if (closed || status != Status.READY || handle == 0L) {
                AddWordResult.REJECTED
            } else {
                val activeHandle = handle
                val outcome = try {
                    backend.userAdd(activeHandle, word)
                } catch (t: Throwable) {
                    AddWordResult.REJECTED
                }
                if (outcome == AddWordResult.ADDED) clearCacheInternal()
                outcome
            }
            postToMain { onDone(result) }
        }
    }

    fun userClear(onDone: (Boolean) -> Unit = {}) {
        mutate(onDone) { backend.userClear(it) }
    }

    override fun learn(
        prev2: String,
        prev1: String,
        next: String,
        delta: Int,
        onDone: (Boolean) -> Unit,
    ) {
        mutate(onDone) { backend.learn(it, prev2, prev1, next, delta) }
    }

    fun learnClear(onDone: (Boolean) -> Unit = {}) {
        mutate(onDone) { backend.learnClear(it) }
    }

    /**
     * Replaces the engine's personalization state with the saved user lexicon and
     * learning rows in one engine-thread task: clears both layers, then adds each word
     * and learning row independently so one rejected item never aborts the rest. The
     * cache is cleared once at the end. Callback receives false without touching the
     * backend when the engine is closed or not READY, or when either clear throws.
     */
    override fun replayPersonal(
        words: List<String>,
        entries: List<LearningEntry>,
        onDone: (Boolean) -> Unit,
    ) {
        if (closed) {
            postToMain { onDone(false) }
            return
        }
        submit {
            if (closed || status != Status.READY || handle == 0L) {
                postToMain { onDone(false) }
                return@submit
            }
            val activeHandle = handle
            try {
                backend.userClear(activeHandle)
                backend.learnClear(activeHandle)
            } catch (t: Throwable) {
                postToMain { onDone(false) }
                return@submit
            }
            var added = 0
            var noop = 0
            var rejected = 0
            for (word in words) {
                val outcome = try {
                    backend.userAdd(activeHandle, word)
                } catch (t: Throwable) {
                    // One rejected word must not abort the rest of the replay.
                    AddWordResult.REJECTED
                }
                when (outcome) {
                    AddWordResult.ADDED -> added++
                    AddWordResult.NOOP -> noop++
                    AddWordResult.REJECTED -> rejected++
                }
            }
            lastReplayStats = ReplayPersonalStats(added, noop, rejected)
            emitDiag(DiagEvent.REPLAY_PERSONAL, added, noop)
            emitDiag(DiagEvent.REPLAY_PERSONAL_REJECTED, rejected)
            for (entry in entries) {
                try {
                    backend.learn(
                        activeHandle,
                        entry.prev2,
                        entry.prev1,
                        entry.next,
                        entry.count.coerceIn(1, LearningStore.MAX_COUNT),
                    )
                } catch (t: Throwable) {
                    // One rejected learning row must not abort the rest of the replay.
                }
            }
            clearCacheInternal()
            postToMain { onDone(true) }
        }
    }

    /**
     * Stores the desired personalization flag and applies it on the engine thread. Failing to
     * turn personalization off fails closed (UNAVAILABLE); failing to turn it on is ignored so
     * an older native library without the personalization layer still serves predictions.
     */
    fun setPersonalization(enabled: Boolean) {
        personalizationEnabled = enabled
        if (closed) return
        submit {
            if (closed || status != Status.READY || handle == 0L) return@submit
            applyPersonalization(handle, enabled)
        }
    }

    private fun applyPersonalization(activeHandle: Long, enabled: Boolean): Boolean {
        val ok = try {
            backend.setPersonalization(activeHandle, enabled)
        } catch (t: Throwable) {
            false
        }
        // Every personalization transition (field boundary or settings switch) clears
        // the result cache, so callers never need a separate cache-clearing task.
        clearCacheInternal()
        if (!ok && !enabled) {
            status = Status.UNAVAILABLE
            emitDiag(DiagEvent.ENGINE_UNAVAILABLE_PERSONALIZATION)
        }
        return ok
    }

    // A broken diagnostic sink must never abort or alter engine work.
    private fun emitDiag(event: DiagEvent, value: Int = 0, detail: Int = 0) {
        try {
            onDiag(event, value, detail)
        } catch (_: Throwable) {
            // Diagnostics are best effort.
        }
    }

    private fun mutate(onDone: (Boolean) -> Unit, action: (Long) -> Boolean) {
        if (closed) {
            postToMain { onDone(false) }
            return
        }
        submit {
            val ok = if (closed || status != Status.READY || handle == 0L) {
                false
            } else {
                val activeHandle = handle
                val result = try {
                    action(activeHandle)
                } catch (t: Throwable) {
                    false
                }
                if (result) clearCacheInternal()
                result
            }
            postToMain { onDone(ok) }
        }
    }

    private fun runRequest(request: SuggestionRequest): EngineResult {
        val activeHandle = handle
        if (activeHandle == 0L) return EngineResult(complete = false)
        return try {
            when (request) {
                SuggestionRequest.None -> EngineResult(complete = false)
                is SuggestionRequest.ForWord -> runWordRequest(activeHandle, request)
                is SuggestionRequest.ForNextWord -> runNextWordRequest(activeHandle, request)
            }
        } catch (t: Throwable) {
            EngineResult(complete = false)
        }
    }

    private fun runWordRequest(activeHandle: Long, request: SuggestionRequest.ForWord): EngineResult {
        val maxEdits = maxEditsForWord(request.word)
        val key = CacheKey(CacheKind.WORD, request.word, request.prev, request.wantCorrections, maxEdits, request.prev2)
        return cached(key) {
            val items = backend.suggestExCtx(
                activeHandle,
                request.word,
                request.prev,
                request.prev2,
                maxEdits,
                request.wantCorrections,
            )
            var complete = true
            val engineKnown = try {
                backend.isKnown(activeHandle, request.word)
            } catch (t: Throwable) {
                // An isKnown failure must not look like a valid "unknown" word.
                complete = false
                false
            }
            // Only a word known exclusively by another pack loses its corrections and
            // splits: the active pack never produced them for a pack-known word. A failed
            // active-pack query stays incomplete and never marks the word as known.
            val extraKnown = complete && !engineKnown &&
                extraKnownWords?.isKnown(request.word) == true
            EngineResult(
                corrections = if (extraKnown) {
                    emptyList()
                } else {
                    items.filter { it.kind == SuggestionKind.CORRECTION }
                },
                splits = if (extraKnown) {
                    emptyList()
                } else {
                    items.filter { it.kind == SuggestionKind.SPLIT }
                },
                prefixes = items.filter { it.kind == SuggestionKind.PREFIX },
                known = engineKnown || extraKnown,
                complete = complete,
            )
        }
    }

    private fun runNextWordRequest(activeHandle: Long, request: SuggestionRequest.ForNextWord): EngineResult {
        val key = CacheKey(CacheKind.NEXT, request.current, request.prev, false, 0)
        return cached(key) {
            // The cache keeps this list as its own: never alias the backend's returned list.
            EngineResult(nextWords = ArrayList(backend.nextWords(activeHandle, request.prev, request.current)))
        }
    }

    private fun cached(key: CacheKey, compute: () -> EngineResult): EngineResult {
        val hit = cache.remove(key)
        if (hit != null) {
            cache[key] = hit
            cacheHits.incrementAndGet()
            return copyResult(hit.result)
        }
        cacheMisses.incrementAndGet()
        // Every result handed to a caller is a fresh copy, so the cached one can be stored
        // as computed instead of copying it twice per miss.
        val result = compute()
        // Incomplete results (exceptions, isKnown failure) must never be served as cache hits.
        if (result.complete) cacheStore(key, result)
        return copyResult(result)
    }

    private fun cacheStore(key: CacheKey, result: EngineResult) {
        val bytes = resultBytes(result)
        if (bytes > CACHE_MAX_BYTES) return
        val previous = cache.remove(key)
        if (previous != null) cacheBytes -= previous.bytes
        while (cache.isNotEmpty() && (cache.size >= CACHE_MAX_ENTRIES || cacheBytes + bytes > CACHE_MAX_BYTES)) {
            val eldestKey = cache.keys.first()
            val eldest = cache.remove(eldestKey) ?: break
            cacheBytes -= eldest.bytes
        }
        cache[key] = CacheEntry(result, bytes)
        cacheBytes += bytes
    }

    private fun copyResult(result: EngineResult): EngineResult = EngineResult(
        corrections = ArrayList(result.corrections),
        splits = ArrayList(result.splits),
        prefixes = ArrayList(result.prefixes),
        nextWords = ArrayList(result.nextWords),
        known = result.known,
        complete = result.complete,
    )

    private fun resultBytes(result: EngineResult): Long {
        // The complete flag is a constant-size boolean and does not enter the byte budget.
        var total = 0L
        for (item in result.corrections) total += utf8Length(item.text)
        for (item in result.splits) total += utf8Length(item.text)
        for (item in result.prefixes) total += utf8Length(item.text)
        for (item in result.nextWords) total += utf8Length(item.text)
        return total
    }

    // UTF-8 size without encoding the whole word to a throwaway array; lone surrogates
    // count as one byte like the '?' replacement of the JDK encoder.
    private fun utf8Length(text: String): Long {
        var total = 0L
        var index = 0
        val length = text.length
        while (index < length) {
            val codePoint = text.codePointAt(index)
            index += Character.charCount(codePoint)
            total += when {
                codePoint < 0x80 -> 1
                codePoint < 0x800 -> 2
                codePoint in 0xD800..0xDFFF -> 1
                codePoint < 0x10000 -> 3
                else -> 4
            }
        }
        return total
    }

    private fun clearCacheInternal() {
        cache.clear()
        cacheBytes = 0L
        cacheHits.set(0L)
        cacheMisses.set(0L)
    }

    private fun submit(task: () -> Unit) {
        try {
            executor.execute(task)
        } catch (t: Throwable) {
            // Executor already shut down (service destroyed): drop the task quietly.
        }
    }

    // Must run under requestLock: bumping the generation and cancelling the previous
    // queued prediction are one atomic step, so an older caller can never cancel the
    // pending task of a newer generation. Invariant: at most one prediction is running
    // and one latest valid request is pending; the latest request is always executed
    // and delivered unless superseded or closed. Mutations and isKnown callables are
    // not tracked here, so they are never cancelled.
    private fun invalidatePendingLocked(): Long {
        val gen = generation.incrementAndGet()
        pendingRequest?.cancel(false)
        pendingRequest = null
        return gen
    }

    private fun submitRequest(gen: Long, task: Runnable) {
        val future = try {
            executor.submit(task)
        } catch (t: Throwable) {
            // Executor already shut down (service destroyed): drop the task quietly.
            return
        }
        synchronized(requestLock) {
            // A newer request may have arrived while submitting; never keep it pending.
            if (generation.get() == gen) {
                pendingRequest = future
            } else {
                future.cancel(false)
            }
        }
    }

    companion object {
        const val MAX_RESULT_AGE_NANOS = 500_000_000L

        // Upper bound a caller waits for a synchronous isKnown query; on expiry the
        // queued task is cancelled and false is returned without blocking the UI.
        internal const val IS_KNOWN_TIMEOUT_MS = 500L

        // Stage codes carried in value on ENGINE_UNAVAILABLE_EXCEPTION.
        internal const val EXCEPTION_STAGE_LOAD = 1
        internal const val EXCEPTION_STAGE_PACK = 2
        internal const val EXCEPTION_STAGE_INIT = 3
        internal const val EXCEPTION_STAGE_PERSONALIZATION = 4

        private const val WORD_LONG_MIN_LETTERS = 7
        private const val WORD_MAX_EDITS_SHORT = 1
        private const val WORD_MAX_EDITS_LONG = 2
        private const val CACHE_MAX_ENTRIES = 32
        private const val CACHE_MAX_BYTES = 64L * 1024L

        /**
         * Adaptive edit budget aligned with the core: fewer than 7 code points allow one
         * edit (six-letter words stay conservative), 7 or more allow two.
         */
        internal fun maxEditsForWord(word: String): Int =
            if (word.codePointCount(0, word.length) >= WORD_LONG_MIN_LETTERS) {
                WORD_MAX_EDITS_LONG
            } else {
                WORD_MAX_EDITS_SHORT
            }
    }
}
