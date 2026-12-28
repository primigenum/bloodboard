package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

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
    ) = TraceState(
        before, after, word, composition, prev1, prev2, request, chips,
        pack, engine, autocorrect, suggestions,
    )

    private fun tracesFile(root: File = temp.root): File =
        File(File(File(root, "teclado_blood"), "traces"), "traces.jsonl")

    private fun eventLines(text: String): List<String> =
        text.trimEnd('\n').split('\n').drop(1)

    private fun keysIn(line: String): Set<String> =
        Regex("\"([a-z_0-9]+)\":").findAll(line).map { it.groupValues[1] }.toSet()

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
                "\"chips\":[{\"kind\":\"NEXT_WORD\",\"slot\":1,\"label\":\"que\"}]}\n",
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
        assertTrue(line.contains("\"chips\":[{\"kind\":\"CORRECTION\",\"slot\":1,\"label\":\"cor1\"}]"))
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
            headerLine.replace("bloodboard-traces-v1", "bloodboard-traces-v0") + "\n" + ev1 + "\n",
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
            "t", "action", "kind", "slot", "label", "before", "after", "word",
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
        assertTrue(dirtyText.startsWith("{\"format\":\"bloodboard-traces-v1\",\"app\":\"0.1.25 blood injected\""))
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

    private companion object {
        const val HEADER_LINE =
            "{\"format\":\"bloodboard-traces-v1\",\"app\":\"0.1.25-blood\",\"app_code\":26,\"android_api\":35,\"abi\":\"arm64-v8a\"}"
    }
}
