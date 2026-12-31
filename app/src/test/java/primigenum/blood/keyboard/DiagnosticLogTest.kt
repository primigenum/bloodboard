package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

private class DiagManualExecutor : Executor {
    private val tasks = ArrayDeque<Runnable>()
    var rejected = false
        private set
    val pending: Int
        get() = tasks.size

    override fun execute(command: Runnable) {
        if (rejected) throw RejectedExecutionException("shutdown")
        tasks.addLast(command)
    }

    fun shutdown() {
        rejected = true
    }

    fun drain() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }
}

class DiagnosticLogTest {

    @get:Rule
    val temp = TemporaryFolder()

    private var now = 1_700_000_000_000L

    private fun clock(): Long = now

    private fun header(
        versionName: String = "0.1.25-blood",
        versionCode: Int = 26,
        androidApi: Int = 35,
        abi: String = "arm64-v8a",
        pack: String = "es 0.2.3",
        engineStatus: String = "READY",
        userLexiconWords: Int = 0,
        userLexiconLen1to4: Int = 0,
        userLexiconLen5to6: Int = 0,
        userLexiconLen7to8: Int = 0,
        userLexiconLen9plus: Int = 0,
    ) = DiagnosticHeader(
        versionName,
        versionCode,
        androidApi,
        abi,
        pack,
        engineStatus,
        userLexiconWords,
        userLexiconLen1to4,
        userLexiconLen5to6,
        userLexiconLen7to8,
        userLexiconLen9plus,
    )

    private fun eventsFile(root: File = temp.root): File =
        File(File(File(root, "teclado_blood"), "diag"), "events.tsv")

    private fun eventLines(text: String): List<String> =
        text.split('\n').filter { it.isNotEmpty() }.drop(HEADER_LINES)

    private fun persistedEventLines(text: String): List<String> =
        text.split('\n').filter { it.isNotEmpty() }.drop(1)

    @Test
    fun diagEventExposesClosedCodes() {
        val required = setOf(
            "APP_START",
            "ENGINE_READY",
            "ENGINE_UNAVAILABLE_LOAD",
            "ENGINE_UNAVAILABLE_PACK",
            "ENGINE_UNAVAILABLE_INIT",
            "ENGINE_UNAVAILABLE_PERSONALIZATION",
            "ENGINE_UNAVAILABLE_EXCEPTION",
            "EDITOR_CALLBACK_FAILED",
            "CATALOG_LOAD_FAILED",
            "RECEIVER_REGISTER_FAILED",
            "ADD_WORD_FAILED",
            "LEARNING_FLUSH_FAILED",
            "USER_DATA_LOAD_FAILED",
            "USER_DATA_SAVE_FAILED",
            "USER_DATA_DELETE_FAILED",
            "PACK_IMPORT_FAILED",
            "SETTINGS_EXPORT_FAILED",
            "SETTINGS_IMPORT_FAILED",
            "SETTINGS_CLEAR_FAILED",
            "SERVICE_DESTROY",
        )
        assertTrue(DiagEvent.entries.map { it.name }.containsAll(required))
    }

    @Test
    fun serviceDestroyRoundTripsAndFileCompatibilityToleratesOtherCodes() {
        val base = now
        val log = DiagnosticLog(temp.root, ::clock)
        log.record(
            DiagEvent.SERVICE_DESTROY,
            value = 32,
            detail = ServiceDestroyReason.code(
                fieldActive = true,
                traceActive = true,
                traceSuppressed = false,
            ),
        )
        log.flush()
        assertEquals(
            listOf("$base\tSERVICE_DESTROY\t32\t3"),
            persistedEventLines(eventsFile().readText()),
        )

        // A file with an unknown future code next to SERVICE_DESTROY loads without error
        // and skips only the unknown row; the format is additive by enum name.
        eventsFile().writeText(
            listOf(
                "bloodboard-diag-v1",
                "10\tAPP_START\t32\t0",
                "11\tFUTURE_CODE\t9\t9",
                "12\tSERVICE_DESTROY\t32\t5",
            ).joinToString("\n") + "\n",
        )
        val reloaded = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(
            listOf(
                "10\tAPP_START\t32\t0",
                "12\tSERVICE_DESTROY\t32\t5",
            ),
            eventLines(reloaded.render(header())),
        )

        assertEquals(0, ServiceDestroyReason.code(false, false, false))
        assertEquals(1, ServiceDestroyReason.code(true, false, false))
        assertEquals(2, ServiceDestroyReason.code(false, true, false))
        assertEquals(4, ServiceDestroyReason.code(false, false, true))
        assertEquals(3, ServiceDestroyReason.code(true, true, false))
        assertEquals(7, ServiceDestroyReason.code(true, true, true))
    }

