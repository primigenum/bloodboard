package primigenum.blood.keyboard

import java.io.File

// Pure-JVM immutable index that reproduces the core `is_known` predicate over the
// `rules.json` and `lexicon.txt` of every installed pack. Pack parsing failures are
// tolerated per pack so one corrupt pack never hides the others. No Android imports.
data class PackSource(val rulesJson: String, val lexiconText: String)

/**
 * Digest of the installed pack signatures (catalog order). The service rebuilds the
 * index only when this value changes, even when the active pack stays the same.
 */
internal fun installedPacksDigest(packs: List<InstalledPack>): String =
    packs.joinToString(separator = "\n") { pack ->
        val signature = pack.signature
        "${signature.id}:${signature.version}:${signature.manifestSize}:${signature.manifestModifiedMs}"
    }

class InstalledKnownWords private constructor(private val packs: List<PackIndex>) {

    /** True when any indexed pack knows [word] under its own `rules.json`. */
    fun isKnown(word: String): Boolean {
        if (word.isEmpty()) return false
        for (pack in packs) {
            if (pack.isKnown(word)) return true
        }
        return false
    }

    companion object {
        const val RULES_FILE = "rules.json"
        const val LEXICON_FILE = "lexicon.txt"
        const val MAX_RULES_BYTES = 64L * 1024L
        const val MAX_LEXICON_BYTES = 2L * 1024L * 1024L

        val EMPTY = InstalledKnownWords(emptyList())

        fun fromPackSources(sources: List<PackSource>): InstalledKnownWords {
            if (sources.isEmpty()) return EMPTY
            val packs = ArrayList<PackIndex>(sources.size)
            for (source in sources) {
                val pack = PackIndex.parse(source.rulesJson, source.lexiconText) ?: continue
                packs.add(pack)
            }
            return if (packs.isEmpty()) EMPTY else InstalledKnownWords(packs)
        }

        fun fromPackDirectories(dirs: List<File>): InstalledKnownWords {
            if (dirs.isEmpty()) return EMPTY
            val packs = ArrayList<PackIndex>(dirs.size)
            for (dir in dirs) {
                val rules = readBounded(File(dir, RULES_FILE), MAX_RULES_BYTES) ?: continue
                val lexicon = readBounded(File(dir, LEXICON_FILE), MAX_LEXICON_BYTES) ?: continue
                val pack = PackIndex.parse(rules, lexicon) ?: continue
                packs.add(pack)
            }
            return if (packs.isEmpty()) EMPTY else InstalledKnownWords(packs)
        }

        private fun readBounded(file: File, maxBytes: Long): String? {
            return try {
                if (!file.isFile) return null
                val length = file.length()
                if (length <= 0L || length > maxBytes) return null
                file.readText(Charsets.UTF_8)
            } catch (e: Exception) {
                null
            }
        }
    }
}

private enum class KnownCase { LOWER, CAPITALIZED, UPPER, MIXED }

