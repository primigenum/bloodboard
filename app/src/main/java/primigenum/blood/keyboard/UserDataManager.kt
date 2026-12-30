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

object UserDataManager {

    const val DIAG_VALUE_LOAD = 0
    const val DIAG_VALUE_LEXICON_DELETE = 1
    const val DIAG_VALUE_LEXICON_CLEAR = 2
    const val DIAG_VALUE_LEARNING_DELETE = 3
    const val DIAG_VALUE_LEARNING_CLEAR = 4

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
