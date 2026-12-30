package primigenum.blood.keyboard

// Pure-JVM learning persistence (TSV v2) kept separate from the user dictionary.
// Rows are (prev2, prev1, next, count, lastSeenEpochDay); an empty prev2 is a
// bigram. The stored count is the weight as of lastSeenEpochDay; decay is derived
// from that pair whenever a row is read, ranked, replayed or recorded, so reopening
// on a later day never compounds decay. The parser also reads legacy v1 rows,
// dating them with the supplied nowEpochDay, while the writer always emits v2.
// No Android imports.

import java.io.File
import java.util.Locale

data class LearningEntry(
    val prev2: String,
    val prev1: String,
    val next: String,
    val count: Int,
    val lastSeenEpochDay: Long,
)

object LearningStore {
    const val FILE_NAME = "learning.tsv"
    const val HEADER = "blood-learning-v2"
    const val LEGACY_HEADER_V1 = "blood-learning-v1"
    const val MAX_ROWS = 4000
    const val MAX_COUNT = 1_000_000
    const val RETENTION_DAYS = 90L

    // Each complete HALF_LIFE_DAYS block halves the weight with integer floor (unsigned
    // shift) and partial blocks do not decay, so the arithmetic stays deterministic.
    const val HALF_LIFE_DAYS = 30L

    // Worst-case serialized size: header plus MAX_ROWS rows of three words capped at
    // 128 UTF-8 bytes each (UserLexiconStore.MAX_WORD_BYTES), two tabs, count (7
    // digits), tab, lastSeenEpochDay (19 digits) and newline.
    const val MAX_FILE_BYTES = 18 + MAX_ROWS * (3 * 128 + 2 + 7 + 1 + 19 + 1)
    private const val MILLIS_PER_DAY = 86_400_000L

    // UTC day index; the clock is injectable so tests stay deterministic.
    fun currentEpochDay(clockMs: Long = System.currentTimeMillis()): Long =
        Math.floorDiv(clockMs, MILLIS_PER_DAY)

    // Weight decayed to todayEpochDay: every complete 30-day block halves the count
    // rounded down; partial blocks and future days keep the stored count. Returns 0
    // when the row has decayed to nothing and should be dropped.
    fun effectiveCount(count: Int, lastSeenEpochDay: Long, todayEpochDay: Long): Int {
        if (count <= 0) return 0
        val age = todayEpochDay - lastSeenEpochDay
        if (age <= 0L) return count
        val blocks = age / HALF_LIFE_DAYS
        if (blocks >= 31L) return 0
        return count ushr blocks.toInt()
    }

    // Strict token rule for new learning rows: same pack token rule as the user
    // lexicon (internal hyphens, and internal apostrophes where the pack allows them).
    fun isLearnableWord(word: String, rules: PackRules? = null): Boolean =
        UserLexiconStore.isValidWord(word, rules)

    // Tolerant read of stored rows: Unicode letters and apostrophes joined by internal
    // hyphens, independent of the pack rules, so rows written under other rules survive.
    fun isStoredToken(word: String): Boolean {
        if (!UserLexiconStore.isStorableWord(word)) return false
        var index = 0
        var previousWasWord = false
        while (index < word.length) {
            val codePoint = word.codePointAt(index)
            val step = Character.charCount(codePoint)
            if (codePoint == PackRules.HYPHEN.code) {
                if (!previousWasWord || index + step >= word.length) return false
                if (!isStoredWordCodePoint(word.codePointAt(index + step))) return false
                previousWasWord = false
            } else if (isStoredWordCodePoint(codePoint)) {
                previousWasWord = true
            } else {
                return false
            }
            index += step
        }
        return previousWasWord
    }

    private fun isStoredWordCodePoint(codePoint: Int): Boolean =
        Character.isLetter(codePoint) || codePoint == '\''.code || codePoint == '\u2019'.code

    fun isBlocked(
        prev2: String,
        prev1: String,
        next: String,
        blockedWords: Set<String>,
    ): Boolean = isBlockedRow(prev2, prev1, next, blockedSet(blockedWords))

    fun fileFor(filesDir: File, packId: String): File? =
        userDataFile(filesDir, packId, FILE_NAME)