private class KnownRules(
    val foldMap: Map<Int, String>,
    val upper: Map<Int, Int>,
    val lower: Set<Int>,
    val upperScalars: Set<Int>,
    val wordChars: Set<Int>,
    val acceptCapitalized: Boolean,
    val acceptUppercase: Boolean,
    val pluralRules: List<Pair<String, String>>,
) {
    fun fold(s: String): String {
        var changed = false
        val out = StringBuilder(s.length)
        var index = 0
        while (index < s.length) {
            val cp = s.codePointAt(index)
            index += Character.charCount(cp)
            val replacement = foldMap[cp]
            if (replacement != null) {
                changed = true
                out.append(replacement)
            } else {
                out.appendCodePoint(cp)
            }
        }
        return if (changed) out.toString() else s
    }

    fun upperScalar(cp: Int): Int = upper[cp] ?: cp

    fun isWordChar(cp: Int): Boolean = wordChars.contains(cp)

    fun casePattern(s: String): KnownCase {
        var seen = 0
        var allLower = true
        var allUpper = true
        var firstUpper = false
        var restLower = true
        var index = 0
        while (index < s.length) {
            val cp = s.codePointAt(index)
            index += Character.charCount(cp)
            if (upperScalars.contains(cp)) {
                seen++
                allLower = false
                if (seen == 1) firstUpper = true else restLower = false
            } else if (lower.contains(cp)) {
                seen++
                allUpper = false
            }
        }
        return when {
            seen == 0 -> KnownCase.MIXED
            allUpper -> KnownCase.UPPER
            allLower -> KnownCase.LOWER
            firstUpper && restLower && seen > 1 -> KnownCase.CAPITALIZED
            else -> KnownCase.MIXED
        }
    }

    fun applyCase(word: String, pattern: KnownCase): String = when (pattern) {
        KnownCase.LOWER, KnownCase.MIXED -> word
        KnownCase.UPPER -> {
            val out = StringBuilder(word.length)
            var index = 0
            while (index < word.length) {
                val cp = word.codePointAt(index)
                index += Character.charCount(cp)
                out.appendCodePoint(upperScalar(cp))
            }
            out.toString()
        }
        KnownCase.CAPITALIZED -> {
            val out = StringBuilder(word.length)
            var done = false
            var index = 0
            while (index < word.length) {
                val cp = word.codePointAt(index)
                index += Character.charCount(cp)
                if (!done && (lower.contains(cp) || upperScalars.contains(cp))) {
                    out.appendCodePoint(upperScalar(cp))
                    done = true
                } else {
                    out.appendCodePoint(cp)
                }
            }
            out.toString()
        }
    }

    // Mirrors the core token predicate: a hyphen only joins two word scalars.
    fun isValidToken(s: String): Boolean {
        if (s.isEmpty()) return false
        val count = s.codePointCount(0, s.length)
        var idx = 0
        var prevWasWord = false
        var index = 0
        while (index < s.length) {
            val cp = s.codePointAt(index)
            index += Character.charCount(cp)
            if (cp == HYPHEN) {
                if (!(prevWasWord && idx + 1 < count)) return false
                prevWasWord = false
            } else if (isWordChar(cp)) {
                prevWasWord = true
            } else {
                return false
            }
            idx++
        }
        return prevWasWord
    }

    companion object {
        private const val HYPHEN = 45
        private const val EQUALS = 61

        fun parse(json: String): KnownRules? {
            val root = try {
                MiniJson.parse(json) as? Map<*, *>
            } catch (e: JsonParseException) {
                null
            } ?: return null
            val schemaVersion = root["schema_version"] as? Long ?: return null
            if (schemaVersion != 1L) return null
            val chars = root["word_chars"] as? String ?: return null
            if (chars.isEmpty() || chars.indexOf('=') >= 0) return null
            val foldPairs = parsePairs(root["fold"]) ?: return null
            if (foldPairs.isEmpty()) return null
            for ((from, to) in foldPairs) {
                if (from.codePointCount(0, from.length) != 1 || to.isEmpty()) return null
            }
            if (root.containsKey("prefix_fold")) {
                val prefixPairs = parsePairs(root["prefix_fold"]) ?: return null
                for ((from, to) in prefixPairs) {
                    if (from.codePointCount(0, from.length) != 1 || to.isEmpty()) return null
                }
            }
            val upperPairs = parsePairs(root["upper"]) ?: return null
            if (upperPairs.isEmpty()) return null
            for ((from, to) in upperPairs) {
                if (from.codePointCount(0, from.length) != 1) return null
                if (to.codePointCount(0, to.length) != 1) return null
                if (to.codePointAt(0) == EQUALS) return null
            }
            val pluralPairs = parsePairs(root["plural_rules"]) ?: return null
            for ((from, _) in pluralPairs) {
                if (from.isEmpty()) return null
            }
            val acceptCapitalized = root["accept_capitalized"] as? Boolean ?: return null
            val acceptUppercase = root["accept_uppercase"] as? Boolean ?: return null
            val accentEditCost = root["accent_edit_cost"] as? Long ?: return null
            if (accentEditCost <= 0L) return null
            val maxSuggestions = root["max_suggestions"] as? Long ?: return null
            if (maxSuggestions <= 0L || maxSuggestions > 64L) return null
            val maxEditsCap = root["max_edits_cap"] as? Long ?: return null
            if (maxEditsCap <= 0L || maxEditsCap > 8L) return null

            val foldMap = HashMap<Int, String>(foldPairs.size * 2)
            for ((from, to) in foldPairs) {
                foldMap.putIfAbsent(from.codePointAt(0), to)
            }
            val upper = HashMap<Int, Int>(upperPairs.size * 2)
            val lower = HashSet<Int>(upperPairs.size * 2)
            val upperScalars = HashSet<Int>(upperPairs.size * 2)
            for ((from, to) in upperPairs) {
                val fromCp = from.codePointAt(0)
                val toCp = to.codePointAt(0)
                upper.putIfAbsent(fromCp, toCp)
                lower.add(fromCp)
                upperScalars.add(toCp)
            }
            val wordChars = HashSet<Int>(chars.length * 2)
            var index = 0
            while (index < chars.length) {
                val cp = chars.codePointAt(index)
                index += Character.charCount(cp)
                wordChars.add(cp)
                wordChars.add(upper[cp] ?: cp)
            }
            return KnownRules(
                foldMap = foldMap,
                upper = upper,
                lower = lower,
                upperScalars = upperScalars,
                wordChars = wordChars,
                acceptCapitalized = acceptCapitalized,
                acceptUppercase = acceptUppercase,
                pluralRules = pluralPairs,
            )
        }

        private fun parsePairs(value: Any?): List<Pair<String, String>>? {
            val list = value as? List<*> ?: return null
            val out = ArrayList<Pair<String, String>>(list.size)
            for (item in list) {
                val obj = item as? Map<*, *> ?: return null
                val from = obj["from"] as? String ?: return null
                val to = obj["to"] as? String ?: return null
                out.add(from to to)
            }
            return out
        }
    }
}

