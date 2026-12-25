package primigenum.blood.keyboard

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

// Native bridge: every call is issued on the engine's single background thread.
interface BloodBackend {
    fun load(): Boolean
    fun init(packDir: String): Long
    fun predict(handle: Long, prefix: String): List<String>
    fun nextWords(handle: Long, prev: String, current: String): List<String>
    fun autocorrect(handle: Long, word: String, maxEdits: Int): String?
    fun suggestEx(
        handle: Long,
        word: String,
        prev: String,
        maxEdits: Int,
        wantAutocorrect: Boolean,
    ): List<SuggestExItem>
    fun close(handle: Long)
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
    external fun close(handle: Long)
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

    override fun nextWords(handle: Long, prev: String, current: String): List<String> =
        WireDecoder.parseLines(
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

    override fun close(handle: Long) {
        try {
            BloodNative.close(handle)
        } catch (t: Throwable) {
            // Closing must never throw into the engine thread.
        }
    }
}

/**
 * Serialized single-thread engine owner. Requests are generation-tagged: a newer
 * request makes older queued or in-flight results stale, and results older than
 * MAX_RESULT_AGE_NANOS are dropped. The UI never waits on this thread.
 */
class BloodEngine(
    private val backend: BloodBackend = JniBloodBackend(),
    private val postToMain: (Runnable) -> Unit = { it.run() },
    private val clockNanos: () -> Long = { System.nanoTime() },
) {
    enum class Status { IDLE, LOADING, READY, UNAVAILABLE }

    @Volatile
    var status: Status = Status.IDLE
        private set

    @Volatile
    private var handle: Long = 0L

    private val generation = AtomicLong(0L)
    private val closeStarted = AtomicBoolean(false)

    @Volatile
    private var closed = false

    private val executor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        LinkedBlockingQueue(),
    ) { runnable ->
        Thread(runnable, "blood-engine").apply { isDaemon = true }
    }

    private enum class CacheKind { WORD, NEXT }

    private data class CacheKey(
        val kind: CacheKind,
        val text: String,
        val prev: String,
        val wantAutocorrect: Boolean,
        val maxEdits: Int,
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

    fun start(packDirProvider: () -> String?) {
        if (closed || status != Status.IDLE) return
        status = Status.LOADING
        submit {
            clearCacheInternal()
            try {
                if (!backend.load()) {
                    status = Status.UNAVAILABLE
                    return@submit
                }
                val packDir = packDirProvider()
                if (packDir.isNullOrEmpty()) {
                    status = Status.UNAVAILABLE
                    return@submit
                }
                val initialized = backend.init(packDir)
                if (initialized == 0L) {
                    status = Status.UNAVAILABLE
                    return@submit
                }
                handle = initialized
                status = Status.READY
            } catch (t: Throwable) {
                status = Status.UNAVAILABLE
            }
        }
    }

    fun request(request: SuggestionRequest, callback: (SuggestionRequest, EngineResult) -> Unit) {
        val gen = generation.incrementAndGet()
        if (closed || request == SuggestionRequest.None || status == Status.IDLE || status == Status.UNAVAILABLE) {
            postToMain {
                if (generation.get() == gen) callback(request, EngineResult())
            }
            return
        }
        val startedAt = clockNanos()
        submit {
            if (generation.get() != gen) return@submit
            val result = if (status == Status.READY) runRequest(request) else EngineResult()
            val elapsed = clockNanos() - startedAt
            if (generation.get() != gen || elapsed > MAX_RESULT_AGE_NANOS) return@submit
            postToMain {
                if (generation.get() == gen) callback(request, result)
            }
        }
    }

    /**
     * Closes the engine on its own thread and stops accepting work. Repeated calls are
     * no-ops; the native close never runs on the caller thread, so a dead executor only
     * drops the task instead of blocking the UI.
     */
    fun close() {
        if (!closeStarted.compareAndSet(false, true)) return
        closed = true
        generation.incrementAndGet()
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

    private fun runRequest(request: SuggestionRequest): EngineResult {
        val activeHandle = handle
        if (activeHandle == 0L) return EngineResult()
        return try {
            when (request) {
                SuggestionRequest.None -> EngineResult()
                is SuggestionRequest.ForWord -> runWordRequest(activeHandle, request)
                is SuggestionRequest.ForNextWord -> runNextWordRequest(activeHandle, request)
            }
        } catch (t: Throwable) {
            EngineResult()
        }
    }

    private fun runWordRequest(activeHandle: Long, request: SuggestionRequest.ForWord): EngineResult {
        val maxEdits = maxEditsForWord(request.word)
        val key = CacheKey(CacheKind.WORD, request.word, request.prev, request.autocorrect, maxEdits)
        return cached(key) {
            val items = backend.suggestEx(
                activeHandle,
                request.word,
                request.prev,
                maxEdits,
                request.autocorrect,
            )
            EngineResult(
                corrections = items.filter { it.kind == SuggestionKind.CORRECTION },
                splits = items.filter { it.kind == SuggestionKind.SPLIT },
                prefixes = items.filter { it.kind == SuggestionKind.PREFIX },
            )
        }
    }

    private fun runNextWordRequest(activeHandle: Long, request: SuggestionRequest.ForNextWord): EngineResult {
        val key = CacheKey(CacheKind.NEXT, request.current, request.prev, false, 0)
        return cached(key) {
            EngineResult(nextWords = backend.nextWords(activeHandle, request.prev, request.current))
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
        val result = copyResult(compute())
        cacheStore(key, result)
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
    )

    private fun resultBytes(result: EngineResult): Long {
        var total = 0L
        for (item in result.corrections) total += item.text.toByteArray(Charsets.UTF_8).size.toLong()
        for (item in result.splits) total += item.text.toByteArray(Charsets.UTF_8).size.toLong()
        for (item in result.prefixes) total += item.text.toByteArray(Charsets.UTF_8).size.toLong()
        for (item in result.nextWords) total += item.toByteArray(Charsets.UTF_8).size.toLong()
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

    companion object {
        const val MAX_RESULT_AGE_NANOS = 500_000_000L
        private const val WORD_SHORT_MAX_LETTERS = 5
        private const val WORD_MAX_EDITS_SHORT = 1
        private const val WORD_MAX_EDITS_LONG = 2
        private const val CACHE_MAX_ENTRIES = 32
        private const val CACHE_MAX_BYTES = 64L * 1024L

        /**
         * Adaptive edit budget: words up to 5 letters allow 1 edit, longer words allow 2 so
         * typos in 6+ letter words still reach their candidate.
         */
        internal fun maxEditsForWord(word: String): Int =
            if (word.codePointCount(0, word.length) > WORD_SHORT_MAX_LETTERS) {
                WORD_MAX_EDITS_LONG
            } else {
                WORD_MAX_EDITS_SHORT
            }
    }
}
