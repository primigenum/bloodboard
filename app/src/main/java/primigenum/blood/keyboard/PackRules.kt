package primigenum.blood.keyboard

import java.io.File

// Pure-JVM tokenization rules loaded from the installed pack `rules.json`. No Android
// imports so the parser and character predicates can be unit-tested on the JVM.
class PackRules private constructor(private val wordChars: Set<Char>) {

    /** Accepts the pack's lowercase word chars, their uppercase forms and `’` when `'` is valid. */
    fun isWordChar(c: Char): Boolean {
        if (c in wordChars) return true
        if (c == '\u2019' && '\'' in wordChars) return true
        if (c.lowercaseChar() in wordChars) return true
        return c.uppercaseChar() in wordChars
    }

    /** A token is a non-empty run of word chars joined by internal hyphens. */
    fun isValidToken(token: String): Boolean = isValidToken(token) { isWordChar(it) }

    companion object {
        const val RULES_FILE = "rules.json"
        const val HYPHEN = '-'
        private const val MAX_RULES_BYTES = 64L * 1024L

        fun parse(json: String): PackRules? {
            val root = try {
                MiniJson.parse(json)
            } catch (e: JsonParseException) {
                return null
            }
            val obj = root as? Map<*, *> ?: return null
            val chars = obj["word_chars"] as? String ?: return null
            if (chars.isEmpty()) return null
            return PackRules(chars.toSet())
        }

        fun load(file: File): PackRules? {
            if (!file.isFile) return null
            return try {
                if (file.length() <= 0L || file.length() > MAX_RULES_BYTES) {
                    null
                } else {
                    parse(file.readText(Charsets.UTF_8))
                }
            } catch (e: Exception) {
                null
            }
        }

        /** Loads the installed pack rules; invalid ids or missing files yield null. */
        fun forPack(filesDir: File, packId: String): PackRules? {
            if (!PackCatalog.ID_PATTERN.matches(packId)) return null
            return load(File(PackStore.packDir(filesDir, packId), RULES_FILE))
        }

        /**
         * Hyphens are never word chars: only a hyphen strictly between two word chars
         * belongs to the token, so leading, trailing and doubled hyphens split words.
         */
        fun isValidToken(token: String, isWordChar: (Char) -> Boolean): Boolean {
            if (token.isEmpty()) return false
            var previousWasWordChar = false
            for (index in token.indices) {
                val c = token[index]
                if (c == HYPHEN) {
                    if (!previousWasWordChar || index == token.length - 1) return false
                    previousWasWordChar = false
                    continue
                }
                if (!isWordChar(c)) return false
                previousWasWordChar = true
            }
            return previousWasWordChar
        }

        /**
         * Fallback without pack rules: Unicode letters joined by internal hyphens, no
         * apostrophes. Supplementary letters (surrogate pairs) are valid code points.
         */
        fun isValidFallbackToken(token: String): Boolean {
            if (token.isEmpty()) return false
            var index = 0
            var previousWasLetter = false
            while (index < token.length) {
                val codePoint = token.codePointAt(index)
                val step = Character.charCount(codePoint)
                if (codePoint == HYPHEN.code) {
                    if (!previousWasLetter || index + step >= token.length) return false
                    previousWasLetter = false
                } else if (Character.isLetter(codePoint)) {
                    previousWasLetter = true
                } else {
                    return false
                }
                index += step
            }
            return previousWasLetter
        }
    }
}