    // With [rules] every row must also be a valid token for that pack (imports); without
    // it only the tolerant stored-token check applies so existing files still load.
    fun parse(
        text: String,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
        rules: PackRules? = null,
    ): List<LearningEntry> {
        val lines = text.split('\n')
        if (lines.isEmpty()) return emptyList()
        val legacy = when (lines[0]) {
            HEADER -> false
            LEGACY_HEADER_V1 -> true
            else -> return emptyList()
        }
        val parsed = ArrayList<LearningEntry>(lines.size)
        for (line in lines.drop(1)) {
            val entry = parseLine(line, nowEpochDay, legacy) ?: continue
            if (rules != null && !matchesRules(entry, rules)) continue
            parsed.add(entry)
        }
        return canonical(parsed, nowEpochDay, blockedSet(blockedWords))
    }

    private fun matchesRules(entry: LearningEntry, rules: PackRules): Boolean =
        (entry.prev2.isEmpty() || rules.isValidToken(entry.prev2)) &&
            rules.isValidToken(entry.prev1) &&
            rules.isValidToken(entry.next)

    fun format(entries: List<LearningEntry>): String {
        val builder = StringBuilder()
        builder.append(HEADER).append('\n')
        for (entry in canonical(entries)) {
            builder.append(entry.prev2).append('\t')
                .append(entry.prev1).append('\t')
                .append(entry.next).append('\t')
                .append(entry.count).append('\t')
                .append(entry.lastSeenEpochDay).append('\n')
        }
        return builder.toString()
    }

    fun record(
        entries: List<LearningEntry>,
        prev2: String,
        prev1: String,
        next: String,
        delta: Int,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
        rules: PackRules? = null,
    ): List<LearningEntry> {
        val blocked = blockedSet(blockedWords)
        val base = canonical(entries, nowEpochDay, blocked)
        if (delta !in 1..MAX_COUNT) return base
        if (!isLearnableWord(next, rules)) return base
        if (!isLearnableWord(prev1, rules)) return base
        if (prev2.isNotEmpty() && !isLearnableWord(prev2, rules)) return base
        if (isBlockedRow(prev2, prev1, next, blocked)) return base
        val key = keyOf(prev2, prev1, next)
        val index = base.indexOfFirst { keyOf(it.prev2, it.prev1, it.next) == key }
        val updated = if (index >= 0) {
            val existing = base[index]
            // Stored weight is as of its lastSeenEpochDay; decay it to today before adding.
            val decayed = effectiveCount(existing.count, existing.lastSeenEpochDay, nowEpochDay)
            val total = (decayed.toLong() + delta.toLong())
                .coerceAtMost(MAX_COUNT.toLong())
                .toInt()
            base.toMutableList().also {
                it[index] = existing.copy(count = total, lastSeenEpochDay = nowEpochDay)
            }
        } else {
            base + LearningEntry(prev2, prev1, next, delta, nowEpochDay)
        }
        return canonical(updated, nowEpochDay, blocked)
    }

