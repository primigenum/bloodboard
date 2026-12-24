package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class BloodEngineTest {

    private class FakeBackend(
        var loadResult: Boolean = true,
        var handleValue: Long = 42L,
        var failInit: Boolean = false,
        var failLoad: Throwable? = null,
        var failSuggest: Throwable? = null,
    ) : BloodBackend {
        val calls = CopyOnWriteArrayList<String>()
        val closedHandles = CopyOnWriteArrayList<Long>()
        val closeThreads = CopyOnWriteArrayList<String>()
        var suggestResult = SuggestResult(prefixSuggestions = listOf("hola"), correction = "perro")
        var suggestHandler: ((String, Int, Boolean) -> SuggestResult)? = null
        var nextResult = listOf("muy", "los", "las")
        var onSuggest: () -> Unit = {}

        override fun load(): Boolean {
            calls.add("load")
            failLoad?.let { throw it }
            return loadResult
        }

        override fun init(packDir: String): Long {
            calls.add("init:$packDir")
            if (failInit) throw RuntimeException("init boom")
            return handleValue
        }

        override fun predict(handle: Long, prefix: String): List<String> {
            calls.add("predict:$handle:$prefix")
            return listOf("predict")
        }

        override fun nextWords(handle: Long, prev: String, current: String): List<String> {
            calls.add("next:$handle:$prev:$current")
            return nextResult
        }

        override fun autocorrect(handle: Long, word: String, maxEdits: Int): String? {
            calls.add("autocorrect:$handle:$word:$maxEdits")
            return "autocorrect"
        }

        override fun suggest(handle: Long, text: String, maxEdits: Int, wantAutocorrect: Boolean): SuggestResult {
            calls.add("suggest:$handle:$text:$maxEdits:$wantAutocorrect")
            onSuggest()
            failSuggest?.let { throw it }
            return suggestHandler?.invoke(text, maxEdits, wantAutocorrect) ?: suggestResult
        }

        override fun close(handle: Long) {
            calls.add("close:$handle")
            closedHandles.add(handle)
            closeThreads.add(Thread.currentThread().name)
        }
    }

    private fun directEngine(backend: FakeBackend): BloodEngine =
        BloodEngine(backend = backend, postToMain = { it.run() })

    private fun startReady(backend: FakeBackend): BloodEngine {
        val engine = directEngine(backend)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        return engine
    }

    private fun awaitUntil(timeoutMs: Long = 3000, condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        while (!condition() && System.nanoTime() < deadline) {
            Thread.sleep(5)
        }
        assertTrue("condition not met in ${timeoutMs}ms", condition())
    }

    private fun requestResult(engine: BloodEngine, request: SuggestionRequest): EngineResult {
        val latch = CountDownLatch(1)
        val holder = arrayOfNulls<EngineResult>(1)
        engine.request(request) { _, result ->
            holder[0] = result
            latch.countDown()
        }
        assertTrue("callback timed out for $request", latch.await(3, TimeUnit.SECONDS))
        return holder[0] ?: throw AssertionError("missing callback result")
    }

    private fun requestWord(engine: BloodEngine, word: String, autocorrect: Boolean): EngineResult =
        requestResult(engine, SuggestionRequest.ForWord(word, autocorrect))

    private fun requestNext(engine: BloodEngine, prev: String, current: String): EngineResult =
        requestResult(engine, SuggestionRequest.ForNextWord(prev, current))

    @Test
    fun startLoadsLibrariesInitsPackAndRunsWordRequestOnEngineThread() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        val callbacks = CopyOnWriteArrayList<String>()
        engine.start { "/data/user/0/primigenum.blood.keyboard/files/teclado_blood/lang/es" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        assertEquals("load", backend.calls[0])
        assertTrue(
            backend.calls.contains("init:/data/user/0/primigenum.blood.keyboard/files/teclado_blood/lang/es"),
        )

        engine.request(SuggestionRequest.ForWord("perrro", true)) { _, result ->
            callbacks.add("word:${result.prefixSuggestions}:${result.correction}")
        }
        awaitUntil { callbacks.size == 1 }
        assertEquals("word:[hola]:perro", callbacks[0])
        assertTrue(backend.calls.contains("suggest:42:perrro:2:true"))
        assertFalse(backend.calls.any { it.startsWith("predict:") || it.startsWith("autocorrect:") })
        engine.close()
    }

    @Test
    fun maxEditsAreAdaptiveForShortAndLongWords() {
        assertEquals(1, BloodEngine.maxEditsForWord("h"))
        assertEquals(1, BloodEngine.maxEditsForWord("hol"))
        assertEquals(1, BloodEngine.maxEditsForWord("perro"))
        assertEquals(2, BloodEngine.maxEditsForWord("perrro"))
        assertEquals(2, BloodEngine.maxEditsForWord("transcripcione"))
        assertEquals(1, BloodEngine.maxEditsForWord("café"))
        assertEquals(2, BloodEngine.maxEditsForWord("canción"))

        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hola", true)
        requestWord(engine, "perrro", true)
        assertTrue(backend.calls.contains("suggest:42:hola:1:true"))
        assertTrue(backend.calls.contains("suggest:42:perrro:2:true"))
        engine.close()
    }

    @Test
    fun nextWordRequestDoesNotCallPredictOrAutocorrect() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        val results = CopyOnWriteArrayList<List<String>>()
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        engine.request(SuggestionRequest.ForNextWord("son", "recomendaciones")) { _, result ->
            results.add(result.nextWords)
        }
        awaitUntil { results.size == 1 }
        assertEquals(listOf("muy", "los", "las"), results[0])
        assertTrue(backend.calls.contains("next:42:son:recomendaciones"))
        assertFalse(backend.calls.any { it.startsWith("predict:") })
        assertFalse(backend.calls.any { it.startsWith("autocorrect:") })
        assertFalse(backend.calls.any { it.startsWith("suggest:") })
        engine.close()
    }

    @Test
    fun missingLibraryOrFailedInitFallsBackToUnavailableWithoutCrash() {
        val noLib = FakeBackend(loadResult = false)
        val engine = directEngine(noLib)
        val results = CopyOnWriteArrayList<String>()
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        engine.request(SuggestionRequest.ForWord("hol", true)) { _, result ->
            results.add(result.prefixSuggestions.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
        assertFalse(noLib.calls.any { it.startsWith("init:") })
        engine.close()

        val badInit = FakeBackend(handleValue = 0L)
        val engine2 = directEngine(badInit)
        engine2.start { "/pack" }
        awaitUntil { engine2.status == BloodEngine.Status.UNAVAILABLE }
        engine2.close()

        val throwing = FakeBackend(failInit = true)
        val engine3 = directEngine(throwing)
        engine3.start { "/pack" }
        awaitUntil { engine3.status == BloodEngine.Status.UNAVAILABLE }
        engine3.close()
    }

    @Test
    fun backendLoadThrowFallsBackToUnavailableWithoutCrash() {
        val backend = FakeBackend(failLoad = UnsatisfiedLinkError("native load exploded"))
        val engine = directEngine(backend)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        assertTrue(backend.calls.contains("load"))
        assertFalse(backend.calls.any { it.startsWith("init:") })
        engine.close()
    }

    @Test
    fun newRequestDiscardsInFlightStaleResult() {
        val backend = FakeBackend()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        backend.onSuggest = {
            if (firstStarted.count == 1L) {
                firstStarted.countDown()
                releaseFirst.await(3, TimeUnit.SECONDS)
            }
        }
        val engine = directEngine(backend)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        val callbacks = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", false)) { request, _ ->
            callbacks.add("stale:${(request as SuggestionRequest.ForWord).word}")
        }
        assertTrue(firstStarted.await(3, TimeUnit.SECONDS))
        engine.request(SuggestionRequest.ForWord("hola", false)) { request, result ->
            callbacks.add("fresh:${(request as SuggestionRequest.ForWord).word}:${result.prefixSuggestions}")
        }
        releaseFirst.countDown()
        awaitUntil { callbacks.any { it.startsWith("fresh:") } }
        Thread.sleep(50)
        assertFalse(callbacks.any { it.startsWith("stale:") })
        assertTrue(callbacks.contains("fresh:hola:[hola]"))
        engine.close()
    }

    @Test
    fun resultOlderThanCeilingIsDropped() {
        var now = 0L
        val backend = FakeBackend()
        val engine = BloodEngine(
            backend = backend,
            postToMain = { it.run() },
            clockNanos = { now },
        )
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        backend.onSuggest = { now += BloodEngine.MAX_RESULT_AGE_NANOS + 1 }
        val callbacks = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", false)) { _, _ -> callbacks.add("late") }
        awaitUntil { backend.calls.any { it.startsWith("suggest:") } }
        Thread.sleep(100)
        assertTrue(callbacks.isEmpty())
        engine.close()
    }

    @Test
    fun closeRunsOnEngineThreadAndIsIdempotent() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        engine.close()
        awaitUntil { backend.closedHandles.contains(42L) }
        awaitUntil { engine.status == BloodEngine.Status.IDLE }
        engine.close()
        Thread.sleep(20)
        assertEquals(1, backend.closedHandles.size)
        // Requests after close do not crash and return empty results.
        val results = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", true)) { _, result ->
            results.add(result.prefixSuggestions.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
    }

    @Test
    fun closeRunsNativeCloseOnEngineThreadNotCaller() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        val callerThread = Thread.currentThread().name
        engine.close()
        awaitUntil { backend.closedHandles.isNotEmpty() }
        assertEquals(listOf("blood-engine"), backend.closeThreads)
        assertFalse(backend.closeThreads.contains(callerThread))
        awaitUntil { engine.status == BloodEngine.Status.IDLE }
    }

    @Test
    fun startAndRequestAfterCloseAreDroppedWithoutBackendCalls() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        engine.close()
        awaitUntil { engine.status == BloodEngine.Status.IDLE }
        backend.calls.clear()

        engine.start { "/other" }
        Thread.sleep(20)
        assertTrue(backend.calls.isEmpty())
        assertEquals(BloodEngine.Status.IDLE, engine.status)

        val results = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", true)) { _, result ->
            results.add(result.prefixSuggestions.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
        assertTrue(backend.calls.isEmpty())

        engine.close()
        Thread.sleep(20)
        assertEquals(1, backend.closedHandles.size)
    }

    @Test
    fun closeClearsCacheAndStats() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        requestWord(engine, "hol", false)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        engine.close()
        awaitUntil { engine.status == BloodEngine.Status.IDLE }
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())
    }

    @Test
    fun backendExceptionDuringSuggestReturnsEmptyResultWithoutCrash() {
        val backend = FakeBackend(failSuggest = RuntimeException("suggest boom"))
        val engine = startReady(backend)
        val result = requestWord(engine, "hol", false)
        assertTrue(result.prefixSuggestions.isEmpty())
        assertNull(result.correction)
        assertTrue(result.nextWords.isEmpty())
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun suggestUnsatisfiedLinkErrorReturnsEmptyResultWithoutCrash() {
        val backend = FakeBackend(failSuggest = UnsatisfiedLinkError("native suggest missing"))
        val engine = startReady(backend)
        val result = requestWord(engine, "hol", true)
        assertTrue(result.prefixSuggestions.isEmpty())
        assertNull(result.correction)
        assertEquals(BloodEngine.Status.READY, engine.status)
        assertTrue(backend.calls.contains("suggest:42:hol:1:true"))
        engine.close()
    }

    @Test
    fun realJniBackendFailsGracefullyWithoutNativeLibrariesOnHost() {
        val backend = JniBloodBackend()
        assertFalse(backend.load())
        val engine = BloodEngine(backend = backend, postToMain = { it.run() })
        engine.start { "/nonexistent" }
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        val results = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", true)) { _, result ->
            results.add(result.prefixSuggestions.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
        engine.close()
    }

    @Test
    fun negativeRawHandlesArePassedThroughUnchanged() {
        val rawHandle = -1234567890123456789L
        val backend = FakeBackend(handleValue = rawHandle)
        val engine = startReady(backend)
        val results = CopyOnWriteArrayList<List<String>>()
        engine.request(SuggestionRequest.ForWord("hol", false)) { _, result ->
            results.add(result.prefixSuggestions)
        }
        awaitUntil { results.size == 1 }
        assertEquals(listOf("hola"), results[0])
        assertTrue(backend.calls.contains("suggest:$rawHandle:hol:1:false"))
        engine.close()
        awaitUntil { backend.closedHandles.contains(rawHandle) }
    }

    @Test
    fun packDirProviderFailureLeavesEngineUnavailable() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        engine.start { throw RuntimeException("seed failed") }
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        assertFalse(backend.calls.any { it.startsWith("init:") })
        engine.close()
    }

    @Test
    fun missingInstalledPackReturnsUnavailableWithoutInit() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        engine.start { null }
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        assertTrue(backend.calls.contains("load"))
        assertFalse(backend.calls.any { it.startsWith("init:") })
        val results = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("hol", true)) { _, result ->
            results.add(result.prefixSuggestions.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
        engine.close()
    }

    @Test
    fun everyWordKeystrokeMakesOneSuggestCall() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, want ->
            SuggestResult(listOf("hola"), if (want) "perro" else null)
        }
        val engine = startReady(backend)
        backend.calls.clear()
        for ((word, want) in listOf("h" to false, "ho" to false, "hol" to true)) {
            val result = requestWord(engine, word, want)
            assertEquals(listOf("hola"), result.prefixSuggestions)
            if (want) assertEquals("perro", result.correction) else assertNull(result.correction)
        }
        val suggestCalls = backend.calls.filter { it.startsWith("suggest:") }
        assertEquals(
            listOf(
                "suggest:42:h:1:false",
                "suggest:42:ho:1:false",
                "suggest:42:hol:1:true",
            ),
            suggestCalls,
        )
        assertFalse(backend.calls.any { it.startsWith("predict:") || it.startsWith("autocorrect:") })
        engine.close()
    }

    @Test
    fun shortWordUsesSuggestWithoutAutocorrect() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, want ->
            SuggestResult(listOf("hola"), if (want) "hoy" else null)
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val request = SuggestionPolicy.plan(
            TextContext(currentWord = "ho", prevWord = "", lastWord = ""),
            EditorFlags(),
            autocorrectEnabled = true,
            autocorrectSuppressed = false,
        )
        assertEquals(SuggestionRequest.ForWord("ho", false), request)
        val result = requestResult(engine, request)
        assertNull(result.correction)
        assertTrue(backend.calls.contains("suggest:42:ho:1:false"))
        engine.close()
    }

    @Test
    fun autocorrectDisabledUsesSuggestWithoutAutocorrect() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, want ->
            SuggestResult(listOf("perro"), if (want) "perro" else null)
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val request = SuggestionPolicy.plan(
            TextContext(currentWord = "perrro", prevWord = "", lastWord = ""),
            EditorFlags(),
            autocorrectEnabled = false,
            autocorrectSuppressed = false,
        )
        assertEquals(SuggestionRequest.ForWord("perrro", false), request)
        val result = requestResult(engine, request)
        assertNull(result.correction)
        assertTrue(backend.calls.contains("suggest:42:perrro:2:false"))
        engine.close()
    }

    @Test
    fun autocorrectSuppressedUsesSuggestWithoutAutocorrect() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, want ->
            SuggestResult(listOf("perro"), if (want) "perro" else null)
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val request = SuggestionPolicy.plan(
            TextContext(currentWord = "perrro", prevWord = "", lastWord = ""),
            EditorFlags(),
            autocorrectEnabled = true,
            autocorrectSuppressed = true,
        )
        assertEquals(SuggestionRequest.ForWord("perrro", false), request)
        val result = requestResult(engine, request)
        assertNull(result.correction)
        assertTrue(backend.calls.contains("suggest:42:perrro:2:false"))
        engine.close()
    }

    @Test
    fun cacheHitReturnsSafeCopyAndSkipsBackend() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestWord(engine, "hol", true)
        assertEquals(listOf("hola"), first.prefixSuggestions)
        assertEquals("perro", first.correction)
        @Suppress("UNCHECKED_CAST")
        (first.prefixSuggestions as MutableList<String>).add("mutated")
        backend.suggestResult = SuggestResult(listOf("changed"), "changed")
        val second = requestWord(engine, "hol", true)
        assertEquals(listOf("hola"), second.prefixSuggestions)
        assertEquals("perro", second.correction)
        assertEquals(1, backend.calls.count { it.startsWith("suggest:") })
        assertFalse(first.prefixSuggestions === second.prefixSuggestions)
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun cacheSeparatesWantAutocorrect() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, want ->
            SuggestResult(listOf("perro"), if (want) "perro" else null)
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val noFix = requestWord(engine, "perrro", false)
        assertNull(noFix.correction)
        val fixed = requestWord(engine, "perrro", true)
        assertEquals("perro", fixed.correction)
        assertEquals(2, backend.calls.count { it.startsWith("suggest:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        val noFixAgain = requestWord(engine, "perrro", false)
        assertNull(noFixAgain.correction)
        assertEquals(2, backend.calls.count { it.startsWith("suggest:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 2), engine.cacheStats())
        engine.close()
    }

    @Test
    fun cacheLruEvictsOldestBeyondCapacity() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        for (i in 0 until 32) {
            requestWord(engine, "w$i", false)
        }
        assertEquals(32, backend.calls.count { it.startsWith("suggest:") })
        requestWord(engine, "w0", false)
        assertEquals(32, backend.calls.count { it.startsWith("suggest:") })
        requestWord(engine, "w32", false)
        assertEquals(33, backend.calls.count { it.startsWith("suggest:") })
        requestWord(engine, "w0", false)
        assertEquals(33, backend.calls.count { it.startsWith("suggest:") })
        requestWord(engine, "w1", false)
        assertEquals(34, backend.calls.count { it.startsWith("suggest:") })
        assertEquals(BloodEngine.CacheStats(hits = 2, misses = 34), engine.cacheStats())
        engine.close()
    }

    @Test
    fun cacheClearsOnExplicitClearCache() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hol", false)
        requestWord(engine, "hol", false)
        assertEquals(1, backend.calls.count { it.startsWith("suggest:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.clearCache()
        requestWord(engine, "hol", false)
        assertEquals(2, backend.calls.count { it.startsWith("suggest:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun nextWordRequestIsCached() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestNext(engine, "son", "recomendaciones")
        val second = requestNext(engine, "son", "recomendaciones")
        assertEquals(listOf("muy", "los", "las"), first.nextWords)
        assertEquals(first.nextWords, second.nextWords)
        assertEquals(1, backend.calls.count { it.startsWith("next:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun suggestionChipsSuppressCorrectionWhenLongerPrefixExists() {
        val backend = FakeBackend()
        backend.suggestHandler = { text, _, want ->
            when (text) {
                "hol" -> SuggestResult(listOf("hola"), if (want) "hoy" else null)
                "perrro" -> SuggestResult(emptyList(), if (want) "perro" else null)
                else -> SuggestResult()
            }
        }
        val engine = startReady(backend)
        val holRequest = SuggestionRequest.ForWord("hol", true)
        val holResult = requestResult(engine, holRequest)
        assertNull(SuggestionPolicy.effectiveCorrection("hol", holResult))
        assertEquals(
            listOf(SuggestionChip("hola", SuggestionKind.PREFIX)),
            SuggestionPolicy.buildChips(holRequest, holResult),
        )
        val typoRequest = SuggestionRequest.ForWord("perrro", true)
        val typoResult = requestResult(engine, typoRequest)
        assertEquals("perro", SuggestionPolicy.effectiveCorrection("perrro", typoResult))
        assertEquals(
            listOf(SuggestionChip("perro", SuggestionKind.CORRECTION)),
            SuggestionPolicy.buildChips(typoRequest, typoResult),
        )
        engine.close()
    }
}
