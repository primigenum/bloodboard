package primigenum.blood.keyboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import java.io.File
import kotlin.math.abs

class TecladoBloodService : InputMethodService(), BloodKeyboardView.Listener {

    private var keyboardView: BloodKeyboardView? = null
    private var engine: BloodEngine? = null
    private var suggestionEngine: SuggestionEngine? = null
    private var catalog: Catalog? = null
    private var activePack: InstalledPack? = null
    private var packRules: PackRules? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var shownChips: List<SuggestionChip?> = emptyList()
    private var settings = KeyboardSettings()
    private var capsTraits: CapsTraits = CapsTraits(CapsMode.NONE)
    private var preferences: KeyboardPreferences? = null
    private var diagnosticLog: DiagnosticLog? = null
    private val diagnosticFlushRunnable = Runnable { diagnosticLog?.flush() }
    private var traceRecorder: TraceRecorder? = null
    private var traceEnabled: Boolean = false
    private var traceSuppressed: Boolean = false
    private var traceActive: Boolean = false
    private var traceFieldStarted: Boolean = false
    private var traceFieldConnection: Any? = null
    private val traceFlushRunnable = Runnable { flushTrace() }

    private val editor = object : Editor {
        override fun textBeforeCursor(length: Int): String? {
            val connection = currentInputConnection ?: return null
            return try {
                connection.getTextBeforeCursor(length, 0)?.toString()
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_TEXT_BEFORE)
                null
            }
        }

