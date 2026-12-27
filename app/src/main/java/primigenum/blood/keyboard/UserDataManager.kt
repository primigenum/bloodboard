package primigenum.blood.keyboard

// Pure-JVM operations behind the settings cards for the user dictionary and local
// learning. Each store lives in its own file; lexicon operations never touch
// learning or its blocklist, while learning operations may update both learning
// files and return a snapshot reloaded from disk. No Android imports. Diagnostics
// are optional callbacks carrying only DiagEvent codes plus integers: value is the
// operation id (see DIAG_VALUE_*) and detail is the failing save step (1-based).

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
    fun deleteLexiconWord(
        filesDir: File,
        packId: String?,
        word: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        if (!UserLexiconStore.isValidWord(word)) return load(filesDir, scope, nowEpochDay, onDiag)
        return try {
            val current = UserLexiconStore.load(filesDir, scope)
            val updated = UserLexiconStore.withoutWord(current, word)
            if (updated != current && !UserLexiconStore.save(filesDir, scope, updated)) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_DELETE_FAILED,
                    DIAG_VALUE_LEXICON_DELETE,
                    detail = 1,
                )
                return emptySnapshot()
            }
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, DIAG_VALUE_LEXICON_DELETE)
            emptySnapshot()
        }
    }

    // Clearing the lexicon saves an empty list to lexicon.txt; learning files are untouched.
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
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, DIAG_VALUE_LEXICON_CLEAR)
            emptySnapshot()
        }
    }

    // Removes every learning row where the word appears (prev2, prev1 or next),
    // adds the word to the local blocklist so it is not learned again, and saves
    // both learning files; lexicon.txt is never written.
    fun deleteLearningWord(
        filesDir: File,
        packId: String?,
        word: String,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        if (!LearningStore.isLearnableWord(word)) return load(filesDir, scope, nowEpochDay, onDiag)
        val op = DIAG_VALUE_LEARNING_DELETE
        return try {
            val blocked = LearningBlocklistStore.add(
                LearningBlocklistStore.load(filesDir, scope),
                word,
            )
            val blockedKeys = blocked.toSet()
            val current = LearningStore.load(filesDir, scope, nowEpochDay, blockedKeys)
            val updated = LearningStore.removeWord(current, word)
            if (!LearningBlocklistStore.save(filesDir, scope, blocked)) {
                emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op, detail = 1)
                return emptySnapshot()
            }
            if (!LearningStore.save(filesDir, scope, updated)) {
                emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op, detail = 2)
                return emptySnapshot()
            }
            snapshot(filesDir, scope, nowEpochDay)
        } catch (e: Exception) {
            emitDiag(onDiag, DiagEvent.USER_DATA_DELETE_FAILED, op)
            emptySnapshot()
        }
    }

    // Clearing learning saves an empty list to learning.tsv and to the blocklist;
    // lexicon.txt is untouched.
    fun clearLearning(
        filesDir: File,
        packId: String?,
        nowEpochDay: Long = LearningStore.currentEpochDay(),
        onDiag: (DiagEvent, Int, Int) -> Unit = { _, _, _ -> },
    ): UserDataSnapshot {
        val scope = validPackId(packId) ?: return emptySnapshot()
        return try {
            if (!LearningStore.save(filesDir, scope, emptyList())) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_SAVE_FAILED,
                    DIAG_VALUE_LEARNING_CLEAR,
                    detail = 1,
                )
                return emptySnapshot()
            }
            if (!LearningBlocklistStore.save(filesDir, scope, emptyList())) {
                emitDiag(
                    onDiag,
                    DiagEvent.USER_DATA_SAVE_FAILED,
                    DIAG_VALUE_LEARNING_CLEAR,
                    detail = 2,
                )
                return emptySnapshot()
            }
            snapshot(filesDir, scope, nowEpochDay)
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

    private fun snapshot(filesDir: File, packId: String, nowEpochDay: Long): UserDataSnapshot {
        val blocked = LearningBlocklistStore.load(filesDir, packId).toSet()
        val rows = LearningStore.load(filesDir, packId, nowEpochDay, blocked)
        return UserDataSnapshot(
            packId = packId,
            lexicon = UserLexiconStore.load(filesDir, packId),
            learningWords = LearningStore.uniqueWords(rows),
            learningRows = rows.size,
        )
    }

    private fun emptySnapshot(): UserDataSnapshot =
        UserDataSnapshot(packId = null, lexicon = emptyList(), learningWords = emptyList(), learningRows = 0)
}
