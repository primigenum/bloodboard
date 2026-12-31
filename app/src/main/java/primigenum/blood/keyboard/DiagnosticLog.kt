package primigenum.blood.keyboard

// Pure-JVM technical diagnostic log (no Android imports). Events carry only a
// closed enum code plus two integers, so no user text, paths or exception
// messages can reach the buffer or the file. The ring buffer is bounded both in
// memory (maxEvents) and on disk (maxBytes), writes are atomic and reads skip
// corrupt, unknown or truncated lines. The TSV format is headed by MAGIC.
// Compatibility: the format stays additive (a new DiagEvent is just a new code;
// parseEntry looks codes up by name and skips unknown ones, so files written by
// older or newer builds still load without error).

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.Executor

enum class DiagEvent {
    APP_START,
    ENGINE_READY,
    ENGINE_UNAVAILABLE_LOAD,
    ENGINE_UNAVAILABLE_PACK,
    ENGINE_UNAVAILABLE_INIT,
    ENGINE_UNAVAILABLE_PERSONALIZATION,
    ENGINE_UNAVAILABLE_EXCEPTION,
    EDITOR_CALLBACK_FAILED,
    CATALOG_LOAD_FAILED,
    RECEIVER_REGISTER_FAILED,
    ADD_WORD_FAILED,
    // Replay counters: value=added words, detail=no-op words; rejected comes next.
    REPLAY_PERSONAL,
    REPLAY_PERSONAL_REJECTED,
    LEARNING_FLUSH_FAILED,
    USER_DATA_LOAD_FAILED,
    USER_DATA_SAVE_FAILED,
    USER_DATA_DELETE_FAILED,
    PACK_IMPORT_FAILED,
    SETTINGS_EXPORT_FAILED,
    SETTINGS_IMPORT_FAILED,
    SETTINGS_CLEAR_FAILED,
    SERVICE_DESTROY,
}

// Closed bitmask carried in SERVICE_DESTROY `detail`: which trace/field states were
// live when the IME service was destroyed (no user data, deterministic integers).
object ServiceDestroyReason {
    const val FIELD_ACTIVE = 1
    const val TRACE_ACTIVE = 2
    const val TRACE_SUPPRESSED = 4

    fun code(fieldActive: Boolean, traceActive: Boolean, traceSuppressed: Boolean): Int {
        var value = 0
        if (fieldActive) value = value or FIELD_ACTIVE
        if (traceActive) value = value or TRACE_ACTIVE
        if (traceSuppressed) value = value or TRACE_SUPPRESSED
        return value
    }
}

// Closed encoding carried in APP_START `detail`: bit 0 flags a previous session that
// never reached a clean onDestroy, bits 1.. are the index into the closed exit-reason
// list read from ApplicationExitInfo (API 30+; UNKNOWN otherwise). No free text.
object AppStartInfo {
    const val DIRTY_SESSION = 1
    val EXIT_REASONS = listOf(
        "UNKNOWN",
        "CRASH",
        "CRASH_NATIVE",
        "ANR",
        "LOW_MEMORY",
        "USER_REQUESTED",
        "USER_STOPPED",
        "SIGNALED",
        "PACKAGE_UPDATED",
        "PACKAGE_STATE_CHANGE",
        "PERMISSION_CHANGE",
        "EXCESSIVE_RESOURCE_USAGE",
        "INITIALIZATION_FAILURE",
        "DEPENDENCY_DIED",
        "EXIT_SELF",
        "FREEZER",
        "OTHER",
    )

    fun encode(dirtySession: Boolean, exitReason: String): Int {
        val index = EXIT_REASONS.indexOf(exitReason).let {
            if (it < 0) EXIT_REASONS.indexOf("OTHER") else it
        }
        return (index shl 1) or (if (dirtySession) DIRTY_SESSION else 0)
    }

    fun dirtySession(detail: Int): Boolean = detail and DIRTY_SESSION != 0

