package primigenum.blood.keyboard

// Pure-JVM ledger of automatic word promotions for the local dictionary. Rows are
// (word, count, lastSeenEpochDay, state): `c` candidate (1..3 confirmations), `a`
// auto-promoted (in lexicon, 3..1_000_000 confirmations), `r` rejected (deleted from
// the lexicon by the user, never auto-promoted again). The file lives next to the
// lexicon and learning files and never leaves filesDir. No Android imports.

import java.io.File
import java.util.Locale

enum class PromotionState(val code: String) {
    CANDIDATE("c"),
    AUTO("a"),
    REJECTED("r"),
    ;

    companion object {
        fun fromCode(code: String): PromotionState? = entries.firstOrNull { it.code == code }
    }
}

data class PromotionEntry(
    val word: String,
    val count: Int,
    val lastSeenEpochDay: Long,
    val state: PromotionState,
)

enum class PromotionStatus { NOOP, TRACKED, RECONCILED, PROMOTED, LIMIT, FAILED }

data class PromotionConfirmResult(
    val promoted: Boolean,
    val evicted: String?,
    val status: PromotionStatus,
    val lexiconChanged: Boolean,
    // Surface form written to the lexicon when lexiconChanged is true; lets the
    // service apply the promotion incrementally instead of replaying everything.
    val promotedWord: String? = null,
)

object LearningPromotionStore {
    const val FILE_NAME = "learning_promotions.tsv"
    const val HEADER = "blood-promotion-v1"
    const val MAX_ROWS = 4000
    const val MAX_COUNT = 1_000_000
    const val PROMOTE_COUNT = 3

    // Same inactivity window as learning candidates; auto (`a`) and rejected (`r`)
    // rows never expire by this rule.
    const val RETENTION_DAYS = 90L

    // Header (19 bytes) plus MAX_ROWS rows: word up to 128 UTF-8 bytes + tab + count
    // (7 digits) + tab + lastSeenEpochDay (19 digits) + tab + state (1) + newline.
    const val MAX_FILE_BYTES = 19 + MAX_ROWS * 159

    private val NOOP_RESULT =
        PromotionConfirmResult(false, null, PromotionStatus.NOOP, false)

    fun fileFor(filesDir: File, packId: String): File? =
        userDataFile(filesDir, packId, FILE_NAME)

    fun fold(word: String): String = word.lowercase(Locale.ROOT)

    // Promotable words are valid lexicon tokens under the pack rules with 2..32
    // scalars, matching the minimum length of the +Añadir chip. A single letter never
    // gets promoted.
    fun isValidWord(word: String, rules: PackRules? = null): Boolean {
        if (!UserLexiconStore.isValidWord(word, rules)) return false
        val scalars = word.codePointCount(0, word.length)
        return scalars in 2..UserLexiconStore.MAX_WORD_SCALARS
    }

    private fun isValidEntry(entry: PromotionEntry): Boolean {
        // Stored rows stay readable regardless of the current pack rules.
        if (!LearningStore.isStoredToken(entry.word)) return false
        val scalars = entry.word.codePointCount(0, entry.word.length)
        if (scalars !in 2..UserLexiconStore.MAX_WORD_SCALARS) return false
        if (entry.lastSeenEpochDay < 0L) return false
        return when (entry.state) {
            PromotionState.CANDIDATE -> entry.count in 1..PROMOTE_COUNT
            PromotionState.AUTO -> entry.count in PROMOTE_COUNT..MAX_COUNT
            PromotionState.REJECTED -> entry.count == 0
        }
    }

    private fun outputOrder(): Comparator<PromotionEntry> =
        compareBy<PromotionEntry> { fold(it.word) }

    private fun evictionOrder(): Comparator<PromotionEntry> =
        compareBy<PromotionEntry> { it.count }
            .thenBy { it.lastSeenEpochDay }
            .thenBy { fold(it.word) }

