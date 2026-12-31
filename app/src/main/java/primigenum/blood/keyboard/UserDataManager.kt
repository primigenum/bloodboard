package primigenum.blood.keyboard

// Pure-JVM operations behind the settings cards for the user dictionary and local
// learning. Lexicon operations update lexicon.txt and the promotion ledger but never
// learning.tsv or its blocklist; learning operations may update both learning files
// and candidate rows of the promotion ledger, returning a snapshot reloaded from
// disk. No Android imports. Diagnostics are optional callbacks carrying only
// DiagEvent codes plus integers: value is the operation id (see DIAG_VALUE_*) and
// detail is the failing save step (1-based).

import java.io.File

data class UserDataSnapshot(
    val packId: String?,
    val lexicon: List<String>,
    val learningWords: List<String>,
    val learningRows: Int,
)

data class UserLexiconAddResult(
    val outcome: AddWordOutcome,
    val snapshot: UserDataSnapshot,
)

// Exact counters of one SAF lexicon import: every non-empty input line counts once
// in totalRead and lands in one bucket (added/pending persisted, existing folded or
// known by the pack, invalid/rejected/full not persisted).
data class LexiconImportSummary(
    val added: Int,
    val existing: Int,
    val invalid: Int,
    val pending: Int,
    val totalRead: Int,
    val resultWords: Int,
    val error: String?,
)

object UserDataManager {

    const val DIAG_VALUE_LOAD = 0
    const val DIAG_VALUE_LEXICON_DELETE = 1
    const val DIAG_VALUE_LEXICON_CLEAR = 2
    const val DIAG_VALUE_LEARNING_DELETE = 3
    const val DIAG_VALUE_LEARNING_CLEAR = 4
    const val DIAG_VALUE_LEXICON_ADD = 5

