package primigenum.blood.keyboard

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

// Pure suggestion logic: editor flags, context parsing, request planning, chip
// selection, autocorrection gating and wire decoding. No Android imports so every
// decision is testable on the JVM.

data class EditorFlags(
    val noSuggestions: Boolean = false,
    val noPersonalizedLearning: Boolean = false,
    val editable: Boolean = true,
) {
    companion object {
        // Same bit values as EditorInfo.IME_FLAG_NO_SUGGESTIONS and IME_FLAG_NO_PERSONALIZED_LEARNING.
        const val FLAG_NO_SUGGESTIONS = 0x00080000
        const val FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

        // InputType bit values mirrored locally so this file stays Android-free.
        private const val TYPE_MASK_CLASS = 0x0000000f
        private const val TYPE_CLASS_TEXT = 0x00000001
        private const val TYPE_CLASS_NUMBER = 0x00000002
        private const val TYPE_MASK_VARIATION = 0x00000ff0
        private const val TYPE_NUMBER_VARIATION_PASSWORD = 0x00000010
        private const val TYPE_TEXT_VARIATION_URI = 0x00000010
        private const val TYPE_TEXT_VARIATION_EMAIL_ADDRESS = 0x00000020
        private const val TYPE_TEXT_VARIATION_EMAIL_SUBJECT = 0x00000030
        private const val TYPE_TEXT_VARIATION_PASSWORD = 0x00000080
        private const val TYPE_TEXT_VARIATION_VISIBLE_PASSWORD = 0x00000090
        private const val TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS = 0x000000d0
        private const val TYPE_TEXT_VARIATION_WEB_PASSWORD = 0x000000e0
        private const val TYPE_TEXT_FLAG_NO_SUGGESTIONS = 0x00080000

        /**
         * An editor can disable suggestions through either source: imeOptions carries the
         * IME no-suggestions flag, while inputType carries TYPE_TEXT_FLAG_NO_SUGGESTIONS
         * and marks password (including number_password), email and URI fields through its
         * variation. Both must hide suggestions so restricted fields never receive
         * corrections.
         */
        fun from(imeOptions: Int, inputType: Int): EditorFlags = EditorFlags(
            noSuggestions = (imeOptions and FLAG_NO_SUGGESTIONS) != 0 ||
                (inputType and TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0 ||
                isRestrictedText(inputType),
            noPersonalizedLearning = (imeOptions and FLAG_NO_PERSONALIZED_LEARNING) != 0,
            editable = isEditableInputType(inputType),
        )

        /** Keeps callers that only have imeOptions (or none) on the same flag decoding path. */
        fun fromImeOptions(imeOptions: Int): EditorFlags = from(imeOptions, TYPE_CLASS_TEXT)

        /** TYPE_NULL (class 0) marks a non-editable field; any typed class accepts text input. */
        private fun isEditableInputType(inputType: Int): Boolean =
            (inputType and TYPE_MASK_CLASS) != 0

        private fun isRestrictedText(inputType: Int): Boolean {
            val inputClass = inputType and TYPE_MASK_CLASS
            val variation = inputType and TYPE_MASK_VARIATION
            if (inputClass == TYPE_CLASS_NUMBER) return variation == TYPE_NUMBER_VARIATION_PASSWORD
            if (inputClass != TYPE_CLASS_TEXT) return false
            return when (variation) {
                TYPE_TEXT_VARIATION_PASSWORD,
                TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                TYPE_TEXT_VARIATION_WEB_PASSWORD,
                TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                TYPE_TEXT_VARIATION_EMAIL_SUBJECT,
                TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS,
                TYPE_TEXT_VARIATION_URI,
                -> true
                else -> false
            }
        }
    }
}

enum class SuggestionKind { CORRECTION, SPLIT, PREFIX, NEXT_WORD, ADD_WORD }

/**
 * Source dictionary of a suggestion, carried by the core wire (`p`/`u`/`l`) and by the
 * trace JSON (`pack`/`user`/`learned`/`unknown`). Unknown covers an absent column (old
 * core or old traces) and any unexpected code.
 */
enum class ChipOrigin(val traceName: String) {
    PACK("pack"),
    USER("user"),
    LEARNED("learned"),
    UNKNOWN("unknown");

    companion object {
        fun fromWire(code: String?): ChipOrigin = when (code) {
            "p" -> PACK
            "u" -> USER
            "l" -> LEARNED
            else -> UNKNOWN
        }

        fun fromTraceName(name: String?): ChipOrigin =
            entries.firstOrNull { it.traceName == name } ?: UNKNOWN
    }
}

data class SuggestionChip(
    val text: String,
    val kind: SuggestionKind,
    val score: Long = 0L,
    val auto: Boolean = false,
    val origin: ChipOrigin = ChipOrigin.UNKNOWN,
)

/** Row kind of the unknown-word menu; candidate kinds mirror the engine groups. */
enum class WordMenuItemKind { CORRECTION, SPLIT, PREFIX, ADD_WORD, DISMISS }

/**
 * One row of the pure unknown-word menu. [text] is the candidate (or the typed word
 * for ADD_WORD; empty for DISMISS) and [label] is the visible Spanish text centralized
 * in [SuggestionPolicy] so the view (K27c) only draws rows.
 */
data class WordMenuItem(
    val kind: WordMenuItemKind,
    val text: String,
    val label: String,
    val score: Long = 0L,
    val auto: Boolean = false,
    val origin: ChipOrigin = ChipOrigin.UNKNOWN,
)

/** Unknown-word mark and full menu kept while the current word is unknown and actionable. */
data class UnknownWordState(
    val word: String,
    val menu: List<WordMenuItem>,
)

/** One parsed line of the extended `suggest_ex` wire (kind, text, score, auto, origin). */
data class SuggestExItem(
    val kind: SuggestionKind,
    val text: String,
    val score: Long = 0L,
    val auto: Boolean = false,
    val origin: ChipOrigin = ChipOrigin.UNKNOWN,
)

/** One parsed line of the `next_words` wire (`text` optionally followed by its origin). */
data class NextWord(
    val text: String,
    val origin: ChipOrigin = ChipOrigin.UNKNOWN,
)

/** Parsed words around the cursor: `lastWord` is the immediately previous word (prev1)
 *  and `prevWord` is the one before that (prev2). */
data class TextContext(
    val currentWord: String,
    val prevWord: String,
    val lastWord: String,
    val wordOverflow: Boolean = false,
)

object TextContextParser {
    const val MAX_WORD_CHARS = 32

    /**
     * Lookbehind window wide enough for two full previous words of [MAX_WORD_CHARS]
     * scalars, a full current word, and their separators: 3 * 32 + 4 = 100. A narrower
     * window truncates prev1/prev2 when long words surround the caret.
     */
    const val LOOKBEHIND_CHARS = 100
    private val SENTENCE_BREAKS = setOf('.', '!', '?', '\u2026', '\n', '\r')

    fun isWordChar(c: Char, rules: PackRules? = null): Boolean =
        if (rules != null) rules.isWordChar(c) else c.isLetter()

    fun isSentenceBreak(c: Char): Boolean = c in SENTENCE_BREAKS

    /**
     * True when the character at [index] belongs to a token: a word char, or a hyphen
     * flanked by word chars on both sides (internal compound hyphen).
     */
    fun isTokenCharAt(text: CharSequence, index: Int, rules: PackRules? = null): Boolean {
        if (index !in text.indices) return false
        val c = text[index]
        if (isWordChar(c, rules)) return true
        if (c != PackRules.HYPHEN) return false
        return index > 0 && index + 1 < text.length &&
            isWordChar(text[index - 1], rules) && isWordChar(text[index + 1], rules)
    }

    /**
     * True when [text] continues the current token at [index]: a word char, or a hyphen
     * followed by a word char (a compound hyphen typed at the caret).
     */
    fun isTokenContinuation(text: CharSequence?, index: Int = 0, rules: PackRules? = null): Boolean {
        if (text == null || index !in text.indices) return false
        if (isWordChar(text[index], rules)) return true
        return text[index] == PackRules.HYPHEN &&
            index + 1 < text.length &&
            isWordChar(text[index + 1], rules)
    }

    /** True when a hyphen after the active composition joins it as an internal hyphen. */
    fun joinsCompositionWithHyphen(composition: String, rules: PackRules? = null): Boolean =
        composition.isNotEmpty() && isWordChar(composition[composition.length - 1], rules)

    fun parse(beforeCursor: String, rules: PackRules? = null): TextContext {
        val bounded = if (beforeCursor.length > LOOKBEHIND_CHARS) {
            beforeCursor.takeLast(LOOKBEHIND_CHARS)
        } else {
            beforeCursor
        }
        var start = bounded.length
        while (start > 0 && isTokenCharAt(bounded, start - 1, rules)) start--
        val rawCurrent = bounded.substring(start)
        val overflow = rawCurrent.codePointCount(0, rawCurrent.length) > MAX_WORD_CHARS
        val current = if (rawCurrent.length > MAX_WORD_CHARS) {
            rawCurrent.takeLast(MAX_WORD_CHARS)
        } else {
            rawCurrent
        }
        val prefix = if (current.isNotEmpty()) bounded.substring(0, start) else bounded
        // Sentence terminators (including closing quotes/brackets after them) stop context
        // inheritance, while commas and colons keep the previous words.
        val sentence = prefix.substring(lastSentenceBreak(prefix) + 1)
        val words = extractLastWords(sentence, 2, rules)
        return TextContext(
            currentWord = current,
            prevWord = words.getOrNull(1) ?: "",
            lastWord = words.getOrNull(0) ?: "",
            wordOverflow = overflow,
        )
    }

    /** True when the text after the cursor continues the current word. */
    fun isMidWord(textAfterCursor: String?, rules: PackRules? = null): Boolean =
        isTokenContinuation(textAfterCursor, 0, rules)

    private fun lastSentenceBreak(text: String): Int {
        for (i in text.length - 1 downTo 0) {
            if (text[i] in SENTENCE_BREAKS) return i
        }
        return -1
    }

    /** Most recent committed words first, skipping non-word separators. */
    fun extractLastWords(text: String, limit: Int, rules: PackRules? = null): List<String> {
        val result = ArrayList<String>(limit)
        var i = text.length
        while (i > 0 && result.size < limit) {
            while (i > 0 && !isTokenCharAt(text, i - 1, rules)) i--
            if (i == 0) break
            val end = i
            while (i > 0 && isTokenCharAt(text, i - 1, rules)) i--
            var word = text.substring(i, end)
            if (word.length > MAX_WORD_CHARS) word = word.takeLast(MAX_WORD_CHARS)
            result.add(word)
        }
        return result
    }
}

sealed class SuggestionRequest {
    object None : SuggestionRequest()
    /**
     * [wantCorrections] drives `C` generation in the engine and correction chips; applying
     * a correction automatically on a boundary is gated separately by the user setting.
     */
    data class ForWord(
        val word: String,
        val wantCorrections: Boolean,
        val prev: String = "",
        val prev2: String = "",
    ) : SuggestionRequest()
    data class ForNextWord(val prev: String, val current: String) : SuggestionRequest()
}

data class EngineResult(
    val corrections: List<SuggestExItem> = emptyList(),
    val splits: List<SuggestExItem> = emptyList(),
    val prefixes: List<SuggestExItem> = emptyList(),
    val nextWords: List<NextWord> = emptyList(),
    val known: Boolean = false,
    // False when the result does not come from a complete engine run (handle not ready,
    // None request, backend exception or isKnown failure). Default true keeps test
    // fixtures that model a valid run; unknown-word marking requires complete results.
    val complete: Boolean = true,
)

object SuggestionPolicy {
    const val MAX_SUGGESTIONS = 3
    const val MIN_AUTOCORRECT_LENGTH = 4
    /** Shortest typed word that asks the engine for contextual corrections. */
    const val MIN_CORRECTION_SCALARS = 2
    private const val MIN_ADD_WORD_SCALARS = 2

    /**
     * Relative confidence floor inside one kind: a candidate scoring below
     * [MIN_RELATIVE_CONFIDENCE_NUMERATOR]/[MIN_RELATIVE_CONFIDENCE_DENOMINATOR] of the
     * best score of its own kind is hidden. Scores are not comparable across kinds
     * (C ~1e14 with internal margin >0.9, S <=1e6 with margin >0.9, P contextual
     * 1e9*p or raw frequency where dispersion is real), so the filter runs per kind.
     * A top score of 0 means an unknown scale (test fixtures) and filters nothing.
     */
    const val MIN_RELATIVE_CONFIDENCE_NUMERATOR = 1L
    const val MIN_RELATIVE_CONFIDENCE_DENOMINATOR = 10L

    fun plan(
        context: TextContext,
        flags: EditorFlags,
        suggestionsEnabled: Boolean = true,
    ): SuggestionRequest {
        if (!suggestionsEnabled) return SuggestionRequest.None
        if (flags.noSuggestions) return SuggestionRequest.None
        if (!flags.editable) return SuggestionRequest.None
        val wordScalars = context.currentWord.codePointCount(0, context.currentWord.length)
        if (context.wordOverflow || wordScalars > TextContextParser.MAX_WORD_CHARS) {
            return SuggestionRequest.None
        }
        if (context.currentWord.isNotEmpty()) {
            // Corrections are requested and shown from two scalars whenever suggestions are
            // allowed, even with automatic replacement off or after a deletion; the engine
            // decides contextual short corrections and applying on a boundary still requires
            // MIN_AUTOCORRECT_LENGTH in shouldApplyCorrection.
            return SuggestionRequest.ForWord(
                context.currentWord,
                wordScalars >= MIN_CORRECTION_SCALARS,
                context.lastWord,
                context.prevWord,
            )
        }
        if (context.lastWord.isNotEmpty()) {
            return SuggestionRequest.ForNextWord(context.prevWord, context.lastWord)
        }
        return SuggestionRequest.None
    }

    /**
     * The typed word is already a valid prefix of a longer completion, so it is not a typo
     * worth replacing (e.g. "hol" before "hola", "est" before "este", "rar" before "raras").
     */
    fun hasValidCompletion(word: String, prefixSuggestions: List<String>): Boolean =
        prefixSuggestions.any { it.length > word.length && it.startsWith(word) }

    private fun prefixTexts(result: EngineResult): List<String> = result.prefixes.map { it.text }

    /** A correction that only appends characters to the typed word (missing ending/plural). */
    internal fun isPurePrefixExtension(word: String, candidate: String): Boolean =
        candidate.length > word.length && candidate.startsWith(word, ignoreCase = true)

    /**
     * A pure extension correction is shadowed while a strictly longer completion extends the
     * same typed word: the longer `P` already covers that intent, so the extension must not
     * crowd it out of the strip or autocorrect the boundary.
     */
    internal fun isShadowedExtension(
        word: String,
        candidate: String,
        prefixes: List<String>,
    ): Boolean =
        isPurePrefixExtension(word, candidate) &&
            prefixes.any { it.length > candidate.length && it.startsWith(word, ignoreCase = true) }

    internal fun isAllowedCorrection(
        word: String,
        item: SuggestExItem,
        prefixes: List<String>,
    ): Boolean {
        if (item.text.isEmpty() || item.text == word) return false
        if (isShadowedExtension(word, item.text, prefixes)) return false
        if (!hasValidCompletion(word, prefixes)) return true
        return item.text in prefixes
    }

    /**
     * Top engine correction that should be cached, shown as the red chip and applied on a
     * word boundary: none when an unrelated correction competes with a valid completion
     * extending the typed word, but a completion also proposed as the correction (for
     * example a typo `transcripcione` -> `transcripciones`) stays a correction. Only the
     * top `C` item is considered, so its `auto` flag is the only autocorrection gate.
     */
    fun effectiveCorrection(word: String, result: EngineResult): SuggestExItem? {
        val top = result.corrections.firstOrNull() ?: return null
        return top.takeIf { isAllowedCorrection(word, it, prefixTexts(result)) }
    }

    /**
     * Drops candidates below [MIN_RELATIVE_CONFIDENCE_NUMERATOR]/
     * [MIN_RELATIVE_CONFIDENCE_DENOMINATOR] of the best score of their own kind. The top
     * of a kind always survives and a kind whose top score is 0 (unknown scale) is not
     * filtered, so normal states never lose their only suggestion. The floor is compared
     * as an integer threshold (numerator is 1) instead of cross-multiplying, so wire
     * scores up to [Long.MAX_VALUE] cannot overflow into a negative product.
     */
    fun filterConfident(items: List<SuggestExItem>): List<SuggestExItem> {
        if (items.size <= 1) return items
        val top = items.maxOf { it.score }
        if (top <= 0L) return items
        val threshold = top / MIN_RELATIVE_CONFIDENCE_DENOMINATOR +
            if (top % MIN_RELATIVE_CONFIDENCE_DENOMINATOR == 0L) 0L else 1L
        return items.filter { it.score >= threshold }
    }

    /**
     * Defensive mode invariant: next-word predictions never share a strip with word
     * chips. A mixed list keeps the word mode (CORRECTION/SPLIT/PREFIX/ADD_WORD) and
     * drops NEXT_WORD; a pure next-word or pure word list passes through unchanged.
     */
    fun sanitizeStripChips(chips: List<SuggestionChip>): List<SuggestionChip> {
        val hasWord = chips.any { it.kind != SuggestionKind.NEXT_WORD }
        val hasNext = chips.any { it.kind == SuggestionKind.NEXT_WORD }
        if (!hasWord || !hasNext) return chips
        return chips.filter { it.kind != SuggestionKind.NEXT_WORD }
    }

    fun buildChips(
        request: SuggestionRequest,
        result: EngineResult,
        flags: EditorFlags = EditorFlags(),
        suggestionsEnabled: Boolean = true,
        allowAddWord: Boolean = true,
        rules: PackRules? = null,
        compositionActive: Boolean = true,
    ): List<SuggestionChip> {
        val built = when (request) {
            SuggestionRequest.None -> emptyList()
            is SuggestionRequest.ForWord -> {
                val wantsAdd = allowAddWord &&
                    suggestionsEnabled &&
                    !flags.noSuggestions &&
                    !flags.noPersonalizedLearning &&
                    !result.known &&
                    UserLexiconStore.isValidWord(request.word, rules) &&
                    request.word.codePointCount(0, request.word.length) >= MIN_ADD_WORD_SCALARS
                val chips = buildWordChips(request, result, MAX_SUGGESTIONS, compositionActive)
                if (wantsAdd && chips.size < MAX_SUGGESTIONS && chips.none { it.text == request.word }) {
                    chips.add(SuggestionChip(request.word, SuggestionKind.ADD_WORD))
                }
                chips
            }
            is SuggestionRequest.ForNextWord -> {
                val chips = ArrayList<SuggestionChip>()
                val seen = HashSet<String>()
                for (item in result.nextWords) {
                    if (item.text.isEmpty() || !seen.add(item.text)) continue
                    chips.add(SuggestionChip(item.text, SuggestionKind.NEXT_WORD, origin = item.origin))
                    if (chips.size >= MAX_SUGGESTIONS) break
                }
                chips
            }
        }
        return sanitizeStripChips(built)
    }

    /**
     * Fixed three-slot strip: centre is the most likely suggestion, right holds new-word
     * chips (NEXT_WORD/ADD_WORD) and left holds the rest (CORRECTION/SPLIT/PREFIX). Input
     * order is kept within each side, extra chips are ignored and the input is not mutated.
     */
    fun placeInSlots(chips: List<SuggestionChip>): List<SuggestionChip?> {
        // Layout only: prefix eligibility already happened in buildWordChips with the
        // real composition state, so the strip never second-guesses the input.
        val visible = sanitizeStripChips(chips)
        val slots = arrayOfNulls<SuggestionChip>(SuggestionStrip.SLOT_COUNT)
        slots[1] = visible.getOrNull(0)
        val limit = minOf(visible.size, SuggestionStrip.SLOT_COUNT)
        for (index in 1 until limit) {
            val chip = visible[index]
            val prefersRight =
                chip.kind == SuggestionKind.NEXT_WORD || chip.kind == SuggestionKind.ADD_WORD
            val preferred = if (prefersRight) 2 else 0
            val fallback = 2 - preferred
            when {
                slots[preferred] == null -> slots[preferred] = chip
                slots[fallback] == null -> slots[fallback] = chip
                else -> Unit
            }
        }
        return slots.toList()
    }

    /** Visible label of the dismiss row in the unknown-word menu (shared with K27c). */
    const val WORD_MENU_DISMISS_LABEL = "Desistir"

    /** Visible label of the add-to-dictionary row in the unknown-word menu. */
    fun wordMenuAddLabel(word: String): String = "A\u00f1adir \u00ab$word\u00bb al diccionario"

    /**
     * Pure menu for the unknown-word panel: the add-to-dictionary row always comes first
     * (same gating as ADD_WORD, without needing a free strip slot), then all engine
     * candidates in C, S, P order deduplicated by visible text (first kind wins, like
     * buildWordChips) and the dismiss row at the end. Empty when the unknown-word state
     * does not apply, so callers treat empty as "not unknown".
     */
    fun buildWordMenu(
        request: SuggestionRequest,
        result: EngineResult,
        flags: EditorFlags = EditorFlags(),
        suggestionsEnabled: Boolean = true,
        allowAddWord: Boolean = true,
        rules: PackRules? = null,
        compositionActive: Boolean = true,
    ): List<WordMenuItem> {
        if (request !is SuggestionRequest.ForWord) return emptyList()
        if (!suggestionsEnabled || flags.noSuggestions || flags.noPersonalizedLearning) return emptyList()
        if (!allowAddWord || !request.wantCorrections) return emptyList()
        if (!result.complete || result.known) return emptyList()
        val scalars = request.word.codePointCount(0, request.word.length)
        if (scalars < MIN_ADD_WORD_SCALARS || scalars > TextContextParser.MAX_WORD_CHARS) return emptyList()
        if (!UserLexiconStore.isValidWord(request.word, rules)) return emptyList()
        val menu = ArrayList<WordMenuItem>()
        val seen = HashSet<String>()
        menu.add(WordMenuItem(WordMenuItemKind.ADD_WORD, request.word, wordMenuAddLabel(request.word)))
        fun addCandidate(item: SuggestExItem, kind: WordMenuItemKind) {
            if (item.text.isEmpty() || !seen.add(item.text)) return
            menu.add(WordMenuItem(kind, item.text, item.text, item.score, item.auto, item.origin))
        }
        val prefixes = prefixTexts(result)
        for (item in result.corrections) {
            if (isShadowedExtension(request.word, item.text, prefixes)) continue
            addCandidate(item, WordMenuItemKind.CORRECTION)
        }
        for (item in result.splits) addCandidate(item, WordMenuItemKind.SPLIT)
        for (item in result.prefixes) {
            // The typed word is already the title and the ADD_WORD row, never a prefix row.
            // Over a committed word (no active composition) the same strict extension rule
            // as buildWordChips applies: a prefix ChipCommit.decide would ignore is not
            // offered, while with an active composition decide inserts any other prefix.
            if (item.text == request.word) continue
            if (!compositionActive && !isPurePrefixExtension(request.word, item.text)) continue
            addCandidate(item, WordMenuItemKind.PREFIX)
        }
        menu.add(WordMenuItem(WordMenuItemKind.DISMISS, "", WORD_MENU_DISMISS_LABEL))
        return menu
    }

    private fun buildWordChips(
        request: SuggestionRequest.ForWord,
        result: EngineResult,
        limit: Int,
        compositionActive: Boolean = true,
    ): ArrayList<SuggestionChip> {
        val chips = ArrayList<SuggestionChip>()
        val seen = HashSet<String>()
        fun add(item: SuggestExItem, kind: SuggestionKind, auto: Boolean = item.auto): Boolean {
            if (chips.size >= limit) return false
            if (item.text.isEmpty() || !seen.add(item.text)) return false
            chips.add(SuggestionChip(item.text, kind, item.score, auto, item.origin))
            return true
        }
        // Priority correction > split > prefix, deduplicated by visible text
        // (first kind wins). A visible split always keeps a slot: at most limit - 1
        // corrections are taken before it, then the remaining slots fill in the
        // same priority order.
        val prefixes = prefixTexts(result)
        val topCorrection = result.corrections.firstOrNull()
        val effective = if (request.wantCorrections) {
            topCorrection?.takeIf { isAllowedCorrection(request.word, it, prefixes) }
        } else {
            null
        }
        val corrections = if (request.wantCorrections) {
            filterConfident(result.corrections.filter { isAllowedCorrection(request.word, it, prefixes) })
        } else {
            emptyList()
        }
        val splits = filterConfident(result.splits)
        val hasSplit = splits.any { it.text.isNotEmpty() }
        val correctionLimit = if (hasSplit) limit - 1 else limit
        var ci = 0
        while (ci < corrections.size && chips.size < correctionLimit) {
            val item = corrections[ci++]
            add(item, SuggestionKind.CORRECTION, item.auto && item == topCorrection)
        }
        var si = 0
        if (hasSplit) {
            while (si < splits.size) {
                val item = splits[si++]
                if (add(item, SuggestionKind.SPLIT, false)) break
            }
        }
        while (ci < corrections.size) {
            val item = corrections[ci++]
            add(item, SuggestionKind.CORRECTION, item.auto && item == topCorrection)
        }
        while (si < splits.size) {
            val item = splits[si++]
            add(item, SuggestionKind.SPLIT, false)
        }
        // The typed word is never a prefix chip (the engine may echo the exact word), so
        // it cannot set the kind top either; a correction already shown as a chip is not
        // duplicated as a prefix.
        val confidentPrefixes = filterConfident(
            result.prefixes.filter {
                it.text != request.word &&
                    (compositionActive || isPurePrefixExtension(request.word, it.text))
            },
        )
        for (item in confidentPrefixes) {
            if (effective != null && item.text == effective.text) continue
            add(item, SuggestionKind.PREFIX, false)
        }
        return chips
    }

    fun shouldApplyCorrection(
        word: String,
        correction: String?,
        auto: Boolean,
        autocorrectEnabled: Boolean,
        autocorrectSuppressed: Boolean,
        flags: EditorFlags,
    ): Boolean {
        if (flags.noSuggestions) return false
        if (!autocorrectEnabled || autocorrectSuppressed) return false
        if (!auto) return false
        if (word.length < MIN_AUTOCORRECT_LENGTH) return false
        return correction != null && correction.isNotEmpty() && correction != word
    }

    fun commitTextForChip(chip: SuggestionChip): String = when {
        chip.kind == SuggestionKind.ADD_WORD -> chip.text
        chip.text.endsWith(" ") -> chip.text
        else -> chip.text + " "
    }

    /**
     * Signs that attach to a predicted word: the chip's trailing space is removed so
     * `palabra.` stays joined. Openings, straight quotes, hyphen and the rest stay out.
     */
    val ATTACHED_AFTER_PREDICTION: Set<String> = setOf(
        ",",
        ".",
        "?",
        "!",
        ";",
        ":",
        "\u2026",
        ")",
        "]",
        "}",
        "\u00bb",
        "\u201d",
        "\u2019",
    )

    fun attachesAfterPrediction(text: String): Boolean = text in ATTACHED_AFTER_PREDICTION

    /** Visible chip label: ADD_WORD shows `+ Añadir «word»`; others show their text. */
    fun chipLabel(chip: SuggestionChip): String =
        if (chip.kind == SuggestionKind.ADD_WORD) "+ A\u00f1adir \u00ab${chip.text}\u00bb" else chip.text
}

/** Outcome of tapping a chip, kept pure so the service only executes host calls. */
sealed class ChipTapDecision {
    data class Replace(val deleteCount: Int, val text: String) : ChipTapDecision()
    object Ignore : ChipTapDecision()
    object Insert : ChipTapDecision()
}

/**
 * Replacement of a committed word when a C/S chip is tapped outside a composition. The
 * deletion counts UTF-16 code units of the parsed word and only happens when the cursor
 * sits at the word end; mid-word taps are ignored instead of corrupting the text.
 */
object ChipCommit {
    fun decide(
        request: SuggestionRequest,
        chip: SuggestionChip,
        compositionActive: Boolean,
        hasSelection: Boolean,
        cursorAtWordEnd: Boolean,
        midWord: Boolean = false,
        previousTextMatches: Boolean? = null,
        textAfterCursor: String? = null,
        rules: PackRules? = null,
    ): ChipTapDecision {
        if (chip.kind == SuggestionKind.ADD_WORD) return ChipTapDecision.Ignore
        // Selection state outranks composition: a stale chip must never edit selected text.
        if (hasSelection) return ChipTapDecision.Ignore
        if (midWord) return ChipTapDecision.Ignore
        // With an active composition, tapping the typed word as a prefix would reinsert
        // the same word plus a space; other prefix predictions keep the 0.1.29 insert path.
        if (chip.kind == SuggestionKind.PREFIX &&
            compositionActive &&
            request is SuggestionRequest.ForWord &&
            chip.text == request.word
        ) {
            return ChipTapDecision.Ignore
        }
        if (compositionActive) return ChipTapDecision.Insert
        if (request == SuggestionRequest.None) return ChipTapDecision.Ignore
        if (chip.kind == SuggestionKind.PREFIX) {
            // A prefix completion over a committed word must replace it, never insert after
            // it; only a verified word the chip actually extends is safe to edit.
            if (request !is SuggestionRequest.ForWord || request.word.isEmpty()) {
                return ChipTapDecision.Ignore
            }
            if (!cursorAtWordEnd) return ChipTapDecision.Ignore
            if (previousTextMatches == false) return ChipTapDecision.Ignore
            if (request.word.codePointCount(
                    0,
                    request.word.length,
                ) > TextContextParser.MAX_WORD_CHARS
            ) {
                return ChipTapDecision.Ignore
            }
            if (chip.text.length <= request.word.length ||
                !chip.text.startsWith(request.word, ignoreCase = true)
            ) {
                return ChipTapDecision.Ignore
            }
            return ChipTapDecision.Replace(
                deleteCount = request.word.length,
                text = commitTextAtCursor(chip, textAfterCursor, rules),
            )
        }
        if (chip.kind != SuggestionKind.CORRECTION && chip.kind != SuggestionKind.SPLIT) {
            return if (cursorAtWordEnd) ChipTapDecision.Insert else ChipTapDecision.Ignore
        }
        if (request !is SuggestionRequest.ForWord || request.word.isEmpty()) {
            return ChipTapDecision.Insert
        }
        if (!cursorAtWordEnd) return ChipTapDecision.Ignore
        if (previousTextMatches == false) return ChipTapDecision.Ignore
        if (request.word.codePointCount(0, request.word.length) > TextContextParser.MAX_WORD_CHARS) {
            return ChipTapDecision.Ignore
        }
        return ChipTapDecision.Replace(
            deleteCount = request.word.length,
            text = commitTextAtCursor(chip, textAfterCursor, rules),
        )
    }

    /**
     * Closed reason token for a [ChipTapDecision.Ignore] outcome, mirroring [decide]
     * precedence so traces can tell why a chip was rejected. Unreachable branches
     * (where [decide] returns Replace/Insert) collapse to `other`.
     */
    fun ignoreReason(
        request: SuggestionRequest,
        chip: SuggestionChip,
        compositionActive: Boolean,
        hasSelection: Boolean,
        cursorAtWordEnd: Boolean,
        midWord: Boolean = false,
        previousTextMatches: Boolean? = null,
    ): String {
        if (chip.kind == SuggestionKind.ADD_WORD) return "other"
        if (hasSelection) return "selection"
        if (midWord) return "mid_word"
        if (chip.kind == SuggestionKind.PREFIX &&
            compositionActive &&
            request is SuggestionRequest.ForWord &&
            chip.text == request.word
        ) {
            return "prefix_not_extending"
        }
        if (compositionActive) return "other"
        if (request == SuggestionRequest.None) return "other"
        if (chip.kind == SuggestionKind.PREFIX) {
            if (request !is SuggestionRequest.ForWord || request.word.isEmpty()) return "other"
            if (!cursorAtWordEnd) return "cursor_not_word_end"
            if (previousTextMatches == false) return "previous_mismatch"
            if (request.word.codePointCount(
                    0,
                    request.word.length,
                ) > TextContextParser.MAX_WORD_CHARS
            ) {
                return "other"
            }
            if (chip.text.length <= request.word.length ||
                !chip.text.startsWith(request.word, ignoreCase = true)
            ) {
                return "prefix_not_extending"
            }
            return "other"
        }
        if (chip.kind != SuggestionKind.CORRECTION && chip.kind != SuggestionKind.SPLIT) {
            return if (cursorAtWordEnd) "other" else "cursor_not_word_end"
        }
        if (request !is SuggestionRequest.ForWord || request.word.isEmpty()) return "other"
        if (!cursorAtWordEnd) return "cursor_not_word_end"
        if (previousTextMatches == false) return "previous_mismatch"
        if (request.word.codePointCount(
                0,
                request.word.length,
            ) > TextContextParser.MAX_WORD_CHARS
        ) {
            return "other"
        }
        return "other"
    }

    /** True only when the text after the cursor exists and does not continue the word. */
    fun isCursorAtWordEnd(textAfterCursor: String?, rules: PackRules? = null): Boolean {
        if (textAfterCursor == null) return false
        if (textAfterCursor.isEmpty()) return true
        return !TextContextParser.isTokenContinuation(textAfterCursor, 0, rules)
    }

    /** Removes the chip's trailing space when the cursor is already before a separator. */
    fun adjustCommitText(
        text: String,
        chip: SuggestionChip,
        textAfterCursor: String?,
        rules: PackRules? = null,
    ): String {
        if (chip.kind == SuggestionKind.ADD_WORD || !text.endsWith(" ")) return text
        val next = textAfterCursor?.firstOrNull() ?: return text
        return if (TextContextParser.isWordChar(next, rules)) text else text.dropLast(1)
    }

    fun commitTextAtCursor(
        chip: SuggestionChip,
        textAfterCursor: String?,
        rules: PackRules? = null,
    ): String = adjustCommitText(SuggestionPolicy.commitTextForChip(chip), chip, textAfterCursor, rules)

    /** Verifies that the real text before the cursor ends with the parsed word and no more. */
    fun previousWordMatches(
        textBeforeCursor: String?,
        word: String,
        rules: PackRules? = null,
    ): Boolean {
        if (textBeforeCursor == null || word.isEmpty()) return false
        if (!textBeforeCursor.endsWith(word)) return false
        val prefixLength = textBeforeCursor.length - word.length
        if (prefixLength == 0) return true
        return !TextContextParser.isTokenCharAt(textBeforeCursor, prefixLength - 1, rules)
    }
}

/** Avoids issuing an identical request already current for the same engine. */
object RequestDeduper {
    fun isDuplicate(
        request: SuggestionRequest,
        currentRequest: SuggestionRequest,
        context: TextContext,
        lastContext: TextContext?,
        sameEngine: Boolean,
        position: Int = -1,
        lastPosition: Int = -1,
    ): Boolean =
        request != SuggestionRequest.None &&
            sameEngine &&
            request == currentRequest &&
            context == lastContext &&
            position == lastPosition
}

/**
 * Pure matching for a tap on a committed unknown word still marked with danger spans.
 * The suffix before the collapsed caret is compared case-insensitively with the marked
 * words; the bounded text after the caret is only requested when that suffix is a
 * prefix/suffix of a marked word, so a tap elsewhere never pays the extra read.
 */
object ConfirmedWordTap {
    const val MAX_WORD_SCALARS = TextContextParser.MAX_WORD_CHARS
    const val LOOKBEHIND_CHARS = TextContextParser.LOOKBEHIND_CHARS

    /** Word-like suffix before the caret within the lookbehind bound and the scalar cap. */
    fun suffixBefore(beforeCursor: String?, rules: PackRules? = null): String? {
        if (beforeCursor == null) return null
        var start = beforeCursor.length
        while (start > 0 && TextContextParser.isTokenCharAt(beforeCursor, start - 1, rules)) start--
        if (start == 0 && beforeCursor.length >= LOOKBEHIND_CHARS) return null
        val suffix = beforeCursor.substring(start)
        if (suffix.isEmpty()) return null
        if (Character.isLowSurrogate(suffix[0]) ||
            Character.isHighSurrogate(suffix[suffix.length - 1])
        ) {
            return null
        }
        if (suffix.codePointCount(0, suffix.length) > MAX_WORD_SCALARS) return null
        return suffix
    }

    private fun markedFragmentMatches(fragment: String, marked: Collection<String>): List<String> {
        if (fragment.isEmpty()) return emptyList()
        return marked.filter { candidate ->
            candidate.length >= fragment.length &&
                (candidate.startsWith(fragment, ignoreCase = true) ||
                    candidate.endsWith(fragment, ignoreCase = true))
        }
    }

    /** True when [fragment] is a case-insensitive prefix or suffix of a marked word. */
    fun matchesMarkedFragment(fragment: String, marked: Collection<String>): Boolean =
        markedFragmentMatches(fragment, marked).isNotEmpty()

    /**
     * Characters needed after the caret to complete the matching marked word plus two to
     * prove the word boundary (a compound hyphen needs the following char too); zero
     * when the suffix cannot belong to any marked word.
     */
    fun afterReadLimit(fragment: String, marked: Collection<String>): Int {
        val matches = markedFragmentMatches(fragment, marked)
        if (matches.isEmpty()) return 0
        val missing = matches.maxOf { it.length - fragment.length }
        // +2 confirms the character after the completed word is not a word char nor a
        // hyphen glued to one; a word within the scalar cap spans two UTF-16 units/scalar.
        return minOf(missing + 2, MAX_WORD_SCALARS * 2 + 2)
    }

    /**
     * Returns the full host word when [fragment] plus the bounded [after] text equals a
     * marked word (case-insensitive) and ends at a word boundary; null otherwise.
     */
    fun matchFullWord(
        fragment: String,
        after: String?,
        marked: Collection<String>,
        rules: PackRules? = null,
    ): String? {
        if (after == null) return null
        for (candidate in markedFragmentMatches(fragment, marked)) {
            val missing = candidate.length - fragment.length
            if (after.length < missing) continue
            val full = fragment + after.substring(0, missing)
            if (full.length != candidate.length || !full.equals(candidate, ignoreCase = true)) {
                continue
            }
            if (Character.isLowSurrogate(full[0]) ||
                Character.isHighSurrogate(full[full.length - 1])
            ) {
                continue
            }
            if (full.codePointCount(0, full.length) > MAX_WORD_SCALARS) continue
            val boundaryOk = after.length <= missing ||
                !TextContextParser.isTokenContinuation(after, missing, rules)
            if (!boundaryOk) continue
            return full
        }
        return null
    }
}

/**
 * Pure sync check between the local composition and the host editor selection. Own
 * `setComposingText` callbacks keep the composition as the exact text before the cursor, so
 * they never reset; any other selection (or missing/mismatched text) drops the stale word.
 */
object CompositionSync {
    fun shouldReset(
        composition: String,
        hasSelection: Boolean,
        textBeforeCursor: String?,
    ): Boolean {
        if (composition.isEmpty()) return false
        if (hasSelection) return true
        return textBeforeCursor != composition
    }

    /**
     * Also resets when the host still reports a composing region and the cursor is not at its
     * end, for example after tapping an identical earlier word: the suffix check alone would
     * keep the stale composition and the next setComposingText would rewrite the old occurrence.
     */
    fun shouldResetOnSelection(
        composition: String,
        newSelStart: Int,
        newSelEnd: Int,
        textBeforeCursor: String?,
        candidatesStart: Int = -1,
        candidatesEnd: Int = -1,
        expectedCursor: Int = -1,
    ): Boolean {
        if (shouldReset(composition, newSelStart != newSelEnd, textBeforeCursor)) return true
        if (candidatesStart >= 0 && candidatesEnd >= 0) {
            val validRegion = candidatesEnd >= candidatesStart &&
                candidatesEnd - candidatesStart == composition.length
            if (!validRegion) return true
            return newSelStart != candidatesEnd || newSelEnd != candidatesEnd
        }
        if (expectedCursor >= 0) {
            return newSelStart != expectedCursor || newSelEnd != expectedCursor
        }
        return false
    }

    /**
     * Reconciles a callback that failed the strict check (stale offsets, wider or shifted
     * candidates region) with the authoritative host selection. The composition is kept
     * only while the real text before the caret still equals it; when the host selection
     * is known its caret must also lie at or inside the expected composition span. Without
     * a host selection the matching text wins and the stale callback offsets are ignored.
     */
    fun reconcileSelection(
        composition: String,
        newSelStart: Int,
        newSelEnd: Int,
        textBeforeCursor: String?,
        expectedCursor: Int,
        hostSelStart: Int?,
        hostSelEnd: Int?,
    ): SelectionReconcile {
        if (composition.isEmpty() || textBeforeCursor != composition) {
            return SelectionReconcile.Clear
        }
        if (hostSelStart != null && hostSelEnd != null) {
            if (hostSelStart != hostSelEnd) return SelectionReconcile.Clear
            if (expectedCursor >= 0) {
                val start = expectedCursor - composition.length
                if (hostSelEnd < start || hostSelEnd > expectedCursor) {
                    return SelectionReconcile.Clear
                }
                return SelectionReconcile.Keep(hostSelEnd, hostSelEnd, expectedCursor)
            }
            return SelectionReconcile.Keep(hostSelEnd, hostSelEnd, hostSelEnd)
        }
        if (newSelStart != newSelEnd) return SelectionReconcile.Clear
        // No host selection to trust, but the authoritative text before the real caret
        // equals the composition: the callback offsets may be stale or invalid, so keep
        // the word and refresh the caret cache from the known composition end.
        if (expectedCursor >= 0) {
            return SelectionReconcile.Keep(expectedCursor, expectedCursor, expectedCursor)
        }
        return SelectionReconcile.Keep(newSelEnd, newSelEnd, newSelEnd)
    }
}

/** Outcome of reconciling a failed or out-of-range selection callback with the host. */
sealed class SelectionReconcile {
    data class Keep(
        val selStart: Int,
        val selEnd: Int,
        val expectedCursor: Int,
    ) : SelectionReconcile()

    object Clear : SelectionReconcile()
}

object WireDecoder {
    fun decodeStrictUtf8(bytes: ByteArray): String? {
        if (bytes.isEmpty()) return ""
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            null
        }
    }

    fun parseLines(bytes: ByteArray?): List<String> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val text = decodeStrictUtf8(bytes) ?: return emptyList()
        val result = ArrayList<String>()
        for (line in text.split('\n')) {
            if (line.isNotEmpty() && line !in result) result.add(line)
        }
        return result
    }

    fun parseWord(bytes: ByteArray?): String? {
        if (bytes == null || bytes.isEmpty()) return null
        val text = decodeStrictUtf8(bytes) ?: return null
        return text.ifEmpty { null }
    }

    /**
     * Decodes the `next_words` wire: `text\torigin\n` lines. A one-field line (old core)
     * and an unknown origin code both degrade to [ChipOrigin.UNKNOWN]; empty words are
     * discarded and duplicates keep the first origin.
     */
    fun parseNextWords(bytes: ByteArray?): List<NextWord> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val text = decodeStrictUtf8(bytes) ?: return emptyList()
        val result = ArrayList<NextWord>()
        val seen = HashSet<String>()
        for (line in text.split('\n')) {
            if (line.isEmpty()) continue
            val tab = line.indexOf('\t')
            val word = if (tab < 0) line else line.substring(0, tab)
            if (word.isEmpty() || !seen.add(word)) continue
            val origin = if (tab < 0) ChipOrigin.UNKNOWN else ChipOrigin.fromWire(line.substring(tab + 1))
            result.add(NextWord(word, origin))
        }
        return result
    }

    /**
     * Decodes the extended `suggest_ex` wire: `kind\ttext\tscore\tauto\torigin\n` lines
     * with kind `C`/`S`/`P`, non-negative decimal integer score fitting in `Long`, auto
     * `0`/`1` and a one-character origin (`p`/`u`/`l`, anything else -> UNKNOWN). A
     * four-field line from an old core is accepted with origin UNKNOWN; malformed lines
     * are discarded individually. Invalid UTF-8, empty input or a trailing fragment
     * without its newline (truncated) yields no records from that fragment.
     */
    fun parseSuggestEx(bytes: ByteArray?): List<SuggestExItem> {
        if (bytes == null || bytes.isEmpty()) return emptyList()
        val text = decodeStrictUtf8(bytes) ?: return emptyList()
        val lines = text.split('\n')
        val items = ArrayList<SuggestExItem>()
        // The wire is made of complete newline-terminated records: the final split
        // element is either empty or a truncated fragment, so it is never parsed.
        for (i in 0 until lines.size - 1) {
            val line = lines[i]
            if (line.isEmpty()) continue
            val fields = line.split('\t')
            if (fields.size != 4 && fields.size != 5) continue
            val kind = when (fields[0]) {
                "C" -> SuggestionKind.CORRECTION
                "S" -> SuggestionKind.SPLIT
                "P" -> SuggestionKind.PREFIX
                else -> continue
            }
            val itemText = fields[1]
            if (itemText.isEmpty()) continue
            val scoreText = fields[2]
            if (scoreText.isEmpty() || !scoreText.all { it in '0'..'9' }) continue
            val score = scoreText.toLongOrNull() ?: continue
            val auto = when (fields[3]) {
                "0" -> false
                "1" -> true
                else -> continue
            }
            val origin = if (fields.size == 5) ChipOrigin.fromWire(fields[4]) else ChipOrigin.UNKNOWN
            items.add(SuggestExItem(kind, itemText, score, auto, origin))
        }
        return items
    }
}

