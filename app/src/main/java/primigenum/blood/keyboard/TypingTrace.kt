package primigenum.blood.keyboard

// Pure-JVM opt-in typing trace recorder (no Android imports). Traces are off by
// default; when enabled they record a bounded, deterministic JSONL stream with
// fixed keys only (no reflection), truncating text by code points so surrogate
// pairs are never split and escaping quotes/backslashes/control characters so
// every line stays valid single-line JSON. Persists as incremental JSONL appends
// with atomic temp+rename rewrites for compaction, and tolerates corrupt or
// truncated files on load.

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor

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
    RESULT,
    HOST,
    WORD_MENU,
    CHIP_DROPPED,
}

data class TraceChip(
    val kind: String,
    val slot: Int,
    val label: String,
    val origin: String = "unknown",
    // Additive score column: serialized only when > 0 so old traces and scoreless
    // chips keep their exact bytes; absent on load means unknown (0).
    val score: Long = 0L,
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
    // Additive v2 strip snapshot: closed token per visible slot (always three when
    // captured) and whether the current word is unknown. Empty/false by default so
    // callers without a strip (legacy constructors) serialize nothing new.
    val stripKinds: List<String> = emptyList(),
    val unknownWord: Boolean = false,
)

/** Bounded editor text captured once per user action and shared by its trace events. */
data class TraceTextSnapshot(
    val before: String,
    val after: String,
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
    // v2 fields; each action serializes only its own subset.
    val requestId: Long? = null,
    val latencyMs: Long? = null,
    val outcome: String? = null,
    val op: String? = null,
    val hostOk: Boolean? = null,
    val failed: List<String> = emptyList(),
    val decision: String? = null,
    val deleteCount: Long? = null,
    val stopReason: String? = null,
    // Closed cancellation token, only serialized on RESULT with outcome "cancelled".
    val cancelReason: String? = null,
    // Additive v2 no-text diagnostics: WORD_MENU open flag with closed reason/origin,
    // CHIP_DROPPED reason, ignored-chip reason and code-unit lengths, and the skipped
    // reason of a HOST sync_composition. Closed tokens/booleans/integers only.
    val menuOpen: Boolean? = null,
    val reason: String? = null,
    val origin: String? = null,
    val ignoreReason: String? = null,
    val compositionLen: Long? = null,
    val wordLen: Long? = null,
    val skippedReason: String? = null,
    // Closed token of the plain rewrite attempted after ADD_WORD (ADD_WORD only).
    val plainRewrite: String? = null,
)