    @Test
    fun maxEventsKeepsNewestInFifoOrder() {
        val base = now
        val log = DiagnosticLog(temp.root, ::clock, maxEvents = 3)
        log.record(DiagEvent.APP_START, value = 1)
        now = base + 1000
        log.record(DiagEvent.ENGINE_READY, value = 2, detail = 22)
        now = base + 2000
        log.record(DiagEvent.ADD_WORD_FAILED, value = 3)
        now = base + 3000
        log.record(DiagEvent.PACK_IMPORT_FAILED, value = 4, detail = 44)

        val expected = listOf(
            "${base + 1000}\tENGINE_READY\t2\t22",
            "${base + 2000}\tADD_WORD_FAILED\t3\t0",
            "${base + 3000}\tPACK_IMPORT_FAILED\t4\t44",
        )
        assertEquals(expected, eventLines(log.render(header())))

        log.flush()
        val persisted = persistedEventLines(eventsFile().readText())
        assertEquals(expected, persisted)
    }

    @Test
    fun flushPrunesOldestEventsToMaxBytes() {
        val base = now
        val log = DiagnosticLog(temp.root, ::clock, maxEvents = 500, maxBytes = 160)
        for (i in 1..20) {
            now = base + i
            log.record(DiagEvent.APP_START, value = i, detail = i)
        }
        log.flush()

        val file = eventsFile()
        val bytes = file.readBytes()
        assertTrue(bytes.isNotEmpty())
        assertTrue("file size ${bytes.size} exceeds maxBytes", bytes.size <= 160)
        val persisted = persistedEventLines(bytes.toString(Charsets.UTF_8))
        assertTrue(persisted.isNotEmpty())
        assertTrue(persisted.size < 20)
        assertTrue(persisted.none { it.endsWith("\tAPP_START\t1\t1") })
        assertTrue(persisted.any { it.endsWith("\tAPP_START\t20\t20") })
        assertEquals(persisted, eventLines(log.render(header())))
    }

    @Test
    fun flushWithTinyBudgetWritesOnlyMagicLineOrEmptyFile() {
        val magicOnly = DiagnosticLog(temp.root, ::clock, maxEvents = 10, maxBytes = 20)
        magicOnly.record(DiagEvent.APP_START, value = 1)
        magicOnly.flush()
        assertEquals("bloodboard-diag-v1\n", eventsFile().readText())
        assertTrue(eventLines(magicOnly.render(header())).isEmpty())

        val tinyRoot = temp.newFolder("tiny")
        val empty = DiagnosticLog(tinyRoot, ::clock, maxEvents = 10, maxBytes = 5)
        empty.record(DiagEvent.APP_START, value = 1)
        empty.flush()
        assertTrue(eventsFile(tinyRoot).isFile)
        assertEquals(0, eventsFile(tinyRoot).length())
    }

    @Test
    fun renderIsDeterministicWithFixedClock() {
        val log = DiagnosticLog(temp.root, ::clock)
        now = 1_700_000_000_123L
        log.record(DiagEvent.APP_START, value = 26)
        now = 1_700_000_000_456L
        log.record(DiagEvent.ENGINE_READY, value = 1, detail = 2)

        val first = log.render(header())
        val second = log.render(header())
        assertEquals(first, second)
        assertEquals(
            "bloodboard-diag-v1\n" +
                "version=0.1.25-blood\n" +
                "version_code=26\n" +
                "android_api=35\n" +
                "abi=arm64-v8a\n" +
                "pack=es 0.2.3\n" +
                "engine=READY\n" +
                "user_lexicon_words=0\n" +
                "user_lexicon_len1to4=0\n" +
                "user_lexicon_len5to6=0\n" +
                "user_lexicon_len7to8=0\n" +
                "user_lexicon_len9plus=0\n" +
                "1700000000123\tAPP_START\t26\t0\n" +
                "1700000000456\tENGINE_READY\t1\t2\n",
            first,
        )
    }

