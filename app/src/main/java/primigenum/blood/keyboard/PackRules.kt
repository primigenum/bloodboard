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

    companion object {
        const val RULES_FILE = "rules.json"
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
    }
}
