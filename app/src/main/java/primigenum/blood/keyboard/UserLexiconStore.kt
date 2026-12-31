package primigenum.blood.keyboard

// Pure-JVM user dictionary persistence, kept separate from learning data.
// Files live under <filesDir>/teclado_blood/user/<packId>/, outside the installed
// pack tree so pack installs and removals never touch them. No Android imports.

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

object UserLexiconStore {
    const val FILE_NAME = "lexicon.txt"
    const val HEADER = "blood-lexicon-v1"
    const val MAX_WORDS = 2000
    const val MAX_WORD_SCALARS = 32
    const val MAX_WORD_BYTES = 128

    fun fileFor(filesDir: File, packId: String): File? =
        userDataFile(filesDir, packId, FILE_NAME)

    // Structural validation used by storage and display paths: existing entries
    // (legacy words, emoji, apostrophes) must survive stricter token rules.
    fun isStorableWord(word: String): Boolean {
        if (word.isEmpty()) return false
        if (word.codePointCount(0, word.length) > MAX_WORD_SCALARS) return false
        if (word.toByteArray(Charsets.UTF_8).size > MAX_WORD_BYTES) return false
        var index = 0
        while (index < word.length) {
            val codePoint = word.codePointAt(index)
            if (Character.isWhitespace(codePoint) ||
                Character.isSpaceChar(codePoint) ||
                Character.isISOControl(codePoint)
            ) {
                return false
            }
            index += Character.charCount(codePoint)
        }
        return true
    }

    // Strict token rule for new words: the pack token (word chars with internal
    // hyphens) or the pack-free fallback (Unicode letters with internal hyphens).
    fun isValidWord(word: String, rules: PackRules? = null): Boolean {
        if (!isStorableWord(word)) return false
        return if (rules != null) rules.isValidToken(word) else PackRules.isValidFallbackToken(word)
    }

    // Folded comparison key shared by storage, manual adds and imports: lowercase
    // plus ES vowel accents stripped (áéíóúü -> aeiou), keeping ñ distinct from n to
    // match the core ES `fold` rules (prefix_fold does not apply to lexicon keys).
    fun foldKey(word: String): String {
        val lower = word.lowercase(Locale.ROOT)
        val builder = StringBuilder(lower.length)
        for (c in lower) {
            builder.append(
                when (c) {
                    'á' -> 'a'
                    'é' -> 'e'
                    'í' -> 'i'
                    'ó' -> 'o'
                    'ú' -> 'u'
                    'ü' -> 'u'
                    else -> c
                },
            )
        }
        return builder.toString()
    }

    fun containsWord(words: List<String>, word: String): Boolean {
        val key = foldKey(word)
        return words.any { foldKey(it) == key }
    }

