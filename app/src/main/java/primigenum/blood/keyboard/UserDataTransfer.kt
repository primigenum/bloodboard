package primigenum.blood.keyboard

// Pure-JVM export/import logic for the lexicon and learning files. Nothing here
// writes to disk: callers show counts/errors and persist only after confirmation.
// No Android imports.

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.Locale

class UserDataImportException(message: String) : Exception(message)

data class LexiconImportResult(
    val words: List<String>,
    val added: Int,
    val existing: Int,
    val resultWords: Int,
    val error: String?,
    // Non-empty lines ignored because the word failed validation (spaces, controls, >32 scalars).
    val invalid: Int = 0,
    // Non-empty lines read from the file (header and blank lines excluded).
    val totalRead: Int = 0,
)

data class LearningImportResult(
    val rows: List<LearningEntry>,
    val added: Int,
    val updated: Int,
    val resultRows: Int,
    val error: String?,
)

object UserDataTransfer {
    const val MAX_IMPORT_BYTES = 4 * 1024 * 1024
    const val MAX_IMPORT_LINES = 20_000

    internal const val LEXICON_HEADER_ERROR =
        "Cabecera de diccionario no reconocida (se esperaba ${UserLexiconStore.HEADER})"
    private const val HEADER_ERROR_LEARNING =
        "Cabecera de aprendizaje no reconocida (se esperaba ${LearningStore.HEADER} o ${LearningStore.LEGACY_HEADER_V1})"

    // Reads the whole stream within both limits and decodes strict UTF-8. Does not
    // close the stream; callers own it.
    fun readBoundedUtf8(
        input: InputStream,
        maxBytes: Int = MAX_IMPORT_BYTES,
        maxLines: Int = MAX_IMPORT_LINES,
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            total += read
            if (total > maxBytes) {
                throw UserDataImportException(
                    "El fichero supera el tamaño máximo permitido ($maxBytes bytes)",
                )
            }
            out.write(buffer, 0, read)
        }
        val text = decodeStrictUtf8(out.toByteArray())
        if (countLines(text) > maxLines) {
            throw UserDataImportException(
                "El fichero supera el límite de $maxLines líneas",
            )
        }
        return text
    }

    fun exportLexicon(words: List<String>): String = UserLexiconStore.format(words)

    fun exportLearning(entries: List<LearningEntry>): String = LearningStore.format(entries)

    // Lines are decoded with CRLF or LF; empty lines are ignored, invalid words are
    // counted in `invalid` and dropped, and duplicate folded keys (case and ES vowel
    // accents, keeping ñ) count as `existing` (first surface wins, with current words
    // taking precedence). Exceeding UserLexiconStore.MAX_WORDS returns an error
    // without partial words.
    fun importLexicon(
        current: List<String>,
        text: String,
        rules: PackRules? = null,
    ): LexiconImportResult {
        val lines = text.split('\n')
        val header = lines.firstOrNull()?.removeSuffix("\r") ?: ""
        if (header != UserLexiconStore.HEADER) {
            return LexiconImportResult(emptyList(), 0, 0, 0, LEXICON_HEADER_ERROR)
        }
        val merged = LinkedHashMap<String, String>()
        for (word in UserLexiconStore.normalize(current)) {
            merged[UserLexiconStore.foldKey(word)] = word
        }
        var added = 0
        var existing = 0
        var invalid = 0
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
            if (merged.containsKey(key)) {
                existing++
            } else {
                merged[key] = line
                added++
                if (merged.size > UserLexiconStore.MAX_WORDS) {
                    return LexiconImportResult(
                        words = emptyList(),
                        added = 0,
                        existing = 0,
                        resultWords = 0,
                        error = "El diccionario resultante supera el máximo de " +
                            "${UserLexiconStore.MAX_WORDS} palabras (${merged.size})",
                    )
                }
            }
        }
        val words = merged.values.toList()
        return LexiconImportResult(
            words = words,
            added = added,
            existing = existing,
            resultWords = words.size,
            error = null,
            invalid = invalid,
            totalRead = totalRead,
        )
    }

    // Accepts blood-learning-v2 or blood-learning-v1 (legacy rows are dated with
    // nowEpochDay), tolerating CRLF. The imported rows go through LearningStore.parse
    // (validation, expiry, blocklist, duplicate merge, pruning) and are merged with
    // the normalized current rows using the store's canonical policy. `added` and
    // `updated` count imported keys absent from / present in the effective current
    // rows (valid, fresh and not blocked) before merging.
    fun importLearning(
        current: List<LearningEntry>,
        text: String,
        nowEpochDay: Long,
        blockedWords: Set<String> = emptySet(),
        rules: PackRules? = null,
    ): LearningImportResult {
        val normalizedText = text.replace("\r\n", "\n")
        val firstLine = normalizedText.substringBefore('\n')
        if (firstLine != LearningStore.HEADER && firstLine != LearningStore.LEGACY_HEADER_V1) {
            return LearningImportResult(emptyList(), 0, 0, 0, HEADER_ERROR_LEARNING)
        }
        val imported = LearningStore.parse(normalizedText, nowEpochDay, blockedWords, rules)
        val currentRows = LearningStore.normalize(current, nowEpochDay, blockedWords)
        val currentKeys = currentRows.mapTo(HashSet()) { keyOf(it) }
        var added = 0
        var updated = 0
        for (entry in imported) {
            if (keyOf(entry) in currentKeys) updated++ else added++
        }
        val rows = LearningStore.mergeEntries(current, imported, nowEpochDay, blockedWords)
        return LearningImportResult(
            rows = rows,
            added = added,
            updated = updated,
            resultRows = rows.size,
            error = null,
        )
    }

    private data class EntryKey(val prev2: String, val prev1: String, val next: String)

    private fun keyOf(entry: LearningEntry): EntryKey = EntryKey(
        entry.prev2.lowercase(Locale.ROOT),
        entry.prev1.lowercase(Locale.ROOT),
        entry.next.lowercase(Locale.ROOT),
    )

    private fun decodeStrictUtf8(bytes: ByteArray): String {
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            throw UserDataImportException("El fichero no está codificado en UTF-8 válido")
        }
    }

    // A trailing newline terminates the last line instead of starting an empty one.
    private fun countLines(text: String): Int {
        if (text.isEmpty()) return 0
        val newlines = text.count { it == '\n' }
        return if (text.endsWith('\n')) newlines else newlines + 1
    }
}
