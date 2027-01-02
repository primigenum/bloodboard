package primigenum.blood.keyboard

import kotlin.math.abs

// Pure editing-session logic extracted from TecladoBloodService: selection, composition,
// cursor moves and chip commits. Android InputConnection calls go through Editor and
// engine calls through SuggestionEngine so every transition stays JVM-testable.

// Upper bound for host text reads that derive or verify the caret prefix: the
// selection fallback when ExtractedText is unavailable, uncertain composing-span
// bounds and chip prefix capture/verification/restore. Beyond this bound the action
// aborts safely (unknown selection, false, null/hostUnsafe) instead of asking the
// host for a huge document prefix read.
private const val HOST_TEXT_LIMIT = 4096

// Upper bound for the selection-context scan used by the CHIP snapshot: rebuilding the
// text before a previous caret that sits before the selection reads at most this many
// chars backwards so a chip ignored with a far selection never asks for a huge read.
private const val SELECTION_CONTEXT_SCAN = 4096

// Upper bound for the forward gap read when the previous caret sits after the selection
// range: the snapshot only keeps 256 chars before that caret, so this covers moderate
// gaps (e.g. 5004 chars) while staying far from a 1M field read; larger gaps degrade to
// an empty prefix through the coverage rule in selectionTraceSnapshot.
private const val SELECTION_GAP_SCAN = 16384

// Cap for the in-memory set of unknown words committed with the danger spans in the
// current field; oldest entries are evicted so a long session stays bounded.
private const val MARKED_UNKNOWN_WORD_LIMIT = 64

// Bounded retries for transient host failures: a plain rewrite after ADD_WORD and an
// underline sync skipped without host verification. Each retry is armed once and runs
// on a later selection callback/transition, never in a loop.
private const val PLAIN_REWRITE_RETRY_LIMIT = 1
private const val UNDERLINE_SYNC_RETRY_LIMIT = 2

data class EditorExtract(val selectionStart: Int, val selectionEnd: Int)

/** Action notification emitted to the optional trace sink; fields mirror TraceRecorder.record. */
data class EditorTraceEvent(
    val action: TraceAction,
    val char: String? = null,
    val kind: String? = null,
    val slot: Int? = null,
    val label: String? = null,
    val textSnapshot: TraceTextSnapshot? = null,
    val requestId: Long? = null,
    val latencyMs: Long? = null,
    val outcome: String? = null,
    val op: String? = null,
    val hostOk: Boolean? = null,
    val failed: List<String> = emptyList(),
    val decision: String? = null,
    val deleteCount: Long? = null,
    val stopReason: String? = null,
    // Explicit word for read-free v2 events (RESULT/HOST) and the committed-word override
    // on BOUNDARY/COMMIT; null keeps the snapshot-derived word.
    val word: String? = null,
    val composition: String? = null,
    val prev1: String? = null,
    val prev2: String? = null,
    val request: String? = null,
    val chips: List<TraceChip>? = null,
    // Additive v2 tokens (no user text): closed strip kind per visible slot, whether
    // the current word is unknown, and the cancellation reason of a cancelled RESULT.
    val stripKinds: List<String>? = null,
    val unknownWord: Boolean? = null,
    val cancelReason: String? = null,
    // Additive v2 no-text diagnostics: WORD_MENU open/reason/origin, CHIP_DROPPED
    // reason, ignored-chip reason with code-unit lengths, and the skipped reason of a
    // HOST sync_composition. Closed tokens/booleans/integers only.
    val menuOpen: Boolean? = null,
    val reason: String? = null,
    val origin: String? = null,
    val ignoreReason: String? = null,
    val compositionLen: Long? = null,
    val wordLen: Long? = null,
    val skippedReason: String? = null,
    // Closed token of the plain rewrite attempted after ADD_WORD (ADD_WORD events only).
    val plainRewrite: String? = null,
)

/**
 * Internal switch for a tap on a committed marked unknown word (plan r2 decision 2).
 * [OPEN_MENU] keeps the confirmed-tap request that opens the menu (current default);
 * [STRIP_ONLY] leaves the menu reachable only through the strip's unknown-word chip.
 */
enum class ConfirmedWordTapMode { OPEN_MENU, STRIP_ONLY }

private fun boundaryKind(text: String): String = when (text) {
    " " -> "space"
    "\n" -> "enter"
    else -> "punct"
}

/**
 * Word recorded on a direct COMMIT event: the trailing token of the committed text
 * without its boundary separator, so "hola " records "hola" and a separator records "".
 */
internal fun committedTraceWord(text: String, rules: PackRules? = null): String {
    var end = text.length
    while (end > 0 && !TextContextParser.isTokenCharAt(text, end - 1, rules)) end--
    var start = end
    while (start > 0 && TextContextParser.isTokenCharAt(text, start - 1, rules)) start--
    return text.substring(start, end)
}

// Chip commits append at most one trailing space; the trace word drops it and keeps the
// chip text as committed, including non-letter synthetic tokens and multi-word splits.
private fun chipTraceWord(committedText: String): String = committedText.removeSuffix(" ")

/** Result of verifying a chip deletion against the authoritative host text/caret. */
private enum class ChipDeleteOutcome {
    DELETED,
    NOT_DELETED,
    CORRUPTED,
}

/** Result of committing a chip text and verifying the expected host text afterwards. */
private enum class ChipCommitOutcome {
    COMMITTED,
    REJECTED,
    MISMATCH,
}

/**
 * Result of rewriting the confirmed unknown word as plain text after ADD_WORD. [token] is
 * the closed diagnostic name; retries only cover transient host failures.
 */
enum class PlainRewriteOutcome(val token: String) {
    OK("ok"),
    FAILED_NOT_CONFIRMED("failed_not_confirmed"),
    FAILED_NOT_ALLOWED("failed_not_allowed"),
    FAILED_COMPOSITION("failed_composition"),
    FAILED_SELECTION("failed_selection"),
    FAILED_HOST_UNCERTAIN("failed_host_uncertain"),
    FAILED_CARET("failed_caret"),
    FAILED_UNVERIFIED("failed_unverified"),
    FAILED_WORD_END("failed_word_end"),
    FAILED_NO_WINDOW("failed_no_window"),
    FAILED_MISMATCH("failed_mismatch"),
    FAILED_FINISH("failed_finish"),
    FAILED_DELETE("failed_delete"),
    FAILED_COMMIT("failed_commit"),
}

interface Editor {
    fun textBeforeCursor(length: Int): String?
    fun textAfterCursor(length: Int): String?
    fun selectedText(): String?
    fun extractedSelection(): EditorExtract?
    fun setComposingText(text: CharSequence): Boolean
    fun setComposingRegion(start: Int, end: Int): Boolean
    fun finishComposingText(): Boolean
    fun commitText(text: CharSequence): Boolean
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
 * Decides whether a start-input callback must reset the field state. Every start on the
 * same connection (onStartInput plus onStartInputView for one field, or the keyboard view
 * shown again) keeps the current composition, chips and cursor cache, so a service
 * beginField happens once per field; a new connection or a start after clear() resets the
 * field as before. [restarting] is kept in the signature for the call sites that still
 * report it.
 */
class FieldStartTracker {
    private var connection: Any? = null
    private var active: Boolean = false

