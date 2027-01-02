package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class BloodEngineTest {

    private fun prefix(text: String) = SuggestExItem(SuggestionKind.PREFIX, text)

    private fun correction(text: String, score: Long = 0L, auto: Boolean = false) =
        SuggestExItem(SuggestionKind.CORRECTION, text, score, auto)

    private fun split(text: String, score: Long = 0L) =
        SuggestExItem(SuggestionKind.SPLIT, text, score, false)

    private class FakeBackend(
        var loadResult: Boolean = true,
        var handleValue: Long = 42L,
        var failInit: Boolean = false,
        var failLoad: Throwable? = null,
        var failSuggest: Throwable? = null,
        var failIsKnown: Throwable? = null,
        var failMutation: Throwable? = null,
        var personalizationResult: Boolean = true,
        var failPersonalization: Throwable? = null,
    ) : BloodBackend {
        val calls = CopyOnWriteArrayList<String>()
        val closedHandles = CopyOnWriteArrayList<Long>()
        val closeThreads = CopyOnWriteArrayList<String>()
        var suggestResult = listOf(
            SuggestExItem(SuggestionKind.PREFIX, "hola"),
            SuggestExItem(SuggestionKind.CORRECTION, "perro"),
        )
        var suggestHandler: ((String, String, String, Int, Boolean) -> List<SuggestExItem>)? = null
        var nextResult: List<NextWord> = mutableListOf(NextWord("muy"), NextWord("los"), NextWord("las"))
        var onSuggest: () -> Unit = {}
        var onClose: () -> Unit = {}
        var knownResult: Boolean = false
        var userAddResult: AddWordResult = AddWordResult.ADDED
        val userAddByWord = HashMap<String, AddWordResult>()
        var userClearResult: Boolean = true
        var learnResult: Boolean = true
        var learnClearResult: Boolean = true
        var userAddThrowFor: String? = null
        var learnThrowFor: String? = null
        val knownThreads = CopyOnWriteArrayList<String>()
        val mutationThreads = CopyOnWriteArrayList<String>()
        val personalizationThreads = CopyOnWriteArrayList<String>()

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

        override fun nextWords(handle: Long, prev: String, current: String): List<NextWord> {
            calls.add("next:$handle:$prev:$current")
            return nextResult
        }

        override fun autocorrect(handle: Long, word: String, maxEdits: Int): String? {
            calls.add("autocorrect:$handle:$word:$maxEdits")
            return "autocorrect"
        }

        override fun suggestEx(
            handle: Long,
            word: String,
            prev: String,
            maxEdits: Int,
            wantAutocorrect: Boolean,
        ): List<SuggestExItem> {
            calls.add("suggestEx:$handle:$word:$prev:$maxEdits:$wantAutocorrect")
            return suggestHandler?.invoke(word, prev, "", maxEdits, wantAutocorrect) ?: suggestResult
        }

        override fun suggestExCtx(
            handle: Long,
            word: String,
            prev1: String,
            prev2: String,
            maxEdits: Int,
            wantAutocorrect: Boolean,
        ): List<SuggestExItem> {
            calls.add("suggestExCtx:$handle:$word:$prev1:$prev2:$maxEdits:$wantAutocorrect")
            onSuggest()
            failSuggest?.let { throw it }
            return suggestHandler?.invoke(word, prev1, prev2, maxEdits, wantAutocorrect) ?: suggestResult
        }

        override fun close(handle: Long) {
            calls.add("close:$handle")
            closedHandles.add(handle)
            closeThreads.add(Thread.currentThread().name)
            onClose()
        }

        override fun isKnown(handle: Long, word: String): Boolean {
            calls.add("isKnown:$handle:$word")
            knownThreads.add(Thread.currentThread().name)
            failIsKnown?.let { throw it }
            return knownResult
        }

        override fun userAdd(handle: Long, word: String): AddWordResult {
            calls.add("userAdd:$handle:$word")
            mutationThreads.add(Thread.currentThread().name)
            failMutation?.let { throw it }
            userAddThrowFor?.let { if (word == it) throw RuntimeException("userAdd item boom") }
            return userAddByWord[word] ?: userAddResult
        }

        override fun userClear(handle: Long): Boolean {
            calls.add("userClear:$handle")
            mutationThreads.add(Thread.currentThread().name)
            failMutation?.let { throw it }
            return userClearResult
        }

        override fun learn(
            handle: Long,
            prev2: String,
            prev1: String,
            next: String,
            delta: Int,
        ): Boolean {
            calls.add("learn:$handle:$prev2:$prev1:$next:$delta")
            mutationThreads.add(Thread.currentThread().name)
            failMutation?.let { throw it }
            learnThrowFor?.let { if (next == it) throw RuntimeException("learn item boom") }
            return learnResult
        }

        override fun learnClear(handle: Long): Boolean {
            calls.add("learnClear:$handle")
            mutationThreads.add(Thread.currentThread().name)
            failMutation?.let { throw it }
            return learnClearResult
        }

        override fun setPersonalization(handle: Long, enabled: Boolean): Boolean {
            calls.add("setPersonalization:$handle:$enabled")
            personalizationThreads.add(Thread.currentThread().name)
            failPersonalization?.let { throw it }
            return personalizationResult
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

    private fun knownPack(lexicon: String): InstalledKnownWords {
        val fold = ('a'..'z').joinToString(",", prefix = "[", postfix = "]") { c ->
            "{\"from\":\"${c.uppercaseChar()}\",\"to\":\"$c\"}"
        }
        val upper = ('a'..'z').joinToString(",", prefix = "[", postfix = "]") { c ->
            "{\"from\":\"$c\",\"to\":\"${c.uppercaseChar()}\"}"
        }
        val rules = "{\"schema_version\":1,\"word_chars\":\"abcdefghijklmnopqrstuvwxyz'\"," +
            "\"fold\":$fold,\"upper\":$upper,\"accept_capitalized\":true," +
            "\"accept_uppercase\":true,\"accent_edit_cost\":1,\"max_suggestions\":10," +
            "\"max_edits_cap\":4,\"plural_rules\":[{\"from\":\"s\",\"to\":\"\"}]}"
        return InstalledKnownWords.fromPackSources(listOf(PackSource(rules, lexicon)))
    }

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
            callbacks.add(
                "word:${result.prefixes.map { it.text }}:${result.corrections.map { it.text }}",
            )
        }
        awaitUntil { callbacks.size == 1 }
        assertEquals("word:[hola]:[perro]", callbacks[0])
        assertTrue(backend.calls.contains("suggestExCtx:42:perrro:::2:true"))
        assertFalse(backend.calls.any { it.startsWith("predict:") || it.startsWith("autocorrect:") })
        engine.close()
    }

    @Test
    fun maxEditsAreAdaptiveForShortAndLongWords() {
        assertEquals(1, BloodEngine.maxEditsForWord(""))
        assertEquals(1, BloodEngine.maxEditsForWord("h"))
        assertEquals(1, BloodEngine.maxEditsForWord("ho"))
        assertEquals(1, BloodEngine.maxEditsForWord("hol"))
        // Four or more code points allow two edits, aligned with the core.
        assertEquals(2, BloodEngine.maxEditsForWord("hola"))
        assertEquals(2, BloodEngine.maxEditsForWord("perro"))
        assertEquals(2, BloodEngine.maxEditsForWord("perrro"))
        assertEquals(2, BloodEngine.maxEditsForWord("perrros"))
        assertEquals(2, BloodEngine.maxEditsForWord("transcripcione"))
        assertEquals(2, BloodEngine.maxEditsForWord("café"))
        assertEquals(2, BloodEngine.maxEditsForWord("música"))
        assertEquals(2, BloodEngine.maxEditsForWord("canción"))
        // Code points, not UTF-16 units, decide the boundary (surrogate pair counts once).
        assertEquals(1, BloodEngine.maxEditsForWord("ab\uD83D\uDE00"))
        assertEquals(2, BloodEngine.maxEditsForWord("abc\uD83D\uDE00"))
        assertEquals(2, BloodEngine.maxEditsForWord("abcdef\uD83D\uDE00"))
        assertEquals(2, BloodEngine.maxEditsForWord("a".repeat(32)))
        assertEquals(2, BloodEngine.maxEditsForWord("a".repeat(32) + "\uD83D\uDE00"))

        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hola", true)
        requestWord(engine, "perrro", true)
        requestWord(engine, "perrros", true)
        assertTrue(backend.calls.contains("suggestExCtx:42:hola:::2:true"))
        assertTrue(backend.calls.contains("suggestExCtx:42:perrro:::2:true"))
        assertTrue(backend.calls.contains("suggestExCtx:42:perrros:::2:true"))
        engine.close()
    }

    @Test
    fun wordRequestGroupsItemsAndPassesPreviousContextToBackendAndCache() {
        val backend = FakeBackend()
        backend.suggestHandler = { word, prev, _, _, _ ->
            if (word == "vion" && prev == "un") {
                listOf(correction("avión", 950, true), prefix("viento"))
            } else {
                listOf(correction("avión", 950, false), split("vi on"), prefix("viento"))
            }
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val withContext = requestResult(engine, SuggestionRequest.ForWord("vion", true, "un"))
        assertEquals(listOf(correction("avión", 950, true)), withContext.corrections)
        assertTrue(withContext.splits.isEmpty())
        assertEquals(listOf(prefix("viento")), withContext.prefixes)
        val withoutContext = requestResult(engine, SuggestionRequest.ForWord("vion", true))
        assertEquals(listOf(correction("avión", 950, false)), withoutContext.corrections)
        assertEquals(listOf(split("vi on")), withoutContext.splits)
        assertTrue(backend.calls.contains("suggestExCtx:42:vion:un::2:true"))
        assertTrue(backend.calls.contains("suggestExCtx:42:vion:::2:true"))
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        engine.close()
    }

    @Test
    fun wordRequestPassesPrev1AndPrev2ToBackend() {
        val backend = FakeBackend()
        backend.suggestHandler = { word, prev1, prev2, _, _ ->
            if (word == "t" && prev1 == "que" && prev2 == "hola") {
                listOf(prefix("tal"))
            } else {
                emptyList()
            }
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val result = requestResult(engine, SuggestionRequest.ForWord("t", false, "que", "hola"))
        assertEquals(listOf(prefix("tal")), result.prefixes)
        assertTrue(backend.calls.contains("suggestExCtx:42:t:que:hola:1:false"))
        assertFalse(backend.calls.any { it.startsWith("suggestEx:") })
        engine.close()
    }

    @Test
    fun cacheSeparatesPrev2ContextAndHitsOnRepeat() {
        val backend = FakeBackend()
        backend.suggestHandler = { word, _, prev2, _, _ ->
            when {
                word == "t" && prev2 == "hola" -> listOf(prefix("tal"))
                word == "t" -> listOf(prefix("tú"))
                else -> emptyList()
            }
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestResult(engine, SuggestionRequest.ForWord("t", false, "que", "hola"))
        val second = requestResult(engine, SuggestionRequest.ForWord("t", false, "que", "de"))
        assertEquals(listOf("tal"), first.prefixes.map { it.text })
        assertEquals(listOf("tú"), second.prefixes.map { it.text })
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        val repeat = requestResult(engine, SuggestionRequest.ForWord("t", false, "que", "hola"))
        assertEquals(listOf("tal"), repeat.prefixes.map { it.text })
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 2), engine.cacheStats())
        assertTrue(backend.calls.contains("suggestExCtx:42:t:que:hola:1:false"))
        assertTrue(backend.calls.contains("suggestExCtx:42:t:que:de:1:false"))
        engine.close()
    }

    @Test
    fun missingPrev2IsSentEmptyToBackend() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestResult(engine, SuggestionRequest.ForWord("hola", true, "que"))
        assertTrue(backend.calls.contains("suggestExCtx:42:hola:que::2:true"))
        engine.close()
    }

    @Test
    fun contextualBackendEmptyOrThrowingLeavesEngineReady() {
        val empty = FakeBackend()
        empty.suggestHandler = { _, _, _, _, _ -> emptyList() }
        val engine = startReady(empty)
        val result = requestResult(engine, SuggestionRequest.ForWord("t", false, "que", "hola"))
        assertTrue(result.corrections.isEmpty() && result.splits.isEmpty() && result.prefixes.isEmpty())
        assertTrue(empty.calls.contains("suggestExCtx:42:t:que:hola:1:false"))
        engine.close()

        val failing = FakeBackend(failSuggest = UnsatisfiedLinkError("suggestExCtx missing"))
        val engine2 = startReady(failing)
        val failed = requestResult(engine2, SuggestionRequest.ForWord("t", false, "que", "hola"))
        assertTrue(failed.prefixes.isEmpty())
        assertEquals(BloodEngine.Status.READY, engine2.status)
        assertTrue(failing.calls.contains("suggestExCtx:42:t:que:hola:1:false"))
        engine2.close()
    }

    @Test
    fun nextWordRequestDoesNotCallPredictOrAutocorrect() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        val results = CopyOnWriteArrayList<List<NextWord>>()
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        engine.request(SuggestionRequest.ForNextWord("son", "recomendaciones")) { _, result ->
            results.add(result.nextWords)
        }
        awaitUntil { results.size == 1 }
        assertEquals(listOf(NextWord("muy"), NextWord("los"), NextWord("las")), results[0])
        assertTrue(backend.calls.contains("next:42:son:recomendaciones"))
        assertFalse(backend.calls.any { it.startsWith("predict:") })
        assertFalse(backend.calls.any { it.startsWith("autocorrect:") })
        assertFalse(backend.calls.any { it.startsWith("suggestExCtx:") })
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
            results.add(result.prefixes.toString())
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
            callbacks.add("fresh:${(request as SuggestionRequest.ForWord).word}:${result.prefixes.map { it.text }}")
        }
        releaseFirst.countDown()
        awaitUntil { callbacks.any { it.startsWith("fresh:") } }
        Thread.sleep(50)
        assertFalse(callbacks.any { it.startsWith("stale:") })
        assertTrue(callbacks.contains("fresh:hola:[hola]"))
        engine.close()
    }

    @Test
    fun queuedStaleRequestIsCancelledAndOnlyLatestIsDelivered() {
        val backend = FakeBackend()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        backend.suggestHandler = { word, _, _, _, _ ->
            if (word == "uno") {
                firstStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
            }
            listOf(prefix("p:$word"))
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val events = CopyOnWriteArrayList<String>()
        val latest = CountDownLatch(1)
        engine.request(SuggestionRequest.ForWord("uno", false)) { _, _ -> events.add("uno") }
        assertTrue(firstStarted.await(3, TimeUnit.SECONDS))
        engine.request(SuggestionRequest.ForWord("dos", false)) { _, _ -> events.add("dos") }
        engine.request(SuggestionRequest.ForWord("tres", false)) { request, result ->
            events.add("tres:${(request as SuggestionRequest.ForWord).word}:${result.prefixes.map { it.text }}")
            latest.countDown()
        }
        releaseFirst.countDown()
        assertTrue(latest.await(3, TimeUnit.SECONDS))
        assertTrue(backend.calls.any { it.startsWith("suggestExCtx:42:uno:") })
        assertFalse(backend.calls.any { it.startsWith("suggestExCtx:42:dos:") })
        assertTrue(backend.calls.any { it.startsWith("suggestExCtx:42:tres:") })
        assertEquals(listOf("tres:tres:[p:tres]"), events.toList())
        engine.close()
    }

    @Test
    fun burstKeepsOnlyLatestPendingRequestAndPreservesQueuedLearn() {
        val backend = FakeBackend()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        backend.suggestHandler = { word, _, _, _, _ ->
            if (word == "w0") {
                firstStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
            }
            listOf(prefix("p:$word"))
        }
        val engine = startReady(backend)
        backend.calls.clear()
        backend.mutationThreads.clear()
        val events = CopyOnWriteArrayList<String>()
        val latest = CountDownLatch(1)
        engine.request(SuggestionRequest.ForWord("w0", false)) { _, _ -> events.add("w0") }
        assertTrue(firstStarted.await(3, TimeUnit.SECONDS))
        engine.request(SuggestionRequest.ForWord("w1", false)) { _, _ -> events.add("w1") }
        val learnDone = CountDownLatch(1)
        engine.learn("a", "b", "c", 1) { ok ->
            events.add("learn:$ok")
            learnDone.countDown()
        }
        for (word in listOf("w2", "w3", "w4")) {
            engine.request(SuggestionRequest.ForWord(word, false)) { _, result ->
                events.add("$word:${result.prefixes.map { it.text }}")
                if (word == "w4") latest.countDown()
            }
        }
        releaseFirst.countDown()
        assertTrue(latest.await(3, TimeUnit.SECONDS))
        assertTrue(learnDone.await(3, TimeUnit.SECONDS))
        val suggestWords = backend.calls
            .filter { it.startsWith("suggestExCtx:") }
            .map { it.split(":").getOrNull(2) }
        assertEquals(listOf("w0", "w4"), suggestWords)
        assertTrue(backend.calls.contains("learn:42:a:b:c:1"))
        assertEquals(listOf("blood-engine"), backend.mutationThreads)
        assertEquals(listOf("learn:true", "w4:[p:w4]"), events.toList())
        engine.close()
    }

    @Test
    fun concurrentRequestsWhileEngineBusyDeliverExactlyOneLatestResult() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        val threads = 16
        val iterations = 150
        val pool = Executors.newFixedThreadPool(threads) { runnable ->
            Thread(runnable, "blood-engine-requester").apply { isDaemon = true }
        }
        val blockStarted = AtomicReference<CountDownLatch>()
        val blockRelease = AtomicReference<CountDownLatch>()
        backend.suggestHandler = { word, _, _, _, _ ->
            if (word.startsWith("blocker")) {
                blockStarted.get().countDown()
                blockRelease.get().await(5, TimeUnit.SECONDS)
            }
            listOf(prefix("p:$word"))
        }
        try {
            for (iteration in 0 until iterations) {
                val started = CountDownLatch(1)
                val release = CountDownLatch(1)
                blockStarted.set(started)
                blockRelease.set(release)
                engine.request(SuggestionRequest.ForWord("blocker$iteration", false)) { _, _ -> }
                assertTrue("iteration $iteration blocker start", started.await(3, TimeUnit.SECONDS))
                val begin = CountDownLatch(1)
                val enqueued = CountDownLatch(threads)
                val delivered = CountDownLatch(1)
                val got = CopyOnWriteArrayList<String>()
                for (t in 0 until threads) {
                    val word = "it$iteration-t$t"
                    pool.execute {
                        begin.await(3, TimeUnit.SECONDS)
                        engine.request(SuggestionRequest.ForWord(word, false)) { request, result ->
                            got.add(
                                "${(request as SuggestionRequest.ForWord).word}:${result.prefixes.map { it.text }}",
                            )
                            delivered.countDown()
                        }
                        enqueued.countDown()
                    }
                }
                begin.countDown()
                assertTrue("iteration $iteration enqueue", enqueued.await(3, TimeUnit.SECONDS))
                release.countDown()
                assertTrue(
                    "iteration $iteration: no callback delivered (got=$got)",
                    delivered.await(3, TimeUnit.SECONDS),
                )
                // Drain the engine through one serial request: any orphan pending task
                // queued before it would run (and deliver its callback) first.
                requestResult(engine, SuggestionRequest.ForWord("drain$iteration", false))
                assertEquals("iteration $iteration: got=$got", 1, got.size)
                assertTrue(
                    "iteration $iteration: got=$got",
                    got[0].startsWith("it$iteration-t") && got[0].contains(":[p:it$iteration-t"),
                )
            }
        } finally {
            pool.shutdownNow()
            blockRelease.get()?.countDown()
            engine.close()
        }
    }

    @Test
    fun closeCancelsQueuedPendingRequestAndCloseStillRunsLast() {
        val backend = FakeBackend()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        backend.suggestHandler = { word, _, _, _, _ ->
            if (word == "uno") {
                firstStarted.countDown()
                assertTrue(releaseFirst.await(3, TimeUnit.SECONDS))
            }
            listOf(prefix("p:$word"))
        }
        val engine = startReady(backend)
        val closeDone = CountDownLatch(1)
        backend.onClose = { closeDone.countDown() }
        backend.calls.clear()
        val delivered = CopyOnWriteArrayList<String>()
        engine.request(SuggestionRequest.ForWord("uno", false)) { _, _ -> delivered.add("uno") }
        assertTrue(firstStarted.await(3, TimeUnit.SECONDS))
        engine.request(SuggestionRequest.ForWord("dos", false)) { _, _ -> delivered.add("dos") }
        engine.close()
        releaseFirst.countDown()
        assertTrue(closeDone.await(3, TimeUnit.SECONDS))
        val suggestWords = backend.calls
            .filter { it.startsWith("suggestExCtx:") }
            .map { it.split(":").getOrNull(2) }
        assertEquals(listOf("uno"), suggestWords)
        assertTrue(delivered.isEmpty())
        assertEquals(listOf("blood-engine"), backend.closeThreads)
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
        awaitUntil { backend.calls.any { it.startsWith("suggestExCtx:") } }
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
            results.add(result.prefixes.toString())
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
            results.add(result.prefixes.toString())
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
    fun suggestFailuresReturnEmptyResultWithoutCrash() {
        for (failure in listOf(
            RuntimeException("suggest boom"),
            UnsatisfiedLinkError("native suggest missing"),
        )) {
            val backend = FakeBackend(failSuggest = failure)
            val engine = startReady(backend)
            val result = requestWord(engine, "hol", true)
            assertTrue(result.prefixes.isEmpty())
            assertTrue(result.corrections.isEmpty())
            assertTrue(result.splits.isEmpty())
            assertTrue(result.nextWords.isEmpty())
            assertEquals(BloodEngine.Status.READY, engine.status)
            assertTrue(backend.calls.contains("suggestExCtx:42:hol:::1:true"))
            engine.close()
        }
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
            results.add(result.prefixes.toString())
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
        val results = CopyOnWriteArrayList<List<SuggestExItem>>()
        engine.request(SuggestionRequest.ForWord("hol", false)) { _, result ->
            results.add(result.prefixes)
        }
        awaitUntil { results.size == 1 }
        assertEquals(listOf(prefix("hola")), results[0])
        assertTrue(backend.calls.contains("suggestExCtx:$rawHandle:hol:::1:false"))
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
            results.add(result.prefixes.toString())
        }
        awaitUntil { results.size == 1 }
        assertEquals("[]", results[0])
        engine.close()
    }

    @Test
    fun everyWordKeystrokeMakesOneSuggestCall() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, _, _, want ->
            listOf(prefix("hola")) + if (want) listOf(correction("perro")) else emptyList()
        }
        val engine = startReady(backend)
        backend.calls.clear()
        for ((word, want) in listOf("h" to false, "ho" to true, "hol" to true)) {
            val result = requestWord(engine, word, want)
            assertEquals(listOf("hola"), result.prefixes.map { it.text })
            if (want) {
                assertEquals(listOf("perro"), result.corrections.map { it.text })
            } else {
                assertTrue(result.corrections.isEmpty())
            }
        }
        val suggestCalls = backend.calls.filter { it.startsWith("suggestExCtx:") }
        assertEquals(
            listOf(
                "suggestExCtx:42:h:::1:false",
                "suggestExCtx:42:ho:::1:true",
                "suggestExCtx:42:hol:::1:true",
            ),
            suggestCalls,
        )
        assertFalse(backend.calls.any { it.startsWith("predict:") || it.startsWith("autocorrect:") })
        engine.close()
    }

    @Test
    fun plansRequestCorrectionsFromTwoScalarsAndNotForOne() {
        // Corrections are planned from two scalars; one-scalar words still skip them.
        val cases = listOf("h" to false, "ho" to true, "perrro" to true, "transcripcione" to true)
        for ((word, want) in cases) {
            val backend = FakeBackend()
            backend.suggestHandler = { _, _, _, _, requestWant ->
                listOf(prefix("perro")) + if (requestWant) listOf(correction("perro")) else emptyList()
            }
            val engine = startReady(backend)
            backend.calls.clear()
            val request = SuggestionPolicy.plan(
                TextContext(currentWord = word, prevWord = "", lastWord = ""),
                EditorFlags(),
            )
            assertEquals(SuggestionRequest.ForWord(word, want), request)
            val result = requestResult(engine, request)
            if (want) {
                assertEquals(listOf("perro"), result.corrections.map { it.text })
            } else {
                assertTrue(result.corrections.isEmpty())
            }
            val maxEdits = if (word == "h" || word == "ho") 1 else 2
            assertTrue(backend.calls.contains("suggestExCtx:42:$word:::$maxEdits:$want"))
            engine.close()
        }
    }

    @Test
    fun cacheHitReturnsSafeCopyAndSkipsBackend() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestWord(engine, "hol", true)
        assertEquals(listOf("hola"), first.prefixes.map { it.text })
        assertEquals(listOf("perro"), first.corrections.map { it.text })
        @Suppress("UNCHECKED_CAST")
        (first.prefixes as MutableList<SuggestExItem>).add(prefix("mutated"))
        backend.suggestResult = listOf(SuggestExItem(SuggestionKind.PREFIX, "changed"), correction("changed"))
        val second = requestWord(engine, "hol", true)
        assertEquals(listOf("hola"), second.prefixes.map { it.text })
        assertEquals(listOf("perro"), second.corrections.map { it.text })
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertFalse(first.prefixes === second.prefixes)
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun cachedNextWordsDoNotAliasTheBackendList() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestNext(engine, "hola", "que")
        assertEquals(listOf("muy", "los", "las"), first.nextWords.map { it.text })
        // A backend may reuse its returned list; the cache must keep its own snapshot
        // and hand out a fresh copy on every hit.
        @Suppress("UNCHECKED_CAST")
        (backend.nextResult as MutableList<NextWord>).clear()
        val second = requestNext(engine, "hola", "que")
        assertEquals(listOf("muy", "los", "las"), second.nextWords.map { it.text })
        assertFalse(first.nextWords === second.nextWords)
        assertEquals(1, backend.calls.count { it.startsWith("next:") })
        engine.close()
    }

    @Test
    fun cacheSeparatesWantAutocorrect() {
        val backend = FakeBackend()
        backend.suggestHandler = { _, _, _, _, want ->
            listOf(prefix("perro")) + if (want) listOf(correction("perro")) else emptyList()
        }
        val engine = startReady(backend)
        backend.calls.clear()
        val noFix = requestWord(engine, "perrro", false)
        assertTrue(noFix.corrections.isEmpty())
        val fixed = requestWord(engine, "perrro", true)
        assertEquals(listOf("perro"), fixed.corrections.map { it.text })
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        val noFixAgain = requestWord(engine, "perrro", false)
        assertTrue(noFixAgain.corrections.isEmpty())
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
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
        assertEquals(32, backend.calls.count { it.startsWith("suggestExCtx:") })
        requestWord(engine, "w0", false)
        assertEquals(32, backend.calls.count { it.startsWith("suggestExCtx:") })
        requestWord(engine, "w32", false)
        assertEquals(33, backend.calls.count { it.startsWith("suggestExCtx:") })
        requestWord(engine, "w0", false)
        assertEquals(33, backend.calls.count { it.startsWith("suggestExCtx:") })
        requestWord(engine, "w1", false)
        assertEquals(34, backend.calls.count { it.startsWith("suggestExCtx:") })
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
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.clearCache()
        requestWord(engine, "hol", false)
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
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
        assertEquals(listOf(NextWord("muy"), NextWord("los"), NextWord("las")), first.nextWords)
        assertEquals(first.nextWords, second.nextWords)
        assertEquals(1, backend.calls.count { it.startsWith("next:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun suggestionChipsSuppressCorrectionWhenLongerPrefixExists() {
        val backend = FakeBackend()
        // Known words: this test covers correction/prefix priority, not the unknown-word ADD chip.
        backend.knownResult = true
        backend.suggestHandler = { text, _, _, _, want ->
            when (text) {
                "hol" -> listOf(prefix("hola")) + if (want) listOf(correction("hoy")) else emptyList()
                "perrro" -> if (want) listOf(correction("perro")) else emptyList()
                else -> emptyList()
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
        assertEquals(correction("perro"), SuggestionPolicy.effectiveCorrection("perrro", typoResult))
        assertEquals(
            listOf(SuggestionChip("perro", SuggestionKind.CORRECTION)),
            SuggestionPolicy.buildChips(typoRequest, typoResult),
        )
        engine.close()
    }

    private fun mutateAndAwait(call: ((Boolean) -> Unit) -> Unit): Boolean {
        val results = CopyOnWriteArrayList<Boolean>()
        val latch = CountDownLatch(1)
        call { ok ->
            results.add(ok)
            latch.countDown()
        }
        assertTrue("mutation callback timed out", latch.await(3, TimeUnit.SECONDS))
        return results[0]
    }

    private fun addWordAndAwait(call: ((AddWordResult) -> Unit) -> Unit): AddWordResult {
        val results = CopyOnWriteArrayList<AddWordResult>()
        val latch = CountDownLatch(1)
        call { result ->
            results.add(result)
            latch.countDown()
        }
        assertTrue("addWord callback timed out", latch.await(3, TimeUnit.SECONDS))
        return results[0]
    }

    @Test
    fun wordRequestReportsKnownAndCacheHitSkipsIsKnown() {
        val backend = FakeBackend()
        backend.knownResult = true
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestWord(engine, "hola", true)
        assertTrue(first.known)
        assertTrue(backend.calls.contains("isKnown:42:hola"))
        assertEquals(listOf("blood-engine"), backend.knownThreads)
        val second = requestWord(engine, "hola", true)
        assertTrue(second.known)
        assertEquals(1, backend.calls.count { it.startsWith("isKnown:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun unknownWordAndIsKnownFailureKeepSuggestions() {
        val unknown = FakeBackend()
        unknown.knownResult = false
        val engine = startReady(unknown)
        val result = requestWord(engine, "hol", false)
        assertFalse(result.known)
        assertEquals(listOf(prefix("hola")), result.prefixes)
        engine.close()

        val failing = FakeBackend(failIsKnown = RuntimeException("isKnown boom"))
        val engine2 = startReady(failing)
        val failed = requestWord(engine2, "hol", false)
        assertFalse(failed.known)
        assertEquals(listOf(prefix("hola")), failed.prefixes)
        assertEquals(listOf(correction("perro")), failed.corrections)
        assertEquals(BloodEngine.Status.READY, engine2.status)
        engine2.close()
    }

    @Test
    fun nextWordRequestDoesNotQueryKnown() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val result = requestNext(engine, "son", "recomendaciones")
        assertEquals(listOf(NextWord("muy"), NextWord("los"), NextWord("las")), result.nextWords)
        assertFalse(backend.calls.any { it.startsWith("isKnown:") })
        engine.close()
    }

    @Test
    fun nextWordOriginSurvivesCacheCopies() {
        val backend = FakeBackend()
        backend.nextResult = listOf(
            NextWord("hola", ChipOrigin.USER),
            NextWord("bola", ChipOrigin.LEARNED),
        )
        val engine = startReady(backend)
        backend.calls.clear()
        val first = requestNext(engine, "son", "recomendaciones")
        val second = requestNext(engine, "son", "recomendaciones")
        assertEquals(
            listOf(NextWord("hola", ChipOrigin.USER), NextWord("bola", ChipOrigin.LEARNED)),
            first.nextWords,
        )
        assertEquals(first.nextWords, second.nextWords)
        assertEquals(1, backend.calls.count { it.startsWith("next:") })
        engine.close()
    }

    @Test
    fun userAddUserClearLearnAndLearnClearHitBackendAndClearCache() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hol", false)
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        backend.knownResult = true

        assertEquals(AddWordResult.ADDED, addWordAndAwait { done -> engine.userAdd("Xkopr", done) })
        assertTrue(backend.calls.contains("userAdd:42:Xkopr"))
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())
        val afterAdd = requestWord(engine, "hol", false)
        assertTrue(afterAdd.known)
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(2, backend.calls.count { it.startsWith("isKnown:") })

        assertTrue(mutateAndAwait { done -> engine.userClear(done) })
        assertTrue(backend.calls.contains("userClear:42"))
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())

        assertTrue(mutateAndAwait { done -> engine.learn("que", "ha", "funcionado", 2, done) })
        assertTrue(backend.calls.contains("learn:42:que:ha:funcionado:2"))
        assertTrue(mutateAndAwait { done -> engine.learn("que", "ha", "funcionado", onDone = done) })
        assertTrue(backend.calls.contains("learn:42:que:ha:funcionado:1"))
        assertTrue(mutateAndAwait { done -> engine.learnClear(done) })
        assertTrue(backend.calls.contains("learnClear:42"))

        assertEquals(setOf("blood-engine"), backend.mutationThreads.toSet())
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun addWordResultFromNativeMapsTriStateAndUnknownCodes() {
        assertEquals(AddWordResult.ADDED, AddWordResult.fromNative(1))
        assertEquals(AddWordResult.NOOP, AddWordResult.fromNative(0))
        assertEquals(AddWordResult.REJECTED, AddWordResult.fromNative(-1))
        assertEquals(AddWordResult.REJECTED, AddWordResult.fromNative(-7))
        assertEquals(AddWordResult.REJECTED, AddWordResult.fromNative(2))
    }

    @Test
    fun userAddPropagatesTriStateAndOnlyAddedClearsCache() {
        val backend = FakeBackend()
        backend.userAddByWord["procesador"] = AddWordResult.NOOP
        backend.userAddByWord["bad"] = AddWordResult.REJECTED
        val engine = startReady(backend)
        backend.calls.clear()
        backend.knownResult = true

        requestWord(engine, "hol", false)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())

        // A no-op and a rejection must not touch the cache: the next identical
        // request still hits it without querying the backend again.
        assertEquals(AddWordResult.NOOP, addWordAndAwait { done -> engine.userAdd("procesador", done) })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        assertEquals(AddWordResult.REJECTED, addWordAndAwait { done -> engine.userAdd("bad", done) })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        requestWord(engine, "hol", false)
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })

        // Only an accepted add invalidates the cache.
        assertEquals(AddWordResult.ADDED, addWordAndAwait { done -> engine.userAdd("nueva", done) })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())
        assertEquals(
            setOf("userAdd:42:procesador", "userAdd:42:bad", "userAdd:42:nueva"),
            backend.calls.filter { it.startsWith("userAdd:") }.toSet(),
        )
        assertEquals(setOf("blood-engine"), backend.mutationThreads.toSet())
        engine.close()
    }

    @Test
    fun mutationFailureAndNotReadyReturnFalseWithoutBackendCalls() {
        val idle = FakeBackend()
        val idleEngine = directEngine(idle)
        assertEquals(AddWordResult.REJECTED, addWordAndAwait { done -> idleEngine.userAdd("Xkopr", done) })
        assertFalse(mutateAndAwait { done -> idleEngine.userClear(done) })
        assertFalse(mutateAndAwait { done -> idleEngine.learn("a", "b", "c", 1, done) })
        assertFalse(mutateAndAwait { done -> idleEngine.learnClear(done) })
        assertTrue(idle.calls.isEmpty())
        idleEngine.close()

        val unavailable = FakeBackend(loadResult = false)
        val unavailableEngine = directEngine(unavailable)
        unavailableEngine.start { "/pack" }
        awaitUntil { unavailableEngine.status == BloodEngine.Status.UNAVAILABLE }
        unavailable.calls.clear()
        assertEquals(AddWordResult.REJECTED, addWordAndAwait { done -> unavailableEngine.userAdd("Xkopr", done) })
        assertTrue(unavailable.calls.isEmpty())
        unavailableEngine.close()

        val failing = FakeBackend(failMutation = RuntimeException("mutation boom"))
        val engine = startReady(failing)
        assertEquals(AddWordResult.REJECTED, addWordAndAwait { done -> engine.userAdd("Xkopr", done) })
        assertFalse(mutateAndAwait { done -> engine.userClear(done) })
        assertFalse(mutateAndAwait { done -> engine.learn("a", "b", "c", 1, done) })
        assertFalse(mutateAndAwait { done -> engine.learnClear(done) })
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun isKnownDelegatesWhenReadyAndFailsClosedOtherwise() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        backend.knownResult = true
        assertTrue(engine.isKnown("hola"))
        assertTrue(backend.calls.contains("isKnown:42:hola"))
        backend.knownResult = false
        assertFalse(engine.isKnown("nueva"))
        assertTrue(backend.calls.contains("isKnown:42:nueva"))
        assertEquals(listOf("blood-engine", "blood-engine"), backend.knownThreads)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())
        engine.close()
        backend.calls.clear()
        assertFalse(engine.isKnown("hola"))
        assertFalse(backend.calls.any { it.startsWith("isKnown:") })
        assertEquals(2, backend.knownThreads.size)

        val throwing = startReady(FakeBackend(failIsKnown = RuntimeException("isKnown boom")))
        assertEquals(BloodEngine.Status.READY, throwing.status)
        assertFalse(throwing.isKnown("hola"))
        throwing.close()

        val idleBackend = FakeBackend()
        val idle = directEngine(idleBackend)
        assertFalse(idle.isKnown("hola"))
        assertTrue(idleBackend.calls.isEmpty())
        idle.close()

        val unavailableBackend = FakeBackend(loadResult = false)
        val unavailable = directEngine(unavailableBackend)
        unavailable.start { "/pack" }
        awaitUntil { unavailable.status == BloodEngine.Status.UNAVAILABLE }
        unavailableBackend.calls.clear()
        assertFalse(unavailable.isKnown("hola"))
        assertTrue(unavailableBackend.calls.isEmpty())
        unavailable.close()

        val closedBackend = FakeBackend()
        val closed = directEngine(closedBackend)
        closed.close()
        assertFalse(closed.isKnown("hola"))
        assertTrue(closedBackend.calls.isEmpty())
    }

    @Test
    fun isKnownFromEngineThreadRunsInlineWithoutDeadlock() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.knownResult = true
        val nested = CopyOnWriteArrayList<Boolean>()
        backend.onSuggest = { nested.add(engine.isKnown("anidada")) }
        backend.calls.clear()
        backend.knownThreads.clear()
        val result = requestWord(engine, "hola", false)
        assertEquals(listOf(prefix("hola")), result.prefixes)
        assertEquals(listOf(true), nested)
        assertTrue(backend.calls.contains("isKnown:42:anidada"))
        assertTrue(backend.knownThreads.isNotEmpty())
        assertEquals(setOf("blood-engine"), backend.knownThreads.toSet())
        engine.close()
    }

    @Test
    fun isKnownTimesOutWhenEngineBusyAndCancelledTaskNeverCallsBackend() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.knownResult = true
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        backend.onSuggest = {
            entered.countDown()
            assertTrue(release.await(3, TimeUnit.SECONDS))
        }
        backend.calls.clear()
        backend.knownThreads.clear()
        engine.request(SuggestionRequest.ForWord("hola", false)) { _, _ -> }
        assertTrue(entered.await(3, TimeUnit.SECONDS))
        val caller = Thread.currentThread().name

        val startedAt = System.nanoTime()
        val result = engine.isKnown("nueva")
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
        assertFalse(result)
        assertTrue(elapsedMs >= BloodEngine.IS_KNOWN_TIMEOUT_MS - 20)
        assertTrue(elapsedMs < 3_000)
        assertFalse(backend.knownThreads.contains(caller))
        assertTrue(backend.knownThreads.isEmpty())
        assertFalse(backend.calls.any { it.startsWith("isKnown:") })

        release.countDown()
        // The in-flight request completes on the engine thread (its result is dropped
        // for age), but the cancelled isKnown task never reaches the backend.
        awaitUntil { backend.calls.contains("isKnown:42:hola") }
        assertFalse(backend.calls.contains("isKnown:42:nueva"))
        assertEquals(setOf("blood-engine"), backend.knownThreads.toSet())
        engine.close()
    }

    @Test
    fun setPersonalizationIsAppliedAtStartBeforeReady() {
        val backend = FakeBackend()
        val engine = directEngine(backend)
        engine.setPersonalization(false)
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        val initIndex = backend.calls.indexOfFirst { it.startsWith("init:") }
        val personalIndex = backend.calls.indexOf("setPersonalization:42:false")
        assertTrue(initIndex >= 0 && personalIndex > initIndex)
        assertEquals(listOf("blood-engine"), backend.personalizationThreads)
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun setPersonalizationRuntimeClearsCacheAndOrdersQueuedRequests() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hol", false)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        backend.calls.clear()

        engine.setPersonalization(false)
        requestWord(engine, "hol", false)
        val disabledAt = backend.calls.indexOf("setPersonalization:42:false")
        val firstSuggestAt = backend.calls.indexOfFirst { it.startsWith("suggestExCtx:") }
        assertTrue(disabledAt >= 0 && disabledAt < firstSuggestAt)
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.Status.READY, engine.status)

        engine.setPersonalization(true)
        requestWord(engine, "hol", false)
        val enabledAt = backend.calls.indexOf("setPersonalization:42:true")
        val lastSuggestAt = backend.calls.indexOfLast { it.startsWith("suggestExCtx:") }
        assertTrue(enabledAt > firstSuggestAt && enabledAt < lastSuggestAt)
        assertEquals(2, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun disablingPersonalizationFailureFailsClosedUnavailable() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        backend.personalizationResult = false
        engine.setPersonalization(false)
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        backend.calls.clear()
        val result = requestWord(engine, "hol", false)
        assertFalse(result.known)
        assertTrue(result.prefixes.isEmpty())
        assertTrue(backend.calls.isEmpty())
        engine.close()

        val throwing = FakeBackend(failPersonalization = RuntimeException("personal boom"))
        val engine2 = startReady(throwing)
        assertEquals(BloodEngine.Status.READY, engine2.status)
        engine2.setPersonalization(false)
        awaitUntil { engine2.status == BloodEngine.Status.UNAVAILABLE }
        engine2.close()

        val startFail = FakeBackend(personalizationResult = false)
        val engine3 = directEngine(startFail)
        engine3.setPersonalization(false)
        engine3.start { "/pack" }
        awaitUntil { engine3.status == BloodEngine.Status.UNAVAILABLE }
        assertTrue(startFail.calls.contains("setPersonalization:42:false"))
        engine3.close()
    }

    @Test
    fun enablingPersonalizationFailureIsIgnored() {
        val backend = FakeBackend(personalizationResult = false)
        val engine = startReady(backend)
        assertEquals(BloodEngine.Status.READY, engine.status)
        assertTrue(backend.calls.contains("setPersonalization:42:true"))
        engine.setPersonalization(true)
        val result = requestWord(engine, "hol", false)
        assertEquals(listOf(prefix("hola")), result.prefixes)
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun startInvokesOnReadyOnceThroughPostToMain() {
        val backend = FakeBackend()
        val pending = CopyOnWriteArrayList<Runnable>()
        val postThreads = CopyOnWriteArrayList<String>()
        val engine = BloodEngine(
            backend = backend,
            postToMain = {
                postThreads.add(Thread.currentThread().name)
                pending.add(it)
            },
        )
        val ready = CopyOnWriteArrayList<Boolean>()
        engine.start({ "/pack" }) { ready.add(it) }
        awaitUntil { pending.size == 1 }
        assertTrue(ready.isEmpty())
        assertEquals(listOf("blood-engine"), postThreads)
        pending.forEach { it.run() }
        assertEquals(listOf(true), ready)
        pending.clear()
        Thread.sleep(20)
        assertTrue(pending.isEmpty())
        assertEquals(listOf(true), ready)
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun startReportsFalseOnLoadFailureInitFailureAndWhenClosed() {
        val failing = FakeBackend(loadResult = false)
        val failedEngine = directEngine(failing)
        val failed = CopyOnWriteArrayList<Boolean>()
        failedEngine.start({ "/pack" }) { failed.add(it) }
        awaitUntil { failed.isNotEmpty() }
        assertEquals(listOf(false), failed)
        assertEquals(BloodEngine.Status.UNAVAILABLE, failedEngine.status)
        failedEngine.close()

        val initFailing = FakeBackend(failInit = true)
        val initEngine = directEngine(initFailing)
        val initDone = CopyOnWriteArrayList<Boolean>()
        initEngine.start({ "/pack" }) { initDone.add(it) }
        awaitUntil { initDone.isNotEmpty() }
        assertEquals(listOf(false), initDone)
        assertEquals(BloodEngine.Status.UNAVAILABLE, initEngine.status)
        initEngine.close()

        val backend = FakeBackend()
        val closed = directEngine(backend)
        closed.close()
        val closedDone = CopyOnWriteArrayList<Boolean>()
        closed.start({ "/pack" }) { closedDone.add(it) }
        assertEquals(listOf(false), closedDone)
        assertTrue(backend.calls.isEmpty())
    }

    @Test
    fun replayPersonalClearsAppliesRowsAndClearsCacheInOneEngineTask() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        requestWord(engine, "hol", false)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        backend.calls.clear()

        val done = CopyOnWriteArrayList<Boolean>()
        val doneThreads = CopyOnWriteArrayList<String>()
        engine.replayPersonal(
            listOf("Xkopr", "GitHub"),
            listOf(
                LearningEntry("que", "hola", "mundo", 0, 20_000L),
                LearningEntry("", "hola", "mundo", 5_000_000, 20_000L),
            ),
        ) {
            doneThreads.add(Thread.currentThread().name)
            done.add(it)
        }
        awaitUntil { done.size == 1 }
        assertEquals(listOf(true), done)
        assertEquals(listOf("blood-engine"), doneThreads)
        assertEquals(
            listOf(
                "userClear:42",
                "learnClear:42",
                "userAdd:42:Xkopr",
                "userAdd:42:GitHub",
                "learn:42:que:hola:mundo:1",
                "learn:42::hola:mundo:1000000",
            ),
            backend.calls,
        )
        assertEquals(setOf("blood-engine"), backend.mutationThreads.toSet())
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 0), engine.cacheStats())
        // The replay cleared the cache, so the same request misses again.
        requestWord(engine, "hol", false)
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        assertEquals(BloodEngine.Status.READY, engine.status)
        engine.close()
    }

    @Test
    fun replayPersonalUsesEffectiveDecayedCountsFromEntriesForReplay() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        backend.calls.clear()
        val stored = listOf(
            LearningEntry("", "hola", "mundo", 8, 20_000L),
            LearningEntry("", "hola", "casa", 1, 20_000L),
        )
        val done = CopyOnWriteArrayList<Boolean>()
        engine.replayPersonal(
            emptyList(),
            LearningStore.entriesForReplay(stored, 20_030L),
        ) { done.add(it) }
        awaitUntil { done.size == 1 }
        assertEquals(listOf(true), done)
        // 8 at day 20_000 is worth 4 at day 20_030 and the row worth 1 has decayed to 0.
        assertEquals(
            listOf(
                "userClear:42",
                "learnClear:42",
                "learn:42::hola:mundo:4",
            ),
            backend.calls,
        )
        engine.close()
    }

    @Test
    fun replayPersonalSkipsFailedRowsAndFailsOnClearException() {
        val backend = FakeBackend()
        backend.userAddThrowFor = "bad"
        backend.learnThrowFor = "boom"
        val engine = startReady(backend)
        backend.calls.clear()
        val done = CopyOnWriteArrayList<Boolean>()
        engine.replayPersonal(
            listOf("ok1", "bad", "ok2"),
            listOf(
                LearningEntry("", "hola", "boom", 2, 20_000L),
                LearningEntry("", "hola", "fine", 3, 20_000L),
            ),
        ) { done.add(it) }
        awaitUntil { done.size == 1 }
        assertEquals(listOf(true), done)
        assertEquals(
            listOf(
                "userClear:42",
                "learnClear:42",
                "userAdd:42:ok1",
                "userAdd:42:bad",
                "userAdd:42:ok2",
                "learn:42::hola:boom:2",
                "learn:42::hola:fine:3",
            ),
            backend.calls,
        )
        engine.close()

        val clearFailing = FakeBackend(failMutation = RuntimeException("clear boom"))
        val clearEngine = startReady(clearFailing)
        clearFailing.calls.clear()
        val clearDone = CopyOnWriteArrayList<Boolean>()
        clearEngine.replayPersonal(
            listOf("Xkopr"),
            listOf(LearningEntry("", "hola", "mundo", 1, 20_000L)),
        ) { clearDone.add(it) }
        awaitUntil { clearDone.size == 1 }
        assertEquals(listOf(false), clearDone)
        assertEquals(listOf("userClear:42"), clearFailing.calls)
        clearEngine.close()
    }

    @Test
    fun replayPersonalCountsTriStateAndEmitsReplayDiagnostics() {
        val backend = FakeBackend()
        backend.userAddByWord["a"] = AddWordResult.ADDED
        backend.userAddByWord["b"] = AddWordResult.NOOP
        backend.userAddByWord["c"] = AddWordResult.REJECTED
        backend.userAddThrowFor = "boom"
        val events = CopyOnWriteArrayList<Triple<DiagEvent, Int, Int>>()
        val engine = BloodEngine(
            backend = backend,
            postToMain = { it.run() },
            onDiag = { event, value, detail -> events.add(Triple(event, value, detail)) },
        )
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        assertNull(engine.lastReplayStats)
        events.clear()
        backend.calls.clear()

        val done = CopyOnWriteArrayList<Boolean>()
        engine.replayPersonal(
            listOf("a", "b", "c", "boom"),
            listOf(LearningEntry("", "hola", "mundo", 1, 20_000L)),
        ) { done.add(it) }
        awaitUntil { done.size == 1 }

        assertEquals(listOf(true), done)
        assertEquals(BloodEngine.ReplayPersonalStats(added = 1, noop = 1, rejected = 2), engine.lastReplayStats)
        assertEquals(
            listOf(
                Triple(DiagEvent.REPLAY_PERSONAL, 1, 1),
                Triple(DiagEvent.REPLAY_PERSONAL_REJECTED, 2, 0),
            ),
            events.toList(),
        )
        engine.close()
    }

    @Test
    fun replayPersonalWithoutReadyEngineOrClosedReportsFalseWithoutBackendCalls() {
        val idleBackend = FakeBackend()
        val idle = directEngine(idleBackend)
        val idleDone = CopyOnWriteArrayList<Boolean>()
        idle.replayPersonal(
            listOf("Xkopr"),
            listOf(LearningEntry("", "hola", "mundo", 1, 20_000L)),
        ) { idleDone.add(it) }
        awaitUntil { idleDone.size == 1 }
        assertEquals(listOf(false), idleDone)
        assertTrue(idleBackend.calls.isEmpty())
        idle.close()

        val unavailableBackend = FakeBackend(loadResult = false)
        val unavailable = directEngine(unavailableBackend)
        unavailable.start { "/pack" }
        awaitUntil { unavailable.status == BloodEngine.Status.UNAVAILABLE }
        unavailableBackend.calls.clear()
        val unavailableDone = CopyOnWriteArrayList<Boolean>()
        unavailable.replayPersonal(emptyList(), emptyList()) { unavailableDone.add(it) }
        awaitUntil { unavailableDone.size == 1 }
        assertEquals(listOf(false), unavailableDone)
        assertTrue(unavailableBackend.calls.isEmpty())
        unavailable.close()

        val closedBackend = FakeBackend()
        val closed = directEngine(closedBackend)
        closed.close()
        val closedDone = CopyOnWriteArrayList<Boolean>()
        closed.replayPersonal(listOf("Xkopr"), emptyList()) { closedDone.add(it) }
        awaitUntil { closedDone.size == 1 }
        assertEquals(listOf(false), closedDone)
        assertTrue(closedBackend.calls.isEmpty())
    }

    private fun runStartDiag(
        backend: FakeBackend,
        packDir: () -> String? = { "/pack" },
        prepare: (BloodEngine) -> Unit = {},
    ): Pair<List<Boolean>, List<Triple<DiagEvent, Int, Int>>> {
        val events = CopyOnWriteArrayList<Triple<DiagEvent, Int, Int>>()
        val engine = BloodEngine(
            backend = backend,
            postToMain = { it.run() },
            onDiag = { event, value, detail -> events.add(Triple(event, value, detail)) },
        )
        prepare(engine)
        val done = CopyOnWriteArrayList<Boolean>()
        engine.start(packDir) { done.add(it) }
        awaitUntil { done.isNotEmpty() }
        engine.close()
        return done.toList() to events.toList()
    }

    @Test
    fun startDiagnosticsReportReadyAndEachUnavailableReason() {
        val (readyDone, readyEvents) = runStartDiag(FakeBackend())
        assertEquals(listOf(true), readyDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_READY, 0, 0)), readyEvents)

        val (loadDone, loadEvents) = runStartDiag(FakeBackend(loadResult = false))
        assertEquals(listOf(false), loadDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_LOAD, 0, 0)), loadEvents)

        val (nullPackDone, nullPackEvents) = runStartDiag(FakeBackend(), packDir = { null })
        assertEquals(listOf(false), nullPackDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_PACK, 0, 0)), nullPackEvents)

        val (emptyPackDone, emptyPackEvents) = runStartDiag(FakeBackend(), packDir = { "" })
        assertEquals(listOf(false), emptyPackDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_PACK, 0, 0)), emptyPackEvents)

        val (initDone, initEvents) = runStartDiag(FakeBackend(handleValue = 0L))
        assertEquals(listOf(false), initDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_INIT, 0, 0)), initEvents)

        val (personalDone, personalEvents) = runStartDiag(
            FakeBackend(personalizationResult = false),
            prepare = { it.setPersonalization(false) },
        )
        assertEquals(listOf(false), personalDone)
        assertEquals(
            listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_PERSONALIZATION, 0, 0)),
            personalEvents,
        )

        // Failing to enable personalization stays tolerated by design: READY, no unavailable event.
        val (toleratedDone, toleratedEvents) = runStartDiag(FakeBackend(personalizationResult = false))
        assertEquals(listOf(true), toleratedDone)
        assertEquals(listOf(Triple(DiagEvent.ENGINE_READY, 0, 0)), toleratedEvents)
    }

    @Test
    fun startDiagnosticsReportExceptionStageForThrownFailures() {
        val (loadDone, loadEvents) = runStartDiag(
            FakeBackend(failLoad = UnsatisfiedLinkError("native load exploded")),
        )
        assertEquals(listOf(false), loadDone)
        assertEquals(
            listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_EXCEPTION, BloodEngine.EXCEPTION_STAGE_LOAD, 0)),
            loadEvents,
        )

        val (packDone, packEvents) = runStartDiag(
            FakeBackend(),
            packDir = { throw IllegalStateException("pack provider exploded") },
        )
        assertEquals(listOf(false), packDone)
        assertEquals(
            listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_EXCEPTION, BloodEngine.EXCEPTION_STAGE_PACK, 0)),
            packEvents,
        )

        val (initDone, initEvents) = runStartDiag(FakeBackend(failInit = true))
        assertEquals(listOf(false), initDone)
        assertEquals(
            listOf(Triple(DiagEvent.ENGINE_UNAVAILABLE_EXCEPTION, BloodEngine.EXCEPTION_STAGE_INIT, 0)),
            initEvents,
        )
    }

    @Test
    fun personalizationFailureAtRuntimeEmitsUnavailableEvent() {
        val backend = FakeBackend()
        val events = CopyOnWriteArrayList<Triple<DiagEvent, Int, Int>>()
        val engine = BloodEngine(
            backend = backend,
            postToMain = { it.run() },
            onDiag = { event, value, detail -> events.add(Triple(event, value, detail)) },
        )
        engine.start { "/pack" }
        awaitUntil { engine.status == BloodEngine.Status.READY }
        assertEquals(listOf(Triple(DiagEvent.ENGINE_READY, 0, 0)), events.toList())

        backend.personalizationResult = false
        engine.setPersonalization(false)
        awaitUntil { engine.status == BloodEngine.Status.UNAVAILABLE }
        awaitUntil { events.size == 2 }
        assertEquals(
            listOf(
                Triple(DiagEvent.ENGINE_READY, 0, 0),
                Triple(DiagEvent.ENGINE_UNAVAILABLE_PERSONALIZATION, 0, 0),
            ),
            events.toList(),
        )
        engine.close()
    }

    @Test
    fun throwingDiagnosticSinkNeverBreaksStartOrRequests() {
        val backend = FakeBackend()
        val engine = BloodEngine(
            backend = backend,
            postToMain = { it.run() },
            onDiag = { _, _, _ -> throw IllegalStateException("diag boom") },
        )
        val done = CopyOnWriteArrayList<Boolean>()
        engine.start({ "/pack" }) { done.add(it) }
        awaitUntil { done.isNotEmpty() }
        assertEquals(listOf(true), done)
        assertEquals(BloodEngine.Status.READY, engine.status)
        assertEquals("[hola]:[perro]", requestWord(engine, "perrro", true).let {
            "${it.prefixes.map { p -> p.text }}:${it.corrections.map { c -> c.text }}"
        })
        engine.close()
    }

    @Test
    fun throwingSuggestExCtxReturnsIncompleteResultAndIsNotCached() {
        val backend = FakeBackend(failSuggest = RuntimeException("suggest boom"))
        val engine = startReady(backend)
        val failed = requestWord(engine, "hol", true)
        assertFalse(failed.complete)
        assertTrue(failed.prefixes.isEmpty())
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        backend.failSuggest = null
        backend.calls.clear()
        val ok = requestWord(engine, "hol", true)
        assertTrue(ok.complete)
        assertEquals(listOf("hola"), ok.prefixes.map { it.text })
        assertTrue(backend.calls.contains("suggestExCtx:42:hol:::1:true"))
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        val cached = requestWord(engine, "hol", true)
        assertTrue(cached.complete)
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 2), engine.cacheStats())
        engine.close()
    }

    @Test
    fun throwingIsKnownReturnsIncompleteResultAndIsNotCached() {
        val backend = FakeBackend(failIsKnown = RuntimeException("isKnown boom"))
        val engine = startReady(backend)
        val failed = requestWord(engine, "hol", false)
        assertFalse(failed.complete)
        assertFalse(failed.known)
        assertEquals(listOf("hola"), failed.prefixes.map { it.text })
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        backend.failIsKnown = null
        backend.knownResult = true
        backend.calls.clear()
        val ok = requestWord(engine, "hol", false)
        assertTrue(ok.complete)
        assertTrue(ok.known)
        assertTrue(backend.calls.contains("suggestExCtx:42:hol:::1:false"))
        assertTrue(backend.calls.contains("isKnown:42:hol"))
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 2), engine.cacheStats())
        // The incomplete failure was not stored: this repeat hits the fresh cache entry.
        val cached = requestWord(engine, "hol", false)
        assertTrue(cached.complete)
        assertTrue(cached.known)
        assertEquals(1, backend.calls.count { it.startsWith("suggestExCtx:") })
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 2), engine.cacheStats())
        engine.close()
    }

    @Test
    fun normalResultsAreCompleteAndCachedCopiesKeepTheFlag() {
        val backend = FakeBackend()
        val engine = startReady(backend)
        val word = requestWord(engine, "hol", false)
        assertTrue(word.complete)
        val next = requestNext(engine, "son", "recomendaciones")
        assertTrue(next.complete)
        val again = requestWord(engine, "hol", false)
        assertTrue(again.complete)
        assertFalse(again === word)
        assertFalse(again.prefixes === word.prefixes)
        engine.close()
    }

    @Test
    fun notReadyNoneAndClosedRequestsReturnIncompleteResults() {
        val idleBackend = FakeBackend()
        val idle = directEngine(idleBackend)
        assertFalse(requestWord(idle, "hol", true).complete)
        idle.close()

        val backend = FakeBackend()
        val engine = startReady(backend)
        assertFalse(requestResult(engine, SuggestionRequest.None).complete)
        engine.close()
        awaitUntil { engine.status == BloodEngine.Status.IDLE }
        assertFalse(requestWord(engine, "hol", true).complete)

        val unavailableBackend = FakeBackend(loadResult = false)
        val unavailable = directEngine(unavailableBackend)
        unavailable.start { "/pack" }
        awaitUntil { unavailable.status == BloodEngine.Status.UNAVAILABLE }
        assertFalse(requestWord(unavailable, "hol", true).complete)
        unavailable.close()
    }

    @Test
    fun extraKnownWordsMarkKnownDropCorrectionsAndSplitsButKeepPrefixes() {
        val backend = FakeBackend()
        backend.suggestResult = listOf(
            prefix("deploying"),
            correction("deployed"),
            split("de ploy"),
        )
        val engine = startReady(backend)
        engine.setExtraKnownWords(knownPack("deploy\t10\n"))
        backend.calls.clear()

        val result = requestWord(engine, "deploy", false)
        assertTrue(result.complete)
        assertTrue(result.known)
        assertEquals(emptyList<SuggestExItem>(), result.corrections)
        assertEquals(emptyList<SuggestExItem>(), result.splits)
        assertEquals(listOf(prefix("deploying")), result.prefixes)
        assertTrue(backend.calls.any { it.startsWith("suggestExCtx:") })
        assertTrue(backend.calls.contains("isKnown:42:deploy"))
        assertTrue(engine.isKnown("deploy"))
        assertTrue(engine.isKnown("Deploy"))
        assertFalse(engine.isKnown("zzqqx"))
        engine.close()
    }

    @Test
    fun unknownWordInEveryPackKeepsCorrectionsSplitsAndPrefixes() {
        val backend = FakeBackend()
        backend.suggestResult = listOf(
            prefix("zzqqxing"),
            correction("zzqqy"),
            split("zz qqx"),
        )
        val engine = startReady(backend)
        engine.setExtraKnownWords(knownPack("deploy\t10\n"))

        val result = requestWord(engine, "zzqqx", false)
        assertTrue(result.complete)
        assertFalse(result.known)
        assertEquals(listOf(correction("zzqqy")), result.corrections)
        assertEquals(listOf(split("zz qqx")), result.splits)
        assertEquals(listOf(prefix("zzqqxing")), result.prefixes)
        engine.close()
    }

    @Test
    fun engineKnownWordKeepsActivePackCandidates() {
        val backend = FakeBackend()
        backend.knownResult = true
        backend.suggestResult = listOf(
            correction("perrito"),
            prefix("perros"),
            split("pe rro"),
        )
        val engine = startReady(backend)
        engine.setExtraKnownWords(knownPack("perro\t10\n"))

        val result = requestWord(engine, "perro", false)
        assertTrue(result.complete)
        assertTrue(result.known)
        assertEquals(listOf(correction("perrito")), result.corrections)
        assertEquals(listOf(split("pe rro")), result.splits)
        assertEquals(listOf(prefix("perros")), result.prefixes)
        engine.close()
    }

    @Test
    fun isKnownFailureNeverMarksWordKnownButQueryUnionIncludesExtraPack() {
        val backend = FakeBackend(failIsKnown = RuntimeException("isKnown boom"))
        backend.suggestResult = listOf(prefix("deploying"), correction("deployed"))
        val engine = startReady(backend)
        engine.setExtraKnownWords(knownPack("deploy\t10\n"))

        val result = requestWord(engine, "deploy", false)
        assertFalse(result.complete)
        assertFalse(result.known)
        assertEquals(listOf(correction("deployed")), result.corrections)
        assertEquals(listOf(prefix("deploying")), result.prefixes)
        assertTrue(engine.isKnown("deploy"))
        assertFalse(engine.isKnown("zzqqx"))
        engine.close()

        val idleBackend = FakeBackend()
        val idle = directEngine(idleBackend)
        idle.setExtraKnownWords(knownPack("deploy\t10\n"))
        assertFalse(idle.isKnown("deploy"))
        assertTrue(idleBackend.calls.isEmpty())
        idle.close()

        val closedBackend = FakeBackend()
        val closed = startReady(closedBackend)
        closed.setExtraKnownWords(knownPack("deploy\t10\n"))
        closed.close()
        assertFalse(closed.isKnown("deploy"))
    }

    @Test
    fun setExtraKnownWordsClearsCachedResultsAndEqualInstanceAlsoClears() {
        val backend = FakeBackend()
        backend.suggestResult = listOf(correction("deployed"))
        val engine = startReady(backend)
        val before = requestWord(engine, "deploy", false)
        assertFalse(before.known)
        assertEquals(listOf(correction("deployed")), before.corrections)
        val cachedBefore = requestWord(engine, "deploy", false)
        assertFalse(cachedBefore.known)
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())

        engine.setExtraKnownWords(knownPack("deploy\t10\n"))
        val after = requestWord(engine, "deploy", false)
        assertTrue(after.known)
        assertEquals(emptyList<SuggestExItem>(), after.corrections)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        val repeat = requestWord(engine, "deploy", false)
        assertTrue(repeat.known)
        assertEquals(BloodEngine.CacheStats(hits = 1, misses = 1), engine.cacheStats())

        // A different instance with identical content still clears the cache.
        engine.setExtraKnownWords(knownPack("deploy\t10\n"))
        val recreated = requestWord(engine, "deploy", false)
        assertTrue(recreated.known)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())

        engine.setExtraKnownWords(InstalledKnownWords.EMPTY)
        val cleared = requestWord(engine, "deploy", false)
        assertFalse(cleared.known)
        assertEquals(listOf(correction("deployed")), cleared.corrections)
        assertEquals(BloodEngine.CacheStats(hits = 0, misses = 1), engine.cacheStats())
        engine.close()
    }

    @Test
    fun nextWordRequestsIgnoreExtraKnownWords() {
        val backend = FakeBackend()
        backend.nextResult = listOf(NextWord("deploying"))
        val engine = startReady(backend)
        engine.setExtraKnownWords(knownPack("deploy\t10\n"))

        val next = requestNext(engine, "deploy", "")
        assertTrue(next.complete)
        assertEquals(listOf(NextWord("deploying")), next.nextWords)
        engine.close()
    }
}
