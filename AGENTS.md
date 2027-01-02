# AGENTS.md — BloodBoard (app Android)

## Context

BloodBoard is a native Android IME (Kotlin/Java, no AndroidX or Compose) with
multilingual prediction and autocorrection (ES/EN/RU). The engine lives in the sibling
repository `primigenum/bloodboard-core` (Blood language) and the dictionaries are
packs external to the APK. The app has no `INTERNET` permission or network code; packs
are downloaded with the browser and imported via SAF with size and
SHA-256 verification against the embedded catalog. The engine exposes `suggest_ex`
(corrections, splits and prefixes) and `suggest_ex_ctx` (contextual merge with the
two previous words, `prev1`/`prev2`); the app uses `suggest_ex_ctx` and sends
`prev1`/`prev2` in `SuggestionPolicy.ForWord` and in the `BloodEngine` cache key
(`TextContextParser.LOOKBEHIND_CHARS = 100`, three words maximum of 32 scalars
plus separators, for two complete previous words). The wire carries the chip
origin: `suggest_ex`/`suggest_ex_ctx` emit
`kind\ttext\tscore\tauto\torigin` and `next_words` `text\torigin` (`p` pack, `u`
user, `l` learned; `suggest_ex` never `l`); the app accepts the old core
(`suggest_ex` of 4 fields and `next_words` of 1) and any unknown code as
`ChipOrigin.UNKNOWN`. By default
`Sugerencias` is enabled and automatic
autocorrection is disabled: correction chips are shown without
changing the text, space/sign/Enter leave the raw word and only tapping a chip
replaces it; if autocorrection is enabled, space/sign apply it and Enter
never does; without `Sugerencias`/`noSuggestions` there are no suggestions or chips. The suggestion
strip is static and deterministic: 3 fixed equal slots, ordered
left, center and right (`SuggestionStrip.SLOT_COUNT = 3`,
`slotRects`/`slotIndexAt`); `SuggestionPolicy.placeInSlots` puts `chips[0]` in the center
(the most probable suggestion, even if it is `+ Añadir`/new word if it is
the only one or the first one) and highlights it if it is an engine recommendation
(`isTopOneRecommendation`: only index 1 with `CORRECTION`/`SPLIT`/`PREFIX`/
`NEXT_WORD`; `ADD_WORD`, unknown word, empty slot and side slots do not):
`SuggestionStripHighlight.topOne` uses text and outline in `stripPressedFill` if its
WCAG contrast over `stripBackground` is >= 4.5 (`MIN_TEXT_CONTRAST`), otherwise
`stripText`, always bold (Blood `#F23652` over `#0C0C0C` = 5.053:1).
For the rest in order, new-word ones (`NEXT_WORD`/`ADD_WORD`) prefer
the right with fallback to the left if occupied, and the others
(`CORRECTION`/`SPLIT`/`PREFIX`) prefer the left with fallback to the right
if occupied; overflows are discarded (>3). The sides keep the engine order
within each type (`C > S > P`, never reordered by raw score) and
`SuggestionPolicy.filterConfident` discards per type candidates below
10% of the top of their own type (`MIN_RELATIVE_CONFIDENCE_NUMERATOR = 1`,
`MIN_RELATIVE_CONFIDENCE_DENOMINATOR = 10`, integer threshold `ceil(top/10)` without
overflow; it does not filter 1-element lists or tops <= 0, never discards the top; it is applied to
corrections after `isAllowedCorrection`, splits and prefixes without the echo
`it.text != request.word`, which also does not raise the `P` top). Modes are not mixed:
`sanitizeStripChips` discards `NEXT_WORD` when there are word chips and is applied
in `buildChips` and `placeInSlots`. Tapping an empty slot does nothing and tapping a
visible chip applies its action. Signs attached after a prediction
(`SuggestionPolicy.ATTACHED_AFTER_PREDICTION`/`attachesAfterPrediction`,
`EditorSession.chipSpacePending`): after tapping a prediction chip (`Insert` or
`Replace`) that leaves a trailing space, the first closing sign `, . ? ! ; : … ) ] }
» ” ’` deletes that space on commit and stays attached (`palabra.`, with no residual
space, cursor after the sign); opening signs (`¿ ¡ ( [ { « “ ‘`), straight quotes,
`-`, digits, symbols and space keep the space, and without a chip the manual sign
does not change. Any other action (letter, space, second sign, deletion, cursor,
selection, field/pack change, another chip) invalidates the state; the host's duplicate
ack does not. The symbol keyboard has 2 pages: page 1 (`?123`) with digits, `@ # & - _ + ( ) / <moneda>`,
`=\< * " ' : ; ! ? Borrar` and bottom row;
page 2 (`=\<`) with `% [ ] { } < > = \`, ``~ ` | ^ ° •``,
`123 ÷ × √ π ¿ ¡ Borrar` and bottom row; alternating `?→¿` and `!→¡` on long
press, and returning to letters resets to page 1. Known limitation:
`ha funciona` is not corrected to `ha funcionado` (`funciona` is a valid word and the
pack does not carry that n-gram).

Unknown word with underline and menu (`SuggestionPolicy.buildWordMenu`,
`stripSlots`, `WordMenuInteraction`, `EditorSession.isCurrentMenuItem`/
`tapWordMenuItem`, `TecladoBloodService.showStrip`/`onWordMenuItemSelected`): when
the word under composition is unknown and actionable (`buildWordMenu`: `ForWord`
request with `wantCorrections`, complete with no exception, the engine does not
know it, 2..32 scalars, `isValidWord`, suggestions/personalization gating and
`allowAddWord`, and `WordSession.onResult` requires `request.word == composition`;
never in password/restricted fields), the strip places an unknown-word chip with a red wavy underline in
the left slot, up to 2 quick engine chips (deduplicated texts) and, if there is a
free slot after them (0-1 engine chips), the `+ Añadir «palabra»` chip
(`ADD_WORD`); without an unknown word `stripSlots` replicates `placeInSlots`. The
unknown-word chip carries the textual marker `Nueva` before the word
(`UnknownWordChipLayout.MARKER = "Nueva"`, 5 code points; `UnknownWordChipLayout`/
`WordTextFit`, the marker is never truncated and the word fits the remaining
width), so the literal and the add action are visible and textual without
depending on host color or underline; the guaranteed red wavy underline
is drawn only in the strip. The chip signals that it can be tapped to open the
menu: it is the only path to «Añadir «palabra» al diccionario» when the strip is
full (unknown-word chip + 2 C/S/P chips, no slot for `ADD_WORD`),
without changing the C>S>P order, `MAX_SUGGESTIONS` or shifting C/S; the indicator
appears whenever the unknown-word chip exists (same gating as the
menu) and never without it. Tapping the chip opens a modal menu
drawn in the keyboard window (without changing `stripHeight`, `desiredHeight` or
the keys) with an underlined title, all `C`/`S`/`P` candidates without duplicates in
engine order, the «Añadir «palabra» al diccionario» row (same `ADD_WORD` gating,
without requiring a free slot) and «Desistir»; it closes when tapping outside, releasing
Desistir, applying an action or changing the strip state. Applying a candidate
from the menu uses the same validation and commit as the equivalent chip (`ChipCommit`,
`commitTextAtCursor`/`adjustCommitText`, same handling of verified or lost composition)
and rejects stale menus, selection or mid-word;
adding reuses the `ADD_WORD` flow (`UserLexiconStore`,
`LearningPromotionStore.removeWord`, `userAdd` and `invalidateRequestCache`). After an
accepted addition (`ADDED`) and while adding is still allowed, the strip shows a
transient notice `Añadida «palabra» · Deshacer` (`AddWordNotice`/`AddWordNoticeLogic`:
`DURATION_MS = 3000`, `noticeForOutcome` only with `allowAdd` and `ADDED`,
`consumeUndo`/`clearOnTransition`, `AddWordNoticeLayout` fits confirmation and
button with `WordTextFit`); any transition or a later notice removes it (a
replaced timer only clears its own notice) and tapping Deshacer undoes the
addition (`TecladoBloodService.onAddWordNoticeUndo`/`undoAddedWord`: removes the word
from `UserLexiconStore` and `LearningPromotionStore`, invalidates lexicon and reapplies
personalization, and returns the word to unknown). The unknown-word mark and its menu are kept while a letter continues the marked word
(`SuggestionPolicy.kt:1212-1217,1271-1277,1312-1319`: `append` and `requestFor`
keep them only when the composition starts with the marked word and the request is
`ForWord` for the composition; the previous menu is not actionable) until the
engine result for the new composition arrives: known -> no mark, unknown -> new
mark and menu; any other input (deletion, boundary, selection, chip, field, pack,
settings, reset, password/`noSuggestions`/suggestions off) clears the unknown word
and the menu; red marks on already committed words follow the `markedUnknownWords`
memory (see below). Best-effort underline in the host text
(`EditorSession.compositionStyler`/`composingText`/`syncUnderlinedComposition`,
`TecladoBloodService.styleComposingText`): `Editor.setComposingText(CharSequence)`
sends a `SpannableStringBuilder` with standard `UnderlineSpan` and `ForegroundColorSpan`
with the active theme's danger color (`wordUnderline`, Blood `#FF4057`), both
`SPAN_EXCLUSIVE_EXCLUSIVE`, only while the current composition matches an
allowed `word.unknownWord` (same gating; never in password/restricted/
`noSuggestions`/`noPersonalizedLearning`/suggestions disabled), plain `String`
otherwise and fallback to plain text if creating the spans throws `RuntimeException`; the
presentation is reconciled after each engine result (re-sent only when it differs
from what was already presented to the host: red underline if the unknown word
matches, plain if the mark disappears with a live composition), with a prior
`hostCompositionVerified` (cursor collapsed at the end, region reported by the
host equal or unknown and `textBeforeCursor(composed.length) == composed`) to avoid
rewriting a host region that is wider or shifted, updating
`selStart`/`selEnd`/`compositionCursor` when sending; when the mark disappears with a
live composition plain is restored without sending `setComposingText("")`, and a
`setComposingText` returning `false` does not mark the presentation and is retried
on the next result. Android limitation: the guaranteed wavy underline is drawn only
in the keyboard strip; from an IME there is no API to paint red wavy underline
in another app's text, the host may ignore the spans (or paint its own
straight underline) and the red text color in the host is best-effort; the
persistent red on confirm and the tap menu are best-effort (see below). The
`bloodboard-traces-v2` traces: applying a menu row emits `CHIP` or
`ADD_WORD` with `slot` omitted and the unknown-word slot counts as
`UNKNOWN` in `strip_kind` (it is not a chip in `chips`) with `unknown_word=true` in the
state.