/**
 * Per-composition state for the service. It tracks the word being typed, whether
 * autocorrection was invalidated by an edit, the cached correction for the exact
 * word and a request token so stale engine results can be discarded. It keeps no
 * history: resetField drops everything.
 */
class WordSession {
    var flags: EditorFlags = EditorFlags()
        private set
    var autocorrectEnabled: Boolean = false
        set(value) {
            if (field != value) retainedNextWord = null
            field = value
        }
    var suggestionsEnabled: Boolean = true
        set(value) {
            if (field != value) retainedNextWord = null
            field = value
            if (!value) unknownWord = null
        }

    var composition: String = ""
        private set
    var autocorrectSuppressed: Boolean = false
        private set
    var chips: List<SuggestionChip> = emptyList()
        private set
    var unknownWord: UnknownWordState? = null
        private set
    var currentRequest: SuggestionRequest = SuggestionRequest.None
        private set
    var currentToken: Long = 0L
        private set

    private var nextToken: Long = 0L
    private var cachedWord: String? = null
    private var cachedCorrection: String? = null
    private var cachedAuto: Boolean = false
    private var cachedPrev: String = ""
    private var cachedPrev2: String = ""
    // Last non-empty ForNextWord strip for a context. An empty result for the same
    // request/context keeps the previous strip instead of flashing blank; every text,
    // boundary, field, mode, pack or context transition drops it.
    private class RetainedNextWord(
        val request: SuggestionRequest.ForNextWord,
        val chips: List<SuggestionChip>,
    )
    private var retainedNextWord: RetainedNextWord? = null

