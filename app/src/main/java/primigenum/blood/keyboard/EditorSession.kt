package primigenum.blood.keyboard

import kotlin.math.abs

// Pure editing-session logic extracted from TecladoBloodService: selection, composition,
// cursor moves and chip commits. Android InputConnection calls go through Editor and
// engine calls through SuggestionEngine so every transition stays JVM-testable.

private const val SELECTION_TEXT_LIMIT = 1_000_000

data class EditorExtract(val selectionStart: Int, val selectionEnd: Int)

/** Action notification emitted to the optional trace sink; fields mirror TraceRecorder.record. */
data class EditorTraceEvent(
    val action: TraceAction,
    val char: String? = null,
    val kind: String? = null,
    val slot: Int? = null,
    val label: String? = null,
)

private fun boundaryKind(text: String): String = when (text) {
    " " -> "space"
    "\n" -> "enter"
    else -> "punct"
}

interface Editor {
    fun textBeforeCursor(length: Int): String?
    fun textAfterCursor(length: Int): String?
    fun selectedText(): String?
    fun extractedSelection(): EditorExtract?
    fun setComposingText(text: CharSequence): Boolean
    fun setComposingRegion(start: Int, end: Int): Boolean
    fun finishComposingText(): Boolean
    fun commitText(text: String): Boolean
    fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean
    fun setSelection(start: Int, end: Int): Boolean
    fun sendDpad(steps: Int)
    fun sendDeleteKey()
}

interface SuggestionEngine {
    val ready: Boolean
    fun request(request: SuggestionRequest, onResult: (SuggestionRequest, EngineResult) -> Unit)
}

sealed class ChipApplyOutcome {
    data class Replaced(val text: String) : ChipApplyOutcome()
    data class Inserted(val text: String) : ChipApplyOutcome()
    object Ignored : ChipApplyOutcome()
}

/**
 * Decides whether a start-input callback must reset the field state. A restarting start
 * on the same connection (for example the keyboard view shown again) keeps the current
 * composition, chips and cursor cache; a new connection or a non-restarting start resets
 * the field as before.
 */
class FieldStartTracker {
    private var connection: Any? = null
    private var active: Boolean = false

    /** Returns true when the caller must reset the field state for this connection. */
    fun shouldReset(connection: Any?, restarting: Boolean): Boolean {
        val sameField = active && connection != null && connection === this.connection
        if (restarting && sameField) return false
        this.connection = connection
        active = connection != null
        return true
    }

    fun clear() {
        connection = null
        active = false
    }
}

data class BoundaryOutcome(
    val committed: String,
    val word: String,
    val hadSelection: Boolean,
)