    // First occurrence of a folded key wins; invalid rows are ignored. With
    // todayEpochDay, candidates older than RETENTION_DAYS are dropped. Over MAX_ROWS,
    // rows not protected as in-lexicon auto rows are evicted by (count asc, lastSeen
    // asc, folded word asc); auto rows whose word is in the lexicon are never dropped.
    fun canonical(
        entries: List<PromotionEntry>,
        todayEpochDay: Long? = null,
        lexiconWords: Set<String>? = null,
    ): List<PromotionEntry> {
        val byKey = LinkedHashMap<String, PromotionEntry>()
        for (entry in entries) {
            if (!isValidEntry(entry)) continue
            if (todayEpochDay != null && entry.state == PromotionState.CANDIDATE &&
                todayEpochDay - entry.lastSeenEpochDay > RETENTION_DAYS
            ) {
                continue
            }
            val key = fold(entry.word)
            if (!byKey.containsKey(key)) byKey[key] = entry
        }
        val rows = byKey.values.toMutableList()
        if (rows.size > MAX_ROWS) {
            val lexiconKeys = lexiconWords?.mapTo(HashSet()) { fold(it) } ?: emptySet()
            val excess = rows.size - MAX_ROWS
            val evictable = rows.filter { entry ->
                entry.state != PromotionState.AUTO ||
                    (lexiconWords != null && fold(entry.word) !in lexiconKeys)
            }.sortedWith(evictionOrder())
            val removed = evictable.take(excess).mapTo(HashSet()) { fold(it.word) }
            rows.removeAll { fold(it.word) in removed }
            if (rows.size > MAX_ROWS) {
                // Defensive bound when more than MAX_ROWS auto rows are protected by a
                // caller-supplied lexicon larger than the real MAX_WORDS cap.
                return rows.sortedWith(evictionOrder()).take(MAX_ROWS).sortedWith(outputOrder())
            }
        }
        return rows.sortedWith(outputOrder())
    }