Persistent red on confirm and tap menu (`EditorSession.commitBoundary`/
`onEnter`/`enterCommitText`/`confirmEnterCommit`, `maybeHandleConfirmedWordTap`/
`handleConfirmedResult`/`requestConfirmedWord`, `rewriteConfirmedWordPlain`,
`ConfirmedWordTap`, `TecladoBloodService.showStrip`/`onWordMenuItemSelected`): when
confirming an actionable unknown word without correction at a boundary or with Enter,
`commitBoundary` sends `composingText(committed, true, markedWord.length)` (spans
only over the word, plain boundary) and `onEnter`/`enterCommitText` send it with
the same spans; after a successful commit the word stays in the session memory
`markedUnknownWords` (`MARKED_UNKNOWN_WORD_LIMIT = 64`, FIFO; no
persistence) and the host keeps the red if it preserves spans in `commitText`. The
memory is cleared on `resetField`, `suggestionsEnabled = false`, field change,
settings/privacy and when covering the word with a selection
(`forgetSelectedMarkedWord`); `resetComposition`/`cancelPending`/`clearChips`/
`invalidateRequestCache` keep the mark. A backspace on the marked word
re-adopts the prefix as composition (`handleMarkedWordBackspace`, with fallback to
normal deletion) and `forgetMarkedWordsTouchedByDelete` removes marks that
the deletion covers. Tapping a marked word arrives only through `onUpdateSelection`
(no composition, collapsed caret and `confirmedTapAllowed`: suggestions enabled and
without `noSuggestions`/`noPersonalizedLearning`/password/restricted):
`maybeHandleConfirmedWordTap` reads `ConfirmedWordTap.LOOKBEHIND_CHARS` before and
`afterReadLimit` after (only if the suffix before the caret matches a marked word),
if the tap falls inside it moves the cursor to the end with `setSelection` and requests
`ForWord` with `wantCorrections` (`requestConfirmedWord`). `handleConfirmedResult`
validates token, word, caret and boundary; an unknown result with a non-empty menu
sets `confirmedWord`, `word.setConfirmedUnknownWord` and `menuOpenRequested` (a
single-use flag that `showStrip` consumes after `setSuggestionStrip` to open the menu);
a known result or empty menu removes the mark without opening; a stale result is
discarded with `RESULT stale`. `isCurrentMenuItem` accepts rows of the marked
confirmed word; `tapWordMenuItem` rejects `ADD_WORD`/`DISMISS` in the session (the
service handles `Anadir` with `addWordToDictionary` + `rewriteConfirmedWordPlain`,
which rewrites the word in plain, and `Desistir` only closes the menu); a
`C`/`S`/`P` candidate replaces the confirmed word in plain text (verified `Replace`
`applyChip`) and forgets the mark; `Desistir` keeps text and red. Limitations: the
host must preserve spans in `commitText(CharSequence)` (if it discards them there is no
red); the tap only arrives via `onUpdateSelection` with a new selection different
from the current one (a host that does not notify taps or a tap at the exact
current caret position does not open the menu) and tapping inside the word moves
the cursor to the end; real Android spans, service wiring and real tap
notifications are not covered by JVM tests.

Two-edit corrections and marked-word continuation: the app's edit budget is
adaptive (`BloodEngine.kt:837,845-851`, `maxEditsForWord`, used at
`BloodEngine.kt:660`): 4+ scalars (code points) request 2 edits and fewer than 4
request 1; the core bounds the request by the pack `max_edits_cap`
(`PACK_FORMAT.md:84`) and caps edits at 2 (`teclado_blood_core/src/engine.blood:2165-2176`).
The core contract (`teclado_blood_core/src/engine.blood:2165-2176,2269-2277`,
`PACK_FORMAT.md:298-300,374`) runs the legacy `C` path only for 4+ scalars and
applies `cap = min(max_edits, max_edits_cap, 2)` to every 4+ scalar word, so all
4+ scalar words can now receive up to 2-edit `C` chips; the core's `auto` flag
(`teclado_blood_core/src/engine.blood:3492-3528`, `PACK_FORMAT.md:318`) is true
only for the top `C` and requires `dist <= 1 && rank_cost <= 1`, so 2-edit
candidates arrive with `auto=false`. The app trusts that wire flag:
`SuggestionPolicy.kt:570,581` keeps chip `auto = item.auto && item == topCorrection`
and `shouldApplyCorrection` (`SuggestionPolicy.kt:603-616`) requires `auto` (and
`MIN_AUTOCORRECT_LENGTH = 4`), so `auto=false` candidates, including the 2-edit
4+ scalar chips, are chip-only and change text on tap; the `auto=true` distance
<=1 guarantee is the core's, not checked by the app. While a letter continues the
marked word, the red underline of the live composition covers the marked word and
its continuation (`EditorSession.kt:476-480,790`: `shouldUnderlineComposition`
accepts `text.startsWith(state.word)`); committing at a boundary or with Enter
while the request for the new composition is still in flight still marks and sends
spans for the whole confirmed word (`EditorSession.kt:2296-2305,2772-2808`: spans
on the word only with a plain boundary in `commitBoundary`, whole pending word in
`enterCommitText`), and a successful commit records it in the FIFO
`markedUnknownWords` memory (`MARKED_UNKNOWN_WORD_LIMIT = 64`,
`EditorSession.kt:29,521-528`) with the same gating (password/restricted/
`noSuggestions`/`noPersonalizedLearning`/suggestions off never mark, underline or
send spans). The host-spans limitation described above applies.

Neighbor keys around space (`EditorSessionTest.kt` neighbor-key cases; the app
side, while the ES pack truth `holas` known / `holam` unknown lives in the core): after a
prediction chip (`Insert`/`Replace`) that leaves a trailing space, a direct letter
keeps that space and starts a new composing word (`Hola2 x`, request
`ForWord(word=x, wantCorrections=false, prev=Hola, prev2=)`, composing text `x`),
whereas a closing sign still attaches to the chip word and ignores the autocorrect
setting (`Hola2,`/`Hola2.`; a second closing sign stays attached, a different one
appends). A manual unknown word confirmed with `,`/`.` applies the cached
`auto=true` correction only when autocorrect is enabled (`perrro,` ->
`perro,`/`perro.` as a plain string, no mark, state cleared); with autocorrect off
it commits the raw word with spans over the word only and a plain boundary
(`StyledComposition("perrro,", true, 6)`), records the raw word in
`markedUnknownWords` and clears chips/unknown/menu. A known word with `,`/`.`
stays plain (`hola,`/`hola.`) with no mark or underline. `hola` + `s` (known
`holas`) shows no chip, unknown word or underline, and its boundary is plain;
`hola` + other letters with an unknown complete result shows `[ADD_WORD word]`
plus the unknown menu `[ADD_WORD, DISMISS]`, underlines the composition and marks
`word,`/`word.` on boundary with spans over the word only, independent of the
autocorrect setting (no auto correction is offered). An incomplete unknown result
(`complete=false`) offers `[ADD_WORD word]` with no unknown word, menu or
underline, and its boundary is plain and unmarked. A marked unknown continuation
keeps its underline until the next result (`known=true` clears the mark and sends
plain composing text); `resetField` and a covering selection clear the mark.
Gating stays as above: password/restricted/`noSuggestions`/suggestions off send
no request and never mark or underline; `noPersonalizedLearning` and add-word-off
still request and show correction chips but never mark or underline.

Contextual correction of short words: `suggest_ex_ctx` returns `C` chips for
unknown 2-3 scalar words at 1 edit from a lexicon word
when there is `prev1` (bigram) or `prev2`+`prev1` (trigrams), ranked by
context weight and lexicon frequency, with a 1.5 margin over the second candidate (if not,
nothing); `auto=false` always, so they only change the text when tapping the chip.
Examples: `Hola que tsl` -> `tal` (`Tsl` -> `Tal`), `qe` after `por` -> `que`, `mu`
after `es` -> `muy`, `boy` after `me` -> `voy`; the real exception is `boy` after
`yo`: `C=[soy, voy]` because the corpus weighs `yo soy` (414) more than `yo voy` (62).
Without context (bare `tsl` or `tsl zzz`) there is no `C`; known words do not
receive `C`; legacy `suggest_ex` does not change. The app requests corrections from 2
scalars (`SuggestionPolicy.MIN_CORRECTION_SCALARS = 2`) and
`shouldApplyCorrection` keeps `MIN_AUTOCORRECT_LENGTH = 4`, so a short word
shows a chip but is never autocorrected at a boundary. `Hola que tsl` with the
engine returns chips `tal` (center) + `+ Añadir «tsl»` (right) if the engine does not
know `tsl` and a slot is free; tapping `tal` leaves `Hola que tal ` with the cursor at
the end.

Pure-extension `C` (`SuggestionPolicy.isPurePrefixExtension`: `candidate.length >
word.length && candidate.startsWith(word, ignoreCase = true)`, with no internal edit)
is shifted out if there is at least one `P` strictly longer than that
correction (`isShadowedExtension`: `p.length > candidate.length &&
p.startsWith(word, ignoreCase = true)`): `isAllowedCorrection` excludes it, so it is not
offered as a `C` chip either in the strip or in the modal menu and `effectiveCorrection`
does not cache it as a boundary autocorrection; long `P`s occupy the slots. Without
a longer `P` the behavior is kept (`transcripcione` ->
`transcripciones`); corrections with an internal edit (`perrro` -> `perro`)
are still shown and autocorrected.

`S` includes the exact splits and the core's 1-typo tolerant fallback, which
only runs if the exact pass yields no split: 2 pieces, 1 total edit (insertion,
deletion, substitution or adjacent transposition) in one piece and the other exact;
word of 5..16 scalars, approximate piece >=3 and lengths 2..16,
`SPLIT_EDIT_PENALTY=8.0`, same frequency/bigram/cost rules (cap 45,
margin 2), lexicon surfaces and case pattern, `auto=false` and never
returns the typed word; known words, `Mixed`, digits, symbols and exact
splits do not pass. Examples: `Holanque`->`Hola que`, `holanque`->`hola que`,
`HOLANQUE`->`HOLA QUE`, `holque`/`holsque`/`holaquw`/`holaqeu`->`hola que`;
negatives `holaqu`, `holaq`, `HolaNque`, `holanque1`. The split never autocorrects:
it only changes the text when tapping the `S` chip.

Next-word on demand (`SuggestionPolicy.plan`, `WordSession`, `EditorSession`):
`ForNextWord(prev, current)` is only requested with no composition or word in progress and with
`lastWord` at a boundary, suggestions enabled, `!flags.noSuggestions` and
`flags.editable` (`EditorFlags.editable` = `(inputType and TYPE_MASK_CLASS) != 0`; `TYPE_NULL`
or class 0 is not editable and receives no suggestions or requests;
`fromImeOptions` uses `TYPE_CLASS_TEXT`); in any other case the request is `None`. Each request
opens a generation token (`WordSession.currentToken`): a callback with
`token != currentToken` does not paint chips or refresh the strip (in the trace it stays as
`stale` if its pending request survived). `WordSession` retains the last non-empty
strip by exact key `ForNextWord(prev, current)` in
`retainedNextWord`: an empty `complete` result from the same context keeps the
previous chips and `complete=false` clears them; it is discarded on any letter, deletion,
boundary, field, selection, settings or pack transition
(`clearNextWordRetention`, also in `invalidateRequestCache`) and in `requestFor`
when the new request does not match; the `autocorrectEnabled` and
`suggestionsEnabled` setters also clear the retention. Modes are not mixed:
`sanitizeStripChips` discards `NEXT_WORD` if there are correction/split/prefix chips
(see above).

