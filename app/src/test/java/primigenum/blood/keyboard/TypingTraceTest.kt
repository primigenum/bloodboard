package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private class ManualExecutor : Executor {
    private val tasks = ArrayDeque<Runnable>()
    val pending: Int
        get() = tasks.size

    override fun execute(command: Runnable) {
        tasks.addLast(command)
    }

    fun drain() {
        while (tasks.isNotEmpty()) tasks.removeFirst().run()
    }
}

class TypingTraceTest {

    @get:Rule
    val temp = TemporaryFolder()

    private fun header(
        versionName: String = "0.1.25-blood",
        versionCode: Int = 26,
        androidApi: Int = 35,
        abi: String = "arm64-v8a",
    ) = TraceHeader(versionName, versionCode, androidApi, abi)

    private fun state(
        before: String = "",
        after: String = "",
        word: String = "",
        composition: String = "",
        prev1: String = "",
        prev2: String = "",
        request: String = "",
        chips: List<TraceChip> = emptyList(),
        pack: String = "es 0.2.3",
        engine: String = "READY",
        autocorrect: Boolean = false,
        suggestions: Boolean = true,
        stripKinds: List<String> = emptyList(),
        unknownWord: Boolean = false,
    ) = TraceState(
        before, after, word, composition, prev1, prev2, request, chips,
        pack, engine, autocorrect, suggestions, stripKinds, unknownWord,
    )

    private fun tracesFile(root: File = temp.root): File =
        File(File(File(root, "teclado_blood"), "traces"), "traces.jsonl")

    private fun eventLines(text: String): List<String> =
        text.trimEnd('\n').split('\n').drop(1)

    private fun keysIn(line: String): Set<String> =
        Regex("\"([a-z_0-9]+)\":").findAll(line).map { it.groupValues[1] }.toSet()

