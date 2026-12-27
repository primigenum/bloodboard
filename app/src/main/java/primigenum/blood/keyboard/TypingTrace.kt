package primigenum.blood.keyboard

// Pure-JVM opt-in typing trace recorder (no Android imports). Traces are off by
// default; when enabled they record a bounded, deterministic JSONL stream with
// fixed keys only (no reflection), truncating text by code points so surrogate
// pairs are never split and escaping quotes/backslashes/control characters so
// every line stays valid single-line JSON. Persists atomically and tolerates
// corrupt or truncated files on load.

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class TraceAction {
    START,
    LETTER,
    BOUNDARY,
    BACKSPACE,
    CHIP,
    ADD_WORD,
    COMMIT,
    SELECTION,
    STOP,
}

data class TraceChip(
    val kind: String,
    val slot: Int,
    val label: String,
)

data class TraceState(
    val textBefore: String,
    val textAfter: String,
    val word: String,
    val composition: String,
    val prev1: String,
    val prev2: String,
    val request: String,
    val chips: List<TraceChip>,
    val pack: String,
    val engine: String,
    val autocorrect: Boolean,
    val suggestions: Boolean,
)

data class TraceHeader(
    val versionName: String,
    val versionCode: Int,
    val androidApi: Int,
    val abi: String,
)

data class TraceEvent(
    val tMs: Long,
    val action: TraceAction,
    val char: String? = null,
    val kind: String? = null,
    val slot: Int? = null,
    val label: String? = null,
)