Cursor, selection and safe editing (`EditorSession.kt`, pure logic over the `Editor`
and `SuggestionEngine` interfaces, covered in `EditorSessionTest.kt` and
`SentenceTypingTest.kt`): a selection clears chips and composition and a stale chip
tap does not mutate text; `Replace` validates the actual previous word and does not
replace with selection, `selectedText() == null` or mid-word; cursor/DPAD movement
syncs the real selection, suppresses chips mid-word, avoids
double space before space/punctuation, does not replace words longer than 32
scalars, tolerates callback reentrancy and `deleteSurroundingText=false`,
deduplicates requests by position (identical occurrences) and syncs the
composition with `expectedCursor`; a late result after changing the selection is
discarded. `onUpdateSelection` tolerates late callbacks, stale offsets or wider
`candidates` regions: if the strict check fails,
`CompositionSync.reconcileSelection` keeps the composition only when
`textBeforeCursor(composition.length) == composition` and the host's real selection is
collapsed at the end or inside the composition (without a host selection, text wins if the callback arrives collapsed; a range in the callback resets);
it only resets when the real text or position indicate a real change (range, cursor
outside the word, different text) and emits `HOST reset_composition` when closing a
residual host region.

`PREFIX` chip and verified composition (`SuggestionPolicy.buildWordChips`,
`SuggestionPolicy.ChipCommit.decide`, `EditorSession.tapChip`,
`TecladoBloodService`): `buildWordChips` never emits a `PREFIX` chip equal to the
typed word (the engine may repeat the exact word in `P`; it is always
discarded, as in `buildWordMenu`). With verified active composition the chip
decides `Insert` (also `PREFIX`) as in 0.1.29, except a `PREFIX` equal to the
typed word (`chip.text == request.word`), which decides `Ignore` without deleting or
writing; the rest of `PREFIX` predictions (including accents or typos that do not
strictly extend the word) keep inserting, and `NEXT_WORD` without
composition keeps `Insert`. A `PREFIX` without active composition over a
confirmed word (`ForWord` not `None`, `cursorAtWordEnd`,
`previousTextMatches != false`, chip extension case-insensitive longer than the
word and `codePointCount <= 32` scalars) decides `Replace` (deletes the word and
writes the chip with `commitTextAtCursor`) or `Ignore`, never `Insert`; the rest of
cases without active composition are ignored. The `PREFIX` chip identical to the written
word that reinserted the same word plus a space when pressed with active
composition was fixed in 0.1.30-blood. Before applying a chip the local composition only counts if
`editor.textBeforeCursor(composition.length) == composition`; if it does not match it is
cleared (`resetComposition` + `finishComposingText` + resync) and the chip is decided as
over a confirmed word. With a `Replace`/`Insert` decision the chip is applied in a verified
way: first it closes the host composition (`finishComposingText`; if it fails or
the text before the cursor cannot be read, nothing is written and the `hostCompositionUncertain` protection is kept
until an authoritative callback or until a later write delimits the region with an accepted `setComposingRegion`),
then it deletes with `deleteSurroundingText` only if the real text ends in the word/composition,
checks how much the host deleted (`extractedSelection` or inference from the prefix of the
captured text) and restores what was lost if it deleted too little or too much; on committing
it verifies that the real text before the cursor is the expected prefix plus the chip and, if
the host kept a wider region and replaced prior text, removes what was inserted and
restores the captured window before aborting. If `commitText` fails, `Replace`
restores the original word and `Insert` the deleted composition; an ignored chip emits
`HOST chip_apply` with `decision: Ignore` and `delete_count: 0`. With empty local
composition `tapChip` closes a residual host composition with `finishComposingText`
before `Replace`/`Insert`, `commitBoundary` closes it after a correct `commitText`
and `onUpdateSelection` with a non-empty `candidates` region closes it. `deleteBackward`
is not optimistic: if `setComposingText(remaining)` returns `false` it does not advance
composition or cursor, resyncs and, if the real text no longer contains the local
composition, clears it with `resetComposition` + `finishComposingText`. `commitLetter` with
empty composition and no selection at the end of a real word (`textAfterCursor(1)`
does not continue the word, no split surrogates and <= 32 scalars) re-adopts the whole word
with `setComposingRegion(cursor - word.length, cursor)` +
`WordSession.readopt(word, letter)` + `setComposingText(palabra + letra)` so the
engine receives `ForWord` for the whole word; if the host does not support
`setComposingRegion` (returns `false`) it falls back to the previous behavior (composition
with the letter only); if it returns `true` but ignores the region and duplicates the insertion,
it removes it and returns to the letter-only path when it can close and clean up (if not,
it writes nothing more), and if `setComposingText` fails after marking the region it closes with
`finishComposingText`, clears the local composition and recalculates suggestions over the
confirmed text. `FieldStartTracker` avoids resetting composition/state in
`beginField` when `onStartInput`/`onStartInputView` arrive with `restarting=true` and
the same active connection; `endField` clears it. The service's direct writes
(`noSuggestions` or suggestions off) go through `prepareHostForDirectWrite` and are
skipped if the host does not remain in a safe state.

Read cost and bounded selection (`EditorSession`, `TecladoBloodService`):
`extractedSelection` requests a bounded `ExtractedTextRequest` (`flags = 0`,
`EXTRACTED_TEXT_HINT_MAX_CHARS = 4096`, `EXTRACTED_TEXT_HINT_MAX_LINES = 1`) and only
consumes the offsets (`extractedSelectionOffsets`: `startOffset + selectionStart/End`;
if the host ignores the hints, the offsets are still correct); it never does
1 M reads or uses the extracted text. Context reads are bounded to
`HOST_TEXT_LIMIT = 4096`; with a null `ExtractedText` the selection falls back to `-1..-1`
(no known selection) and in long fields chips are verified by bounded suffix;
with a truncated window without a real caret it is not restored blindly and the operation is aborted.
Each action reuses a single pair of `textBeforeCursor`/
`textAfterCursor` reads cached by selection (invalidated on writes; reused
on the next confirmed action) that feeds at once the trace snapshot, the
composition and the request; with traces active no extra IPC is done compared
to traces off (the text snapshot is derived from the reads already done).
`onUpdateSelection` has a fast path without reads or requests when the callback is
the ack of the last own write or a duplicate of the current state (avoids
auto-capitalization and derived work on every ack).

The currency key is a single key at the end of row 1 of page 1 (id
`sym_currency`, index 9): its label and what it inserts when pressed is the default
currency (`€` EUR by default, `$` USD, `£` GBP, `¥` JPY). It is painted as its own
gold key in both themes (`CURRENCY_FILL #FFD166`, border `#FFF1C1`,
text `#0A0A0A`, pressed `#E0A82E`; `BloodTheme.CURRENCY_*` and
`KeyboardPalette.currency*`, solid background without Blood gradient, no Classic override or
red reveal). When long-pressing it opens a popup with the active one first and the
rest of the currencies in `Currency.entries` order (`KeyboardModel.currencyKey`), and
releasing an alternative inserts it without
changing the default; releasing without sliding inserts the default; the popup
fits in 320dp even with the key on the right edge. Page 2 no longer has `$`, `£`
or `¥`.
`Currency` (`symbol`, `storageValue`) and its default value live in
`KeyboardSettings`; a missing or unknown value falls back to `€`. In Settings ->
TECLADO (autocorrection, suggestions, language key and currency, in that order), at the
end of the card there is a «Moneda» row with the current value and a chevron that opens a
themed single-choice dialog with the 4 currencies (`settings_currency_*`)
that persists in `bloodboard_settings` (key `currency`, values
`eur`/`usd`/`gbp`/`jpy`) and updates the keyboard live without recreating the Activity; the
controls are disabled while there are operations or a theme change. Theme, accent
color, letter color and key shape live in the APARIENCIA section (see
below).

Installed multi-dictionary (`PackSelection`, `SettingsPackRows`,
`InstalledKnownWords`). `KeyboardSettings` adds `enabledPackIds` (key
`enabled_packs`, CSV like `es,en` in `bloodboard_settings`) and keeps `activePack`
(`active_pack`); `KeyboardPreferences` serializes/parses the CSV. `PackSelection`
(pure logic) keeps the invariants: enabled packs are a subset of
installed ones, the active one is always effectively enabled and with at least one
installed pack there are never zero enabled. Without an explicit `enabled_packs`
(prior installation) only the resolved active is enabled (`effectiveEnabled`); `resolveActive`
picks the requested active if it is enabled, otherwise the first enabled, otherwise the
requested one if it is installed, otherwise the default ES pack
(`PackStore.DEFAULT_PACK_ID`) and otherwise the first installed. `order` puts catalog
ones first and then unknown ids in alphabetical order. Importing a pack
enables it and keeps the previous active (it only becomes active if there was no valid
active); enabling materializes the effective set; disabling the last
enabled one is rejected (`settings_pack_last_enabled`) and in the row its switch
is left disabled; disabling the active moves the active to the next
enabled in catalog order with wraparound; deleting the active moves to the first
enabled in catalog order; deleting the last enabled leaves the first installed
enabled. Only the active pack loads engine, predictions,
suggestions, `next_words`, learning and personalization
(`filesDir/teclado_blood/user/<packId>/`). `InstalledKnownWords` is a pure index
over `rules.json` and `lexicon.txt` of all installed packs (tolerates
corrupted packs separately) that reproduces the core's `is_known` predicate; the service
prepares it in `blood-start` together with the pack and rebuilds it only when
`installedPacksDigest` changes (id, version, size and manifest mtime of each pack in
catalog order), even if the active pack does not change. `BloodEngine.setExtraKnownWords`
applies it to requests and `isKnown` (clears the cache): a word known
only by another pack counts as known (`known=true`, no corrections or splits) and
`BloodEngine.isKnown` treats it as known, so the unknown-word red, its
menu, `+ Añadir`, promotion and the known-word query look at all installed
packs, not only the active; if installed packs change without changing the
active, the service replaces the index in place without restarting engine or pack. The
space long press (`BloodKeyboardView.onSpaceLongPress`, threshold
`SPACE_LONG_PRESS_MS`; `KeyboardModel.longPressAction` maps space and
`SWITCH_LANGUAGE` to `LongPressAction.SWITCH_IME`) reaches
`TecladoBloodService.onSpaceLongPress` -> `spaceLongPress(enabledCount,
hasOtherIme)` and, with more than one enabled pack, opens the modal picker
`SpacePicker` drawn in the head-room of the IME window (`WordMenu` pattern, no `Dialog`):
one row per enabled pack in catalog order with its visible
name and a mark on the active (`PackSelection.resolveActive`), plus the
`Cambiar de teclado` row (`space_picker_switch_ime`) only with another enabled IME
(`hasOtherIme` = `InputMethodManager.enabledInputMethodList.size > 1`; without it,
`SpaceLongPress.PACK_PICKER`). Tapping a pack closes the picker and, if it was not the
active one, activates it through the same path as `onSwitchLanguage` (persists
`activePack`, reloads engine and layout); tapping `Cambiar de teclado` closes and calls
`showInputMethodPicker()`; tapping outside or gesture cancellation closes without changing
anything or inserting a space, and the long press does not insert a space when firing or
when releasing; the back key is handled by the system (hides the keyboard, with the picker
open included) and does not change language or text either. With
<=1 enabled and another IME (`SpaceLongPress.IME_PICKER`) it calls
`showInputMethodPicker()` directly; without another IME (`SpaceLongPress.NONE`) it does
nothing. The visible language key (`languageKey`) on tap still switches to the
next enabled one (`onSwitchLanguage`); its long press
(`onLanguageKeyLongPress` -> `languageKeyLongPress(hasOtherIme)`) opens the IME picker
if there is another IME and is a no-op otherwise, and on release it does not execute the tap. The
picker is pure logic (`SpacePicker`/`SpacePickerGeometry`/`SpacePickerInteraction`)
and on open or close it notifies `onModalOverlayVisibilityChanged` to recalculate the
insets (`modalOverlayOpen`). `refreshSettings` reacts to changes of `activePack`
or `enabledPackIds` and `refreshPackIfChanged` re-prepares the pack.