    fun resetField(newFlags: EditorFlags) {
        flags = newFlags
        clearWordState()
    }

    /** Drops the active word after the host selection moved away from the composition. */
    fun resetComposition() {
        clearWordState()
    }

    fun appendLetter(letter: String): String = append(letter)

    /** Re-adopts a committed word plus the new letter after a composition reset. */
    fun readopt(prefix: String, letter: String): String = append(prefix + letter)

    /**
     * Adopts [text] as the active composition without appending (backspace over a marked
     * committed word): any pending request/correction/menu state is dropped and the word
     * starts over so the next request is computed from the remaining prefix.
     */
    fun adoptComposition(text: String, suppressAutocorrect: Boolean = true) {
        composition = text
        autocorrectSuppressed = suppressAutocorrect
        unknownWord = null
        cachedWord = null
        cachedCorrection = null
        cachedAuto = false
        cachedPrev = ""
        cachedPrev2 = ""
        chips = emptyList()
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
        retainedNextWord = null
    }

    private fun append(addition: String): String {
        // A new word starts with an empty composition; edits to older text no longer apply.
        if (composition.isEmpty()) autocorrectSuppressed = false
        composition += addition
        // Extending the marked unknown word keeps its underline until the next result settles
        // the longer word; any other append drops the stale mark.
        val previousMark = unknownWord
        unknownWord = previousMark?.takeIf {
            it.word.isNotEmpty() && composition.startsWith(it.word)
        }
        cachedWord = null
        cachedCorrection = null
        cachedAuto = false
        cachedPrev = ""
        cachedPrev2 = ""
        retainedNextWord = null
        return composition
    }