class TraceRecorder(
    filesDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    maxEvents: Int = DEFAULT_MAX_EVENTS,
    maxBytes: Int = DEFAULT_MAX_BYTES,
    private val header: TraceHeader? = null,
) {
    private data class Entry(
        val event: TraceEvent,
        val state: TraceState,
    )

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()
    private val tracesFile = File(File(File(filesDir, ROOT_DIR), TRACES_DIR), FILE_NAME)
    private val maxEvents = maxEvents.coerceAtLeast(1)
    private val maxBytes = maxBytes.coerceAtLeast(0)
    private var baseEpochMs = 0L

    // Opt-in switch, off by default. The false -> true transition fixes the
    // relative time base; the caller records TraceAction.START right after.
    var enabled: Boolean = false
        set(value) {
            try {
                synchronized(lock) {
                    if (value && !field) {
                        baseEpochMs = runCatching { clock() }.getOrDefault(0L)
                    }
                    field = value
                }
            } catch (_: Throwable) {
                // Never propagate toggle failures to the IME.
            }
        }

    // Records one bounded event in memory; a no-op while disabled. Callers
    // decide when to flush(); never throws.
    fun record(
        action: TraceAction,
        state: TraceState,
        char: String? = null,
        kind: String? = null,
        slot: Int? = null,
        label: String? = null,
    ) {
        try {
            synchronized(lock) {
                if (!enabled) return
                val elapsed = runCatching { clock() - baseEpochMs }.getOrDefault(0L)
                val event = TraceEvent(
                    tMs = elapsed,
                    action = action,
                    char = char?.let { sanitizeScalars(it, MAX_CHAR_SCALARS, keepLast = false) },
                    kind = kind?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
                    slot = slot,
                    label = label?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
                )
                entries.addLast(Entry(event, sanitizeState(state)))
                while (entries.size > maxEvents) entries.removeFirst()
            }
        } catch (_: Throwable) {
            // Tracing must never break the typing path.
        }
    }

    // Persists atomically as JSONL (optional header line + event lines),
    // dropping the oldest events from memory and file until the text fits
    // maxBytes. If no event fits, only the header line is written (or an empty
    // file without header); if the header line itself exceeds maxBytes the file
    // is written empty. Nothing is written while disabled with no buffered
    // events. Never throws.
    fun flush() {
        try {
            val text = synchronized(lock) {
                if (!enabled && entries.isEmpty()) return
                pruneToMaxBytesLocked()
                val body = persistTextLocked()
                if (utf8Size(body) <= maxBytes) body else ""
            }
            writeAtomically(tracesFile, text)
        } catch (_: Throwable) {
            // Best effort: an unwritable filesDir leaves the buffer untouched.
        }
    }

    // Replaces memory with the valid event lines of traces.jsonl; a header line
    // must declare format == MAGIC (otherwise the whole file is ignored), and
    // corrupt, truncated, unknown-action or wrong-typed lines are skipped.
    // Tolerates a missing/empty file and invalid UTF-8. Enforces both caps.
    fun load() {
        try {
            val raw = if (tracesFile.isFile) tracesFile.readBytes() else ByteArray(0)
            val lines = if (raw.isEmpty()) emptyList() else raw.toString(Charsets.UTF_8).split('\n')
            val parsed = ArrayDeque<Entry>()
            var formatOk = true
            for (rawLine in lines) {
                val line = rawLine.removeSuffix("\r").trim()
                if (line.isEmpty()) continue
                val obj = try {
                    TraceJson.parseObject(line)
                } catch (_: Throwable) {
                    null
                } ?: continue
                if (obj.containsKey("format")) {
                    if (obj["format"] != MAGIC) {
                        formatOk = false
                        break
                    }
                    continue
                }
                parseEntry(obj)?.let { parsed.addLast(it) }
            }
            val accepted = if (formatOk) parsed else ArrayDeque<Entry>()
            synchronized(lock) {
                entries.clear()
                entries.addAll(accepted)
                while (entries.size > maxEvents) entries.removeFirst()
                pruneToMaxBytesLocked()
            }
        } catch (_: Throwable) {
            // Corrupt backing state is ignored rather than crashing the caller.
        }
    }

    // Empties memory and deletes the persisted file, ignoring errors.
    fun clear() {
        try {
            synchronized(lock) { entries.clear() }
        } catch (_: Throwable) {
            // Nothing to do: the next flush/load will resync from disk.
        }
        try {
            tracesFile.delete()
        } catch (_: Throwable) {
            // Best effort, same as flush.
        }
    }

    // Deterministic export: one header line built from `header` plus the
    // buffered events in insertion order. The persisted header line (when
    // present) is never buffered, so it cannot be duplicated. Ends with '\n'.
    fun exportText(header: TraceHeader): String {
        val snapshot = synchronized(lock) { entries.toList() }
        val out = StringBuilder()
        out.append(TraceJson.headerLine(header)).append('\n')
        for (entry in snapshot) {
            out.append(TraceJson.eventLine(entry.event, entry.state)).append('\n')
        }
        return out.toString()
    }

    fun eventCount(): Int = try {
        synchronized(lock) { entries.size }
    } catch (_: Throwable) {
        0
    }

    // UTF-8 size of the text flush() would write (stored header line included),
    // without mutating the buffer.
    fun byteSize(): Int = try {
        synchronized(lock) { utf8Size(persistTextLocked()) }
    } catch (_: Throwable) {
        0
    }

    private fun pruneToMaxBytesLocked() {
        val headerText = header?.let { TraceJson.headerLine(it) + "\n" } ?: ""
        var total = utf8Size(headerText)
        if (total > maxBytes) {
            entries.clear()
            return
        }
        val lineBytes = IntArray(entries.size)
        var index = 0
        for (entry in entries) {
            val line = TraceJson.eventLine(entry.event, entry.state) + "\n"
            lineBytes[index] = utf8Size(line)
            total += lineBytes[index]
            index++
        }
        var drop = 0
        while (drop < entries.size && total > maxBytes) {
            total -= lineBytes[drop]
            drop++
        }
        repeat(drop) { entries.removeFirst() }
    }

    private fun persistTextLocked(): String {
        val out = StringBuilder()
        header?.let { out.append(TraceJson.headerLine(it)).append('\n') }
        for (entry in entries) {
            out.append(TraceJson.eventLine(entry.event, entry.state)).append('\n')
        }
        return out.toString()
    }

    private fun parseEntry(obj: Map<String, Any?>): Entry? = try {
        val tMs = obj["t"] as? Long ?: return null
        val actionName = obj["action"] as? String ?: return null
        val action = TraceAction.entries.firstOrNull { it.name == actionName } ?: return null
        val rawChar = optionalString(obj, "char")
        val rawKind = optionalString(obj, "kind")
        val rawSlot = optionalInt(obj, "slot")
        val rawLabel = optionalString(obj, "label")
        val chipsValue = obj["chips"]
        val rawChips: List<TraceChip> = when {
            chipsValue == null -> emptyList()
            chipsValue !is List<*> -> return null
            else -> chipsValue.map { item ->
                val chip = item as? Map<*, *> ?: return null
                val kind = chip["kind"] as? String ?: return null
                val slot = (chip["slot"] as? Long)?.takeIf { it in Int.MIN_VALUE..Int.MAX_VALUE }
                    ?: return null
                val label = chip["label"] as? String ?: return null
                TraceChip(kind, slot.toInt(), label)
            }
        }
        val rawState = TraceState(
            textBefore = optionalString(obj, "before") ?: "",
            textAfter = optionalString(obj, "after") ?: "",
            word = optionalString(obj, "word") ?: "",
            composition = optionalString(obj, "composition") ?: "",
            prev1 = optionalString(obj, "prev1") ?: "",
            prev2 = optionalString(obj, "prev2") ?: "",
            request = optionalString(obj, "request") ?: "",
            chips = rawChips,
            pack = optionalString(obj, "pack") ?: "",
            engine = optionalString(obj, "engine") ?: "",
            autocorrect = optionalBoolean(obj, "autocorrect") ?: false,
            suggestions = optionalBoolean(obj, "suggestions") ?: false,
        )
        val event = TraceEvent(
            tMs = tMs,
            action = action,
            char = rawChar?.let { sanitizeScalars(it, MAX_CHAR_SCALARS, keepLast = false) },
            kind = rawKind?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
            slot = rawSlot,
            label = rawLabel?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
        )
        Entry(event, sanitizeState(rawState))
    } catch (_: Throwable) {
        null
    }

    private fun optionalString(obj: Map<String, Any?>, key: String): String? {
        val value = obj[key] ?: return null
        return value as? String ?: throw IllegalArgumentException(key)
    }

    private fun optionalInt(obj: Map<String, Any?>, key: String): Int? {
        val value = obj[key] ?: return null
        val longValue = value as? Long ?: throw IllegalArgumentException(key)
        if (longValue !in Int.MIN_VALUE..Int.MAX_VALUE) throw IllegalArgumentException(key)
        return longValue.toInt()
    }

    private fun optionalBoolean(obj: Map<String, Any?>, key: String): Boolean? {
        val value = obj[key] ?: return null
        return value as? Boolean ?: throw IllegalArgumentException(key)
    }

    // Temp file in the same directory plus atomic rename, with a non-atomic
    // fallback for filesystems without ATOMIC_MOVE; temp is removed on failure.
    private fun writeAtomically(target: File, text: String): Boolean {
        val dir = target.parentFile ?: return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        val tmp = File(dir, target.name + ".tmp")
        return try {
            tmp.delete()
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            true
        } catch (_: Throwable) {
            try {
                tmp.delete()
            } catch (_: Throwable) {
                // Ignore cleanup failures; the caller only cares that we did not throw.
            }
            false
        }
    }

    companion object {
        const val MAGIC = "bloodboard-traces-v1"
        const val ROOT_DIR = "teclado_blood"
        const val TRACES_DIR = "traces"
        const val FILE_NAME = "traces.jsonl"
        const val DEFAULT_MAX_EVENTS = 10_000
        const val DEFAULT_MAX_BYTES = 4 * 1024 * 1024
        const val MAX_BEFORE_SCALARS = 256
        const val MAX_AFTER_SCALARS = 64
        const val MAX_FIELD_SCALARS = 64
        const val MAX_CHIPS = 8
        const val MAX_CHAR_SCALARS = 8
        const val MAX_HEADER_SCALARS = 120
    }
}