    fun exitReason(detail: Int): String = EXIT_REASONS.getOrNull(detail ushr 1) ?: "OTHER"
}

// Clean-shutdown marker: beginSession() reports whether a previous session left the
// marker behind (dirty) and re-arms it; endSessionClean() removes it on onDestroy.
class LifecycleMarker(filesDir: File) {
    private val file = File(
        File(File(filesDir, DiagnosticLog.ROOT_DIR), DiagnosticLog.DIAG_DIR),
        FILE_NAME,
    )

    fun beginSession(): Boolean = try {
        val dirty = file.exists()
        file.parentFile?.let { dir -> if (!dir.isDirectory) dir.mkdirs() }
        file.writeText(MARKER_VALUE)
        dirty
    } catch (_: Throwable) {
        false
    }

    fun endSessionClean() {
        try {
            if (file.exists()) file.delete()
        } catch (_: Throwable) {
            // A leftover marker only makes the next APP_START report a dirty session.
        }
    }

    companion object {
        const val FILE_NAME = "session.marker"
        private const val MARKER_VALUE = "1"
    }
}

// Display-only metadata for the export header; render() sanitizes each string
// to a single line of at most MAX_HEADER_SCALARS code points. The user-lexicon
// fields are aggregate counters only (never words) and must stay non-negative
// so every rendered counter line is pure digits.
data class DiagnosticHeader(
    val versionName: String,
    val versionCode: Int,
    val androidApi: Int,
    val abi: String,
    val pack: String,
    val engineStatus: String,
    val userLexiconWords: Int = 0,
    val userLexiconLen1to4: Int = 0,
    val userLexiconLen5to6: Int = 0,
    val userLexiconLen7to8: Int = 0,
    val userLexiconLen9plus: Int = 0,
)