Settings uses the «Panel Blood C» design (`BloodSettingsActivity` with platform
views, no XML layouts or `-night` resources; color tokens in
`SettingsTokens` for Blood and Classic with their WCAG contrast pairs, and
icons/segments/background in `SettingsPanelViews`). The root screen has a top bar
`AJUSTES` (`settings_heading`, single line) with the app version on the right
(`settings_top_version` formatted with `appVersion()`, visible `v0.2.2-blood`;
`BloodSettingsActivity.kt:325-333`), without a share button (the button labeled
«Compartir diagnostico y trazas» lives only in the `Diagnostics` child screen),
a hero `EN USO` with the active pack name, two-letter code
(`SettingsPackRows.codeFor`) and `%d diccionario(s) · Tema <Tema>`
(`SettingsPackRows.hero`/`meta`), and the TECLADO, DICCIONARIOS,
APARIENCIA, APRENDIZAJE Y PALABRAS and SISTEMA sections in that order, with a status view and
`BLOODBOARD · PRIMIGENUM` footer (`settings_footer`). Between the hero and
TECLADO there is a «CAMPO DE PRUEBAS» card (`settings_section_test`,
`settings_test_hint`, `addTestFieldSection()`) with a programmatic single-line
`EditText` (`InputType.TYPE_CLASS_TEXT` without `NO_SUGGESTIONS`, so the strip
offers chips) that is the in-Settings target for manual keyboard tests; it keeps
the typed text across `renderScreen()` rebuilds (`testInputText` + `TextWatcher`,
typing never calls `requestRefresh()`), raises the IME on focus/click
(`showSoftInput(SHOW_IMPLICIT)` after `post`), and `BloodSettingsActivity` declares
`windowSoftInputMode="adjustResize"` with the scroll insets listener including
`WindowInsets.Type.ime()` so the field stays reachable above the keyboard. Child screens live in the
same Activity with a back header (`settings_back`): dictionary detail
(`SettingsScreen.PackDetail`: header with status, Id/Version/Tamano/Licencia/
Origen/Atribucion/Estado rows, Habilitar switch, «Usar ahora» if applicable, Abrir web,
Pagina and Borrar diccionario with confirmation), Mi diccionario (`Lexicon`), Palabras
aprendidas (`LearningWords`), Diagnostico y trazas (`Diagnostics`) and Creditos y
licencias (`Credits`: version, attribution, privacy and Licencias button). TECLADO:
switches Aplicar correccion automatica, Sugerencias and Tecla de idioma, and Moneda
row with single-choice dialog. DICCIONARIOS: rows of installed packs in
catalog order with a two-letter badge, En uso/Habilitado/Deshabilitado status
(`SettingsPackStatus`), switch (`settings_pack_switch`; disabled if it is the
last enabled), «Usar ahora» button on enabled non-active packs, chevron to
detail, Importar diccionario button (`settings_import_dictionary`, SAF 4101) and note
`settings_dictionary_note` («La pulsación larga del espacio elige diccionario (o
cambia de teclado si hay otro método de entrada habilitado). El rojo de palabra
desconocida consulta todos los instalados.»); with no installed packs it shows
`settings_no_pack`.
APARIENCIA: Tema (Blood | Clasico, segment), Forma de teclas (Gota | Cuadrado |
Redondo, shared segment) and Color de acento and Color de la letra rows (sample,
hex or «Por defecto», chevron; they open their wheel dialog). APRENDIZAJE Y PALABRAS:
Mi diccionario row with own-word count (`settings_lexicon_count_*`),
Aprendizaje local row with count (`settings_learning_count_*`; without an active pack
`Sin diccionario activo`) and «Aprender de como escribes» switch
(`learning_enabled`), and Palabras aprendidas row; Mi diccionario and Palabras
aprendidas open their child screen and Aprendizaje local is a row with count and
switch.
SISTEMA: Diagnostico y trazas and Creditos y licencias rows. `SettingsPackRows`
also resolves «Usar ahora» (`afterUseNow`: promotes an enabled one to active and
materializes the effective set) and singular/plural texts (`meta`, `counter`).

User dictionary and local learning per active pack. With `Sugerencias`
active, without `noSuggestions`/`noPersonalizedLearning`, engine `READY` and active pack,
when typing a valid token of >=2 scalars that the engine does not know the strip
adds at the end `+ Añadir «palabra»` only if a slot is free (0-2 engine chips, up to
3): engine chips (`C` > `S` > `P`, split with a reserved slot) are never
shifted, 3 engine chips leave no slot for `+ Añadir`, a `P` prefix no longer
suppresses it and `Hola que` + `+ Añadir «Holanque»` can be seen at the same time (split
in the center, ADD on the right). Without an active pack no `+ Añadir` is created (no dead chip
and the `NO_DICTIONARY` notice is shown); with an active pack and engine not `READY`
there are neither chips nor notice (empty strip). Tapping it only adds the
word to the user dictionary (does not mutate text, cursor or composition), which becomes
known to the engine (`is_known` case/accent folded, no `C`/`S`/autocorrection,
offered as a `P` prefix, in the `next_words` pool and direct in
`predict_folded_ctx`; the core assigns it increasing weight by insertion order in
`user_add` and exempts it from `exact_priority`). The app interprets `user_add` as
tri-state (`AddWordResult`: 1 adds, 0 no-op if the pack or a folded user word
already knows it, -1 rejects); the service saves `lexicon.txt` instantly and,
if the engine returns 0/-1, restores the exact previous bytes
(`UserLexiconStore.snapshotFile`/`restoreFile`, including the absence of the file),
leaves the word out of the lexicon (unless the reversion fails, reason 6) and does not
count it as added; the user notice
is a `applicationContext` `Toast` (no new permissions) with the `add_word_*` texts
via `AddWordFeedback` (Settings has no manual word addition;
`UserDataManager.addLexiconWord` accepts an `AddWordResult?` validator and, without it,
saves the word as `PENDING_VALIDATION`); `ADD_WORD_FAILED` carries in `value`
the reason (`ADD_WORD_REASON_*`: 1 no changes, 2 save failure
`ADD_WORD_REASON_SAVE_FAILED`, 3 promotion failure `ADD_WORD_REASON_PROMOTION_FAILED`,
4 engine rejection, 5 no-op, 6 failed reversion) and `replayPersonal` counts
added/no-op/rejected in
`REPLAY_PERSONAL`/`REPLAY_PERSONAL_REJECTED` and `BloodEngine.lastReplayStats`.
Learning records
pairs/trigrams of confirmed words (delta 1) and reinforces tapped predictions
(delta 4) with `prev1`/`prev2`; it only learns words of Unicode letters from 1 to 32
scalars (`LearningStore.isLearnableWord`), reinforces `next_words`,
contextual `P` and contextual ranking; automatic promotion to the dictionary
follows the rules below (N=3 confirmations of new words), respects the
`learning_enabled` switch (default on), `Sugerencias`, flags and restricted fields (see Privacy), and does not learn on selection, deletions, cursor or
suggestions off; 750 ms debounce with flush on field/pack change and on
`onDestroy`, always on an ordered background executor (`blood-learning`, one thread;
`onDestroy` does not block the main thread: it enqueues the pending flush and
shutdown lets already queued tasks finish). The stored `count` is the weight in `lastSeenEpochDay` and decay
is derived on read/record/rank/replay with
`effectiveCount(count, lastSeen, today)` (fixed half-life `HALF_LIFE_DAYS=30`:
`count ushr (dias/30)`, partial blocks and future days do not decay, >=31 blocks -> 0);
`record` decays the existing row to the current day before adding and stamps
`lastSeen=today`; `merge` of duplicates decays both to the maximum of their
`lastSeen` before adding and stamps that day;
without double decay on reopen. `save(..., nowEpochDay)` compacts (expired >90
days, `effectiveCount <= 0`, cap 4000, selection by `effectiveCount desc,
lastSeen desc, clave asc`; the file is written in key order (`outputOrder`);
without `now` it only normalizes for export/roundtrip; if the formatted content is
byte-identical to the current one it does not rewrite and returns `true`);
`entriesForReplay` delivers effective `count` 1..1_000_000 to `replayPersonal`. After an applied chip
(`Replace`/`Insert`), if the first thing is `BACKSPACE` with the inserted text just
before the cursor, `LearningUndo.decide` returns the reinforcements,
`LearningStore.penalize` subtracts 4 from the weight decayed to today (floor 0 removes the row and
prunes) and the service reapplies personalization; any other signal disarms the undo.
Data live only in `filesDir/teclado_blood/user/<packId>/` (no network, no
Android dictionary, `WRITE_USER_DICTIONARY` forbidden): `lexicon.txt`
(`blood-lexicon-v1`, 2000 words, 32 scalars/128 B; folded dedupe
`UserLexiconStore.foldKey`: lowercase and without ES accents `áéíóúü`, keeping `ñ`
distinct from `n` like the core's `fold`, applied in `normalize`/`withWord`/
`withoutWord`/`containsWord`, addition and import prechecks; `cafe` and `café` do not
coexist and a folded duplicate counts `ALREADY_USER` without writing); `learning.tsv`
(`blood-learning-v2`, `prev2\tprev1\tnext\tcount\tlastSeenEpochDay`, 4000 rows,
count <= 1_000_000, 90-day expiry without use, utility pruning; file bound
`MAX_FILE_BYTES = 18 + 4000*(3*128+2+7+1+19+1)` = 1 656 018 B; the parser accepts v1
and dates it with the current day; the writer emits v2); `learning_blocklist.txt`
(`blood-learning-blocklist-v1`, lowercase, max 2000 FIFO, not exported);
`learning_promotions.tsv` (`blood-promotion-v1`, rows
`word\tcount\tlastSeenEpochDay\tstate`, max 4000 rows, count <= 1 000 000, bound
`MAX_FILE_BYTES = 19 + 4000*159` = 636 019 B, not exported). Atomic
write `.tmp`+`fsync`+rename; lexicon operations do not touch `learning.tsv` or
`learning_blocklist.txt`, but `learning_promotions.tsv` is shared metadata that
is updated when deleting/clearing lexicon, importing lexicon and in reconciliation;
learning operations may touch `c` rows (or keep lexicon, `a` and `r`
in `clearLearning`) in addition to their own files. `UserDataManager`
hides in the snapshot expired, blocked and those decayed to 0 (`effectiveCount <= 0`,
same as `load` with day); `Borrar` on a learned word adds it
to the blacklist and removes its rows (it is not learned again); `Borrar todo` clears
rows and blacklist. Each operation emits
`Intent(TecladoBloodService.ACTION_USER_DATA_CHANGED).setPackage(packageName)` in
try/catch and the service (`RECEIVER_NOT_EXPORTED` on API 33+) reloads, clears cache
and reapplies (`replayPersonal`).