    fun normalize(words: List<String>): List<String> {
        val seen = HashSet<String>()
        val result = ArrayList<String>()
        for (word in words) {
            if (!isStorableWord(word)) continue
            if (!seen.add(foldKey(word))) continue
            result.add(word)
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
        val normalized = normalize(words)
        val builder = StringBuilder()
        builder.append(HEADER).append('\n')
        for (word in normalized) builder.append(word).append('\n')
        return builder.toString()
    }

    fun withWord(words: List<String>, word: String, rules: PackRules? = null): List<String> {
        val current = normalize(words)
        if (!isValidWord(word, rules)) return current
        if (current.size >= MAX_WORDS) return current
        if (containsWord(current, word)) return current
        return current + word
    }

    fun withoutWord(words: List<String>, word: String): List<String> {
        val current = normalize(words)
        if (!containsWord(current, word)) return current
        val key = foldKey(word)
        return current.filter { foldKey(it) != key }
    }

    fun load(filesDir: File, packId: String): List<String> {
        val file = fileFor(filesDir, packId) ?: return emptyList()
        return try {
            if (!file.isFile) emptyList() else parse(file.readText(Charsets.UTF_8))
        } catch (e: Exception) {
            emptyList()
        }
    }

    // Clearing the lexicon is saving an empty list; the file keeps only its header.
    fun save(filesDir: File, packId: String, words: List<String>): Boolean {
        val file = fileFor(filesDir, packId) ?: return false
        return writeAtomically(file, format(words))
    }

    // Raw snapshot of lexicon.txt (including absence) so a rejected engine add can
    // restore the exact previous bytes instead of rewriting a normalized version.
    fun snapshotFile(filesDir: File, packId: String): UserLexiconSnapshot? {
        val file = fileFor(filesDir, packId) ?: return null
        return try {
            if (file.isFile) {
                UserLexiconSnapshot(existed = true, bytes = file.readBytes())
            } else {
                UserLexiconSnapshot(existed = false, bytes = ByteArray(0))
            }
        } catch (e: Exception) {
            null
        }
    }

    // Restores a snapshot byte for byte; when the file did not exist before the
    // tentative add, the restored state is its absence.
    fun restoreFile(filesDir: File, packId: String, snapshot: UserLexiconSnapshot?): Boolean {
        if (snapshot == null) return false
        val file = fileFor(filesDir, packId) ?: return false
        return try {
            if (snapshot.existed) {
                writeBytesAtomically(file, snapshot.bytes)
            } else {
                !file.exists() || file.delete()
            }
        } catch (e: Exception) {
            false
        }
    }

    // Aggregate counters for diagnostics: only integer totals, never the words.
    // Length uses code points (matching MAX_WORD_SCALARS) and empty entries are
    // ignored (load() never returns them) so the buckets always sum to total.
    fun countWords(words: List<String>): UserLexiconCounts {
        var total = 0
        var len1to4 = 0
        var len5to6 = 0
        var len7to8 = 0
        var len9plus = 0
        for (word in words) {
            val length = word.codePointCount(0, word.length)
            if (length <= 0) continue
            total++
            when {
                length <= 4 -> len1to4++
                length <= 6 -> len5to6++
                length <= 8 -> len7to8++
                else -> len9plus++
            }
        }
        return UserLexiconCounts(total, len1to4, len5to6, len7to8, len9plus)
    }

    // Counters for the active pack's stored lexicon; a null or invalid pack id or a
    // missing/corrupt lexicon file yields all zeros without throwing.
    fun countsFor(filesDir: File, packId: String?): UserLexiconCounts =
        if (packId == null) UserLexiconCounts.EMPTY else countWords(load(filesDir, packId))
}

class UserLexiconSnapshot internal constructor(
    val existed: Boolean,
    val bytes: ByteArray,
)

data class UserLexiconCounts(
    val total: Int,
    val len1to4: Int,
    val len5to6: Int,
    val len7to8: Int,
    val len9plus: Int,
) {
    companion object {
        val EMPTY = UserLexiconCounts(0, 0, 0, 0, 0)
    }
}

// Shared pack-scoped user data path; pack ids are validated exactly like the catalog
// ([a-z]{2,8}) so traversal attempts never resolve to a file.
internal fun userDataFile(filesDir: File, packId: String, fileName: String): File? {
    if (!PackCatalog.ID_PATTERN.matches(packId)) return null
    val userDir = File(File(filesDir, PackStore.ROOT_DIR), "user")
    return File(File(userDir, packId), fileName)
}

// Temp file in the same directory + atomic rename, with a non-atomic fallback on file
// systems that reject ATOMIC_MOVE; the temp file is removed on any failure.
internal fun writeAtomically(target: File, text: String): Boolean =
    writeBytesAtomically(target, text.toByteArray(Charsets.UTF_8))

internal fun writeBytesAtomically(target: File, bytes: ByteArray): Boolean {
    val dir = target.parentFile ?: return false
    if (!dir.isDirectory && !dir.mkdirs()) return false
    val tmp = File(dir, target.name + ".tmp")
    tmp.delete()
    return try {
        FileOutputStream(tmp).use { out ->
            out.write(bytes)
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
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
        true
    } catch (e: Exception) {
        tmp.delete()
        false
    }
}