    /** Returns true when the caller must reset the field state for this connection. */
    fun shouldReset(connection: Any?, @Suppress("UNUSED_PARAMETER") restarting: Boolean): Boolean {
        val sameField = active && connection != null && connection === this.connection
        if (sameField) return false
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
    // spanLength is how many leading chars get the danger spans; the rest of the text
    // stays plain (e.g. a boundary appended after a committed unknown word).
    private val compositionStyler: (text: String, underline: Boolean, spanLength: Int) -> CharSequence =
        { text, _, _ -> text },
    private val traceClockMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val confirmedTapMode: ConfirmedWordTapMode = ConfirmedWordTapMode.OPEN_MENU,
) {
    val word = WordSession()

    var selStart: Int = -1
        private set
    var selEnd: Int = -1
        private set
    private var compositionCursor: Int = -1
    // Last composing span reported by the host through onUpdateSelection candidates;
    // -1 means unknown. Used to refuse rewriting a wider span during underline sync.
    private var hostComposingStart: Int = -1
    private var hostComposingEnd: Int = -1
    // Set when finishComposingText() is rejected: the host may still own a wider
    // composing region, so writes must re-resolve or abort and underline resyncs wait.
    private var hostCompositionUncertain: Boolean = false
    // Set when finishComposingText() accepted the close but the host may keep the
    // composing span alive (finishKeepsComposing); the next write re-bounds it to the
    // selection range or caret point before touching text.
    private var hostSpanNeedsBound: Boolean = false
    private var lastRequestContext: TextContext? = null
    private var lastRequestEngine: SuggestionEngine? = null
    private var lastRequestPosition: Int = -1
    private var applyingChip: Boolean = false
    // Caret right after a chip commit that wrote a trailing space; an attached sign then
    // consumes that space so the sign stays joined to the predicted word.
    private var chipSpacePending: Boolean = false
    private var chipSpaceCaret: Int = -1
    private var chipSpaceText: String = ""
    // Armed after an applied chip write: the host can deliver late selection callbacks
    // replaying the intermediate carets of that write. While armed, a callback whose
    // offsets disagree with the host's real selection is an own-write echo, not a move.
    private var chipEchoGuard: Boolean = false
    // Composition text and styling last accepted by the host; null when unknown (field
    // reset, closed span or no accepted write yet). Tracking the plain presentation as
    // well as the underlined one skips identical setComposingText resends.
    private var presentedComposition: String? = null
    private var presentedUnderline: Boolean = false
    // Unknown words committed with the danger spans in this field, oldest first, so a
    // tap on a word that stays red can be recognized later. Never persisted or traced.
    private val markedUnknownWords = LinkedHashSet<String>()
    // Unknown word handed to the service by the last onEnter, so its commit can carry the
    // danger spans before the service reports the write back through confirmEnterCommit.
    private var enterMarkedWord: String? = null
    // Set by onEnter when an Enter will reach the host; the service calls traceEnter after
    // committing it so the BOUNDARY snapshot already carries the post-commit text.
    private var enterTracePending: Boolean = false
    // Composition captured before onEnter clears it, emitted as the Enter BOUNDARY word.
    private var enterTraceWord: String = ""
    // Tap on a marked committed word: the pending ForWord request (token, host word and
    // caret when issued), the confirmed word whose unknown-word menu is open and the
    // one-shot open request the service turns into the view's modal menu.
    private class PendingConfirmed(
        val token: Long,
        val word: String,
        val cursor: Int,
        val revision: Long,
        val openMenu: Boolean,
    )
    private var pendingConfirmed: PendingConfirmed? = null
    private var confirmedWord: String? = null
    private var menuOpenRequested: Boolean = false
    // Bumped on every observed text/selection change so a pending confirmed request can
    // only resolve while the caret and text it was issued for are untouched.
    private var stateRevision: Long = 0L
    // Depth of synchronous host mutations issued by the session; callbacks fired while
    // > 0 are echoes of our own write, never a genuine user tap.
    private var hostEditDepth: Int = 0

    // Bounded retry state: a plain rewrite the host failed transiently and an underline
    // sync skipped without verification. Both run once per later selection callback and
    // stop after their retry budget, so no transition loops.
    private var pendingPlainRewrite: String? = null
    private var plainRewriteRetriesLeft: Int = 0
    private var underlineSyncRetryPending: Boolean = false
    private var underlineSyncRetriesLeft: Int = 0

    // Bounded text cache shared by one action's reads; any host write or selection/text
    // change invalidates it. The key is the session selection the read was taken at.
    private class CachedText(val text: String, val limit: Int)

    private var beforeCache: CachedText? = null
    private var afterCache: CachedText? = null
    private var cacheSelStart: Int = -1
    private var cacheSelEnd: Int = -1
    // Trace snapshot captured right after an engine result, before the underline sync
    // rewrites the host and invalidates the text cache; used by later ADD_WORD events
    // so they still carry the action's text_before without extra reads.
    private var cachedChipSnapshot: TraceTextSnapshot? = null

    // Expected onUpdateSelection ack for our own last write: matching selection and
    // candidates confirm it without reads or a resend.
    private class ExpectedAck(
        val selStart: Int,
        val selEnd: Int,
        val candStart: Int,
        val candEnd: Int,
    )

    private var expectedAck: ExpectedAck? = null
    private var selectionConfirmed: Boolean = false
    // Set once a host callback matches our own expected write in this field; from then on
    // the expected selection of an accepted write is trusted across lagging callbacks.
    private var hostAckProven: Boolean = false

    // Assigned by the IME service only while recording is enabled and the field is not
    // private; null keeps the typing path free of tracing work. Dropping the sink discards
    // any pending traced request without emitting (private field / tracing disabled).
    var traceSink: ((EditorTraceEvent) -> Unit)? = null
        set(value) {
            field = value
            if (value == null) pendingTrace = null
        }

    private class PendingTrace(
        val requestId: Long,
        val token: Long,
        val request: SuggestionRequest,
        val sentAtMs: Long,
    )

    private class HostOps {
        val failed = LinkedHashSet<String>()
        var attempted: Boolean = false
        var deleteCount: Long? = null

        fun record(op: String, ok: Boolean) {
            attempted = true
            if (!ok) failed.add(op)
        }
    }

    private var traceRequestSeq: Long = 0L
    private var pendingTrace: PendingTrace? = null
    private var hostOps: HostOps? = null

    val flags: EditorFlags
        get() = word.flags
    val hostCompositionUnsafe: Boolean
        get() = hostCompositionUncertain || hostSpanNeedsBound
    var autocorrectEnabled: Boolean
        get() = word.autocorrectEnabled
        set(value) { word.autocorrectEnabled = value }
    var suggestionsEnabled: Boolean
        get() = word.suggestionsEnabled
        set(value) {
            word.suggestionsEnabled = value
            if (!value) {
                markedUnknownWords.clear()
                enterMarkedWord = null
                pendingConfirmed = null
                confirmedWord = null
                menuOpenRequested = false
                pendingPlainRewrite = null
                plainRewriteRetriesLeft = 0
                underlineSyncRetryPending = false
                underlineSyncRetriesLeft = 0
                stateRevision++
                syncUnderlinedComposition()
            }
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

    fun resetField(newFlags: EditorFlags, keepHostCompositionFlags: Boolean = false) {
        word.resetField(newFlags)
        selStart = -1
        selEnd = -1
        compositionCursor = -1
        resetHostComposition()
        // A reset in the same connection (settings/pack change) must not drop the host
        // protection when the preceding prepare failed to bound a surviving span.
        if (!keepHostCompositionFlags) {
            hostCompositionUncertain = false
            hostSpanNeedsBound = false
        }
        applyingChip = false
        clearChipSpace()
        clearPresentedComposition()
        markedUnknownWords.clear()
        enterMarkedWord = null
        enterTracePending = false
        enterTraceWord = ""
        pendingConfirmed = null
        confirmedWord = null
        menuOpenRequested = false
        pendingPlainRewrite = null
        plainRewriteRetriesLeft = 0
        underlineSyncRetryPending = false
        underlineSyncRetriesLeft = 0
        stateRevision++
        pendingTrace = null
        cachedChipSnapshot = null
        clearSelectionConfirmation()
        hostAckProven = false
        invalidateTextCache()
        clearRequestState()
    }

    fun cancelPending(): List<SuggestionChip> {
        val chips = word.cancelPending()
        clearChipSpace()
        pendingConfirmed = null
        confirmedWord = null
        menuOpenRequested = false
        stateRevision++
        syncUnderlinedComposition()
        return chips
    }

    fun clearChips() {
        word.clearChips()
        clearChipSpace()
        pendingConfirmed = null
        confirmedWord = null
        menuOpenRequested = false
        stateRevision++
        syncUnderlinedComposition()
    }

    /** Drops cached request identity so the next suggestion request is never deduped. */
    fun invalidateRequestCache() {
        word.clearUnknownWord()
        word.clearNextWordRetention()
        clearChipSpace()
        pendingConfirmed = null
        confirmedWord = null
        menuOpenRequested = false
        stateRevision++
        clearRequestState()
        syncUnderlinedComposition()
    }

    /** One-shot flag set when a confirmed-word result must open the modal menu. */
    fun consumeWordMenuOpenRequest(): Boolean {
        if (!menuOpenRequested) return false
        menuOpenRequested = false
        return true
    }

    private fun clearRequestState() {
        lastRequestContext = null
        lastRequestEngine = null
        lastRequestPosition = -1
    }

    /** The unknown-word mark covers its word and any live continuation of it. */
    private fun shouldUnderlineComposition(text: String): Boolean {
        val state = word.unknownWord ?: return false
        return text.isNotEmpty() && state.word.isNotEmpty() && text.startsWith(state.word)
    }

    private fun presentationMatches(text: String, underline: Boolean): Boolean =
        presentedComposition == text && presentedUnderline == underline

    private fun notePresentedComposition(text: String, underline: Boolean) {
        presentedComposition = text
        presentedUnderline = underline
    }

    private fun clearPresentedComposition() {
        presentedComposition = null
        presentedUnderline = false
    }

    private fun composingText(
        text: String,
        underline: Boolean,
        spanLength: Int = text.length,
    ): CharSequence = compositionStyler(text, underline, spanLength)

    /** True while [word] is a committed unknown word still marked with the danger spans. */
    fun isMarkedUnknownWord(word: String): Boolean = word in markedUnknownWords

    private fun markedUnknownWordKey(word: String): String? =
        markedUnknownWords.firstOrNull { it == word }
            ?: markedUnknownWords.firstOrNull { it.equals(word, ignoreCase = true) }

    fun forgetMarkedUnknownWord(word: String) {
        val key = markedUnknownWordKey(word) ?: return
        markedUnknownWords.remove(key)
    }

    /** Drops marked words covered by a selection that is about to be replaced or deleted. */
    private fun forgetSelectedMarkedWord() {
        if (markedUnknownWords.isEmpty()) return
        val selected = editor.selectedText() ?: return
        val covered = markedUnknownWords.filter { selected.contains(it, ignoreCase = true) }
        for (key in covered) markedUnknownWords.remove(key)
    }

    private fun rememberMarkedUnknownWord(word: String) {
        if (word.isEmpty()) return
        markedUnknownWords.remove(word)
        markedUnknownWords.add(word)
        while (markedUnknownWords.size > MARKED_UNKNOWN_WORD_LIMIT) {
            markedUnknownWords.remove(markedUnknownWords.first())
        }
    }

    /** Same gating as the underlined unknown-word presentation and the word menu. */
    private fun confirmedTapAllowed(): Boolean =
        suggestionsSetting() && word.suggestionsEnabled &&
            !word.flags.noSuggestions && !word.flags.noPersonalizedLearning

    /** Clears tap/menu state; a confirmed unknown-word mark belongs to an empty composition. */
    private fun clearConfirmedWord() {
        pendingConfirmed = null
        confirmedWord = null
        menuOpenRequested = false
        stateRevision++
        if (word.composition.isEmpty()) word.clearUnknownWord()
    }

    /** Same-word validation used by the confirmed menu and its plain rewrite. */
    fun isConfirmedWord(word: String): Boolean {
        val confirmed = confirmedWord ?: return false
        return confirmed.equals(word, ignoreCase = true) &&
            markedUnknownWordKey(confirmed) != null
    }

    /**
     * Sends the composition to the host and keeps the underlined-presentation mark in
     * sync. A rejected call leaves the previous mark untouched so a later result retries
     * the plain or underlined presentation instead of trusting a stale one.
     */
    private fun sendComposingText(text: String): Boolean {
        val hadPendingSpan = hostCompositionUncertain || hostSpanNeedsBound
        if (!ensureHostSpanReadyForWrite()) return false
        val underline = shouldUnderlineComposition(text)
        // Same text and spans already accepted by the host: no redundant IPC, unless a
        // pending span settle just rewrote the host range.
        if (!hadPendingSpan && presentationMatches(text, underline)) return true
        val ok = hostSetComposingText(composingText(text, underline))
        if (ok) notePresentedComposition(text, underline)
        return ok
    }

    private fun resetHostComposition() {
        hostComposingStart = -1
        hostComposingEnd = -1
    }

    /**
     * Closes the host composing span at [boundStart]..[boundEnd]. finishComposingText()
     * returning true does not prove the span is gone: a host may keep the composing
     * region alive, so the explicit setComposingRegion bound replaces any surviving span
     * with the safe range before the caller writes. The bound is attempted even when
     * finish is rejected, since an accepted setComposingRegion narrows the surviving
     * region regardless (same contract as resolveUncertainHostComposition). If the bound
     * is rejected too, the uncertain flag mirrors the rejected finish and callers abort
     * or re-resolve. A host that ignores setComposingRegion while returning true remains
     * an accepted residual limit (Editor exposes no span query).
     */
    private fun closeHostCompositionAt(boundStart: Int, boundEnd: Int): Boolean {
        val finished = hostFinishComposingText()
        resetHostComposition()
        clearPresentedComposition()
        hostSpanNeedsBound = false
        if (boundStart >= 0 && boundEnd >= boundStart &&
            hostSetComposingRegion(boundStart, boundEnd)
        ) {
            hostComposingStart = boundStart
            hostComposingEnd = boundEnd
            hostCompositionUncertain = false
            return true
        }
        hostCompositionUncertain = !finished
        return finished
    }

    /**
     * Closes the host composing span without writing the bound yet. A successful
     * finishComposingText() may leave the span alive (finishKeepsComposing), so the next
     * write must bound it to the selection/caret that is current at that moment; awaiting
     * the write avoids creating a zero-length composing region when nothing follows and
     * keeps moved carets from inheriting the old span. A rejected close raises the
     * uncertain flag until a bounded write or authoritative callback proves the region.
     */
    private fun closeHostComposition(): Boolean {
        val finished = hostFinishComposingText()
        resetHostComposition()
        clearPresentedComposition()
        hostCompositionUncertain = !finished
        hostSpanNeedsBound = finished
        return finished
    }

    /**
     * Prepares the host composing span for a write at the current selection. A rejected
     * finish is re-resolved; a span that may have survived a successful finish is re-bound
     * to the selection range (or caret point) so commitText/setComposingText replace only
     * the intended text. A host that rejects the bound after an accepted finish is trusted
     * to have closed the span (hosts without setComposingRegion support must keep typing);
     * only a rejected finish keeps blocking through resolveUncertainHostComposition.
     */
    private fun ensureHostSpanReadyForWrite(): Boolean {
        if (hostCompositionUncertain) return resolveUncertainHostComposition()
        if (!hostSpanNeedsBound) return true
        val start = selStart
        val end = selEnd
        if (start < 0 || end < 0) return false
        val boundStart = minOf(start, end)
        val boundEnd = maxOf(start, end)
        if (!hostSetComposingRegion(boundStart, boundEnd)) {
            // The pending flag follows an accepted finishComposingText(), so a host without
            // setComposingRegion support is trusted to have closed the span instead of
            // blocking every following write. The double fault (finish lied and the host
            // also rejects or ignores the region) stays an accepted residual limit.
            hostSpanNeedsBound = false
            hostCompositionUncertain = false
            return true
        }
        hostComposingStart = boundStart
        hostComposingEnd = boundEnd
        hostCompositionUncertain = false
        hostSpanNeedsBound = false
        return true
    }

    private fun setHostComposingRegion(start: Int, end: Int): Boolean {
        val ok = hostSetComposingRegion(start, end)
        if (ok) {
            hostCompositionUncertain = false
            hostSpanNeedsBound = false
        }
        return ok
    }

    /**
     * Bounds a surviving host composing span to a zero-length region at the caret before
     * an applyChip write. The host exposes no span query, so after an accepted
     * finishComposingText any span that survived must be narrowed before the write. The
     * bound cannot cover the word being replaced: AOSP BaseInputConnection
     * deleteSurroundingText anchors at a composing span that starts left of the caret,
     * so a span over the word makes the host delete the text before it instead of the
     * word itself. A zero-length region leaves nothing to replace (commitText inserts at
     * the caret) and a host that ignores setComposingRegion while keeping the span is
     * still caught by commit verification and restored. A rejected bound after an
     * accepted finish is tolerated (hosts without setComposingRegion support must keep
     * typing), so only a rejected finish keeps the uncertain flag raised.
     */
    private fun boundChipCompositionAtCaret() {
        val end = if (selStart >= 0 && selEnd >= 0 && selStart == selEnd) selEnd else -1
        val ok = end >= 0 && hostSetComposingRegion(end, end)
        hostSpanNeedsBound = false
        hostCompositionUncertain = false
        if (ok) {
            hostComposingStart = end
            hostComposingEnd = end
        }
    }

    private fun noteHostComposition(end: Int, length: Int) {
        if (end >= 0 && length >= 0) {
            hostComposingStart = end - length
            hostComposingEnd = end
            hostCompositionUncertain = false
            hostSpanNeedsBound = false
        } else {
            resetHostComposition()
        }
    }

    /**
     * Resolves an uncertain host composing span before any write. When
     * finishComposingText was rejected the host may still own a wider region, so a
     * bounded setComposingRegion narrows it to the safe operation span: the selection
     * range, the current local composition ending at the caret, or the caret point.
     * Returns false without touching the host when bounds are invalid or the host
     * rejects the region; callers must then skip the edit and keep the flag so the
     * local word and the original text stay intact. The prefix read is bounded by
     * [HOST_TEXT_LIMIT] because resolving the span needs absolute host offsets; a null
     * or capped read aborts without writing. A host that returns true while ignoring
     * setComposingRegion (double fault not observable through the Editor API) remains
     * an accepted residual limit.
     */
    private fun resolveUncertainHostComposition(): Boolean {
        if (!hostCompositionUncertain) return true
        hostSpanNeedsBound = false
        val before = editor.textBeforeCursor(HOST_TEXT_LIMIT) ?: return false
        if (before.length >= HOST_TEXT_LIMIT) return false
        val startSel = selStart
        val endSel = selEnd
        val hasRange = startSel >= 0 && endSel >= 0 && startSel != endSel
        val composition = word.composition
        val start: Int
        val end: Int
        if (hasRange) {
            start = minOf(startSel, endSel)
            end = maxOf(startSel, endSel)
            // textBeforeCursor stops at the selection boundary, so the selection end is
            // checked against the selected text length instead of the prefix length.
            if (start < 0 || start > before.length) return false
            val selected = editor.selectedText()
            if (selected != null && selected.length != end - start) return false
        } else {
            val range = when {
                composition.isNotEmpty() && endSel >= composition.length &&
                    before.endsWith(composition) -> (endSel - composition.length) to endSel
                endSel >= 0 -> endSel to endSel
                startSel >= 0 -> startSel to startSel
                else -> return false
            }
            start = range.first
            end = range.second
            if (start < 0 || end < start || end > before.length) return false
        }
        if (start < 0 || end < start) return false
        if (!hostSetComposingRegion(start, end)) return false
        hostComposingStart = start
        hostComposingEnd = end
        hostCompositionUncertain = false
        hostSpanNeedsBound = false
        return true
    }

    /**
     * The host exposes no composing-span query, so a resend is trusted only when the
     * caret is collapsed at the known composition end, the last host-reported composing
     * span (if any) is exactly the composed word and the text before it equals it.
     */
    private fun hostCompositionVerified(composed: String): Boolean {
        if (composed.isEmpty()) return false
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return false
        if (compositionCursor >= 0 && compositionCursor != selEnd) return false
        if (hostComposingStart >= 0 || hostComposingEnd >= 0) {
            if (hostComposingStart != selEnd - composed.length ||
                hostComposingEnd != selEnd
            ) {
                return false
            }
        }
        // Verify against the live host text: a cached read from an earlier action can be
        // stale if the host caret moved without a callback and would overwrite it.
        return editor.textBeforeCursor(composed.length) == composed
    }

    private fun sendVerifiedComposingText(text: String, underline: Boolean): Boolean {
        val cursor = selEnd
        if (!ensureHostSpanReadyForWrite()) return false
        if (!hostSetComposingText(composingText(text, underline))) return false
        notePresentedComposition(text, underline)
        selStart = cursor
        selEnd = cursor
        compositionCursor = cursor
        noteHostComposition(cursor, text.length)
        expectHostAck()
        return true
    }

    /**
     * Reconciles the host composing span with the current unknown-word mark after an
     * engine result. Once the mark disappears while the composition is still alive the
     * composition is resent as plain text; an empty composition is never sent. A resend
     * is skipped unless the host still shows the exact composition at the caret, so a
     * wider or shifted host region is never overwritten.
     */
    private fun syncUnderlinedComposition() {
        val composed = word.composition
        val wanted = composed.takeIf { shouldUnderlineComposition(it) }
        // An empty composition needs no host write: drop any presented underline mark
        // instead of leaving it stale, and arm no retry.
        if (composed.isEmpty()) {
            if (presentedUnderline) {
                emitHostTrace(
                    "sync_composition",
                    HostOps(),
                    force = true,
                    skippedReason = "empty_composition",
                )
            }
            clearPresentedComposition()
            clearUnderlineSyncRetry()
            return
        }
        if (hostCompositionUncertain) {
            // Only report a blocked reconcile when there is something to reconcile:
            // a wanted underline or a presented one that must be downgraded.
            if (wanted != null || presentedUnderline) {
                emitHostTrace(
                    "sync_composition",
                    HostOps(),
                    force = true,
                    skippedReason = "host_uncertain",
                )
                armUnderlineSyncRetry()
            } else {
                clearUnderlineSyncRetry()
            }
            return
        }
        if (wanted != null) {
            if (presentationMatches(composed, underline = true)) {
                clearUnderlineSyncRetry()
                return
            }
            if (!hostCompositionVerified(composed)) {
                emitHostTrace(
                    "sync_composition",
                    HostOps(),
                    force = true,
                    skippedReason = "host_unverified",
                )
                armUnderlineSyncRetry()
                return
            }
            val ops = HostOps()
            val sent = withHostOps(ops) { sendVerifiedComposingText(composed, underline = true) }
            emitHostTrace("sync_composition", ops)
            if (sent && ops.failed.isEmpty()) clearUnderlineSyncRetry() else armUnderlineSyncRetry()
            return
        }
        // Only downgrade a previously underlined presentation; a plain composition already
        // presented never needs another setComposingText.
        if (!presentedUnderline) {
            clearUnderlineSyncRetry()
            return
        }
        if (!hostCompositionVerified(composed)) {
            emitHostTrace(
                "sync_composition",
                HostOps(),
                force = true,
                skippedReason = "host_unverified",
            )
            armUnderlineSyncRetry()
            return
        }
        val ops = HostOps()
        val sent = withHostOps(ops) { sendVerifiedComposingText(composed, underline = false) }
        emitHostTrace("sync_composition", ops)
        if (sent && ops.failed.isEmpty()) clearUnderlineSyncRetry() else armUnderlineSyncRetry()
    }

    /** Arms the bounded underline resync without resetting an already running retry budget. */
    private fun armUnderlineSyncRetry() {
        if (underlineSyncRetryPending) return
        underlineSyncRetryPending = true
        underlineSyncRetriesLeft = UNDERLINE_SYNC_RETRY_LIMIT
    }

    private fun clearUnderlineSyncRetry() {
        underlineSyncRetryPending = false
        underlineSyncRetriesLeft = 0
    }

    /**
     * Runs a pending underline resync from a later selection transition. The retry count
     * lives here instead of inside syncUnderlinedComposition so a skipped resync cannot
     * re-arm itself and loop.
     */
    private fun tryPendingUnderlineSync() {
        if (!underlineSyncRetryPending || applyingChip) return
        if (underlineSyncRetriesLeft <= 0) {
            clearUnderlineSyncRetry()
            return
        }
        underlineSyncRetriesLeft--
        syncUnderlinedComposition()
        if (underlineSyncRetriesLeft <= 0) clearUnderlineSyncRetry()
    }

    private fun invalidateTextCache() {
        beforeCache = null
        afterCache = null
        cacheSelStart = -1
        cacheSelEnd = -1
    }

    private fun cacheMatchesSelection(): Boolean =
        cacheSelStart == selStart && cacheSelEnd == selEnd

    private fun textCacheValid(): Boolean =
        cacheMatchesSelection() && beforeCache != null && afterCache != null

    private fun deriveBefore(cached: CachedText, limit: Int): String? {
        if (cached.limit >= limit) return cached.text.takeLast(limit)
        // A short answer means the host reached the text start, so a longer read matches.
        if (cached.text.length < cached.limit) return cached.text
        return null
    }

    private fun deriveAfter(cached: CachedText, limit: Int): String? {
        if (cached.limit >= limit) return cached.text.take(limit)
        if (cached.text.length < cached.limit) return cached.text
        return null
    }

    private fun readBefore(limit: Int): String? {
        val safeLimit = limit.coerceAtLeast(0)
        if (cacheMatchesSelection()) {
            val cached = beforeCache
            if (cached != null) {
                val derived = deriveBefore(cached, safeLimit)
                if (derived != null) return derived
            }
        }
        val value = try {
            editor.textBeforeCursor(safeLimit)
        } catch (_: Throwable) {
            null
        }
        if (value == null) return null
        if (!cacheMatchesSelection()) {
            beforeCache = null
            afterCache = null
            cacheSelStart = selStart
            cacheSelEnd = selEnd
        }
        beforeCache = CachedText(value, safeLimit)
        return value
    }

    private fun readAfter(limit: Int): String? {
        val safeLimit = limit.coerceAtLeast(0)
        if (cacheMatchesSelection()) {
            val cached = afterCache
            if (cached != null) {
                val derived = deriveAfter(cached, safeLimit)
                if (derived != null) return derived
            }
        }
        val value = try {
            editor.textAfterCursor(safeLimit)
        } catch (_: Throwable) {
            null
        }
        if (value == null) return null
        if (!cacheMatchesSelection()) {
            beforeCache = null
            afterCache = null
            cacheSelStart = selStart
            cacheSelEnd = selEnd
        }
        afterCache = CachedText(value, safeLimit)
        return value
    }

    /** Cached text before the cursor without touching the editor; null when no cache. */
    fun cachedTextBeforeCursor(length: Int): String? {
        if (!cacheMatchesSelection()) return null
        val cached = beforeCache ?: return null
        return deriveBefore(cached, length.coerceAtLeast(0))
    }

    private fun clearSelectionConfirmation() {
        expectedAck = null
        selectionConfirmed = false
    }

    private fun expectHostAck() {
        if (selStart < 0 || selEnd < 0) return
        expectedAck = ExpectedAck(selStart, selEnd, hostComposingStart, hostComposingEnd)
    }

    private fun ownWriteSelectionTrusted(): Boolean {
        if (!hostAckProven) return false
        val ack = expectedAck ?: return false
        return ack.selStart == selStart && ack.selEnd == selEnd
    }

    // Text cache read right after our own accepted write can seed the next action even
    // without an ack callback (cold typing keeps its single pair); external/callback
    // reads without that provenance do not survive a new action's EXT sync.
    private fun ownWriteCacheTrusted(): Boolean {
        val ack = expectedAck ?: return false
        return ack.selStart == selStart && ack.selEnd == selEnd
    }

    private fun noteHostWrite() {
        invalidateTextCache()
        clearSelectionConfirmation()
        stateRevision++
    }

    private fun rememberChipSpace(committedText: String) {
        if (committedText.endsWith(" ") && selStart >= 0 && selStart == selEnd) {
            chipSpacePending = true
            chipSpaceCaret = selStart
            chipSpaceText = committedText
        } else {
            clearChipSpace()
        }
    }

    private fun clearChipSpace() {
        chipSpacePending = false
        chipSpaceCaret = -1
        chipSpaceText = ""
        chipEchoGuard = false
    }

    private inline fun <T> hostEdit(block: () -> T): T {
        hostEditDepth++
        return try {
            block()
        } finally {
            hostEditDepth--
        }
    }

    /**
     * Reads the real host selection. Unlike the old cache-only path, a failed extraction
     * falls back to a bounded text read ([HOST_TEXT_LIMIT]) and resets the offsets to
     * unknown (-1) whenever the host cannot return text up to the caret (null or at the
     * cap) instead of keeping stale values or asking for a huge prefix read; the
     * selected-text fallback keeps a cached selection when the host cannot return
     * selected text. A selection confirmed by the host ack can skip the extraction while
     * the text cache is still valid and the host composition is not uncertain.
     */
    fun syncSelection(): Boolean {
        if (!hostCompositionUncertain && textCacheValid() &&
            (selectionConfirmed || ownWriteSelectionTrusted())
        ) {
            return true
        }
        val extracted = editor.extractedSelection()
        if (extracted != null && extracted.selectionStart >= 0 && extracted.selectionEnd >= 0) {
            val changed = extracted.selectionStart != selStart || extracted.selectionEnd != selEnd
            val cacheReusable = !changed && cacheMatchesSelection() &&
                (selectionConfirmed || ownWriteCacheTrusted())
            selStart = extracted.selectionStart
            selEnd = extracted.selectionEnd
            if (changed) {
                clearSelectionConfirmation()
                clearChipSpace()
                stateRevision++
            }
            // An unconfirmed EXT read starts a new action: cached text from an earlier
            // external read may be stale even when the selection offsets are equal.
            if (!cacheReusable) invalidateTextCache()
            return true
        }
        clearSelectionConfirmation()
        invalidateTextCache()
        val before = editor.textBeforeCursor(HOST_TEXT_LIMIT)
        if (before == null || before.length >= HOST_TEXT_LIMIT) {
            if (selStart != -1 || selEnd != -1) {
                clearChipSpace()
                stateRevision++
            }
            selStart = -1
            selEnd = -1
            return false
        }
        val after = editor.textAfterCursor(HOST_TEXT_LIMIT)
        if (after == null) {
            if (selStart != -1 || selEnd != -1) {
                clearChipSpace()
                stateRevision++
            }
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
        if (start != selStart || end != selEnd) {
            clearChipSpace()
            stateRevision++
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
        val activeComposition = state.word == word.composition && word.composition.isNotEmpty()
        val confirmed = word.composition.isEmpty() &&
            confirmedWord != null && state.word == confirmedWord &&
            markedUnknownWordKey(state.word) != null
        if (!activeComposition && !confirmed) return false
        return state.menu.any { it == item }
    }

    /**
     * Captures the bounded editor text shared by every trace event of one action.
     * Returns null without touching the editor when tracing is off; when on, the
     * snapshot derives from the action's text cache with no extra editor reads.
     */
    private fun captureTraceSnapshot(): TraceTextSnapshot? {
        if (traceSink == null) return null
        val before = if (cacheMatchesSelection()) {
            beforeCache?.let { deriveBefore(it, TraceRecorder.MAX_BEFORE_SCALARS) }
        } else {
            null
        }.orEmpty()
        val after = if (cacheMatchesSelection()) {
            afterCache?.let { deriveAfter(it, TraceRecorder.MAX_AFTER_SCALARS) }
        } else {
            null
        }.orEmpty()
        return TraceTextSnapshot(before, after)
    }

    /**
     * Snapshot derivable from the action's cached text pair without touching the editor.
     * Null while tracing is off or when only one side of the pair was cached.
     */
    private fun cachedTraceSnapshot(): TraceTextSnapshot? {
        if (traceSink == null) return null
        if (!cacheMatchesSelection()) return null
        val before = beforeCache?.let { deriveBefore(it, TraceRecorder.MAX_BEFORE_SCALARS) } ?: return null
        val after = afterCache?.let { deriveAfter(it, TraceRecorder.MAX_AFTER_SCALARS) } ?: return null
        return TraceTextSnapshot(before, after)
    }

    /**
     * Builds the CHIP pre-mutation snapshot from this action's live reads: the full
     * pre-window and the trace-bounded text after the caret. Returns null while tracing
     * is off so the OFF path keeps its minimal read lengths.
     */
    private fun chipTraceSnapshot(preWindow: String?, after: String?): TraceTextSnapshot? {
        if (traceSink == null) return null
        val before = preWindow?.takeLast(TraceRecorder.MAX_BEFORE_SCALARS).orEmpty()
        val tail = after.orEmpty().take(TraceRecorder.MAX_AFTER_SCALARS)
        return TraceTextSnapshot(before, tail)
    }

    /**
     * Keeps a CHIP snapshot live when a selection ignored the chip: reconstructs the text
     * immediately before [caret] from the current selection window (before + selected +
     * after). Every branch shares one coverage rule: only text that reaches [caret] is
     * emitted, and a short or missing read degrades to empty, never text after [caret].
     * The backwards read is bounded by [SELECTION_CONTEXT_SCAN] and the forward gap read
     * supplied in [after] by [SELECTION_GAP_SCAN]; both call sites
     * run in every trace mode to keep OFF/ON call parity, OFF only asking for length 1.
     */
    private fun selectionTraceSnapshot(
        caret: Int,
        after: String?,
        traceReads: Boolean,
    ): TraceTextSnapshot? {
        val rangeStart = minOf(selStart, selEnd)
        val rangeEnd = maxOf(selStart, selEnd)
        val gapBefore = (rangeStart - caret).coerceAtLeast(0)
        val beforeLimit = if (traceReads) {
            minOf(gapBefore + TraceRecorder.MAX_BEFORE_SCALARS, SELECTION_CONTEXT_SCAN)
        } else {
            1
        }
        val before = readBefore(beforeLimit)
        val selected = editor.selectedText()
        if (!traceReads) return null
        val prefix = when {
            // Text before the selection read backwards from rangeStart: drop the part
            // between the caret and the selection start, never keep post-caret text.
            caret <= rangeStart -> {
                val text = before.orEmpty()
                if (text.length > gapBefore) text.dropLast(gapBefore) else ""
            }
            caret <= rangeEnd -> {
                // Coverage rule for every branch: only emit text that actually reaches
                // the caret; a short or missing read degrades to empty instead of a
                // prefix ending far from it.
                val inside = caret - rangeStart
                if (selected == null || selected.length < inside) {
                    ""
                } else {
                    before.orEmpty() + selected.take(inside)
                }
            }
            else -> {
                val gapAfter = caret - rangeEnd
                if (selected == null ||
                    selected.length < rangeEnd - rangeStart ||
                    after == null ||
                    after.length < gapAfter
                ) {
                    ""
                } else {
                    before.orEmpty() + selected + after.take(gapAfter)
                }
            }
        }
        return chipTraceSnapshot(prefix.takeLast(TraceRecorder.MAX_BEFORE_SCALARS), after)
    }

    /**
     * Builds the post-commit snapshot for a chip action from the prefix and inserted
     * text it already knows; the suffix after the caret is unchanged by the chip.
     */
    private fun derivedChipSnapshot(
        pre: TraceTextSnapshot?,
        prefix: String,
        inserted: String,
    ): TraceTextSnapshot? {
        if (pre == null) return null
        val before = (prefix + inserted).takeLast(TraceRecorder.MAX_BEFORE_SCALARS)
        return TraceTextSnapshot(before, pre.after)
    }

    /** Emits a trace action to the service sink; a failing sink never breaks editing. */
    private fun emitTrace(
        action: TraceAction,
        char: String? = null,
        kind: String? = null,
        slot: Int? = null,
        label: String? = null,
        snapshot: TraceTextSnapshot? = null,
        word: String? = null,
        ignoreReason: String? = null,
        plainRewrite: String? = null,
    ) {
        val sink = traceSink ?: return
        try {
            val text = snapshot ?: captureTraceSnapshot()
            sink(
                EditorTraceEvent(
                    action = action,
                    char = char,
                    kind = kind,
                    slot = slot,
                    label = label,
                    textSnapshot = text,
                    word = word,
                    ignoreReason = ignoreReason,
                    plainRewrite = plainRewrite,
                ),
            )
        } catch (_: Throwable) {
            // Tracing is best effort and must never throw into the IME.
        }
    }

    /** Delivers a read-free v2 event (RESULT/HOST/STOP); never reads the editor. */
    private fun deliverTrace(event: EditorTraceEvent) {
        val sink = traceSink ?: return
        try {
            sink(event)
        } catch (_: Throwable) {
            // Tracing is best effort and must never throw into the IME.
        }
    }

    private fun requestNameOf(request: SuggestionRequest): String = when (request) {
        is SuggestionRequest.ForWord -> "ForWord"
        is SuggestionRequest.ForNextWord -> "ForNextWord"
        SuggestionRequest.None -> "None"
    }

    /** Chips the strip really shows, derived from the shared [visibleStripSlots] predicate. */
    private fun placedTraceChips(slots: List<SuggestionSlot>): List<TraceChip> =
        slots
            .mapIndexedNotNull { slot, cell ->
                when (cell) {
                    is SuggestionSlot.Chip -> TraceChip(
                        cell.chip.kind.name,
                        slot,
                        cell.chip.text,
                        cell.chip.origin.traceName,
                        cell.chip.score,
                    )
                    else -> null
                }
            }
            .take(TraceRecorder.MAX_CHIPS)

    /** Closed token per visible strip slot, derived from the shared [visibleStripSlots]. */
    private fun traceStripKinds(slots: List<SuggestionSlot>): List<String> = slots.map(::stripKindOf)

    private fun visibleTraceSlots(): List<SuggestionSlot> =
        visibleStripSlots(word.chips, word.unknownWord, word.suggestionsEnabled)

    private fun emitTraceResult(
        pending: PendingTrace,
        outcome: String,
        latencyMs: Long,
        chips: List<TraceChip>,
        composition: String,
        cancelReason: String? = null,
        stripKinds: List<String> = traceStripKinds(visibleTraceSlots()),
    ) {
        val request = pending.request
        val wordText: String
        val prev1: String
        val prev2: String
        when (request) {
            is SuggestionRequest.ForWord -> {
                wordText = request.word
                prev1 = request.prev
                prev2 = request.prev2
            }
            is SuggestionRequest.ForNextWord -> {
                wordText = ""
                prev1 = request.current
                prev2 = request.prev
            }
            SuggestionRequest.None -> {
                wordText = ""
                prev1 = ""
                prev2 = ""
            }
        }
        deliverTrace(
            EditorTraceEvent(
                action = TraceAction.RESULT,
                requestId = pending.requestId,
                latencyMs = latencyMs,
                outcome = outcome,
                word = wordText,
                composition = composition,
                prev1 = prev1,
                prev2 = prev2,
                request = requestNameOf(request),
                chips = chips,
                stripKinds = stripKinds,
                unknownWord = word.unknownWord != null,
                cancelReason = cancelReason,
            ),
        )
    }

    private fun beginTracedRequest(token: Long, request: SuggestionRequest): PendingTrace? {
        if (traceSink == null) return null
        val now = traceClockMs()
        pendingTrace?.let { previous ->
            val latency = (now - previous.sentAtMs).coerceAtLeast(0L)
            emitTraceResult(
                previous,
                "cancelled",
                latency,
                emptyList(),
                word.composition,
                cancelReason = "newer_request",
            )
        }
        val fresh = PendingTrace(++traceRequestSeq, token, request, now)
        pendingTrace = fresh
        return fresh
    }

    private fun finishTracedRequest(
        traced: PendingTrace?,
        token: Long,
        result: EngineResult,
        staleOverride: Boolean = false,
    ) {
        if (traced == null) return
        if (pendingTrace !== traced) return
        val now = traceClockMs()
        val latency = (now - traced.sentAtMs).coerceAtLeast(0L)
        val current = !staleOverride && token == word.currentToken && word.suggestionsEnabled
        val outcome = when {
            !current -> "stale"
            !result.complete -> "error"
            else -> "ok"
        }
        // Derive the visible slots once: the chips and the strip tokens share them.
        val slots = visibleTraceSlots()
        val chips = if (outcome == "ok") placedTraceChips(slots) else emptyList()
        pendingTrace = null
        emitTraceResult(
            traced,
            outcome,
            latency,
            chips,
            word.composition,
            stripKinds = traceStripKinds(slots),
        )
    }

    private fun emitHostTrace(
        op: String,
        ops: HostOps,
        force: Boolean = false,
        decision: String? = null,
        deleteCount: Long? = null,
        request: String = requestNameOf(word.currentRequest),
        ignoreReason: String? = null,
        compositionLen: Long? = null,
        wordLen: Long? = null,
        skippedReason: String? = null,
    ) {
        if (!force && !ops.attempted) return
        deliverTrace(
            EditorTraceEvent(
                action = TraceAction.HOST,
                op = op,
                hostOk = ops.failed.isEmpty(),
                failed = ops.failed.toList(),
                decision = decision,
                deleteCount = deleteCount,
                word = "",
                composition = "",
                prev1 = "",
                prev2 = "",
                request = request,
                chips = emptyList(),
                stripKinds = traceStripKinds(visibleTraceSlots()),
                unknownWord = word.unknownWord != null,
                ignoreReason = ignoreReason,
                compositionLen = compositionLen,
                wordLen = wordLen,
                skippedReason = skippedReason,
            ),
        )
    }

    private inline fun <T> withHostOps(ops: HostOps, block: () -> T): T {
        val previous = hostOps
        hostOps = ops
        return try {
            block()
        } finally {
            hostOps = previous
        }
    }

    private fun hostFinishComposingText(): Boolean {
        val ok = hostEdit { editor.finishComposingText() }
        hostOps?.record("finish_composing", ok)
        noteHostWrite()
        return ok
    }

    private fun hostSetComposingText(text: CharSequence): Boolean {
        val ok = hostEdit { editor.setComposingText(text) }
        hostOps?.record("set_composing", ok)
        noteHostWrite()
        return ok
    }

    private fun hostSetComposingRegion(start: Int, end: Int): Boolean {
        val ok = hostEdit { editor.setComposingRegion(start, end) }
        hostOps?.record("set_composing_region", ok)
        noteHostWrite()
        return ok
    }

    private fun hostCommitText(text: CharSequence): Boolean {
        val ok = hostEdit { editor.commitText(text) }
        hostOps?.record("commit_text", ok)
        noteHostWrite()
        return ok
    }

    private fun hostDeleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
        val ok = hostEdit { editor.deleteSurroundingText(beforeLength, afterLength) }
        hostOps?.let { ops ->
            ops.attempted = true
            if (ops.deleteCount == null) ops.deleteCount = beforeLength.toLong()
            if (!ok) ops.failed.add("delete_surrounding")
        }
        noteHostWrite()
        return ok
    }

    /** Slot (0..2) the chip occupies in the visible strip, or null when it is hidden. */
    private fun slotOf(chip: SuggestionChip): Int? {
        val slots = visibleStripSlots(word.chips, word.unknownWord, word.suggestionsEnabled)
        val index = slots.indexOfFirst { it is SuggestionSlot.Chip && it.chip == chip }
        return index.takeIf { it >= 0 }
    }

    /** Post-result snapshot for ADD_WORD: live cache first, then the pre-underline capture. */
    private fun addWordTraceSnapshot(): TraceTextSnapshot? =
        cachedTraceSnapshot() ?: cachedChipSnapshot

    /**
     * Pre-action ADD_WORD trace fields: the service mutates chips/text while storing the
     * word, so slot, label and snapshot are captured before the action and emitted once
     * the plain rewrite outcome is known.
     */
    class AddWordTraceContext internal constructor(
        val slot: Int?,
        val label: String,
        val snapshot: TraceTextSnapshot?,
    )

    /** Captures the ADD_WORD trace fields before a `+ Añadir` chip action. */
    fun addWordChipTrace(chip: SuggestionChip): AddWordTraceContext =
        AddWordTraceContext(slotOf(chip), chip.text, addWordTraceSnapshot())

    /** Captures the ADD_WORD trace fields before a menu add action. */
    fun addWordMenuTrace(item: WordMenuItem): AddWordTraceContext =
        AddWordTraceContext(null, item.text, addWordTraceSnapshot())

    /**
     * Emits ADD_WORD for a current `+ Añadir` chip tap. `tapChip` ignores ADD_WORD chips
     * because the service stores the word in the user lexicon instead of editing text.
     */
    fun traceAddWord(chip: SuggestionChip, plainRewrite: String? = null) {
        traceAddWord(addWordChipTrace(chip), plainRewrite)
    }

    /** Emits ADD_WORD for a current menu row; menu rows never occupy a strip slot. */
    fun traceAddWordMenu(item: WordMenuItem, plainRewrite: String? = null) {
        traceAddWord(addWordMenuTrace(item), plainRewrite)
    }

    /** Emits ADD_WORD with fields captured before the service mutated chips/text. */
    fun traceAddWord(context: AddWordTraceContext, plainRewrite: String? = null) {
        emitTrace(
            TraceAction.ADD_WORD,
            slot = context.slot,
            label = context.label,
            snapshot = context.snapshot,
            plainRewrite = plainRewrite,
        )
    }

    private fun wordLenOf(request: SuggestionRequest): Long =
        (request as? SuggestionRequest.ForWord)?.word?.length?.toLong() ?: 0L

    /**
     * Emits a read-free WORD_MENU open/close diagnostic; never reads the editor.
     * [reason] is a closed token and [origin] is `strip`/`confirmed`/`unknown`.
     */
    fun traceWordMenu(open: Boolean, reason: String, origin: String? = null) {
        if (traceSink == null) return
        deliverTrace(
            EditorTraceEvent(
                action = TraceAction.WORD_MENU,
                menuOpen = open,
                reason = reason,
                origin = origin,
            ),
        )
    }

    /**
     * Emits a read-free CHIP_DROPPED diagnostic for a tap the session/service refused;
     * lengths come from the session state, never from an editor read.
     */
    fun traceChipDropped(kind: String?, slot: Int?, reason: String) {
        if (traceSink == null) return
        deliverTrace(
            EditorTraceEvent(
                action = TraceAction.CHIP_DROPPED,
                kind = kind,
                slot = slot,
                reason = reason,
                compositionLen = word.composition.length.toLong(),
                wordLen = wordLenOf(word.currentRequest),
            ),
        )
    }

    private fun clearForSelection(): Boolean {
        clearSelectionConfirmation()
        clearChipSpace()
        if (!resolveUncertainHostComposition()) return false
        val hadComposition = word.composition.isNotEmpty()
        val hadHostSpan = hostComposingStart >= 0 || hostComposingEnd >= 0
        if ((hadComposition || hadHostSpan) && !closeHostComposition()) return false
        word.resetComposition()
        clearConfirmedWord()
        clearPresentedComposition()
        compositionCursor = -1
        resetHostComposition()
        clearRequestState()
        return true
    }

    private fun clearForSelectionWithTrace(): Boolean {
        val ops = HostOps()
        val ok = withHostOps(ops) { clearForSelection() }
        emitHostTrace("reset_composition", ops)
        return ok
    }

    fun resetComposition() {
        clearSelectionConfirmation()
        clearChipSpace()
        if (!resolveUncertainHostComposition()) return
        val hadComposition = word.composition.isNotEmpty()
        val hadHostSpan = hostComposingStart >= 0 || hostComposingEnd >= 0
        if ((hadComposition || hadHostSpan) && !closeHostComposition()) return
        word.resetComposition()
        clearConfirmedWord()
        clearPresentedComposition()
        compositionCursor = -1
        resetHostComposition()
        clearRequestState()
        onChipsChanged()
    }

    fun requestSuggestions() {
        if (applyingChip) return
        // Any regular request supersedes a confirmed-word tap/menu state.
        clearConfirmedWord()
        if (hasSelection()) {
            clearForSelectionWithTrace()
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
        val traceReads = traceSink != null
        val before = readBefore(
            if (traceReads) TraceRecorder.MAX_BEFORE_SCALARS else TextContextParser.LOOKBEHIND_CHARS,
        ) ?: word.composition
        val after = readAfter(if (traceReads) TraceRecorder.MAX_AFTER_SCALARS else 2)
        val composition = word.composition
        // Parse without the live composition so a trailing hyphen in it does not leak
        // into prev1/prev2 as a finished word; currentWord still comes from composition.
        val parseBefore = if (composition.isNotEmpty() && before.endsWith(composition)) {
            before.removeSuffix(composition)
        } else {
            before
        }
        val context = TextContextParser.parse(parseBefore, rules)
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
        // The plan above was computed from the effective context with the same flags and
        // setting, so reuse it instead of planning the same word twice per keystroke.
        val (token, request) = word.requestFor(planned)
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
        val traced = beginTracedRequest(token, request)
        bloodEngine.request(request) { requestOut, result ->
            if (token != word.currentToken) {
                // An older generation never paints chips or repaints the strip; the trace
                // still records a stale result when its pending request survived a reset.
                finishTracedRequest(traced, token, result)
                return@request
            }
            word.onResult(token, requestOut, result, allowAddWord(), rules)
            cachedChipSnapshot = cachedTraceSnapshot()
            finishTracedRequest(traced, token, result)
            syncUnderlinedComposition()
            onChipsChanged()
        }
    }

    /**
     * Applies a host selection callback. Returns true when it was a no-op fast path
     * (ack of our own write or duplicate of the current state) so callers can skip
     * follow-up work such as auto-capitalization.
     */
    fun onUpdateSelection(
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int = -1,
        candidatesEnd: Int = -1,
    ): Boolean {
        if (applyingChip) return false
        // Ack of our own last write: the host confirmed the expected selection and
        // candidates, so no read, resync or suggestion request is needed.
        val ack = expectedAck
        if (ack != null && !hostCompositionUncertain &&
            newSelStart == ack.selStart && newSelEnd == ack.selEnd &&
            candidatesStart == ack.candStart && candidatesEnd == ack.candEnd
        ) {
            expectedAck = null
            hostCompositionUncertain = false
            selectionConfirmed = true
            hostAckProven = true
            selStart = newSelStart
            selEnd = newSelEnd
            hostComposingStart = candidatesStart
            hostComposingEnd = candidatesEnd
            emitTrace(
                TraceAction.SELECTION,
                kind = if (newSelStart == newSelEnd) "collapse" else "range",
            )
            return true
        }
        // Duplicate callback (same selection and candidates as current state): drop it.
        if (newSelStart == selStart && newSelEnd == selEnd &&
            candidatesStart == hostComposingStart && candidatesEnd == hostComposingEnd
        ) {
            return true
        }
        // Late callback echoing an intermediate caret of our own chip write: drop it
        // when the host's real selection already equals the synchronized state, so it
        // cannot clear the pending chip space, overwrite selStart/selEnd or request
        // suggestions for a caret the host no longer has. A genuine cursor/selection
        // move makes the host's real selection match the callback and flows on.
        if (chipEchoGuard && (newSelStart != selStart || newSelEnd != selEnd) &&
            selStart >= 0 && selEnd >= 0
        ) {
            val host = editor.extractedSelection()
            if (host != null &&
                host.selectionStart == selStart && host.selectionEnd == selEnd
            ) {
                return true
            }
        }
        val uncertainAtEntry = hostCompositionUncertain
        expectedAck = null
        selectionConfirmed = false
        // The host reports its real selection here, so a previous failed finish no longer
        // blocks underline resyncs; a pending bound stays pending because the callback
        // does not prove the surviving composing span gone (the next write bounds it).
        hostCompositionUncertain = false
        val selectionChanged = newSelStart != selStart || newSelEnd != selEnd
        selStart = newSelStart
        selEnd = newSelEnd
        if (selectionChanged) {
            invalidateTextCache()
            clearChipSpace()
            stateRevision++
        }
        // One shared read pair feeds the snapshot, the composition check and the request.
        val traceReads = traceSink != null
        val beforeLimit = maxOf(
            if (traceReads) TraceRecorder.MAX_BEFORE_SCALARS else TextContextParser.LOOKBEHIND_CHARS,
            word.composition.length,
        )
        readBefore(beforeLimit)
        readAfter(if (traceReads) TraceRecorder.MAX_AFTER_SCALARS else 2)
        if (selectionChanged) {
            emitTrace(
                TraceAction.SELECTION,
                kind = if (newSelStart == newSelEnd) "collapse" else "range",
            )
        }
        val composition = word.composition
        if (composition.isNotEmpty()) {
            val before = readBefore(composition.length)
            val collapsed = newSelStart == newSelEnd
            val strictReset = !collapsed ||
                CompositionSync.shouldResetOnSelection(
                    composition,
                    newSelStart,
                    newSelEnd,
                    before,
                    candidatesStart,
                    candidatesEnd,
                    expectedCursor = compositionCursor,
                )
            val callbackDiffersFromExpected = compositionCursor >= 0 &&
                (newSelStart != compositionCursor || newSelEnd != compositionCursor)
            if (!strictReset && !callbackDiffersFromExpected) {
                compositionCursor = newSelEnd
                hostComposingStart = candidatesStart
                hostComposingEnd = candidatesEnd
            } else {
                // The strict check can be tripped by stale callbacks or a wider host
                // region; keep the word only when the real host state still matches it.
                val host = editor.extractedSelection()
                when (
                    val kept = CompositionSync.reconcileSelection(
                        composition,
                        newSelStart,
                        newSelEnd,
                        before,
                        compositionCursor,
                        host?.selectionStart,
                        host?.selectionEnd,
                    )
                ) {
                    is SelectionReconcile.Keep -> {
                        selStart = kept.selStart
                        selEnd = kept.selEnd
                        compositionCursor = kept.expectedCursor
                        // The prefetched pair was read from the host's real state, so it
                        // matches the kept selection; rekey it to avoid another read.
                        if (beforeCache != null || afterCache != null) {
                            cacheSelStart = selStart
                            cacheSelEnd = selEnd
                        }
                        val callbackMatchesHost = host != null &&
                            host.selectionStart == newSelStart &&
                            host.selectionEnd == newSelEnd
                        if (callbackMatchesHost) {
                            hostComposingStart = candidatesStart
                            hostComposingEnd = candidatesEnd
                        } else {
                            resetHostComposition()
                        }
                    }
                    SelectionReconcile.Clear -> clearForSelectionWithTrace()
                }
            }
        } else if (newSelStart != newSelEnd) {
            forgetSelectedMarkedWord()
            clearForSelectionWithTrace()
        } else if (candidatesStart >= 0 && candidatesEnd > candidatesStart) {
            // Host kept a stale composing region with no local composition to sync.
            val ops = HostOps()
            withHostOps(ops) { closeHostComposition() }
            emitHostTrace("reset_composition", ops)
            clearPresentedComposition()
        }
        // Bounded retries armed by transient host failures: each attempt runs once per
        // selection transition and stops when its budget is exhausted.
        tryPendingPlainRewrite()
        tryPendingUnderlineSync()
        // Only a fresh selection change outside our own writes can be a real tap; an ack,
        // duplicate, stale write echo or callback after an uncertain finish never opens.
        val canHandleTap = selectionChanged && !uncertainAtEntry && hostEditDepth == 0
        if (!canHandleTap || !maybeHandleConfirmedWordTap()) requestSuggestions()
        return false
    }

    /**
     * Detects an external tap on a committed unknown word still marked with danger spans.
     * Runs only with no composition, a collapsed caret, valid suggestion gating and at
     * least one marked word, so unmarked fields keep the existing read/request path. The
     * text after the caret is read only when the suffix before it is a prefix or suffix of
     * a marked word; a completed match moves the caret to the word end (when the tap landed
     * inside) and issues a ForWord request for the confirmed word.
     */
    private fun maybeHandleConfirmedWordTap(): Boolean {
        if (confirmedTapMode != ConfirmedWordTapMode.OPEN_MENU) return false
        if (word.composition.isNotEmpty()) return false
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return false
        if (markedUnknownWords.isEmpty() || !confirmedTapAllowed()) return false
        val rules = rulesProvider()
        // A callback whose offsets disagree with the real host selection or the text the
        // host returns at its real caret is stale (late or bogus); never treat it as a
        // tap, whatever the field length. The extraction is paid only on this tap path.
        val host = editor.extractedSelection() ?: return false
        if (host.selectionStart != selStart || host.selectionEnd != selEnd) return false
        val limit = ConfirmedWordTap.LOOKBEHIND_CHARS
        val before = readBefore(limit) ?: return false
        if (selEnd <= limit && before.length != selEnd) return false
        val fragment = ConfirmedWordTap.suffixBefore(before, rules) ?: return false
        if (!ConfirmedWordTap.matchesMarkedFragment(fragment, markedUnknownWords)) return false
        val afterLimit = ConfirmedWordTap.afterReadLimit(fragment, markedUnknownWords)
        if (afterLimit <= 0) return false
        val after = readAfter(afterLimit)
        val full = ConfirmedWordTap.matchFullWord(fragment, after, markedUnknownWords, rules)
            ?: return false
        val missing = full.length - fragment.length
        if (missing > 0) {
            val target = selEnd + missing
            if (!hostEdit { editor.setSelection(target, target) }) return false
            selStart = target
            selEnd = target
            resetHostComposition()
            noteHostWrite()
            clearRequestState()
            expectHostAck()
        }
        return requestConfirmedWord(full)
    }

    /**
     * Issues the confirmed-word tap request. Mirrors the regular request path (bounded
     * reads, parse, ForWord plan with corrections, same engine caching for traces) but
     * remembers a pending confirmation so the result can open the menu for the committed
     * word without a live composition.
     */
    private fun requestConfirmedWord(fullWord: String, openMenu: Boolean = true): Boolean {
        if (word.composition.isNotEmpty()) return false
        if (selectionNonEmpty()) return false
        if (!confirmedTapAllowed()) return false
        val rules = rulesProvider()
        val traceReads = traceSink != null
        val before = readBefore(
            if (traceReads) TraceRecorder.MAX_BEFORE_SCALARS else TextContextParser.LOOKBEHIND_CHARS,
        ) ?: return false
        val after = readAfter(if (traceReads) TraceRecorder.MAX_AFTER_SCALARS else 2)
        if (TextContextParser.isMidWord(after, rules)) return false
        val context = TextContextParser.parse(before, rules)
        if (context.wordOverflow || context.currentWord != fullWord) return false
        val planned = SuggestionPolicy.plan(context, word.flags, word.suggestionsEnabled)
        if (planned !is SuggestionRequest.ForWord || planned.word != fullWord ||
            !planned.wantCorrections
        ) {
            return false
        }
        val bloodEngine = engineProvider() ?: return false
        clearConfirmedWord()
        word.clearUnknownWord()
        val (token, request) = word.requestFor(planned)
        if (request !is SuggestionRequest.ForWord || request.word != fullWord) {
            word.cancelPending()
            return false
        }
        val pending = PendingConfirmed(token, fullWord, selEnd, stateRevision, openMenu)
        pendingConfirmed = pending
        confirmedWord = null
        menuOpenRequested = false
        val position = if (selStart >= 0 && selEnd >= 0) selEnd else -1
        lastRequestContext = context
        lastRequestEngine = bloodEngine
        lastRequestPosition = position
        onChipsChanged()
        val traced = beginTracedRequest(token, request)
        bloodEngine.request(request) { requestOut, result ->
            handleConfirmedResult(pending, requestOut, result, traced)
        }
        return true
    }

    /**
     * Delivers the confirmed-tap result: stale callbacks (newer request/token or the
     * selected text/caret moved) drop silently with a stale trace event. A valid result
     * either opens the menu for the confirmed word or, when the engine knows the word or
     * the menu is empty, drops the mark and stays plain.
     */
    private fun handleConfirmedResult(
        pending: PendingConfirmed,
        requestOut: SuggestionRequest,
        result: EngineResult,
        traced: PendingTrace?,
    ) {
        if (pendingConfirmed !== pending) {
            finishTracedRequest(traced, pending.token, result, staleOverride = true)
            return
        }
        val token = pending.token
        // Keep the pre-validation full snapshot: confirmedRequestStillValid narrows the
        // cache to short reads, and a later menu ADD_WORD still needs the action text.
        val preValidationSnapshot = cachedTraceSnapshot()
        val valid = token == word.currentToken &&
            requestOut is SuggestionRequest.ForWord &&
            requestOut.word == pending.word &&
            confirmedTapAllowed() &&
            confirmedRequestStillValid(pending)
        if (!valid) {
            pendingConfirmed = null
            confirmedWord = null
            menuOpenRequested = false
            if (token == word.currentToken) word.cancelPending()
            finishTracedRequest(traced, token, result, staleOverride = true)
            syncUnderlinedComposition()
            onChipsChanged()
            return
        }
        val rules = rulesProvider()
        word.onResult(token, requestOut, result, allowAddWord(), rules)
        cachedChipSnapshot = cachedTraceSnapshot() ?: preValidationSnapshot
        // A confirmed tap has no active composition: prefix rows must strictly extend
        // the committed word or ChipCommit.decide would ignore the tap.
        val menu = SuggestionPolicy.buildWordMenu(
            requestOut,
            result,
            word.flags,
            word.suggestionsEnabled,
            allowAddWord(),
            rules,
            compositionActive = false,
        )
        pendingConfirmed = null
        if (menu.isEmpty()) {
            forgetMarkedUnknownWord(pending.word)
            confirmedWord = null
            menuOpenRequested = false
            word.clearUnknownWord()
            finishTracedRequest(traced, token, result)
            syncUnderlinedComposition()
            onChipsChanged()
            return
        }
        confirmedWord = pending.word
        word.setConfirmedUnknownWord(requestOut.word, menu)
        menuOpenRequested = pending.openMenu
        finishTracedRequest(traced, token, result)
        syncUnderlinedComposition()
        onChipsChanged()
    }

    /**
     * Restores the unknown-word state for a committed word after undoing a manual add:
     * re-marks the word and requests ForWord with corrections without auto-opening the
     * modal menu. Requires a collapsed caret at the end of [target], no composition and no
     * selection, and returns false when the host no longer shows that word so the caller
     * can fall back to a regular request.
     */
    fun restoreUnknownWord(target: String): Boolean {
        if (target.isEmpty()) return false
        if (applyingChip) return false
        if (word.composition.isNotEmpty()) return false
        clearChipSpace()
        clearConfirmedWord()
        syncSelection()
        if (selectionNonEmpty()) return false
        if (!confirmedTapAllowed()) return false
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return false
        if (hostCompositionUncertain) return false
        val rules = rulesProvider()
        invalidateTextCache()
        val after = readAfter(2) ?: return false
        if (!ChipCommit.isCursorAtWordEnd(after, rules)) return false
        val before = readBefore(target.length + 1) ?: return false
        if (!ChipCommit.previousWordMatches(before, target, rules)) return false
        rememberMarkedUnknownWord(target)
        return requestConfirmedWord(target, openMenu = false)
    }

    /** The confirmed request only applies while the caret/text still show the same word. */
    private fun confirmedRequestStillValid(pending: PendingConfirmed): Boolean {
        if (pending.revision != stateRevision) return false
        if (hostCompositionUncertain) return false
        if (word.composition.isNotEmpty()) return false
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return false
        if (selEnd != pending.cursor) return false
        if (selectionNonEmpty()) return false
        val rules = rulesProvider()
        invalidateTextCache()
        val after = readAfter(2) ?: return false
        if (!ChipCommit.isCursorAtWordEnd(after, rules)) return false
        val before = readBefore(pending.word.length + 1) ?: return false
        return ChipCommit.previousWordMatches(before, pending.word, rules)
    }

    /**
     * Invalidates cached text and selection state after the service writes directly to
     * the host (Enter commit/newline, suggestions-off paths) outside the session wrappers.
     * The caret becomes unknown so the next request/auto-cap read fresh host state.
     */
    fun noteDirectHostWrite() {
        noteHostWrite()
        clearChipSpace()
        clearConfirmedWord()
        selStart = -1
        selEnd = -1
        resetHostComposition()
        clearRequestState()
    }

    /**
     * Word immediately before a caret that sits at its end with no word char after it, or
     * null when the caret is elsewhere, mid-word, after a separator or over the 32-scalar
     * limit. Readoption marks it as the host composing region before replacing it with the
     * word plus the new letter, so the engine receives the full word instead of a suffix.
     */
    private fun readoptWordAtCursor(rules: PackRules?): String? {
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) return null
        val after = readAfter(2) ?: return null
        if (TextContextParser.isMidWord(after, rules)) return null
        val window = readBefore(TextContextParser.LOOKBEHIND_CHARS) ?: return null
        var start = window.length
        while (start > 0 && TextContextParser.isTokenCharAt(window, start - 1, rules)) start--
        if (start == 0 && window.length >= TextContextParser.LOOKBEHIND_CHARS) return null
        val word = window.substring(start)
        if (word.isEmpty()) return null
        if (Character.isLowSurrogate(word[0]) || Character.isHighSurrogate(word[word.length - 1])) {
            return null
        }
        if (word.codePointCount(0, word.length) > TextContextParser.MAX_WORD_CHARS) return null
        return word
    }

    /**
     * Android offers no composing-span query to verify setComposingRegion before writing.
     * After the readopt setComposingText, a host that ignored the region shows a caret
     * delta larger than the appended letter (and duplicated word text); detect it so the
     * caller can roll back to the letter-only path.
     */
    private fun readoptInsertedDuplicate(
        readopted: String,
        wordBefore: String,
        expectedCursor: Int,
    ): Boolean {
        val extracted = editor.extractedSelection()
        if (extracted != null) {
            return extracted.selectionStart != expectedCursor ||
                extracted.selectionEnd != expectedCursor
        }
        val probe = readBefore(readopted.length + wordBefore.length)
            ?: return true
        return probe.length >= readopted.length + wordBefore.length &&
            probe.endsWith(wordBefore + readopted)
    }

    fun commitLetter(letter: String) {
        if (applyingChip) return
        clearChipSpace()
        clearConfirmedWord()
        syncSelection()
        if (!resolveUncertainHostComposition()) return
        val hadSelection = selectionNonEmpty()
        val oldComposition = word.composition
        if (!hadSelection && oldComposition.isEmpty()) {
            val rules = rulesProvider()
            val wordBefore = readoptWordAtCursor(rules)
            if (wordBefore != null) forgetMarkedUnknownWord(wordBefore)
            if (wordBefore != null && setHostComposingRegion(selEnd - wordBefore.length, selEnd)) {
                val readopted = word.readopt(wordBefore, letter)
                val expected = selEnd - wordBefore.length + readopted.length
                if (sendComposingText(readopted)) {
                    if (!readoptInsertedDuplicate(readopted, wordBefore, expected)) {
                        selStart = expected
                        selEnd = expected
                        compositionCursor = expected
                        noteHostComposition(expected, readopted.length)
                        expectHostAck()
                        requestSuggestions()
                        emitTrace(TraceAction.LETTER, char = letter)
                        return
                    }
                    // Host returned true from setComposingRegion without creating the
                    // region: remove the duplicated insertion and fall through to the
                    // letter-only path so the word is never doubled.
                    val repaired = hostDeleteSurroundingText(readopted.length, 0)
                    val closed = closeHostComposition()
                    word.resetComposition()
                    clearPresentedComposition()
                    compositionCursor = -1
                    resetHostComposition()
                    clearRequestState()
                    syncSelection()
                    if (!repaired || !closed) {
                        requestSuggestions()
                        emitTrace(TraceAction.LETTER, char = letter)
                        return
                    }
                } else {
                    // Host rejected the edit after marking the region: close it and recover
                    // suggestions from the committed text so the word is not lost.
                    closeHostComposition()
                    word.resetComposition()
                    clearPresentedComposition()
                    compositionCursor = -1
                    resetHostComposition()
                    clearRequestState()
                    syncSelection()
                    requestSuggestions()
                    emitTrace(TraceAction.LETTER, char = letter)
                    return
                }
            }
        }
        val reset = if (hadSelection) {
            true
        } else if (oldComposition.isNotEmpty()) {
            val before = readBefore(oldComposition.length)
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
        if (reset && !clearForSelection()) return
        val newComposition = word.appendLetter(letter)
        val ok = sendComposingText(newComposition)
        val expected = if (base >= 0) base + newComposition.length else -1
        if (ok && expected >= 0) {
            selStart = expected
            selEnd = expected
            compositionCursor = expected
            noteHostComposition(expected, newComposition.length)
            expectHostAck()
        } else {
            compositionCursor = -1
            resetHostComposition()
            syncSelection()
        }
        requestSuggestions()
        emitTrace(TraceAction.LETTER, char = letter)
    }

    fun commitBoundary(text: String): BoundaryOutcome {
        if (applyingChip) return BoundaryOutcome("", "", false)
        val pendingSpaceCaret = chipSpaceCaret
        val pendingSpaceText = chipSpaceText
        val consumeChipSpace = chipSpacePending &&
            SuggestionPolicy.attachesAfterPrediction(text)
        clearChipSpace()
        clearConfirmedWord()
        syncSelection()
        if (!resolveUncertainHostComposition()) return BoundaryOutcome("", "", false)
        val hadSelection = selectionNonEmpty()
        if (hadSelection) forgetSelectedMarkedWord()
        if (hadSelection && !clearForSelection()) return BoundaryOutcome("", "", false)
        if (consumeChipSpace && !hadSelection && selStart >= 0 && selStart == selEnd &&
            selStart == pendingSpaceCaret &&
            pendingSpaceText.isNotEmpty() &&
            editor.textBeforeCursor(pendingSpaceText.length) == pendingSpaceText &&
            deleteVerifiedBeforeCursor(" ") == ChipDeleteOutcome.DELETED
        ) {
            selStart -= 1
            selEnd = selStart
        }
        val oldComposition = word.composition
        val commitBase = when {
            hadSelection && selStart >= 0 && selEnd >= 0 -> minOf(selStart, selEnd)
            oldComposition.isNotEmpty() && selEnd >= 0 -> selEnd - oldComposition.length
            selStart >= 0 && selEnd >= 0 -> selEnd
            selStart >= 0 -> selStart
            else -> -1
        }
        if (!ensureHostSpanReadyForWrite()) return BoundaryOutcome("", "", false)
        val unknownBefore = word.composition.takeIf { shouldUnderlineComposition(it) }
        val committed = word.boundaryCommit(text)
        // A still-unknown word keeps the danger spans after the boundary so hosts that
        // preserve spans keep it red; corrected or known words stay plain.
        val markedWord = unknownBefore?.takeIf { committed == it + text }
        // Only the word chars carry the danger spans; the boundary appended after it stays plain.
        val payload: CharSequence =
            if (markedWord != null) composingText(committed, true, markedWord.length) else committed
        val ok = hostCommitText(payload)
        if (ok && markedWord != null) rememberMarkedUnknownWord(markedWord)
        val finished = if (ok) hostFinishComposingText() else false
        hostCompositionUncertain = !(ok && finished)
        hostSpanNeedsBound = ok && finished
        clearPresentedComposition()
        compositionCursor = -1
        resetHostComposition()
        clearRequestState()
        if (ok && commitBase >= 0) {
            selStart = commitBase + committed.length
            selEnd = selStart
            expectHostAck()
        } else {
            syncSelection()
        }
        val wordForLearning = if (hadSelection) "" else committed.removeSuffix(text)
        requestSuggestions()
        emitTrace(
            TraceAction.BOUNDARY,
            char = text,
            kind = boundaryKind(text),
            word = oldComposition,
        )
        return BoundaryOutcome(committed, wordForLearning, hadSelection)
    }

    fun deleteBackward() {
        if (applyingChip) return
        clearChipSpace()
        clearConfirmedWord()
        syncSelection()
        if (!resolveUncertainHostComposition()) return
        if (selectionNonEmpty()) {
            forgetSelectedMarkedWord()
            val selectionStart = if (selStart >= 0 && selEnd >= 0) minOf(selStart, selEnd) else -1
            if (!clearForSelection()) return
            if (!ensureHostSpanReadyForWrite()) return
            val deleted = hostCommitText("")
            if (deleted && selectionStart >= 0) {
                selStart = selectionStart
                selEnd = selectionStart
                expectHostAck()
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
                val committed = hostCommitText("")
                clearPresentedComposition()
                compositionCursor = -1
                resetHostComposition()
                if (cursor > 0) {
                    selStart = cursor - 1
                    selEnd = cursor - 1
                    if (committed) expectHostAck()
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
                    noteHostComposition(expected, remaining.length)
                    expectHostAck()
                } else {
                    compositionCursor = -1
                    resetHostComposition()
                    syncSelection()
                }
            } else {
                // The host rejected the edit: never advance the local word optimistically.
                compositionCursor = -1
                resetHostComposition()
                syncSelection()
                val kept = word.composition
                if (kept.isNotEmpty() && readBefore(kept.length) != kept) {
                    word.resetComposition()
                    closeHostComposition()
                    clearPresentedComposition()
                }
            }
            requestSuggestions()
            emitTrace(TraceAction.BACKSPACE)
            return
        }
        val rules = rulesProvider()
        if (markedUnknownWords.isNotEmpty() && cursor >= 0) {
            val wordBefore = readoptWordAtCursor(rules)
            if (wordBefore != null && markedUnknownWordKey(wordBefore) != null) {
                if (handleMarkedWordBackspace(wordBefore, cursor)) {
                    emitTrace(TraceAction.BACKSPACE)
                    return
                }
            }
        }
        if (markedUnknownWords.isNotEmpty()) forgetMarkedWordsTouchedByDelete(rules)
        if (!ensureHostSpanReadyForWrite()) return
        word.deleteBackward()
        val deleted = hostDeleteSurroundingText(1, 0)
        if (!deleted) {
            hostEdit { editor.sendDeleteKey() }
            noteHostWrite()
        } else if (cursor > 0) {
            selStart = cursor - 1
            selEnd = cursor - 1
            expectHostAck()
        } else {
            syncSelection()
        }
        requestSuggestions()
        emitTrace(TraceAction.BACKSPACE)
    }

    /**
     * Backspace over a marked confirmed unknown word re-adopts the remaining prefix as the
     * host composition so the next request and menu come from the edited word, and drops
     * the obsolete mark. Falls back to the normal single-character delete when the host
     * rejects the region or the composing write.
     */
    private fun handleMarkedWordBackspace(wordBefore: String, cursor: Int): Boolean {
        if (wordBefore.length < 2) {
            forgetMarkedUnknownWord(wordBefore)
            return false
        }
        val start = cursor - wordBefore.length
        if (!setHostComposingRegion(start, cursor)) {
            forgetMarkedUnknownWord(wordBefore)
            return false
        }
        forgetMarkedUnknownWord(wordBefore)
        val remaining = wordBefore.dropLast(1)
        val expected = start + remaining.length
        word.adoptComposition(remaining)
        clearRequestState()
        if (sendComposingText(remaining)) {
            if (!readoptInsertedDuplicate(remaining, wordBefore, expected)) {
                selStart = expected
                selEnd = expected
                compositionCursor = expected
                noteHostComposition(expected, remaining.length)
                expectHostAck()
                requestSuggestions()
                return true
            }
            val repaired = hostDeleteSurroundingText(remaining.length, 0)
            val closed = closeHostComposition()
            word.resetComposition()
            clearPresentedComposition()
            compositionCursor = -1
            resetHostComposition()
            clearRequestState()
            syncSelection()
            if (!repaired || !closed) {
                requestSuggestions()
                return true
            }
            return false
        }
        closeHostComposition()
        word.resetComposition()
        clearPresentedComposition()
        compositionCursor = -1
        resetHostComposition()
        clearRequestState()
        syncSelection()
        return false
    }

    /** Drops marks whose word covers the character about to be deleted before the caret. */
    private fun forgetMarkedWordsTouchedByDelete(rules: PackRules?) {
        if (markedUnknownWords.isEmpty()) return
        val suffix = ConfirmedWordTap.suffixBefore(
            readBefore(ConfirmedWordTap.LOOKBEHIND_CHARS),
            rules,
        ) ?: return
        val touched = markedUnknownWords.filter { candidate ->
            candidate.length >= suffix.length &&
                (candidate.startsWith(suffix, ignoreCase = true) ||
                    candidate.endsWith(suffix, ignoreCase = true))
        }
        for (key in touched) markedUnknownWords.remove(key)
    }

    /**
     * Rewrites the confirmed unknown word as plain text so a host that kept the danger
     * spans drops them once the word joined the dictionary. Verifies caret and word before
     * deleting; a rejected finish keeps the host protection raised and skips the sync.
     */
    fun rewriteConfirmedWordPlain(target: String): Boolean =
        rewriteConfirmedWordPlainOutcome(target) == PlainRewriteOutcome.OK

    /** Same rewrite, returning the closed outcome token so ADD_WORD can trace and retry. */
    fun rewriteConfirmedWordPlainOutcome(target: String): PlainRewriteOutcome =
        rewritePlainVerified(target, requireConfirmed = true)

    /** Only host-state failures are transient; a rejected target or gating is final. */
    private fun isRetryablePlainRewrite(outcome: PlainRewriteOutcome): Boolean = when (outcome) {
        PlainRewriteOutcome.FAILED_HOST_UNCERTAIN,
        PlainRewriteOutcome.FAILED_FINISH,
        PlainRewriteOutcome.FAILED_DELETE,
        PlainRewriteOutcome.FAILED_COMMIT,
        PlainRewriteOutcome.FAILED_UNVERIFIED,
        -> true
        else -> false
    }

    /**
     * Arms one bounded retry of the plain rewrite after a transient host failure. The
     * target stays a committed word, so the retry re-validates it before writing; a final
     * outcome clears any pending retry.
     */
    fun schedulePlainRewriteRetry(target: String, outcome: PlainRewriteOutcome) {
        if (!isRetryablePlainRewrite(outcome)) {
            pendingPlainRewrite = null
            plainRewriteRetriesLeft = 0
            return
        }
        pendingPlainRewrite = target
        plainRewriteRetriesLeft = PLAIN_REWRITE_RETRY_LIMIT
    }

    /**
     * Runs a pending plain rewrite from a later selection transition. The budget decrements
     * per attempt and clears the pending target when it is exhausted, so a failing host
     * cannot keep the rewrite looping across callbacks.
     */
    private fun tryPendingPlainRewrite() {
        if (applyingChip) return
        val target = pendingPlainRewrite ?: return
        if (plainRewriteRetriesLeft <= 0) {
            pendingPlainRewrite = null
            return
        }
        plainRewriteRetriesLeft--
        val blocked = word.composition.isNotEmpty() || selectionNonEmpty()
        if (blocked && plainRewriteRetriesLeft <= 0) {
            pendingPlainRewrite = null
            return
        }
        val outcome = rewritePlainVerified(target, requireConfirmed = false)
        if (outcome == PlainRewriteOutcome.OK || !isRetryablePlainRewrite(outcome) ||
            plainRewriteRetriesLeft <= 0
        ) {
            pendingPlainRewrite = null
        }
    }

    private fun rewritePlainVerified(
        target: String,
        requireConfirmed: Boolean,
    ): PlainRewriteOutcome {
        clearChipSpace()
        if (requireConfirmed && !isConfirmedWord(target)) {
            return PlainRewriteOutcome.FAILED_NOT_CONFIRMED
        }
        if (!confirmedTapAllowed()) return PlainRewriteOutcome.FAILED_NOT_ALLOWED
        syncSelection()
        if (word.composition.isNotEmpty()) return PlainRewriteOutcome.FAILED_COMPOSITION
        if (selectionNonEmpty()) return PlainRewriteOutcome.FAILED_SELECTION
        if (!resolveUncertainHostComposition()) return PlainRewriteOutcome.FAILED_HOST_UNCERTAIN
        if (selStart < 0 || selEnd < 0 || selStart != selEnd) {
            return PlainRewriteOutcome.FAILED_CARET
        }
        val rules = rulesProvider()
        val after = readAfter(2) ?: return PlainRewriteOutcome.FAILED_UNVERIFIED
        if (!ChipCommit.isCursorAtWordEnd(after, rules)) {
            return PlainRewriteOutcome.FAILED_WORD_END
        }
        val preWindow = completeTextBeforeCursor() ?: return PlainRewriteOutcome.FAILED_NO_WINDOW
        if (!ChipCommit.previousWordMatches(preWindow, target, rules)) {
            return PlainRewriteOutcome.FAILED_MISMATCH
        }
        if (requireConfirmed && confirmedWord == null) {
            return PlainRewriteOutcome.FAILED_NOT_CONFIRMED
        }
        var outcome = PlainRewriteOutcome.FAILED_UNVERIFIED
        applyingChip = true
        try {
            if (!hostFinishComposingText()) {
                hostCompositionUncertain = true
                hostSpanNeedsBound = false
                outcome = PlainRewriteOutcome.FAILED_FINISH
            } else {
                hostCompositionUncertain = false
                hostSpanNeedsBound = false
                resetHostComposition()
                clearPresentedComposition()
                when (deleteVerifiedBeforeCursor(target)) {
                    ChipDeleteOutcome.DELETED -> {
                        val expectedPrefix = completeTextBeforeCursor()
                        if (expectedPrefix == null) {
                            hostCommitText(target)
                            outcome = PlainRewriteOutcome.FAILED_UNVERIFIED
                        } else {
                            outcome = when (
                                commitVerifiedChipText(target, expectedPrefix, preWindow)
                            ) {
                                ChipCommitOutcome.COMMITTED -> PlainRewriteOutcome.OK
                                ChipCommitOutcome.REJECTED -> {
                                    hostCommitText(target)
                                    PlainRewriteOutcome.FAILED_COMMIT
                                }
                                ChipCommitOutcome.MISMATCH -> PlainRewriteOutcome.FAILED_UNVERIFIED
                            }
                        }
                    }
                    ChipDeleteOutcome.NOT_DELETED,
                    ChipDeleteOutcome.CORRUPTED,
                    -> outcome = PlainRewriteOutcome.FAILED_DELETE
                }
            }
        } finally {
            applyingChip = false
        }
        val confirmed = confirmedWord
        if (requireConfirmed) clearConfirmedWord()
        forgetMarkedUnknownWord(target)
        if (confirmed != null) forgetMarkedUnknownWord(confirmed)
        if (!hostCompositionUncertain) {
            compositionCursor = -1
            resetHostComposition()
            syncSelection()
        }
        return outcome
    }

    fun moveCursor(steps: Int) {
        if (steps == 0 || applyingChip) return
        clearChipSpace()
        clearConfirmedWord()
        clearSelectionConfirmation()
        syncSelection()
        if (!resolveUncertainHostComposition()) return
        val hadComposition = word.composition.isNotEmpty()
        val hadHostSpan = hadComposition || hostComposingStart >= 0 || hostComposingEnd >= 0 ||
            hostSpanNeedsBound
        val needSettle = hadComposition || hadHostSpan || hostCompositionUncertain
        if (hadComposition) {
            word.resetComposition()
            clearPresentedComposition()
            compositionCursor = -1
            clearRequestState()
        }
        // The cached or resolved span is stale once the selection moves; the close runs
        // after every setSelection so a surviving span is settled at the new caret or
        // collapsed selection, and pending writes re-bound it there.
        resetHostComposition()
        fun settle() {
            if (needSettle) closeHostComposition()
        }
        var remaining = steps
        if (selStart < 0 || selEnd < 0) {
            settle()
            fallbackDpad(remaining)
            return
        }
        if (selStart != selEnd) {
            clearRequestState()
            val edge = CursorMotion.selectionEdge(selStart, selEnd, remaining)
            val collapsed = hostEdit { editor.setSelection(edge, edge) }
            if (!collapsed) {
                settle()
                fallbackDpad(remaining - directionSign(remaining))
                return
            }
            selStart = edge
            selEnd = edge
            noteHostWrite()
            remaining -= directionSign(remaining)
            if (remaining == 0) {
                settle()
                requestSuggestions()
                return
            }
        }
        val caret = selStart
        val span = abs(remaining)
        val beforeLen = readBefore(span)?.length
        val afterLen = readAfter(span)?.length
        if (beforeLen == null || afterLen == null) {
            settle()
            fallbackDpad(remaining)
            return
        }
        val target = CursorMotion.moveCaret(caret, remaining, beforeLen, afterLen)
        if (target == caret) {
            settle()
            requestSuggestions()
            return
        }
        val moved = hostEdit { editor.setSelection(target, target) }
        if (moved) {
            selStart = target
            selEnd = target
            noteHostWrite()
            clearRequestState()
            settle()
            requestSuggestions()
        } else {
            settle()
            fallbackDpad(remaining)
        }
    }

    private fun fallbackDpad(steps: Int) {
        clearChipSpace()
        clearConfirmedWord()
        if (steps != 0) {
            hostEdit { editor.sendDpad(steps) }
            noteHostWrite()
        }
        syncSelection()
        clearRequestState()
        requestSuggestions()
    }

    private fun directionSign(steps: Int): Int = if (steps > 0) 1 else -1

    fun onEnter(): String? {
        enterTracePending = false
        enterTraceWord = ""
        if (applyingChip) return null
        clearChipSpace()
        enterMarkedWord = null
        clearConfirmedWord()
        clearSelectionConfirmation()
        syncSelection()
        if (!resolveUncertainHostComposition()) return null
        if (hostSpanNeedsBound) {
            val start = selStart
            val end = selEnd
            if (start < 0 || end < 0) return null
            val composition = word.composition
            val before = if (composition.isNotEmpty()) {
                readBefore(composition.length)
            } else {
                null
            }
            // A live composition keeps its span so the service commitText replaces it
            // instead of appending a duplicate; a bare caret only needs the span bounded
            // to the caret for the direct newline fallback.
            val keepComposition = start == end && composition.isNotEmpty() &&
                end >= composition.length && before == composition
            val boundStart = if (keepComposition) end - composition.length else minOf(start, end)
            val boundEnd = if (keepComposition) end else maxOf(start, end)
            if (!closeHostCompositionAt(boundStart, boundEnd)) return null
        }
        if (selectionNonEmpty()) {
            forgetSelectedMarkedWord()
            if (!clearForSelection()) return null
            if (!ensureHostSpanReadyForWrite()) return null
            onChipsChanged()
            enterTracePending = true
            return null
        }
        val unknownBefore = word.composition.takeIf { shouldUnderlineComposition(it) }
        enterTraceWord = word.composition
        val pending = word.onEnter()
        enterMarkedWord = unknownBefore?.takeIf { it == pending }
        clearPresentedComposition()
        compositionCursor = -1
        resetHostComposition()
        clearRequestState()
        enterTracePending = true
        return pending
    }

    /**
     * Emits the Enter BOUNDARY once the service has committed the pending word, newline
     * or selection clear, so the snapshot already carries the host text with the Enter
     * applied. No-op when nothing is pending; the snapshot uses the action's cache.
     */
    fun traceEnter() {
        if (!enterTracePending) return
        enterTracePending = false
        emitTrace(TraceAction.BOUNDARY, char = "\n", kind = "enter", word = enterTraceWord)
        enterTraceWord = ""
    }

    /**
     * Payload for the service's Enter commit of [pending]: a still-unknown word carries the
     * danger spans on the whole word (Enter adds no boundary text here); everything else
     * stays plain. Mirrors the commitBoundary gating.
     */
    fun enterCommitText(pending: String): CharSequence =
        if (pending.isNotEmpty() && enterMarkedWord == pending) composingText(pending, true) else pending

    /** Records [pending] as marked after the service's Enter commit succeeded. */
    fun confirmEnterCommit(pending: String) {
        if (pending.isNotEmpty() && enterMarkedWord == pending) rememberMarkedUnknownWord(pending)
        enterMarkedWord = null
    }

    /**
     * Prepares the host for a direct service write outside the typing path (suggestions
     * switched off, no suggestions, field or pack transitions): syncs the selection,
     * closes the host composition and bounds any surviving composing region to the
     * current selection range or caret. The bound is attempted even when
     * finishComposingText() is rejected, mirroring closeHostCompositionAt. Returns false
     * when finish was rejected and the bound was rejected too, or when the selection is
     * unknown and any span/composition is still at risk (no range to bound, so the write
     * is skipped), so callers must skip the direct write instead of corrupting text.
     */
    fun prepareHostForDirectWrite(): Boolean {
        clearChipSpace()
        syncSelection()
        val start = selStart
        val end = selEnd
        if (start < 0 || end < 0) {
            // Without a known range there is no safe bound to issue; trusting an accepted
            // finishComposingText() would let a host that keeps its span alive replace
            // the text. Keep the protection raised and let the caller skip the write.
            if (hostSpanNeedsBound || hostCompositionUncertain) return false
            if (word.composition.isNotEmpty() || presentedComposition != null) {
                hostCompositionUncertain = true
                return false
            }
            val finished = hostFinishComposingText()
            resetHostComposition()
            hostSpanNeedsBound = false
            hostCompositionUncertain = !finished
            return finished
        }
        return closeHostCompositionAt(minOf(start, end), maxOf(start, end))
    }

    fun tapChip(
        chip: SuggestionChip,
        onApplied: (SuggestionChip) -> Unit = {},
    ): ChipApplyOutcome {
        clearChipSpace()
        if (applyingChip) {
            traceChipDropped(chip.kind.name, null, "applying")
            return ChipApplyOutcome.Ignored
        }
        if (chip.kind == SuggestionKind.ADD_WORD) {
            traceChipDropped(chip.kind.name, null, "other")
            return ChipApplyOutcome.Ignored
        }
        if (!isCurrentChip(chip)) {
            traceChipDropped(chip.kind.name, slotOf(chip), "not_current")
            return ChipApplyOutcome.Ignored
        }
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
        clearChipSpace()
        val kindName = when (item.kind) {
            WordMenuItemKind.CORRECTION -> SuggestionKind.CORRECTION.name
            WordMenuItemKind.SPLIT -> SuggestionKind.SPLIT.name
            WordMenuItemKind.PREFIX -> SuggestionKind.PREFIX.name
            WordMenuItemKind.ADD_WORD -> SuggestionKind.ADD_WORD.name
            WordMenuItemKind.DISMISS -> null
        }
        if (applyingChip) {
            traceChipDropped(kindName, null, "applying")
            return ChipApplyOutcome.Ignored
        }
        if (item.kind == WordMenuItemKind.ADD_WORD || item.kind == WordMenuItemKind.DISMISS) {
            traceChipDropped(kindName, null, "other")
            return ChipApplyOutcome.Ignored
        }
        if (!isCurrentMenuItem(item)) {
            traceChipDropped(kindName, null, "not_current")
            return ChipApplyOutcome.Ignored
        }
        val chip = SuggestionChip(
            text = item.text,
            kind = when (item.kind) {
                WordMenuItemKind.CORRECTION -> SuggestionKind.CORRECTION
                WordMenuItemKind.SPLIT -> SuggestionKind.SPLIT
                else -> SuggestionKind.PREFIX
            },
            score = item.score,
            auto = item.auto,
            origin = item.origin,
        )
        return applyChip(chip, null, onApplied)
    }

    /**
     * Reads the authoritative host text immediately before the caret as a bounded suffix
     * of at most [HOST_TEXT_LIMIT] chars for chip verification and restoration. A field
     * prefix longer than the cap is truncated at its start: callers only compare or
     * restore suffixes ending at the caret, and absolute caret offsets come from
     * extractedSelection. Null means the host read failed and callers abort without
     * editing.
     */
    private fun completeTextBeforeCursor(): String? =
        editor.textBeforeCursor(HOST_TEXT_LIMIT)

    /**
     * Deletes [word] before the collapsed caret only after the authoritative text still
     * ends with it, then verifies how much the host really removed. Under- or
     * over-deletion is treated as an uncertain host: the lost characters are restored
     * from the captured window and the caller aborts the chip instead of committing over
     * corrupted text. The window is the bounded suffix from [completeTextBeforeCursor].
     * Restoring uses the real host caret from extractedSelection; the probe inference
     * (and the beforeCaret/window-length caret fallbacks) only runs for a complete window
     * (< [HOST_TEXT_LIMIT]). With a truncated window and no post-delete caret only the
     * relative checks stay: the word still before the caret means NOT_DELETED, an intact
     * prefix tail means the exact delete (DELETED), and anything else aborts with
     * CORRUPTED without writing because the lost prefix is unknown. An over-deletion
     * beyond a truncated window is not restored even with a real post-delete caret.
     */
    private fun deleteVerifiedBeforeCursor(word: String): ChipDeleteOutcome {
        val count = word.length
        if (count == 0) return ChipDeleteOutcome.NOT_DELETED
        val window = completeTextBeforeCursor() ?: return ChipDeleteOutcome.NOT_DELETED
        if (window.length < count || !window.endsWith(word)) {
            return ChipDeleteOutcome.NOT_DELETED
        }
        val beforeSel = editor.extractedSelection()
        if (beforeSel != null && beforeSel.selectionStart != beforeSel.selectionEnd) {
            return ChipDeleteOutcome.NOT_DELETED
        }
        val beforeCaret = if (beforeSel != null &&
            beforeSel.selectionStart == beforeSel.selectionEnd
        ) {
            beforeSel.selectionEnd
        } else {
            null
        }
        if (!ensureHostSpanReadyForWrite()) return ChipDeleteOutcome.NOT_DELETED
        if (!hostDeleteSurroundingText(count, 0)) return ChipDeleteOutcome.NOT_DELETED
        val prefix = window.dropLast(count)
        val tailLen = if (prefix.isEmpty()) 1 else prefix.length
        fun tailMatches(): Boolean {
            val tail = editor.textBeforeCursor(tailLen) ?: return false
            return if (prefix.isEmpty()) tail.isEmpty() else tail == prefix
        }
        val afterSel = editor.extractedSelection()
        val afterCaret = if (afterSel != null &&
            afterSel.selectionStart == afterSel.selectionEnd
        ) {
            afterSel.selectionEnd
        } else {
            null
        }
        val extractedDeleted = if (beforeCaret != null && afterCaret != null &&
            afterCaret <= beforeCaret
        ) {
            beforeCaret - afterCaret
        } else {
            null
        }
        val truncated = window.length >= HOST_TEXT_LIMIT
        if (truncated && afterCaret == null) {
            // Without a post-delete caret a truncated window cannot reveal how much extra
            // text the host removed (the capped probe saturates and a caret derived from
            // beforeCaret would bind setComposingRegion to a wrong offset); never derive
            // or restore from it. Keep only the unambiguous relative checks.
            return when {
                editor.textBeforeCursor(count) == word -> ChipDeleteOutcome.NOT_DELETED
                tailMatches() -> ChipDeleteOutcome.DELETED
                else -> ChipDeleteOutcome.CORRUPTED
            }
        }
        val deleted = when {
            extractedDeleted != null -> extractedDeleted
            !truncated -> {
                // Without an extracted selection, infer the real delta from the text
                // before the caret: the untouched part must equal a prefix of the window.
                val probe = editor.textBeforeCursor(window.length)
                    ?: return ChipDeleteOutcome.CORRUPTED
                var kept = minOf(probe.length, window.length)
                while (kept > 0 && !probe.endsWith(window.substring(0, kept))) kept--
                window.length - kept
            }
            else -> {
                // A truncated window cannot be probed reliably even with a post-delete
                // caret; accept only the exact relative outcomes and abort otherwise.
                return when {
                    editor.textBeforeCursor(count) == word -> ChipDeleteOutcome.NOT_DELETED
                    tailMatches() -> ChipDeleteOutcome.DELETED
                    else -> ChipDeleteOutcome.CORRUPTED
                }
            }
        }
        if (deleted < 0) return ChipDeleteOutcome.CORRUPTED
        if (deleted == 0) {
            return if (editor.textBeforeCursor(count) == word) {
                ChipDeleteOutcome.NOT_DELETED
            } else {
                ChipDeleteOutcome.CORRUPTED
            }
        }
        if (deleted == count && tailMatches()) return ChipDeleteOutcome.DELETED
        // A truncated window cannot prove how much text before it was lost; restoring
        // only the suffix would leave an unknown prefix missing, so abort without writing.
        if (deleted > window.length && truncated) {
            return ChipDeleteOutcome.CORRUPTED
        }
        val restoreText = when {
            deleted < count -> word.takeLast(deleted)
            deleted >= window.length -> window
            else -> window.takeLast(deleted)
        }
        // The session selection can lag behind over/under-deletion, so use the real host
        // caret (extractedSelection) or, only on a complete window, the full-prefix length
        // or beforeCaret offset. Bound any surviving composing span to that caret before
        // commitText so the restore inserts at the caret instead of replacing a stale
        // prefix span; without a known caret on a truncated window, skip the restore.
        val caret = afterCaret ?: if (!truncated) {
            beforeCaret?.let { (it - deleted).coerceAtLeast(0) }
                ?: (window.length - deleted).coerceAtLeast(0)
        } else {
            null
        }
        if (caret == null) return ChipDeleteOutcome.CORRUPTED
        val closed = closeHostCompositionAt(caret, caret)
        if (restoreText.isNotEmpty() && closed) {
            hostCommitText(restoreText)
            if (editor.textBeforeCursor(window.length) != window) {
                repairRestoredPrefix(window)
            }
        }
        return ChipDeleteOutcome.CORRUPTED
    }

    /**
     * Repairs the text before the caret to equal [window] after a restore commit that
     * still mismatched (for example a host keeping a wider composing span alive). Removes
     * the mismatched trailing part and appends the missing suffix; returns whether the
     * captured window is intact again. A truncated [window] needs the real host caret;
     * without it the repair is skipped instead of binding the composing span to a wrong
     * absolute offset.
     */
    private fun repairRestoredPrefix(window: String): Boolean {
        val probe = editor.textBeforeCursor(window.length) ?: return false
        if (probe == window) return true
        var kept = minOf(probe.length, window.length)
        while (kept > 0 && !probe.endsWith(window.substring(0, kept))) kept--
        val extracted = editor.extractedSelection()
        val caret = if (extracted != null &&
            extracted.selectionStart == extracted.selectionEnd
        ) {
            extracted.selectionStart
        } else if (window.length < HOST_TEXT_LIMIT) {
            window.length
        } else {
            return false
        }
        if (!closeHostCompositionAt(caret, caret)) return false
        val bad = probe.length - kept
        if (bad > 0 && !hostDeleteSurroundingText(bad, 0)) return false
        val missing = window.substring(kept)
        if (missing.isNotEmpty() && !hostCommitText(missing)) return false
        return editor.textBeforeCursor(window.length) == window
    }

    /**
     * Commits [text] and verifies the authoritative text before the caret equals the
     * expected prefix plus [text]. A host that kept a wider composing region replaces
     * that span during commit instead of inserting at the caret; the mismatch is only
     * observable in the real result, so remove the inserted text and restore the
     * captured [preWindow] before aborting the chip.
     */
    private fun commitVerifiedChipText(
        text: String,
        expectedPrefix: String,
        preWindow: String,
    ): ChipCommitOutcome {
        if (!hostCommitText(text)) return ChipCommitOutcome.REJECTED
        val expected = expectedPrefix + text
        if (editor.textBeforeCursor(expected.length) == expected) {
            return ChipCommitOutcome.COMMITTED
        }
        restoreAfterMismatchedCommit(text, preWindow)
        return ChipCommitOutcome.MISMATCH
    }

    /**
     * Restores [preWindow] after a mismatched chip commit removed the inserted text.
     * [preWindow] may be a bounded suffix in long fields: the suffix comparison and
     * missing tail are relative to the caret, and a truncated window requires the real
     * host caret (extractedSelection) so the composing span is never bound to a wrong
     * absolute offset; without it the restore is skipped. A replacement wider than the
     * captured suffix can only restore the bounded suffix (documented limit).
     */
    private fun restoreAfterMismatchedCommit(inserted: String, preWindow: String) {
        if (inserted.isEmpty()) return
        if (editor.textBeforeCursor(inserted.length) != inserted) return
        // Use the real host caret (not the stale session selection) to bound any
        // surviving composing span before deleting and restoring the prefix.
        val extracted = editor.extractedSelection()
        val caret = if (extracted != null &&
            extracted.selectionStart == extracted.selectionEnd &&
            extracted.selectionEnd >= inserted.length
        ) {
            extracted.selectionEnd
        } else if (preWindow.length < HOST_TEXT_LIMIT) {
            inserted.length
        } else {
            return
        }
        if (!closeHostCompositionAt(caret, caret)) return
        if (!hostDeleteSurroundingText(inserted.length, 0)) return
        val probe = editor.textBeforeCursor(preWindow.length) ?: return
        var kept = minOf(probe.length, preWindow.length)
        while (kept > 0 && !probe.endsWith(preWindow.substring(0, kept))) kept--
        val missing = preWindow.drop(kept)
        if (missing.isNotEmpty()) hostCommitText(missing)
    }

    private fun applyChip(
        chip: SuggestionChip,
        slot: Int?,
        onApplied: (SuggestionChip) -> Unit,
    ): ChipApplyOutcome {
        clearChipSpace()
        // Caret before any selection sync: a chip ignored by a newly appeared selection
        // still reports the live text up to the caret that requested it.
        val previousCaret = if (selStart >= 0 && selStart == selEnd) selStart else -1
        clearSelectionConfirmation()
        syncSelection()
        if (!resolveUncertainHostComposition()) {
            traceChipDropped(chip.kind.name, slot, "other")
            return ChipApplyOutcome.Ignored
        }
        // Applying a current chip or menu row invalidates the unknown-word mark; a later
        // result may mark the word again.
        val confirmedBefore = confirmedWord
        clearConfirmedWord()
        word.clearUnknownWord()
        if (confirmedBefore != null) onChipsChanged()
        // Chip decisions verify the live host text directly; drop any cached text so a
        // host-side change without callback cannot feed stale context to the request.
        invalidateTextCache()
        syncSelection()
        val hasSel = selectionNonEmpty()
        val rules = rulesProvider()
        // These reads seed the pre-mutation snapshot from this action's live text, so an
        // unconfirmed cache from an earlier action never leaks into the trace. With tracing
        // on the same call sites request the snapshot maxima and decisions derive from it.
        val traceReads = traceSink != null
        // A selection that appeared after the caret needs enough live text after the
        // range to rebuild the text before that caret for the CHIP snapshot; the same
        // call site keeps OFF/ON parity with the minimal read while tracing is off.
        val selectionRangeEnd = if (selStart >= 0 && selEnd >= 0) {
            maxOf(selStart, selEnd)
        } else {
            0
        }
        val selectionGapAfter = if (hasSel && previousCaret > selectionRangeEnd) {
            minOf(previousCaret - selectionRangeEnd, SELECTION_GAP_SCAN)
        } else {
            0
        }
        val after = readAfter(
            if (traceReads) {
                maxOf(TraceRecorder.MAX_AFTER_SCALARS, selectionGapAfter)
            } else {
                2
            },
        )
        val midWord = TextContextParser.isMidWord(after, rules)
        val cursorAtWordEnd = ChipCommit.isCursorAtWordEnd(after, rules)
        val localComposition = word.composition
        val request = word.currentRequest
        // The local composition only counts while the host still shows it before the cursor;
        // otherwise the chip is decided like a committed-word tap.
        val compositionActive = localComposition.isNotEmpty() &&
            readBefore(
                if (traceReads) {
                    maxOf(localComposition.length + 1, TraceRecorder.MAX_BEFORE_SCALARS)
                } else {
                    localComposition.length + 1
                },
            )?.endsWith(localComposition) == true
        val staleComposition = localComposition.isNotEmpty() && !compositionActive
        val previousTextMatches: Boolean? =
            if (!compositionActive && !hasSel && request is SuggestionRequest.ForWord &&
                request.word.isNotEmpty()
            ) {
                val window = readBefore(
                    if (traceReads) {
                        maxOf(request.word.length + 1, TraceRecorder.MAX_BEFORE_SCALARS)
                    } else {
                        request.word.length + 1
                    },
                )
                ChipCommit.previousWordMatches(window, request.word, rules)
            } else {
                null
            }
        if (confirmedBefore != null && previousTextMatches == false) {
            // The confirmed word no longer sits before the caret: its mark is obsolete.
            forgetMarkedUnknownWord(confirmedBefore)
        }
        // Some paths (ForNextWord, selection) reach the decision without a before read;
        // remember that so the Ignore CHIP snapshot can still request live text.
        val commonHasBefore = cacheMatchesSelection() && beforeCache != null
        // Fallback pre-mutation snapshot from the common reads (Ignore and stale abort);
        // applied branches refresh it from their full pre-window read.
        val commonTraceSnapshot = captureTraceSnapshot()
        invalidateTextCache()
        var preTraceSnapshot: TraceTextSnapshot? = commonTraceSnapshot
        if (staleComposition) {
            val closed = closeHostComposition()
            word.resetComposition()
            clearPresentedComposition()
            compositionCursor = -1
            clearRequestState()
            if (!closed) {
                // The host may still own the stale span; abort before deciding or writing.
                // Every accepted chip or menu row is traced, even when it is ignored.
                val snapshot = if (hasSel && previousCaret >= 0) {
                    selectionTraceSnapshot(previousCaret, after, traceReads)
                } else {
                    commonTraceSnapshot
                }
                invalidateTextCache()
                emitTrace(
                    TraceAction.CHIP,
                    kind = chip.kind.name,
                    slot = slot,
                    label = chip.text,
                    snapshot = snapshot,
                    ignoreReason = "stale_composition",
                )
                syncSelection()
                return ChipApplyOutcome.Ignored
            }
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
        val traceRequestName = requestNameOf(request)
        when (decision) {
            is ChipTapDecision.Ignore -> {
                val chipIgnoreReason = ChipCommit.ignoreReason(
                    request = request,
                    chip = chip,
                    compositionActive = compositionActive,
                    hasSelection = hasSel,
                    cursorAtWordEnd = cursorAtWordEnd,
                    midWord = midWord,
                    previousTextMatches = previousTextMatches,
                )
                val chipSnapshot = when {
                    hasSel && previousCaret >= 0 -> {
                        val snapshot = selectionTraceSnapshot(
                            previousCaret,
                            after,
                            traceReads,
                        )
                        invalidateTextCache()
                        snapshot
                    }
                    commonHasBefore -> commonTraceSnapshot
                    else -> {
                        // The ignored branch still traces the live text before the caret;
                        // one read keeps OFF/ON call parity (minimal length while OFF).
                        val liveBefore = readBefore(
                            if (traceReads) TraceRecorder.MAX_BEFORE_SCALARS else 1,
                        )
                        val snapshot = if (traceReads) {
                            chipTraceSnapshot(liveBefore, commonTraceSnapshot?.after)
                        } else {
                            null
                        }
                        invalidateTextCache()
                        snapshot
                    }
                }
                emitTrace(
                    TraceAction.CHIP,
                    kind = chip.kind.name,
                    slot = slot,
                    label = chip.text,
                    snapshot = chipSnapshot,
                    ignoreReason = chipIgnoreReason,
                )
                emitHostTrace(
                    "chip_apply",
                    HostOps(),
                    force = true,
                    decision = "Ignore",
                    deleteCount = 0L,
                    request = traceRequestName,
                    ignoreReason = chipIgnoreReason,
                    compositionLen = localComposition.length.toLong(),
                    wordLen = wordLenOf(request),
                )
                requestSuggestions()
                // The unknown-word mark was cleared above; drop any host underline that
                // is still alive even when the request above is deduped or finds no engine.
                syncUnderlinedComposition()
                return ChipApplyOutcome.Ignored
            }
            is ChipTapDecision.Replace -> {
                var applied = false
                var hostUnsafe = false
                var postTraceSnapshot: TraceTextSnapshot? = null
                val original = (request as? SuggestionRequest.ForWord)?.word.orEmpty()
                val chipOps = HostOps()
                val previousHostOps = hostOps
                hostOps = chipOps
                applyingChip = true
                try {
                    val preWindow = completeTextBeforeCursor()
                    preTraceSnapshot = chipTraceSnapshot(preWindow, after)
                    emitTrace(
                        TraceAction.CHIP,
                        kind = chip.kind.name,
                        slot = slot,
                        label = chip.text,
                        snapshot = preTraceSnapshot,
                    )
                    if (preWindow == null) {
                        hostCompositionUncertain = true
                        hostSpanNeedsBound = false
                        hostUnsafe = true
                    } else if (!hostFinishComposingText()) {
                        // The host still owns a possibly wider composing region: leave
                        // caches untouched and write nothing until an authoritative callback.
                        hostCompositionUncertain = true
                        hostSpanNeedsBound = false
                        hostUnsafe = true
                    } else {
                        hostCompositionUncertain = false
                        hostSpanNeedsBound = false
                        resetHostComposition()
                        clearPresentedComposition()
                        boundChipCompositionAtCaret()
                        if (original.isNotEmpty() && decision.deleteCount == original.length) {
                            when (deleteVerifiedBeforeCursor(original)) {
                                ChipDeleteOutcome.DELETED -> {
                                    val expectedPrefix = completeTextBeforeCursor()
                                    if (expectedPrefix == null) {
                                        hostCommitText(original)
                                    } else {
                                        word.applyChip(chip)
                                        clearRequestState()
                                        when (
                                            commitVerifiedChipText(
                                                decision.text,
                                                expectedPrefix,
                                                preWindow,
                                            )
                                        ) {
                                            ChipCommitOutcome.COMMITTED -> {
                                                forgetMarkedUnknownWord(original)
                                                hostCompositionUncertain = false
                                                hostSpanNeedsBound = false
                                                onApplied(chip)
                                                applied = true
                                                postTraceSnapshot = derivedChipSnapshot(
                                                    preTraceSnapshot,
                                                    expectedPrefix,
                                                    decision.text,
                                                )
                                            }
                                            ChipCommitOutcome.REJECTED -> {
                                                // The word was already deleted: restore it instead of losing text.
                                                hostCommitText(original)
                                            }
                                            ChipCommitOutcome.MISMATCH -> Unit
                                        }
                                    }
                                }
                                ChipDeleteOutcome.NOT_DELETED,
                                ChipDeleteOutcome.CORRUPTED -> Unit
                            }
                        }
                    }
                } finally {
                    applyingChip = false
                    hostOps = previousHostOps
                }
                emitHostTrace(
                    "chip_apply",
                    chipOps,
                    force = true,
                    decision = "Replace",
                    deleteCount = chipOps.deleteCount ?: 0L,
                    request = traceRequestName,
                    ignoreReason = if (applied) null else "host_rejected",
                )
                if (hostUnsafe) {
                    // Keep caches and suggestions untouched while the host may still own a
                    // wider composing region; selection sync is read-only.
                    syncSelection()
                } else {
                    compositionCursor = -1
                    resetHostComposition()
                    syncSelection()
                    requestSuggestions()
                    syncUnderlinedComposition()
                }
                if (applied) {
                    rememberChipSpace(decision.text)
                    chipEchoGuard = true
                    emitTrace(
                        TraceAction.COMMIT,
                        kind = "replace",
                        label = chip.text,
                        snapshot = postTraceSnapshot,
                        word = chipTraceWord(decision.text),
                    )
                    return ChipApplyOutcome.Replaced(decision.text)
                }
                return ChipApplyOutcome.Ignored
            }
            is ChipTapDecision.Insert -> {
                var applied = false
                var hostUnsafe = false
                var postTraceSnapshot: TraceTextSnapshot? = null
                var insertText = ""
                var clearCompositionOnAbort = false
                var insertFailure: String? = null
                val chipOps = HostOps()
                val previousHostOps = hostOps
                hostOps = chipOps
                applyingChip = true
                try {
                    val base = SuggestionPolicy.commitTextForChip(chip)
                    insertText = ChipCommit.adjustCommitText(base, chip, after, rules)
                    val preWindow = completeTextBeforeCursor()
                    preTraceSnapshot = if (preWindow != null) {
                        chipTraceSnapshot(preWindow, after)
                    } else {
                        commonTraceSnapshot
                    }
                    emitTrace(
                        TraceAction.CHIP,
                        kind = chip.kind.name,
                        slot = slot,
                        label = chip.text,
                        snapshot = preTraceSnapshot,
                    )
                    if (preWindow == null) {
                        hostCompositionUncertain = true
                        hostSpanNeedsBound = false
                        hostUnsafe = true
                    } else if (!hostFinishComposingText()) {
                        // The host still owns a possibly wider composing region: leave
                        // caches untouched and write nothing until an authoritative callback.
                        hostCompositionUncertain = true
                        hostSpanNeedsBound = false
                        hostUnsafe = true
                    } else {
                        hostCompositionUncertain = false
                        hostSpanNeedsBound = false
                        resetHostComposition()
                        clearPresentedComposition()
                        boundChipCompositionAtCaret()
                        var canCommit = true
                        var deletedComposition = false
                        if (compositionActive) {
                            when (deleteVerifiedBeforeCursor(localComposition)) {
                                ChipDeleteOutcome.DELETED -> deletedComposition = true
                                ChipDeleteOutcome.NOT_DELETED,
                                ChipDeleteOutcome.CORRUPTED -> {
                                    canCommit = false
                                    clearCompositionOnAbort = true
                                    insertFailure = "composition_partial"
                                }
                            }
                        }
                        if (canCommit) {
                            val expectedPrefix = completeTextBeforeCursor()
                            if (expectedPrefix == null) {
                                if (deletedComposition) {
                                    hostCommitText(localComposition)
                                }
                            } else {
                                word.applyChip(chip)
                                clearRequestState()
                                when (
                                    commitVerifiedChipText(
                                        insertText,
                                        expectedPrefix,
                                        preWindow,
                                    )
                                ) {
                                    ChipCommitOutcome.COMMITTED -> {
                                        hostCompositionUncertain = false
                                        hostSpanNeedsBound = false
                                        onApplied(chip)
                                        applied = true
                                        postTraceSnapshot = derivedChipSnapshot(
                                            preTraceSnapshot,
                                            expectedPrefix,
                                            insertText,
                                        )
                                    }
                                    ChipCommitOutcome.REJECTED -> {
                                        if (deletedComposition) {
                                            hostCommitText(localComposition)
                                        }
                                    }
                                    ChipCommitOutcome.MISMATCH -> Unit
                                }
                            }
                        }
                    }
                } finally {
                    applyingChip = false
                    hostOps = previousHostOps
                }
                emitHostTrace(
                    "chip_apply",
                    chipOps,
                    force = true,
                    decision = "Insert",
                    deleteCount = chipOps.deleteCount ?: 0L,
                    request = traceRequestName,
                    ignoreReason = if (applied) null else (insertFailure ?: "host_rejected"),
                )
                if (clearCompositionOnAbort) word.resetComposition()
                if (hostUnsafe) {
                    // Keep caches and suggestions untouched while the host may still own a
                    // wider composing region; selection sync is read-only.
                    syncSelection()
                } else {
                    compositionCursor = -1
                    resetHostComposition()
                    syncSelection()
                    requestSuggestions()
                    syncUnderlinedComposition()
                }
                if (applied) {
                    rememberChipSpace(insertText)
                    chipEchoGuard = true
                    emitTrace(
                        TraceAction.COMMIT,
                        kind = "insert",
                        label = chip.text,
                        snapshot = postTraceSnapshot,
                        word = chipTraceWord(insertText),
                    )
                    return ChipApplyOutcome.Inserted(insertText)
                }
                return ChipApplyOutcome.Ignored
            }
        }
    }
}

/**
 * Builds the bounded state attached to each recorded trace event. Field text comes from
 * the action [snapshot] when provided (no editor reads), otherwise it is read best-effort
 * from the editor; local word/composition/request come from the session, chips from the
 * same [visibleStripSlots] predicate the strip renders and pack/engine flags from the
 * service.
 */
object TraceStateBuilder {
    fun build(
        editor: Editor,
        session: EditorSession,
        pack: InstalledPack?,
        engine: BloodEngine?,
        autocorrect: Boolean,
        suggestions: Boolean,
        rules: PackRules?,
        snapshot: TraceTextSnapshot? = null,
    ): TraceState {
        val before = snapshot?.before ?: try {
            editor.textBeforeCursor(TraceRecorder.MAX_BEFORE_SCALARS)
        } catch (_: Throwable) {
            null
        }.orEmpty()
        val after = snapshot?.after ?: try {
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
        val slots = visibleStripSlots(session.chips, session.unknownWord, suggestions)
        val chips = slots
            .mapIndexedNotNull { slot, cell ->
                when (cell) {
                    is SuggestionSlot.Chip -> TraceChip(
                        cell.chip.kind.name,
                        slot,
                        cell.chip.text,
                        cell.chip.origin.traceName,
                        cell.chip.score,
                    )
                    else -> null
                }
            }
            .take(TraceRecorder.MAX_CHIPS)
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
            stripKinds = slots.map(::stripKindOf),
            unknownWord = session.unknownWord != null,
        )
    }
}