Concurrency with Settings (`LearningFileGate`, `LearningPersistence`): all I/O of
`learning.tsv` and `learning_blocklist.txt` (`LearningStore`/`LearningBlocklistStore`,
export/import reads/writes and `deleteLearningWord`/`clearLearning`/
`snapshot` of `UserDataManager`) goes through the reentrant lock of `LearningFileGate`;
external Settings writes increment an external epoch (`markExternalChangeLocked`)
under the same lock. `LearningPersistence` holds `stateGateEpoch` and `generation`: the
saves are captured on main in order and run FIFO on `blood-learning`, under the
gate lock, only if `generation` and epoch are still current (if not, the snapshot is
discarded without writing and without clearing `dirty`); an in-flight save finishes before an
external clear/import/delete and stale saves/reloads do not resurrect deleted rows.
The flush of another pack A->B still completes. `reload` reads under lock and
captures the epoch in the same critical section; on main it discards the result if the
epoch changed.

Automatic promotion to the dictionary (`LearningPromotionStore`, pure logic,
`PromotionQueue`). A new word (not in `lexicon.txt`, unknown in all
installed packs via `BloodEngine.isKnown` (includes `extraKnownWords`) — bounded synchronous query that runs on the
`blood-engine` thread with timeout `IS_KNOWN_TIMEOUT_MS=500` and conservative `false`;
the service only invokes it from its promotion thread —, not
blocked, only Unicode letters with 2..32 scalars and
`UserLexiconStore.isValidWord`) adds one confirmation for each boundary commit
(`onCommitText` with non-empty `outcome.word` and `!outcome.hadSelection`) or Enter
(`onEditorAction` with non-empty `pendingWord` and no selection) that already passes the
learning gate (`previousWords != null`, `canLearn`, engine `READY`, active pack,
`learning_enabled`); it counts once per word even if there is bigram and trigram, and
never counts chips, `+ Añadir`, undo/backspace, selection, private or
restricted fields, `noSuggestions`, suggestions off or learning off. `confirm` saves
`c` with count 1..3 keeping the first confirmed spelling (casefold dedupe
`Locale.ROOT`); on reaching 3 it promotes to `a` adding at the end of the lexicon with the
confirmed spelling if there is room (<2000). With the lexicon full it only evicts `a` rows
whose word is in the lexicon, the one with lowest `(count asc, lastSeenEpochDay asc,
palabra plegada asc)`, and removes that word from the lexicon and its `a` row; if there is no
evictable `a` row it keeps `c` with count 3 without touching the lexicon (`LIMIT`). It never
evicts manual words (without an `a` row) or `r` rows. Later confirmations
of an `a` word increment count (cap 1 000 000) and stamp `lastSeen`; a
manual word without a row is a no-op; `c`/`r` rows of a word already in the lexicon are
removed (it becomes manual); `r` and `knownInPack` are no-ops. If saving the
lexicon fails there is no change; if promotions fail after saving the lexicon the
lexicon is reverted and, if the reversion also fails, `USER_DATA_SAVE_FAILED` is emitted (value 1,
detail 3) and the service reloads personalization; if the lexicon changes the service
calls `applyPersonalData()` without restarting the engine. Confirmation does not run on the
main thread: `confirmPromotion` captures pack, word and day at the boundary/Enter and
enqueues on `PromotionQueue` (single background thread `promotion-worker`, FIFO order);
`isKnown` and `LearningPromotionStore.confirm` (with `fsync`) run there, and the
diagnostics and the `applyPersonalData()` when the lexicon changes are published to the main
thread; the UI thread never waits for `isKnown` or I/O, queued confirmations
are not lost (shutdown lets already queued ones finish) and a failure only emits diag.
`save` is atomic, skips
rewriting if the formatted bytes are identical, expires `c` candidates with
`today - lastSeen > 90` days (never `a`/`r`) and prunes above 4000 rows only
unprotected rows (never `a` with word in the lexicon) by `(count asc,
lastSeenEpochDay asc, palabra plegada asc)`; the file is sorted by folded word
ascending and the parser requires the `blood-promotion-v1` header, tolerating invalid
lines. `deleteLexiconWord` marks the deleted word as `r` (count 0,
`lastSeen=today`, deleted spelling) removing `c`/`a`, only if it existed and was deleted
(otherwise no-op without creating `r`; diag detail 1 lexicon / 2 promotions); `clearLexicon`
empties lexicon and promotions (learning and blacklist intact); `deleteLearningWord`
removes only the `c` row of that word in addition to blocking it (does not touch lexicon or
`a`/`r`; detail 3 on failure); `clearLearning` clears learning, blacklist and `c`
rows, keeping lexicon, `a` (still evictable) and `r` (still rejected;
detail 3 on failure); `handleAddWordChip` removes any `c`/`a`/`r` row of the
word with `LearningPromotionStore.removeWord` so it stays manual and is never
evicted. `LearningPromotionStore.reconcile`/`reconcileWithLexicon` (the latter only
after importing lexicon) removes `c`/`r` rows of words present in the lexicon and
orphan `a` rows. Promotion failures
while typing only emit existing diag and never break writing.

Export/Import user data via SAF without permissions (`ACTION_CREATE_DOCUMENT`/
`ACTION_OPEN_DOCUMENT`, request codes 4102-4105; 4101 is still import pack).
Export shows a plain-text unencrypted notice (the location may be a cloud)
and writes directly to the chosen SAF URI (`writeExportFile`), without counts; Import
shows a confirmation with counts and writes atomically locally only after confirming
(`applyImport`). `UserDataTransfer` (pure logic): lexicon `blood-lexicon-v1` (merge with folded key `foldKey` keeping the
existing spelling, counts added/existing/invalid/resultWords/totalRead, rejects
result >2000 without changes); when importing in Settings `UserDataManager.importLexicon`
validates each word with `addLexiconWord` and its optional validator (without engine linked
in Settings they stay `PENDING_VALIDATION` and are persisted as before; `NOOP` counts as already
existing and `REJECTED`/`FULL`/`INVALID` are not persisted) and the summary shows
added, already existing, invalid, pending and total read; learning v2 or v1->v2
(merge decays each duplicate to the most recent day
before adding with cap 1 000 000 and keeps max lastSeen, prunes 4000,
filter/expiry/effective weight/blacklist, max 4 MiB and 20 000 lines, strict UTF-8).
The exported lexicon carries no metadata and export does not include
promotions or candidates; importing lexicon reconciles promotions (imported
words become manual and `c`/`r` of lexicon words and
orphan `a` rows are removed). Settings: the APRENDIZAJE Y PALABRAS section has the Mi
diccionario row (own-word count), the Aprendizaje local row (learned-word count
and persistent «Aprender de cómo escribes» switch,
`learning_enabled`, default on, outside `KeyboardSettings` like
`diag_traces_enabled`; it turns off learning and personalization live without deleting data
and on reactivating it reapplies/replays) and the Palabras aprendidas row; Mi diccionario and
Palabras aprendidas open child screens (`Lexicon`/`LearningWords`); Aprendizaje
local only hosts the switch. Mi diccionario (`Lexicon`) shows summary, Exportar/Importar,
list with `Borrar` per word and `Borrar todo` with confirmation; Palabras aprendidas
(`LearningWords`) shows summary, statistics (`%1$d palabras · %2$d contextos ·
%3$d máximo · se limpian solas tras 90 días sin uso`), Exportar/Importar, list with
`Borrar` per word and `Borrar todo`; without an active pack both show the
`settings_user_data_no_pack` notice. With an active pack Exportar and Importar are always
visible and `Borrar todo` appears if there are words or rows; the
«Mostrar palabras aprendidas» switch no longer exists (the list is always visible); buttons
per word with `trackBusy`.

APARIENCIA section, accent color and letter color per theme. In Settings, the
APARIENCIA section (after DICCIONARIOS) contains: Tema (Blood | Clasico, segment in a
row), Forma de teclas (Gota | Cuadrado | Redondo, segment shared by both
themes) and two rows («Color de acento» and «Color de la letra»; each with sample,
hex value or «Por defecto» and chevron; tapping it opens its wheel dialog). TECLADO
keeps autocorrection, suggestions, language key and currency; it does not contain Tema or
Forma. Overrides are saved per theme
in `bloodboard_settings` with keys `border_color_blood`/`border_color_classic`
(accent) and `text_color_blood`/`text_color_classic` (letter) (`KeyboardSettings.KEY_*`,
`ColorTarget`, `BorderColorUi`); canonical value `#RRGGBB` in uppercase
(`HexColor.normalize`/`KeyboardSettings.parseBorderColor`/`parseTextColor`, only 6
hex digits after `#`, no trim, alpha or short forms); absent, `null` or invalid
equals the theme's default value (`BorderColorUi.defaultHex`: accent =
`keyBorder` of the base palette, Blood `#DC1F3A`, Classic `#343230`; letter = `keyText`
of the theme) and when saving a `null` `KeyboardPreferences.putColorOverride` deletes the
key. `KeyboardPalettes.forSettings(theme, borderColor, textColor)` returns the
intact base palette (same values as `forTheme`) if there is no valid override; with a
valid accent `C` it keeps backgrounds, letter `keyFill`, gold currency key
(`CURRENCY_*`), `word*` (the unknown-word underline stays in danger red), strip
line (`stripBorder`), radii and popup/menu texts, and
applies `C` to borders and fills: in Blood `keyBorder=C`, `functionBorder`/`layerBorder`/
`enterBorder`/`shiftOnceBorder`/`shiftOnBorder`/`pressedBorder=C'` with
`C'=lerp(C, blanco, 0.15)`, `popupBorder=C` and press reveal
`pressRevealStart=C`->`pressRevealEnd=C'`; in Classic `keyBorder`/`functionBorder`/
`layerBorder`/`enterBorder`/`shiftOnceBorder`/`shiftOnBorder`/`popupBorder=C` and
`pressedBorder=C'`; in both themes `functionFill`/`layerFill`/`enterFill`/
`shiftOnceFill`/`stripPressedFill`/`popupSelectedFill`/`stripCorrectionText=C` and
`shiftOnFill=C'` (Mayus off/once/on, Borrar, ?123, Intro, pressed chip, selected
menu/popup row and strip correction text use the accent). If there is an
accent and no letter color, texts over tinted fills (`functionText`/
`layerText`/`enterText`/`shiftOnceText`/`shiftOnText`) choose white or black by higher
WCAG contrast (`contrastTextOn`); if there is a letter color `T`, it overwrites all
key texts (`keyText`, `functionText`, `layerText`, `enterText`, `shiftOnceText`,
`shiftOnText`, `spaceText`, `hintText`) and prevails over auto-contrast; popups, menu and
the rest of strip texts keep the theme's. Without overrides the base palette does not
change (Classic keeps red pressed/popup). Each theme remembers its two colors when
changing Tema and the IME applies changes live (`BloodKeyboardView.setSettings`
detects theme, accent or letter).