    @Test
    fun loadToleratesMissingEmptyCorruptAndTruncatedFiles() {
        val missing = DiagnosticLog(temp.root, ::clock)
        missing.load()
        assertTrue(eventLines(missing.render(header())).isEmpty())

        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("")
        val empty = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertTrue(eventLines(empty.render(header())).isEmpty())

        file.writeText(
            listOf(
                "bloodboard-diag-v1",
                "100\tAPP_START\t1\t0",
                "not a valid line",
                "101\tUNKNOWN_EVENT\t1\t0",
                "102\tENGINE_READY\tnot-int\t0",
                "103\tENGINE_READY\t2",
                "",
                "104\tADD_WORD_FAILED\t3\t4",
                "105\tENGINE_UNAVAILABLE_LOAD\t5\t6\ttrailing",
                "106\tPACK_IMPORT_FAILED\t7\t8",
                "107\tSETTINGS_EXPORT_FA",
            ).joinToString("\n"),
        )
        val loaded = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(
            listOf(
                "100\tAPP_START\t1\t0",
                "104\tADD_WORD_FAILED\t3\t4",
                "106\tPACK_IMPORT_FAILED\t7\t8",
            ),
            eventLines(loaded.render(header())),
        )

        file.writeBytes(
            byteArrayOf(
                0xFF.toByte(),
                0xFE.toByte(),
                0x00,
                0x0A,
                '1'.code.toByte(),
                '\t'.code.toByte(),
                'A'.code.toByte(),
            ),
        )
        val invalidBytes = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertTrue(eventLines(invalidBytes.render(header())).isEmpty())
    }

    @Test
    fun loadEnforcesMaxEventsAndMaxBytes() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        val rows = (1..10).map { "200\tAPP_START\t$it\t0" }
        file.writeText("bloodboard-diag-v1\n" + rows.joinToString("\n") + "\n")

        val eventCapped = DiagnosticLog(temp.root, ::clock, maxEvents = 4).also { it.load() }
        val cappedLines = eventLines(eventCapped.render(header()))
        assertEquals(4, cappedLines.size)
        assertEquals("200\tAPP_START\t7\t0", cappedLines.first())
        assertEquals("200\tAPP_START\t10\t0", cappedLines.last())