    private fun topLevelKeys(line: String): Set<String> {
        val keys = LinkedHashSet<String>()
        var depth = 0
        var inString = false
        var escaped = false
        var keyStart = 0
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    if (depth == 1 && i + 1 < line.length && line[i + 1] == ':') {
                        keys.add(line.substring(keyStart, i))
                    }
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> {
                        inString = true
                        keyStart = i + 1
                    }
                    '{', '[' -> depth++
                    '}', ']' -> depth--
                }
            }
            i++
        }
        return keys
    }

    @Test
    fun disabledByDefaultDoesNotRecordOrWrite() {
        var now = 1_000L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        assertFalse(recorder.enabled)

        recorder.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        now = 2_000L
        recorder.record(TraceAction.START, state())
        recorder.flush()

        assertEquals(0, recorder.eventCount())
        assertFalse(tracesFile().exists())
        assertEquals(HEADER_LINE + "\n", recorder.exportText(header()))
        assertEquals(HEADER_LINE.length + 1, recorder.byteSize())
    }

    @Test
    fun enabledRecordsRelativeTimeAndRespectsToggle() {
        var now = 10_000L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        now = 10_250L
        recorder.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        now = 10_400L
        recorder.record(TraceAction.BOUNDARY, state(before = "hola ", word = "hola"), char = " ")

        val lines = eventLines(recorder.exportText(header()))
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("{\"t\":0,\"action\":\"START\""))
        assertTrue(lines[1].startsWith("{\"t\":250,\"action\":\"LETTER\",\"char\":\"h\""))
        assertTrue(lines[2].startsWith("{\"t\":400,\"action\":\"BOUNDARY\",\"char\":\" \""))

        recorder.enabled = false
        now = 11_000L
        recorder.record(TraceAction.STOP, state())
        assertEquals(3, recorder.eventCount())

        now = 12_000L
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        val restarted = eventLines(recorder.exportText(header()))
        assertEquals(4, restarted.size)
        assertTrue(restarted.last().startsWith("{\"t\":0,\"action\":\"START\""))
    }

    @Test
    fun eventLineHasFixedKeysOrderAndHeaderFormat() {
        val recorder = TraceRecorder(temp.root, { 500L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.CHIP,
            state(
                before = "Hola ",
                word = "Hola",
                prev1 = "Hola",
                request = "ForNextWord",
                chips = listOf(TraceChip("NEXT_WORD", 1, "que")),
            ),
            kind = "NEXT_WORD",
            slot = 1,
            label = "que",
        )
        assertEquals(
            HEADER_LINE + "\n" +
                "{\"t\":0,\"action\":\"CHIP\",\"kind\":\"NEXT_WORD\",\"slot\":1,\"label\":\"que\"," +
                "\"before\":\"Hola \",\"after\":\"\",\"word\":\"Hola\",\"composition\":\"\"," +
                "\"prev1\":\"Hola\",\"prev2\":\"\",\"request\":\"ForNextWord\",\"pack\":\"es 0.2.3\"," +
                "\"engine\":\"READY\",\"autocorrect\":false,\"suggestions\":true," +
                "\"chips\":[{\"kind\":\"NEXT_WORD\",\"slot\":1,\"label\":\"que\",\"origin\":\"unknown\"}]}\n",
            recorder.exportText(header()),
        )
    }

    @Test
    fun menuEventWithoutSlotOmitsSlotAndRoundTrips() {
        val recorder = TraceRecorder(temp.root, { 700L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.CHIP,
            state(
                word = "Xkopr",
                chips = listOf(TraceChip("CORRECTION", 1, "cor1")),
            ),
            kind = "CORRECTION",
            label = "cor1",
        )
        val line = eventLines(recorder.exportText(header())).single()
        val eventFields = line.substringBefore("\"before\":")
        assertTrue(eventFields.contains("\"action\":\"CHIP\""))
        assertTrue(eventFields.contains("\"kind\":\"CORRECTION\""))
        assertTrue(eventFields.contains("\"label\":\"cor1\""))
        assertFalse(eventFields.contains("\"slot\""))
        // The state chip list keeps its positional slot fields untouched.
        assertTrue(
            line.contains(
                "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"cor1\",\"origin\":\"unknown\"}]",
            ),
        )
        val exported = recorder.exportText(header())
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { 700L }, header = header()).also { it.load() }
        assertEquals(1, reloaded.eventCount())
        assertEquals(exported, reloaded.exportText(header()))
    }

    @Test
    fun truncatesByScalarsAndEscapesControlChars() {
        val recorder = TraceRecorder(temp.root, { 0L }, header = header())
        recorder.enabled = true
        val specialWord = "a\"b\\c\nd\te\u0001f\u00e9\ud83d\ude00"
        val longBefore = "x".repeat(300) + "TAIL"
        val longAfter = "\ud83d\ude00".repeat(100)
        val longChips = (1..10).map { TraceChip("K".repeat(80) + it, it, "L".repeat(80) + it) }
        recorder.record(
            TraceAction.CHIP,
            state(
                before = longBefore,
                after = longAfter,
                word = specialWord,
                composition = "c".repeat(100),
                prev1 = "p".repeat(100),
                prev2 = "q".repeat(100),
                request = "r".repeat(100),
                chips = longChips,
                pack = "s".repeat(100),
                engine = "e".repeat(100),
            ),
            char = "\ud83d\ude00".repeat(10),
            kind = "k".repeat(100),
            slot = 7,
            label = "l".repeat(100),
        )
        val line = eventLines(recorder.exportText(header())).single()

        assertTrue(line.contains("\"before\":\"${"x".repeat(252)}TAIL\""))
        assertTrue(line.contains("\"after\":\"${"\ud83d\ude00".repeat(64)}\""))
        assertTrue(line.contains("\"composition\":\"${"c".repeat(64)}\""))
        assertTrue(line.contains("\"prev1\":\"${"p".repeat(64)}\""))
        assertTrue(line.contains("\"prev2\":\"${"q".repeat(64)}\""))
        assertTrue(line.contains("\"request\":\"${"r".repeat(64)}\""))
        assertTrue(line.contains("\"pack\":\"${"s".repeat(64)}\""))
        assertTrue(line.contains("\"engine\":\"${"e".repeat(64)}\""))
        assertTrue(line.contains("\"char\":\"${"\ud83d\ude00".repeat(8)}\""))
        assertTrue(line.contains("\"kind\":\"${"k".repeat(64)}\""))
        assertTrue(line.contains("\"label\":\"${"l".repeat(64)}\""))
        assertEquals(8, Regex("\\{\"kind\":").findAll(line).count())

        assertFalse(line.contains("\t"))
        assertFalse(line.contains("\u0001"))
        assertTrue(line.contains("\\n"))
        assertTrue(line.contains("\\t"))
        assertTrue(line.contains("\\u0001"))
        assertTrue(line.contains("\\\""))

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { 0L }, header = header()).also { it.load() }
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
        assertEquals(recorder.exportText(header()), tracesFile().readText())
    }

    @Test
    fun loneSurrogatesAreReplacedWithoutBreakingUtf8() {
        val recorder = TraceRecorder(temp.root, { 0L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.LETTER,
            state(word = "\ud83dx", pack = "ok\udfff"),
            char = "\ude00",
        )
        val exported = recorder.exportText(header())
        val line = eventLines(exported).single()
        assertTrue(line.contains("\"word\":\"\ufffdx\""))
        assertTrue(line.contains("\"pack\":\"ok\ufffd\""))
        assertTrue(line.contains("\"char\":\"\ufffd\""))
        assertEquals(exported, exported.toByteArray(Charsets.UTF_8).toString(Charsets.UTF_8))

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { 0L }, header = header()).also { it.load() }
        assertEquals(exported, reloaded.exportText(header()))
    }

    @Test
    fun maxEventsKeepsNewestInFifoOrder() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, maxEvents = 3, header = header())
        recorder.enabled = true
        for (i in 1..5) {
            now = i * 100L
            recorder.record(TraceAction.LETTER, state(word = "w$i"), char = "$i")
        }
        assertEquals(3, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(3, lines.size)
        assertTrue(lines[0].startsWith("{\"t\":300,"))
        assertTrue(lines[2].startsWith("{\"t\":500,"))
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(3, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun defaultCapsAreTwentyThousandEventsAndEightMiB() {
        assertEquals(20_000, TraceRecorder.DEFAULT_MAX_EVENTS)
        assertEquals(8 * 1024 * 1024, TraceRecorder.DEFAULT_MAX_BYTES)

        val recorder = TraceRecorder(temp.root, { 1L }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.LETTER, state(), char = "q")
        val total = TraceRecorder.DEFAULT_MAX_EVENTS + 1
        for (i in 1 until total) {
            recorder.record(TraceAction.LETTER, state(), char = "a")
        }
        assertEquals(TraceRecorder.DEFAULT_MAX_EVENTS, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(TraceRecorder.DEFAULT_MAX_EVENTS, lines.size)
        assertTrue(lines.none { it.contains("\"char\":\"q\"") })
        assertTrue(lines.last().contains("\"char\":\"a\""))
    }

    @Test
    fun maxBytesPrunesOldestAndTinyBudgetsAreDefined() {
        val tinyHeader = TraceHeader("", 0, 0, "")
        val tinyHeaderLine = TraceRecorder(temp.root, { 0L }).exportText(tinyHeader)
            .trimEnd('\n').split('\n').first()
        val tinyHeaderBytes = (tinyHeaderLine + "\n").toByteArray(Charsets.UTF_8).size

        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, maxBytes = 500, header = tinyHeader)
        recorder.enabled = true
        for (i in 1..10) {
            now = i.toLong()
            recorder.record(TraceAction.BOUNDARY, state())
        }
        recorder.flush()
        val content = tracesFile().readText()
        assertTrue(tracesFile().length() <= 500)
        val lines = content.trimEnd('\n').split('\n')
        assertEquals(tinyHeaderLine, lines[0])
        val events = lines.drop(1)
        assertTrue(events.isNotEmpty())
        assertTrue(events.size < 10)
        assertTrue(events.last().startsWith("{\"t\":10,"))
        assertTrue(events.none { it.startsWith("{\"t\":1,") })
        val reloaded = TraceRecorder(temp.root, { now }, header = tinyHeader).also { it.load() }
        assertEquals(events.size, reloaded.eventCount())

        val magicOnlyRoot = temp.newFolder("magic-only")
        val magicOnly = TraceRecorder(
            magicOnlyRoot, { 1L }, maxBytes = tinyHeaderBytes, header = tinyHeader,
        )
        magicOnly.enabled = true
        magicOnly.record(TraceAction.BOUNDARY, state())
        magicOnly.flush()
        assertEquals(tinyHeaderLine + "\n", tracesFile(magicOnlyRoot).readText())
        assertEquals(0, magicOnly.eventCount())

        val emptyRoot = temp.newFolder("empty-budget")
        val empty = TraceRecorder(
            emptyRoot, { 1L }, maxBytes = tinyHeaderBytes - 1, header = tinyHeader,
        )
        empty.enabled = true
        empty.record(TraceAction.BOUNDARY, state())
        empty.flush()
        assertTrue(tracesFile(emptyRoot).isFile)
        assertEquals(0, tracesFile(emptyRoot).length())
        assertEquals(0, empty.eventCount())
    }

    @Test
    fun flushPersistsAtomicallyAndReloadDoesNotDuplicateHeader() {
        var now = 100L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        now = 250L
        recorder.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        recorder.flush()

        val file = tracesFile()
        assertTrue(file.isFile)
        assertFalse(File(file.parentFile!!, file.name + ".tmp").exists())
        val exported = recorder.exportText(header())
        assertEquals(exported, file.readText())
        assertEquals(file.length().toInt(), recorder.byteSize())
        assertEquals(1, file.readText().split('\n').count { it.contains("\"format\":") })

        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(2, reloaded.eventCount())
        assertEquals(exported, reloaded.exportText(header()))
        assertEquals(1, reloaded.exportText(header()).split('\n').count { it.contains("\"format\":") })
    }

    @Test
    fun loadToleratesMissingEmptyCorruptTruncatedAndBadFormat() {
        val header = header()
        var now = 0L
        val source = TraceRecorder(temp.root, { now }, header = header)
        source.enabled = true
        now = 10L
        source.record(TraceAction.START, state())
        now = 20L
        source.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        now = 30L
        source.record(TraceAction.BOUNDARY, state(before = "hola "))
        val lines = source.exportText(header).trimEnd('\n').split('\n')
        val headerLine = lines[0]
        val ev1 = lines[1]
        val ev2 = lines[2]
        val ev3 = lines[3]

        val missing = TraceRecorder(temp.root, { now }, header = header).also { it.load() }
        assertEquals(0, missing.eventCount())

        val emptyRoot = temp.newFolder("empty-file")
        tracesFile(emptyRoot).parentFile?.mkdirs()
        tracesFile(emptyRoot).writeText("")
        val empty = TraceRecorder(emptyRoot, { now }, header = header).also { it.load() }
        assertEquals(0, empty.eventCount())

        val badFormatRoot = temp.newFolder("bad-format")
        tracesFile(badFormatRoot).parentFile?.mkdirs()
        tracesFile(badFormatRoot).writeText(
            headerLine.replace("bloodboard-traces-v2", "bloodboard-traces-v0") + "\n" + ev1 + "\n",
        )
        val badFormat = TraceRecorder(badFormatRoot, { now }, header = header).also { it.load() }
        assertEquals(0, badFormat.eventCount())

        val mixedRoot = temp.newFolder("mixed")
        val mixedFile = tracesFile(mixedRoot)
        mixedFile.parentFile?.mkdirs()
        val prefix = buildString {
            append(headerLine).append('\n')
            append(ev1).append('\n')
            append("garbage line\n")
            append("{\"t\":99,\"action\":\"BOGUS\"}\n")
            append(ev2, 0, ev2.length / 2).append('\n')
            append("{\"t\":\"x\",\"action\":\"LETTER\"}\n")
        }.toByteArray(Charsets.UTF_8)
        val invalidBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte(), '\n'.code.toByte())
        val partialEmoji = "\ud83d\ude00".toByteArray(Charsets.UTF_8).copyOfRange(0, 2)
        mixedFile.writeBytes(
            prefix + invalidBytes + (ev3 + "\n").toByteArray(Charsets.UTF_8) + partialEmoji,
        )
        val mixed = TraceRecorder(mixedRoot, { now }, header = header).also { it.load() }
        assertEquals(2, mixed.eventCount())
        val mixedLines = eventLines(mixed.exportText(header))
        assertEquals(listOf(ev1, ev3), mixedLines)
    }

    @Test
    fun loadEnforcesMaxEventsAndMaxBytes() {
        val header = header()
        var now = 0L
        val source = TraceRecorder(temp.root, { now }, header = header)
        source.enabled = true
        for (i in 1..10) {
            now = i * 10L
            source.record(TraceAction.BOUNDARY, state(word = "w$i"))
        }
        source.flush()

        val eventCapped = TraceRecorder(temp.root, { now }, maxEvents = 3, header = header)
            .also { it.load() }
        assertEquals(3, eventCapped.eventCount())
        val cappedLines = eventLines(eventCapped.exportText(header))
        assertTrue(cappedLines.first().startsWith("{\"t\":80,"))
        assertTrue(cappedLines.last().startsWith("{\"t\":100,"))

        val fullSize = tracesFile().length().toInt()
        val cap = fullSize / 2
        val byteCapped = TraceRecorder(temp.root, { now }, maxBytes = cap, header = header)
            .also { it.load() }
        assertTrue(byteCapped.eventCount() >= 1)
        assertTrue(byteCapped.eventCount() < 10)
        assertTrue(eventLines(byteCapped.exportText(header)).last().startsWith("{\"t\":100,"))
        byteCapped.flush()
        assertTrue(tracesFile().length() <= cap)
    }

    @Test
    fun clearEmptiesMemoryAndDeletesFile() {
        val recorder = TraceRecorder(temp.root, { 0L }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        assertTrue(tracesFile().isFile)

        recorder.clear()
        assertFalse(tracesFile().exists())
        assertEquals(0, recorder.eventCount())
        assertEquals(HEADER_LINE + "\n", recorder.exportText(header()))
        val reloaded = TraceRecorder(temp.root, { 0L }, header = header()).also { it.load() }
        assertEquals(0, reloaded.eventCount())
        assertTrue(eventLines(reloaded.exportText(header())).isEmpty())
    }

    @Test
    fun writeFailuresAreTolerated() {
        val blocked = File(temp.root, "teclado_blood")
        blocked.writeText("not a directory")
        val recorder = TraceRecorder(temp.root, { 0L }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        recorder.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        recorder.flush()
        recorder.clear()
        assertTrue(blocked.isFile)
        assertEquals("not a directory", blocked.readText())
        assertFalse(tracesFile().exists())

        val fileRoot = File(temp.root, "rootfile")
        fileRoot.writeText("x")
        val bad = TraceRecorder(fileRoot, { 0L }, header = header())
        bad.enabled = true
        bad.record(TraceAction.START, state())
        bad.flush()
        bad.load()
        bad.clear()
        assertTrue(fileRoot.isFile)
        assertEquals("x", fileRoot.readText())
    }

    @Test
    fun concurrentRecordsStayBoundedAndDoNotThrow() {
        val recorder = TraceRecorder(
            temp.root, { 5_000L }, maxEvents = 40, maxBytes = 64 * 1024, header = header(),
        )
        recorder.enabled = true
        val start = CountDownLatch(1)
        val done = CountDownLatch(2)
        val workers = (0..1).map { worker ->
            Thread {
                start.await()
                repeat(100) { i ->
                    recorder.record(TraceAction.LETTER, state(word = "w$worker"), char = "$i")
                }
                done.countDown()
            }.also { it.start() }
        }
        start.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        workers.forEach { it.join() }
        assertEquals(40, recorder.eventCount())
        recorder.flush()
        assertTrue(tracesFile().length() <= 64 * 1024)
        val reloaded = TraceRecorder(temp.root, { 5_000L }, header = header()).also { it.load() }
        assertEquals(40, reloaded.eventCount())
    }

    @Test
    fun privacyExactKeysAndHeaderSanitization() {
        val recorder = TraceRecorder(temp.root, { 1L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.CHIP,
            state(
                before = "Hola ",
                after = "mundo",
                word = "Hola",
                prev1 = "Hola",
                chips = listOf(TraceChip("NEXT_WORD", 1, "que")),
            ),
            kind = "NEXT_WORD",
            slot = 1,
            label = "que",
        )
        recorder.record(TraceAction.START, state())
        val lines = recorder.exportText(header()).trimEnd('\n').split('\n')
        assertEquals(3, lines.size)
        assertEquals(
            setOf("format", "app", "app_code", "android_api", "abi"),
            keysIn(lines[0]),
        )
        val chipKeys = setOf(
            "t", "action", "kind", "slot", "label", "origin", "before", "after", "word",
            "composition", "prev1", "prev2", "request", "pack", "engine",
            "autocorrect", "suggestions", "chips",
        )
        assertEquals(chipKeys, keysIn(lines[1]))
        val startKeys = setOf(
            "t", "action", "before", "after", "word", "composition", "prev1",
            "prev2", "request", "pack", "engine", "autocorrect", "suggestions", "chips",
        )
        assertEquals(startKeys, keysIn(lines[2]))
        val combined = lines.joinToString("\n")
        assertFalse(combined.contains("package"))
        assertFalse(combined.contains("device"))
        assertFalse(combined.contains("model"))
        assertFalse(combined.contains("filesDir"))

        val dirty = TraceHeader(
            versionName = "0.1.25\nblood\tinjected",
            versionCode = 26,
            androidApi = 35,
            abi = "x".repeat(200) + "\u0001",
        )
        val dirtyText = TraceRecorder(temp.root, { 1L }).exportText(dirty).trimEnd('\n')
        assertTrue(dirtyText.startsWith("{\"format\":\"bloodboard-traces-v2\",\"app\":\"0.1.25 blood injected\""))
        assertFalse(dirtyText.contains("\n"))
        assertFalse(dirtyText.contains("\t"))
        assertFalse(dirtyText.contains("\u0001"))
        val abiStart = dirtyText.indexOf("\"abi\":\"") + 7
        val abiEnd = dirtyText.indexOf('"', abiStart)
        val abiValue = dirtyText.substring(abiStart, abiEnd)
        assertEquals(120, abiValue.codePointCount(0, abiValue.length))
    }

    @Test
    fun serializerParserRoundTripKeepsEvents() {
        val header = header()
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header)
        recorder.enabled = true
        val steps = listOf(
            Triple(TraceAction.START, state(), null),
            Triple(
                TraceAction.LETTER,
                state(
                    before = "a\tb\nc",
                    word = "ho\"la\\",
                    prev1 = "qué",
                    chips = listOf(TraceChip("CORRECTION", 0, "hola")),
                ),
                "h",
            ),
            Triple(
                TraceAction.BACKSPACE,
                state(composition = "\ud83d\ude00\u00e9", engine = "UNAVAILABLE", autocorrect = true, suggestions = false),
                null,
            ),
            Triple(TraceAction.COMMIT, state(after = "tail"), null),
            Triple(TraceAction.STOP, state(), null),
        )
        steps.forEachIndexed { index, (action, st, ch) ->
            now = (index + 1) * 50L
            if (action == TraceAction.LETTER) {
                recorder.record(action, st, char = ch, kind = "CORRECTION", slot = 0, label = "hola")
            } else {
                recorder.record(action, st)
            }
        }
        val exported = recorder.exportText(header)
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header).also { it.load() }
        assertEquals(5, reloaded.eventCount())
        assertEquals(exported, reloaded.exportText(header))
        assertEquals(exported, tracesFile().readText())
    }

    @Test
    fun flushRunsOnConfiguredExecutorAndNotBeforeItDrains() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 100L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        assertFalse(tracesFile().exists())
        assertEquals(1, executor.pending)
        executor.drain()
        assertTrue(tracesFile().isFile)
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        assertEquals(recorder.exportText(header()), tracesFile().readText())
    }

    @Test
    fun flushRunsOnBackgroundWorkerThread() {
        val workerName = AtomicReference("")
        val pool = Executors.newSingleThreadExecutor { runnable ->
            Thread({
                workerName.set(Thread.currentThread().name)
                runnable.run()
            }, "trace-test-worker")
        }
        try {
            val recorder = TraceRecorder(temp.root, { 100L }, header = header(), ioExecutor = pool)
            recorder.enabled = true
            recorder.record(TraceAction.START, state())
            recorder.flush()
            pool.shutdown()
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
            assertEquals("trace-test-worker", workerName.get())
            assertFalse(workerName.get() == Thread.currentThread().name)
            assertTrue(tracesFile().isFile)
            assertEquals(recorder.exportText(header()), tracesFile().readText())
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun flushQueuedBeforeExecutorShutdownStillPersistsAndRejectsLaterWork() {
        val pool = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "trace-test-worker")
        }
        val recorder = TraceRecorder(temp.root, { 100L }, header = header(), ioExecutor = pool)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertTrue(tracesFile().isFile)
        val persisted = tracesFile().readText()
        assertEquals(recorder.exportText(header()), persisted)

        recorder.record(TraceAction.LETTER, state(before = "a"), char = "a")
        recorder.flush()
        assertEquals(2, recorder.eventCount())
        assertEquals(persisted, tracesFile().readText())
    }

    @Test
    fun incrementalFlushAppendsOnlyNewLinesAndSkipsWhenClean() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 100L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        executor.drain()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        val before = tracesFile().readBytes()

        recorder.record(TraceAction.LETTER, state(before = "a"), char = "a")
        recorder.record(TraceAction.BOUNDARY, state(before = "a "), char = " ")
        recorder.flush()
        assertEquals(1, executor.pending)
        assertTrue(tracesFile().readBytes().contentEquals(before))
        executor.drain()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(1, recorder.appendFlushes)
        val after = tracesFile().readBytes()
        assertTrue(after.size > before.size)
        assertTrue(after.copyOfRange(0, before.size).contentEquals(before))
        assertEquals(recorder.exportText(header()), tracesFile().readText())

        val cleanLength = tracesFile().length()
        recorder.flush()
        executor.drain()
        assertEquals(cleanLength, tracesFile().length())
        assertEquals(1, recorder.appendFlushes)
        assertEquals(1, recorder.rewriteFlushes)

        val reloaded = TraceRecorder(temp.root, { 100L }, header = header()).also { it.load() }
        assertEquals(3, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun loadAsyncMergesDiskBeforeBufferedAndAppendsBufferedLines() {
        val source = TraceRecorder(temp.root, { 0L }, header = header())
        source.enabled = true
        source.record(TraceAction.START, state())
        source.record(TraceAction.LETTER, state(before = "d"), char = "d")
        source.flush()
        val diskText = tracesFile().readText()

        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 1_000L }, header = header(), ioExecutor = executor)
        recorder.loadAsync()
        recorder.enabled = true
        recorder.record(TraceAction.LETTER, state(before = "b"), char = "b")
        recorder.record(TraceAction.LETTER, state(before = "bb"), char = "m")
        assertFalse(recorder.exportText(header()).contains("\"char\":\"d\""))
        assertEquals(1, executor.pending)
        executor.drain()
        assertEquals(4, recorder.eventCount())
        assertEquals(diskText, tracesFile().readText())
        val merged = recorder.exportText(header()).trimEnd('\n').split('\n')
        assertEquals(5, merged.size)
        assertTrue(merged[2].contains("\"char\":\"d\""))
        assertTrue(merged[3].contains("\"char\":\"b\""))
        assertTrue(merged[4].contains("\"char\":\"m\""))
        val mergedBytes = recorder.exportText(header()).toByteArray(Charsets.UTF_8).size
        assertEquals(mergedBytes, recorder.byteSize())

        recorder.flush()
        executor.drain()
        assertEquals(0, recorder.rewriteFlushes)
        assertEquals(1, recorder.appendFlushes)
        assertEquals(recorder.exportText(header()), tracesFile().readText())
        assertEquals(tracesFile().length().toInt(), recorder.byteSize())
        val reloaded = TraceRecorder(temp.root, { 1_000L }, header = header()).also { it.load() }
        assertEquals(4, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun loadAsyncCapsMergesAndForcesRewriteWhenPruned() {
        val rootA = temp.newFolder("capped-load")
        val sourceA = TraceRecorder(rootA, { 0L }, header = header())
        sourceA.enabled = true
        for (i in 1..4) sourceA.record(TraceAction.LETTER, state(before = "w$i"), char = "$i")
        sourceA.flush()

        val execA = ManualExecutor()
        val capped = TraceRecorder(rootA, { 0L }, maxEvents = 3, header = header(), ioExecutor = execA)
        capped.enabled = true
        capped.loadAsync()
        execA.drain()
        assertEquals(3, capped.eventCount())
        val loadedLines = eventLines(capped.exportText(header()))
        assertEquals(3, loadedLines.size)
        assertTrue(loadedLines.first().contains("\"char\":\"2\""))
        assertTrue(loadedLines.last().contains("\"char\":\"4\""))
        capped.record(TraceAction.LETTER, state(before = "w5"), char = "5")
        capped.flush()
        execA.drain()
        assertEquals(1, capped.rewriteFlushes)
        assertEquals(0, capped.appendFlushes)
        assertEquals(capped.exportText(header()), tracesFile(rootA).readText())
        assertTrue(tracesFile(rootA).readText().contains("\"char\":\"5\""))

        val rootB = temp.newFolder("merged-capped")
        val sourceB = TraceRecorder(rootB, { 0L }, header = header())
        sourceB.enabled = true
        for (i in 1..4) sourceB.record(TraceAction.LETTER, state(before = "w$i"), char = "$i")
        sourceB.flush()

        val execB = ManualExecutor()
        val merged = TraceRecorder(rootB, { 0L }, maxEvents = 3, header = header(), ioExecutor = execB)
        merged.loadAsync()
        merged.enabled = true
        merged.record(TraceAction.LETTER, state(before = "b1"), char = "b")
        merged.record(TraceAction.LETTER, state(before = "b2"), char = "m")
        assertEquals(1, execB.pending)
        execB.drain()
        assertEquals(3, merged.eventCount())
        val mergedLines = eventLines(merged.exportText(header()))
        assertEquals(3, mergedLines.size)
        assertTrue(mergedLines[0].contains("\"char\":\"4\""))
        assertTrue(mergedLines[1].contains("\"char\":\"b\""))
        assertTrue(mergedLines[2].contains("\"char\":\"m\""))
        merged.flush()
        execB.drain()
        assertEquals(1, merged.rewriteFlushes)
        assertEquals(0, merged.appendFlushes)
        assertEquals(merged.exportText(header()), tracesFile(rootB).readText())
    }

    @Test
    fun loadAsyncMissingFileKeepsBufferedEvents() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.loadAsync()
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.record(TraceAction.LETTER, state(before = "a"), char = "a")
        executor.drain()
        assertEquals(2, recorder.eventCount())
        assertFalse(tracesFile().exists())
        recorder.flush()
        executor.drain()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        assertEquals(recorder.exportText(header()), tracesFile().readText())
    }

    @Test
    fun clearInvalidatesQueuedLoadAsyncAndFlushWithoutResurrection() {
        val source = TraceRecorder(temp.root, { 0L }, header = header())
        source.enabled = true
        source.record(TraceAction.START, state())
        source.record(TraceAction.LETTER, state(before = "o"), char = "o")
        source.flush()
        assertTrue(tracesFile().isFile)
        val emptyExport = TraceRecorder(temp.root, { 0L }, header = header()).exportText(header())

        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.loadAsync()
        recorder.clear()
        executor.drain()
        assertEquals(0, recorder.eventCount())
        assertFalse(tracesFile().exists())
        assertEquals(emptyExport, recorder.exportText(header()))

        val rootFlush = temp.newFolder("clear-flush")
        val execFlush = ManualExecutor()
        val flushing = TraceRecorder(rootFlush, { 0L }, header = header(), ioExecutor = execFlush)
        flushing.enabled = true
        flushing.record(TraceAction.START, state())
        flushing.flush()
        flushing.clear()
        execFlush.drain()
        assertFalse(tracesFile(rootFlush).exists())
        assertEquals(0, flushing.eventCount())
        assertEquals(0, flushing.rewriteFlushes)

        flushing.record(TraceAction.LETTER, state(before = "n"), char = "n")
        flushing.flush()
        execFlush.drain()
        assertTrue(tracesFile(rootFlush).isFile)
        val text = tracesFile(rootFlush).readText()
        assertEquals(flushing.exportText(header()), text)
        assertFalse(text.contains("\"action\":\"START\""))
        assertTrue(text.contains("\"action\":\"LETTER\""))
        assertEquals(1, flushing.rewriteFlushes)
        assertEquals(0, flushing.appendFlushes)
    }

    @Test
    fun cancelPendingFlushSkipsQueuedFlushesButKeepsBufferedEvents() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        recorder.cancelPendingFlush()
        executor.drain()
        assertFalse(tracesFile().exists())
        assertEquals(1, recorder.eventCount())
        assertEquals(0, recorder.rewriteFlushes)

        recorder.record(TraceAction.LETTER, state(before = "a"), char = "a")
        recorder.flush()
        recorder.flush()
        recorder.cancelPendingFlush()
        executor.drain()
        assertFalse(tracesFile().exists())
        assertEquals(2, recorder.eventCount())
        assertEquals(0, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)

        recorder.flush()
        executor.drain()
        assertTrue(tracesFile().isFile)
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(recorder.exportText(header()), tracesFile().readText())
        assertEquals(2, recorder.eventCount())
    }

    @Test
    fun disablingBeforeDrainPersistsCapturedEventsButRejectsNewOnes() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.record(TraceAction.STOP, state())
        recorder.flush()
        recorder.enabled = false
        executor.drain()
        assertTrue(tracesFile().isFile)
        val text = tracesFile().readText()
        assertEquals(recorder.exportText(header()), text)
        assertTrue(text.contains("\"action\":\"START\""))
        assertTrue(text.contains("\"action\":\"STOP\""))
        assertEquals(2, recorder.eventCount())

        recorder.record(TraceAction.LETTER, state(before = "z"), char = "z")
        assertEquals(2, recorder.eventCount())
        recorder.flush()
        executor.drain()
        assertEquals(text, tracesFile().readText())
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)

        val rootEmpty = temp.newFolder("disabled-empty")
        val execEmpty = ManualExecutor()
        val disabled = TraceRecorder(rootEmpty, { 0L }, header = header(), ioExecutor = execEmpty)
        disabled.flush()
        execEmpty.drain()
        assertFalse(tracesFile(rootEmpty).exists())
        assertEquals(0, disabled.rewriteFlushes)
    }

    @Test
    fun missingOrTamperedFileFallsBackToRewrite() {
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        executor.drain()
        assertEquals(1, recorder.rewriteFlushes)

        val file = tracesFile()
        assertTrue(file.delete())
        recorder.record(TraceAction.LETTER, state(before = "a"), char = "a")
        recorder.flush()
        executor.drain()
        assertTrue(file.isFile)
        assertEquals(2, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        assertEquals(recorder.exportText(header()), file.readText())

        file.writeText(file.readText() + "garbage\n")
        recorder.record(TraceAction.LETTER, state(before = "ab"), char = "b")
        recorder.flush()
        executor.drain()
        assertEquals(3, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        assertEquals(recorder.exportText(header()), file.readText())
        assertFalse(file.readText().contains("garbage"))
    }

    @Test
    fun prunedOrCorruptDiskStateForcesCompactRewrite() {
        val pruneRoot = temp.newFolder("prune")
        val execPrune = ManualExecutor()
        val pruned = TraceRecorder(pruneRoot, { 0L }, maxEvents = 2, header = header(), ioExecutor = execPrune)
        pruned.enabled = true
        pruned.record(TraceAction.START, state())
        pruned.record(TraceAction.LETTER, state(before = "a"), char = "a")
        pruned.flush()
        execPrune.drain()
        assertEquals(1, pruned.rewriteFlushes)
        assertTrue(tracesFile(pruneRoot).readText().contains("\"action\":\"START\""))
        pruned.record(TraceAction.LETTER, state(before = "ab"), char = "b")
        pruned.flush()
        execPrune.drain()
        assertEquals(2, pruned.rewriteFlushes)
        assertEquals(0, pruned.appendFlushes)
        assertEquals(pruned.exportText(header()), tracesFile(pruneRoot).readText())
        assertFalse(tracesFile(pruneRoot).readText().contains("\"action\":\"START\""))

        val corruptRoot = temp.newFolder("corrupt")
        val source = TraceRecorder(corruptRoot, { 0L }, header = header())
        source.enabled = true
        source.record(TraceAction.START, state())
        source.flush()
        val corruptFile = tracesFile(corruptRoot)
        corruptFile.appendText("garbage line\n")
        val execCorrupt = ManualExecutor()
        val loaded = TraceRecorder(corruptRoot, { 0L }, header = header(), ioExecutor = execCorrupt)
        loaded.loadAsync()
        execCorrupt.drain()
        assertEquals(1, loaded.eventCount())
        loaded.enabled = true
        loaded.record(TraceAction.STOP, state())
        loaded.flush()
        execCorrupt.drain()
        assertEquals(1, loaded.rewriteFlushes)
        assertEquals(0, loaded.appendFlushes)
        val fixed = corruptFile.readText()
        assertFalse(fixed.contains("garbage"))
        assertEquals(loaded.exportText(header()), fixed)
        assertEquals(2, loaded.eventCount())
    }

    @Test
    fun blockingLoadRunsOnIoExecutorAndCompletesBeforeReturning() {
        val source = TraceRecorder(temp.root, { 0L }, header = header())
        source.enabled = true
        source.record(TraceAction.START, state())
        source.flush()
        val pool = Executors.newSingleThreadExecutor()
        try {
            val loaded = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = pool)
            loaded.load()
            assertEquals(1, loaded.eventCount())
            assertEquals(source.exportText(header()), loaded.exportText(header()))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun byteSizeMatchesFlushWithPruningAndLoads() {
        val tinyHeader = TraceHeader("", 0, 0, "")
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, maxBytes = 500, header = tinyHeader)
        recorder.enabled = true
        for (i in 1..10) {
            now = i.toLong()
            recorder.record(TraceAction.BOUNDARY, state())
        }
        assertEquals(10, recorder.eventCount())
        val predicted = recorder.byteSize()
        assertTrue(predicted <= 500)
        recorder.flush()
        assertEquals(tracesFile().length().toInt(), predicted)
        assertEquals(predicted, recorder.byteSize())
        assertTrue(recorder.eventCount() < 10)
        assertEquals(tracesFile().length().toInt(), recorder.byteSize())
        val loaded = TraceRecorder(temp.root, { now }, maxBytes = 500, header = tinyHeader).also { it.load() }
        assertEquals(recorder.byteSize(), loaded.byteSize())
        assertEquals(tracesFile().length().toInt(), loaded.byteSize())
    }

    @Test
    fun asyncWriteFailureLeavesBufferIntactAndDoesNotThrow() {
        val blocked = File(temp.root, "teclado_blood")
        blocked.writeText("not a directory")
        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 0L }, header = header(), ioExecutor = executor)
        recorder.enabled = true
        recorder.record(TraceAction.START, state())
        recorder.flush()
        executor.drain()
        assertEquals(1, recorder.eventCount())
        assertEquals(0, recorder.rewriteFlushes)
        assertEquals("not a directory", blocked.readText())
    }

    @Test
    fun v2EventLinesHaveSchemaOrderAndLeanStop() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true

        now = 10L
        recorder.record(
            TraceAction.RESULT,
            state(
                request = "ForWord",
                word = "hola",
                chips = listOf(TraceChip("CORRECTION", 1, "hola2")),
            ),
            requestId = 7L,
            latencyMs = 42L,
            outcome = "ok",
        )
        for ((index, outcome) in listOf("stale", "error", "cancelled").withIndex()) {
            now = 20L + index
            recorder.record(
                TraceAction.RESULT,
                state(request = "ForNextWord", prev1 = "Hola"),
                requestId = 8L + index,
                latencyMs = 5L,
                outcome = outcome,
            )
        }
        now = 30L
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "chip_apply",
            hostOk = false,
            failed = listOf("finish_composing", "delete_surrounding"),
            decision = "Replace",
            deleteCount = 4L,
        )
        now = 31L
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "sync_composition",
            hostOk = true,
        )
        now = 32L
        recorder.record(
            TraceAction.HOST,
            state(),
            op = "reset_composition",
            hostOk = true,
        )
        now = 40L
        recorder.record(TraceAction.STOP, state(), stopReason = "field_end")

        val lines = eventLines(recorder.exportText(header()))
        assertEquals(8, lines.size)
        assertEquals(
            "{\"t\":10,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":7," +
                "\"latency_ms\":42,\"outcome\":\"ok\",\"word\":\"hola\",\"composition\":\"\"," +
                "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola2\"," +
                "\"origin\":\"unknown\"}]," +
                "\"before\":\"\",\"after\":\"\",\"prev1\":\"\",\"prev2\":\"\"," +
                "\"pack\":\"es 0.2.3\",\"engine\":\"READY\",\"autocorrect\":false," +
                "\"suggestions\":true}",
            lines[0],
        )
        assertEquals(
            setOf(
                "t", "action", "request", "request_id", "latency_ms", "outcome",
                "word", "composition", "chips", "before", "after", "prev1", "prev2",
                "pack", "engine", "autocorrect", "suggestions",
            ),
            topLevelKeys(lines[0]),
        )
        assertEquals(listOf("stale", "error", "cancelled"), lines.subList(1, 4).map {
            Regex("\"outcome\":\"([a-z]+)\"").find(it)!!.groupValues[1]
        })
        assertEquals(
            "{\"t\":30,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":false," +
                "\"failed\":[\"finish_composing\",\"delete_surrounding\"]," +
                "\"decision\":\"Replace\",\"delete_count\":4," +
                "\"before\":\"\",\"after\":\"\",\"word\":\"\",\"composition\":\"\"," +
                "\"prev1\":\"\",\"prev2\":\"\",\"request\":\"ForWord\",\"pack\":\"es 0.2.3\"," +
                "\"engine\":\"READY\",\"autocorrect\":false,\"suggestions\":true,\"chips\":[]}",
            lines[4],
        )
        assertEquals(
            setOf(
                "t", "action", "op", "ok", "failed", "decision", "delete_count",
                "before", "after", "word", "composition", "prev1", "prev2", "request",
                "pack", "engine", "autocorrect", "suggestions", "chips",
            ),
            topLevelKeys(lines[4]),
        )
        assertEquals(
            setOf(
                "t", "action", "op", "ok", "failed", "before", "after", "word",
                "composition", "prev1", "prev2", "request", "pack", "engine",
                "autocorrect", "suggestions", "chips",
            ),
            topLevelKeys(lines[5]),
        )
        assertFalse(lines[5].contains("\"decision\""))
        assertFalse(lines[5].contains("\"delete_count\""))
        assertTrue(lines[5].contains("\"op\":\"sync_composition\""))
        assertEquals("{\"t\":40,\"action\":\"STOP\",\"reason\":\"field_end\"}", lines[7])
        assertEquals(setOf("t", "action", "reason"), topLevelKeys(lines[7]))
        assertFalse(lines[7].contains("\"before\""))

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(8, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun canonicalV2LoadFlushesAppendOnlyAndRoundTripsExportTextAndLoadAsync() {
        var now = 0L
        val source = TraceRecorder(temp.root, { now }, header = header())
        source.enabled = true
        now = 10L
        source.record(TraceAction.START, state())
        now = 20L
        source.record(
            TraceAction.RESULT,
            state(request = "ForWord", word = "hola"),
            requestId = 1L,
            latencyMs = 8L,
            outcome = "ok",
        )
        now = 30L
        source.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "sync_composition",
            hostOk = true,
        )
        now = 40L
        source.record(TraceAction.STOP, state(), stopReason = "field_end")
        source.flush()
        val canonical = tracesFile().readText()

        val loader = TraceRecorder(temp.root, { now }, header = header())
        loader.load()
        assertEquals(4, loader.eventCount())
        assertEquals(canonical, loader.exportText(header()))
        loader.enabled = true
        now = 50L
        loader.record(TraceAction.LETTER, state(before = "h", word = "h"), char = "h")
        loader.flush()
        assertEquals(0, loader.rewriteFlushes)
        assertEquals(1, loader.appendFlushes)
        val appended = tracesFile().readText()
        assertTrue(appended.startsWith(canonical))
        assertEquals(loader.exportText(header()), appended)

        val executor = ManualExecutor()
        val async = TraceRecorder(temp.root, { now }, header = header(), ioExecutor = executor)
        async.loadAsync()
        executor.drain()
        assertEquals(5, async.eventCount())
        assertEquals(appended, async.exportText(header()))
    }

    @Test
    fun v1LoadRewritesToV2OnNextFlushThenAppendsIncrementally() {
        val legacy = LEGACY_HEADER_LINE + "\n" +
            "{\"t\":10,\"action\":\"START\",\"before\":\"\",\"after\":\"\",\"word\":\"\"," +
            "\"composition\":\"\",\"prev1\":\"\",\"prev2\":\"\",\"request\":\"\"," +
            "\"pack\":\"\",\"engine\":\"IDLE\",\"autocorrect\":false," +
            "\"suggestions\":true,\"chips\":[]}\n" +
            "{\"t\":20,\"action\":\"STOP\"}\n"
        tracesFile().parentFile?.mkdirs()
        tracesFile().writeText(legacy)

        val recorder = TraceRecorder(temp.root, { 1_000L }, header = header())
        recorder.load()
        assertEquals(2, recorder.eventCount())
        val exported = recorder.exportText(header())
        assertTrue(exported.startsWith(HEADER_LINE + "\n"))
        assertTrue(exported.contains("{\"t\":20,\"action\":\"STOP\",\"reason\":\"disabled\"}"))
        assertTrue(exported.contains("\"pack\":\"\",\"engine\":\"IDLE\""))

        recorder.enabled = true
        recorder.flush()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        assertEquals(exported, tracesFile().readText())

        recorder.record(TraceAction.LETTER, state(before = "a", word = "a"), char = "a")
        recorder.flush()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(1, recorder.appendFlushes)
        val appended = tracesFile().readText()
        assertTrue(appended.startsWith(exported))
        val reloaded = TraceRecorder(temp.root, { 1_000L }, header = header()).also { it.load() }
        assertEquals(3, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun loadAsyncAcceptsV1AndMergesBufferedEventsBeforeRewriting() {
        val legacy = LEGACY_HEADER_LINE + "\n" +
            "{\"t\":5,\"action\":\"START\",\"suggestions\":true}\n"
        tracesFile().parentFile?.mkdirs()
        tracesFile().writeText(legacy)

        val executor = ManualExecutor()
        val recorder = TraceRecorder(temp.root, { 500L }, header = header(), ioExecutor = executor)
        recorder.loadAsync()
        recorder.enabled = true
        recorder.record(TraceAction.LETTER, state(before = "n"), char = "n")
        executor.drain()
        assertEquals(2, recorder.eventCount())
        val merged = eventLines(recorder.exportText(header()))
        assertEquals(2, merged.size)
        assertTrue(merged[0].contains("\"action\":\"START\""))
        assertTrue(merged[1].contains("\"char\":\"n\""))

        recorder.flush()
        executor.drain()
        assertEquals(1, recorder.rewriteFlushes)
        assertEquals(0, recorder.appendFlushes)
        val rewritten = tracesFile().readText()
        assertTrue(rewritten.startsWith(HEADER_LINE + "\n"))
        assertEquals(recorder.exportText(header()), rewritten)
    }

    @Test
    fun v2LoadSkipsMalformedLinesAndNormalizesUnknownEnums() {
        val root = temp.newFolder("v2-malformed")
        val file = tracesFile(root)
        file.parentFile?.mkdirs()
        val validResult = "{\"t\":1,\"action\":\"RESULT\",\"request\":\"ForWord\"," +
            "\"request_id\":1,\"latency_ms\":9,\"outcome\":\"ok\",\"word\":\"hola\"," +
            "\"composition\":\"\",\"chips\":[],\"before\":\"\",\"after\":\"\"," +
            "\"prev1\":\"\",\"prev2\":\"\",\"pack\":\"es 1\",\"engine\":\"READY\"," +
            "\"autocorrect\":false,\"suggestions\":true}"
        val normalizedHost = "{\"t\":2,\"action\":\"HOST\",\"op\":\"sync_composition\"," +
            "\"ok\":false,\"failed\":[\"bogus\",\"finish_composing\",\"bogus\"]," +
            "\"decision\":\"weird\",\"delete_count\":3,\"before\":\"\",\"after\":\"\"," +
            "\"word\":\"\",\"composition\":\"\",\"prev1\":\"\",\"prev2\":\"\"," +
            "\"request\":\"ForWord\",\"pack\":\"es 1\",\"engine\":\"READY\"," +
            "\"autocorrect\":false,\"suggestions\":true,\"chips\":[]}"
        val text = buildString {
            append(HEADER_LINE).append('\n')
            append(validResult).append('\n')
            append(normalizedHost).append('\n')
            append("{\"t\":3,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":2,\"latency_ms\":1}\n")
            append("{\"t\":4,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":2,\"latency_ms\":1,\"outcome\":\"bogus\"}\n")
            append("{\"t\":5,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":2,\"latency_ms\":-1,\"outcome\":\"ok\"}\n")
            append("{\"t\":6,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":\"x\",\"latency_ms\":1,\"outcome\":\"ok\"}\n")
            append("{\"t\":7,\"action\":\"HOST\",\"op\":\"bogus\",\"ok\":true,\"failed\":[]}\n")
            append("{\"t\":8,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":\"x\"}\n")
            append("{\"t\":9,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":\"yes\",\"failed\":[]}\n")
            append("{\"t\":10,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":[],\"delete_count\":-2}\n")
            append("{\"t\":11,\"action\":\"STOP\",\"reason\":5}\n")
        }
        file.writeText(text)

        val recorder = TraceRecorder(root, { 0L }, header = header()).also { it.load() }
        assertEquals(2, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(2, lines.size)
        assertTrue(lines[0].contains("\"outcome\":\"ok\""))
        assertTrue(lines[1].contains("\"failed\":[\"other\",\"finish_composing\"]"))
        assertTrue(lines[1].contains("\"decision\":\"other\""))
        assertTrue(lines[1].contains("\"delete_count\":3"))

        val unknownRoot = temp.newFolder("unknown-format")
        tracesFile(unknownRoot).parentFile?.mkdirs()
        tracesFile(unknownRoot).writeText(
            HEADER_LINE.replace("bloodboard-traces-v2", "bloodboard-traces-v9") + "\n" +
                validResult + "\n",
        )
        val unknown = TraceRecorder(unknownRoot, { 0L }, header = header()).also { it.load() }
        assertEquals(0, unknown.eventCount())
    }

    @Test
    fun chipOriginIsSerializedAfterLabelAndUnknownCollapses() {
        val recorder = TraceRecorder(temp.root, { 10L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.RESULT,
            state(
                request = "ForWord",
                word = "hola",
                chips = listOf(
                    TraceChip("CORRECTION", 1, "hola", "pack"),
                    TraceChip("PREFIX", 0, "holanda", "user"),
                    TraceChip("PREFIX", 2, "holaaa", "learned"),
                    TraceChip("PREFIX", 2, "raro", "bogus"),
                ),
            ),
            requestId = 1L,
            latencyMs = 3L,
            outcome = "ok",
        )
        val line = eventLines(recorder.exportText(header())).single()
        assertTrue(
            line.contains(
                "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola\",\"origin\":\"pack\"}," +
                    "{\"kind\":\"PREFIX\",\"slot\":0,\"label\":\"holanda\",\"origin\":\"user\"}," +
                    "{\"kind\":\"PREFIX\",\"slot\":2,\"label\":\"holaaa\",\"origin\":\"learned\"}," +
                    "{\"kind\":\"PREFIX\",\"slot\":2,\"label\":\"raro\",\"origin\":\"unknown\"}]",
            ),
        )
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { 10L }, header = header()).also { it.load() }
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun chipScoreIsSerializedOnlyWhenPositiveAndOldTracesDefaultToZero() {
        val root = temp.newFolder("chip-score")
        val recorder = TraceRecorder(root, { 10L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.RESULT,
            state(
                request = "ForWord",
                word = "Xko",
                chips = listOf(
                    TraceChip("CORRECTION", 1, "Xkora", "pack", 900L),
                    TraceChip("PREFIX", 0, "Xkorx", "unknown", 0L),
                ),
            ),
            requestId = 1L,
            latencyMs = 3L,
            outcome = "ok",
        )
        val line = eventLines(recorder.exportText(header())).single()
        assertTrue(
            line.contains(
                "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\"," +
                    "\"origin\":\"pack\",\"score\":900}," +
                    "{\"kind\":\"PREFIX\",\"slot\":0,\"label\":\"Xkorx\",\"origin\":\"unknown\"}]",
            ),
        )
        recorder.flush()
        val reloaded = TraceRecorder(root, { 10L }, header = header()).also { it.load() }
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))

        // Legacy trace without score keeps its exact bytes when rewritten (score 0 omitted).
        val legacyRoot = temp.newFolder("chip-score-legacy")
        val legacyFile = tracesFile(legacyRoot)
        legacyFile.parentFile?.mkdirs()
        val legacyLine = "{\"t\":1,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":1," +
            "\"latency_ms\":3,\"outcome\":\"ok\",\"word\":\"Xko\",\"composition\":\"\"," +
            "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\",\"origin\":\"pack\"}]}"
        legacyFile.writeText(HEADER_LINE + "\n" + legacyLine + "\n")
        val legacy = TraceRecorder(legacyRoot, { 10L }, header = header()).also { it.load() }
        val loaded = eventLines(legacy.exportText(header())).single()
        assertTrue(loaded.contains("\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\",\"origin\":\"pack\"}]"))
        assertFalse(loaded.contains("\"score\""))
    }

    @Test
    fun chipScoreNegativeOrNonNumericRejectsChipOnLoad() {
        val root = temp.newFolder("chip-score-invalid")
        val file = tracesFile(root)
        file.parentFile?.mkdirs()
        val base = "\"t\":1,\"action\":\"RESULT\",\"request\":\"ForWord\",\"request_id\":1," +
            "\"latency_ms\":3,\"outcome\":\"ok\",\"word\":\"Xko\",\"composition\":\"\"," +
            "\"before\":\"\",\"after\":\"\",\"prev1\":\"\",\"prev2\":\"\",\"pack\":\"\"," +
            "\"engine\":\"READY\",\"autocorrect\":false,\"suggestions\":true,\"chips\":"
        val negative = "{" + base +
            "[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\",\"origin\":\"pack\",\"score\":-1}]}"
        val nonNumeric = "{" + base +
            "[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\",\"origin\":\"pack\",\"score\":\"900\"}]}"
        val valid = "{" + base +
            "[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"Xkora\",\"origin\":\"pack\",\"score\":900}]}"
        file.writeText(HEADER_LINE + "\n" + negative + "\n" + nonNumeric + "\n" + valid + "\n")

        val recorder = TraceRecorder(root, { 10L }, header = header()).also { it.load() }
        assertEquals(1, recorder.eventCount())
        val loaded = eventLines(recorder.exportText(header())).single()
        assertTrue(loaded.contains("\"label\":\"Xkora\",\"origin\":\"pack\",\"score\":900"))
    }

    @Test
    fun oldTracesWithoutChipOriginLoadAsUnknownAndMerge() {
        val root = temp.newFolder("legacy-chip-origin")
        val file = tracesFile(root)
        file.parentFile?.mkdirs()
        val oldLine = "{\"t\":1,\"action\":\"CHIP\",\"kind\":\"CORRECTION\",\"slot\":1," +
            "\"label\":\"hola\",\"before\":\"\",\"after\":\"\",\"word\":\"hola\"," +
            "\"composition\":\"\",\"prev1\":\"\",\"prev2\":\"\",\"request\":\"ForWord\"," +
            "\"pack\":\"es 1\",\"engine\":\"READY\",\"autocorrect\":false," +
            "\"suggestions\":true,\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1," +
            "\"label\":\"hola\"},{\"kind\":\"PREFIX\",\"slot\":0,\"label\":\"x\"," +
            "\"origin\":\"bogus\"}]}"
        file.writeText(HEADER_LINE + "\n" + oldLine + "\n")

        val recorder = TraceRecorder(root, { 100L }, header = header()).also { it.load() }
        assertEquals(1, recorder.eventCount())
        val loaded = eventLines(recorder.exportText(header())).single()
        assertTrue(
            loaded.contains(
                "\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola\"," +
                    "\"origin\":\"unknown\"},{\"kind\":\"PREFIX\",\"slot\":0,\"label\":\"x\"," +
                    "\"origin\":\"unknown\"}]",
            ),
        )

        recorder.enabled = true
        recorder.record(
            TraceAction.CHIP,
            state(chips = listOf(TraceChip("NEXT_WORD", 1, "que", "user"))),
            kind = "NEXT_WORD",
            slot = 1,
            label = "que",
        )
        val merged = eventLines(recorder.exportText(header()))
        assertEquals(2, merged.size)
        assertTrue(merged.any { it.contains("\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"hola\",\"origin\":\"unknown\"") })
        assertTrue(merged.any { it.contains("\"kind\":\"NEXT_WORD\",\"slot\":1,\"label\":\"que\",\"origin\":\"user\"") })
    }

    @Test
    fun recordDropsInvalidV2ShapesAndNormalizesFields() {
        val recorder = TraceRecorder(temp.root, { 100L }, header = header())
        recorder.enabled = true
        recorder.record(TraceAction.RESULT, state(), requestId = 1L, outcome = "ok")
        recorder.record(TraceAction.RESULT, state(), requestId = 1L, latencyMs = 1L, outcome = "bogus")
        recorder.record(TraceAction.RESULT, state(), requestId = 1L, latencyMs = -5L, outcome = "ok")
        recorder.record(TraceAction.HOST, state(), hostOk = true)
        recorder.record(TraceAction.HOST, state(), op = "bogus", hostOk = true)
        recorder.record(TraceAction.HOST, state(), op = "chip_apply")
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "chip_apply",
            hostOk = true,
            failed = listOf("bogus", "delete_surrounding", "bogus"),
            decision = "Weird",
            deleteCount = -2L,
        )
        recorder.record(TraceAction.STOP, state())
        recorder.record(TraceAction.STOP, state(), stopReason = "field_end")
        recorder.record(TraceAction.STOP, state(), stopReason = "destroy")
        assertEquals(5, recorder.eventCount())

        val lines = eventLines(recorder.exportText(header()))
        assertEquals(5, lines.size)
        assertTrue(lines[0].contains("\"latency_ms\":0,\"outcome\":\"ok\""))
        assertTrue(lines[1].contains("\"failed\":[\"other\",\"delete_surrounding\"]"))
        assertTrue(lines[1].contains("\"decision\":\"other\""))
        assertTrue(lines[1].contains("\"delete_count\":0"))
        assertEquals("{\"t\":0,\"action\":\"STOP\",\"reason\":\"disabled\"}", lines[2])
        assertEquals("{\"t\":0,\"action\":\"STOP\",\"reason\":\"field_end\"}", lines[3])
        assertEquals("{\"t\":0,\"action\":\"STOP\",\"reason\":\"destroy\"}", lines[4])
    }

    @Test
    fun v2CapsAndByteSizeCoverResultHostAndStop() {
        val tinyHeader = TraceHeader("", 0, 0, "")
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, maxBytes = 700, header = tinyHeader)
        recorder.enabled = true
        for (i in 1..20) {
            now = i * 10L
            recorder.record(
                TraceAction.RESULT,
                state(
                    request = "ForWord",
                    word = "w$i",
                    pack = "",
                    engine = "",
                    chips = listOf(TraceChip("CORRECTION", 1, "w${i}x")),
                ),
                requestId = i.toLong(),
                latencyMs = i.toLong(),
                outcome = if (i % 2 == 0) "ok" else "stale",
            )
            recorder.record(
                TraceAction.HOST,
                state(request = "ForWord", pack = "", engine = ""),
                op = "sync_composition",
                hostOk = i % 2 == 0,
                failed = if (i % 2 == 0) emptyList() else listOf("set_composing"),
            )
        }
        recorder.record(TraceAction.STOP, state(pack = "", engine = ""), stopReason = "field_end")
        val predicted = recorder.byteSize()
        assertTrue(predicted <= 700)
        recorder.flush()
        assertEquals(tracesFile().length().toInt(), predicted)
        assertEquals(predicted, recorder.byteSize())
        val exported = recorder.exportText(tinyHeader)
        assertTrue(exported.trimEnd('\n').endsWith("{\"t\":200,\"action\":\"STOP\",\"reason\":\"field_end\"}"))
        val loaded = TraceRecorder(temp.root, { now }, maxBytes = 700, header = tinyHeader)
            .also { it.load() }
        assertEquals(recorder.eventCount(), loaded.eventCount())
        assertEquals(recorder.byteSize(), loaded.byteSize())
        assertEquals(exported, loaded.exportText(tinyHeader))

        val capRoot = temp.newFolder("v2-events-cap")
        now = 0L
        val capped = TraceRecorder(capRoot, { now }, maxEvents = 3, header = tinyHeader)
        capped.enabled = true
        for (i in 1..5) {
            now = 300L + i
            capped.record(
                TraceAction.HOST,
                state(pack = "", engine = ""),
                op = "reset_composition",
                hostOk = true,
            )
        }
        assertEquals(3, capped.eventCount())
        val kept = eventLines(capped.exportText(tinyHeader))
        assertEquals(3, kept.size)
        assertTrue(kept.first().startsWith("{\"t\":303,"))
        assertTrue(kept.last().startsWith("{\"t\":305,"))
    }

    @Test
    fun recordCompletesWhileFlushSerializationIsBlockedOnWorker() {
        val executor = ManualExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorder = TraceRecorder(
            temp.root,
            { 0L },
            header = header(),
            ioExecutor = executor,
            eventLine = { event, st ->
                if (st.word == "halt") {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                traceEventLine(event, st)
            },
        )
        recorder.enabled = true
        recorder.record(TraceAction.LETTER, state(word = "halt"), char = "h")
        recorder.flush()
        val worker = Thread { executor.drain() }
        worker.start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val recordThread = Thread {
                recorder.record(TraceAction.LETTER, state(word = "main"), char = "m")
                done.countDown()
            }
            recordThread.start()
            assertTrue("record blocked while worker serialized", done.await(10, TimeUnit.SECONDS))
            recordThread.join(5_000)
        } finally {
            release.countDown()
            worker.join(10_000)
        }
        assertFalse(worker.isAlive)

        assertEquals(2, recorder.eventCount())
        recorder.flush()
        executor.drain()
        val text = tracesFile().readText()
        assertEquals(2, eventLines(text).size)
        assertEquals(recorder.exportText(header()), text)
    }

    @Test
    fun byteSizeSerializesOutsideTheRecorderLock() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorder = TraceRecorder(
            temp.root,
            { 0L },
            maxEvents = 2000,
            header = header(),
            eventLine = { event, st ->
                if (st.word == "halt") {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                traceEventLine(event, st)
            },
        )
        recorder.enabled = true
        for (i in 0 until 100) {
            recorder.record(TraceAction.LETTER, state(word = "w$i"), char = "a")
        }
        recorder.record(TraceAction.LETTER, state(word = "halt"), char = "h")
        val sizeResult = AtomicReference<Int>()
        val sizeThread = Thread { sizeResult.set(recorder.byteSize()) }
        sizeThread.start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val recordThread = Thread {
                recorder.record(TraceAction.LETTER, state(word = "main"), char = "m")
                done.countDown()
            }
            recordThread.start()
            assertTrue("record blocked while byteSize serialized", done.await(10, TimeUnit.SECONDS))
            recordThread.join(5_000)
        } finally {
            release.countDown()
            sizeThread.join(10_000)
        }
        assertFalse(sizeThread.isAlive)
        assertTrue((sizeResult.get() ?: 0) > 0)
        assertEquals(102, recorder.eventCount())
    }

    @Test
    fun exportTextSerializesOutsideTheRecorderLock() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val recorder = TraceRecorder(
            temp.root,
            { 0L },
            header = header(),
            eventLine = { event, st ->
                if (st.word == "halt") {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                traceEventLine(event, st)
            },
        )
        recorder.enabled = true
        recorder.record(TraceAction.LETTER, state(word = "halt"), char = "h")
        val exportResult = AtomicReference<String>()
        val exportThread = Thread { exportResult.set(recorder.exportText(header())) }
        exportThread.start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val recordThread = Thread {
                recorder.record(TraceAction.LETTER, state(word = "main"), char = "m")
                done.countDown()
            }
            recordThread.start()
            assertTrue("record blocked while exportText serialized", done.await(10, TimeUnit.SECONDS))
            recordThread.join(5_000)
        } finally {
            release.countDown()
            exportThread.join(10_000)
        }
        assertFalse(exportThread.isAlive)
        val exported = exportResult.get() ?: ""
        assertEquals(1, eventLines(exported).size)
        assertEquals(2, recorder.eventCount())
    }

    @Test
    fun loadAsyncMergeSerializesOutsideTheRecorderLockAndMergesNewRecords() {
        val root = temp.newFolder("merge-lock")
        val source = TraceRecorder(root, { 0L }, header = header())
        source.enabled = true
        source.record(TraceAction.LETTER, state(word = "halt"), char = "d")
        source.record(TraceAction.LETTER, state(word = "disk2"), char = "e")
        source.flush()
        val executor = ManualExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val haltCalls = AtomicInteger(0)
        val recorder = TraceRecorder(
            root,
            { 1_000L },
            header = header(),
            ioExecutor = executor,
            eventLine = { event, st ->
                if (st.word == "halt" && haltCalls.incrementAndGet() == 2) {
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                traceEventLine(event, st)
            },
        )
        recorder.enabled = true
        recorder.loadAsync()
        val worker = Thread { executor.drain() }
        worker.start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val recordThread = Thread {
                recorder.record(TraceAction.LETTER, state(word = "main"), char = "m")
                done.countDown()
            }
            recordThread.start()
            assertTrue("record blocked while loadAsync merged", done.await(10, TimeUnit.SECONDS))
            recordThread.join(5_000)
        } finally {
            release.countDown()
            worker.join(10_000)
        }
        assertFalse(worker.isAlive)
        assertEquals(3, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(3, lines.size)
        assertEquals(1, lines.count { it.contains("\"char\":\"d\"") })
        assertEquals(1, lines.count { it.contains("\"char\":\"e\"") })
        assertEquals(1, lines.count { it.contains("\"char\":\"m\"") })
    }

    @Test
    fun largeRewritePruneSizesAndPrunesOutsideTheRecorderLock() {
        val root = temp.newFolder("large-prune")
        val executor = ManualExecutor()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val largeSizes = AtomicInteger(0)
        // Explicit old caps keep the large-rewrite prune path exercised without
        // inflating the workload to the raised defaults.
        val recorder = TraceRecorder(
            root,
            { 0L },
            maxEvents = 10_000,
            maxBytes = 4 * 1024 * 1024,
            header = header(),
            ioExecutor = executor,
            textSize = { text ->
                if (text.length > 100_000) {
                    largeSizes.incrementAndGet()
                    entered.countDown()
                    release.await(10, TimeUnit.SECONDS)
                }
                text.toByteArray(Charsets.UTF_8).size
            },
        )
        recorder.enabled = true
        val bigState = state(
            before = "a".repeat(256),
            after = "b".repeat(64),
            word = "palabra",
            composition = "palabra",
            prev1 = "hola",
            prev2 = "que",
            request = "ForWord",
            pack = "es 0.2.3",
            engine = "READY",
            autocorrect = true,
            suggestions = true,
        )
        repeat(10_000) {
            recorder.record(TraceAction.LETTER, bigState, char = "a")
        }
        recorder.flush()
        val worker = Thread { executor.drain() }
        worker.start()
        try {
            assertTrue(entered.await(10, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            val recordThread = Thread {
                recorder.record(TraceAction.LETTER, bigState, char = "z")
                done.countDown()
            }
            recordThread.start()
            assertTrue(
                "record blocked while large rewrite sized/pruned",
                done.await(10, TimeUnit.SECONDS),
            )
            recordThread.join(5_000)
        } finally {
            release.countDown()
            worker.join(20_000)
        }
        assertFalse(worker.isAlive)
        assertEquals(1, largeSizes.get())
        assertEquals(1, recorder.rewriteFlushes)
        assertTrue(recorder.eventCount() < 10_001)
        assertTrue(recorder.eventCount() > 1)
        val lines = eventLines(tracesFile(root).readText())
        assertEquals(recorder.eventCount() - 1, lines.size)
        assertTrue(recorder.exportText(header()).contains("\"char\":\"z\""))
    }

    @Test
    fun concurrentRecordsWithFlushByteSizeAndExportStayBoundedAndConsistent() {
        val root = temp.newFolder("stress")
        val recorder = TraceRecorder(root, { 0L }, maxEvents = 5000, header = header())
        recorder.enabled = true
        val threads = 3
        val perThread = 80
        val total = threads * perThread
        val start = CountDownLatch(1)
        val producersDone = CountDownLatch(threads)
        val errors = AtomicReference<Throwable?>(null)
        val producers = (0 until threads).map { producer ->
            Thread {
                try {
                    start.await()
                    for (i in 0 until perThread) {
                        recorder.record(
                            TraceAction.LETTER,
                            state(before = "p$producer-$i", word = "w$producer"),
                            char = "a",
                        )
                    }
                } catch (t: Throwable) {
                    errors.compareAndSet(null, t)
                } finally {
                    producersDone.countDown()
                }
            }
        }
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "stress-traces").apply { isDaemon = true }
        }
        val flusherErrors = AtomicReference<Throwable?>(null)
        val flusherDone = CountDownLatch(1)
        val flusher = Thread {
            try {
                var flushes = 0
                while (producersDone.count > 0) {
                    if (flushes < 20) {
                        flushes++
                        recorder.flush()
                    }
                    assertTrue(recorder.byteSize() >= 0)
                    val text = recorder.exportText(header())
                    assertTrue(text.startsWith("{\"format\":\"bloodboard-traces-v2\""))
                    Thread.yield()
                }
            } catch (t: Throwable) {
                flusherErrors.compareAndSet(null, t)
            } finally {
                flusherDone.countDown()
            }
        }
        producers.forEach { it.start() }
        flusher.start()
        start.countDown()
        assertTrue(producersDone.await(20, TimeUnit.SECONDS))
        assertTrue(flusherDone.await(20, TimeUnit.SECONDS))
        producers.forEach { it.join(5_000) }
        flusher.join(5_000)
        assertNull(errors.get())
        assertNull(flusherErrors.get())
        assertEquals(total, recorder.eventCount())

        recorder.flush()
        executor.shutdown()
        assertTrue(executor.awaitTermination(20, TimeUnit.SECONDS))
        val text = tracesFile(root).readText()
        val lines = eventLines(text)
        assertEquals(total, lines.size)
        assertEquals(total, lines.count { it.startsWith("{\"t\":0,\"action\":\"LETTER\"") })
        assertEquals(recorder.exportText(header()), text)
        assertEquals(text.toByteArray(Charsets.UTF_8).size, recorder.byteSize())
        assertTrue(recorder.byteSize() <= TraceRecorder.DEFAULT_MAX_BYTES)

        val reloaded = TraceRecorder(root, { 0L }, maxEvents = 5000, header = header())
            .also { it.load() }
        assertEquals(total, reloaded.eventCount())
        assertEquals(text, reloaded.exportText(header()))
    }

    @Test
    fun stripKindAndUnknownWordAreOptionalAndRoundTrip() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(
            TraceAction.LETTER,
            state(
                word = "casa",
                stripKinds = listOf("UNKNOWN", "CORRECTION", "ADD"),
                unknownWord = true,
            ),
            char = "a",
        )
        now = 20L
        recorder.record(TraceAction.LETTER, state(word = "hola"), char = "h")
        now = 30L
        recorder.record(
            TraceAction.RESULT,
            state(
                request = "ForWord",
                word = "casa",
                chips = listOf(TraceChip("CORRECTION", 1, "cosa")),
                stripKinds = listOf("UNKNOWN", "CORRECTION", "EMPTY"),
                unknownWord = true,
            ),
            requestId = 1L,
            latencyMs = 5L,
            outcome = "ok",
        )
        now = 40L
        recorder.record(
            TraceAction.HOST,
            state(
                request = "ForWord",
                stripKinds = listOf("EMPTY", "EMPTY", "EMPTY"),
            ),
            op = "sync_composition",
            hostOk = true,
        )

        val lines = eventLines(recorder.exportText(header()))
        assertEquals(4, lines.size)
        assertTrue(
            lines[0].endsWith(
                "\"suggestions\":true,\"chips\":[]," +
                    "\"strip_kind\":[\"UNKNOWN\",\"CORRECTION\",\"ADD\"],\"unknown_word\":true}",
            ),
        )
        assertFalse(lines[1].contains("\"strip_kind\""))
        assertFalse(lines[1].contains("\"unknown_word\""))
        assertTrue(
            lines[2].endsWith(
                "\"suggestions\":true,\"strip_kind\":[\"UNKNOWN\",\"CORRECTION\",\"EMPTY\"]," +
                    "\"unknown_word\":true}",
            ),
        )
        assertTrue(
            lines[3].endsWith(
                "\"suggestions\":true,\"chips\":[]," +
                    "\"strip_kind\":[\"EMPTY\",\"EMPTY\",\"EMPTY\"],\"unknown_word\":false}",
            ),
        )

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(4, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun stripKindAndCancelReasonCollapseToClosedEnums() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(
            TraceAction.LETTER,
            state(
                stripKinds = listOf("EMPTY", "EMPTY", "SPLIT", "PREFIX"),
                unknownWord = true,
            ),
            char = "s",
        )
        now = 20L
        recorder.record(
            TraceAction.RESULT,
            state(request = "ForWord"),
            requestId = 1L,
            latencyMs = 3L,
            outcome = "cancelled",
            cancelReason = "not_a_reason",
        )
        now = 30L
        recorder.record(
            TraceAction.RESULT,
            state(request = "ForWord"),
            requestId = 2L,
            latencyMs = 4L,
            outcome = "ok",
            cancelReason = "newer_request",
        )
        now = 40L
        recorder.record(
            TraceAction.RESULT,
            state(request = "ForWord"),
            requestId = 3L,
            latencyMs = 5L,
            outcome = "cancelled",
        )
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(4, lines.size)
        assertTrue(
            lines[0].endsWith("\"strip_kind\":[\"EMPTY\",\"EMPTY\",\"SPLIT\"],\"unknown_word\":true}"),
        )
        assertTrue(lines[1].endsWith("\"suggestions\":true,\"cancel_reason\":\"other\"}"))
        assertFalse(lines[2].contains("\"cancel_reason\""))
        assertFalse(lines[3].contains("\"cancel_reason\""))
    }

    @Test
    fun stripKindOutsideClosedEnumCollapsesToOtherOnRecordAndLoad() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(
            TraceAction.LETTER,
            state(
                stripKinds = listOf("private_word", "EMPTY", "ADD"),
                unknownWord = true,
            ),
            char = "x",
        )
        val line = eventLines(recorder.exportText(header())).single()
        assertFalse(line.contains("private_word"))
        assertTrue(
            line.endsWith("\"strip_kind\":[\"OTHER\",\"EMPTY\",\"ADD\"],\"unknown_word\":true}"),
        )
        recorder.flush()
        val canonical = tracesFile().readText()
        tracesFile().writeText(canonical.replace("OTHER", "NOT_A_KIND"))
        val loaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        val loadedLine = eventLines(loaded.exportText(header())).single()
        assertFalse(loadedLine.contains("NOT_A_KIND"))
        assertTrue(
            loadedLine.endsWith(
                "\"strip_kind\":[\"OTHER\",\"EMPTY\",\"ADD\"],\"unknown_word\":true}",
            ),
        )
    }

    @Test
    fun cancelReasonSerializesOnCancelledResultAndLoadNormalizesIt() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(
            TraceAction.RESULT,
            state(request = "ForWord"),
            requestId = 1L,
            latencyMs = 3L,
            outcome = "cancelled",
            cancelReason = "newer_request",
        )
        val line = eventLines(recorder.exportText(header())).single()
        assertTrue(line.endsWith("\"suggestions\":true,\"cancel_reason\":\"newer_request\"}"))
        recorder.flush()
        val canonical = tracesFile().readText()
        assertEquals(canonical, recorder.exportText(header()))

        // A future token collapses to other; a wrong JSON type drops the entry.
        tracesFile().writeText(canonical.replace("newer_request", "future_reason"))
        val normalized = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertTrue(normalized.exportText(header()).contains("\"cancel_reason\":\"other\""))

        tracesFile().writeText(canonical.replace("\"cancel_reason\":\"newer_request\"", "\"cancel_reason\":7"))
        val dropped = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(0, dropped.eventCount())
    }

    @Test
    fun newTracedFieldsNeverContainUserWords() {
        val unknown = "xyzzy"
        val candidate = "casax"
        val slots = listOf(
            SuggestionSlot.UnknownWord(unknown),
            SuggestionSlot.Chip(SuggestionChip(candidate, SuggestionKind.CORRECTION, 10)),
            SuggestionSlot.Chip(SuggestionChip(unknown, SuggestionKind.ADD_WORD)),
        )
        val recorder = TraceRecorder(temp.root, { 10L }, header = header())
        recorder.enabled = true
        recorder.record(
            TraceAction.LETTER,
            state(stripKinds = slots.map(::stripKindOf), unknownWord = true),
            char = "x",
        )
        recorder.record(
            TraceAction.RESULT,
            state(stripKinds = slots.map(::stripKindOf), unknownWord = true),
            requestId = 1L,
            latencyMs = 2L,
            outcome = "cancelled",
            cancelReason = unknown,
        )
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(2, lines.size)
        for (line in lines) {
            assertFalse("user word leaked: $line", line.contains(unknown))
            assertFalse("chip label leaked: $line", line.contains(candidate))
            assertTrue(line.contains("\"strip_kind\":[\"UNKNOWN\",\"CORRECTION\",\"ADD\"]"))
            assertTrue(line.contains("\"unknown_word\":true"))
        }
        assertTrue(lines[0].endsWith("\"unknown_word\":true}"))
        assertTrue(
            lines[1].endsWith(
                "\"cancel_reason\":\"other\"," +
                    "\"strip_kind\":[\"UNKNOWN\",\"CORRECTION\",\"ADD\"],\"unknown_word\":true}",
            ),
        )
    }

    @Test
    fun stripKindOfMapsEverySlotToClosedToken() {
        assertEquals("UNKNOWN", stripKindOf(SuggestionSlot.UnknownWord("secreto")))
        assertEquals("EMPTY", stripKindOf(SuggestionSlot.Empty))
        assertEquals(
            "CORRECTION",
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", SuggestionKind.CORRECTION, 1))),
        )
        assertEquals(
            "SPLIT",
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", SuggestionKind.SPLIT, 1))),
        )
        assertEquals(
            "PREFIX",
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", SuggestionKind.PREFIX, 1))),
        )
        assertEquals(
            "NEXT_WORD",
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", SuggestionKind.NEXT_WORD, 1))),
        )
        assertEquals(
            "ADD",
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", SuggestionKind.ADD_WORD, 1))),
        )
        val tokens = SuggestionKind.entries.map {
            stripKindOf(SuggestionSlot.Chip(SuggestionChip("a", it, 1)))
        } + listOf(stripKindOf(SuggestionSlot.Empty), stripKindOf(SuggestionSlot.UnknownWord("a")))
        assertTrue(tokens.all { it in TraceRecorder.TRACE_STRIP_KINDS })
    }

    @Test
    fun wordMenuAndChipDroppedLinesAreReadFreeAndRoundTrip() {
        val marker = "zzmarker"
        val recorder = TraceRecorder(temp.root, { 1_000L }, header = header())
        recorder.enabled = true
        val secretState = state(
            before = marker,
            after = marker,
            word = marker,
            composition = marker,
            prev1 = marker,
            prev2 = marker,
            request = marker,
        )
        recorder.record(
            TraceAction.WORD_MENU,
            secretState,
            menuOpen = true,
            reason = "strip_tap",
            origin = "strip",
        )
        recorder.record(
            TraceAction.WORD_MENU,
            secretState,
            menuOpen = false,
            reason = "confirmed_tap",
        )
        recorder.record(
            TraceAction.CHIP_DROPPED,
            secretState,
            kind = "CORRECTION",
            slot = 1,
            reason = "not_current",
            compositionLen = 5L,
            wordLen = 4L,
        )
        recorder.record(
            TraceAction.CHIP_DROPPED,
            secretState,
            reason = "popup_blocked",
        )

        val exported = recorder.exportText(header())
        val lines = eventLines(exported)
        assertEquals(4, lines.size)
        assertEquals(
            "{\"t\":0,\"action\":\"WORD_MENU\",\"open\":true,\"reason\":\"strip_tap\",\"origin\":\"strip\"}",
            lines[0],
        )
        assertEquals(
            "{\"t\":0,\"action\":\"WORD_MENU\",\"open\":false,\"reason\":\"confirmed_tap\"}",
            lines[1],
        )
        assertEquals(
            "{\"t\":0,\"action\":\"CHIP_DROPPED\",\"kind\":\"CORRECTION\",\"slot\":1," +
                "\"reason\":\"not_current\",\"composition_len\":5,\"word_len\":4}",
            lines[2],
        )
        assertEquals(
            "{\"t\":0,\"action\":\"CHIP_DROPPED\",\"reason\":\"popup_blocked\"}",
            lines[3],
        )
        assertEquals(setOf("t", "action", "open", "reason", "origin"), topLevelKeys(lines[0]))
        assertEquals(setOf("t", "action", "open", "reason"), topLevelKeys(lines[1]))
        assertEquals(
            setOf("t", "action", "kind", "slot", "reason", "composition_len", "word_len"),
            topLevelKeys(lines[2]),
        )
        assertEquals(setOf("t", "action", "reason"), topLevelKeys(lines[3]))
        for (line in lines) {
            assertFalse("user text leaked: $line", line.contains(marker))
            assertFalse(line.contains("\"before\""))
            assertFalse(line.contains("\"word\""))
        }

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { 1_000L }, header = header()).also { it.load() }
        assertEquals(4, reloaded.eventCount())
        assertEquals(exported, reloaded.exportText(header()))
    }

    @Test
    fun hostIgnoreReasonLengthsAndSkippedReasonAreAdditiveAndRoundTrip() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "chip_apply",
            hostOk = true,
            failed = emptyList(),
            decision = "Ignore",
            deleteCount = 0L,
            ignoreReason = "prefix_not_extending",
            compositionLen = 4L,
            wordLen = 4L,
        )
        now = 20L
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "sync_composition",
            hostOk = true,
            skippedReason = "host_uncertain",
        )
        now = 30L
        recorder.record(
            TraceAction.HOST,
            state(request = "ForWord"),
            op = "chip_apply",
            hostOk = true,
            failed = emptyList(),
            decision = "Replace",
            deleteCount = 4L,
        )
        now = 40L
        recorder.record(
            TraceAction.CHIP,
            state(before = "hola", word = "hola"),
            kind = "PREFIX",
            slot = 2,
            label = "hola",
            ignoreReason = "prefix_not_extending",
            compositionLen = 4L,
            wordLen = 4L,
        )
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(4, lines.size)
        assertEquals(
            "{\"t\":10,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":[]," +
                "\"decision\":\"Ignore\",\"delete_count\":0," +
                "\"ignore_reason\":\"prefix_not_extending\",\"composition_len\":4,\"word_len\":4," +
                "\"before\":\"\",\"after\":\"\",\"word\":\"\",\"composition\":\"\"," +
                "\"prev1\":\"\",\"prev2\":\"\",\"request\":\"ForWord\",\"pack\":\"es 0.2.3\"," +
                "\"engine\":\"READY\",\"autocorrect\":false,\"suggestions\":true,\"chips\":[]}",
            lines[0],
        )
        assertTrue(
            lines[1].startsWith(
                "{\"t\":20,\"action\":\"HOST\",\"op\":\"sync_composition\",\"ok\":true," +
                    "\"failed\":[],\"skipped_reason\":\"host_uncertain\",\"before\":\"\"",
            ),
        )
        // Without the new fields the host line keeps its previous shape exactly.
        assertFalse(lines[2].contains("\"ignore_reason\""))
        assertFalse(lines[2].contains("\"composition_len\""))
        assertFalse(lines[2].contains("\"word_len\""))
        assertFalse(lines[2].contains("\"skipped_reason\""))
        assertEquals(
            "{\"t\":40,\"action\":\"CHIP\",\"kind\":\"PREFIX\",\"slot\":2,\"label\":\"hola\"," +
                "\"ignore_reason\":\"prefix_not_extending\",\"composition_len\":4,\"word_len\":4," +
                "\"before\":\"hola\",\"after\":\"\",\"word\":\"hola\",\"composition\":\"\"," +
                "\"prev1\":\"\",\"prev2\":\"\",\"request\":\"\",\"pack\":\"es 0.2.3\"," +
                "\"engine\":\"READY\",\"autocorrect\":false,\"suggestions\":true,\"chips\":[]}",
            lines[3],
        )
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(4, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun recordDropsInvalidDiagnosticShapesAndNormalizesEnums() {
        val recorder = TraceRecorder(temp.root, { 100L }, header = header())
        recorder.enabled = true
        // Missing required fields are never buffered.
        recorder.record(TraceAction.WORD_MENU, state(), reason = "strip_tap", origin = "strip")
        recorder.record(TraceAction.CHIP_DROPPED, state(), kind = "CORRECTION", slot = 0)
        assertEquals(0, recorder.eventCount())

        recorder.record(
            TraceAction.WORD_MENU,
            state(),
            menuOpen = true,
            reason = "bogus",
            origin = "bogus",
        )
        recorder.record(
            TraceAction.CHIP_DROPPED,
            state(),
            kind = "bogus",
            slot = null,
            reason = "bogus",
            compositionLen = -3L,
            wordLen = -1L,
        )
        recorder.record(
            TraceAction.HOST,
            state(),
            op = "chip_apply",
            hostOk = true,
            decision = "Ignore",
            deleteCount = 0L,
            ignoreReason = "bogus",
            compositionLen = -2L,
            wordLen = -4L,
            skippedReason = "bogus",
        )
        recorder.record(
            TraceAction.CHIP,
            state(),
            kind = "CORRECTION",
            ignoreReason = "bogus",
            compositionLen = -5L,
            wordLen = -6L,
        )
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(4, lines.size)
        assertEquals(
            "{\"t\":0,\"action\":\"WORD_MENU\",\"open\":true,\"reason\":\"other\",\"origin\":\"unknown\"}",
            lines[0],
        )
        assertEquals(
            "{\"t\":0,\"action\":\"CHIP_DROPPED\",\"kind\":\"other\",\"reason\":\"other\"," +
                "\"composition_len\":0,\"word_len\":0}",
            lines[1],
        )
        assertTrue(lines[2].contains("\"ignore_reason\":\"other\""))
        assertTrue(lines[2].contains("\"composition_len\":0,\"word_len\":0,\"skipped_reason\":\"other\""))
        assertTrue(lines[3].contains("\"ignore_reason\":\"other\",\"composition_len\":0,\"word_len\":0,"))
    }

    @Test
    fun diagnosticFixtureNormalizesUnknownTokensAndRejectsBadShapes() {
        val root = temp.newFolder("diagnostic-fixture")
        val file = tracesFile(root)
        file.parentFile?.mkdirs()
        val marker = "zzmarker"
        val validMenu = "{\"t\":1,\"action\":\"WORD_MENU\",\"open\":true,\"reason\":\"strip_tap\"," +
            "\"origin\":\"strip\"}"
        val normalizedMenu = "{\"t\":2,\"action\":\"WORD_MENU\",\"open\":false," +
            "\"reason\":\"$marker\",\"origin\":\"$marker\"}"
        val normalizedDrop = "{\"t\":3,\"action\":\"CHIP_DROPPED\",\"kind\":\"$marker\"," +
            "\"slot\":0,\"reason\":\"$marker\",\"composition_len\":2,\"word_len\":3}"
        val normalizedHost = "{\"t\":4,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true," +
            "\"failed\":[],\"decision\":\"Ignore\",\"delete_count\":0,\"ignore_reason\":\"$marker\"," +
            "\"composition_len\":4,\"word_len\":4,\"skipped_reason\":\"$marker\"," +
            "\"before\":\"\",\"after\":\"\",\"word\":\"\",\"composition\":\"\",\"prev1\":\"\"," +
            "\"prev2\":\"\",\"request\":\"\",\"pack\":\"\",\"engine\":\"\",\"autocorrect\":false," +
            "\"suggestions\":true,\"chips\":[]}"
        val text = buildString {
            append(HEADER_LINE).append('\n')
            append(validMenu).append('\n')
            append(normalizedMenu).append('\n')
            append(normalizedDrop).append('\n')
            append(normalizedHost).append('\n')
            append("{\"t\":5,\"action\":\"WORD_MENU\",\"open\":\"yes\"}\n")
            append("{\"t\":6,\"action\":\"WORD_MENU\",\"reason\":\"strip_tap\"}\n")
            append("{\"t\":7,\"action\":\"WORD_MENU\",\"open\":true,\"reason\":5}\n")
            append("{\"t\":8,\"action\":\"WORD_MENU\",\"open\":true,\"origin\":5}\n")
            append("{\"t\":9,\"action\":\"CHIP_DROPPED\"}\n")
            append("{\"t\":10,\"action\":\"CHIP_DROPPED\",\"reason\":5}\n")
            append("{\"t\":11,\"action\":\"CHIP_DROPPED\",\"reason\":\"not_current\",\"kind\":5}\n")
            append("{\"t\":12,\"action\":\"CHIP_DROPPED\",\"reason\":\"not_current\",\"composition_len\":-1}\n")
            append("{\"t\":13,\"action\":\"CHIP_DROPPED\",\"reason\":\"not_current\",\"word_len\":\"x\"}\n")
            append("{\"t\":14,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":[]," +
                "\"ignore_reason\":5}\n")
            append("{\"t\":15,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":[]," +
                "\"composition_len\":-1}\n")
            append("{\"t\":16,\"action\":\"HOST\",\"op\":\"chip_apply\",\"ok\":true,\"failed\":[]," +
                "\"skipped_reason\":5}\n")
        }
        file.writeText(text)

        val recorder = TraceRecorder(root, { 0L }, header = header()).also { it.load() }
        assertEquals(4, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(
            listOf(
                "{\"t\":1,\"action\":\"WORD_MENU\",\"open\":true,\"reason\":\"strip_tap\",\"origin\":\"strip\"}",
                "{\"t\":2,\"action\":\"WORD_MENU\",\"open\":false,\"reason\":\"other\",\"origin\":\"unknown\"}",
                "{\"t\":3,\"action\":\"CHIP_DROPPED\",\"kind\":\"other\",\"slot\":0,\"reason\":\"other\"," +
                    "\"composition_len\":2,\"word_len\":3}",
            ),
            lines.subList(0, 3),
        )
        assertTrue(
            lines[3].contains(
                "\"ignore_reason\":\"other\",\"composition_len\":4,\"word_len\":4,\"skipped_reason\":\"other\"",
            ),
        )
        val combined = lines.joinToString("\n")
        assertFalse(combined.contains(marker))
    }

    @Test
    fun buildUpgradeRotatesTracesInsteadOfMixingBuilds() {
        val oldHeader = header(versionCode = 26)
        val newHeader = header(versionName = "0.1.36-blood", versionCode = 27)
        val old = TraceRecorder(temp.root, { 0L }, header = oldHeader)
        old.enabled = true
        old.record(TraceAction.START, state())
        old.record(TraceAction.LETTER, state(word = "h"), char = "h")
        old.flush()
        assertTrue(tracesFile().readText().startsWith(HEADER_LINE + "\n"))
        assertEquals(
            2,
            TraceRecorder(temp.root, { 0L }, header = oldHeader).also { it.load() }.eventCount(),
        )

        // Same build code keeps the log; another build drops the old events on load.
        val upgraded = TraceRecorder(temp.root, { 0L }, header = newHeader).also { it.load() }
        assertEquals(0, upgraded.eventCount())

        // The next flush rotates the file to the new build header without the old events.
        upgraded.enabled = true
        upgraded.record(TraceAction.START, state())
        upgraded.flush()
        val rotated = tracesFile().readText()
        assertTrue(
            rotated.startsWith(
                "{\"format\":\"bloodboard-traces-v2\",\"app\":\"0.1.36-blood\",\"app_code\":27,",
            ),
        )
        assertFalse(rotated.contains("\"char\":\"h\""))
        assertEquals(upgraded.exportText(newHeader), rotated)
        assertEquals(1, upgraded.rewriteFlushes)
        assertEquals(0, upgraded.appendFlushes)

        val reloaded = TraceRecorder(temp.root, { 0L }, header = newHeader).also { it.load() }
        assertEquals(1, reloaded.eventCount())
        assertEquals(upgraded.exportText(newHeader), reloaded.exportText(newHeader))

        // A recorder without a header cannot compare builds and keeps the events.
        assertEquals(
            1,
            TraceRecorder(temp.root, { 0L }, header = null).also { it.load() }.eventCount(),
        )
    }

    @Test
    fun popupBlockedDiagnosticTokensRoundTrip() {
        var now = 0L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 10L
        recorder.record(TraceAction.WORD_MENU, state(), menuOpen = false, reason = "popup_blocked")
        now = 20L
        recorder.record(TraceAction.CHIP_DROPPED, state(), slot = 0, reason = "popup_blocked")
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(
            "{\"t\":10,\"action\":\"WORD_MENU\",\"open\":false,\"reason\":\"popup_blocked\"}",
            lines[0],
        )
        assertEquals(
            "{\"t\":20,\"action\":\"CHIP_DROPPED\",\"slot\":0,\"reason\":\"popup_blocked\"}",
            lines[1],
        )
        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(2, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
    }

    @Test
    fun plainRewriteTokenIsAdditiveAndRoundTrips() {
        var now = 100L
        val recorder = TraceRecorder(temp.root, { now }, header = header())
        recorder.enabled = true
        now = 110L
        recorder.record(TraceAction.ADD_WORD, state(word = "Xkopr"), label = "Xkopr")
        for (token in TraceRecorder.TRACE_PLAIN_REWRITES) {
            now += 10L
            recorder.record(
                TraceAction.ADD_WORD,
                state(word = "Xkopr"),
                label = "Xkopr",
                plainRewrite = token,
            )
        }
        now = 410L
        recorder.record(
            TraceAction.ADD_WORD,
            state(word = "Xkopr"),
            label = "Xkopr",
            plainRewrite = "zzmarker",
        )
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(2 + TraceRecorder.TRACE_PLAIN_REWRITES.size, lines.size)
        assertFalse(topLevelKeys(lines[0]).contains("plain_rewrite"))
        TraceRecorder.TRACE_PLAIN_REWRITES.forEachIndexed { index, token ->
            assertEquals(
                token,
                Regex("\"plain_rewrite\":\"([^\"]*)\"").find(lines[index + 1])?.groupValues?.get(1),
            )
        }
        assertTrue(lines.last().contains("\"plain_rewrite\":\"failed_other\""))
        assertFalse(recorder.exportText(header()).contains("zzmarker"))

        recorder.flush()
        val reloaded = TraceRecorder(temp.root, { now }, header = header()).also { it.load() }
        assertEquals(lines.size, reloaded.eventCount())
        assertEquals(recorder.exportText(header()), reloaded.exportText(header()))
        assertEquals(lines.last(), eventLines(reloaded.exportText(header())).last())
    }

    @Test
    fun diagnosticFixtureNormalizesPlainRewriteAndSkipsReasonTokens() {
        val root = temp.newFolder("plain-rewrite-fixture")
        val file = tracesFile(root)
        file.parentFile?.mkdirs()
        val marker = "zzmarker"
        val validRewrite = "{\"t\":1,\"action\":\"ADD_WORD\",\"plain_rewrite\":\"ok\"}"
        val normalizedRewrite = "{\"t\":2,\"action\":\"ADD_WORD\",\"plain_rewrite\":\"$marker\"}"
        val validSkip = "{\"t\":3,\"action\":\"HOST\",\"op\":\"sync_composition\",\"ok\":true," +
            "\"failed\":[],\"skipped_reason\":\"host_uncertain\"}"
        val normalizedSkip = "{\"t\":4,\"action\":\"HOST\",\"op\":\"sync_composition\",\"ok\":true," +
            "\"failed\":[],\"skipped_reason\":\"$marker\"}"
        val text = buildString {
            append(HEADER_LINE).append('\n')
            append(validRewrite).append('\n')
            append(normalizedRewrite).append('\n')
            append(validSkip).append('\n')
            append(normalizedSkip).append('\n')
            append("{\"t\":5,\"action\":\"ADD_WORD\",\"plain_rewrite\":5}\n")
            append("{\"t\":6,\"action\":\"HOST\",\"op\":\"sync_composition\",\"ok\":true," +
                "\"failed\":[],\"skipped_reason\":5}\n")
        }
        file.writeText(text)

        val recorder = TraceRecorder(root, { 0L }, header = header()).also { it.load() }
        assertEquals(4, recorder.eventCount())
        val lines = eventLines(recorder.exportText(header()))
        assertEquals(
            listOf(
                "{\"t\":1,\"action\":\"ADD_WORD\",\"plain_rewrite\":\"ok\",\"before\":\"\"," +
                    "\"after\":\"\",\"word\":\"\",\"composition\":\"\",\"prev1\":\"\",\"prev2\":\"\"," +
                    "\"request\":\"\",\"pack\":\"\",\"engine\":\"\",\"autocorrect\":false," +
                    "\"suggestions\":false,\"chips\":[]}",
                "{\"t\":2,\"action\":\"ADD_WORD\",\"plain_rewrite\":\"failed_other\",\"before\":\"\"," +
                    "\"after\":\"\",\"word\":\"\",\"composition\":\"\",\"prev1\":\"\",\"prev2\":\"\"," +
                    "\"request\":\"\",\"pack\":\"\",\"engine\":\"\",\"autocorrect\":false," +
                    "\"suggestions\":false,\"chips\":[]}",
            ),
            lines.subList(0, 2),
        )
        assertTrue(lines[2].contains("\"skipped_reason\":\"host_uncertain\""))
        assertTrue(lines[3].contains("\"skipped_reason\":\"other\""))
        assertFalse(lines.joinToString("\n").contains(marker))
    }

    // The fast path in sanitizeScalars returns the very same string for clean values
    // within the cap: this test fails if that shortcut is removed.
    @Test
    fun sanitizeScalarsKeepsCleanValuesWithinCapAsTheSameInstance() {
        val clean = "hola mundo"
        assertSame(clean, sanitizeScalars(clean, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false))
        assertSame(clean, sanitizeScalars(clean, 11, keepLast = true))
        val emojiWord = "\ud83d\ude00\ud83d\ude00"
        assertSame(emojiWord, sanitizeScalars(emojiWord, 2, keepLast = false))
        assertSame("", sanitizeScalars("", 1, keepLast = true))
    }

    @Test
    fun sanitizeScalarsTruncatesAndRepairsLoneSurrogates() {
        val emoji = "\ud83d\ude00"
        assertEquals("a$emoji", sanitizeScalars("a$emoji$emoji", 2, keepLast = false))
        assertEquals("$emoji$emoji", sanitizeScalars("a$emoji$emoji", 2, keepLast = true))
        assertEquals("$emoji\uFFFD", sanitizeScalars("x$emoji\ud83d", 2, keepLast = true))
        assertEquals("a\uFFFDb", sanitizeScalars("a\ud83db", 64, keepLast = false))
        assertEquals("\uFFFD\uFFFD", sanitizeScalars("\ude00\ud83d", 2, keepLast = false))
        assertEquals("ok\uFFFD", sanitizeScalars("ok\udc00", 64, keepLast = false))
    }

    private companion object {
        const val HEADER_LINE =
            "{\"format\":\"bloodboard-traces-v2\",\"app\":\"0.1.25-blood\",\"app_code\":26,\"android_api\":35,\"abi\":\"arm64-v8a\"}"
        const val LEGACY_HEADER_LINE =
            "{\"format\":\"bloodboard-traces-v1\",\"app\":\"0.1.25-blood\",\"app_code\":26,\"android_api\":35,\"abi\":\"arm64-v8a\"}"
    }
}
