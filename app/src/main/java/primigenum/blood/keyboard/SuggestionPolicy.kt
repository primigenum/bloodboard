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
) {
    companion object {
        // Same bit values as EditorInfo.IME_FLAG_NO_SUGGESTIONS and IME_FLAG_NO_PERSONALIZED_LEARNING.
        const val FLAG_NO_SUGGESTIONS = 0x00080000
        const val FLAG_NO_PERSONALIZED_LEARNING = 0x01000000

        fun fromImeOptions(imeOptions: Int): EditorFlags = EditorFlags(
            noSuggestions = (imeOptions and FLAG_NO_SUGGESTIONS) != 0,
            noPersonalizedLearning = (imeOptions and FLAG_NO_PERSONALIZED_LEARNING) != 0,
        )
    }
}

enum class SuggestionKind { CORRECTION, PREFIX, NEXT_WORD }

data class SuggestionChip(val text: String, val kind: SuggestionKind)

data class TextContext(
    val currentWord: String,
    val prevWord: String,
    val lastWord: String,
)

object TextContextParser {
    const val MAX_WORD_CHARS = 32
    const val LOOKBEHIND_CHARS = 64

    fun isWordChar(c: Char, rules: PackRules? = null): Boolean =
        if (rules != null) rules.isWordChar(c) else c.isLetter()

    fun parse(beforeCursor: String, rules: PackRules? = null): TextContext {
        val bounded = if (beforeCursor.length > LOOKBEHIND_CHARS) {
            beforeCursor.takeLast(LOOKBEHIND_CHARS)
        } else {
            beforeCursor
        }
        var start = bounded.length
        while (start > 0 && isWordChar(bounded[start - 1], rules)) start--
        val rawCurrent = bounded.substring(start)
        val current = if (rawCurrent.length > MAX_WORD_CHARS) {
            rawCurrent.takeLast(MAX_WORD_CHARS)
        } else {
            rawCurrent
        }
        val prefix = if (current.isNotEmpty()) bounded.substring(0, start) else bounded
        val words = extractLastWords(prefix, 2, rules)
        return TextContext(
            currentWord = current,
            prevWord = words.getOrNull(1) ?: "",
            lastWord = words.getOrNull(0) ?: "",
        )
    }

    /** Most recent committed words first, skipping non-word separators. */
    fun extractLastWords(text: String, limit: Int, rules: PackRules? = null): List<String> {
        val result = ArrayList<String>(limit)
        var i = text.length
        while (i > 0 && result.size < limit) {
            while (i > 0 && !isWordChar(text[i - 1], rules)) i--
            if (i == 0) break
            val end = i
            while (i > 0 && isWordChar(text[i - 1], rules)) i--
            var word = text.substring(i, end)
            if (word.length > MAX_WORD_CHARS) word = word.takeLast(MAX_WORD_CHARS)
            result.add(word)
        }
        return result
    }
}

sealed class SuggestionRequest {
    object None : SuggestionRequest()
    data class ForWord(val word: String, val autocorrect: Boolean) : SuggestionRequest()
    data class ForNextWord(val prev: String, val current: String) : SuggestionRequest()
}

data class EngineResult(
    val prefixSuggestions: List<String> = emptyList(),
    val correction: String? = null,
    val nextWords: List<String> = emptyList(),
)

data class SuggestResult(
    val prefixSuggestions: List<String> = emptyList(),
    val correction: String? = null,
)

object SuggestionPolicy {
    const val MAX_SUGGESTIONS = 3
    const val MIN_AUTOCORRECT_LENGTH = 3