private fun sanitizeState(state: TraceState): TraceState = TraceState(
    textBefore = sanitizeScalars(state.textBefore, TraceRecorder.MAX_BEFORE_SCALARS, keepLast = true),
    textAfter = sanitizeScalars(state.textAfter, TraceRecorder.MAX_AFTER_SCALARS, keepLast = false),
    word = sanitizeScalars(state.word, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    composition = sanitizeScalars(state.composition, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    prev1 = sanitizeScalars(state.prev1, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    prev2 = sanitizeScalars(state.prev2, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    request = sanitizeScalars(state.request, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    chips = state.chips.take(TraceRecorder.MAX_CHIPS).map { chip ->
        TraceChip(
            kind = sanitizeScalars(chip.kind, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
            slot = chip.slot,
            label = sanitizeScalars(chip.label, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
        )
    },
    pack = sanitizeScalars(state.pack, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    engine = sanitizeScalars(state.engine, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false),
    autocorrect = state.autocorrect,
    suggestions = state.suggestions,
)

private fun normalizeScalars(value: String): List<Int> {
    val out = ArrayList<Int>(value.length)
    var index = 0
    while (index < value.length) {
        val codePoint = value.codePointAt(index)
        index += Character.charCount(codePoint)
        out.add(if (codePoint in 0xD800..0xDFFF) 0xFFFD else codePoint)
    }
    return out
}

// Truncates by code points (never splits surrogate pairs) and replaces lone
// surrogates with U+FFFD so the result is always valid UTF-8.
private fun sanitizeScalars(value: String, maxScalars: Int, keepLast: Boolean): String {
    val scalars = normalizeScalars(value)
    val kept = if (scalars.size <= maxScalars) {
        scalars
    } else if (keepLast) {
        scalars.subList(scalars.size - maxScalars, scalars.size)
    } else {
        scalars.subList(0, maxScalars)
    }
    val out = StringBuilder(kept.size)
    for (codePoint in kept) out.appendCodePoint(codePoint)
    return out.toString()
}

// Header strings collapse controls (newline, tab, CR, < 0x20, DEL) to spaces and
// are capped in code points so they cannot break the single-line header.
private fun sanitizeHeaderField(value: String): String {
    val out = StringBuilder()
    var count = 0
    for (codePoint in normalizeScalars(value)) {
        if (count >= TraceRecorder.MAX_HEADER_SCALARS) break
        val safe = if (codePoint < 0x20 || codePoint == 0x7F) ' '.code else codePoint
        out.appendCodePoint(safe)
        count++
    }
    return out.toString()
}

private object TraceJson {
    fun headerLine(header: TraceHeader): String =
        "{\"format\":\"${TraceRecorder.MAGIC}\"" +
            ",\"app\":${quote(sanitizeHeaderField(header.versionName))}" +
            ",\"app_code\":${header.versionCode}" +
            ",\"android_api\":${header.androidApi}" +
            ",\"abi\":${quote(sanitizeHeaderField(header.abi))}}"

    fun eventLine(event: TraceEvent, state: TraceState): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"").append(event.action.name).append('"')
        event.char?.let { out.append(",\"char\":").append(quote(it)) }
        event.kind?.let { out.append(",\"kind\":").append(quote(it)) }
        event.slot?.let { out.append(",\"slot\":").append(it) }
        event.label?.let { out.append(",\"label\":").append(quote(it)) }
        out.append(",\"before\":").append(quote(state.textBefore))
        out.append(",\"after\":").append(quote(state.textAfter))
        out.append(",\"word\":").append(quote(state.word))
        out.append(",\"composition\":").append(quote(state.composition))
        out.append(",\"prev1\":").append(quote(state.prev1))
        out.append(",\"prev2\":").append(quote(state.prev2))
        out.append(",\"request\":").append(quote(state.request))
        out.append(",\"pack\":").append(quote(state.pack))
        out.append(",\"engine\":").append(quote(state.engine))
        out.append(",\"autocorrect\":").append(state.autocorrect)
        out.append(",\"suggestions\":").append(state.suggestions)
        out.append(",\"chips\":[")
        state.chips.forEachIndexed { index, chip ->
            if (index > 0) out.append(',')
            out.append("{\"kind\":").append(quote(chip.kind))
            out.append(",\"slot\":").append(chip.slot)
            out.append(",\"label\":").append(quote(chip.label)).append('}')
        }
        out.append("]}")
        return out.toString()
    }

    fun parseObject(line: String): Map<String, Any?>? {
        val reader = JsonReader(line)
        val value = reader.readValue()
        reader.expectEnd()
        @Suppress("UNCHECKED_CAST")
        return value as? Map<String, Any?>
    }

    // Quotes an already-sanitized string: escapes quote, backslash and control
    // characters; non-ASCII (accents, emoji) stays raw UTF-8.
    private fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        var index = 0
        while (index < value.length) {
            val codePoint = value.codePointAt(index)
            index += Character.charCount(codePoint)
            when {
                codePoint == '"'.code -> out.append("\\\"")
                codePoint == '\\'.code -> out.append("\\\\")
                codePoint == '\n'.code -> out.append("\\n")
                codePoint == '\r'.code -> out.append("\\r")
                codePoint == '\t'.code -> out.append("\\t")
                codePoint < 0x20 -> out.append("\\u").append(codePoint.toString(16).padStart(4, '0'))
                else -> out.appendCodePoint(codePoint)
            }
        }
        out.append('"')
        return out.toString()
    }

    private class JsonReader(private val source: String) {
        private var pos = 0

        fun readValue(): Any? {
            skipWs()
            if (pos >= source.length) fail()
            return when (val c = source[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> {
                    expect("true")
                    true
                }
                'f' -> {
                    expect("false")
                    false
                }
                'n' -> {
                    expect("null")
                    null
                }
                else -> if (c == '-' || c in '0'..'9') readNumber() else fail()
            }
        }

        fun expectEnd() {
            skipWs()
            if (pos != source.length) fail()
        }

        private fun readObject(): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (peek() != '"') fail()
                val key = readString()
                skipWs()
                if (peek() != ':') fail()
                pos++
                map[key] = readValue()
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> fail()
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWs()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> fail()
                }
            }
        }

        private fun readString(): String {
            pos++
            val out = StringBuilder()
            while (true) {
                if (pos >= source.length) fail()
                val c = source[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (pos >= source.length) fail()
                        when (val esc = source[pos++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (pos + 4 > source.length) fail()
                                val hex = source.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: fail()
                                out.append(code.toChar())
                                pos += 4
                            }
                            else -> fail()
                        }
                    }
                    else -> {
                        if (c.code < 0x20) fail()
                        out.append(c)
                    }
                }
            }
        }

        private fun readNumber(): Long {
            val start = pos
            if (peek() == '-') pos++
            while (pos < source.length && source[pos] in '0'..'9') pos++
            if (pos == start || (pos == start + 1 && source[start] == '-')) fail()
            return source.substring(start, pos).toLongOrNull() ?: fail()
        }

        private fun skipWs() {
            while (pos < source.length) {
                val c = source[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }

        private fun peek(): Char = if (pos < source.length) source[pos] else '\u0000'

        private fun expect(text: String) {
            if (!source.startsWith(text, pos)) fail()
            pos += text.length
        }

        private fun fail(): Nothing = throw IllegalArgumentException("invalid json")
    }
}

private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size