    fun load(
        filesDir: File,
        packId: String?,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        return try {
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_LOAD_FAILED, DIAG_VALUE_LOAD)
            emptySnapshot()
        }
    }

    // Adds one manual lexicon word honoring the engine's tri-state user_add result.
    // The file is only written when the engine accepts the word (ADDED) or when no
    // engine is bound yet (validate == null): in that case the word is kept as before
    // and marked PENDING_VALIDATION until the keyboard starts. A NOOP never adds a
    // row (it reports ALREADY_USER when it was already stored or ALREADY_LANGUAGE
    // when the pack knows it) and a rejection leaves lexicon.txt byte-identical.
    fun addLexiconWord(
        filesDir: File,
        packId: String?,
        word: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        rules: PackRules? = null,
        validate: ((String) -> AddWordResult?)? = null,
    ): UserLexiconAddResult {
        val scope = validPackId(packId)
            ?: return UserLexiconAddResult(AddWordOutcome.INVALID, emptySnapshot())
        val op = DIAG_VALUE_LEXICON_ADD
        return try {
            val current = UserLexiconStore.load(filesDir, scope)
            if (!UserLexiconStore.isValidWord(word, rules)) {
                return UserLexiconAddResult(AddWordOutcome.INVALID, snapshot(filesDir, scope, nowEpochDay))
            }
            if (UserLexiconStore.containsWord(current, word)) {
                return UserLexiconAddResult(AddWordOutcome.ALREADY_USER, snapshot(filesDir, scope, nowEpochDay))
            }
            if (current.size >= UserLexiconStore.MAX_WORDS) {
                return UserLexiconAddResult(AddWordOutcome.FULL, snapshot(filesDir, scope, nowEpochDay))
            }
            val engineResult = try {
                validate?.invoke(word)
            } catch (e: Exception) {
                AddWordResult.REJECTED
            }
            when (engineResult) {
                AddWordResult.NOOP -> {
                    return UserLexiconAddResult(
                        AddWordOutcome.ALREADY_LANGUAGE,
                        snapshot(filesDir, scope, nowEpochDay),
                    )
                }
                AddWordResult.REJECTED -> {
                    return UserLexiconAddResult(
                        AddWordOutcome.PERSONALIZATION_OFF,
                        snapshot(filesDir, scope, nowEpochDay),
                    )
                }
                AddWordResult.ADDED, null -> Unit
            }
            val updated = UserLexiconStore.withWord(current, word, rules)
            if (updated.size == current.size) {
                return UserLexiconAddResult(
                    AddWordOutcome.ALREADY_USER,
                    snapshot(filesDir, scope, nowEpochDay),
                )
            }
            if (!UserLexiconStore.save(filesDir, scope, updated)) {
                emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, op, detail = 1)
                return UserLexiconAddResult(AddWordOutcome.SAVE_FAILED, emptySnapshot())
            }
            if (!LearningPromotionStore.removeWord(filesDir, scope, word, nowEpochDay)) {
                emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, op, detail = 2)
            }
            val outcome = if (engineResult == null) {
                AddWordOutcome.PENDING_VALIDATION
            } else {
                AddWordOutcome.ADDED
            }
            UserLexiconAddResult(outcome, snapshot(filesDir, scope, nowEpochDay))
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_SAVE_FAILED, op)
            UserLexiconAddResult(AddWordOutcome.SAVE_FAILED, emptySnapshot())
        }
    }

    // Imports a blood-lexicon-v1 file word by word: folded duplicates against the
    // existing lexicon or earlier lines count as existing, structurally invalid words
    // as invalid, and every other word goes through addLexiconWord with the optional
    // engine validator. Only accepted (ADDED) or unvalidated (PENDING_VALIDATION)
    // words reach lexicon.txt; NOOP counts as existing and REJECTED/FULL count as
    // invalid without touching the file.
    fun importLexicon(
        filesDir: File,
        packId: String?,
        text: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        rules: PackRules? = null,
        validate: ((String) -> AddWordResult?)? = null,
    ): LexiconImportSummary {
        val scope = validPackId(packId)
            ?: return LexiconImportSummary(0, 0, 0, 0, 0, 0, "Pack no válido")
        val lines = text.split('\n')
        val header = lines.firstOrNull()?.removeSuffix("\r") ?: ""
        if (header != UserLexiconStore.HEADER) {
            return LexiconImportSummary(
                0, 0, 0, 0, 0, 0, UserDataTransfer.LEXICON_HEADER_ERROR,
            )
        }
        val seenKeys = HashSet<String>()
        for (word in UserLexiconStore.load(filesDir, scope)) {
            seenKeys.add(UserLexiconStore.foldKey(word))
        }
        var added = 0
        var existing = 0
        var invalid = 0
        var pending = 0
        var totalRead = 0
        for (rawLine in lines.drop(1)) {
            val line = rawLine.removeSuffix("\r")
            if (line.isEmpty()) continue
            totalRead++
            if (!UserLexiconStore.isValidWord(line, rules)) {
                invalid++
                continue
            }
            val key = UserLexiconStore.foldKey(line)
            if (!seenKeys.add(key)) {
                existing++
                continue
            }
            val result = addLexiconWord(
                filesDir = filesDir,
                packId = scope,
                word = line,
                nowEpochDay = nowEpochDay,
                onDiag = onDiag,
                rules = rules,
                validate = validate,
            )
            when (result.outcome) {
                AddWordOutcome.ADDED -> added++
                AddWordOutcome.PENDING_VALIDATION -> pending++
                AddWordOutcome.ALREADY_USER, AddWordOutcome.ALREADY_LANGUAGE -> existing++
                AddWordOutcome.INVALID,
                AddWordOutcome.FULL,
                AddWordOutcome.PERSONALIZATION_OFF,
                -> {
                    seenKeys.remove(key)
                    invalid++
                }
                AddWordOutcome.SAVE_FAILED -> {
                    return LexiconImportSummary(
                        added = added,
                        existing = existing,
                        invalid = invalid,
                        pending = pending,
                        totalRead = totalRead,
                        resultWords = UserLexiconStore.load(filesDir, scope).size,
                        error = "No se pudo guardar el diccionario",
                    )
                }
            }
        }
        return LexiconImportSummary(
            added = added,
            existing = existing,
            invalid = invalid,
            pending = pending,
            totalRead = totalRead,
            resultWords = UserLexiconStore.load(filesDir, scope).size,
            error = null,
        )
    }

    // Removes one lexicon word case-insensitively; learning files are never written.
    // A removed word is marked rejected (r, count 0, today) in the promotion ledger so
    // it is not auto-promoted again; absent or invalid words leave the ledger alone.
    fun deleteLexiconWord(
        filesDir: File,
        packId: String?,
        word: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        // Structural check only: stored entries (emoji, apostrophes, legacy tokens) remain deletable.
        if (!UserLexiconStore.isStorableWord(word)) return load(filesDir, scope, nowEpochDay, onDiag)
        return try {
            val current = UserLexiconStore.load(filesDir, scope)
            val updated = UserLexiconStore.withoutWord(current, word)
            val removedWord = if (updated != current) {
                val key = LearningPromotionStore.fold(word)
                current.firstOrNull { LearningPromotionStore.fold(it) == key } ?: word
            } else {
                null
            }
            if (removedWord != null && !UserLexiconStore.save(filesDir, scope, updated)) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_DELETE_FAILED,
                    DIAG_VALUE_LEXICON_DELETE,
                    detail = 1,
                )
                return emptySnapshot()
            }
            if (removedWord != null) {
                val key = LearningPromotionStore.fold(removedWord)
                val rows = LearningPromotionStore.load(filesDir, scope, nowEpochDay)
                val next = rows.filterNot { LearningPromotionStore.fold(it.word) == key } +
                    PromotionEntry(removedWord, 0, nowEpochDay, PromotionState.REJECTED)
                if (!LearningPromotionStore.save(filesDir, scope, next, nowEpochDay)) {
                    emitDiag(
                        onDiag,
                        DiagEvent.USER_DATA_DELETE_FAILED,
                        DIAG_VALUE_LEXICON_DELETE,
                        detail = 2,
                    )
                    return emptySnapshot()
                }
            }
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, DIAG_VALUE_LEXICON_DELETE)
            emptySnapshot()
        }
    }

    // Clearing the lexicon saves empty lists to lexicon.txt and the promotion ledger;
    // learning files are untouched.
    fun clearLexicon(
        filesDir: File,
        packId: String?,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        return try {
            if (!UserLexiconStore.save(filesDir, scope, emptyList())) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_SAVE_FAILED,
                    DIAG_VALUE_LEXICON_CLEAR,
                    detail = 1,
                )
                return emptySnapshot()
            }
            if (!LearningPromotionStore.save(filesDir, scope, emptyList(), nowEpochDay, emptySet())) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_SAVE_FAILED,
                    DIAG_VALUE_LEXICON_CLEAR,
                    detail = 2,
                )
                return emptySnapshot()
            }
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, DIAG_VALUE_LEXICON_CLEAR)
            emptySnapshot()
        }
    }

    // Removes every learning row where the word appears (prev2, prev1 or next),
    // adds the word to the local blocklist so it is not learned again, and saves
    // both learning files; lexicon.txt is never written. Only the candidate (`c`)
    // promotion row is dropped; `a` and `r` rows stay untouched.
    fun deleteLearningWord(
        filesDir: File,
        packId: String?,
        word: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
        rules: PackRules? = null,
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        if (!LearningStore.isLearnableWord(word, rules)) {
            return load(filesDir, scope, nowEpochDay, onDiag)
        }
        val op = DIAG_VALUE_LEARNING_DELETE
        return try {
            LearningFileGate.withLock {
                try {
                    val blocked = LearningBlocklistStore.add(
                        LearningBlocklistStore.load(filesDir, scope),
                        word,
                        rules,
                    )
                    val blockedKeys = blocked.toSet()
                    val current = LearningStore.load(filesDir, scope, nowEpochDay, blockedKeys)
                    val updated = LearningStore.removeWord(current, word)
                    if (!LearningBlocklistStore.save(filesDir, scope, blocked)) {
                        emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op, detail = 1)
                        return@withLock emptySnapshot()
                    }
                    if (!LearningStore.save(filesDir, scope, updated, nowEpochDay)) {
                        emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op, detail = 2)
                        return@withLock emptySnapshot()
                    }
                    if (LearningPromotionStore.fileFor(filesDir, scope)?.isFile == true) {
                        val rows = LearningPromotionStore.load(filesDir, scope, nowEpochDay)
                        val key = LearningPromotionStore.fold(word)
                        val next = rows.filterNot {
                            it.state == PromotionState.CANDIDATE && LearningPromotionStore.fold(it.word) == key
                        }
                        if (next != rows && !LearningPromotionStore.save(filesDir, scope, next, nowEpochDay)) {
                            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op, detail = 3)
                            return@withLock emptySnapshot()
                        }
                    }
                    snapshot(filesDir, scope, nowEpochDay)
                } finally {
                    LearningFileGate.markExternalChangeLocked()
                }
            }
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op)
            emptySnapshot()
        }
    }

    // Clearing learning saves empty lists to learning.tsv and the blocklist and drops
    // candidate (`c`) promotion rows; lexicon.txt, `a` rows (still evictable) and `r`
    // rows (still rejected) are untouched.
    fun clearLearning(
        filesDir: File,
        packId: String?,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        return try {
            LearningFileGate.withLock {
                try {
                    if (!LearningStore.save(filesDir, scope, emptyList())) {
                        emitDiag(
                            onDiag,
                            DiagEvent.USER_DATA_SAVE_FAILED,
                            DIAG_VALUE_LEARNING_CLEAR,
                            detail = 1,
                        )
                        return@withLock emptySnapshot()
                    }
                    if (!LearningBlocklistStore.save(filesDir, scope, emptyList())) {
                        emitDiag(
                            onDiag,
                            DiagEvent.USER_DATA_SAVE_FAILED,
                            DIAG_VALUE_LEARNING_CLEAR,
                            detail = 2,
                        )
                        return@withLock emptySnapshot()
                    }
                    if (LearningPromotionStore.fileFor(filesDir, scope)?.isFile == true) {
                        val rows = LearningPromotionStore.load(filesDir, scope, nowEpochDay)
                        val next = rows.filter { it.state != PromotionState.CANDIDATE }
                        if (next != rows && !LearningPromotionStore.save(filesDir, scope, next, nowEpochDay)) {
                            emitDiag(
                                onDiag,
                                DiagEvent.USER_DATA_SAVE_FAILED,
                                DIAG_VALUE_LEARNING_CLEAR,
                                detail = 3,
                            )
                            return@withLock emptySnapshot()
                        }
                    }
                    snapshot(filesDir, scope, nowEpochDay)
                } finally {
                    LearningFileGate.markExternalChangeLocked()
                }
            }
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, DIAG_VALUE_LEARNING_CLEAR)
            emptySnapshot()
        }
    }

    private fun emitDiag(
        onDiag: (DiagEvent, Int, Int) -> Unit,
        event: DiagEvent,
        value: Int,
        detail: Int = 0,
    ) {
        try {
            onDiag(event, value, detail)
        } catch (_: Throwable) {
            // Diagnostics must never alter data operation results.
        }
    }

    private fun validPackId(packId: String?): String? =
        if (packId != null && PackCatalog.ID_PATTERN.matches(packId)) packId else null

    private fun snapshot(filesDir: File, packId: String, nowEpochDay: Long): UserDataSnapshot =
        LearningFileGate.withLock {
            val blocked = LearningBlocklistStore.load(filesDir, packId).toSet()
            val rows = LearningStore.load(filesDir, packId, nowEpochDay, blocked)
            UserDataSnapshot(
                packId = packId,
                lexicon = UserLexiconStore.load(filesDir, packId),
                learningWords = LearningStore.uniqueWords(rows),
                learningRows = rows.size,
            )
        }

    private fun emptySnapshot(): UserDataSnapshot =
        UserDataSnapshot(packId = null, lexicon = emptyList(), learningWords = emptyList(), learningRows = 0)
}