class EditorSession(
    private val editor: Editor,
    private val rulesProvider: () -> PackRules? = { null },
    private val engineProvider: () -> SuggestionEngine? = { null },
    private val suggestionsSetting: () -> Boolean = { true },
    private val allowAddWord: () -> Boolean = { false },
    private val onChipsChanged: () -> Unit = {},
    private val compositionStyler: (text: String, underline: Boolean) -> CharSequence =
        { text, _ -> text },
) {
    val word = WordSession()

    var selStart: Int = -1
        private set
    var selEnd: Int = -1
        private set
    private var compositionCursor: Int = -1
    private var lastRequestContext: TextContext? = null
    private var lastRequestEngine: SuggestionEngine? = null
    private var lastRequestPosition: Int = -1
    private var applyingChip: Boolean = false
    // Composition text last presented to the host with an underline span; null when
    // plain or when the host has not accepted the styled text yet.
    private var underlinedComposition: String? = null

    // Assigned by the IME service only while recording is enabled and the field is not
    // private; null keeps the typing path free of tracing work.
    var traceSink: ((EditorTraceEvent) -> Unit)? = null

    val flags: EditorFlags
        get() = word.flags
    var autocorrectEnabled: Boolean
        get() = word.autocorrectEnabled
        set(value) { word.autocorrectEnabled = value }
    var suggestionsEnabled: Boolean
        get() = word.suggestionsEnabled
        set(value) {
            word.suggestionsEnabled = value
            if (!value) syncUnderlinedComposition()
        }
    val composition: String
        get() = word.composition
    val chips: List<SuggestionChip>
        get() = word.chips
    val unknownWord: UnknownWordState?
        get() = word.unknownWord
    val wordMenu: List<WordMenuItem>
        get() = word.unknownWord?.menu ?: emptyList()
    val currentRequest: SuggestionRequest
        get() = word.currentRequest
    val currentToken: Long
        get() = word.currentToken
    val autocorrectSuppressed: Boolean
        get() = word.autocorrectSuppressed

    fun resetField(newFlags: EditorFlags) {
        word.resetField(newFlags)
        selStart = -1
        selEnd = -1
        compositionCursor = -1
        applyingChip = false
        underlinedComposition = null
        clearRequestState()
    }

    fun cancelPending(): List<SuggestionChip> {
        val chips = word.cancelPending()
        syncUnderlinedComposition()
        return chips
    }

    fun clearChips() {
        word.clearChips()
        syncUnderlinedComposition()
    }

    /** Drops cached request identity so the next suggestion request is never deduped. */
    fun invalidateRequestCache() {
        word.clearUnknownWord()
        clearRequestState()
        syncUnderlinedComposition()
    }

    private fun clearRequestState() {
        lastRequestContext = null
        lastRequestEngine = null
        lastRequestPosition = -1
    }

    /** Only the current unknown-word composition may carry the host underline span. */
    private fun shouldUnderlineComposition(text: String): Boolean =
        text.isNotEmpty() && word.unknownWord?.word == text

    private fun composingText(text: String, underline: Boolean): CharSequence =
        compositionStyler(text, underline)

    /**
     * Sends the composition to the host and keeps the underlined-presentation mark in
     * sync. A rejected call leaves the previous mark untouched so a later result retries
     * the plain or underlined presentation instead of trusting a stale one.
     */
    private fun sendComposingText(text: String): Boolean {
        val underline = shouldUnderlineComposition(text)
        val ok = editor.setComposingText(composingText(text, underline))
        if (ok) underlinedComposition = if (underline) text else null
        return ok
    }

    /**
     * Reconciles the host composing span with the current unknown-word mark after an
     * engine result. Once the mark disappears while the composition is still alive the
     * composition is resent as plain text; an empty composition is never sent.
     */
    private fun syncUnderlinedComposition() {
        val composed = word.composition
        val wanted = word.unknownWord?.word?.takeIf {
            it == composed && composed.isNotEmpty()
        }
        if (wanted != null) {
            if (underlinedComposition == wanted) return
            if (editor.setComposingText(composingText(composed, underline = true))) {
                underlinedComposition = wanted
            }
            return
        }
        if (underlinedComposition == null) return
        if (composed.isEmpty()) {
            underlinedComposition = null
            return
        }
        if (editor.setComposingText(composingText(composed, underline = false))) {
            underlinedComposition = null
        }
    }

    /**
     * Reads the real host selection. Unlike the old cache-only path, a failed extraction
     * resets the offsets to unknown instead of keeping stale values; the selected-text
     * fallback keeps a cached selection when the host cannot return selected text.
     */
    fun syncSelection(): Boolean {
        val extracted = editor.extractedSelection()
        if (extracted != null && extracted.selectionStart >= 0 && extracted.selectionEnd >= 0) {
            selStart = extracted.selectionStart
            selEnd = extracted.selectionEnd
            return true
        }
        val before = editor.textBeforeCursor(SELECTION_TEXT_LIMIT)
        if (before == null || before.length >= SELECTION_TEXT_LIMIT) {
            selStart = -1
            selEnd = -1
            return false
        }
        val after = editor.textAfterCursor(SELECTION_TEXT_LIMIT)
        if (after == null) {
            selStart = -1
            selEnd = -1
            return false
        }
        val start = before.length
        val selected = editor.selectedText()
        val end = if (selected != null) {
            start + selected.length
        } else if (selStart == start && selEnd >= start) {
            selEnd
        } else {
            start
        }
        selStart = start
        selEnd = end
        return true
    }

    private fun selectionNonEmpty(): Boolean {
        if (selStart >= 0 && selEnd >= 0) return selStart != selEnd
        return !editor.selectedText().isNullOrEmpty()
    }

    fun hasSelection(syncIfUnknown: Boolean = true): Boolean {
        if ((selStart < 0 || selEnd < 0) && syncIfUnknown) syncSelection()
        return selectionNonEmpty()
    }

    fun isCurrentChip(chip: SuggestionChip): Boolean = word.chips.any { it == chip }

    /**
     * True only for a row of the menu that belongs to the current unknown word; rows
     * from a stale menu, another word or an empty menu are rejected before editing.
     */
    fun isCurrentMenuItem(item: WordMenuItem): Boolean {
        val state = word.unknownWord ?: return false
        if (state.word != word.composition) return false
        return state.menu.any { it == item }
    }

    /** Emits a trace action to the service sink; a failing sink never breaks editing. */
    private fun emitTrace(
        action: TraceAction,
        char: String? = null,
        kind: String? = null,
        slot: Int? = null,
        label: String? = null,
    ) {
        val sink = traceSink ?: return
        try {
            sink(EditorTraceEvent(action, char, kind, slot, label))
        } catch (_: Throwable) {
            // Tracing is best effort and must never throw into the IME.
        }
    }

    /** Slot (0..2) the chip occupies in the fixed strip, or null when it is not displayed. */
    private fun slotOf(chip: SuggestionChip): Int? =
        SuggestionPolicy.placeInSlots(word.chips).indexOf(chip).takeIf { it >= 0 }

    /**
     * Emits ADD_WORD for a current `+ Añadir` chip tap. `tapChip` ignores ADD_WORD chips
     * because the service stores the word in the user lexicon instead of editing text.
     */
    fun traceAddWord(chip: SuggestionChip) {
        emitTrace(TraceAction.ADD_WORD, slot = slotOf(chip), label = chip.text)
    }

    /** Emits ADD_WORD for a current menu row; menu rows never occupy a strip slot. */
    fun traceAddWordMenu(item: WordMenuItem) {
        emitTrace(TraceAction.ADD_WORD, slot = null, label = item.text)
    }

    private fun clearForSelection() {
        val hadComposition = word.composition.isNotEmpty()
        word.resetComposition()
        if (hadComposition) editor.finishComposingText()
        underlinedComposition = null
        compositionCursor = -1
        clearRequestState()
    }

    fun resetComposition() {
        val hadComposition = word.composition.isNotEmpty()
        word.resetComposition()
        if (hadComposition) editor.finishComposingText()
        underlinedComposition = null
        compositionCursor = -1
        clearRequestState()
        onChipsChanged()
    }

    fun requestSuggestions() {
        if (applyingChip) return
        if (hasSelection()) {
            clearForSelection()
            onChipsChanged()
            return
        }
        if (!suggestionsSetting() || word.flags.noSuggestions) {
            word.cancelPending()
            clearRequestState()
            syncUnderlinedComposition()
            onChipsChanged()
            return
        }
        val rules = rulesProvider()
        val before = editor.textBeforeCursor(TextContextParser.LOOKBEHIND_CHARS) ?: word.composition
        val after = editor.textAfterCursor(1)
        val context = TextContextParser.parse(before, rules)
        val composition = word.composition
        val effectiveContext = if (composition.isNotEmpty()) {
            val overflow = context.wordOverflow ||
                composition.codePointCount(0, composition.length) > TextContextParser.MAX_WORD_CHARS
            context.copy(currentWord = composition, wordOverflow = overflow)
        } else {
            context
        }
        val overflow = effectiveContext.wordOverflow ||
            effectiveContext.currentWord.codePointCount(
                0,
                effectiveContext.currentWord.length,
            ) > TextContextParser.MAX_WORD_CHARS
        if (TextContextParser.isMidWord(after, rules) || overflow) {
            word.discardSuggestions()
            clearRequestState()
            syncUnderlinedComposition()
            onChipsChanged()
            return
        }
        val planned = SuggestionPolicy.plan(effectiveContext, word.flags, word.suggestionsEnabled)
        val bloodEngine = engineProvider()
        val position = if (selStart >= 0 && selEnd >= 0) selEnd else -1
        val sameEngine = bloodEngine != null && bloodEngine === lastRequestEngine
        if (RequestDeduper.isDuplicate(
                planned,
                word.currentRequest,
                context,
                lastRequestContext,
                sameEngine,
                position,
                lastRequestPosition,
            )
        ) {
            return
        }
        val (token, request) = word.requestFor(context)
        // A new request drops the unknown-word mark; keep the host span in sync right away.
        syncUnderlinedComposition()
        lastRequestContext = if (request == SuggestionRequest.None) null else context
        lastRequestEngine = if (request == SuggestionRequest.None) null else bloodEngine
        lastRequestPosition = if (request == SuggestionRequest.None) -1 else position
        if (request == SuggestionRequest.None || bloodEngine == null) {
            word.clearChips()
            syncUnderlinedComposition()
            onChipsChanged()
            return
        }
        // Drop rendered chips before waiting so an old chip cannot pair with the new request.
        onChipsChanged()
        bloodEngine.request(request) { requestOut, result ->
            word.onResult(token, requestOut, result, allowAddWord())
            syncUnderlinedComposition()
            onChipsChanged()
        }
    }

    fun onUpdateSelection(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int = -1,
        candidatesEnd: Int = -1,
    ) {
        if (applyingChip) return
        val selectionChanged = newSelStart != selStart || newSelEnd != selEnd
        selStart = newSelStart
        selEnd = newSelEnd
        if (selectionChanged) {
            emitTrace(
                TraceAction.SELECTION,
                kind = if (newSelStart == newSelEnd) "collapse" else "range",
            )
        }
        if (newSelStart != newSelEnd) {
            clearForSelection()
            onChipsChanged()
            return
        }
        val composition = word.composition
        if (composition.isNotEmpty()) {
            val before = editor.textBeforeCursor(composition.length)
            if (CompositionSync.shouldResetOnSelection(
                    composition,
                    newSelStart,
                    newSelEnd,
                    before,
                    candidatesStart,
                    candidatesEnd,
                    expectedCursor = compositionCursor,
                )
            ) {
                clearForSelection()
            } else {
                compositionCursor = newSelEnd
            }
        } else if (candidatesStart >= 0 && candidatesEnd > candidatesStart) {
            // Host kept a stale composing region with no local composition to sync.
            editor.finishComposingText()
            underlinedComposition = null
        }
        requestSuggestions()
    }

    /**
     * Word immediately before a caret that sits at its end with no word char after it, or
     * null when the caret is elsewhere, mid-word, after a separator or over the 32-scalar
     * limit. Readoption marks it as the host composing region before replacing it with the
     * word plus the new letter, so the engine receives the full word instead of a suffix.
     */
    private fun readoptWordAtCursor(rules: PackRules?): String? {
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return null
        val after = editor.textAfterCursor(1) ?: return null
        if (TextContextParser.isMidWord(after, rules)) return null
        val window = editor.textBeforeCursor(TextContextParser.LOOKBEHIND_CHARS) ?: return null
        var start = window.length
        while (start > 0 && TextContextParser.isWordChar(window[start - 1], rules)) start--
        if (start == 0 && window.length >= TextContextParser.LOOKBEHIND_CHARS) return null
        val word = window.substring(start)
        if (word.isEmpty()) return null
        if (Character.isLowSurrogate(word[0]) || Character.isHighSurrogate(word[word.length - 1])) {
            return null
        }
        if (word.codePointCount(0, word.length) > TextContextParser.MAX_WORD_CHARS) return null
        return word
    }

    fun commitLetter(letter: String) {
        if (applyingChip) return
        syncSelection()
        val hadSelection = selectionNonEmpty()
        val oldComposition = word.composition
        if (!hadSelection && oldComposition.isEmpty()) {
            val rules = rulesProvider()
            val wordBefore = readoptWordAtCursor(rules)
            if (wordBefore != null && editor.setComposingRegion(selEnd - wordBefore.length, selEnd)) {
                val newComposition = word.readopt(wordBefore, letter)
                if (sendComposingText(newComposition)) {
                    val expected = selEnd - wordBefore.length + newComposition.length
                    selStart = expected
                    selEnd = expected
                    compositionCursor = expected
                    requestSuggestions()
                    emitTrace(TraceAction.LETTER, char = letter)
                    return
                }
                // Host rejected the edit after marking the region: close it and recover
                // suggestions from the committed text so the word is not lost.
                editor.finishComposingText()
                word.resetComposition()
                underlinedComposition = null
                compositionCursor = -1
                clearRequestState()
                syncSelection()
                requestSuggestions()
                emitTrace(TraceAction.LETTER, char = letter)
                return
            }
        }
        val reset = if (hadSelection) {
            true
        } else if (oldComposition.isNotEmpty()) {
            val before = editor.textBeforeCursor(oldComposition.length)
            CompositionSync.shouldResetOnSelection(
                oldComposition,
                selStart,
                selEnd,
                before,
                -1,
                -1,
                expectedCursor = compositionCursor,
            )
        } else {
            false
        }
        val base = if (reset) {
            when {
                hadSelection && selStart >= 0 && selEnd >= 0 -> minOf(selStart, selEnd)
                selStart >= 0 && selEnd >= 0 -> selEnd
                selStart >= 0 -> selStart
                else -> -1
            }
        } else {
            when {
                oldComposition.isNotEmpty() && selEnd >= 0 -> selEnd - oldComposition.length
                selStart >= 0 && selEnd >= 0 -> selEnd
                selStart >= 0 -> selStart
                else -> -1
            }
        }
        if (reset) clearForSelection()
        val newComposition = word.appendLetter(letter)
        val ok = sendComposingText(newComposition)
        val expected = if (base >= 0) base + newComposition.length else -1
        if (ok && expected >= 0) {
            selStart = expected
            selEnd = expected
            compositionCursor = expected
        } else {
            compositionCursor = -1
            syncSelection()
        }
        requestSuggestions()
        emitTrace(TraceAction.LETTER, char = letter)
    }

    fun commitBoundary(text: String): BoundaryOutcome {
        if (applyingChip) return BoundaryOutcome("", "", false)
        syncSelection()
        val hadSelection = selectionNonEmpty()
        if (hadSelection) clearForSelection()
        val oldComposition = word.composition
        val commitBase = when {
            hadSelection && selStart >= 0 && selEnd >= 0 -> minOf(selStart, selEnd)
            oldComposition.isNotEmpty() && selEnd >= 0 -> selEnd - oldComposition.length
            selStart >= 0 && selEnd >= 0 -> selEnd
            selStart >= 0 -> selStart
            else -> -1
        }
        val committed = word.boundaryCommit(text)
        val ok = editor.commitText(committed)
        if (ok) editor.finishComposingText()
        underlinedComposition = null
        compositionCursor = -1
        clearRequestState()
        if (ok && commitBase >= 0) {
            selStart = commitBase + committed.length
            selEnd = selStart
        } else {
            syncSelection()
        }
        val wordForLearning = if (hadSelection) "" else committed.removeSuffix(text)
        requestSuggestions()
        emitTrace(TraceAction.BOUNDARY, char = text, kind = boundaryKind(text))
        return BoundaryOutcome(committed, wordForLearning, hadSelection)
    }

    fun deleteBackward() {
        if (applyingChip) return
        syncSelection()
        if (selectionNonEmpty()) {
            val selectionStart = if (selStart >= 0 && selEnd >= 0) minOf(selStart, selEnd) else -1
            clearForSelection()
            val deleted = editor.commitText("")
            if (deleted && selectionStart >= 0) {
                selStart = selectionStart
                selEnd = selectionStart
            } else {
                syncSelection()
            }
            requestSuggestions()
            emitTrace(TraceAction.BACKSPACE)
            return
        }
        val cursor = if (selEnd >= 0) selEnd else -1
        val previousComposition = word.composition
        clearRequestState()
        if (previousComposition.isNotEmpty()) {
            val remaining = previousComposition.dropLast(1)
            if (remaining.isEmpty()) {
                word.deleteBackward()
                editor.commitText("")
                underlinedComposition = null
                compositionCursor = -1
                if (cursor > 0) {
                    selStart = cursor - 1
                    selEnd = cursor - 1
                } else {
                    syncSelection()
                }
            } else if (sendComposingText(remaining)) {
                word.deleteBackward()
                val expected = if (cursor > 0) cursor - 1 else -1
                if (expected >= 0) {
                    selStart = expected
                    selEnd = expected
                    compositionCursor = expected
                } else {
                    compositionCursor = -1
                    syncSelection()
                }
            } else {
                // The host rejected the edit: never advance the local word optimistically.
                compositionCursor = -1
                syncSelection()
                val kept = word.composition
                if (kept.isNotEmpty() && editor.textBeforeCursor(kept.length) != kept) {
                    word.resetComposition()
                    editor.finishComposingText()
                    underlinedComposition = null
                }
            }
            requestSuggestions()
            emitTrace(TraceAction.BACKSPACE)
            return
        }
        word.deleteBackward()
        val deleted = editor.deleteSurroundingText(1, 0)
        if (!deleted) {
            editor.sendDeleteKey()
        } else if (cursor > 0) {
            selStart = cursor - 1
            selEnd = cursor - 1
        } else {
            syncSelection()
        }
        requestSuggestions()
        emitTrace(TraceAction.BACKSPACE)
    }

    fun moveCursor(steps: Int) {
        if (steps == 0 || applyingChip) return
        syncSelection()
        if (word.composition.isNotEmpty()) {
            val hadComposition = word.composition.isNotEmpty()
            word.resetComposition()
            if (hadComposition) editor.finishComposingText()
            underlinedComposition = null
            compositionCursor = -1
            clearRequestState()
        }
        var remaining = steps
        if (selStart < 0 || selEnd < 0) {
            fallbackDpad(remaining)
            return
        }
        if (selStart != selEnd) {
            clearRequestState()
            val edge = CursorMotion.selectionEdge(selStart, selEnd, remaining)
            val collapsed = editor.setSelection(edge, edge)
            if (!collapsed) {
                fallbackDpad(remaining - directionSign(remaining))
                return
            }
            selStart = edge
            selEnd = edge
            remaining -= directionSign(remaining)
            if (remaining == 0) {
                requestSuggestions()
                return
            }
        }
        val caret = selStart
        val span = abs(remaining)
        val beforeLen = editor.textBeforeCursor(span)?.length
        val afterLen = editor.textAfterCursor(span)?.length
        if (beforeLen == null || afterLen == null) {
            fallbackDpad(remaining)
            return
        }
        val target = CursorMotion.moveCaret(caret, remaining, beforeLen, afterLen)
        if (target == caret) {
            requestSuggestions()
            return
        }
        val moved = editor.setSelection(target, target)
        if (moved) {
            selStart = target
            selEnd = target
            clearRequestState()
            requestSuggestions()
        } else {
            fallbackDpad(remaining)
        }
    }

    private fun fallbackDpad(steps: Int) {
        if (steps != 0) editor.sendDpad(steps)
        syncSelection()
        clearRequestState()
        requestSuggestions()
    }

    private fun directionSign(steps: Int): Int = if (steps > 0) 1 else -1

    fun onEnter(): String? {
        if (applyingChip) return null
        syncSelection()
        if (selectionNonEmpty()) {
            clearForSelection()
            onChipsChanged()
            emitTrace(TraceAction.BOUNDARY, char = "\n", kind = "enter")
            return null
        }
        val pending = word.onEnter()
        underlinedComposition = null
        compositionCursor = -1
        clearRequestState()
        emitTrace(TraceAction.BOUNDARY, char = "\n", kind = "enter")
        return pending
    }

    fun tapChip(
        chip: SuggestionChip,
        onApplied: (SuggestionChip) -> Unit = {},
    ): ChipApplyOutcome {
        if (applyingChip || chip.kind == SuggestionKind.ADD_WORD) return ChipApplyOutcome.Ignored
        if (!isCurrentChip(chip)) return ChipApplyOutcome.Ignored
        return applyChip(chip, slotOf(chip), onApplied)
    }

    /**
     * Applies a validated menu candidate with the same text commit rules as an
     * equivalent strip chip. Menu rows never occupy a slot, so their CHIP trace omits
     * it; stale rows and the non-editing ADD_WORD/DISMISS rows are rejected first.
     */
    fun tapWordMenuItem(
        item: WordMenuItem,
        onApplied: (SuggestionChip) -> Unit = {},
    ): ChipApplyOutcome {
        if (applyingChip) return ChipApplyOutcome.Ignored
        if (item.kind == WordMenuItemKind.ADD_WORD || item.kind == WordMenuItemKind.DISMISS) {
            return ChipApplyOutcome.Ignored
        }
        if (!isCurrentMenuItem(item)) return ChipApplyOutcome.Ignored
        val chip = SuggestionChip(
            text = item.text,
            kind = when (item.kind) {
                WordMenuItemKind.CORRECTION -> SuggestionKind.CORRECTION
                WordMenuItemKind.SPLIT -> SuggestionKind.SPLIT
                else -> SuggestionKind.PREFIX
            },
            score = item.score,
            auto = item.auto,
        )
        return applyChip(chip, null, onApplied)
    }

    private fun applyChip(
        chip: SuggestionChip,
        slot: Int?,
        onApplied: (SuggestionChip) -> Unit,
    ): ChipApplyOutcome {
        // Applying a current chip or menu row invalidates the unknown-word mark; a later
        // result may mark the word again.
        word.clearUnknownWord()
        // Every accepted chip or menu row is traced, even when the decision below ignores it.
        emitTrace(
            TraceAction.CHIP,
            kind = chip.kind.name,
            slot = slot,
            label = chip.text,
        )
        syncSelection()
        val hasSel = selectionNonEmpty()
        val rules = rulesProvider()
        val after = editor.textAfterCursor(1)
        val midWord = TextContextParser.isMidWord(after, rules)
        val cursorAtWordEnd = ChipCommit.isCursorAtWordEnd(after, rules)
        val localComposition = word.composition
        val request = word.currentRequest
        // The local composition only counts while the host still shows it before the cursor;
        // otherwise the chip is decided like a committed-word tap.
        val compositionActive = localComposition.isNotEmpty() &&
            editor.textBeforeCursor(localComposition.length) == localComposition
        val staleComposition = localComposition.isNotEmpty() && !compositionActive
        if (staleComposition) {
            word.resetComposition()
            editor.finishComposingText()
            underlinedComposition = null
            compositionCursor = -1
            clearRequestState()
        }
        val previousTextMatches: Boolean? =
            if (!compositionActive && !hasSel && request is SuggestionRequest.ForWord &&
                request.word.isNotEmpty()
            ) {
                val window = editor.textBeforeCursor(request.word.length + 1)
                ChipCommit.previousWordMatches(window, request.word, rules)
            } else {
                null
            }
        val decision = ChipCommit.decide(
            request = request,
            chip = chip,
            compositionActive = compositionActive,
            hasSelection = hasSel,
            cursorAtWordEnd = cursorAtWordEnd,
            midWord = midWord,
            previousTextMatches = previousTextMatches,
            textAfterCursor = after,
            rules = rules,
        )
        when (decision) {
            is ChipTapDecision.Ignore -> {
                requestSuggestions()
                // The unknown-word mark was cleared above; drop any host underline that
                // is still alive even when the request above is deduped or finds no engine.
                syncUnderlinedComposition()
                return ChipApplyOutcome.Ignored
            }
            is ChipTapDecision.Replace -> {
                var applied = false
                applyingChip = true
                try {
                    // Close any host composing region left over before deleting or committing.
                    if (!compositionActive && !staleComposition) editor.finishComposingText()
                    if (!editor.deleteSurroundingText(decision.deleteCount, 0)) {
                        applyingChip = false
                        requestSuggestions()
                        syncUnderlinedComposition()
                        return ChipApplyOutcome.Ignored
                    }
                    word.applyChip(chip)
                    underlinedComposition = null
                    clearRequestState()
                    if (editor.commitText(decision.text)) {
                        onApplied(chip)
                        applied = true
                    } else {
                        // The word was already deleted: restore it instead of losing text.
                        val original = (request as? SuggestionRequest.ForWord)?.word.orEmpty()
                        if (original.isNotEmpty()) editor.commitText(original)
                    }
                } finally {
                    applyingChip = false
                }
                compositionCursor = -1
                syncSelection()
                requestSuggestions()
                if (applied) {
                    emitTrace(TraceAction.COMMIT, kind = "replace", label = chip.text)
                    return ChipApplyOutcome.Replaced(decision.text)
                }
                return ChipApplyOutcome.Ignored
            }
            is ChipTapDecision.Insert -> {
                var applied = false
                var insertText = ""
                applyingChip = true
                try {
                    val base = word.applyChip(chip)
                    underlinedComposition = null
                    clearRequestState()
                    insertText = ChipCommit.adjustCommitText(base, chip, after, rules)
                    if (!compositionActive && !staleComposition) editor.finishComposingText()
                    // Delete the verified composition first: if the host lost its composing
                    // region, commitText alone would append the chip after the word.
                    val deletedComposition = compositionActive &&
                        editor.deleteSurroundingText(localComposition.length, 0)
                    if (editor.commitText(insertText)) {
                        onApplied(chip)
                        applied = true
                    } else if (deletedComposition) {
                        editor.commitText(localComposition)
                    }
                } finally {
                    applyingChip = false
                }
                compositionCursor = -1
                syncSelection()
                requestSuggestions()
                if (applied) {
                    emitTrace(TraceAction.COMMIT, kind = "insert", label = chip.text)
                    return ChipApplyOutcome.Inserted(insertText)
                }
                return ChipApplyOutcome.Ignored
            }
        }
    }
}