«Color de acento» and «Color de la letra» dialogs (`BloodSettingsActivity`,
`BorderColorUi`, `BorderPreviewView`, `ColorWheelView`, `ColorWheelMath`,
`DialogLayout`): live preview with both overrides (letter, Enter, pressed and popup),
HSV wheel (hue 0-360 degrees clockwise from +X, saturation by distance to center),
Brillo 0-100 slider, sample + hex; Restablecer deletes only the active theme and target key and
returns to its default value (in the letter dialog it is labeled
«Restablecer letra»); Hecho closes. It saves on releasing the wheel or brightness, on Restablecer and
on closing (BACK, tap outside or drag without releasing); opening and closing without changes does not
create keys (`BorderColorState.hasPendingChanges`/`overrideOnClose`). The window is
bounded to the safe area with `DialogLayout.dialogHeight` (min(90% of screen, safe height - margin)
and 92% width), the ScrollView uses weight 1 and the buttons stay in a fixed
always-visible footer (tested at 1280x800). Covered by `ColorWheelMathTest` (18),
`BorderColorUiTest` (19), `DialogLayoutTest` (6) and extensions in
`KeyboardSettingsTest` (23) and `BloodThemeTest` (25).

Technical diagnostics and typing traces (`DiagnosticLog.kt`, `TypingTrace.kt`,
`TracePrivacy.kt`, `EditorSession`, `BloodSettingsActivity`, `TecladoBloodService`).
The service always keeps local technical diagnostics active (no preference
to turn it off): `DiagnosticLog` (pure logic) stores only `DiagEvent` (closed
enum of 22 codes: `APP_START`, `ENGINE_READY`, `ENGINE_UNAVAILABLE_LOAD`/`_PACK`/
`_INIT`/`_PERSONALIZATION`/`_EXCEPTION`, `EDITOR_CALLBACK_FAILED`,
`CATALOG_LOAD_FAILED`, `RECEIVER_REGISTER_FAILED`, `ADD_WORD_FAILED`,
`REPLAY_PERSONAL`, `REPLAY_PERSONAL_REJECTED` (`value` adds, `detail` no-op;
the second rejects only), `LEARNING_FLUSH_FAILED`,
`USER_DATA_LOAD_FAILED`/`_SAVE_FAILED`/`_DELETE_FAILED`,
`PACK_IMPORT_FAILED`, `SETTINGS_EXPORT_FAILED`/`_IMPORT_FAILED`/`_CLEAR_FAILED`,
`SERVICE_DESTROY`) with integer `epochMs`, `value` and `detail`, never user
text, paths or exception messages; `APP_START` is recorded on every
`onCreate` with `value=appVersionCode()` and
`detail=AppStartInfo.encode(dirtySession, exitReason)` (bit 0 `DIRTY_SESSION` if
`LifecycleMarker.beginSession()` saw the `session.marker` of a session
without a clean `onDestroy`; bits 1.. index in `AppStartInfo.EXIT_REASONS`: `UNKNOWN`,
`CRASH`, `CRASH_NATIVE`, `ANR`, `LOW_MEMORY`, `USER_REQUESTED`, `USER_STOPPED`,
`SIGNALED`, `PACKAGE_UPDATED`, `PACKAGE_STATE_CHANGE`, `PERMISSION_CHANGE`,
`EXCESSIVE_RESOURCE_USAGE`, `INITIALIZATION_FAILURE`, `DEPENDENCY_DIED`,
`EXIT_SELF`, `FREEZER`, `OTHER`, read from
`ActivityManager.getHistoricalProcessExitReasons` on API 30+ and `UNKNOWN` on lower API
or without history; an unknown reason falls back to `OTHER`); `SERVICE_DESTROY`
carries `value=appVersionCode()` and `detail=bitmask` `ServiceDestroyReason`
(1 `FIELD_ACTIVE`, 2 `TRACE_ACTIVE`, 4 `TRACE_SUPPRESSED`), and `onDestroy` deletes the
marker (`LifecycleMarker.endSessionClean`) on a clean close. Loading skips
unknown codes by name; format `bloodboard-diag-v1` in
`filesDir/teclado_blood/diag/events.tsv`,
cap 500 events and 64 KiB (prunes the oldest), atomic write
`.tmp`+`fsync`+rename and reading that tolerates corrupt or truncated lines;
`recordDiag` groups writes with a 750 ms deferred flush and `onDestroy` flushes
on an ordered background executor (`blood-diag`, one thread; does not block the main
thread and shutdown lets queued tasks finish). `onCreate` calls
`DiagnosticLog.loadAsync()` on `blood-diag`: it reads and parses `events.tsv` off the
main thread and merges the disk events (older) in front of those already
recorded in memory respecting both caps; `diskLoaded` makes loading
idempotent (a second `loadAsync()` or a synchronous `load()` does not duplicate rows), a
stale `epoch` discards the pending load, a missing or unreadable file
keeps memory and `clear()` resets `diskLoaded` to false (the load queued
after deletion reads the missing file and does not resurrect events). The exported header
(`DiagnosticHeader`/`render`) adds five digits-only lines with aggregate
counters of the active pack's user dictionary: `user_lexicon_words`,
`user_lexicon_len1to4`, `user_lexicon_len5to6`, `user_lexicon_len7to8` and
`user_lexicon_len9plus` (`UserLexiconStore.countWords`/`countsFor` by
`codePointCount` with buckets 1-4/5-6/7-8/>=9, sum == total, default 0; never
words; `BloodSettingsActivity.diagnosticHeader()` computes them). Typing traces are opt-in (`KeyboardPreferences.KEY_TRACES_ENABLED`
= `"diag_traces_enabled"`, default `false`): `TraceRecorder` (pure logic) writes JSONL
`bloodboard-traces-v2` to `filesDir/teclado_blood/traces/traces.jsonl`; the header
carries `format`, `app`, `app_code`, `android_api` and `abi`, and `t` is relative in ms
from activation (not reset per field; `START`/`STOP` delimit segments).
v1 actions: `START`, `LETTER`, `BOUNDARY`, `BACKSPACE`, `CHIP`, `ADD_WORD`,
`COMMIT`, `SELECTION`, `STOP`; v2 adds `RESULT` (end of request to the engine with
`request` `ForWord`/`ForNextWord`, monotonic `request_id`, `latency_ms`, `outcome`
`ok`/`stale`/`error`/`cancelled`, `word`, `composition` and `chips`; `ok` delivered and
applied, `stale` discarded by token/text, `error` engine `complete=false`,
`cancelled` replaced pending; only on `cancelled` it carries `cancel_reason`, a closed
token from `TRACE_CANCEL_REASONS` (`newer_request`, `composition_changed`,
`field_changed`, `mode_changed`, `selection`, `close`, `other`; today the service
emits only `newer_request` when replacing the pending one in `beginTracedRequest`; on
load, an unknown string falls back to `other` and a non-string invalidates the entry)),
`HOST` (result of operations to the host with `op`
`chip_apply`/`sync_composition`/`reset_composition`, `ok` and `failed` with
`finish_composing`/`delete_surrounding`/`commit_text`/`set_composing`/
`set_composing_region`; in `chip_apply` also `decision` `Replace`/`Insert`/`Ignore`
and `delete_count`) and `STOP` with `reason` `field_end` (when closing a field, `endField`),
`disabled` (when disabling traces) or `destroy` (in `onDestroy`).
`RESULT`/`HOST`/`STOP` do not read the editor or carry a text snapshot (`RESULT` passes
already computed `word`/`composition`/`chips`, `HOST` empty text keys and `STOP`
only `t`/`action`/`reason`); `STOP` is never emitted in a
private field. Each state chip is recorded as
`{"kind","slot","label","origin","score"}` (`TraceChip(kind, slot, label, origin =
"unknown", score = 0L)`): `score` is additive and only serialized if it is `> 0` (chips
without score and old traces keep their exact bytes; absent on load equals
0, a negative or non-Long value invalidates the entry and `sanitizeState` clamps it to
`>= 0`); `origin` is `pack`/`user`/`learned`/`unknown`: `c`/`s`/`p` and
`NEXT_WORD` chips keep the engine's origin, `ADD_WORD` and old trace chips
without the field are `unknown`, and a non-string `origin` invalidates the chip on load;
traces without `origin` load with `unknown`. The state adds `strip_kind` (list of
up to 3 closed tokens, one per visible slot derived from `visibleStripSlots`/
`stripKindOf`: `UNKNOWN` for the unknown-word cell, `EMPTY`, `ADD`,
`NEXT_WORD`, `CORRECTION`, `SPLIT`, `PREFIX`; an unknown token collapses to
`OTHER`, absent loads as an empty list and an invalid form — non-list or
non-string item — rejects the entry) and boolean `unknown_word` (absent = false, non-boolean
rejects the entry); both are emitted in `RESULT`, `HOST` and state lines
only when `strip_kind` is not empty or `unknown_word` is true. State in text actions: `textBefore` 256 scalars, `textAfter`
64, fields 64, max 8 chips, `char` 8, truncated by code points without splitting surrogates;
caps 20 000 events and 8 MiB. Compatible load: accepts header
`bloodboard-traces-v1` and `bloodboard-traces-v2` (other formats ignore the file),
tolerates corrupt or truncated lines and normalizes `STOP` without `reason` to `disabled`; a
v1 file is rewritten as v2 on the next flush. Contained cost: `record`
caches the serialized line in memory; each editing action captures a single
`TraceTextSnapshot` reused by its events (the chip's `COMMIT` derives the text
without extra IPC) and the already cached reads (0 extra IPC with traces ON vs OFF);
`record` does not wait for serialization, pruning, merge or `fsync`: the heavy work is
scheduled and run outside the lock (the rewrite byte calculation is done once
in the plan, and pruning validates the prefix by identity+sequence in O(1) and rebuilds
in bulk, without per-entry loops under the lock); `flush` runs on a single-thread background
executor (`blood-traces`)
with a 750 ms debounce, first write/compaction atomic
(temp+`fsync`+rename) and subsequent flushes incremental with append+`fsync`; `loadAsync`
reads the file off the main thread and merges prior events; `clear()` and
epoch changes invalidate pending loads and flushes; `onDestroy` flushes and shuts down
the executor (without blocking the main thread). Compatible v2 changes: `origin`
and `score` optional in chips, `word` in `BOUNDARY`/`COMMIT`, `STOP` `reason`
`destroy`, `cancel_reason` in `RESULT` `cancelled` and `strip_kind`/`unknown_word`
in the state; actions, caps, privacy and v1 trace load do not change. The
`EditorSession.traceSink` sink
(`EditorTraceEvent`) is only connected with traces active and a non-private field;
`TraceStateBuilder` builds the state (text, word, composition, `prev1`/`prev2`,
request, chips, pack, engine, autocorrection/suggestions). The service emits a single
`START` per service/field (`FieldStartTracker` does not restart with the same active
connection; when entering a private field it first closes the segment with `STOP` `field_end`) and
`STOP` with `reason` when closing the field (`field_end`), disabling (`disabled`) or destroying
(`destroy`, after `SERVICE_DESTROY`); `BOUNDARY enter` is emitted after the commit
with the subsequent snapshot and `ADD_WORD` with the action's `text_before`; the strip and
the trace share `visibleStripSlots`. `BOUNDARY` and `COMMIT` carry explicit `word`
captured before clearing the composition: `commitBoundary` the previous composition,
Enter the composition prior to `onEnter`, `Replace`/`Insert` chip the committed
text without the trailing space and direct writing the last token;
`TecladoBloodService.traceState` overwrites `state.copy(word = event.word)` if
`event.word != null` (the subsequent snapshot would no longer have it). `TracePrivacy.isPasswordField`
(pure logic) considers fields with `IME_FLAG_NO_PERSONALIZED_LEARNING`
and the password variations of text (`password`/`visible_password`/`web_password`) and
number (`number_password`) as private: in them all trace is suppressed (the sink is removed,
the pending flush is cancelled and `START`/`STOP` or flush are not emitted while it stays
focused). Service broadcast actions: `ACTION_USER_DATA_CHANGED`,
`ACTION_TRACE_SETTING_CHANGED` and `ACTION_DIAGNOSTIC_CLEARED`, handled by the
existing receiver registered with `RECEIVER_NOT_EXPORTED` on API 33+;
`onTraceSettingChanged` applies the change live (`onTraceEnabledChanged`) and
`onDiagnosticCleared()` cancels deferred flushes and clears memory and file of
both records without touching the preference or the field.