    // Conservative negative signal for an undone chip: subtracts delta from the row's
    // weight decayed to nowEpochDay. A row whose weight reaches zero is removed and
    // the table is pruned like any other write.
    fun penalize(
        entries: List<LearningEntry>,
        prev2: String,
        prev1: String,
        next: String,
        delta: Int,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> {
        val blocked = blockedSet(blockedWords)
        val base = canonical(entries, nowEpochDay, blocked)
        if (delta !in 1..MAX_COUNT) return base
        val key = keyOf(prev2, prev1, next)
        val index = base.indexOfFirst { keyOf(it.prev2, it.prev1, it.next) == key }
        if (index < 0) return base
        val existing = base[index]
        val remaining = effectiveCount(existing.count, existing.lastSeenEpochDay, nowEpochDay) - delta
        val updated = if (remaining <= 0) {
            base.filterIndexed { position, _ -> position != index }
        } else {
            base.toMutableList().also {
                it[index] = existing.copy(count = remaining, lastSeenEpochDay = nowEpochDay)
            }
        }
        return canonical(updated, nowEpochDay, blocked)
    }

    // Rows for engine replay carrying their effective weight as of todayEpochDay.
    // Rows decayed to zero are already dropped, so every count is in 1..MAX_COUNT.
    fun entriesForReplay(
        entries: List<LearningEntry>,
        todayEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> =
        canonical(entries, todayEpochDay, blockedSet(blockedWords)).map {
            it.copy(count = effectiveCount(it.count, it.lastSeenEpochDay, todayEpochDay))
        }

    // Public pure entry points for import/transfer; same validity, expiry,
    // blocklist, duplicate (count sum cap + max lastSeen) and pruning policy as
    // load and record, with current rows first so their surface forms win.
    fun normalize(
        entries: List<LearningEntry>,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> = canonical(entries, nowEpochDay, blockedSet(blockedWords))

    fun mergeEntries(
        current: List<LearningEntry>,
        incoming: List<LearningEntry>,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> =
        canonical(current + incoming, nowEpochDay, blockedSet(blockedWords))

    fun removeWord(entries: List<LearningEntry>, word: String): List<LearningEntry> {
        val base = canonical(entries)
        if (word.isEmpty()) return base
        val key = word.lowercase(Locale.ROOT)
        return base.filter {
            it.prev2.lowercase(Locale.ROOT) != key &&
                it.prev1.lowercase(Locale.ROOT) != key &&
                it.next.lowercase(Locale.ROOT) != key
        }
    }

    fun uniqueWords(entries: List<LearningEntry>): List<String> {
        val seen = LinkedHashMap<String, String>()
        for (entry in entries) {
            for (candidate in listOf(entry.next, entry.prev1, entry.prev2)) {
                if (candidate.isEmpty()) continue
                seen.putIfAbsent(candidate.lowercase(Locale.ROOT), candidate)
            }
        }
        return seen.entries
            .sortedWith(compareBy({ it.key }, { it.value }))
            .map { it.value }
    }

    fun load(
        filesDir: File,
        packId: String,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> = LearningFileGate.withLock {
        val file = fileFor(filesDir, packId) ?: return@withLock emptyList()
        try {
            if (!file.isFile) {
                emptyList()
            } else {
                parse(file.readText(Charsets.UTF_8), nowEpochDay, blockedWords)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // Clearing learning is saving an empty list; the lexicon file is never touched.
    // With nowEpochDay the table is compacted like a load: expired rows, rows decayed
    // to zero and over-limit rows are dropped before writing. Without it the write is
    // a structural normalization only, which keeps export/import clock-independent.
    // Identical stored bytes skip the rewrite, so no temp file or rename happens.
    fun save(
        filesDir: File,
        packId: String,
        entries: List<LearningEntry>,
        nowEpochDay: Long? = null,
    ): Boolean = LearningFileGate.withLock {
        val file = fileFor(filesDir, packId) ?: return@withLock false
        val text = format(canonical(entries, nowEpochDay))
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (file.isFile) {
            val current = try {
                file.readBytes()
            } catch (e: Exception) {
                null
            }
            if (current != null && current.contentEquals(bytes)) return@withLock true
        }
        writeAtomically(file, text)
    }

    private data class RowKey(val prev2: String, val prev1: String, val next: String)

    private fun keyOf(prev2: String, prev1: String, next: String): RowKey =
        RowKey(
            prev2.lowercase(Locale.ROOT),
            prev1.lowercase(Locale.ROOT),
            next.lowercase(Locale.ROOT),
        )

    private fun blockedSet(words: Set<String>): Set<String> {
        if (words.isEmpty()) return emptySet()
        val result = HashSet<String>(words.size)
        for (word in words) {
            val key = word.lowercase(Locale.ROOT)
            if (key.isNotEmpty()) result.add(key)
        }
        return result
    }

    private fun isBlockedRow(
        prev2: String,
        prev1: String,
        next: String,
        blocked: Set<String>,
    ): Boolean {
        if (blocked.isEmpty()) return false
        return prev2.lowercase(Locale.ROOT) in blocked ||
            prev1.lowercase(Locale.ROOT) in blocked ||
            next.lowercase(Locale.ROOT) in blocked
    }

    private fun isValidEntry(entry: LearningEntry): Boolean =
        (entry.prev2.isEmpty() || isStoredToken(entry.prev2)) &&
            isStoredToken(entry.prev1) &&
            isStoredToken(entry.next) &&
            entry.count in 1..MAX_COUNT &&
            entry.lastSeenEpochDay >= 0L

    // 90 days old is still retained (if its decayed weight survives); 91 days old is
    // dropped. Future dates are kept.
    private fun isFresh(entry: LearningEntry, nowEpochDay: Long): Boolean =
        nowEpochDay - entry.lastSeenEpochDay <= RETENTION_DAYS

    private fun merge(merged: LinkedHashMap<RowKey, LearningEntry>, entry: LearningEntry) {
        val key = keyOf(entry.prev2, entry.prev1, entry.next)
        val existing = merged[key]
        if (existing == null) {
            merged[key] = entry
        } else {
            // Decay the older row to the newer day before summing so duplicates never
            // carry stale weight past one another; the newest day always contributes
            // its full stored count, so the sum stays >= 1.
            val day = maxOf(existing.lastSeenEpochDay, entry.lastSeenEpochDay)
            val left = effectiveCount(existing.count, existing.lastSeenEpochDay, day)
            val right = effectiveCount(entry.count, entry.lastSeenEpochDay, day)
            val total = (left.toLong() + right.toLong())
                .coerceAtMost(MAX_COUNT.toLong())
                .toInt()
            merged[key] = existing.copy(count = total, lastSeenEpochDay = day)
        }
    }

    private fun parseLine(line: String, nowEpochDay: Long, legacy: Boolean): LearningEntry? {
        if (line.isEmpty()) return null
        if (legacy) {
            if (line.count { it == '\t' } != 3) return null
            val parts = line.split('\t')
            if (parts.size != 4) return null
            val count = parseDigitInt(parts[3]) ?: return null
            val entry = LearningEntry(parts[0], parts[1], parts[2], count, nowEpochDay)
            return if (isValidEntry(entry)) entry else null
        }
        if (line.count { it == '\t' } != 4) return null
        val parts = line.split('\t')
        if (parts.size != 5) return null
        val count = parseDigitInt(parts[3]) ?: return null
        val lastSeen = parseDigitLong(parts[4]) ?: return null
        val entry = LearningEntry(parts[0], parts[1], parts[2], count, lastSeen)
        return if (isValidEntry(entry)) entry else null
    }

    private fun parseDigitInt(text: String): Int? {
        if (text.isEmpty() || text.any { it < '0' || it > '9' }) return null
        return text.toIntOrNull()
    }

    private fun parseDigitLong(text: String): Long? {
        if (text.isEmpty() || text.any { it < '0' || it > '9' }) return null
        return text.toLongOrNull()
    }

    private fun canonical(
        entries: List<LearningEntry>,
        nowEpochDay: Long? = null,
        blocked: Set<String> = emptySet(),
    ): List<LearningEntry> {
        val merged = LinkedHashMap<RowKey, LearningEntry>()
        for (entry in entries) {
            if (!isValidEntry(entry)) continue
            if (nowEpochDay != null && !isFresh(entry, nowEpochDay)) continue
            if (isBlockedRow(entry.prev2, entry.prev1, entry.next, blocked)) continue
            merge(merged, entry)
        }
        return prune(merged.values.toList(), nowEpochDay)
    }

    private fun outputOrder(): Comparator<LearningEntry> =
        compareBy<LearningEntry> { it.prev2.lowercase(Locale.ROOT) }
            .thenBy { it.prev1.lowercase(Locale.ROOT) }
            .thenBy { it.next.lowercase(Locale.ROOT) }

    private fun utility(entry: LearningEntry, nowEpochDay: Long?): Int =
        if (nowEpochDay == null) {
            entry.count
        } else {
            effectiveCount(entry.count, entry.lastSeenEpochDay, nowEpochDay)
        }

    // Drop rows decayed to zero (only with a reference day), keep the highest effective
    // weight, then the most recently seen rows, then the smallest key, capped at MAX_ROWS.
    private fun prune(entries: List<LearningEntry>, nowEpochDay: Long?): List<LearningEntry> {
        val usable = if (nowEpochDay == null) {
            entries
        } else {
            entries.filter { effectiveCount(it.count, it.lastSeenEpochDay, nowEpochDay) > 0 }
        }
        val kept = if (usable.size <= MAX_ROWS) {
            usable
        } else {
            usable.sortedWith(
                compareByDescending<LearningEntry> { utility(it, nowEpochDay) }
                    .thenByDescending { it.lastSeenEpochDay }
                    .then(outputOrder()),
            ).take(MAX_ROWS)
        }
        return kept.sortedWith(outputOrder())
    }
}