    fun parse(
        text: String,
        todayEpochDay: Long? = null,
        lexiconWords: Set<String>? = null,
    ): List<PromotionEntry> {
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0].removeSuffix("\r") != HEADER) return emptyList()
        val parsed = ArrayList<PromotionEntry>(lines.size)
        for (rawLine in lines.drop(1)) {
            val entry = parseLine(rawLine.removeSuffix("\r")) ?: continue
            parsed.add(entry)
        }
        return canonical(parsed, todayEpochDay, lexiconWords)
    }

    private fun parseLine(line: String): PromotionEntry? {
        if (line.isEmpty()) return null
        val parts = line.split('\t')
        if (parts.size != 4) return null
        val state = PromotionState.fromCode(parts[3]) ?: return null
        val count = parseDigitInt(parts[1]) ?: return null
        val lastSeen = parseDigitLong(parts[2]) ?: return null
        val entry = PromotionEntry(parts[0], count, lastSeen, state)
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

    fun format(
        entries: List<PromotionEntry>,
        todayEpochDay: Long? = null,
        lexiconWords: Set<String>? = null,
    ): String {
        val builder = StringBuilder()
        builder.append(HEADER).append('\n')
        for (entry in canonical(entries, todayEpochDay, lexiconWords)) {
            builder.append(entry.word).append('\t')
                .append(entry.count).append('\t')
                .append(entry.lastSeenEpochDay).append('\t')
                .append(entry.state.code).append('\n')
        }
        return builder.toString()
    }

    fun load(
        filesDir: File,
        packId: String,
        todayEpochDay: Long? = null,
        lexiconWords: Set<String>? = null,
    ): List<PromotionEntry> {
        val file = fileFor(filesDir, packId) ?: return emptyList()
        return try {
            if (!file.isFile) {
                emptyList()
            } else {
                parse(file.readText(Charsets.UTF_8), todayEpochDay, lexiconWords)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    // Atomic write; identical formatted bytes skip the rewrite and return true.
    fun save(
        filesDir: File,
        packId: String,
        entries: List<PromotionEntry>,
        todayEpochDay: Long? = null,
        lexiconWords: Set<String>? = null,
    ): Boolean {
        val file = fileFor(filesDir, packId) ?: return false
        val keys = lexiconWords
            ?: UserLexiconStore.load(filesDir, packId).mapTo(HashSet()) { fold(it) }
        val text = format(entries, todayEpochDay, keys)
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (file.isFile) {
            val current = try {
                file.readBytes()
            } catch (e: Exception) {
                null
            }
            if (current != null && current.contentEquals(bytes)) return true
        }
        return writeAtomically(file, text)
    }

    // Reconciles the ledger with the current lexicon: c/r rows for words now in the
    // lexicon become manual (row removed) and orphan a rows are dropped.
    fun reconcile(
        entries: List<PromotionEntry>,
        lexicon: List<String>,
    ): List<PromotionEntry> {
        val keys = lexicon.mapTo(HashSet()) { fold(it) }
        return canonical(entries).filter { entry ->
            when (entry.state) {
                PromotionState.CANDIDATE,
                PromotionState.REJECTED,
                -> fold(entry.word) !in keys
                PromotionState.AUTO -> fold(entry.word) in keys
            }
        }
    }

    // Disk reconciliation after a manual add or lexicon import; missing file is a no-op.
    fun reconcileWithLexicon(
        filesDir: File,
        packId: String,
        lexicon: List<String>,
        todayEpochDay: Long? = null,
    ): Boolean {
        val file = fileFor(filesDir, packId) ?: return false
        if (!file.isFile) return true
        val keys = lexicon.mapTo(HashSet()) { fold(it) }
        val current = load(filesDir, packId, todayEpochDay, keys)
        val reconciled = reconcile(current, lexicon)
        if (reconciled == current) return true
        return save(filesDir, packId, reconciled, todayEpochDay, keys)
    }

    // Pure row removal used when a word is added manually so it becomes a manual entry.
    fun withoutWord(entries: List<PromotionEntry>, word: String): List<PromotionEntry> {
        val key = fold(word)
        return canonical(entries).filter { fold(it.word) != key }
    }

    // Disk removal after a manual add; a missing ledger is a no-op and never created.
    fun removeWord(
        filesDir: File,
        packId: String,
        word: String,
        todayEpochDay: Long? = null,
    ): Boolean {
        val file = fileFor(filesDir, packId) ?: return false
        if (!file.isFile) return true
        val current = load(filesDir, packId, todayEpochDay)
        val updated = withoutWord(current, word)
        if (updated == current) return true
        return save(filesDir, packId, updated, todayEpochDay)
    }

    // Confirms one committed word (boundary/Enter). Returns whether the lexicon changed
    // so the caller can replay personalization. Failure during a two-file write tries
    // to restore the lexicon; if that restore also fails the caller gets
    // lexiconChanged=true so it reloads the actual state.
    fun confirm(
        filesDir: File,
        packId: String,
        word: String,
        todayEpochDay: Long,
        knownInPack: Boolean,
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        rules: PackRules? = null,
    ): PromotionConfirmResult {
        if (!PackCatalog.ID_PATTERN.matches(packId)) return NOOP_RESULT
        if (!isValidWord(word, rules)) return NOOP_RESULT
        val key = fold(word)
        if (LearningBlocklistStore.load(filesDir, packId).any { fold(it) == key }) {
            return NOOP_RESULT
        }
        val lexicon = UserLexiconStore.load(filesDir, packId)
        val lexiconKeys = lexicon.mapTo(HashSet()) { fold(it) }
        val rows = load(filesDir, packId, todayEpochDay, lexiconKeys)
        val index = rows.indexOfFirst { fold(it.word) == key }
        val existing = rows.getOrNull(index)

        if (key in lexiconKeys) {
            return when {
                existing == null -> NOOP_RESULT
                existing.state == PromotionState.AUTO -> {
                    val updated = existing.copy(
                        count = (existing.count.toLong() + 1)
                            .coerceAtMost(MAX_COUNT.toLong())
                            .toInt(),
                        lastSeenEpochDay = todayEpochDay,
                    )
                    val next = rows.toMutableList().also { it[index] = updated }
                    if (!saveOrDiag(filesDir, packId, next, todayEpochDay, lexiconKeys, onDiag, 2)) {
                        PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
                    } else {
                        PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false)
                    }
                }
                else -> {
                    // A c/r row for a word already in the lexicon is manual now.
                    val next = rows.filterIndexed { position, _ -> position != index }
                    if (!saveOrDiag(filesDir, packId, next, todayEpochDay, lexiconKeys, onDiag, 2)) {
                        PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
                    } else {
                        PromotionConfirmResult(false, null, PromotionStatus.RECONCILED, false)
                    }
                }
            }
        }

        if (existing?.state == PromotionState.REJECTED) return NOOP_RESULT
        if (knownInPack) return NOOP_RESULT

        // An auto row without its lexicon word is an orphan; drop it and start fresh.
        val baseRows = if (existing?.state == PromotionState.AUTO) {
            rows.filterIndexed { position, _ -> position != index }
        } else {
            rows
        }
        val oldCount = if (existing != null && existing.state == PromotionState.CANDIDATE) {
            existing.count
        } else {
            0
        }
        // Keep the first confirmed surface spelling for the whole promotion.
        val surface = if (existing != null && existing.state == PromotionState.CANDIDATE) {
            existing.word
        } else {
            word
        }
        val count = minOf(PROMOTE_COUNT, oldCount + 1)
        val candidate = PromotionEntry(surface, count, todayEpochDay, PromotionState.CANDIDATE)
        val candidateRows = baseRows.filterNot { fold(it.word) == key } + candidate
        if (count < PROMOTE_COUNT) {
            return if (saveOrDiag(filesDir, packId, candidateRows, todayEpochDay, lexiconKeys, onDiag, 2)) {
                PromotionConfirmResult(false, null, PromotionStatus.TRACKED, false)
            } else {
                PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
            }
        }

        val autoRow = PromotionEntry(candidate.word, PROMOTE_COUNT, todayEpochDay, PromotionState.AUTO)
        if (lexicon.size < UserLexiconStore.MAX_WORDS) {
            val newLexicon = UserLexiconStore.withWord(lexicon, candidate.word, rules)
            if (newLexicon.size == lexicon.size) return NOOP_RESULT
            val promotedRows = candidateRows.filterNot { fold(it.word) == key } + autoRow
            if (!UserLexiconStore.save(filesDir, packId, newLexicon)) {
                emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, 1, 1)
                return PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
            }
            if (!saveOrDiag(filesDir, packId, promotedRows, todayEpochDay, lexiconKeys + key, onDiag, 2)) {
                val reverted = UserLexiconStore.save(filesDir, packId, lexicon)
                if (!reverted) emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, 1, 3)
                return PromotionConfirmResult(
                    false,
                    null,
                    PromotionStatus.FAILED,
                    !reverted,
                    if (reverted) null else candidate.word,
                )
            }
            return PromotionConfirmResult(true, null, PromotionStatus.PROMOTED, true, candidate.word)
        }

        // Lexicon full: only auto rows backed by the lexicon can be evicted, never
        // manual words or rejected rows.
        val evictable = rows.filter {
            it.state == PromotionState.AUTO && fold(it.word) in lexiconKeys
        }.sortedWith(evictionOrder())
        val evictedRow = evictable.firstOrNull()
        if (evictedRow == null) {
            return if (saveOrDiag(filesDir, packId, candidateRows, todayEpochDay, lexiconKeys, onDiag, 2)) {
                PromotionConfirmResult(false, null, PromotionStatus.LIMIT, false)
            } else {
                PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
            }
        }
        val evictedKey = fold(evictedRow.word)
        val evictedWord = lexicon.firstOrNull { fold(it) == evictedKey } ?: evictedRow.word
        val reduced = UserLexiconStore.withoutWord(lexicon, evictedWord)
        val newLexicon = UserLexiconStore.withWord(reduced, candidate.word, rules)
        if (newLexicon.size != lexicon.size || newLexicon.none { fold(it) == key }) {
            return NOOP_RESULT
        }
        val newLexiconKeys = newLexicon.mapTo(HashSet()) { fold(it) }
        val promotedRows = candidateRows.filterNot {
            fold(it.word) == key || fold(it.word) == evictedKey
        } + autoRow
        if (!UserLexiconStore.save(filesDir, packId, newLexicon)) {
            emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, 1, 1)
            return PromotionConfirmResult(false, null, PromotionStatus.FAILED, false)
        }
        if (!saveOrDiag(filesDir, packId, promotedRows, todayEpochDay, newLexiconKeys, onDiag, 2)) {
            val reverted = UserLexiconStore.save(filesDir, packId, lexicon)
            if (!reverted) emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, 1, 3)
            return PromotionConfirmResult(
                false,
                null,
                PromotionStatus.FAILED,
                !reverted,
                if (reverted) null else candidate.word,
            )
        }
        return PromotionConfirmResult(true, evictedWord, PromotionStatus.PROMOTED, true, candidate.word)
    }

    private fun saveOrDiag(
        filesDir: File,
        packId: String,
        entries: List<PromotionEntry>,
        todayEpochDay: Long?,
        lexiconWords: Set<String>,
        onDiag: (DiagEvent, Int, Int) -> Unit,
        detail: Int,
    ): Boolean {
        if (save(filesDir, packId, entries, todayEpochDay, lexiconWords)) return true
        emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, 1, detail)
        return false
    }

    private fun emitDiag(
        onDiag: (DiagEvent, Int, Int) -> Unit,
        event: DiagEvent,
        value: Int,
        detail: Int,
    ) {
        try {
            onDiag(event, value, detail)
        } catch (_: Throwable) {
            // Diagnostics must never alter data operation results.
        }
    }
}
