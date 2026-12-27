package primigenum.blood.keyboard

// Pure-JVM learning persistence (TSV v2) kept separate from the user dictionary.
// Rows are (prev2, prev1, next, count, lastSeenEpochDay); an empty prev2 is a
// bigram. The parser also reads legacy v1 rows, dating them with the supplied
// nowEpochDay, while the writer always emits v2. No Android imports.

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
    private const val MILLIS_PER_DAY = 86_400_000L

    // UTC day index; the clock is injectable so tests stay deterministic.
    fun currentEpochDay(clockMs: Long = System.currentTimeMillis()): Long =
        Math.floorDiv(clockMs, MILLIS_PER_DAY)

    // Stricter than UserLexiconStore.isValidWord: learning only keeps pure letter
    // tokens so numbers, symbols, emoji and control characters never enter rows.
    fun isLearnableWord(word: String): Boolean {
        if (!UserLexiconStore.isValidWord(word)) return false
        var index = 0
        while (index < word.length) {
            val codePoint = word.codePointAt(index)
            if (!Character.isLetter(codePoint)) return false
            index += Character.charCount(codePoint)
        }
        return true
    }

    fun isBlocked(
        prev2: String,
        prev1: String,
        next: String,
        blockedWords: Set<String>,
    ): Boolean = isBlockedRow(prev2, prev1, next, blockedSet(blockedWords))

    fun fileFor(filesDir: File, packId: String): File? =
        userDataFile(filesDir, packId, FILE_NAME)

    fun parse(
        text: String,
        nowEpochDay: Long = currentEpochDay(),
        blockedWords: Set<String> = emptySet(),
    ): List<LearningEntry> {
        val lines = text.split('\n')
        if (lines.isEmpty()) return emptyList()
        val legacy = when (lines[0]) {
            HEADER -> false
            LEGACY_HEADER_V1 -> true
            else -> return emptyList()
        }
        val blocked = blockedSet(blockedWords)
        val merged = LinkedHashMap<RowKey, LearningEntry>()
        for (line in lines.drop(1)) {
            val entry = parseLine(line, nowEpochDay, legacy) ?: continue
            if (!isFresh(entry, nowEpochDay)) continue
            if (isBlockedRow(entry.prev2, entry.prev1, entry.next, blocked)) continue
            merge(merged, entry)
        }
        return prune(merged.values.toList())
    }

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
    ): List<LearningEntry> {
        val blocked = blockedSet(blockedWords)
        val base = canonical(entries, nowEpochDay, blocked)
        if (delta !in 1..MAX_COUNT) return base
        if (!isLearnableWord(next)) return base
        if (!isLearnableWord(prev1)) return base
        if (prev2.isNotEmpty() && !isLearnableWord(prev2)) return base
        if (isBlockedRow(prev2, prev1, next, blocked)) return base
        val key = keyOf(prev2, prev1, next)
        val index = base.indexOfFirst { keyOf(it.prev2, it.prev1, it.next) == key }
        val updated = if (index >= 0) {
            val existing = base[index]
            val total = (existing.count.toLong() + delta.toLong())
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
    ): List<LearningEntry> {
        val file = fileFor(filesDir, packId) ?: return emptyList()
        return try {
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
    fun save(filesDir: File, packId: String, entries: List<LearningEntry>): Boolean {
        val file = fileFor(filesDir, packId) ?: return false
        return writeAtomically(file, format(entries))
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
        (entry.prev2.isEmpty() || isLearnableWord(entry.prev2)) &&
            isLearnableWord(entry.prev1) &&
            isLearnableWord(entry.next) &&
            entry.count in 1..MAX_COUNT &&
            entry.lastSeenEpochDay >= 0L

    // 90 days old is kept; 91 days old is dropped. Future dates are kept.
    private fun isFresh(entry: LearningEntry, nowEpochDay: Long): Boolean =
        nowEpochDay - entry.lastSeenEpochDay <= RETENTION_DAYS

    private fun merge(merged: LinkedHashMap<RowKey, LearningEntry>, entry: LearningEntry) {
        val key = keyOf(entry.prev2, entry.prev1, entry.next)
        val existing = merged[key]
        if (existing == null) {
            merged[key] = entry
        } else {
            val total = (existing.count.toLong() + entry.count.toLong())
                .coerceAtMost(MAX_COUNT.toLong())
                .toInt()
            merged[key] = existing.copy(
                count = total,
                lastSeenEpochDay = maxOf(existing.lastSeenEpochDay, entry.lastSeenEpochDay),
            )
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
        return prune(merged.values.toList())
    }

    private fun outputOrder(): Comparator<LearningEntry> =
        compareBy<LearningEntry> { it.prev2.lowercase(Locale.ROOT) }
            .thenBy { it.prev1.lowercase(Locale.ROOT) }
            .thenBy { it.next.lowercase(Locale.ROOT) }

    // Keep the highest counts, then the most recently seen rows, then the smallest key.
    private fun prune(entries: List<LearningEntry>): List<LearningEntry> {
        val kept = if (entries.size <= MAX_ROWS) {
            entries
        } else {
            entries.sortedWith(
                compareByDescending<LearningEntry> { it.count }
                    .thenByDescending { it.lastSeenEpochDay }
                    .then(outputOrder()),
            ).take(MAX_ROWS)
        }
        return kept.sortedWith(outputOrder())
    }
}