    fun plan(
        context: TextContext,
        flags: EditorFlags,
        autocorrectEnabled: Boolean,
        autocorrectSuppressed: Boolean,
        suggestionsEnabled: Boolean = true,
    ): SuggestionRequest {
        if (!suggestionsEnabled) return SuggestionRequest.None
        if (flags.noSuggestions) return SuggestionRequest.None
        if (context.currentWord.isNotEmpty()) {
            val wantCorrection = autocorrectEnabled &&
                !autocorrectSuppressed &&
                context.currentWord.length >= MIN_AUTOCORRECT_LENGTH
            return SuggestionRequest.ForWord(context.currentWord, wantCorrection)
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

    /**
     * Engine correction that should be cached, shown as the red chip and applied on a word
     * boundary: none when an unrelated correction competes with a valid completion extending
     * the typed word, but a completion also proposed as the correction (for example a typo
     * `transcripcione` -> `transcripciones`) stays a correction so a boundary applies it.
     */
    fun effectiveCorrection(word: String, result: EngineResult): String? {
        val candidate = result.correction?.takeIf { it.isNotEmpty() && it != word } ?: return null
        if (!hasValidCompletion(word, result.prefixSuggestions)) return candidate
        return candidate.takeIf { it in result.prefixSuggestions }
    }

    fun buildChips(request: SuggestionRequest, result: EngineResult): List<SuggestionChip> =
        when (request) {
            SuggestionRequest.None -> emptyList()
            is SuggestionRequest.ForWord -> {
                val chips = ArrayList<SuggestionChip>()
                // Without autocorrect there is no correction chip, so a candidate that also
                // completes the prefix must stay visible as a prefix chip.
                val effective = if (request.autocorrect) {
                    effectiveCorrection(request.word, result)
                } else {
                    null
                }
                if (effective != null) {
                    chips.add(SuggestionChip(effective, SuggestionKind.CORRECTION))
                }
                val excluded = HashSet<String>()
                if (effective != null) {
                    // Typo case: the typed word and the shown correction are not prefix chips.
                    excluded.add(request.word)
                    excluded.add(effective)
                }
                result.prefixSuggestions.asSequence()
                    .filter { it.isNotEmpty() && it !in excluded }
                    .distinct()
                    .take(MAX_SUGGESTIONS)
                    .forEach { chips.add(SuggestionChip(it, SuggestionKind.PREFIX)) }
                chips
            }
            is SuggestionRequest.ForNextWord -> result.nextWords.asSequence()
                .filter { it.isNotEmpty() }
                .distinct()
                .take(MAX_SUGGESTIONS)
                .map { SuggestionChip(it, SuggestionKind.NEXT_WORD) }
                .toList()
        }

    fun shouldApplyCorrection(
        word: String,
        correction: String?,
        autocorrectEnabled: Boolean,
        autocorrectSuppressed: Boolean,
        flags: EditorFlags,
    ): Boolean {
        if (flags.noSuggestions) return false
        if (!autocorrectEnabled || autocorrectSuppressed) return false
        if (word.length < MIN_AUTOCORRECT_LENGTH) return false
        return correction != null && correction.isNotEmpty() && correction != word
    }

    fun commitTextForChip(chip: SuggestionChip): String = chip.text + " "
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
    ): Boolean {
        if (shouldReset(composition, newSelStart != newSelEnd, textBeforeCursor)) return true
        if (candidatesStart >= 0 && candidatesEnd >= 0 &&
            (newSelStart != candidatesEnd || newSelEnd != candidatesEnd)
        ) {
            return true
        }
        return false
    }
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
     * Decodes the fused `suggest` wire: a `=`/`=<correction>` header line followed by
     * candidate lines. Missing or malformed UTF-8, and a header not starting with `=`,
     * yield an empty result.
     */
    fun parseSuggest(bytes: ByteArray?): SuggestResult {
        if (bytes == null || bytes.isEmpty()) return SuggestResult()
        val text = decodeStrictUtf8(bytes) ?: return SuggestResult()
        val lines = text.split('\n')
        val header = lines[0]
        if (!header.startsWith("=")) return SuggestResult()
        val headerValue = header.substring(1)
        val correction = if (headerValue.isEmpty()) null else headerValue
        val candidates = ArrayList<String>()
        for (i in 1 until lines.size) {
            val line = lines[i]
            if (line.isNotEmpty() && line !in candidates) candidates.add(line)
        }
        return SuggestResult(prefixSuggestions = candidates, correction = correction)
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
    var autocorrectEnabled: Boolean = true
    var suggestionsEnabled: Boolean = true

    var composition: String = ""
        private set
    var autocorrectSuppressed: Boolean = false
        private set
    var chips: List<SuggestionChip> = emptyList()
        private set
    var currentRequest: SuggestionRequest = SuggestionRequest.None
        private set
    var currentToken: Long = 0L
        private set

    private var nextToken: Long = 0L
    private var cachedWord: String? = null
    private var cachedCorrection: String? = null

    fun resetField(newFlags: EditorFlags) {
        flags = newFlags
        clearWordState()
    }

    /** Drops the active word after the host selection moved away from the composition. */
    fun resetComposition() {
        clearWordState()
    }

    fun appendLetter(letter: String): String {
        // A new word starts with an empty composition; edits to older text no longer apply.
        if (composition.isEmpty()) autocorrectSuppressed = false
        composition += letter
        cachedWord = null
        cachedCorrection = null
        return composition
    }

    /** Returns true when a composed word character was removed from the editor. */
    fun deleteBackward(): Boolean {
        val hadComposition = composition.isNotEmpty()
        if (hadComposition) composition = composition.dropLast(1)
        autocorrectSuppressed = true
        cachedWord = null
        cachedCorrection = null
        return hadComposition
    }

    fun requestFor(context: TextContext): Pair<Long, SuggestionRequest> {
        val effective = if (composition.isNotEmpty()) {
            context.copy(currentWord = composition)
        } else {
            context
        }
        val request = SuggestionPolicy.plan(
            effective,
            flags,
            autocorrectEnabled,
            autocorrectSuppressed,
            suggestionsEnabled,
        )
        currentRequest = request
        currentToken = ++nextToken
        return currentToken to request
    }

    fun onResult(token: Long, request: SuggestionRequest, result: EngineResult): List<SuggestionChip> {
        if (!suggestionsEnabled) {
            chips = emptyList()
            return chips
        }
        if (token != currentToken) return chips
        if (request is SuggestionRequest.ForWord && request.autocorrect &&
            request.word == composition && !autocorrectSuppressed
        ) {
            val candidate = SuggestionPolicy.effectiveCorrection(composition, result)
            cachedWord = if (candidate != null) composition else null
            cachedCorrection = candidate
        }
        chips = SuggestionPolicy.buildChips(request, result)
        return chips
    }

    fun boundaryCommit(boundary: String): String {
        val word = composition
        val correction = if (cachedWord == word) cachedCorrection else null
        val apply = SuggestionPolicy.shouldApplyCorrection(
            word = word,
            correction = correction,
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
        if (composition.isEmpty()) {
            clearWordState()
            return null
        }
        val word = composition
        clearWordState()
        return word
    }

    fun cancelPending(): List<SuggestionChip> {
        chips = emptyList()
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
        return chips
    }

    fun clearChips() {
        chips = emptyList()
    }

    private fun clearWordState() {
        composition = ""
        autocorrectSuppressed = false
        cachedWord = null
        cachedCorrection = null
        chips = emptyList()
        currentRequest = SuggestionRequest.None
        currentToken = ++nextToken
    }
}