class DiagnosticLog(
    filesDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    maxEvents: Int = DEFAULT_MAX_EVENTS,
    maxBytes: Int = DEFAULT_MAX_BYTES,
    private val ioExecutor: Executor = Executor { it.run() },
) {
    private data class Entry(
        val epochMs: Long,
        val event: DiagEvent,
        val value: Int,
        val detail: Int,
    )

    private val lock = Any()
    private val events = ArrayDeque<Entry>()
    private val eventsFile = File(File(File(filesDir, ROOT_DIR), DIAG_DIR), FILE_NAME)
    private val maxEvents = maxEvents.coerceAtLeast(1)
    private val maxBytes = maxBytes.coerceAtLeast(0)
    private var epoch = 0L
    // True once events.tsv has been merged into memory (sync load() or one async
    // load), so a second loadAsync() cannot duplicate the same disk rows.
    private var diskLoaded = false

    // Appends in memory only (FIFO, dropping the oldest above maxEvents).
    // Callers decide when to flush(); never throws.
    fun record(event: DiagEvent, value: Int = 0, detail: Int = 0) {
        try {
            synchronized(lock) {
                events.addLast(Entry(clock(), event, value, detail))
                while (events.size > maxEvents) events.removeFirst()
            }
        } catch (_: Throwable) {
            // The diagnostic path must never propagate failures to the IME.
        }
    }

    // Persists atomically on the ioExecutor, dropping the oldest events (from
    // memory and file) until the TSV fits maxBytes. If no event fits, only the
    // magic line is written; if the magic line itself exceeds maxBytes, the
    // file is written empty. A clear()/epoch bump before the task runs or writes
    // discards the stale flush so it cannot resurrect cleared events. Never throws.
    fun flush() {
        val scheduledEpoch = try {
            synchronized(lock) { epoch }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute { runFlushTask(scheduledEpoch) }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): the buffer stays for a later attempt.
        }
    }

    private fun runFlushTask(scheduledEpoch: Long) {
        try {
            val text = synchronized(lock) {
                if (epoch != scheduledEpoch) return
                pruneToMaxBytesLocked()
                val body = persistTextLocked()
                if (utf8Size(body) <= maxBytes) body else ""
            }
            // Re-check before writing; with a single-thread FIFO executor a later
            // clear() also queues its delete after this task, so it cannot be undone.
            val stillCurrent = synchronized(lock) { epoch == scheduledEpoch }
            if (stillCurrent) writeAtomically(eventsFile, text)
        } catch (_: Throwable) {
            // Best-effort: an unwritable filesDir leaves the buffer untouched.
        }
    }

    // Replaces memory with the valid lines of events.tsv, skipping magic,
    // corrupt, unknown or truncated lines and enforcing both caps. Tolerates a
    // missing, empty or invalid-UTF-8 file. Never throws.
    fun load() {
        try {
            val parsed = readDiskEntries() ?: return
            synchronized(lock) {
                events.clear()
                events.addAll(parsed)
                while (events.size > maxEvents) events.removeFirst()
                pruneToMaxBytesLocked()
                diskLoaded = true
            }
        } catch (_: Throwable) {
            // Corrupt backing state is ignored rather than crashing the caller.
        }
    }

    // Non-blocking load for the IME: reads and parses events.tsv on the ioExecutor
    // and merges the valid disk events (older) ahead of events recorded while the
    // load was pending, enforcing both caps. Only the first merge runs: a second
    // loadAsync() or a disk already loaded by load() is a no-op, so disk rows are
    // never duplicated. A clear()/epoch bump before the task commits discards the
    // stale load; a missing or unreadable file leaves memory intact. Never throws.
    fun loadAsync() {
        val scheduledEpoch = try {
            synchronized(lock) { epoch }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute { runLoadAsyncTask(scheduledEpoch) }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): keep going without loaded history.
        }
    }

    private fun runLoadAsyncTask(scheduledEpoch: Long) {
        try {
            val needed = synchronized(lock) { epoch == scheduledEpoch && !diskLoaded }
            if (!needed) return
            val parsed = readDiskEntries() ?: return
            synchronized(lock) {
                if (epoch != scheduledEpoch || diskLoaded) return
                val merged = ArrayDeque<Entry>(parsed.size + events.size)
                merged.addAll(parsed)
                merged.addAll(events)
                events.clear()
                events.addAll(merged)
                while (events.size > maxEvents) events.removeFirst()
                pruneToMaxBytesLocked()
                diskLoaded = true
            }
        } catch (_: Throwable) {
            // Unreadable backing state; buffered events stay intact.
        }
    }

    // Parses events.tsv without touching memory; null when the backing file cannot
    // be read (so callers keep memory intact), empty when it is missing.
    private fun readDiskEntries(): List<Entry>? = try {
        if (!eventsFile.isFile) {
            emptyList()
        } else {
            val parsed = ArrayList<Entry>()
            for (raw in eventsFile.readBytes().toString(Charsets.UTF_8).split('\n')) {
                val line = raw.removeSuffix("\r")
                if (line.isEmpty() || line == MAGIC) continue
                parseEntry(line)?.let { parsed.add(it) }
            }
            parsed
        }
    } catch (_: Throwable) {
        null
    }

    // Empties memory immediately and removes the persisted file on the
    // ioExecutor, ignoring errors. The epoch bump invalidates queued flushes so
    // stale writes cannot resurrect cleared events; later events may persist.
    // diskLoaded resets to false because the file is about to disappear: a
    // loadAsync() queued after this delete runs later on the same FIFO executor and
    // reads the missing file (empty), so cleared events never come back.
    fun clear() {
        val scheduledEpoch: Long
        try {
            scheduledEpoch = synchronized(lock) {
                events.clear()
                epoch++
                diskLoaded = false
                epoch
            }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute {
                try {
                    val stillCurrent = synchronized(lock) { epoch == scheduledEpoch }
                    if (stillCurrent) eventsFile.delete()
                } catch (_: Throwable) {
                    // Best effort, same as flush.
                }
            }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): the next flush/load resyncs from disk.
        }
    }

    // Deterministic export text: MAGIC, fixed header keys in a fixed order,
    // then one tab-separated event line per buffered event in insertion order.
    fun render(header: DiagnosticHeader): String {
        val entries = synchronized(lock) { events.toList() }
        val out = StringBuilder()
        out.append(MAGIC).append('\n')
        out.append("version=").append(sanitizeHeader(header.versionName)).append('\n')
        out.append("version_code=").append(header.versionCode).append('\n')
        out.append("android_api=").append(header.androidApi).append('\n')
        out.append("abi=").append(sanitizeHeader(header.abi)).append('\n')
        out.append("pack=").append(sanitizeHeader(header.pack)).append('\n')
        out.append("engine=").append(sanitizeHeader(header.engineStatus)).append('\n')
        out.append("user_lexicon_words=").append(counter(header.userLexiconWords)).append('\n')
        out.append("user_lexicon_len1to4=").append(counter(header.userLexiconLen1to4)).append('\n')
        out.append("user_lexicon_len5to6=").append(counter(header.userLexiconLen5to6)).append('\n')
        out.append("user_lexicon_len7to8=").append(counter(header.userLexiconLen7to8)).append('\n')
        out.append("user_lexicon_len9plus=").append(counter(header.userLexiconLen9plus)).append('\n')
        for (entry in entries) out.append(entryLine(entry)).append('\n')
        return out.toString()
    }

    // Buffered event count for the settings summary; never throws.
    fun eventCount(): Int = try {
        synchronized(lock) { events.size }
    } catch (_: Throwable) {
        0
    }

    // UTF-8 size of the text flush() would write (magic line included), without
    // mutating the buffer; never throws.
    fun byteSize(): Int = try {
        synchronized(lock) { utf8Size(persistTextLocked()) }
    } catch (_: Throwable) {
        0
    }

    private fun pruneToMaxBytesLocked() {
        while (events.isNotEmpty() && utf8Size(persistTextLocked()) > maxBytes) {
            events.removeFirst()
        }
    }

    private fun persistTextLocked(): String {
        val out = StringBuilder()
        out.append(MAGIC).append('\n')
        for (entry in events) out.append(entryLine(entry)).append('\n')
        return out.toString()
    }

    private fun parseEntry(line: String): Entry? {
        val parts = line.split('\t')
        if (parts.size != 4) return null
        val epochMs = parts[0].toLongOrNull() ?: return null
        val event = DiagEvent.entries.firstOrNull { it.name == parts[1] } ?: return null
        val value = parts[2].toIntOrNull() ?: return null
        val detail = parts[3].toIntOrNull() ?: return null
        return Entry(epochMs, event, value, detail)
    }

    private fun entryLine(entry: Entry): String =
        "${entry.epochMs}\t${entry.event.name}\t${entry.value}\t${entry.detail}"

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
        const val MAGIC = "bloodboard-diag-v1"
        const val ROOT_DIR = "teclado_blood"
        const val DIAG_DIR = "diag"
        const val FILE_NAME = "events.tsv"
        const val DEFAULT_MAX_EVENTS = 500
        const val DEFAULT_MAX_BYTES = 64 * 1024
        const val MAX_HEADER_SCALARS = 120

        // Collapses control characters (tabs, newlines and CR included) to
        // spaces and caps the field in code points so headers cannot inject rows.
        fun sanitizeHeader(value: String): String {
            val out = StringBuilder()
            var index = 0
            var scalar = 0
            while (index < value.length && scalar < MAX_HEADER_SCALARS) {
                val codePoint = value.codePointAt(index)
                index += Character.charCount(codePoint)
                scalar++
                val safe = if (codePoint < 0x20 || codePoint == 0x7F) ' '.code else codePoint
                out.appendCodePoint(safe)
            }
            return out.toString()
        }

        private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size

        // Digits only: a negative counter would leak a sign into the key=value line.
        private fun counter(value: Int): String = sanitizeHeader(value.coerceAtLeast(0).toString())
    }
}