/**
 * Builds the bounded state attached to each recorded trace event. Field text is read
 * best-effort from the editor, local word/composition/request come from the session,
 * chips from the last rendered strip and pack/engine flags from the service.
 */
object TraceStateBuilder {
    fun build(
        editor: Editor,
        session: EditorSession,
        shownChips: List<SuggestionChip?>,
        pack: InstalledPack?,
        engine: BloodEngine?,
        autocorrect: Boolean,
        suggestions: Boolean,
        rules: PackRules?,
    ): TraceState {
        val before = try {
            editor.textBeforeCursor(TraceRecorder.MAX_BEFORE_SCALARS)
        } catch (_: Throwable) {
            null
        }.orEmpty()
        val after = try {
            editor.textAfterCursor(TraceRecorder.MAX_AFTER_SCALARS)
        } catch (_: Throwable) {
            null
        }.orEmpty()
        val composition = session.composition
        val word = if (composition.isNotEmpty()) {
            composition
        } else {
            TextContextParser.parse(before, rules).currentWord
        }
        val request = session.currentRequest
        val requestName = when (request) {
            is SuggestionRequest.ForWord -> "ForWord"
            is SuggestionRequest.ForNextWord -> "ForNextWord"
            SuggestionRequest.None -> "None"
        }
        // ForNextWord stores (prev2, prev1) as (prev, current) in the request.
        val prev1 = when (request) {
            is SuggestionRequest.ForWord -> request.prev
            is SuggestionRequest.ForNextWord -> request.current
            SuggestionRequest.None -> ""
        }
        val prev2 = when (request) {
            is SuggestionRequest.ForWord -> request.prev2
            is SuggestionRequest.ForNextWord -> request.prev
            SuggestionRequest.None -> ""
        }
        val chips = shownChips.mapIndexedNotNull { slot, chip ->
            chip?.let { TraceChip(it.kind.name, slot, it.text) }
        }
        return TraceState(
            textBefore = before,
            textAfter = after,
            word = word,
            composition = composition,
            prev1 = prev1,
            prev2 = prev2,
            request = requestName,
            chips = chips,
            pack = pack?.let { "${it.id} ${it.version}" }.orEmpty(),
            engine = engine?.status?.name.orEmpty(),
            autocorrect = autocorrect,
            suggestions = suggestions,
        )
    }
}