class TraceRecorder(
    filesDir: File,
    private val clock: () -> Long = { System.currentTimeMillis() },
    maxEvents: Int = DEFAULT_MAX_EVENTS,
    maxBytes: Int = DEFAULT_MAX_BYTES,
    private val header: TraceHeader? = null,
    private val ioExecutor: Executor = Executor { it.run() },
    private val eventLine: (TraceEvent, TraceState) -> String = { event, state ->
        TraceJson.eventLine(event, state)
    },
    // Test seam mirroring UTF-8 byte sizing; production uses utf8Size directly.
    private val textSize: (String) -> Int = { text -> utf8Size(text) },
) {
    private class Entry(
        val seq: Long,
        val event: TraceEvent,
        val state: TraceState,
    ) {
        // Lazy serialization cache filled outside the recorder lock; deterministic so a
        // benign duplicate computation is identical and volatile publication is enough.
        @Volatile var line: String? = null
        @Volatile var lineBytes: Int = 0
    }

    private class DiskRead(
        val exists: Boolean,
        val rawBytes: Int,
        val entries: List<Entry>,
        val canonical: Boolean,
    )

    private class FlushSnapshot(
        val entries: List<Entry>,
        val seqCounter: Long,
        val diskValid: Boolean,
        val diskFirstSeq: Long,
        val diskLastSeq: Long,
        val diskEntryCount: Int,
        val diskBytes: Long,
    )

    private class PreparedLoad(
        val entries: List<Entry>,
        val seqCounter: Long,
        val dropped: Boolean,
        val loadedCount: Int,
    )

    private sealed interface FlushPlan {
        val dropped: List<Entry>

        class Skip(override val dropped: List<Entry>) : FlushPlan

        class Append(
            val text: String,
            val expectedDiskBytes: Long,
            val newEntryCount: Int,
            val newFirstSeq: Long,
            val newLastSeq: Long,
            val appendedBytes: Int,
            override val dropped: List<Entry>,
        ) : FlushPlan

        class Rewrite(
            val text: String,
            val textBytes: Long,
            val snapshotCount: Int,
            val snapshotFirstSeq: Long,
            val snapshotLastSeq: Long,
            val snapshotSeqCounter: Long,
            override val dropped: List<Entry>,
        ) : FlushPlan
    }

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()
    private val tracesFile = File(File(File(filesDir, ROOT_DIR), TRACES_DIR), FILE_NAME)
    private val maxEvents = maxEvents.coerceAtLeast(1)
    private val maxBytes = maxBytes.coerceAtLeast(0)
    private val headerBytes = header?.let { textSize(TraceJson.headerLine(it) + "\n") } ?: 0
    private var baseEpochMs = 0L
    private var seqCounter = 0L
    // Bumped on every structural mutation of entries so loadAsync/merge can detect
    // records appended while it serialized/pruned outside the lock and retry.
    private var entriesVersion = 0L
    // Disk tracking: the file is appendable only while it holds exactly header + the
    // contiguous entry range [diskFirstSeq..diskLastSeq] still present in memory.
    private var diskValid = false
    private var diskFirstSeq = 0L
    private var diskLastSeq = 0L
    private var diskEntryCount = 0
    private var diskBytes = 0L
    private var epoch = 0L
    private var flushSeq = 0L
    private var flushCancelledThrough = 0L

    // Internal counters let tests assert incremental append vs compacting rewrite.
    internal var appendFlushes: Int = 0
        private set
    internal var rewriteFlushes: Int = 0
        private set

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
        requestId: Long? = null,
        latencyMs: Long? = null,
        outcome: String? = null,
        op: String? = null,
        hostOk: Boolean? = null,
        failed: List<String> = emptyList(),
        decision: String? = null,
        deleteCount: Long? = null,
        stopReason: String? = null,
        cancelReason: String? = null,
        menuOpen: Boolean? = null,
        reason: String? = null,
        origin: String? = null,
        ignoreReason: String? = null,
        compositionLen: Long? = null,
        wordLen: Long? = null,
        skippedReason: String? = null,
        plainRewrite: String? = null,
    ) {
        try {
            synchronized(lock) {
                if (!enabled) return
                val elapsed = runCatching { clock() - baseEpochMs }.getOrDefault(0L)
                // Invalid v2 shapes would be skipped by every reader, so they are never
                // buffered; failed entries collapse onto the parser's whitelist.
                val event = when (action) {
                    TraceAction.RESULT -> {
                        val rawOutcome = outcome ?: return
                        if (requestId == null || latencyMs == null || rawOutcome !in TRACE_OUTCOMES) return
                        TraceEvent(
                            tMs = elapsed,
                            action = action,
                            requestId = requestId,
                            latencyMs = latencyMs.coerceAtLeast(0L),
                            outcome = rawOutcome,
                            cancelReason = if (rawOutcome == "cancelled") {
                                cancelReason?.let {
                                    if (it in TRACE_CANCEL_REASONS) it else "other"
                                }
                            } else {
                                null
                            },
                        )
                    }
                    TraceAction.HOST -> {
                        val rawOp = op ?: return
                        val rawOk = hostOk ?: return
                        if (rawOp !in TRACE_HOST_OPS) return
                        TraceEvent(
                            tMs = elapsed,
                            action = action,
                            op = rawOp,
                            hostOk = rawOk,
                            failed = failed.map {
                                if (it in TRACE_HOST_FAILURES) it else "other"
                            }.distinct(),
                            decision = decision?.let {
                                if (it in TRACE_DECISIONS) it else "other"
                            },
                            deleteCount = deleteCount?.coerceAtLeast(0L),
                            ignoreReason = ignoreReason?.let {
                                if (it in TRACE_IGNORE_REASONS) it else "other"
                            },
                            compositionLen = compositionLen?.coerceAtLeast(0L),
                            wordLen = wordLen?.coerceAtLeast(0L),
                            skippedReason = skippedReason?.let {
                                if (it in TRACE_SKIPPED_REASONS) it else "other"
                            },
                        )
                    }
                    TraceAction.WORD_MENU -> {
                        val rawOpen = menuOpen ?: return
                        TraceEvent(
                            tMs = elapsed,
                            action = action,
                            menuOpen = rawOpen,
                            reason = reason?.let { if (it in TRACE_MENU_REASONS) it else "other" },
                            origin = origin?.let { if (it in TRACE_MENU_ORIGINS) it else "unknown" },
                        )
                    }
                    TraceAction.CHIP_DROPPED -> {
                        val rawReason = reason ?: return
                        TraceEvent(
                            tMs = elapsed,
                            action = action,
                            kind = kind?.let { if (it in TRACE_CHIP_KINDS) it else "other" },
                            slot = slot,
                            reason = if (rawReason in TRACE_CHIP_DROPPED_REASONS) rawReason else "other",
                            compositionLen = compositionLen?.coerceAtLeast(0L),
                            wordLen = wordLen?.coerceAtLeast(0L),
                        )
                    }
                    TraceAction.STOP -> TraceEvent(
                        tMs = elapsed,
                        action = action,
                        stopReason = stopReason?.let {
                            sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false)
                        } ?: "disabled",
                    )
                    else -> TraceEvent(
                        tMs = elapsed,
                        action = action,
                        char = char?.let { sanitizeScalars(it, MAX_CHAR_SCALARS, keepLast = false) },
                        kind = kind?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
                        slot = slot,
                        label = label?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
                        ignoreReason = ignoreReason?.let {
                            if (it in TRACE_IGNORE_REASONS) it else "other"
                        },
                        compositionLen = compositionLen?.coerceAtLeast(0L),
                        wordLen = wordLen?.coerceAtLeast(0L),
                        plainRewrite = plainRewrite?.let {
                            if (it in TRACE_PLAIN_REWRITES) it else "failed_other"
                        },
                    )
                }
                entries.addLast(Entry(++seqCounter, event, sanitizeState(state)))
                while (entries.size > maxEvents) entries.removeFirst()
                entriesVersion++
            }
        } catch (_: Throwable) {
            // Tracing must never break the typing path.
        }
    }

    // Persists as JSONL (optional header line + event lines) on the ioExecutor.
    // The first flush (or any state not representable by append) rewrites the file
    // atomically; clean subsequent flushes append only the new event lines with an
    // fsync. Prunes oldest events from memory and file until the text fits
    // maxBytes. Nothing is written while disabled with no buffered events. Never throws.
    fun flush() {
        val scheduled: Pair<Long, Long> = try {
            synchronized(lock) {
                flushSeq++
                flushSeq to epoch
            }
        } catch (_: Throwable) {
            return
        }
        val token = scheduled.first
        val scheduledEpoch = scheduled.second
        try {
            ioExecutor.execute { runFlushTask(token, scheduledEpoch) }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): the buffered events stay for a later attempt.
        }
    }

    // Cancels queued flushes that have not started yet while keeping the buffered
    // events; used when entering a private field so stale disk work cannot run later.
    fun cancelPendingFlush() {
        try {
            synchronized(lock) { flushCancelledThrough = flushSeq }
        } catch (_: Throwable) {
            // Best effort, same as flush.
        }
    }

    // Replaces memory with the valid event lines of traces.jsonl; a header line
    // must declare format == MAGIC (otherwise the whole file is ignored), and
    // corrupt, truncated, unknown-action or wrong-typed lines are skipped.
    // Tolerates a missing/empty file and invalid UTF-8. Enforces both caps.
    // Runs through the ioExecutor and waits, so with a background executor it
    // serializes after prior queued disk work.
    fun load() {
        val done = CountDownLatch(1)
        val scheduledEpoch = try {
            synchronized(lock) { epoch }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute {
                try {
                    loadDiskNow(scheduledEpoch)
                } catch (_: Throwable) {
                    // Corrupt backing state is ignored rather than crashing the caller.
                } finally {
                    done.countDown()
                }
            }
        } catch (_: Throwable) {
            return
        }
        try {
            done.await()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // Non-blocking load for the IME: reads the file on the ioExecutor and merges the
    // valid disk events (older) ahead of events recorded while the load was pending.
    // A clear()/epoch change before the task runs discards the stale load.
    fun loadAsync() {
        val scheduledEpoch = try {
            synchronized(lock) { epoch }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute {
                try {
                    val disk = readDisk()
                    mergeLoaded(disk, scheduledEpoch)
                } catch (_: Throwable) {
                    // Unreadable backing state; buffered events stay intact.
                }
            }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): keep going without loaded history.
        }
    }

    // Empties memory immediately and deletes the persisted file on the ioExecutor.
    // The epoch bump invalidates queued flushes and pending async loads so stale
    // disk work cannot resurrect cleared data.
    fun clear() {
        val scheduledEpoch: Long
        try {
            scheduledEpoch = synchronized(lock) {
                entries.clear()
                entriesVersion++
                epoch++
                diskValid = false
                diskFirstSeq = 0L
                diskLastSeq = 0L
                diskEntryCount = 0
                diskBytes = 0L
                epoch
            }
        } catch (_: Throwable) {
            return
        }
        try {
            ioExecutor.execute {
                try {
                    val stillCurrent = synchronized(lock) { epoch == scheduledEpoch }
                    if (stillCurrent) tracesFile.delete()
                } catch (_: Throwable) {
                    // Best effort, same as flush.
                }
            }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): the next flush/load resyncs from disk.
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
            out.append(lineOf(entry)).append('\n')
        }
        return out.toString()
    }

    fun eventCount(): Int = try {
        synchronized(lock) { entries.size }
    } catch (_: Throwable) {
        0
    }

    // UTF-8 size of the text flush() would write (stored header line included,
    // maxBytes pruning applied), without mutating the buffer. Serialization runs
    // outside the recorder lock using the per-entry lazy cache.
    fun byteSize(): Int = try {
        val snapshot = synchronized(lock) { entries.toList() }
        flushSize(snapshot)
    } catch (_: Throwable) {
        0
    }

    private fun flushSize(snapshot: List<Entry>): Int {
        if (headerBytes > maxBytes) return 0
        var total = headerBytes
        val bytes = IntArray(snapshot.size)
        var index = 0
        for (entry in snapshot) {
            val lineBytes = lineBytesOf(entry)
            bytes[index++] = lineBytes
            total += lineBytes
        }
        var drop = 0
        while (drop < snapshot.size && total > maxBytes) {
            total -= bytes[drop]
            drop++
        }
        return total
    }

    // Lazy per-entry serialization cache, filled outside the recorder lock. The
    // output is deterministic, so a benign concurrent duplicate computation is
    // identical and volatile publication of lineBytes before line is enough.
    private fun lineOf(entry: Entry): String {
        entry.line?.let { return it }
        val line = eventLine(entry.event, entry.state)
        entry.lineBytes = textSize(line) + 1
        entry.line = line
        return line
    }

    private fun lineBytesOf(entry: Entry): Int {
        if (entry.line != null) return entry.lineBytes
        lineOf(entry)
        return entry.lineBytes
    }

    private fun pruneEntries(list: List<Entry>): List<Entry> {
        if (headerBytes > maxBytes) return emptyList()
        if (list.isEmpty()) return list
        val bytes = IntArray(list.size)
        var total = headerBytes
        var index = 0
        for (entry in list) {
            val lineBytes = lineBytesOf(entry)
            bytes[index++] = lineBytes
            total += lineBytes
        }
        var drop = 0
        while (drop < list.size && total > maxBytes) {
            total -= bytes[drop]
            drop++
        }
        return if (drop == 0) list else list.subList(drop, list.size).toList()
    }

    private fun buildPersistText(list: List<Entry>): String {
        val out = StringBuilder()
        header?.let { out.append(TraceJson.headerLine(it)).append('\n') }
        for (entry in list) {
            out.append(lineOf(entry)).append('\n')
        }
        return out.toString()
    }

    private fun runFlushTask(token: Long, scheduledEpoch: Long) {
        try {
            for (attempt in 0 until 2) {
                val snapshot = synchronized(lock) {
                    if (epoch != scheduledEpoch || token <= flushCancelledThrough) return
                    if (!enabled && entries.isEmpty()) return
                    FlushSnapshot(
                        entries = entries.toList(),
                        seqCounter = seqCounter,
                        diskValid = diskValid,
                        diskFirstSeq = diskFirstSeq,
                        diskLastSeq = diskLastSeq,
                        diskEntryCount = diskEntryCount,
                        diskBytes = diskBytes,
                    )
                }
                val plan = buildFlushPlan(snapshot)
                when (plan) {
                    is FlushPlan.Skip -> {
                        applyPrune(plan.dropped)
                        return
                    }
                    is FlushPlan.Append -> {
                        val readable = try {
                            tracesFile.isFile && tracesFile.length() == plan.expectedDiskBytes
                        } catch (_: Throwable) {
                            false
                        }
                        if (!readable) {
                            synchronized(lock) { if (epoch == scheduledEpoch) diskValid = false }
                            continue
                        }
                        applyPrune(plan.dropped)
                        val ok = appendText(plan.text)
                        synchronized(lock) {
                            if (epoch != scheduledEpoch) return
                            if (ok) {
                                diskValid = true
                                diskBytes = plan.expectedDiskBytes + plan.appendedBytes
                                if (diskEntryCount == 0) diskFirstSeq = plan.newFirstSeq
                                diskEntryCount += plan.newEntryCount
                                diskLastSeq = plan.newLastSeq
                                appendFlushes++
                            } else {
                                diskValid = false
                                diskEntryCount = 0
                                diskBytes = 0L
                            }
                        }
                        return
                    }
                    is FlushPlan.Rewrite -> {
                        applyPrune(plan.dropped)
                        val ok = writeAtomically(tracesFile, plan.text)
                        synchronized(lock) {
                            if (epoch != scheduledEpoch) return
                            if (ok && plan.text.isNotEmpty()) {
                                diskValid = true
                                diskBytes = plan.textBytes
                                diskEntryCount = plan.snapshotCount
                                if (plan.snapshotCount > 0) {
                                    diskFirstSeq = plan.snapshotFirstSeq
                                    diskLastSeq = plan.snapshotLastSeq
                                } else {
                                    diskLastSeq = plan.snapshotSeqCounter
                                    diskFirstSeq = plan.snapshotSeqCounter + 1
                                }
                                rewriteFlushes++
                            } else {
                                diskValid = false
                                diskEntryCount = 0
                                diskBytes = 0L
                            }
                        }
                        return
                    }
                }
            }
        } catch (_: Throwable) {
            // Best effort: an unwritable filesDir leaves the buffer untouched.
        }
    }

    // Removes the pruned prefix from memory by identity. `dropped` is always a prefix
    // of the flush snapshot, entry seqs in the deque are contiguous, and the deque only
    // grows at the tail, evicts at the front or is replaced as a whole (clear/load/merge).
    // The head seq therefore locates the remaining dropped suffix in O(1), and matching
    // the head and last identities proves no replacement/merge happened in between; the
    // removal is one bulk rebuild, never a per-entry loop or serialization under the lock.
    private fun applyPrune(dropped: List<Entry>) {
        if (dropped.isEmpty()) return
        try {
            synchronized(lock) {
                if (entries.isEmpty()) return
                val count = dropped.size
                val offsetLong = entries.first().seq - dropped[0].seq
                if (offsetLong < 0L || offsetLong >= count.toLong()) return
                val offset = offsetLong.toInt()
                if (dropped[offset] !== entries.first()) return
                val removeCount = count - offset
                if (entries.size < removeCount) return
                if (dropped[count - 1] !== entries[removeCount - 1]) return
                if (removeCount == entries.size) {
                    entries.clear()
                } else {
                    val kept = entries.subList(removeCount, entries.size).toList()
                    entries.clear()
                    entries.addAll(kept)
                }
                entriesVersion++
            }
        } catch (_: Throwable) {
            // Best effort, same as flush.
        }
    }

    private fun buildFlushPlan(snapshot: FlushSnapshot): FlushPlan {
        if (headerBytes > maxBytes) {
            return FlushPlan.Rewrite(
                text = "",
                textBytes = 0L,
                snapshotCount = 0,
                snapshotFirstSeq = 0L,
                snapshotLastSeq = 0L,
                snapshotSeqCounter = snapshot.seqCounter,
                dropped = snapshot.entries,
            )
        }
        val kept = pruneEntries(snapshot.entries)
        val dropped = if (kept.size == snapshot.entries.size) {
            emptyList()
        } else {
            snapshot.entries.subList(0, snapshot.entries.size - kept.size)
        }
        val first = kept.firstOrNull()
        val last = kept.lastOrNull()
        val appendable = snapshot.diskValid && if (snapshot.diskEntryCount > 0) {
            first != null && last != null &&
                first.seq == snapshot.diskFirstSeq && last.seq >= snapshot.diskLastSeq
        } else {
            first == null || first.seq == snapshot.diskLastSeq + 1
        }
        if (appendable) {
            val fresh = kept.filter { it.seq > snapshot.diskLastSeq }
            if (fresh.isEmpty()) return FlushPlan.Skip(dropped)
            val out = StringBuilder()
            var bytes = 0
            for (entry in fresh) {
                out.append(lineOf(entry)).append('\n')
                bytes += lineBytesOf(entry)
            }
            return FlushPlan.Append(
                text = out.toString(),
                expectedDiskBytes = snapshot.diskBytes,
                newEntryCount = fresh.size,
                newFirstSeq = fresh.first().seq,
                newLastSeq = fresh.last().seq,
                appendedBytes = bytes,
                dropped = dropped,
            )
        }
        val body = buildPersistText(kept)
        val bodyBytes = textSize(body)
        val text = if (bodyBytes <= maxBytes) body else ""
        return FlushPlan.Rewrite(
            text = text,
            textBytes = if (text.isEmpty()) 0L else bodyBytes.toLong(),
            snapshotCount = kept.size,
            snapshotFirstSeq = first?.seq ?: 0L,
            snapshotLastSeq = last?.seq ?: 0L,
            snapshotSeqCounter = snapshot.seqCounter,
            dropped = dropped,
        )
    }

    private fun appendText(text: String): Boolean {
        val dir = tracesFile.parentFile ?: return false
        if (!dir.isDirectory && !dir.mkdirs()) return false
        if (!tracesFile.isFile) return false
        return try {
            FileOutputStream(tracesFile, true).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    // Parses the persisted file without touching memory; canonical is true only when
    // the raw bytes equal the canonical header + sanitized event lines for this
    // recorder, so an append keeps the same bytes the next load/export produces.
    private fun readDisk(): DiskRead {
        val exists = try { tracesFile.isFile } catch (_: Throwable) { false }
        val raw: ByteArray? = if (exists) {
            try {
                tracesFile.readBytes()
            } catch (_: Throwable) {
                null
            }
        } else {
            ByteArray(0)
        }
        if (raw == null) return DiskRead(exists, 0, emptyList(), false)
        val rawText = raw.toString(Charsets.UTF_8)
        val lines = if (rawText.isEmpty()) {
            emptyList()
        } else {
            val split = rawText.split('\n')
            if (rawText.endsWith("\n")) split.dropLast(1) else split
        }
        val parsed = ArrayList<Entry>()
        var formatOk = true
        var diskVersionCode: Long? = null
        var sawHeader = false
        for (rawLine in lines) {
            val line = rawLine.removeSuffix("\r").trim()
            if (line.isEmpty()) continue
            val obj = try {
                TraceJson.parseObject(line)
            } catch (_: Throwable) {
                null
            } ?: continue
            if (obj.containsKey("format")) {
                if (obj["format"] != MAGIC && obj["format"] != LEGACY_MAGIC_V1) {
                    formatOk = false
                    break
                }
                sawHeader = true
                diskVersionCode = obj["app_code"] as? Long
                continue
            }
            parseEntry(obj)?.let { parsed.add(it) }
        }
        // A build upgrade rotates the log: events written by another app_code are
        // dropped instead of mixed with the current one, and the next flush rewrites
        // the file because canonical stays false.
        val sameBuild = header == null || !sawHeader || diskVersionCode == header.versionCode.toLong()
        val accepted = if (formatOk && sameBuild) parsed else emptyList()
        val canonical = exists && runCatching {
            val rebuilt = StringBuilder()
            header?.let { rebuilt.append(TraceJson.headerLine(it)).append('\n') }
            for (entry in accepted) {
                rebuilt.append(eventLine(entry.event, entry.state)).append('\n')
            }
            rebuilt.toString().toByteArray(Charsets.UTF_8).contentEquals(raw)
        }.getOrDefault(false)
        return DiskRead(exists, raw.size, accepted, canonical)
    }

    private fun loadDiskNow(expectedEpoch: Long) {
        val disk = readDisk()
        val startVersion = synchronized(lock) {
            if (epoch != expectedEpoch) return
            entriesVersion
        }
        val prepared = prepareLoaded(disk)
        var committed = false
        synchronized(lock) {
            // A clear() while this load was queued invalidates the stale disk read.
            if (epoch != expectedEpoch) return
            if (entriesVersion == startVersion) {
                entries.clear()
                entries.addAll(prepared.entries)
                seqCounter = prepared.seqCounter
                applyLoadedDiskTrackingLocked(disk, prepared.dropped, prepared.loadedCount)
                entriesVersion++
                committed = true
            }
        }
        // Records appended while the disk entries were serialized/pruned outside the
        // lock must survive, so fall back to the merge path instead of replacing.
        if (!committed) mergeLoaded(disk, expectedEpoch)
    }

    // Prepares disk entries + buffered events outside the lock and commits optimistically;
    // a concurrent record/clear/prune bumps entriesVersion or epoch, so the wave is retried
    // instead of losing the newly appended events.
    private fun mergeLoaded(disk: DiskRead, scheduledEpoch: Long) {
        for (attempt in 0 until MERGE_ATTEMPTS) {
            val buffered: List<Entry>
            val version: Long
            synchronized(lock) {
                if (epoch != scheduledEpoch) return
                buffered = entries.toList()
                version = entriesVersion
            }
            val prepared = prepareMerged(disk, buffered)
            var committed = false
            synchronized(lock) {
                if (epoch != scheduledEpoch) return
                if (entriesVersion == version) {
                    entries.clear()
                    entries.addAll(prepared.entries)
                    seqCounter = prepared.seqCounter
                    applyLoadedDiskTrackingLocked(disk, prepared.dropped, prepared.loadedCount)
                    entriesVersion++
                    committed = true
                }
            }
            if (committed) return
        }
    }

    private fun prepareLoaded(disk: DiskRead): PreparedLoad {
        val loaded = ArrayList<Entry>(disk.entries.size)
        var seq = 0L
        for (entry in disk.entries) loaded.add(copyEntry(entry, ++seq))
        val loadedTotal = loaded.size
        val capped = capMaxEvents(loaded)
        val kept = pruneEntries(capped)
        val dropped = capped.size != loadedTotal || kept.size != capped.size
        return PreparedLoad(kept, seq, dropped, loadedCount = kept.size)
    }

    private fun prepareMerged(disk: DiskRead, buffered: List<Entry>): PreparedLoad {
        val combined = ArrayList<Entry>(disk.entries.size + buffered.size)
        var seq = 0L
        for (entry in disk.entries) combined.add(copyEntry(entry, ++seq))
        val loadedCount = combined.size
        for (entry in buffered) combined.add(copyEntry(entry, ++seq))
        val total = combined.size
        val capped = capMaxEvents(combined)
        val kept = pruneEntries(capped)
        val dropped = capped.size != total || kept.size != capped.size
        return PreparedLoad(kept, seq, dropped, loadedCount)
    }

    private fun capMaxEvents(list: List<Entry>): List<Entry> {
        if (list.size <= maxEvents) return list
        return list.subList(list.size - maxEvents, list.size).toList()
    }

    private fun copyEntry(entry: Entry, seq: Long): Entry {
        val copy = Entry(seq, entry.event, entry.state)
        val cached = entry.line
        if (cached != null) {
            copy.lineBytes = entry.lineBytes
            copy.line = cached
        }
        return copy
    }

    private fun applyLoadedDiskTrackingLocked(
        disk: DiskRead,
        dropped: Boolean,
        loadedCount: Int = entries.size,
    ) {
        val first = entries.firstOrNull()
        val loadedSurvives = disk.canonical && !dropped &&
            (loadedCount == 0 || (first != null && first.seq == 1L))
        if (loadedSurvives) {
            diskValid = true
            diskBytes = disk.rawBytes.toLong()
            diskEntryCount = loadedCount
            diskLastSeq = loadedCount.toLong()
            diskFirstSeq = 1L
        } else {
            diskValid = false
            diskFirstSeq = 0L
            diskLastSeq = 0L
            diskEntryCount = 0
            diskBytes = 0L
        }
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
                val rawOrigin = chip["origin"]
                if (rawOrigin != null && rawOrigin !is String) return null
                val origin = ChipOrigin.fromTraceName(rawOrigin as String?).traceName
                val rawScore = chip["score"]
                val score = when (rawScore) {
                    null -> 0L
                    is Long -> if (rawScore < 0L) return null else rawScore
                    else -> return null
                }
                TraceChip(kind, slot.toInt(), label, origin, score)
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
            stripKinds = parseStripKinds(obj["strip_kind"]) ?: return null,
            unknownWord = optionalBoolean(obj, "unknown_word") ?: false,
        )
        var requestId: Long? = null
        var latencyMs: Long? = null
        var outcome: String? = null
        var hostOp: String? = null
        var hostOk: Boolean? = null
        var failed: List<String> = emptyList()
        var decision: String? = null
        var deleteCount: Long? = null
        var stopReason: String? = null
        var cancelReason: String? = null
        var menuOpen: Boolean? = null
        var chipKind: String? = null
        var reason: String? = null
        var origin: String? = null
        var ignoreReason: String? = null
        var compositionLen: Long? = null
        var wordLen: Long? = null
        var skippedReason: String? = null
        var plainRewrite: String? = null
        when (action) {
            TraceAction.RESULT -> {
                val rawRequestId = obj["request_id"] as? Long ?: return null
                val rawLatency = obj["latency_ms"] as? Long ?: return null
                if (rawLatency < 0) return null
                val rawOutcome = obj["outcome"] as? String ?: return null
                if (rawOutcome !in TRACE_OUTCOMES) return null
                requestId = rawRequestId
                latencyMs = rawLatency
                outcome = rawOutcome
                cancelReason = if (rawOutcome != "cancelled") {
                    null
                } else {
                    when (val rawReason = obj["cancel_reason"]) {
                        null -> null
                        is String -> if (rawReason in TRACE_CANCEL_REASONS) rawReason else "other"
                        else -> return null
                    }
                }
            }
            TraceAction.HOST -> {
                val rawOp = obj["op"] as? String ?: return null
                if (rawOp !in TRACE_HOST_OPS) return null
                val rawOk = obj["ok"] as? Boolean ?: return null
                val failedList = ArrayList<String>()
                val failedValue = obj["failed"]
                if (failedValue != null) {
                    val items = failedValue as? List<*> ?: return null
                    for (item in items) {
                        val name = item as? String ?: return null
                        val mapped = if (name in TRACE_HOST_FAILURES) name else "other"
                        if (mapped !in failedList) failedList.add(mapped)
                    }
                }
                val mappedDecision = when (val rawDecision = obj["decision"]) {
                    null -> null
                    is String -> if (rawDecision in TRACE_DECISIONS) rawDecision else "other"
                    else -> return null
                }
                val mappedDelete = when (val rawDelete = obj["delete_count"]) {
                    null -> null
                    is Long -> {
                        if (rawDelete < 0) return null
                        rawDelete
                    }
                    else -> return null
                }
                hostOp = rawOp
                hostOk = rawOk
                failed = failedList
                decision = mappedDecision
                deleteCount = mappedDelete
                ignoreReason = when (val raw = obj["ignore_reason"]) {
                    null -> null
                    is String -> if (raw in TRACE_IGNORE_REASONS) raw else "other"
                    else -> return null
                }
                compositionLen = when (val raw = obj["composition_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
                wordLen = when (val raw = obj["word_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
                skippedReason = when (val raw = obj["skipped_reason"]) {
                    null -> null
                    is String -> if (raw in TRACE_SKIPPED_REASONS) raw else "other"
                    else -> return null
                }
            }
            TraceAction.WORD_MENU -> {
                menuOpen = obj["open"] as? Boolean ?: return null
                reason = when (val raw = obj["reason"]) {
                    null -> null
                    is String -> if (raw in TRACE_MENU_REASONS) raw else "other"
                    else -> return null
                }
                origin = when (val raw = obj["origin"]) {
                    null -> null
                    is String -> if (raw in TRACE_MENU_ORIGINS) raw else "unknown"
                    else -> return null
                }
            }
            TraceAction.CHIP_DROPPED -> {
                reason = when (val raw = obj["reason"]) {
                    is String -> if (raw in TRACE_CHIP_DROPPED_REASONS) raw else "other"
                    else -> return null
                }
                chipKind = when (val raw = obj["kind"]) {
                    null -> null
                    is String -> if (raw in TRACE_CHIP_KINDS) raw else "other"
                    else -> return null
                }
                compositionLen = when (val raw = obj["composition_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
                wordLen = when (val raw = obj["word_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
            }
            TraceAction.STOP -> {
                stopReason = when (val rawReason = obj["reason"]) {
                    null -> "disabled"
                    is String -> sanitizeScalars(rawReason, MAX_FIELD_SCALARS, keepLast = false)
                    else -> return null
                }
            }
            else -> {
                ignoreReason = when (val raw = obj["ignore_reason"]) {
                    null -> null
                    is String -> if (raw in TRACE_IGNORE_REASONS) raw else "other"
                    else -> return null
                }
                compositionLen = when (val raw = obj["composition_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
                wordLen = when (val raw = obj["word_len"]) {
                    null -> null
                    is Long -> if (raw < 0L) return null else raw
                    else -> return null
                }
                plainRewrite = when (val raw = obj["plain_rewrite"]) {
                    null -> null
                    is String -> if (raw in TRACE_PLAIN_REWRITES) raw else "failed_other"
                    else -> return null
                }
            }
        }
        val event = TraceEvent(
            tMs = tMs,
            action = action,
            char = rawChar?.let { sanitizeScalars(it, MAX_CHAR_SCALARS, keepLast = false) },
            kind = if (action == TraceAction.CHIP_DROPPED) {
                chipKind
            } else {
                rawKind?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) }
            },
            slot = rawSlot,
            label = rawLabel?.let { sanitizeScalars(it, MAX_FIELD_SCALARS, keepLast = false) },
            requestId = requestId,
            latencyMs = latencyMs,
            outcome = outcome,
            op = hostOp,
            hostOk = hostOk,
            failed = failed,
            decision = decision,
            deleteCount = deleteCount,
            stopReason = stopReason,
            cancelReason = cancelReason,
            menuOpen = menuOpen,
            reason = reason,
            origin = origin,
            ignoreReason = ignoreReason,
            compositionLen = compositionLen,
            wordLen = wordLen,
            skippedReason = skippedReason,
            plainRewrite = plainRewrite,
        )
        Entry(0L, event, sanitizeState(rawState))
    } catch (_: Throwable) {
        null
    }

    // Absent returns an empty list; a wrong shape (non-list or non-string item) rejects
    // the entry like the other closed columns; unknown tokens collapse to OTHER.
    private fun parseStripKinds(value: Any?): List<String>? {
        if (value == null) return emptyList()
        val items = value as? List<*> ?: return null
        val out = ArrayList<String>(minOf(items.size, TraceRecorder.MAX_STRIP_KINDS))
        for (item in items) {
            val name = item as? String ?: return null
            if (out.size >= TraceRecorder.MAX_STRIP_KINDS) break
            out.add(if (name in TraceRecorder.TRACE_STRIP_KINDS) name else "OTHER")
        }
        return out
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
        const val MAGIC = "bloodboard-traces-v2"
        const val LEGACY_MAGIC_V1 = "bloodboard-traces-v1"
        const val ROOT_DIR = "teclado_blood"
        const val TRACES_DIR = "traces"
        const val FILE_NAME = "traces.jsonl"
        const val DEFAULT_MAX_EVENTS = 20_000
        const val DEFAULT_MAX_BYTES = 8 * 1024 * 1024
        private const val MERGE_ATTEMPTS = 16
        const val MAX_BEFORE_SCALARS = 256
        const val MAX_AFTER_SCALARS = 64
        const val MAX_FIELD_SCALARS = 64
        const val MAX_CHIPS = 8
        const val MAX_CHAR_SCALARS = 8
        const val MAX_HEADER_SCALARS = 120
        val TRACE_OUTCOMES = setOf("ok", "stale", "error", "cancelled")
        val TRACE_HOST_OPS = setOf("chip_apply", "sync_composition", "reset_composition")
        val TRACE_HOST_FAILURES = setOf(
            "finish_composing",
            "delete_surrounding",
            "commit_text",
            "set_composing",
            "set_composing_region",
        )
        val TRACE_DECISIONS = setOf("Replace", "Insert", "Ignore")
        const val MAX_STRIP_KINDS = 3
        val TRACE_STRIP_KINDS = setOf(
            "EMPTY",
            "UNKNOWN",
            "ADD",
            "NEXT_WORD",
            "CORRECTION",
            "SPLIT",
            "PREFIX",
            "OTHER",
        )
        val TRACE_CANCEL_REASONS = setOf(
            "newer_request",
            "composition_changed",
            "field_changed",
            "mode_changed",
            "selection",
            "close",
            "other",
        )
        val TRACE_MENU_REASONS = setOf(
            "strip_tap",
            "confirmed_tap",
            "dismiss",
            "outside",
            "strip_change",
            "field_end",
            "popup_blocked",
            "other",
        )
        val TRACE_MENU_ORIGINS = setOf("strip", "confirmed", "unknown")
        val TRACE_IGNORE_REASONS = setOf(
            "selection",
            "mid_word",
            "cursor_not_word_end",
            "previous_mismatch",
            "prefix_not_extending",
            "stale_composition",
            "composition_partial",
            "host_rejected",
            "not_current",
            "applying",
            "other",
        )
        val TRACE_CHIP_DROPPED_REASONS = setOf(
            "not_current",
            "applying",
            "tap_blocked_notice",
            "popup_blocked",
            "other",
        )
        val TRACE_SKIPPED_REASONS = setOf(
            "host_uncertain",
            "host_unverified",
            "empty_composition",
            "other",
        )
        val TRACE_PLAIN_REWRITES = setOf(
            "ok",
            "failed_not_confirmed",
            "failed_not_allowed",
            "failed_composition",
            "failed_selection",
            "failed_host_uncertain",
            "failed_caret",
            "failed_unverified",
            "failed_word_end",
            "failed_no_window",
            "failed_mismatch",
            "failed_finish",
            "failed_delete",
            "failed_commit",
            "failed_other",
        )
        val TRACE_CHIP_KINDS = setOf(
            "CORRECTION",
            "SPLIT",
            "PREFIX",
            "NEXT_WORD",
            "ADD_WORD",
            "other",
        )
    }
}

// Runs for every field of every event on the main thread: a state already clean and
// within the caps is returned as the same instance instead of rebuilding every list.
private fun sanitizeState(state: TraceState): TraceState {
    val textBefore = sanitizeScalars(state.textBefore, TraceRecorder.MAX_BEFORE_SCALARS, keepLast = true)
    val textAfter = sanitizeScalars(state.textAfter, TraceRecorder.MAX_AFTER_SCALARS, keepLast = false)
    val word = sanitizeScalars(state.word, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val composition = sanitizeScalars(state.composition, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val prev1 = sanitizeScalars(state.prev1, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val prev2 = sanitizeScalars(state.prev2, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val request = sanitizeScalars(state.request, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val chips = sanitizeChips(state.chips)
    val pack = sanitizeScalars(state.pack, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    val engine = sanitizeScalars(state.engine, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
    // Closed tokens only: anything outside the strip enum collapses to OTHER.
    val stripKinds = sanitizeStripKinds(state.stripKinds)
    if (textBefore === state.textBefore && textAfter === state.textAfter &&
        word === state.word && composition === state.composition &&
        prev1 === state.prev1 && prev2 === state.prev2 && request === state.request &&
        chips === state.chips && pack === state.pack && engine === state.engine &&
        stripKinds === state.stripKinds
    ) {
        return state
    }
    return TraceState(
        textBefore = textBefore,
        textAfter = textAfter,
        word = word,
        composition = composition,
        prev1 = prev1,
        prev2 = prev2,
        request = request,
        chips = chips,
        pack = pack,
        engine = engine,
        autocorrect = state.autocorrect,
        suggestions = state.suggestions,
        stripKinds = stripKinds,
        unknownWord = state.unknownWord,
    )
}

// Keeps the caps, scalar sanitization and closed-token rules of the state chips while
// reusing the original list (and chips) when nothing needed rewriting.
private fun sanitizeChips(chips: List<TraceChip>): List<TraceChip> {
    val count = minOf(chips.size, TraceRecorder.MAX_CHIPS)
    var changed = count != chips.size
    var out: ArrayList<TraceChip>? = null
    for (index in 0 until count) {
        val chip = chips[index]
        val kind = sanitizeScalars(chip.kind, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
        val label = sanitizeScalars(chip.label, TraceRecorder.MAX_FIELD_SCALARS, keepLast = false)
        // The origin is a closed token: anything unexpected collapses to unknown.
        val origin = ChipOrigin.fromTraceName(chip.origin).traceName
        val score = chip.score.coerceAtLeast(0L)
        if (kind === chip.kind && label === chip.label && origin === chip.origin && score == chip.score) {
            out?.add(chip)
        } else {
            changed = true
            if (out == null) {
                out = ArrayList(count)
                for (prior in 0 until index) out.add(chips[prior])
            }
            out.add(TraceChip(kind, chip.slot, label, origin, score))
        }
    }
    if (!changed) return chips
    return out ?: ArrayList(chips.subList(0, count))
}

private fun sanitizeStripKinds(kinds: List<String>): List<String> {
    val count = minOf(kinds.size, TraceRecorder.MAX_STRIP_KINDS)
    var changed = count != kinds.size
    var out: ArrayList<String>? = null
    for (index in 0 until count) {
        val raw = kinds[index]
        val token = if (raw in TraceRecorder.TRACE_STRIP_KINDS) raw else "OTHER"
        if (token === raw) {
            out?.add(raw)
        } else {
            changed = true
            if (out == null) {
                out = ArrayList(count)
                for (prior in 0 until index) out.add(kinds[prior])
            }
            out.add(token)
        }
    }
    if (!changed) return kinds
    return out ?: ArrayList(kinds.subList(0, count))
}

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
// surrogates with U+FFFD so the result is always valid UTF-8. Clean values within
// the cap return the same instance: this runs for every field of every event on the
// main thread, so building a boxed scalar list there would allocate per code point.
internal fun sanitizeScalars(value: String, maxScalars: Int, keepLast: Boolean): String {
    val length = value.length
    var scalars = 0
    var dirty = false
    var index = 0
    while (index < length) {
        val codePoint = value.codePointAt(index)
        index += Character.charCount(codePoint)
        if (codePoint in 0xD800..0xDFFF) dirty = true
        scalars++
    }
    if (!dirty && scalars <= maxScalars) return value
    val skip = if (keepLast && scalars > maxScalars) scalars - maxScalars else 0
    val end = minOf(scalars, skip + maxScalars)
    val out = StringBuilder(minOf(length, end - skip) + 1)
    index = 0
    var scalar = 0
    while (index < length && scalar < end) {
        val codePoint = value.codePointAt(index)
        index += Character.charCount(codePoint)
        if (scalar >= skip) {
            out.appendCodePoint(if (codePoint in 0xD800..0xDFFF) 0xFFFD else codePoint)
        }
        scalar++
    }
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

    fun eventLine(event: TraceEvent, state: TraceState): String = when (event.action) {
        TraceAction.STOP -> stopLine(event)
        TraceAction.RESULT -> resultLine(event, state)
        TraceAction.HOST -> hostLine(event, state)
        TraceAction.WORD_MENU -> menuLine(event)
        TraceAction.CHIP_DROPPED -> chipDroppedLine(event)
        else -> stateLine(event, state)
    }

    // WORD_MENU and CHIP_DROPPED are read-free diagnostics: no state and no text.
    private fun menuLine(event: TraceEvent): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"WORD_MENU\"")
        out.append(",\"open\":").append(event.menuOpen ?: false)
        event.reason?.let { out.append(",\"reason\":").append(quote(it)) }
        event.origin?.let { out.append(",\"origin\":").append(quote(it)) }
        out.append('}')
        return out.toString()
    }

    private fun chipDroppedLine(event: TraceEvent): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"CHIP_DROPPED\"")
        event.kind?.let { out.append(",\"kind\":").append(quote(it)) }
        event.slot?.let { out.append(",\"slot\":").append(it) }
        out.append(",\"reason\":").append(quote(event.reason ?: "other"))
        event.compositionLen?.let { out.append(",\"composition_len\":").append(it) }
        event.wordLen?.let { out.append(",\"word_len\":").append(it) }
        out.append('}')
        return out.toString()
    }

    // STOP is a delimiter only: no state, no snapshot, no text of any kind.
    private fun stopLine(event: TraceEvent): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"STOP\"")
        out.append(",\"reason\":").append(quote(event.stopReason ?: "disabled"))
        out.append('}')
        return out.toString()
    }

    private fun resultLine(event: TraceEvent, state: TraceState): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"RESULT\"")
        out.append(",\"request\":").append(quote(state.request))
        out.append(",\"request_id\":").append(event.requestId ?: 0L)
        out.append(",\"latency_ms\":").append(event.latencyMs ?: 0L)
        out.append(",\"outcome\":").append(quote(event.outcome ?: "error"))
        out.append(",\"word\":").append(quote(state.word))
        out.append(",\"composition\":").append(quote(state.composition))
        out.append(",\"chips\":").append(chipsJson(state.chips))
        out.append(",\"before\":").append(quote(state.textBefore))
        out.append(",\"after\":").append(quote(state.textAfter))
        out.append(",\"prev1\":").append(quote(state.prev1))
        out.append(",\"prev2\":").append(quote(state.prev2))
        out.append(",\"pack\":").append(quote(state.pack))
        out.append(",\"engine\":").append(quote(state.engine))
        out.append(",\"autocorrect\":").append(state.autocorrect)
        out.append(",\"suggestions\":").append(state.suggestions)
        event.cancelReason?.let { out.append(",\"cancel_reason\":").append(quote(it)) }
        appendStrip(out, state)
        out.append('}')
        return out.toString()
    }

    private fun hostLine(event: TraceEvent, state: TraceState): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"HOST\"")
        out.append(",\"op\":").append(quote(event.op ?: "chip_apply"))
        out.append(",\"ok\":").append(event.hostOk ?: true)
        out.append(",\"failed\":[")
        event.failed.forEachIndexed { index, name ->
            if (index > 0) out.append(',')
            out.append(quote(name))
        }
        out.append(']')
        event.decision?.let { out.append(",\"decision\":").append(quote(it)) }
        event.deleteCount?.let { out.append(",\"delete_count\":").append(it) }
        event.ignoreReason?.let { out.append(",\"ignore_reason\":").append(quote(it)) }
        event.compositionLen?.let { out.append(",\"composition_len\":").append(it) }
        event.wordLen?.let { out.append(",\"word_len\":").append(it) }
        event.skippedReason?.let { out.append(",\"skipped_reason\":").append(quote(it)) }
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
        out.append(",\"chips\":").append(chipsJson(state.chips))
        appendStrip(out, state)
        out.append('}')
        return out.toString()
    }

    private fun stateLine(event: TraceEvent, state: TraceState): String {
        val out = StringBuilder()
        out.append("{\"t\":").append(event.tMs)
        out.append(",\"action\":\"").append(event.action.name).append('"')
        event.char?.let { out.append(",\"char\":").append(quote(it)) }
        event.kind?.let { out.append(",\"kind\":").append(quote(it)) }
        event.slot?.let { out.append(",\"slot\":").append(it) }
        event.label?.let { out.append(",\"label\":").append(quote(it)) }
        event.ignoreReason?.let { out.append(",\"ignore_reason\":").append(quote(it)) }
        event.compositionLen?.let { out.append(",\"composition_len\":").append(it) }
        event.wordLen?.let { out.append(",\"word_len\":").append(it) }
        event.plainRewrite?.let { out.append(",\"plain_rewrite\":").append(quote(it)) }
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
        out.append(",\"chips\":").append(chipsJson(state.chips))
        appendStrip(out, state)
        out.append('}')
        return out.toString()
    }

    // Additive fields stay absent unless the caller filled the strip snapshot, so
    // older fixtures keep their exact line shape.
    private fun appendStrip(out: StringBuilder, state: TraceState) {
        if (state.stripKinds.isEmpty() && !state.unknownWord) return
        out.append(",\"strip_kind\":[")
        state.stripKinds.forEachIndexed { index, kind ->
            if (index > 0) out.append(',')
            out.append(quote(kind))
        }
        out.append(']')
        out.append(",\"unknown_word\":").append(state.unknownWord)
    }

    private fun chipsJson(chips: List<TraceChip>): String {
        val out = StringBuilder("[")
        chips.forEachIndexed { index, chip ->
            if (index > 0) out.append(',')
            out.append("{\"kind\":").append(quote(chip.kind))
            out.append(",\"slot\":").append(chip.slot)
            out.append(",\"label\":").append(quote(chip.label))
            out.append(",\"origin\":").append(quote(chip.origin))
            if (chip.score > 0L) out.append(",\"score\":").append(chip.score)
            out.append('}')
        }
        out.append(']')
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

// Test seam mirroring the default event serializer used by TraceRecorder.
internal fun traceEventLine(event: TraceEvent, state: TraceState): String =
    TraceJson.eventLine(event, state)

private fun utf8Size(text: String): Int = text.toByteArray(Charsets.UTF_8).size