    /** Returns true when a composed word character was removed from the editor. */
    fun deleteBackward(): Boolean {
        val hadComposition = composition.isNotEmpty()
        if (hadComposition) composition = composition.dropLast(1)
        autocorrectSuppressed = true
        unknownWord = null
        cachedWord = null
        cachedCorrection = null
        cachedAuto = false
        cachedPrev = ""
        cachedPrev2 = ""
        retainedNextWord = null
        return hadComposition
    }

    fun requestFor(context: TextContext): Pair<Long, SuggestionRequest> {
        val effective = if (composition.isNotEmpty()) {
            context.copy(currentWord = composition)
        } else {
            context
        }
        return requestFor(SuggestionPolicy.plan(effective, flags, suggestionsEnabled))
    }

    /**
     * Same bookkeeping as [requestFor] reusing a request the caller already planned from
     * the current context, so a keystroke does not plan the same word twice.
     */
    fun requestFor(planned: SuggestionRequest): Pair<Long, SuggestionRequest> {
        val request = planned
        // The cached autocorrection was chosen for the context it was computed with: when
        // prev1/prev2 change, drop it before the next result can arrive so a boundary commit
        // never applies a correction selected for different surrounding words.
        if (cachedWord != null &&
            (request !is SuggestionRequest.ForWord ||
                request.prev != cachedPrev || request.prev2 != cachedPrev2)
        ) {
            cachedWord = null
            cachedCorrection = null
            cachedAuto = false
        }
        // A new request drops visible chips from the previous one at once, so a tap on an
        // old chip can never pair with the new request; the service clears the view too.
        chips = emptyList()
        // Only a request for the continuation of the marked word carries its mark; any other
        // request (or a different word) drops it before the next result arrives.
        val previousMark = unknownWord
        val continuing = request is SuggestionRequest.ForWord && request.word == composition
        unknownWord = previousMark?.takeIf {
            continuing && it.word.isNotEmpty() && composition.startsWith(it.word)
        }
        currentRequest = request
        currentToken = ++nextToken
        val nextRequest = request as? SuggestionRequest.ForNextWord
        if (retainedNextWord?.request != nextRequest) retainedNextWord = null
        return currentToken to request
    }