In Settings, only the DIAGNOSTICO child screen shows the button labeled
«Compartir diagnostico y trazas» (`settings_share`, `secondaryButton`,
`BloodSettingsActivity.kt:1025`, always visible; the root top bar shows the
app version instead, see above), and it calls `confirmShare()`: it prepares off the
main thread the diagnostic texts
(`DiagnosticLog.render`) and, only if there are traces with events >0,
the trace texts (`TraceRecorder.exportText`) in `cacheDir/share/`
(`bloodboard-diagnostico.txt` and `bloodboard-trazas.jsonl`), after a plain-text
confirmation that warns if traces are sent (cancelling does not write the cache or open
the picker); it writes without following symlinks (`CREATE_NEW`) and deletes only the two
allowed names of `cacheDir/share`, without touching `filesDir`; it sends with
`ACTION_SEND_MULTIPLE` (`ClipData` + `EXTRA_STREAM`, `type=text/plain`,
`FLAG_GRANT_READ_URI_PERMISSION`, chooser) or `ACTION_SEND` if only
diagnostics go. `ShareExportProvider` is a minimal own `ContentProvider` (no
AndroidX; authority `primigenum.blood.keyboard.share`, `exported=false`,
`grantUriPermissions=true`, read-only `openFile` and only for the two allowed
names directly in `cacheDir/share`, rejecting symlinks and paths outside;
`getType` `text/plain`, `query` with `DISPLAY_NAME`/`SIZE`). The DIAGNÓSTICO child
screen (`SettingsScreen.Diagnostics`, opened from the «Diagnóstico y
trazas» row of the SISTEMA section) shows an introduction,
summary (`Diagnóstico: N eventos / B` and
`Trazas: activadas|desactivadas · N eventos / B`), Exportar diagnóstico button
(plain-text confirmation; SAF 4106,
`bloodboard-diagnostico.txt`), Exportar trazas button (confirmation; if there are no
events it warns and creates no file; SAF 4107, `bloodboard-trazas.jsonl`), button
labeled «Compartir diagnostico y trazas» (`settings_share`,
`BloodSettingsActivity.kt:1025`, `confirmShare()`),
Borrar button with confirmation (deletes both files and
emits `ACTION_DIAGNOSTIC_CLEARED`, without touching dictionaries, learning or settings)
and «Grabar trazas de escritura (incluye lo que escribes)» switch at the end
(with plain-text confirmation when enabling; when disabling it applies directly; it persists
the preference and emits `ACTION_TRACE_SETTING_CHANGED`). Personalization applies
`PersonalizationSync` (no full replay if engine/pack/lexicon/learning do not
change; promotion with incremental `userAdd`; external/pack/engine
changes force a full replay; cache: `clearCacheInternal()` is invoked in `start`, `close`, `replayPersonal`, `applyPersonalization` and `mutate`; `clearCache()` has no production calls) and
`EditorSession` does not resend `setComposingText` when text and spans are already the
current presentation, nor send `setComposingText("")` with empty composition. The
core analyzer (`scripts/analyze_traces_lib.ts`) separates epochs on backward jumps of
`t`/`request_id` and reports metrics per epoch, including `result_chips` (chips of
every `RESULT` with `by_origin`/`by_kind`; absent or unknown `origin` counts
`unknown`) and `add_word` (events, distinct folded words and `later_in_chips`
per epoch, without crossing epochs). The `scripts/replay_traces.ts --recorded` replay in
v2 uses only `RESULT` chips with `outcome=ok` (v1 keeps those from `LETTER`).

Warm start (`TecladoBloodService.onCreate`, `schedulePackPreparation`/
`applyPackPreparation`, `preparePack`): `onCreate` enqueues preparation on a
fourth FIFO executor `blood-start` alongside `blood-diag`, `blood-learning` and
`blood-traces`: `loadCatalog`, `PackStore.findInstalled` and `PackRules.load` run
off the main thread and only the result is applied on main; a monotonic token
`startupGeneration` and the `destroyed` flag discard stale results or results after
`onDestroy` before creating the engine or overwriting catalog/pack. `onDestroy`
invalidates (`startupGeneration++`, clears `packScanInFlight`/`pendingPackId`/
`pendingLanguageSwitch`, `startupExecutor?.shutdown()`). A language change
(`onSwitchLanguage`) with `catalog == null` is deferred in `pendingLanguageSwitch` and
`retryPendingLanguageSwitch` applies it once when the catalog arrives;
`refreshPackIfChanged` reuses the in-flight scan of the same pack
(`packScanInFlight`/`pendingPackId`) without duplicating it. Bounded synchronous I/O remains in
`onCreate` (`LifecycleMarker`, `KeyboardPreferences`, `PackageManager`/
`ActivityManager` for `lastExitReason`). The restarts observed in real trace
are Android's normal service recreation (148 backward jumps of `t` in 20 000
events; 147/165 `SERVICE_DESTROY` with `detail=3`, `FIELD_ACTIVE|TRACE_ACTIVE`),
not an own failure; there is no OEM hack.

Identity: `primigenum.blood.keyboard`, service
`primigenum.blood.keyboard/.TecladoBloodService`, `versionName 0.2.2-blood`,
`versionCode 39`, `minSdk 28`, `targetSdk 35`, release `arm64-v8a`.

## Structure

- `app/src/main/java/primigenum/blood/keyboard/`: `TecladoBloodService` (IME and
  best-effort `styleComposingText`),
  `BloodKeyboardView` (drawing and gestures), `KeyboardModel` (layouts, actions,
  popups, `stripSlots`/`visibleStripSlots`/`stripKindOf`/`isTopOneRecommendation`),
  `BloodTheme` (`SuggestionStripHighlight`)/`KeyboardSettings`, `BloodSettingsActivity`,
  `PackCatalog`/`PackImporter`/`PackStore`, `BloodEngine`/JNI, `PromotionQueue`
  (asynchronous promotion thread), `PersonalizationSync` (no redundant replay), `SuggestionPolicy`
  (includes `SuggestionKind.ADD_WORD`, `allowAddWord`, `placeInSlots`,
  `ATTACHED_AFTER_PREDICTION`/`attachesAfterPrediction`,
  `filterConfident`/`MIN_RELATIVE_CONFIDENCE_NUMERATOR`/`_DENOMINATOR`,
  `sanitizeStripChips`, `buildWordMenu`, `EditorFlags.editable`,
  `MIN_CORRECTION_SCALARS`, `MIN_AUTOCORRECT_LENGTH`,
  `ChipOrigin`, `NextWord`, `WordSession` (next-word retention),
  `WireDecoder.parseSuggestEx` (4/5 fields) and
  `parseNextWords` (1/2 fields) and `CompositionSync`/`SelectionReconcile`),
  `WordMenuUiState` (`WordMenuInteraction`, `WordUnderline`, `WordTextFit`,
  `UnknownWordChipLayout` with `MARKER = "Nueva"`),
  `EditorSession`
  (pure editing/cursor/selection over `Editor`/`SuggestionEngine`, with
  `FieldStartTracker`, word re-adoption, `tapWordMenuItem`,
  `compositionStyler`/`syncUnderlinedComposition`, `traceSink`/`EditorTraceEvent`
  and `TraceStateBuilder`),
  `LearningPolicy`, `UserLexiconStore`, `AddWordFeedback`, `AddWordNotice` (`AddWordNoticeLogic`/`AddWordNoticeLayout`), `LearningStore`, `LearningBlocklistStore`,
  `LearningFileGate`, `LearningPersistence`, `LearningPromotionStore`,
  `UserDataManager`, `UserDataTransfer`, `CursorGesture`, `MultiTouch`,
  `BorderColorUi`/`ColorTarget`, `BorderPreviewView`, `ColorWheelMath`, `ColorWheelView`,
  `DialogLayout` (per-theme accent/letter colors and dialogs),
  `PackSelection`/`SpaceLongPress`/`LanguageKeyLongPress` (pure multi-dictionary
  logic) and `SpacePicker`/`SpacePickerGeometry`/`SpacePickerInteraction`
  (space picker rows, geometry and taps),
  `InstalledKnownWords` (pure index of known words from all packs),
  `SettingsPackRows` (pure model for DICCIONARIOS rows/hero),
  `SettingsTokens`/`SettingsPanelViews` (tokens and icons/segments for Panel Blood C),
  `DiagnosticLog`
  (`AppStartInfo`/`ServiceDestroyReason`/`LifecycleMarker`, technical
  events without text), `TypingTrace`/`TraceRecorder` (opt-in v1/v2 traces), `TracePrivacy`
  (private field detection), `ShareExport`/`ShareExportProvider` (share diagnostics/traces with own read-only provider).