        override fun textAfterCursor(length: Int): String? {
            val connection = currentInputConnection ?: return null
            return try {
                connection.getTextAfterCursor(length, 0)?.toString()
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_TEXT_AFTER)
                null
            }
        }

        override fun selectedText(): String? {
            val connection = currentInputConnection ?: return null
            return try {
                connection.getSelectedText(0)?.toString()
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SELECTED_TEXT)
                null
            }
        }

        override fun extractedSelection(): EditorExtract? {
            val connection = currentInputConnection ?: return null
            val extracted = try {
                connection.getExtractedText(ExtractedTextRequest(), 0)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_EXTRACTED_SELECTION)
                null
            } ?: return null
            val start = extracted.startOffset + extracted.selectionStart
            val end = extracted.startOffset + extracted.selectionEnd
            if (start < 0 || end < 0) return null
            return EditorExtract(start, end)
        }

        override fun setComposingText(text: CharSequence): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.setComposingText(text, 1)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SET_COMPOSING_TEXT)
                false
            }
        }

        override fun setComposingRegion(start: Int, end: Int): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.setComposingRegion(start, end)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SET_COMPOSING_REGION)
                false
            }
        }

        override fun finishComposingText(): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.finishComposingText()
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_FINISH_COMPOSING_TEXT)
                false
            }
        }

        override fun commitText(text: String): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.commitText(text, 1)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_COMMIT_TEXT)
                false
            }
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.deleteSurroundingText(beforeLength, afterLength)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_DELETE_SURROUNDING_TEXT)
                false
            }
        }

        override fun setSelection(start: Int, end: Int): Boolean {
            val connection = currentInputConnection ?: return false
            return try {
                connection.setSelection(start, end)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SET_SELECTION)
                false
            }
        }

        override fun sendDpad(steps: Int) {
            if (steps == 0) return
            val connection = currentInputConnection ?: return
            val keyCode = if (steps > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
            for (i in 0 until abs(steps)) {
                try {
                    connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                    connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
                } catch (e: RuntimeException) {
                    recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SEND_DPAD)
                    return
                }
            }
        }

        override fun sendDeleteKey() {
            val connection = currentInputConnection ?: return
            try {
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                connection.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            } catch (e: RuntimeException) {
                // Host editors may drop legacy key events; there is no fallback left.
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_SEND_DELETE_KEY)
            }
        }
    }

    private val session = EditorSession(
        editor = editor,
        rulesProvider = { packRules },
        engineProvider = { suggestionEngine },
        suggestionsSetting = { settings.suggestions },
        allowAddWord = { activePack != null && suggestionEngine?.ready == true },
        onChipsChanged = { renderSuggestions() },
        compositionStyler = ::styleComposingText,
    )
    private val fieldStart = FieldStartTracker()
    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSettings()
    }
    private var learningEntries: List<LearningEntry> = emptyList()
    private var learningBlocked: Set<String> = emptySet()
    private var learningPackId: String? = null
    private var learningDirty = false
    private var learningEnabled = true
    private var fieldInputType = 0
    private var fieldImeOptions = 0
    private var pendingUndo: LearningUndo.Pending? = null
    private val learningSaveRunnable = Runnable { flushLearning() }
    private var userDataReceiver: BroadcastReceiver? = null

    override fun onCreate() {
        super.onCreate()
        val diag = DiagnosticLog(filesDir)
        diag.load()
        diagnosticLog = diag
        recordDiag(DiagEvent.APP_START, value = appVersionCode())
        preferences = KeyboardPreferences.open(this)
        settings = preferences?.load() ?: KeyboardSettings()
        learningEnabled = preferences?.learningEnabled ?: true
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        preferences?.sharedPreferences?.registerOnSharedPreferenceChangeListener(preferencesListener)
        catalog = loadCatalog()
        registerUserDataReceiver()
        val installed = catalog?.let { PackStore.findInstalled(filesDir, it, settings.activePack) }
        startEngine(installed)
        initTraceRecorder()
    }

    /**
     * Host underline is best effort: only the unknown-word composition gets a standard
     * UnderlineSpan (no color or other spans) and hosts may ignore it. Any span failure
     * falls back to plain text so composing never breaks.
     */
    private fun styleComposingText(text: String, underline: Boolean): CharSequence {
        if (!underline || text.isEmpty()) return text
        return try {
            val styled = SpannableStringBuilder(text)
            styled.setSpan(
                UnderlineSpan(),
                0,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            styled
        } catch (_: RuntimeException) {
            text
        }
    }

    private fun loadCatalog(): Catalog? = try {
        assets.open("catalog.json").use { input ->
            PackCatalog.parse(input.readBytes().toString(Charsets.UTF_8))
        }
    } catch (e: Exception) {
        recordDiag(DiagEvent.CATALOG_LOAD_FAILED)
        null
    }

    private fun startEngine(installed: InstalledPack?) {
        packRules = installed?.let { PackRules.load(File(it.dir, PackRules.RULES_FILE)) }
        val bloodEngine = BloodEngine(
            postToMain = { runnable -> mainHandler.post(runnable) },
            onDiag = { event, value, detail -> recordDiag(event, value, detail) },
        )
        engine = bloodEngine
        suggestionEngine = object : SuggestionEngine {
            override val ready: Boolean
                get() = bloodEngine.status == BloodEngine.Status.READY

            override fun request(
                request: SuggestionRequest,
                onResult: (SuggestionRequest, EngineResult) -> Unit,
            ) {
                bloodEngine.request(request) { requestOut, result ->
                    if (destroyed || engine !== bloodEngine) return@request
                    onResult(requestOut, result)
                }
            }
        }
        activePack = installed
        keyboardView?.setHasDictionary(installed != null)
        keyboardView?.setLayout(installed?.layout ?: LayoutRegistry.FALLBACK_ID)
        val packId = installed?.id
        bloodEngine.start({ installed?.dir?.absolutePath }) { ready ->
            if (destroyed || engine !== bloodEngine) return@start
            if (!ready || packId == null || activePack?.id != packId) return@start
            if (!personalizationAllowed()) return@start
            val words = UserLexiconStore.load(filesDir, packId)
            reloadLearning(packId)
            bloodEngine.replayPersonal(words, replayEntries()) {
                if (destroyed || engine !== bloodEngine) return@replayPersonal
                if (activePack?.id != packId) return@replayPersonal
                requestSuggestions()
            }
        }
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
        flushLearning()
        learningEntries = emptyList()
        learningBlocked = emptySet()
        learningPackId = null
        learningDirty = false
        pendingUndo = null
        val previous = engine
        engine = null
        suggestionEngine = null
        previous?.close()
        finishConnectionComposition(currentInputConnection)
        session.resetField(session.flags)
        renderSuggestions()
        keyboardView?.setLayout(installed?.layout ?: LayoutRegistry.FALLBACK_ID)
        keyboardView?.resetState()
        startEngine(installed)
        refreshAutoCapitalize()
    }

    override fun onDestroy() {
        destroyed = true
        flushLearning()
        unregisterUserDataReceiver()
        shownChips = emptyList()
        preferences?.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(preferencesListener)
        preferences = null
        engine?.close()
        engine = null
        suggestionEngine = null
        activePack = null
        packRules = null
        keyboardView = null
        mainHandler.removeCallbacks(traceFlushRunnable)
        if (!traceSuppressed) traceRecorder?.flush()
        traceRecorder = null
        traceEnabled = false
        traceActive = false
        traceSuppressed = false
        traceFieldStarted = false
        traceFieldConnection = null
        session.traceSink = null
        mainHandler.removeCallbacks(diagnosticFlushRunnable)
        diagnosticLog?.flush()
        diagnosticLog = null
        super.onDestroy()
    }

    // Diagnostics stay in memory and coalesce into one delayed flush so a burst of
    // failed callbacks never writes or blocks the IME on every event.
    private fun recordDiag(event: DiagEvent, value: Int = 0, detail: Int = 0) {
        val log = diagnosticLog ?: return
        log.record(event, value, detail)
        mainHandler.removeCallbacks(diagnosticFlushRunnable)
        mainHandler.postDelayed(diagnosticFlushRunnable, DIAG_FLUSH_DEBOUNCE_MS)
    }

    private fun appVersionCode(): Int = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionCode
    } catch (e: Exception) {
        0
    }

    private fun appVersionName(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: ""
    } catch (e: Exception) {
        ""
    }

    // Trace capture is opt-in and fully suppressed on private fields: the recorder loads
    // once with a self-contained header and the session sink is only attached while
    // recording is enabled for a non-password field.
    private fun initTraceRecorder() {
        val recorder = TraceRecorder(
            filesDir = filesDir,
            header = TraceHeader(
                appVersionName(),
                appVersionCode(),
                Build.VERSION.SDK_INT,
                Build.SUPPORTED_ABIS.firstOrNull() ?: "",
            ),
        )
        recorder.load()
        val enabled = preferences?.traceRecordingEnabled == true
        recorder.enabled = enabled
        traceRecorder = recorder
        traceEnabled = enabled
        traceSuppressed = false
        traceActive = false
        traceFieldStarted = false
        traceFieldConnection = null
        refreshTraceSink()
        if (enabled) {
            traceActive = true
            recordTrace(EditorTraceEvent(TraceAction.START))
        }
    }

    private fun traceState(): TraceState = TraceStateBuilder.build(
        editor = editor,
        session = session,
        shownChips = shownChips,
        pack = activePack,
        engine = engine,
        autocorrect = settings.autocorrect,
        suggestions = settings.suggestions,
        rules = packRules,
    )

    private fun recordTrace(event: EditorTraceEvent) {
        if (!traceEnabled || traceSuppressed) return
        val recorder = traceRecorder ?: return
        try {
            recorder.record(
                action = event.action,
                state = traceState(),
                char = event.char,
                kind = event.kind,
                slot = event.slot,
                label = event.label,
            )
            mainHandler.removeCallbacks(traceFlushRunnable)
            mainHandler.postDelayed(traceFlushRunnable, TRACE_FLUSH_DEBOUNCE_MS)
        } catch (_: Throwable) {
            // Tracing must never break the typing path.
        }
    }

    private fun flushTrace() {
        mainHandler.removeCallbacks(traceFlushRunnable)
        if (traceSuppressed) return
        try {
            traceRecorder?.flush()
        } catch (_: Throwable) {
            // Best effort: an unwritable filesDir leaves the buffer untouched.
        }
    }

    private fun refreshTraceSink() {
        session.traceSink = if (traceEnabled && !traceSuppressed) {
            { event -> recordTrace(event) }
        } else {
            null
        }
    }

    // One START per newly focused normal field; a repeated beginField on the same
    // connection (input view shown again) must not duplicate it.
    private fun startTraceField() {
        if (!traceEnabled || traceSuppressed) return
        val connection = currentInputConnection
        if (traceFieldStarted && connection != null && connection === traceFieldConnection) return
        traceFieldStarted = true
        traceFieldConnection = connection
        traceActive = true
        recordTrace(EditorTraceEvent(TraceAction.START))
    }

    private fun registerUserDataReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (destroyed) return
                when (intent?.action) {
                    ACTION_USER_DATA_CHANGED -> onUserDataChanged()
                    ACTION_TRACE_SETTING_CHANGED -> onTraceSettingChanged()
                    ACTION_DIAGNOSTIC_CLEARED -> onDiagnosticCleared()
                }
            }
        }
        try {
            val filter = IntentFilter(ACTION_USER_DATA_CHANGED).apply {
                addAction(ACTION_TRACE_SETTING_CHANGED)
                addAction(ACTION_DIAGNOSTIC_CLEARED)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            userDataReceiver = receiver
        } catch (e: RuntimeException) {
            // Live settings refresh is best effort; the keyboard still works without it.
            recordDiag(DiagEvent.RECEIVER_REGISTER_FAILED, value = 1)
        }
    }

    private fun unregisterUserDataReceiver() {
        val receiver = userDataReceiver ?: return
        userDataReceiver = null
        try {
            unregisterReceiver(receiver)
        } catch (e: RuntimeException) {
            // Already unregistered or context torn down.
            recordDiag(DiagEvent.RECEIVER_REGISTER_FAILED, value = 2)
        }
    }

    private fun onUserDataChanged() {
        mainHandler.removeCallbacks(learningSaveRunnable)
        val packId = activePack?.id
        if (packId == null) {
            learningEntries = emptyList()
            learningBlocked = emptySet()
            learningPackId = null
            learningDirty = false
        } else {
            reloadLearning(packId)
        }
        val bloodEngine = engine ?: return
        if (packId == null || bloodEngine.status != BloodEngine.Status.READY) return
        if (!personalizationAllowed()) return
        session.invalidateRequestCache()
        val words = UserLexiconStore.load(filesDir, packId)
        bloodEngine.replayPersonal(words, replayEntries()) {
            if (destroyed || engine !== bloodEngine) return@replayPersonal
            if (activePack?.id != packId) return@replayPersonal
            requestSuggestions()
        }
    }

    private fun onTraceSettingChanged() {
        val enabled = preferences?.traceRecordingEnabled == true
        onTraceEnabledChanged(enabled)
    }

    // Settings already deleted the files; cancel pending delayed flushes and drop the
    // in-memory buffers so a later flush cannot resurrect cleared diagnostic or trace data.
    // enabled, the persisted preference and the focused field stay untouched; no events
    // are emitted here.
    private fun onDiagnosticCleared() {
        mainHandler.removeCallbacks(diagnosticFlushRunnable)
        mainHandler.removeCallbacks(traceFlushRunnable)
        diagnosticLog?.clear()
        traceRecorder?.clear()
    }

    private fun onTraceEnabledChanged(enabled: Boolean) {
        val recorder = traceRecorder ?: return
        if (enabled == traceEnabled) return
        if (enabled) {
            traceEnabled = true
            recorder.enabled = true
            refreshTraceSink()
            startTraceField()
        } else {
            if (traceActive && !traceSuppressed) {
                recordTrace(EditorTraceEvent(TraceAction.STOP))
            }
            mainHandler.removeCallbacks(traceFlushRunnable)
            if (!traceSuppressed) recorder.flush()
            recorder.enabled = false
            traceEnabled = false
            traceActive = false
            traceFieldStarted = false
            traceFieldConnection = null
            refreshTraceSink()
        }
    }

    private fun applyPersonalData() {
        val packId = activePack?.id ?: return
        val bloodEngine = engine ?: return
        if (bloodEngine.status != BloodEngine.Status.READY) return
        // Persist pending learning before reloading so a field change never drops dirty rows.
        flushLearning()
        mainHandler.removeCallbacks(learningSaveRunnable)
        val words = UserLexiconStore.load(filesDir, packId)
        reloadLearning(packId)
        session.invalidateRequestCache()
        bloodEngine.replayPersonal(words, replayEntries()) {
            if (destroyed || engine !== bloodEngine) return@replayPersonal
            if (activePack?.id != packId) return@replayPersonal
            requestSuggestions()
        }
    }

    // The live learning switch: turning it off persists dirty rows without deleting
    // anything and disables engine personalization; turning it on restores
    // personalization for a normal field and replays the stored data.
    private fun onLearningEnabledChanged(enabled: Boolean) {
        pendingUndo = null
        if (!enabled) {
            flushLearning()
            engine?.setPersonalization(false)
            return
        }
        val allowed = personalizationAllowed()
        engine?.setPersonalization(allowed)
        if (allowed) applyPersonalData()
    }

    private fun personalizationAllowed(): Boolean =
        LearningPolicy.personalizationAllowed(
            learningEnabled,
            session.flags,
            fieldInputType,
            fieldImeOptions,
        )

    // Replay uses the decayed weight as of today, never the raw stored count.
    private fun replayEntries(): List<LearningEntry> =
        LearningStore.entriesForReplay(
            learningEntries,
            LearningStore.currentEpochDay(),
            learningBlocked,
        )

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
        renderSuggestions()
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
        beginField(attribute, restarting)
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        refreshSettings()
        beginField(info, restarting)
        session.syncSelection()
        refreshPackIfChanged()
        requestSuggestions()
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
        finishConnectionComposition(currentInputConnection)
    }

    private fun finishConnectionComposition(connection: InputConnection?) {
        try {
            connection?.finishComposingText()
        } catch (e: RuntimeException) {
            // No active editor connection; nothing to finish.
        }
    }

    private fun beginField(info: EditorInfo?, restarting: Boolean) {
        if (!fieldStart.shouldReset(currentInputConnection, restarting)) return
        pendingUndo = null
        fieldInputType = info?.inputType ?: 0
        fieldImeOptions = info?.imeOptions ?: 0
        val privateField = TracePrivacy.isPasswordField(fieldInputType, fieldImeOptions)
        if (privateField) {
            // Drop the trace sink and any pending flush before touching the private field;
            // no START/STOP or flush is emitted while it stays focused.
            traceSuppressed = true
            traceActive = false
            traceFieldStarted = false
            traceFieldConnection = null
            mainHandler.removeCallbacks(traceFlushRunnable)
            refreshTraceSink()
        }
        finishHostComposition()
        capsTraits = CapsTraits.from(fieldImeOptions, fieldInputType)
        session.resetField(EditorFlags.from(fieldImeOptions, fieldInputType))
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        engine?.clearCache()
        // Password/number_password/no-personalized fields and a switched-off learning
        // toggle both disable engine personalization for the whole field.
        val personalize = personalizationAllowed()
        engine?.setPersonalization(personalize)
        val bloodEngine = engine
        if (bloodEngine != null && bloodEngine.status == BloodEngine.Status.READY && personalize) {
            applyPersonalData()
        }
        keyboardView?.setSettings(settings)
        keyboardView?.resetState()
        renderSuggestions()
        refreshAutoCapitalize()
        if (!privateField) {
            traceSuppressed = false
            refreshTraceSink()
            startTraceField()
        }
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
        val selected = hasSelection ?: session.hasSelection()
        val before = textBeforeCursor(connection, TextContextParser.LOOKBEHIND_CHARS)
        view.applyAutoCapitalize(!selected && capsTraits.activeAt(before))
    }

    private fun refreshSettings() {
        val loaded = preferences?.load() ?: KeyboardSettings()
        val learning = preferences?.learningEnabled ?: true
        if (learning != learningEnabled) {
            learningEnabled = learning
            onLearningEnabledChanged(learning)
        }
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
            finishConnectionComposition(currentInputConnection)
            session.resetField(session.flags)
            session.autocorrectEnabled = loaded.autocorrect
            session.suggestionsEnabled = false
            session.cancelPending()
            renderSuggestions()
        } else if (!previous.suggestions) {
            renderSuggestions()
        }
        if (loaded.activePack != previous.activePack) {
            refreshPackIfChanged()
        }
    }

    private fun endField() {
        finishHostComposition()
        flushLearning()
        traceActive = false
        traceFieldStarted = false
        traceFieldConnection = null
        fieldStart.clear()
        pendingUndo = null
        fieldInputType = 0
        fieldImeOptions = 0
        engine?.setPersonalization(learningEnabled)
        capsTraits = CapsTraits(CapsMode.NONE)
        session.resetField(EditorFlags())
        engine?.clearCache()
        keyboardView?.resetState()
        renderSuggestions()
    }

    override fun onCommitText(text: String) {
        val connection = currentInputConnection ?: return
        pendingUndo = null
        if (session.flags.noSuggestions || !settings.suggestions) {
            connection.commitText(text, 1)
            if (!settings.suggestions) {
                session.cancelPending()
                renderSuggestions()
            }
            recordTrace(EditorTraceEvent(TraceAction.COMMIT, char = text, kind = "direct"))
            refreshAutoCapitalize()
            return
        }
        val isLetter = text.length == 1 && TextContextParser.isWordChar(text[0], packRules)
        if (isLetter) {
            session.commitLetter(text)
            refreshAutoCapitalize()
        } else {
            session.syncSelection()
            val hadSelection = session.hasSelection(syncIfUnknown = false)
            val previousWords = if (hadSelection) null else learningPrevWords(connection)
            val outcome = session.commitBoundary(text)
            if (!outcome.hadSelection && previousWords != null) {
                if (outcome.word.isNotEmpty()) {
                    applyLearning(
                        LearningPolicy.commitUpdates(
                            outcome.word,
                            previousWords.first,
                            previousWords.second,
                        ),
                    )
                    confirmPromotion(outcome.word)
                }
            }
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
        session.onUpdateSelection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        refreshAutoCapitalize()
    }

    override fun onDeleteBackward() {
        val connection = currentInputConnection ?: return
        val pending = pendingUndo
        pendingUndo = null
        if (pending != null) {
            // Read the real text before the cursor before deleting so the undo only
            // fires when the first backspace removes the just-inserted chip text.
            val before = textBeforeCursor(connection, pending.insertedText.length)
            val updates = LearningUndo.decide(pending, LearningUndo.Signal.BACKSPACE, before)
            if (updates.isNotEmpty()) applyUndoPenalty(updates)
        }
        session.deleteBackward()
        refreshAutoCapitalize()
    }

    // Reverts the +TAP_DELTA reinforcement of an undone chip and replays personalization
    // so the engine does not keep the old weight. The replay is O(words + rows) on the
    // engine thread and only runs on this rare undo.
    private fun applyUndoPenalty(updates: List<LearningPolicy.LearningUpdate>) {
        val today = LearningStore.currentEpochDay()
        var changed = false
        for (update in updates) {
            val updated = LearningStore.penalize(
                learningEntries,
                update.prev2,
                update.prev1,
                update.next,
                update.delta,
                nowEpochDay = today,
                blockedWords = learningBlocked,
            )
            if (updated != learningEntries) {
                learningEntries = updated
                changed = true
            }
        }
        if (!changed) return
        learningDirty = true
        mainHandler.removeCallbacks(learningSaveRunnable)
        mainHandler.postDelayed(learningSaveRunnable, LEARNING_SAVE_DEBOUNCE_MS)
        applyPersonalData()
    }

    /**
     * Moves the caret by [steps] characters from a horizontal slide over the spacebar.
     * Selection/cache synchronization and cursor math live in EditorSession; unknown
     * selection or rejected edits fall back to DPAD key events and resync afterwards.
     */
    override fun onCursorMove(steps: Int) {
        if (steps == 0) return
        if (currentInputConnection == null) return
        pendingUndo = null
        session.moveCursor(steps)
        refreshAutoCapitalize()
    }

    override fun onEditorAction() {
        val connection = currentInputConnection
        pendingUndo = null
        val hadSelection = session.hasSelection()
        val previousWords = if (connection != null && !hadSelection) {
            learningPrevWords(connection)
        } else {
            null
        }
        val pendingWord = session.onEnter()
        if (pendingWord != null) {
            connection?.commitText(pendingWord, 1)
            if (!hadSelection && previousWords != null) {
                applyLearning(
                    LearningPolicy.commitUpdates(pendingWord, previousWords.first, previousWords.second),
                )
                confirmPromotion(pendingWord)
            }
        }
        renderSuggestions()
        if (!sendDefaultEditorAction(true)) {
            currentInputConnection?.commitText("\n", 1)
        }
        requestSuggestions()
        refreshAutoCapitalize()
    }

    override fun onSuggestionSelected(index: Int) {
        val connection = currentInputConnection ?: return
        val chip = shownChips.getOrNull(index) ?: return
        if (!session.isCurrentChip(chip)) return
        pendingUndo = null
        if (chip.kind == SuggestionKind.ADD_WORD) {
            if (!session.hasSelection()) handleAddWordChip(chip)
            return
        }
        val hasSelected = session.hasSelection()
        val previousWords = if (hasSelected) null else learningPrevWords(connection)
        var appliedUpdates: List<LearningPolicy.LearningUpdate> = emptyList()
        val outcome = session.tapChip(chip) { applied ->
            previousWords?.let {
                val updates = LearningPolicy.tapUpdates(applied.text, it.first, it.second)
                appliedUpdates = updates
                applyLearning(updates)
            }
        }
        pendingUndo = when {
            appliedUpdates.isEmpty() -> null
            outcome is ChipApplyOutcome.Replaced -> LearningUndo.Pending(appliedUpdates, outcome.text)
            outcome is ChipApplyOutcome.Inserted -> LearningUndo.Pending(appliedUpdates, outcome.text)
            else -> null
        }
        refreshAutoCapitalize()
    }

    override fun onWordMenuItemSelected(index: Int) {
        val item = session.wordMenu.getOrNull(index) ?: return
        if (!session.isCurrentMenuItem(item)) return
        // The view closes the menu locally on dismiss; nothing to apply here.
        if (item.kind == WordMenuItemKind.DISMISS) return
        if (item.kind == WordMenuItemKind.ADD_WORD) {
            if (session.hasSelection()) return
            pendingUndo = null
            handleAddWordMenuItem(item)
            return
        }
        val connection = currentInputConnection ?: return
        pendingUndo = null
        val hasSelected = session.hasSelection()
        val previousWords = if (hasSelected) null else learningPrevWords(connection)
        var appliedUpdates: List<LearningPolicy.LearningUpdate> = emptyList()
        val outcome = session.tapWordMenuItem(item) { applied ->
            previousWords?.let {
                val updates = LearningPolicy.tapUpdates(applied.text, it.first, it.second)
                appliedUpdates = updates
                applyLearning(updates)
            }
        }
        pendingUndo = when {
            appliedUpdates.isEmpty() -> null
            outcome is ChipApplyOutcome.Replaced -> LearningUndo.Pending(appliedUpdates, outcome.text)
            outcome is ChipApplyOutcome.Inserted -> LearningUndo.Pending(appliedUpdates, outcome.text)
            else -> null
        }
        refreshAutoCapitalize()
    }

    private fun canAddWord(): Boolean {
        if (activePack?.id == null) return false
        val bloodEngine = engine ?: return false
        if (!settings.suggestions) return false
        if (session.flags.noSuggestions || session.flags.noPersonalizedLearning) return false
        return bloodEngine.status == BloodEngine.Status.READY
    }

    private fun handleAddWordChip(chip: SuggestionChip) {
        if (!canAddWord()) return
        session.traceAddWord(chip)
        addWordToDictionary(chip.text)
    }

    private fun handleAddWordMenuItem(item: WordMenuItem) {
        if (!canAddWord()) return
        session.traceAddWordMenu(item)
        addWordToDictionary(item.text)
    }

    private fun addWordToDictionary(word: String) {
        val packId = activePack?.id ?: return
        val bloodEngine = engine ?: return
        val current = UserLexiconStore.load(filesDir, packId)
        val updated = UserLexiconStore.withWord(current, word)
        if (updated.size == current.size || !UserLexiconStore.save(filesDir, packId, updated)) {
            val reason = if (updated.size == current.size) 1 else 2
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = reason)
            requestSuggestions()
            return
        }
        // A manual add clears any promotion row so the word stays manual and is never
        // evicted by automatic promotion.
        if (!LearningPromotionStore.removeWord(
                filesDir,
                packId,
                word,
                LearningStore.currentEpochDay(),
            )
        ) {
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = 3)
        }
        session.cancelPending()
        renderSuggestions()
        bloodEngine.userAdd(word) {
            if (destroyed || engine !== bloodEngine) return@userAdd
            if (activePack?.id != packId) return@userAdd
            session.invalidateRequestCache()
            requestSuggestions()
        }
    }

    // One confirmation per committed word (boundary/Enter only; never chips, undo or
    // selection). The caller already gated on canLearn, READY engine, active pack and a
    // non-private field. A lexicon change reloads personalization in place, without
    // restarting the engine; promotion failures only emit a diagnostic.
    private fun confirmPromotion(word: String) {
        val packId = activePack?.id ?: return
        val bloodEngine = engine ?: return
        if (bloodEngine.status != BloodEngine.Status.READY) return
        val result = try {
            LearningPromotionStore.confirm(
                filesDir = filesDir,
                packId = packId,
                word = word,
                todayEpochDay = LearningStore.currentEpochDay(),
                knownInPack = bloodEngine.isKnown(word),
                onDiag = { event, value, detail -> recordDiag(event, value, detail) },
            )
        } catch (_: Throwable) {
            recordDiag(DiagEvent.LEARNING_FLUSH_FAILED)
            return
        }
        if (result.lexiconChanged) applyPersonalData()
    }

    private fun learningPrevWords(connection: InputConnection): Pair<String, String>? {
        if (!LearningPolicy.canLearn(
                learningEnabled,
                session.suggestionsEnabled,
                session.flags,
                fieldInputType,
                fieldImeOptions,
            )
        ) {
            return null
        }
        val bloodEngine = engine ?: return null
        if (bloodEngine.status != BloodEngine.Status.READY) return null
        if (activePack?.id == null) return null
        val before = textBeforeCursor(connection, TextContextParser.LOOKBEHIND_CHARS) ?: return null
        val context = TextContextParser.parse(before, packRules)
        return context.lastWord to context.prevWord
    }

    // Loads learning and blocklist for the pack and rewrites the file when it exists,
    // so legacy v1 migration and retention pruning are persisted on every reload path.
    private fun reloadLearning(packId: String): List<LearningEntry> {
        val blocked = LearningBlocklistStore.load(filesDir, packId).toSet()
        val entries = LearningStore.load(
            filesDir,
            packId,
            LearningStore.currentEpochDay(),
            blocked,
        )
        learningEntries = entries
        learningBlocked = blocked
        learningPackId = packId
        learningDirty = false
        if (LearningStore.fileFor(filesDir, packId)?.isFile == true) {
            learningDirty = true
            flushLearning()
        }
        return entries
    }

    private fun applyLearning(updates: List<LearningPolicy.LearningUpdate>) {
        if (updates.isEmpty()) return
        val bloodEngine = engine ?: return
        if (bloodEngine.status != BloodEngine.Status.READY) return
        val today = LearningStore.currentEpochDay()
        var changed = false
        for (update in updates) {
            if (!LearningStore.isLearnableWord(update.next)) continue
            if (!LearningStore.isLearnableWord(update.prev1)) continue
            if (update.prev2.isNotEmpty() && !LearningStore.isLearnableWord(update.prev2)) continue
            if (LearningStore.isBlocked(update.prev2, update.prev1, update.next, learningBlocked)) continue
            val updated = LearningStore.record(
                learningEntries,
                update.prev2,
                update.prev1,
                update.next,
                update.delta,
                nowEpochDay = today,
                blockedWords = learningBlocked,
            )
            if (updated != learningEntries) {
                learningEntries = updated
                changed = true
            }
            bloodEngine.learn(update.prev2, update.prev1, update.next, update.delta)
        }
        if (changed) {
            learningDirty = true
            mainHandler.removeCallbacks(learningSaveRunnable)
            mainHandler.postDelayed(learningSaveRunnable, LEARNING_SAVE_DEBOUNCE_MS)
        }
    }

    private fun flushLearning() {
        mainHandler.removeCallbacks(learningSaveRunnable)
        if (!learningDirty) return
        val packId = activePack?.id ?: return
        if (packId != learningPackId) return
        if (LearningStore.save(filesDir, packId, learningEntries, LearningStore.currentEpochDay())) {
            learningDirty = false
        } else {
            recordDiag(DiagEvent.LEARNING_FLUSH_FAILED)
        }
    }

    override fun onRequestNextInputMethod() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    override fun onSwitchLanguage() {
        val currentCatalog = catalog ?: return
        val currentId = activePack?.id ?: settings.activePack
        val nextId = PackStore.nextActiveId(filesDir, currentCatalog, currentId) ?: return
        val updated = settings.copy(activePack = nextId)
        if (updated != settings) {
            settings = updated
            preferences?.save(settings)
        }
        if (nextId == activePack?.id) return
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
        if (!shouldHideImeNavBar(Build.VERSION.SDK_INT)) return
        window?.window?.insetsController?.hide(WindowInsets.Type.captionBar())
    }

    private fun textBeforeCursor(connection: InputConnection?, length: Int): String? {
        if (connection == null) return null
        return try {
            connection.getTextBeforeCursor(length, 0)?.toString()
        } catch (e: RuntimeException) {
            null
        }
    }

    private fun showStrip(slots: List<SuggestionSlot>, unknownWord: UnknownWordState?) {
        val normalized = List(SuggestionStrip.SLOT_COUNT) { index ->
            slots.getOrNull(index) ?: SuggestionSlot.Empty
        }
        shownChips = normalized.map { slot -> (slot as? SuggestionSlot.Chip)?.chip }
        keyboardView?.setSuggestionStrip(normalized, unknownWord)
    }

    private fun renderSuggestions() {
        val unknown = session.unknownWord
        showStrip(stripSlots(session.chips, unknown), unknown)
    }

    private fun requestSuggestions() {
        if (destroyed) return
        session.requestSuggestions()
    }

    companion object {
        const val ACTION_USER_DATA_CHANGED = "primigenum.blood.keyboard.USER_DATA_CHANGED"
        const val ACTION_TRACE_SETTING_CHANGED = "primigenum.blood.keyboard.TRACE_SETTING_CHANGED"
        const val ACTION_DIAGNOSTIC_CLEARED = "primigenum.blood.keyboard.DIAGNOSTIC_CLEARED"
        const val LEARNING_SAVE_DEBOUNCE_MS = 750L
        private const val DIAG_FLUSH_DEBOUNCE_MS = 750L
        private const val TRACE_FLUSH_DEBOUNCE_MS = 750L

        // Fixed callback ids carried in detail on EDITOR_CALLBACK_FAILED.
        private const val DIAG_EDITOR_TEXT_BEFORE = 1
        private const val DIAG_EDITOR_TEXT_AFTER = 2
        private const val DIAG_EDITOR_SELECTED_TEXT = 3
        private const val DIAG_EDITOR_EXTRACTED_SELECTION = 4
        private const val DIAG_EDITOR_SET_COMPOSING_TEXT = 5
        private const val DIAG_EDITOR_SET_COMPOSING_REGION = 6
        private const val DIAG_EDITOR_FINISH_COMPOSING_TEXT = 7
        private const val DIAG_EDITOR_COMMIT_TEXT = 8
        private const val DIAG_EDITOR_DELETE_SURROUNDING_TEXT = 9
        private const val DIAG_EDITOR_SET_SELECTION = 10
        private const val DIAG_EDITOR_SEND_DPAD = 11
        private const val DIAG_EDITOR_SEND_DELETE_KEY = 12
    }
}
