package primigenum.blood.keyboard

import android.content.Intent
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import java.io.File
import kotlin.math.abs

// Bounds the text probe fallback so huge documents cannot allocate unbounded strings.
private const val SELECTION_TEXT_LIMIT = 1_000_000

class TecladoBloodService : InputMethodService(), BloodKeyboardView.Listener {

    private var keyboardView: BloodKeyboardView? = null
    private var engine: BloodEngine? = null
    private var catalog: Catalog? = null
    private var activePack: InstalledPack? = null
    private var packRules: PackRules? = null
    private val session = WordSession()
    private var selStart: Int = -1
    private var selEnd: Int = -1
    private val mainHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var settings = KeyboardSettings()
    private var capsTraits: CapsTraits = CapsTraits(CapsMode.NONE)
    private var preferences: KeyboardPreferences? = null
    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSettings()
    }

    override fun onCreate() {
        super.onCreate()
        preferences = KeyboardPreferences.open(this)
        settings = preferences?.load() ?: KeyboardSettings()
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        preferences?.sharedPreferences?.registerOnSharedPreferenceChangeListener(preferencesListener)
        catalog = loadCatalog()
        val installed = catalog?.let { PackStore.findInstalled(filesDir, it, settings.activePack) }
        startEngine(installed)
    }

    private fun loadCatalog(): Catalog? = try {
        assets.open("catalog.json").use { input ->
            PackCatalog.parse(input.readBytes().toString(Charsets.UTF_8))
        }
    } catch (e: Exception) {
        null
    }

    private fun startEngine(installed: InstalledPack?) {
        packRules = installed?.let { PackRules.load(File(it.dir, PackRules.RULES_FILE)) }
        val bloodEngine = BloodEngine(postToMain = { runnable -> mainHandler.post(runnable) })
        engine = bloodEngine
        activePack = installed
        keyboardView?.setHasDictionary(installed != null)
        keyboardView?.setLayout(installed?.layout ?: LayoutRegistry.FALLBACK_ID)
        bloodEngine.start { installed?.dir?.absolutePath }
    }

    /**
     * Re-reads the active pack on keyboard show and settings changes; activating, importing
     * or deleting a pack replaces the engine (closing the old one so stale results are dropped)
     * and resets the layout, composing region, word state, chips and capitalization.
     */
    private fun refreshPackIfChanged() {
        val installed = catalog?.let { PackStore.findInstalled(filesDir, it, settings.activePack) }
        if (installed?.signature == activePack?.signature && installed?.layout == activePack?.layout) {
            keyboardView?.setHasDictionary(installed != null)
            return
        }
        val previous = engine
        engine = null
        previous?.close()
        try {
            currentInputConnection?.finishComposingText()
        } catch (e: RuntimeException) {
            // No active editor connection; nothing to finish.
        }
        session.resetField(session.flags)
        keyboardView?.setSuggestions(emptyList())
        keyboardView?.setLayout(installed?.layout ?: LayoutRegistry.FALLBACK_ID)
        keyboardView?.resetState()
        startEngine(installed)
        refreshAutoCapitalize()
    }

    override fun onDestroy() {
        destroyed = true
        preferences?.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(preferencesListener)
        preferences = null
        engine?.close()
        engine = null
        activePack = null
        packRules = null
        keyboardView = null
        super.onDestroy()
    }

    override fun onCreateInputView(): View {
        val view = BloodKeyboardView(this, this)
        view.setSettings(settings)
        view.setLayout(activePack?.layout ?: LayoutRegistry.FALLBACK_ID)
        keyboardView = view
        view.setHasDictionary(activePack != null)
        view.setOnApplyWindowInsetsListener { _, insets ->
            val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            view.setBottomInset(bottomInset)
            insets
        }
        view.requestApplyInsets()
        view.setSuggestions(session.chips)
        return view
    }

    // Keep the Canvas keyboard visible in landscape instead of the extract text screen.
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onWindowShown() {
        super.onWindowShown()
        refreshSettings()
        refreshPackIfChanged()
        keyboardView?.requestApplyInsets()
        hideImeNavigationBar()
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        refreshSettings()
        beginField(attribute)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        refreshSettings()
        beginField(info)
        currentInputConnection?.let { syncSelectionFromConnection(it) }
        refreshPackIfChanged()
        keyboardView?.requestApplyInsets()
        hideImeNavigationBar()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        endField()
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        endField()
    }

    /**
     * Closes the host composing region before the local session drops its word, so the
     * next setComposingText inserts at the cursor instead of rewriting a stale span.
     */
    private fun finishHostComposition() {
        if (session.composition.isEmpty()) return
        try {
            currentInputConnection?.finishComposingText()
        } catch (e: RuntimeException) {
            // No active editor connection; nothing to finish.
        }
    }

    private fun beginField(info: EditorInfo?) {
        finishHostComposition()
        selStart = -1
        selEnd = -1
        capsTraits = CapsTraits.from(info?.imeOptions ?: 0, info?.inputType ?: 0)
        session.resetField(EditorFlags.from(info?.imeOptions ?: 0, info?.inputType ?: 0))
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        engine?.clearCache()
        keyboardView?.setSettings(settings)
        keyboardView?.resetState()
        keyboardView?.setSuggestions(emptyList())
        refreshAutoCapitalize()
    }

    /**
     * Recomputes automatic capitalization from the current cursor context. A non-empty
     * selection never arms it; the check runs without touching composition or chips.
     */
    private fun refreshAutoCapitalize(hasSelection: Boolean? = null) {
        val view = keyboardView ?: return
        if (capsTraits.mode == CapsMode.NONE) {
            view.applyAutoCapitalize(false)
            return
        }
        val connection = currentInputConnection
        val selected = hasSelection ?: (connection != null && hasSelectedText(connection))
        val before = textBeforeCursor(connection, TextContextParser.LOOKBEHIND_CHARS)
        view.applyAutoCapitalize(!selected && capsTraits.activeAt(before))
    }

    private fun refreshSettings() {
        val loaded = preferences?.load() ?: KeyboardSettings()
        if (loaded == settings) {
            session.autocorrectEnabled = settings.autocorrect
            session.suggestionsEnabled = settings.suggestions
            keyboardView?.setSettings(settings)
            return
        }
        val previous = settings
        settings = loaded
        session.autocorrectEnabled = loaded.autocorrect
        session.suggestionsEnabled = loaded.suggestions
        keyboardView?.setSettings(loaded)
        if (!loaded.suggestions) {
            try {
                currentInputConnection?.finishComposingText()
            } catch (e: RuntimeException) {
                // No active editor connection; nothing to finish.
            }
            session.resetField(session.flags)
            session.autocorrectEnabled = loaded.autocorrect
            session.suggestionsEnabled = false
            session.cancelPending()
            keyboardView?.setSuggestions(emptyList())
        } else if (!previous.suggestions) {
            keyboardView?.setSuggestions(emptyList())
        }
        if (loaded.activePack != previous.activePack) {
            refreshPackIfChanged()
        }
    }

    private fun endField() {
        finishHostComposition()
        selStart = -1
        selEnd = -1
        capsTraits = CapsTraits(CapsMode.NONE)
        session.resetField(EditorFlags())
        engine?.clearCache()
        keyboardView?.resetState()
        keyboardView?.setSuggestions(emptyList())
    }

    override fun onCommitText(text: String) {
        val connection = currentInputConnection ?: return
        if (session.flags.noSuggestions || !settings.suggestions) {
            connection.commitText(text, 1)
            if (!settings.suggestions) {
                session.cancelPending()
                keyboardView?.setSuggestions(emptyList())
            }
            refreshAutoCapitalize()
            return
        }
        val isLetter = text.length == 1 && TextContextParser.isWordChar(text[0], packRules)
        if (isLetter) {
            // A selection replaces text with the new word; a stale composition (cursor moved
            // by tapping or a host edit) must not be extended or rewritten at the old spot.
            if (hasSelectedText(connection)) {
                resetCompositionState(connection)
            } else if (session.composition.isNotEmpty()) {
                val before = textBeforeCursor(connection, session.composition.length)
                if (CompositionSync.shouldReset(session.composition, false, before)) {
                    resetCompositionState(connection)
                }
            }
            val word = session.appendLetter(text)
            connection.setComposingText(word, 1)
            requestSuggestions()
            refreshAutoCapitalize()
        } else {
            val committed = session.boundaryCommit(text)
            connection.commitText(committed, 1)
            keyboardView?.setSuggestions(emptyList())
            requestSuggestions()
            refreshAutoCapitalize()
        }
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        selStart = newSelStart
        selEnd = newSelEnd
        val composition = session.composition
        val connection = currentInputConnection
        val hasSelection = newSelStart != newSelEnd
        if (composition.isNotEmpty()) {
            val before = if (hasSelection) null else textBeforeCursor(connection, composition.length)
            if (CompositionSync.shouldResetOnSelection(
                    composition, newSelStart, newSelEnd, before, candidatesStart, candidatesEnd,
                )
            ) {
                resetCompositionState(connection)
                if (!hasSelection) requestSuggestions()
            }
        }
        refreshAutoCapitalize(hasSelection)
    }

    override fun onDeleteBackward() {
        val connection = currentInputConnection ?: return
        if (hasSelectedText(connection)) {
            resetCompositionState(connection)
            connection.commitText("", 1)
            refreshAutoCapitalize()
            return
        }
        val hadComposition = session.deleteBackward()
        if (hadComposition) {
            val remaining = session.composition
            if (remaining.isEmpty()) {
                connection.commitText("", 1)
            } else {
                connection.setComposingText(remaining, 1)
            }
            keyboardView?.setSuggestions(emptyList())
            requestSuggestions()
            refreshAutoCapitalize()
            return
        }
        if (!connection.deleteSurroundingText(1, 0)) {
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
        }
        // Editing existing text invalidates predictions until the next word boundary.
        session.cancelPending()
        keyboardView?.setSuggestions(emptyList())
        refreshAutoCapitalize()
    }

    /**
     * Moves the caret by [steps] characters from a horizontal slide over the spacebar.
     * A non-collapsed selection collapses to its edge and consumes one step; unknown
     * selection or rejected edits fall back to DPAD key events.
     */
    override fun onCursorMove(steps: Int) {
        if (steps == 0) return
        val connection = currentInputConnection ?: return
        try {
            if (session.composition.isNotEmpty()) {
                resetCompositionState(connection)
            }
            var remaining = steps
            if (selStart < 0 || selEnd < 0) {
                syncSelectionFromConnection(connection)
            }
            if (selStart < 0 || selEnd < 0) {
                sendCursorDpad(connection, remaining)
                return
            }
            if (selStart != selEnd) {
                val edge = CursorMotion.selectionEdge(selStart, selEnd, remaining)
                val collapsed = try {
                    connection.setSelection(edge, edge)
                } catch (e: RuntimeException) {
                    false
                }
                if (!collapsed) {
                    sendCursorDpad(connection, remaining - directionSign(remaining))
                    return
                }
                selStart = edge
                selEnd = edge
                remaining -= directionSign(remaining)
                if (remaining == 0) {
                    refreshAutoCapitalize(false)
                    return
                }
            }
            val caret = selStart
            val span = if (remaining > 0) remaining else -remaining
            val beforeLen = textLengthBeforeCursor(connection, span)
            val afterLen = textLengthAfterCursor(connection, span)
            if (beforeLen == null || afterLen == null) {
                sendCursorDpad(connection, remaining)
                return
            }
            val target = CursorMotion.moveCaret(caret, remaining, beforeLen, afterLen)
            if (target == caret) return
            val moved = try {
                connection.setSelection(target, target)
            } catch (e: RuntimeException) {
                false
            }
            if (moved) {
                selStart = target
                selEnd = target
                refreshAutoCapitalize(false)
            } else {
                sendCursorDpad(connection, remaining)
            }
        } catch (e: RuntimeException) {
            // Host editors may reject selection or text queries; never crash the IME.
        }
    }

    /**
     * Reads the host selection without editing the connection. Some editors do not emit
     * onUpdateSelection when a field regains focus, leaving the cached offsets unknown.
     */
    private fun syncSelectionFromConnection(connection: InputConnection) {
        val extracted = try {
            connection.getExtractedText(ExtractedTextRequest(), 0)
        } catch (e: RuntimeException) {
            null
        }
        if (extracted != null) {
            val start = extracted.startOffset + extracted.selectionStart
            val end = extracted.startOffset + extracted.selectionEnd
            if (start >= 0 && end >= 0) {
                selStart = start
                selEnd = end
                return
            }
        }
        val before = try {
            connection.getTextBeforeCursor(SELECTION_TEXT_LIMIT, 0)
        } catch (e: RuntimeException) {
            null
        }
        if (before == null || before.length >= SELECTION_TEXT_LIMIT) return
        val selectedLength = try {
            connection.getSelectedText(0)?.length ?: 0
        } catch (e: RuntimeException) {
            return
        }
        val after = try {
            connection.getTextAfterCursor(SELECTION_TEXT_LIMIT, 0)
        } catch (e: RuntimeException) {
            null
        }
        if (after == null) return
        selStart = before.length
        selEnd = before.length + selectedLength
    }

    private fun directionSign(steps: Int): Int = if (steps > 0) 1 else -1

    private fun sendCursorDpad(connection: InputConnection, steps: Int) {
        if (steps == 0) return
        val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
        for (i in 0 until abs(steps)) {
            try {
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            } catch (e: RuntimeException) {
                return
            }
        }
    }

    private fun textLengthBeforeCursor(connection: InputConnection, length: Int): Int? = try {
        connection.getTextBeforeCursor(length, 0)?.length
    } catch (e: RuntimeException) {
        null
    }

    private fun textLengthAfterCursor(connection: InputConnection, length: Int): Int? = try {
        connection.getTextAfterCursor(length, 0)?.length
    } catch (e: RuntimeException) {
        null
    }

    override fun onEditorAction() {
        val pendingWord = session.onEnter()
        val connection = currentInputConnection
        if (pendingWord != null) {
            connection?.commitText(pendingWord, 1)
        }
        keyboardView?.setSuggestions(emptyList())
        if (!sendDefaultEditorAction(true)) {
            currentInputConnection?.commitText("\n", 1)
        }
        refreshAutoCapitalize()
    }

    override fun onSuggestionSelected(index: Int) {
        val connection = currentInputConnection ?: return
        val chip = session.chips.getOrNull(index) ?: return
        val insert = session.applyChip(chip)
        connection.commitText(insert, 1)
        keyboardView?.setSuggestions(emptyList())
        requestSuggestions()
        refreshAutoCapitalize()
    }

    override fun onRequestNextInputMethod() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    override fun onSwitchLanguage() {
        val currentCatalog = catalog ?: return
        val currentId = activePack?.id ?: settings.activePack
        val nextId = PackStore.nextActiveId(filesDir, currentCatalog, currentId) ?: return
        if (nextId == activePack?.id) {
            if (settings.activePack != nextId) {
                settings = settings.copy(activePack = nextId)
                preferences?.save(settings)
            }
            return
        }
        val updated = settings.copy(activePack = nextId)
        if (updated != settings) {
            settings = updated
            preferences?.save(settings)
        }
        refreshPackIfChanged()
    }

    override fun onSettingsRequested() {
        try {
            val intent = Intent(Intent.ACTION_MAIN)
                .setClassName(packageName, "primigenum.blood.keyboard.BloodSettingsActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
        } catch (t: Throwable) {
            // A settings launch failure must never crash the IME.
        }
    }

    // API 30+ only: the framework draws the IME navigation bar (captionBar) with the
    // hide-keyboard arrow and IME switcher; hiding it leaves the bottom inset untouched.
    private fun hideImeNavigationBar() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!shouldHideImeNavBar(Build.VERSION.SDK_INT)) return
        window?.window?.insetsController?.hide(WindowInsets.Type.captionBar())
    }

    /**
     * Drops the local word and closes the host composing region, so a later setComposingText
     * inserts at the cursor/selection instead of rewriting the old composing span.
     */
    private fun resetCompositionState(connection: InputConnection?) {
        session.resetComposition()
        try {
            connection?.finishComposingText()
        } catch (e: RuntimeException) {
        }
        keyboardView?.setSuggestions(emptyList())
    }

    private fun textBeforeCursor(connection: InputConnection?, length: Int): String? {
        if (connection == null) return null
        return try {
            connection.getTextBeforeCursor(length, 0)?.toString()
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun hasSelectedText(connection: InputConnection): Boolean = try {
        !connection.getSelectedText(0).isNullOrEmpty()
    } catch (e: RuntimeException) {
        false
    }

    private fun requestSuggestions() {
        if (destroyed) return
        if (!settings.suggestions || session.flags.noSuggestions) {
            session.cancelPending()
            keyboardView?.setSuggestions(emptyList())
            return
        }
        val before = currentInputConnection?.let { connection ->
            try {
                connection.getTextBeforeCursor(TextContextParser.LOOKBEHIND_CHARS, 0)?.toString()
            } catch (e: RuntimeException) {
                null
            }
        } ?: session.composition
        val context = TextContextParser.parse(before, packRules)
        val (token, request) = session.requestFor(context)
        val bloodEngine = engine
        if (request == SuggestionRequest.None || bloodEngine == null) {
            session.clearChips()
            keyboardView?.setSuggestions(emptyList())
            return
        }
        bloodEngine.request(request) { requestOut, result ->
            if (destroyed || engine !== bloodEngine) return@request
            val chips = session.onResult(token, requestOut, result)
            keyboardView?.setSuggestions(chips)
        }
    }
}