        val byteCapped = DiagnosticLog(temp.root, ::clock, maxEvents = 100, maxBytes = 60)
            .also { it.load() }
        val byteLines = eventLines(byteCapped.render(header()))
        assertTrue(byteLines.isNotEmpty())
        assertTrue(byteLines.size < 10)
        assertEquals("200\tAPP_START\t10\t0", byteLines.last())
        byteCapped.flush()
        assertTrue(eventsFile().readBytes().size <= 60)
    }

    @Test
    fun flushAndRecordTolerateWriteFailures() {
        val blocked = File(temp.root, "teclado_blood")
        blocked.writeText("not a directory")
        val log = DiagnosticLog(temp.root, ::clock)
        log.record(DiagEvent.APP_START, value = 1)
        log.flush()
        log.record(DiagEvent.ENGINE_READY, value = 2)
        log.flush()
        log.clear()
        assertTrue(blocked.isFile)
        assertEquals("not a directory", blocked.readText())
        assertFalse(eventsFile().exists())

        val fileRoot = File(temp.root, "rootfile")
        fileRoot.writeText("x")
        val bad = DiagnosticLog(fileRoot, ::clock)
        bad.record(DiagEvent.ADD_WORD_FAILED)
        bad.flush()
        bad.load()
        bad.clear()
        assertTrue(fileRoot.isFile)
        assertEquals("x", fileRoot.readText())
    }

    @Test
    fun flushPersistsAndClearRemovesMemoryAndFile() {
        val log = DiagnosticLog(temp.root, ::clock)
        now = 500L
        log.record(DiagEvent.APP_START, value = 26)
        now = 600L
        log.record(DiagEvent.ENGINE_UNAVAILABLE_PACK, value = 3, detail = 9)
        log.flush()

        val file = eventsFile()
        assertTrue(file.isFile)
        assertFalse(File(file.parentFile!!, file.name + ".tmp").exists())
        val persisted = file.readText()
        assertEquals(
            "bloodboard-diag-v1\n" +
                "500\tAPP_START\t26\t0\n" +
                "600\tENGINE_UNAVAILABLE_PACK\t3\t9\n",
            persisted,
        )
        val reloaded = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(persistedEventLines(persisted), eventLines(reloaded.render(header())))

        log.clear()
        assertFalse(file.exists())
        assertTrue(eventLines(log.render(header())).isEmpty())
        val afterClear = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertTrue(eventLines(afterClear.render(header())).isEmpty())

        now = 700L
        log.record(DiagEvent.CATALOG_LOAD_FAILED)
        log.flush()
        assertTrue(file.isFile)
        val reloadedAgain = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(
            listOf("700\tCATALOG_LOAD_FAILED\t0\t0"),
            eventLines(reloadedAgain.render(header())),
        )
    }

    @Test
    fun renderSanitizesHeaderAndNeverCarriesFreeText() {
        val log = DiagnosticLog(temp.root, ::clock)
        now = 42L
        log.record(DiagEvent.ADD_WORD_FAILED, value = 7, detail = 3)
        log.record(DiagEvent.SETTINGS_EXPORT_FAILED, value = -1, detail = 12000)

        val dirty = header(
            versionName = "0.1.25\nblood\tinjected",
            pack = "es\r\nHola mundo",
            abi = "arm64-v8a ".repeat(40),
            engineStatus = "READY\nversion=9.9.9",
        )
        val text = log.render(dirty)
        val lines = text.split('\n').filter { it.isNotEmpty() }
        assertEquals(HEADER_LINES + 2, lines.size)
        assertEquals("version=0.1.25 blood injected", lines[1])
        assertEquals("abi=".length + DiagnosticLog.MAX_HEADER_SCALARS, lines[4].length)
        assertEquals("pack=es  Hola mundo", lines[5])
        assertEquals("engine=READY version=9.9.9", lines[6])
        assertTrue(lines.none { it == "blood" || it == "injected" || it == "version=9.9.9" })

        val eventRegex = Regex("^\\d+\\t[A-Z_]+\\t-?\\d+\\t-?\\d+$")
        for (line in lines.drop(HEADER_LINES)) {
            assertTrue("unexpected event line: $line", eventRegex.matches(line))
        }
        assertTrue(text.endsWith("\n"))
        assertFalse(text.contains("secreto"))
        assertFalse(text.contains("tecleado"))
    }

    @Test
    fun eventCountAndByteSizeReflectBufferAndPersistence() {
        val log = DiagnosticLog(temp.root, ::clock)
        val magicLine = "bloodboard-diag-v1\n"
        assertEquals(0, log.eventCount())
        assertEquals(magicLine.toByteArray(Charsets.UTF_8).size, log.byteSize())

        now = 100L
        log.record(DiagEvent.APP_START, value = 26)
        now = 200L
        log.record(DiagEvent.ENGINE_READY, value = -3, detail = 4)
        val expected = magicLine + "100\tAPP_START\t26\t0\n200\tENGINE_READY\t-3\t4\n"
        assertEquals(2, log.eventCount())
        assertEquals(expected.toByteArray(Charsets.UTF_8).size, log.byteSize())

        log.flush()
        assertEquals(expected.toByteArray(Charsets.UTF_8).size, eventsFile().readBytes().size)
        val reloaded = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(2, reloaded.eventCount())
        assertEquals(expected.toByteArray(Charsets.UTF_8).size, reloaded.byteSize())

        log.clear()
        assertEquals(0, log.eventCount())
        assertEquals(magicLine.toByteArray(Charsets.UTF_8).size, log.byteSize())
    }

    @Test
    fun eventCountAndByteSizeStayBoundedByCapsAndSkipCorruptLines() {
        val log = DiagnosticLog(temp.root, ::clock, maxEvents = 2)
        log.record(DiagEvent.APP_START, value = 1)
        log.record(DiagEvent.APP_START, value = 2)
        log.record(DiagEvent.APP_START, value = 3)
        assertEquals(2, log.eventCount())
        val capped = "bloodboard-diag-v1\n" +
            "${now}\tAPP_START\t2\t0\n" +
            "${now}\tAPP_START\t3\t0\n"
        assertEquals(capped.toByteArray(Charsets.UTF_8).size, log.byteSize())

        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText(
            "bloodboard-diag-v1\n" +
                "300\tAPP_START\t1\t0\n" +
                "corrupt\n" +
                "301\tAPP_START\t2\t0\n" +
                "302\tENGINE_READY\t3\t0\n",
        )
        val loaded = DiagnosticLog(temp.root, ::clock, maxEvents = 10, maxBytes = 1000).also { it.load() }
        assertEquals(3, loaded.eventCount())
        val persisted = "bloodboard-diag-v1\n300\tAPP_START\t1\t0\n301\tAPP_START\t2\t0\n302\tENGINE_READY\t3\t0\n"
        assertEquals(persisted.toByteArray(Charsets.UTF_8).size, loaded.byteSize())

        val truncated = DiagnosticLog(temp.root, ::clock, maxEvents = 1).also { it.load() }
        assertEquals(1, truncated.eventCount())
        assertEquals(
            "bloodboard-diag-v1\n302\tENGINE_READY\t3\t0\n".toByteArray(Charsets.UTF_8).size,
            truncated.byteSize(),
        )

        val tight = DiagnosticLog(temp.root, ::clock, maxEvents = 10, maxBytes = 60).also { it.load() }
        assertEquals(2, tight.eventCount())
        assertEquals(58, tight.byteSize())
    }

    @Test
    fun concurrentRecordsStayBoundedAndDoNotThrow() {
        val log = DiagnosticLog(temp.root, ::clock, maxEvents = 50)
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val workers = (0..1).map { worker ->
            Thread {
                start.await()
                repeat(200) { i -> log.record(DiagEvent.ENGINE_READY, value = worker, detail = i) }
                done.countDown()
            }.also { it.start() }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        workers.forEach { it.join() }
        assertEquals(50, eventLines(log.render(header())).size)
        log.flush()
        assertTrue(eventsFile().readBytes().size <= DiagnosticLog.DEFAULT_MAX_BYTES)
    }

    @Test
    fun flushRunsOnInjectedExecutorAndWritesOnlyAfterDrain() {
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.record(DiagEvent.APP_START, value = 7, detail = 3)
        log.flush()
        assertFalse(eventsFile().exists())
        assertEquals(1, executor.pending)
        executor.drain()
        assertEquals(0, executor.pending)
        assertEquals(
            "bloodboard-diag-v1\n${now}\tAPP_START\t7\t3\n",
            eventsFile().readText(),
        )
    }

    @Test
    fun queuedFlushBeforeClearDoesNotResurrectClearedEvents() {
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.record(DiagEvent.APP_START, value = 1)
        log.flush()
        executor.drain()
        assertTrue(eventsFile().readText().contains("\tAPP_START\t1\t0"))

        log.record(DiagEvent.ENGINE_READY, value = 2)
        log.flush()
        log.clear()
        assertEquals(0, log.eventCount())
        assertTrue(eventsFile().isFile)
        executor.drain()
        assertFalse(eventsFile().exists())
    }

    @Test
    fun eventRecordedAfterClearPersistsWhileStaleFlushIsDropped() {
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.record(DiagEvent.APP_START, value = 1)
        log.flush()
        executor.drain()

        log.record(DiagEvent.ENGINE_READY, value = 2)
        log.flush()
        log.clear()
        log.record(DiagEvent.ADD_WORD_FAILED, value = 3)
        log.flush()
        executor.drain()
        assertEquals(
            "bloodboard-diag-v1\n${now}\tADD_WORD_FAILED\t3\t0\n",
            eventsFile().readText(),
        )
    }

    @Test
    fun clearDeletesFileOnlyWhenExecutorDrains() {
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.record(DiagEvent.APP_START, value = 1)
        log.flush()
        executor.drain()
        assertTrue(eventsFile().isFile)

        log.clear()
        assertTrue(eventsFile().isFile)
        executor.drain()
        assertFalse(eventsFile().exists())
    }

    @Test
    fun queuedFlushSurvivesExecutorShutdownWhileLaterFlushesAreRejected() {
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.record(DiagEvent.APP_START, value = 5)
        log.flush()
        executor.shutdown()
        executor.drain()
        assertEquals(
            "bloodboard-diag-v1\n${now}\tAPP_START\t5\t0\n",
            eventsFile().readText(),
        )

        log.record(DiagEvent.ENGINE_READY, value = 6)
        log.flush()
        assertFalse(eventsFile().readText().contains("ENGINE_READY"))
    }

    @Test
    fun renderIncludesNumericUserLexiconCounters() {
        val log = DiagnosticLog(temp.root, ::clock)
        now = 123L
        log.record(DiagEvent.APP_START, value = 1)
        val lines = log.render(
            header(
                userLexiconWords = 9,
                userLexiconLen1to4 = 2,
                userLexiconLen5to6 = 3,
                userLexiconLen7to8 = 1,
                userLexiconLen9plus = 3,
            ),
        ).split('\n').filter { it.isNotEmpty() }
        assertEquals(HEADER_LINES + 1, lines.size)
        assertEquals(
            listOf(
                "user_lexicon_words=9",
                "user_lexicon_len1to4=2",
                "user_lexicon_len5to6=3",
                "user_lexicon_len7to8=1",
                "user_lexicon_len9plus=3",
            ),
            lines.subList(7, HEADER_LINES),
        )
        // Negative counters are clamped so the rendered lines stay digits only.
        val clamped = log.render(header(userLexiconWords = -5)).split('\n')
        assertTrue(clamped.contains("user_lexicon_words=0"))
    }

    @Test
    fun userLexiconCountersNeverLeakWords() {
        val sentinelLen9 = "secretoLexA"
        val sentinelLen7 = "secreto"
        val sentinelLen5 = "abcde"
        val sentinelLen4 = "abcd"
        assertTrue(
            UserLexiconStore.save(
                temp.root,
                "es",
                listOf(sentinelLen9, sentinelLen7, sentinelLen5, sentinelLen4),
            ),
        )
        val counts = UserLexiconStore.countsFor(temp.root, "es")
        assertEquals(UserLexiconCounts(total = 4, len1to4 = 1, len5to6 = 1, len7to8 = 1, len9plus = 1), counts)
        assertEquals(counts, UserLexiconStore.countWords(UserLexiconStore.load(temp.root, "es")))

        val log = DiagnosticLog(temp.root, ::clock)
        now = 99L
        log.record(DiagEvent.ADD_WORD_FAILED, value = 1, detail = 2)
        val text = log.render(
            header(
                userLexiconWords = counts.total,
                userLexiconLen1to4 = counts.len1to4,
                userLexiconLen5to6 = counts.len5to6,
                userLexiconLen7to8 = counts.len7to8,
                userLexiconLen9plus = counts.len9plus,
            ),
        )
        val lines = text.split('\n').filter { it.isNotEmpty() }
        val counterLines = lines.filter { it.startsWith("user_lexicon_") }
        assertEquals(5, counterLines.size)
        val counterRegex = Regex("^user_lexicon_[a-z0-9_]+=\\d+$")
        for (line in counterLines) {
            assertTrue("counter line not numeric: $line", counterRegex.matches(line))
        }
        assertEquals("user_lexicon_words=4", counterLines[0])
        val sentinels = listOf(sentinelLen9, sentinelLen7, sentinelLen5, sentinelLen4)
        for (sentinel in sentinels) {
            assertFalse("sentinel leaked: $sentinel", text.contains(sentinel, ignoreCase = true))
        }
        for (line in lines.drop(HEADER_LINES)) {
            for (sentinel in sentinels) {
                assertFalse("event line leaked a word: $line", line.contains(sentinel, ignoreCase = true))
            }
        }
    }

    @Test
    fun appStartInfoEncodesDirtySessionAndClosedExitReason() {
        assertEquals(0, AppStartInfo.encode(dirtySession = false, exitReason = "UNKNOWN"))
        assertFalse(AppStartInfo.dirtySession(0))
        assertEquals("UNKNOWN", AppStartInfo.exitReason(0))
        val crash = AppStartInfo.encode(dirtySession = true, exitReason = "CRASH")
        assertTrue(AppStartInfo.dirtySession(crash))
        assertEquals("CRASH", AppStartInfo.exitReason(crash))
        for (reason in AppStartInfo.EXIT_REASONS) {
            val code = AppStartInfo.encode(dirtySession = true, exitReason = reason)
            assertTrue(AppStartInfo.dirtySession(code))
            assertEquals(reason, AppStartInfo.exitReason(code))
        }
        assertEquals(
            AppStartInfo.encode(dirtySession = false, exitReason = "OTHER"),
            AppStartInfo.encode(dirtySession = false, exitReason = "palabra secreta"),
        )
        assertEquals("OTHER", AppStartInfo.exitReason(-1))
    }

    @Test
    fun lifecycleMarkerReportsDirtySessionUntilCleanShutdown() {
        val marker = LifecycleMarker(temp.root)
        assertFalse(marker.beginSession())
        assertTrue(markerFile().isFile)
        val restarted = LifecycleMarker(temp.root)
        assertTrue(restarted.beginSession())
        restarted.endSessionClean()
        assertFalse(markerFile().exists())
        assertFalse(LifecycleMarker(temp.root).beginSession())
    }

    @Test
    fun appStartDetailCarriesDirtySessionAndExitReasonWithoutText() {
        val base = now
        val detail = AppStartInfo.encode(dirtySession = true, exitReason = "LOW_MEMORY")
        val log = DiagnosticLog(temp.root, ::clock)
        log.record(DiagEvent.APP_START, value = 34, detail = detail)
        val expected = listOf("$base\tAPP_START\t34\t$detail")
        assertEquals(expected, eventLines(log.render(header())))
        log.flush()
        val reloaded = DiagnosticLog(temp.root, ::clock).also { it.load() }
        assertEquals(expected, eventLines(reloaded.render(header())))
        assertEquals("LOW_MEMORY", AppStartInfo.exitReason(detail))
    }

    @Test
    fun asyncLoadMergesDiskAheadOfMemoryAndEnforcesCaps() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText(
            "bloodboard-diag-v1\n" +
                "100\tAPP_START\t1\t0\n" +
                "101\tENGINE_READY\t2\t0\n",
        )
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, maxEvents = 10, ioExecutor = executor)
        log.loadAsync()
        assertEquals(1, executor.pending)
        now = 200L
        log.record(DiagEvent.APP_START, value = 3)
        now = 201L
        log.record(DiagEvent.ENGINE_READY, value = 4)
        assertEquals(2, log.eventCount())
        executor.drain()
        val expected = listOf(
            "100\tAPP_START\t1\t0",
            "101\tENGINE_READY\t2\t0",
            "200\tAPP_START\t3\t0",
            "201\tENGINE_READY\t4\t0",
        )
        assertEquals(expected, eventLines(log.render(header())))

        // maxEvents drops the oldest merged entries (disk first).
        val cappedExecutor = DiagManualExecutor()
        val capped = DiagnosticLog(temp.root, ::clock, maxEvents = 3, ioExecutor = cappedExecutor)
        capped.loadAsync()
        now = 200L
        capped.record(DiagEvent.APP_START, value = 3)
        now = 201L
        capped.record(DiagEvent.ENGINE_READY, value = 4)
        cappedExecutor.drain()
        assertEquals(expected.drop(1), eventLines(capped.render(header())))

        // maxBytes keeps only the newest merged entries.
        val magic = DiagnosticLog.MAGIC + "\n"
        val line200 = "200\tAPP_START\t3\t0\n"
        val line201 = "201\tENGINE_READY\t4\t0\n"
        val tightBytes = (magic + line200 + line201).toByteArray(Charsets.UTF_8).size
        val bytesExecutor = DiagManualExecutor()
        val tight = DiagnosticLog(
            temp.root,
            ::clock,
            maxEvents = 10,
            maxBytes = tightBytes,
            ioExecutor = bytesExecutor,
        )
        tight.loadAsync()
        now = 200L
        tight.record(DiagEvent.APP_START, value = 3)
        now = 201L
        tight.record(DiagEvent.ENGINE_READY, value = 4)
        bytesExecutor.drain()
        assertEquals(
            listOf("200\tAPP_START\t3\t0", "201\tENGINE_READY\t4\t0"),
            eventLines(tight.render(header())),
        )
        assertEquals(tightBytes, tight.byteSize())
    }

    @Test
    fun asyncLoadDiscardedAfterClearDoesNotResurrectEvents() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("bloodboard-diag-v1\n100\tAPP_START\t1\t0\n")
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.loadAsync()
        log.clear()
        now = 200L
        log.record(DiagEvent.ENGINE_READY, value = 9)
        executor.drain()
        assertEquals(1, log.eventCount())
        assertEquals(
            listOf("200\tENGINE_READY\t9\t0"),
            eventLines(log.render(header())),
        )
        assertFalse(eventsFile().exists())
    }

    @Test
    fun asyncLoadLeavesMemoryIntactForMissingOrCorruptFile() {
        val missingExecutor = DiagManualExecutor()
        val missing = DiagnosticLog(temp.root, ::clock, ioExecutor = missingExecutor)
        now = 100L
        missing.record(DiagEvent.APP_START, value = 1)
        missing.loadAsync()
        missingExecutor.drain()
        assertEquals(
            listOf("100\tAPP_START\t1\t0"),
            eventLines(missing.render(header())),
        )

        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("basura\n101\tNO_EXISTE\t1\t0\ntruncado\tAPP\n")
        val corruptExecutor = DiagManualExecutor()
        val corrupt = DiagnosticLog(temp.root, ::clock, ioExecutor = corruptExecutor)
        now = 200L
        corrupt.record(DiagEvent.ENGINE_READY, value = 2)
        corrupt.loadAsync()
        corruptExecutor.drain()
        assertEquals(
            listOf("200\tENGINE_READY\t2\t0"),
            eventLines(corrupt.render(header())),
        )
    }

    @Test
    fun syncLoadStillReplacesMemoryInsteadOfMerging() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("bloodboard-diag-v1\n100\tAPP_START\t1\t0\n")
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        now = 200L
        log.record(DiagEvent.ENGINE_READY, value = 2)
        log.load()
        assertEquals(0, executor.pending)
        assertEquals(
            listOf("100\tAPP_START\t1\t0"),
            eventLines(log.render(header())),
        )
    }

    @Test
    fun loadAsyncIsIdempotentAndDoesNotDuplicateDiskEvents() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("bloodboard-diag-v1\n100\tAPP_START\t1\t0\n")
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        log.loadAsync()
        log.loadAsync()
        assertEquals(2, executor.pending)
        now = 200L
        log.record(DiagEvent.ENGINE_READY, value = 2)
        executor.drain()
        assertEquals(
            listOf("100\tAPP_START\t1\t0", "200\tENGINE_READY\t2\t0"),
            eventLines(log.render(header())),
        )
    }

    @Test
    fun loadAsyncQueuedAfterClearDoesNotBringClearedEventsBack() {
        val file = eventsFile()
        file.parentFile?.mkdirs()
        file.writeText("bloodboard-diag-v1\n100\tAPP_START\t1\t0\n")
        val executor = DiagManualExecutor()
        val log = DiagnosticLog(temp.root, ::clock, ioExecutor = executor)
        // Disk already merged before clear(), so clear() must reset the loaded state.
        log.loadAsync()
        executor.drain()
        assertEquals(listOf("100\tAPP_START\t1\t0"), eventLines(log.render(header())))
        log.clear()
        log.loadAsync()
        now = 200L
        log.record(DiagEvent.ENGINE_READY, value = 9)
        executor.drain()
        assertEquals(1, log.eventCount())
        assertEquals(
            listOf("200\tENGINE_READY\t9\t0"),
            eventLines(log.render(header())),
        )
        assertFalse(file.exists())

        // Clear before any load: the queued FIFO delete runs before the later read.
        file.writeText("bloodboard-diag-v1\n300\tAPP_START\t5\t0\n")
        val freshExecutor = DiagManualExecutor()
        val fresh = DiagnosticLog(temp.root, ::clock, ioExecutor = freshExecutor)
        fresh.clear()
        fresh.loadAsync()
        now = 400L
        fresh.record(DiagEvent.APP_START, value = 6)
        freshExecutor.drain()
        assertEquals(
            listOf("400\tAPP_START\t6\t0"),
            eventLines(fresh.render(header())),
        )
        assertFalse(file.exists())
    }

    private fun markerFile(root: File = temp.root): File =
        File(File(File(root, "teclado_blood"), "diag"), "session.marker")

    private companion object {
        const val HEADER_LINES = 12
    }
}
