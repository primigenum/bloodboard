package primigenum.blood.keyboard

// Pure-JVM local blocklist for words removed from learning; any learning row that
// references a blocked word is dropped on load and record. One lowercase letter
// word per line, capped with FIFO eviction. No Android imports.

import java.io.File
import java.util.Locale

object LearningBlocklistStore {
    const val FILE_NAME = "learning_blocklist.txt"
    const val HEADER = "blood-learning-blocklist-v1"
    const val MAX_WORDS = 2000

    fun fileFor(filesDir: File, packId: String): File? =
        userDataFile(filesDir, packId, FILE_NAME)

    fun normalize(words: List<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (word in words) {
            val key = word.lowercase(Locale.ROOT)
            if (!LearningStore.isStoredToken(key)) continue
            if (!seen.add(key)) continue
            result.add(key)
            if (result.size >= MAX_WORDS) break
        }
        return result
    }

    fun parse(text: String): List<String> {
        val lines = text.split('\n')
        if (lines.isEmpty() || lines[0] != HEADER) return emptyList()
        return normalize(lines.drop(1))
    }

    fun format(words: List<String>): String {
        val builder = StringBuilder()
        builder.append(HEADER).append('\n')
        for (word in normalize(words)) builder.append(word).append('\n')
        return builder.toString()
    }

    // Invalid words and duplicates leave the list untouched; at MAX_WORDS the oldest
    // entry is dropped so the new word always enters (FIFO).
    fun add(words: List<String>, word: String, rules: PackRules? = null): List<String> {
        val current = normalize(words)
        val key = word.lowercase(Locale.ROOT)
        if (!LearningStore.isLearnableWord(key, rules)) return current
        if (current.contains(key)) return current
        val base = if (current.size >= MAX_WORDS) current.drop(1) else current
        return base + key
    }

    fun load(filesDir: File, packId: String): List<String> = LearningFileGate.withLock {
        val file = fileFor(filesDir, packId) ?: return@withLock emptyList()
        try {
            if (!file.isFile) emptyList() else parse(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            emptyList()
        }
    }

    // Clearing the blocklist is saving an empty list; the file keeps only its header.
    fun save(filesDir: File, packId: String, words: List<String>): Boolean =
        LearningFileGate.withLock {
            val file = fileFor(filesDir, packId) ?: return@withLock false
            writeAtomically(file, format(words))
        }
}