- `app/src/main/res/`: resources, OFL fonts and `xml/method.xml`.
- `app/src/main/jniLibs/`: prebuilt binaries for `arm64-v8a`:
  `libteclado_blood.so` (Blood 0.0.29 engine: `next_words` with
  smoothed/interpolated trigram+bigram+unigram ranking and deterministic unigram fallback,
  personalization calibration, contextual correction of short words,
  1-typo split, user prefixes before the pack with contextual promotion
  bounded to `wlen >= 10` and `plen >= 2`, recency weight for user words
  exempt from `exact_priority`, user words in `next_words` and in
  `predict_folded_ctx`, learned bigram rows in `next_words` only with one-word context
  (empty `prev`) and cap `LEARNED_P_SHARE_PCT = 4` in contextual `P`/`C`,
  chip origin on the wire, user words as `C`/`S` candidates with origin `u`,
  tri-state `user_add` 1/0/-1 and latency optimizations
  with no output change (precomputed folded surfaces, user dedupe in
  `next_ranked`, `scalar_distance` in band); 472440 B,
  sha256 `a73e91ddd26da4bd64abbeeee3a995dfcd787947b042970e56980aa576e78c15`) and
  `libblood_jni.so` (14 JNI functions, 13568 B, sha256
  `5c1633721edecb384d7914e82bbfe37c6bd1b667e58288d5d808bddba165fb75`); the debug
  `x86_64` stub lives in `app/src/debug/jniLibs/` (`libteclado_blood.so` 5160 B,
  sha256 `19f7f14aa131e272115952a9ea77605394cfa035bdfa600a29bc8dab0d3fd155`;
  `libblood_jni.so` 12624 B, sha256
  `0ff4d5a13762811661db3b3fd263711287e4068d6b3eb6df0b472619b944964e`).
- `app/src/main/assets/`: `catalog.json` (packs ES 0.2.4, EN 0.2.0, RU 0.2.0; 1848 B,
  sha256 `65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc`) and
  `licenses/`.
- `app/src/debug/`: `DebugActivity` and x86_64 engine stub (debug only).
- `app/src/test/`: JVM tests (JUnit 4); 48 suites, 1209 tests per variant
  (includes `InstalledKnownWordsTest`, `PackSelectionTest`, `SpacePickerTest`,
  `SettingsPackRowsTest`, `SettingsTokensTest`; last gate run; per-suite detail
  in the XMLs under `app/build/test-results/`).
- `jni/`: `blood_jni.c`, `teclado_blood.h` (header with
  `teclado_blood_suggest_ex_ctx` and the 6 K14 functions `is_known`, `user_add`,
  `user_clear`, `learn`, `learn_clear`, `set_personalization`; 3444 B, sha256
  `6ac566d188f429ba3bff63554c799ecd75736e270145e9b14ddf81b040c2505f`) and
  `Android.mk` with the recipe for `libblood_jni.so` by hand with the NDK (Gradle does not
  compile native code).
- Documentation: `README.md` (installation, usage, licenses), `NOTICE`, `LICENSE`.

The engine, pack format, C ABI and data provenance are in
`https://github.com/primigenum/bloodboard-core` (`PACK_FORMAT.md`, `eval/`).

## Commands

From the repo root (the Gradle 8.9 wrapper is included):

```sh
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest --offline --console=plain
./gradlew :app:assembleDebug --offline --console=plain
./gradlew :app:assembleRelease --offline --console=plain   # requires maintainer signing
./gradlew clean :app:assembleDebug :app:assembleRelease --offline --no-build-cache --rerun-tasks --console=plain
```

The clean rebuild in a copy without `build/`, `app/build/`, `.gradle/` or `.kotlin/` must yield
byte-identical APKs and `mapping.txt` (0.1.30-blood, 0.1.31-blood, 0.1.32-blood and 0.1.33-blood
verified; 0.2.1-blood verified in release: APK and `mapping.txt`).

- The first build needs network to download AGP 8.7.3, Kotlin 2.4.0 and JUnit; afterwards
  `--offline` works.
- `assembleRelease` requires the 4 signing properties (`claviaturaStoreFile`,
  `claviaturaStorePassword`, `claviaturaKeyAlias`, `claviaturaKeyPassword` in
  `~/.gradle/gradle.properties`); without them it fails on purpose. There is no keystore or
  passwords in the repo.
- Android SDK: `ANDROID_HOME`/`ANDROID_SDK_ROOT` or `local.properties` (ignored by
  git). CI uses JDK 17, `platforms;android-35` and `build-tools;35.0.0`.
- Emulator/debug: install
  `app/build/outputs/apk/debug/bloodboard-0.2.2-blood-debug.apk`, enable
  `primigenum.blood.keyboard/.TecladoBloodService` with `ime enable`/`ime set` and open
  `DebugActivity` (`am start -n primigenum.blood.keyboard/.DebugActivity`). The
  x86_64 stub does not run real prediction. Manual keyboard tests on the emulator
  are typed in the Settings root «CAMPO DE PRUEBAS» field (`BloodSettingsActivity`),
  never in Chrome or external apps.
- `libblood_jni.so` arm64: follows the recipe commented in `jni/Android.mk` (NDK r28c;
  `NDK_LIBS_OUT` in a temporary directory and copy only `libblood_jni.so` to
  `app/src/main/jniLibs/arm64-v8a/`, keeping the prebuilt `libteclado_blood.so`).
- Verification of the released APK 0.2.0 (`bloodboard-0.2.0-blood.apk`, 1327561 B, sha256
  `3a2d278d6cff53f5feeabf1d0f12a64cafc3c43626c4d16722183e680dbf554d`): `aapt2
  dump permissions` (only `package: primigenum.blood.keyboard`, 0 permissions),
  `aapt2 dump badging` (`versionCode='37' versionName='0.2.0-blood'`, minSdk 28,
  `targetSdk 35`, `ime`, `arm64-v8a`), `apksigner verify --min-sdk-version 26
  --verbose` (v2/v3 true; without printing signing material), `zipalign -c -v 4`
  (release and debug OK), `unzip -l` (42 files, 1 dex `classes.dex` 428544 B sha256
  `0268585ad1634d6734adf47a2c8b1fa53c338ca602665b233bb1d5cef9cf334f`, no packs
  or `DebugActivity`; debug `bloodboard-0.2.0-blood-debug.apk` 4820916 B sha256
  `8a9f9b69e0a788d29c81b1954b1e4eec0f9f80b621f19196a811c373d719d654` with 45
  files, 3 dex `2626000`/`9888`/`1126652` B and x86_64 stub) and libs/catalog with
  exact hashes (`libteclado_blood.so` `a73e91dd…` 472440 B,
  `libblood_jni.so` `5c163372…` 13568 B, stub `19f7f14a…`/`0ff4d5a1…`,
  `catalog.json` `65733384…` 1848 B); `mapping.txt` 3284163 B sha256
  `277c445c5bb78e97b173955da100f85197090b73a499f7ef49e22f8662964c91`. Clean
  byte-identical rebuild (release/debug APKs and mapping) verified historically
  only for 0.1.33 (evidence in `~/.cache/tmp/opencode/tarea-15b/`); signed copy
  delivered in the session directory (`bloodboard-0.2.0-blood.apk`).
- The core repo is validated with Bun: `bun scripts/validate_packs.ts` (manifests,
  payload hashes and published zips).

## Rules

- **Privacy**: 0 permissions, no `INTERNET` or network code, no telemetry or
  automatic upload. Any change adding permissions or network is forbidden. Local technical
  diagnostics are always active and do not store user text (only
  `DiagEvent` codes and integers: `bloodboard-diag-v1`, 500 events / 64 KiB in
  `filesDir/teclado_blood/diag/events.tsv`). Typing traces are opt-in
  (off by default, `diag_traces_enabled`), store text and predictions in
  unencrypted plain text (`bloodboard-traces-v2`, loads v1 and rewrites it, `RESULT`/
  `HOST`/`STOP`, 20 000 events / 8 MiB in `filesDir/teclado_blood/traces/traces.jsonl`),
  only in private `filesDir`, manually exportable via SAF or shareable with the
  system chooser with a plain-text notice (own non-exported provider and
  read-only grant, only the `cacheDir/share` files), and deletable from
  Settings;
  they are never recorded in password fields or with `IME_FLAG_NO_PERSONALIZED_LEARNING`.
  Local learning and engine personalization are only enabled with
  `learning_enabled` on. In password fields (`TracePrivacy.isPasswordField`:
  password, visible_password, web_password and number_password) or with
  `IME_FLAG_NO_PERSONALIZED_LEARNING` it does not learn, does not promote and the engine
  receives `setPersonalization(false)`; when moving to a normal field it is restored according to
  `learning_enabled`. Other fields with `EditorFlags.from(...).noSuggestions`
  (email/URI and `number_password` in flags) block learning and suggestions
  (`canLearn`), but personalization only depends on `learning_enabled`,
  `noPersonalizedLearning` and `isPasswordField`. The user dictionary, local learning, its blacklist (`learning_blocklist.txt`) and the promotion registry (`learning_promotions.tsv`)
  live only in private `filesDir` (`teclado_blood/user/<packId>/`), without an Android
  dictionary (`WRITE_USER_DICTIONARY` forbidden), and are deleted from Settings; exporting
  via SAF only writes unencrypted plain text to the location chosen by the user
  and never includes the blacklist or promotions.
- **Dependencies**: no AndroidX/Compose; only Kotlin/Java and JUnit 4 for tests.
  Do not add dependencies without justifying it.
- **Do not touch the core when changing the app**: the app consumes the C ABI and
  pack format documented in `bloodboard-core`; engine changes go in its repo.
- **Packs**: do not embed dictionaries in the APK; SAF import validates size,
  SHA-256 and zip structure against the catalog and keeps the previous pack if it
  fails. The app's `catalog.json` must be identical to the core's.
- **Pure testable logic**: layouts, themes, suggestion policy, gestures,
  cursor, multitouch and popups are extracted into Android-free Kotlin classes and covered
  with JVM tests. A non-trivial logic failure gets a test. No tests for log emission;
  tests cover pure formatting, buffer, caps and privacy logic.
- **No secrets**: never upload keystore, passwords, `~/.gradle/gradle.properties`,
  `local.properties`, builds (`build/`, `app/build/`, `.gradle/`, `.kotlin/`),
  signed APKs or temporaries.
- **Language/style**: code and comments in English; comments explain the
  why or invariants, not task chronicles. UI in Spanish (strings.xml).
- **Licenses**: any third-party font, data or code must carry its
  license in `NOTICE` and in `app/src/main/assets/licenses/`; own code is
  MIT-0.
- **Before publishing**: debug+release tests green, reproducible build in a clean
  copy, 0 permissions, correct badging, apksigner v2/v3, zipalign, `unzip -l` without
  packs, and do not alter the approved APK (it is signed outside the repo).