private class PackIndex private constructor(
    private val rules: KnownRules,
    private val surfaces: Map<String, String>,
    private val extraSurfaces: Map<String, List<String>>,
) {
    fun isKnown(word: String): Boolean {
        if (word.isEmpty()) return false
        val key = rules.fold(word)
        val surface = surfaces[key]
        if (surface != null) {
            if (surface == word) return true
            val extras = extraSurfaces[key]
            if (extras != null && extras.contains(word)) return true
            val pattern = rules.casePattern(word)
            if (pattern == KnownCase.CAPITALIZED && rules.acceptCapitalized) {
                if (rules.applyCase(surface, pattern) == word) return true
                if (extras != null && extras.any { rules.applyCase(it, pattern) == word }) return true
            } else if (pattern == KnownCase.UPPER && rules.acceptUppercase) {
                if (rules.applyCase(surface, pattern) == word) return true
                if (extras != null && extras.any { rules.applyCase(it, pattern) == word }) return true
            }
        }
        for ((from, to) in rules.pluralRules) {
            if (key.endsWith(from)) {
                val stem = key.substring(0, key.length - from.length) + to
                if (stem.isNotEmpty() && surfaces.containsKey(stem)) return true
            }
        }
        return false
    }

    companion object {
        fun parse(rulesJson: String, lexiconText: String): PackIndex? {
            val rules = KnownRules.parse(rulesJson) ?: return null
            val estimated = (lexiconText.length / 8).coerceAtLeast(16)
            val surfaces = HashMap<String, String>(estimated)
            var extras: HashMap<String, ArrayList<String>>? = null
            var hasWords = false
            var start = 0
            while (start <= lexiconText.length) {
                val newline = lexiconText.indexOf('\n', start)
                val raw = if (newline < 0) {
                    lexiconText.substring(start)
                } else {
                    lexiconText.substring(start, newline)
                }
                start = if (newline < 0) lexiconText.length + 1 else newline + 1
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                if (tab < 0 || tab != line.lastIndexOf('\t')) return null
                val word = line.substring(0, tab).trim()
                val freqText = line.substring(tab + 1).trim()
                if (!rules.isValidToken(word)) return null
                val freq = parseU64(freqText) ?: return null
                if (freq > MAX_WORD_FREQ) return null
                val key = rules.fold(word)
                val existing = surfaces[key]
                if (existing == null) {
                    surfaces[key] = word
                } else if (existing != word) {
                    val map = extras ?: HashMap<String, ArrayList<String>>().also { extras = it }
                    val list = map[key]
                    if (list == null) {
                        val created = ArrayList<String>(2)
                        created.add(word)
                        map[key] = created
                    } else if (!list.contains(word)) {
                        list.add(word)
                    }
                }
                hasWords = true
            }
            if (!hasWords) return null
            val immutableExtras: Map<String, List<String>> =
                extras?.mapValues { entry -> entry.value.toList() } ?: emptyMap()
            return PackIndex(rules, surfaces, immutableExtras)
        }

        private const val MAX_WORD_FREQ = 1_000_000_000_000_000UL

        private fun parseU64(text: String): ULong? {
            if (text.isEmpty()) return null
            var value = 0UL
            for (ch in text) {
                if (ch !in '0'..'9') return null
                val digit = (ch - '0').toULong()
                if (value > (ULong.MAX_VALUE - digit) / 10UL) return null
                value = value * 10UL + digit
            }
            return value
        }
    }
}