    fun onResult(
        token: Long,
        request: SuggestionRequest,
        result: EngineResult,
        allowAddWord: Boolean = true,
        rules: PackRules? = null,
    ): List<SuggestionChip> {
        if (!suggestionsEnabled) {
            chips = emptyList()
            unknownWord = null
            retainedNextWord = null
            return chips
        }
        if (token != currentToken) return chips
        val menu = if (request is SuggestionRequest.ForWord && request.word == composition) {
            SuggestionPolicy.buildWordMenu(
                request,
                result,
                flags,
                suggestionsEnabled,
                allowAddWord,
                rules,
                compositionActive = composition.isNotEmpty(),
            )
        } else {
            emptyList()
        }
        unknownWord = if (request is SuggestionRequest.ForWord && menu.isNotEmpty()) {
            UnknownWordState(request.word, menu)
        } else {
            null
        }
        if (request is SuggestionRequest.ForWord && request.wantCorrections &&
            request.word == composition
        ) {
            val candidate = SuggestionPolicy.effectiveCorrection(composition, result)
            cachedWord = if (candidate != null) composition else null
            cachedCorrection = candidate?.text
            cachedAuto = candidate?.auto == true
            cachedPrev = request.prev
            cachedPrev2 = request.prev2
        }
        val built = SuggestionPolicy.buildChips(
            request,
            result,
            flags,
            suggestionsEnabled,
            allowAddWord,
            rules,
            compositionActive = composition.isNotEmpty(),
        )
        val nextRequest = request as? SuggestionRequest.ForNextWord
        if (nextRequest != null) {
            if (built.isNotEmpty()) {
                if (result.complete) retainedNextWord = RetainedNextWord(nextRequest, built)
                chips = built
            } else if (result.complete) {
                val retained = retainedNextWord
                chips = if (retained != null && retained.request == nextRequest) {
                    retained.chips
                } else {
                    emptyList()
                }
            } else {
                retainedNextWord = null
                chips = emptyList()
            }
        } else {
            retainedNextWord = null
            chips = built
        }
        return chips
    }

    fun boundaryCommit(boundary: String): String {
        val word = composition
        val correction = if (cachedWord == word) cachedCorrection else null
        val auto = cachedWord == word && cachedAuto
        val apply = SuggestionPolicy.shouldApplyCorrection(
            word = word,
            correction = correction,
            auto = auto,
            autocorrectEnabled = autocorrectEnabled && suggestionsEnabled,
            autocorrectSuppressed = autocorrectSuppressed,
            flags = flags,
        )
        val replacement = if (apply) correction!! else word
        clearWordState()
        return replacement + boundary
    }

    fun applyChip(chip: SuggestionChip): String {
        clearWordState()
        return SuggestionPolicy.commitTextForChip(chip)
    }

    fun onEnter(): String? {
        val word = if (composition.isEmpty()) null else composition
        clearWordState()
        return word
    }

    fun cancelPending(): List<SuggestionChip> {
        chips = emptyList()
        unknownWord = null
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
        retainedNextWord = null
        return chips
    }

    /** Drops chips and any cached autocorrection while keeping the active composition. */
    fun discardSuggestions() {
        chips = emptyList()
        unknownWord = null
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
        cachedWord = null
        cachedCorrection = null
        cachedAuto = false
        cachedPrev = ""
        cachedPrev2 = ""
        retainedNextWord = null
    }

    fun clearChips() {
        chips = emptyList()
        unknownWord = null
        retainedNextWord = null
    }

    /** Drops only the unknown-word mark and menu without touching the active word. */
    fun clearUnknownWord() {
        unknownWord = null
    }

    /** Drops the retained next-word strip (pack/user-data invalidation). */
    fun clearNextWordRetention() {
        retainedNextWord = null
    }

    /** Marks an already committed word as unknown with its menu (tap on a confirmed red word). */
    fun setConfirmedUnknownWord(word: String, menu: List<WordMenuItem>) {
        unknownWord = if (suggestionsEnabled && word.isNotEmpty() && menu.isNotEmpty()) {
            UnknownWordState(word, menu)
        } else {
            null
        }
    }

    private fun clearWordState() {
        composition = ""
        autocorrectSuppressed = false
        cachedWord = null
        cachedCorrection = null
        cachedAuto = false
        cachedPrev = ""
        cachedPrev2 = ""
        chips = emptyList()
        unknownWord = null
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
        retainedNextWord = null
    }
}
