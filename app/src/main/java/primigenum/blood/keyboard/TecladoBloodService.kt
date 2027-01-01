package primigenum.blood.keyboard

import android.annotation.TargetApi
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.abs

// EditorSession consumes only the selection offsets from ExtractedText, never the text.
// Bounding the request makes hosts that honor the hints return a small window instead of
// the whole document; hosts that ignore the hints still yield correct offsets because
// only startOffset/selectionStart/selectionEnd are read.
internal const val EXTRACTED_TEXT_HINT_MAX_CHARS = 4096
internal const val EXTRACTED_TEXT_HINT_MAX_LINES = 1

// ADD_WORD_FAILED value codes (the detail carries the local pre-check sub-reason).
internal const val ADD_WORD_REASON_UNCHANGED = 1
internal const val ADD_WORD_REASON_SAVE_FAILED = 2
internal const val ADD_WORD_REASON_PROMOTION_FAILED = 3
internal const val ADD_WORD_REASON_ENGINE_REJECTED = 4
internal const val ADD_WORD_REASON_ENGINE_NOOP = 5
internal const val ADD_WORD_REASON_REVERT_FAILED = 6

internal fun extractedSelectionOffsets(
    startOffset: Int,
    selectionStart: Int,
    selectionEnd: Int,
): EditorExtract? {
    val start = startOffset + selectionStart
    val end = startOffset + selectionEnd
    if (start < 0 || end < 0) return null
    return EditorExtract(start, end)
}

class TecladoBloodService : InputMethodService(), BloodKeyboardView.Listener {

    private var keyboardView: BloodKeyboardView? = null
    private var engine: BloodEngine? = null
    private var suggestionEngine: SuggestionEngine? = null
    private var promotionQueue: PromotionQueue? = null
    private var catalog: Catalog? = null
    private var activePack: InstalledPack? = null
    private var packRules: PackRules? = null
    // Last applied installed-pack digest and multi-pack known-word index; reused by
    // preparePack when no installed pack signature changed.
    private var installedKnownDigest: String? = null
    private var installedKnownIndex: InstalledKnownWords? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var destroyed = false
    private var startupExecutor: ExecutorService? = null
    private var startupGeneration = 0L
    private var packScanInFlight = false
    // Selection (requested active pack + enabled set) the pending preparation resolves.
    private var pendingSelection: PackSelection.State? = null
    // Language key presses before the initial catalog/pack preparation completes.
    private var pendingLanguageSwitch = false
    private var shownChips: List<SuggestionChip?> = emptyList()
    private var settings = KeyboardSettings()
    private var capsTraits: CapsTraits = CapsTraits(CapsMode.NONE)
    private var preferences: KeyboardPreferences? = null
    private var diagnosticLog: DiagnosticLog? = null
    private var diagnosticExecutor: ExecutorService? = null
    private val diagnosticFlushRunnable = Runnable { diagnosticLog?.flush() }
    private var traceRecorder: TraceRecorder? = null
    private var traceExecutor: ExecutorService? = null
    private var traceEnabled: Boolean = false
    private var traceSuppressed: Boolean = false
    private var traceActive: Boolean = false
    // True between beginField and endField (a field context is open), independent of
    // whether tracing is enabled; START/STOP segments follow this plus the trace flags.
    private var fieldActive: Boolean = false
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
            val request = ExtractedTextRequest().apply {
                flags = 0
                hintMaxChars = EXTRACTED_TEXT_HINT_MAX_CHARS
                hintMaxLines = EXTRACTED_TEXT_HINT_MAX_LINES
            }
            val extracted = try {
                connection.getExtractedText(request, 0)
            } catch (e: RuntimeException) {
                recordDiag(DiagEvent.EDITOR_CALLBACK_FAILED, detail = DIAG_EDITOR_EXTRACTED_SELECTION)
                null
            } ?: return null
            return extractedSelectionOffsets(
                extracted.startOffset,
                extracted.selectionStart,
                extracted.selectionEnd,
            )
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

        override fun commitText(text: CharSequence): Boolean {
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
    private val personalizationSync = PersonalizationSync()
    private val preferencesListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSettings()
    }
    private var learning: LearningPersistence? = null
    private var learningExecutor: ExecutorService? = null
    private var learningEnabled = true
    private var fieldInputType = 0
    private var fieldImeOptions = 0
    private var pendingUndo: LearningUndo.Pending? = null
    private var addWordNotice: AddWordNotice? = null
    private var addWordNoticeRunnable: Runnable? = null
    private val learningSaveRunnable = Runnable { flushLearning() }
    private var userDataReceiver: BroadcastReceiver? = null
    private var lifecycleMarker: LifecycleMarker? = null

    override fun onCreate() {
        super.onCreate()
        val diagExecutor = newDaemonExecutor("blood-diag")
        diagnosticExecutor = diagExecutor
        val diag = DiagnosticLog(filesDir, ioExecutor = diagExecutor)
        // Queued before any debounced flush on this FIFO executor, so the merge of
        // events.tsv lands before the first write; APP_START recorded below survives.
        diag.loadAsync()
        diagnosticLog = diag
        val lifecycle = LifecycleMarker(filesDir)
        lifecycleMarker = lifecycle
        val dirtySession = lifecycle.beginSession()
        recordDiag(
            DiagEvent.APP_START,
            value = appVersionCode(),
            detail = AppStartInfo.encode(dirtySession, lastExitReason()),
        )
        val learnExecutor = newDaemonExecutor("blood-learning")
        learningExecutor = learnExecutor
        learning = LearningPersistence(
            filesDir = filesDir,
            executor = learnExecutor,
            postToMain = { runnable -> mainHandler.post(runnable) },
            onDiag = { event, value, detail -> recordDiag(event, value, detail) },
        )
        preferences = KeyboardPreferences.open(this)
        settings = preferences?.load() ?: KeyboardSettings()
        learningEnabled = preferences?.learningEnabled ?: true
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        preferences?.sharedPreferences?.registerOnSharedPreferenceChangeListener(preferencesListener)
        registerUserDataReceiver()
        promotionQueue = PromotionQueue(
            postToMain = { runnable -> mainHandler.post(runnable) },
            onDiag = { event, value, detail -> recordDiag(event, value, detail) },
        )
        startupExecutor = newDaemonExecutor("blood-start")
        schedulePackPreparation(initial = true)
        initTraceRecorder()
    }

    /**
     * Host warning is best effort: only the unknown-word chars ([spanLength] leading
     * chars of [text]) get a standard UnderlineSpan plus a danger ForegroundColorSpan
     * (the active theme's wordUnderline); any trailing boundary text stays plain, and
     * hosts may ignore the spans. Any span failure falls back to plain text so
     * composing never breaks.
     */
    private fun styleComposingText(text: String, underline: Boolean, spanLength: Int): CharSequence {
        val end = spanLength.coerceIn(0, text.length)
        if (!underline || text.isEmpty() || end == 0) return text
        return try {
            val danger = KeyboardPalettes.forTheme(settings.theme).wordUnderline
            val styled = SpannableStringBuilder(text)
            styled.setSpan(
                UnderlineSpan(),
                0,
                end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            styled.setSpan(
                ForegroundColorSpan(danger),
                0,
                end,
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

    private fun startEngine(installed: InstalledPack?, rules: PackRules?, extraKnown: InstalledKnownWords?) {
        packRules = rules
        val bloodEngine = BloodEngine(
            postToMain = { runnable -> mainHandler.post(runnable) },
            onDiag = { event, value, detail -> recordDiag(event, value, detail) },
        )
        bloodEngine.setExtraKnownWords(extraKnown)
        engine = bloodEngine
        personalizationSync.bind(bloodEngine)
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
            applyPersonalData()
        }
    }

    private data class PackPreparation(
        val catalog: Catalog?,
        val installed: InstalledPack?,
        val rules: PackRules?,
        val installedDigest: String,
        val extraKnown: InstalledKnownWords?,
    )

    /**
     * Hot-start preparation off the main thread: catalog, installed pack scan and rules
     * parse run on the blood-start FIFO executor; only the result is applied on main.
     * The monotonic token and destroyed flag make an obsolete or post-destroy result a
     * no-op before it can create an engine or overwrite catalog/pack state.
     */
    private fun schedulePackPreparation(initial: Boolean) {
        val executor = startupExecutor ?: return
        val token = ++startupGeneration
        val selection = PackSelection.State(settings.activePack, settings.enabledPackIds)
        val baseCatalog = if (initial) null else catalog
        val knownDigest = installedKnownDigest
        val knownIndex = installedKnownIndex
        packScanInFlight = true
        pendingSelection = selection
        try {
            executor.execute {
                val prepared = preparePack(
                    baseCatalog,
                    selection.activePack,
                    selection.enabledPackIds,
                    knownDigest,
                    knownIndex,
                )
                mainHandler.post { applyPackPreparation(token, initial, prepared) }
            }
        } catch (_: Throwable) {
            // Executor rejected (shutdown): keep the current state without a scan.
            if (token == startupGeneration) {
                packScanInFlight = false
                pendingSelection = null
            }
        }
    }

    private fun preparePack(
        baseCatalog: Catalog?,
        requestedActiveId: String?,
        enabledIds: Set<String>,
        previousKnownDigest: String?,
        previousKnownIndex: InstalledKnownWords?,
    ): PackPreparation {
        val loadedCatalog = baseCatalog ?: loadCatalog()
        var installed: InstalledPack? = null
        var digest = ""
        var extraKnown: InstalledKnownWords? = null
        try {
            if (loadedCatalog != null) {
                val installedPacks = PackStore.installedPacks(filesDir, loadedCatalog)
                // Resolve the pack to load from settings, installed packs and catalog
                // order so stale active_pack state can never load a disabled pack.
                val resolvedId = PackSelection.resolveActive(
                    installedPacks.map { it.id },
                    loadedCatalog.packs.map { it.id },
                    enabledIds,
                    requestedActiveId,
                )
                installed = installedPacks.firstOrNull { it.id == resolvedId }
                digest = installedPacksDigest(installedPacks)
                extraKnown = if (digest == previousKnownDigest && previousKnownIndex != null) {
                    previousKnownIndex
                } else {
                    InstalledKnownWords.fromPackDirectories(installedPacks.map { it.dir })
                }
            }
        } catch (_: Throwable) {
            installed = null
            digest = ""
            extraKnown = null
        }
        val rules = installed?.let { PackRules.load(File(it.dir, PackRules.RULES_FILE)) }
        return PackPreparation(loadedCatalog, installed, rules, digest, extraKnown)
    }

    private fun applyPackPreparation(token: Long, initial: Boolean, prepared: PackPreparation) {
        if (destroyed || token != startupGeneration) return
        packScanInFlight = false
        pendingSelection = null
        // Keep the persisted active pack in step with the resolved one; stale or
        // inconsistent settings (e.g. a disabled active pack) are corrected here.
        prepared.installed?.id?.let { persistActivePack(it) }
        if (initial) {
            catalog = prepared.catalog
            installedKnownDigest = prepared.installedDigest
            installedKnownIndex = prepared.extraKnown
            startEngine(prepared.installed, prepared.rules, prepared.extraKnown)
            retryPendingLanguageSwitch()
            return
        }
        prepared.catalog?.let { catalog = it }
        val installed = prepared.installed
        if (installed?.signature == activePack?.signature && installed?.layout == activePack?.layout) {
            keyboardView?.setHasDictionary(installed != null)
            applyInstalledKnownWords(prepared)
            return
        }
        installedKnownDigest = prepared.installedDigest
        installedKnownIndex = prepared.extraKnown
        clearAddWordNotice()
        flushLearning()
        learning?.resetForPackChange()
        pendingUndo = null
        val previous = engine
        engine = null
        personalizationSync.bind(null)
        suggestionEngine = null
        previous?.close()
        val safe = finishConnectionComposition(currentInputConnection)
        session.resetField(session.flags, keepHostCompositionFlags = !safe)
        renderSuggestions()
        keyboardView?.setLayout(installed?.layout ?: LayoutRegistry.FALLBACK_ID)
        keyboardView?.resetState()
        startEngine(installed, prepared.rules, prepared.extraKnown)
        refreshAutoCapitalize()
    }

    // Installed packs can change while the active pack stays the same (importing or
    // deleting another language). Swapping the first-known index in place keeps the
    // engine and active pack, but clears cached known flags and refreshes what is shown.
    private fun applyInstalledKnownWords(prepared: PackPreparation) {
        val previousDigest = installedKnownDigest
        val previousIndex = installedKnownIndex
        installedKnownDigest = prepared.installedDigest
        installedKnownIndex = prepared.extraKnown
        if (prepared.installedDigest == previousDigest && prepared.extraKnown === previousIndex) {
            return
        }
        val bloodEngine = engine ?: return
        bloodEngine.setExtraKnownWords(prepared.extraKnown)
        session.invalidateRequestCache()
        renderSuggestions()
        requestSuggestions()
    }

    // Replays a language key press captured while catalog was still null. Clears the
    // flag first so the replayed onSwitchLanguage() cannot re-arm it (no recursion),
    // and does nothing when the catalog failed so the retry never loops.
    private fun retryPendingLanguageSwitch() {
        if (!pendingLanguageSwitch || catalog == null) return
        pendingLanguageSwitch = false
        onSwitchLanguage()
    }

    /**
     * Re-reads the active pack on keyboard show and settings changes; activating, importing
     * or deleting a pack replaces the engine (closing the old one so stale results are dropped)
     * and resets the layout, composing region, word state, chips and capitalization.
     */
    private fun refreshPackIfChanged() {
        // A pending preparation already covers this selection and will apply its result
        // on main, so re-showing the keyboard while it runs must not queue a duplicate scan.
        val selection = PackSelection.State(settings.activePack, settings.enabledPackIds)
        if (packScanInFlight && pendingSelection == selection) return
        schedulePackPreparation(initial = false)
    }

    /** Persists the resolved active pack; an already stored value is a no-op. */
    private fun persistActivePack(packId: String) {
        val updated = settings.copy(activePack = packId)
        if (updated == settings) return
        settings = updated
        preferences?.save(settings)
    }

    /** Installed pack ids in catalog order; an unreadable pack is skipped, never fatal. */
    private fun installedPackIds(currentCatalog: Catalog): List<String> = try {
        PackStore.installedPacks(filesDir, currentCatalog).map { it.id }
    } catch (_: Throwable) {
        emptyList()
    }

    override fun onDestroy() {
        // Record the service teardown before any state is torn down: the diagnostic
        // event carries only the app version code and the live field/trace bitmask,
        // and an open trace segment is closed with STOP reason "destroy" so its file
        // does not end mid-segment.
        recordDiag(
            DiagEvent.SERVICE_DESTROY,
            value = appVersionCode(),
            detail = ServiceDestroyReason.code(fieldActive, traceActive, traceSuppressed),
        )
        lifecycleMarker?.endSessionClean()
        lifecycleMarker = null
        if (traceActive && traceEnabled && !traceSuppressed) {
            recordTrace(EditorTraceEvent(TraceAction.STOP, stopReason = "destroy"))
        }
        destroyed = true
        startupGeneration++
        packScanInFlight = false
        pendingSelection = null
        pendingLanguageSwitch = false
        flushLearning()
        learning?.close()
        learning = null
        // Queued saves keep running on the worker; shutdown lets them finish without
        // blocking the main thread while rejecting new work.
        learningExecutor?.shutdown()
        learningExecutor = null
        unregisterUserDataReceiver()
        shownChips = emptyList()
        clearAddWordNotice()
        preferences?.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(preferencesListener)
        preferences = null
        promotionQueue?.shutdown()
        promotionQueue = null
        engine?.close()
        engine = null
        personalizationSync.bind(null)
        suggestionEngine = null
        activePack = null
        packRules = null
        keyboardView = null
        mainHandler.removeCallbacks(traceFlushRunnable)
        if (!traceSuppressed) traceRecorder?.flush()
        // Queued flush runs on the existing worker; shutdown lets it finish without
        // blocking the main thread while rejecting new work.
        traceExecutor?.shutdown()
        traceExecutor = null
        traceRecorder = null
        traceEnabled = false
        traceActive = false
        traceSuppressed = false
        fieldActive = false
        session.traceSink = null
        mainHandler.removeCallbacks(diagnosticFlushRunnable)
        diagnosticLog?.flush()
        diagnosticLog = null
        diagnosticExecutor?.shutdown()
        diagnosticExecutor = null
        startupExecutor?.shutdown()
        startupExecutor = null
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

    // API 30+ only: the latest recorded process exit reason collapsed to a closed
    // token; unknown API level, missing history or any platform failure yields UNKNOWN.
    @TargetApi(30)
    private fun lastExitReason(): String {
        if (Build.VERSION.SDK_INT < 30) return "UNKNOWN"
        return try {
            val manager = getSystemService(ActivityManager::class.java) ?: return "UNKNOWN"
            val latest = manager.getHistoricalProcessExitReasons(packageName, 0, 1)
                .maxByOrNull { it.timestamp } ?: return "UNKNOWN"
            exitReasonName(latest.reason)
        } catch (_: Throwable) {
            "UNKNOWN"
        }
    }

    @TargetApi(30)
    private fun exitReasonName(reason: Int): String = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH_NATIVE"
        ApplicationExitInfo.REASON_ANR -> "ANR"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "LOW_MEMORY"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "USER_REQUESTED"
        ApplicationExitInfo.REASON_USER_STOPPED -> "USER_STOPPED"
        ApplicationExitInfo.REASON_SIGNALED -> "SIGNALED"
        ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "PACKAGE_UPDATED"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE -> "PACKAGE_STATE_CHANGE"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "PERMISSION_CHANGE"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "EXCESSIVE_RESOURCE_USAGE"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "INITIALIZATION_FAILURE"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "DEPENDENCY_DIED"
        ApplicationExitInfo.REASON_EXIT_SELF -> "EXIT_SELF"
        ApplicationExitInfo.REASON_FREEZER -> "FREEZER"
        ApplicationExitInfo.REASON_OTHER -> "OTHER"
        else -> "UNKNOWN"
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
    // once off the main thread with a self-contained header and the session sink is only
    // attached while recording is enabled for a non-password field.
    private fun newDaemonExecutor(name: String): ExecutorService =
        Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, name).apply { isDaemon = true }
        }

    private fun initTraceRecorder() {
        val executor = newDaemonExecutor("blood-traces")
        val recorder = TraceRecorder(
            filesDir = filesDir,
            header = TraceHeader(
                appVersionName(),
                appVersionCode(),
                Build.VERSION.SDK_INT,
                Build.SUPPORTED_ABIS.firstOrNull() ?: "",
            ),
            ioExecutor = executor,
        )
        traceExecutor = executor
        // Load off the main thread: any tracing before the load finishes is merged
        // after the disk events in the recorder.
        recorder.loadAsync()
        val enabled = preferences?.traceRecordingEnabled == true
        recorder.enabled = enabled
        traceRecorder = recorder
        traceEnabled = enabled
        traceSuppressed = false
        traceActive = false
        fieldActive = false
        refreshTraceSink()
    }

    private fun traceState(event: EditorTraceEvent): TraceState {
        val packName = activePack?.let { "${it.id} ${it.version}" }.orEmpty()
        val engineName = engine?.status?.name.orEmpty()
        // RESULT/HOST/STOP/WORD_MENU/CHIP_DROPPED carry no field snapshot: build their
        // state without reading the editor (no extra IPC/reads while tracing).
        if (event.action == TraceAction.RESULT || event.action == TraceAction.HOST ||
            event.action == TraceAction.STOP || event.action == TraceAction.WORD_MENU ||
            event.action == TraceAction.CHIP_DROPPED
        ) {
            return TraceState(
                textBefore = "",
                textAfter = "",
                word = event.word.orEmpty(),
                composition = event.composition.orEmpty(),
                prev1 = event.prev1.orEmpty(),
                prev2 = event.prev2.orEmpty(),
                request = event.request.orEmpty(),
                chips = event.chips.orEmpty(),
                pack = packName,
                engine = engineName,
                autocorrect = settings.autocorrect,
                suggestions = settings.suggestions,
                stripKinds = event.stripKinds.orEmpty(),
                unknownWord = event.unknownWord ?: false,
            )
        }
        if (event.action == TraceAction.START) {
            // START marks a segment, never the field text: an empty snapshot keeps it
            // read-free while still filling the session-derived fields.
            return TraceStateBuilder.build(
                editor = editor,
                session = session,
                pack = activePack,
                engine = engine,
                autocorrect = settings.autocorrect,
                suggestions = settings.suggestions,
                rules = packRules,
                snapshot = TraceTextSnapshot("", ""),
            )
        }
        val state = TraceStateBuilder.build(
            editor = editor,
            session = session,
            pack = activePack,
            engine = engine,
            autocorrect = settings.autocorrect,
            suggestions = settings.suggestions,
            rules = packRules,
            snapshot = event.textSnapshot,
        )
        // BOUNDARY/COMMIT capture the word before the session clears its composition;
        // the post-action snapshot would already parse an empty current word.
        return if (event.word != null) state.copy(word = event.word) else state
    }

    private fun recordTrace(event: EditorTraceEvent) {
        if (!traceEnabled || traceSuppressed) return
        val recorder = traceRecorder ?: return
        try {
            recorder.record(
                action = event.action,
                state = traceState(event),
                char = event.char,
                kind = event.kind,
                slot = event.slot,
                label = event.label,
                requestId = event.requestId,
                latencyMs = event.latencyMs,
                outcome = event.outcome,
                op = event.op,
                hostOk = event.hostOk,
                failed = event.failed,
                decision = event.decision,
                deleteCount = event.deleteCount,
                stopReason = event.stopReason,
                cancelReason = event.cancelReason,
                menuOpen = event.menuOpen,
                reason = event.reason,
                origin = event.origin,
                ignoreReason = event.ignoreReason,
                compositionLen = event.compositionLen,
                wordLen = event.wordLen,
                skippedReason = event.skippedReason,
                plainRewrite = event.plainRewrite,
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

    // One START per active normal field; FieldStartTracker already collapses the
    // onStartInput/onStartInputView pair, and enabling traces mid-field starts once.
    // Any previous segment is closed with STOP before the new START.
    private fun startTraceField() {
        if (!traceEnabled || traceSuppressed || !fieldActive) return
        if (traceActive) {
            recordTrace(EditorTraceEvent(TraceAction.STOP, stopReason = "field_end"))
        }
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
        val helper = learning
        // External clear/import rewrote the files: drop queued saves of the old state
        // so they cannot resurrect wiped rows, then reload from disk on the worker.
        helper?.invalidateForExternalChange()
        personalizationSync.invalidateExternal()
        val packId = activePack?.id
        if (packId == null) {
            helper?.resetForPackChange()
            return
        }
        val bloodEngine = engine
        if (bloodEngine == null ||
            bloodEngine.status != BloodEngine.Status.READY ||
            !personalizationAllowed()
        ) {
            reloadLearning(packId)
            return
        }
        applyPersonalData()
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
                recordTrace(EditorTraceEvent(TraceAction.STOP, stopReason = "disabled"))
            }
            mainHandler.removeCallbacks(traceFlushRunnable)
            if (!traceSuppressed) recorder.flush()
            recorder.enabled = false
            traceEnabled = false
            traceActive = false
            refreshTraceSink()
        }
    }

    // Full replay is gated by the applied snapshot: an unchanged field only flushes
    // pending rows and skips the lexicon read, learning reload and engine replay.
    private fun applyPersonalData(onDone: (() -> Unit)? = null): Boolean {
        val packId = activePack?.id ?: return false
        val bloodEngine = engine ?: return false
        if (bloodEngine.status != BloodEngine.Status.READY) return false
        if (!personalizationAllowed()) return false
        // Persist pending learning before a reload so a field change never drops dirty rows.
        flushLearning()
        mainHandler.removeCallbacks(learningSaveRunnable)
        personalizationSync.apply(
            packId = packId,
            loadWords = { id -> UserLexiconStore.load(filesDir, id) },
            reloadLearning = { id, onLoaded -> reloadLearning(id, onLoaded) },
            replayEntries = { replayEntries() },
            learnedCount = { learning?.entries?.size ?: 0 },
            isCurrent = {
                !destroyed && engine === bloodEngine && activePack?.id == packId &&
                    personalizationAllowed()
            },
            onCacheInvalidated = { session.invalidateRequestCache() },
            onDone = onDone ?: { requestSuggestions() },
        )
        return true
    }

    // The live learning switch: turning it off persists dirty rows without deleting
    // anything and disables engine personalization; turning it on restores
    // personalization for a normal field and replays the stored data.
    private fun onLearningEnabledChanged(enabled: Boolean) {
        clearAddWordNotice()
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
    private fun replayEntries(): List<LearningEntry> {
        val helper = learning ?: return emptyList()
        return LearningStore.entriesForReplay(
            helper.entries,
            LearningStore.currentEpochDay(),
            helper.blocked,
        )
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
        renderSuggestions()
        view.setAddWordNotice(addWordNotice)
        return view
    }

    // Keep the Canvas keyboard visible in landscape instead of the extract text screen.
    override fun onEvaluateFullscreenMode(): Boolean = false

    /**
     * Reports the keyboard top as content/visible inset so the transparent head-room
     * never resizes the app. Only the keyboard accepts touches while the menu is
     * closed (head-room touches reach the app); with the menu open the whole window
     * accepts touches so an outside tap closes it without hitting the app or a key.
     */
    override fun onComputeInsets(outInsets: InputMethodService.Insets) {
        super.onComputeInsets(outInsets)
        val view = keyboardView ?: return
        if (view.width <= 0 || view.height <= 0) return
        val windowInsets = ImeWindowGeometry.insets(
            menuOpen = view.modalOverlayOpen(),
            windowWidth = view.width,
            windowHeight = view.height,
            keyboardHeight = view.keyboardHeight(),
        )
        outInsets.contentTopInsets = windowInsets.contentTop
        outInsets.visibleTopInsets = windowInsets.visibleTop
        outInsets.touchableInsets = InputMethodService.Insets.TOUCHABLE_INSETS_REGION
        outInsets.touchableRegion.set(
            windowInsets.touchable.left.toInt(),
            windowInsets.touchable.top.toInt(),
            windowInsets.touchable.right.toInt(),
            windowInsets.touchable.bottom.toInt(),
        )
    }

    override fun onWordMenuVisibilityChanged(open: Boolean) {
        keyboardView?.requestLayout()
    }

    override fun onModalOverlayVisibilityChanged(open: Boolean) {
        keyboardView?.requestLayout()
    }

    override fun onWordMenuChanged(open: Boolean, reason: String, origin: String?) {
        session.traceWordMenu(open, reason, origin)
    }

    override fun onChipTapDropped(kind: String?, slot: Int?, reason: String) {
        session.traceChipDropped(kind, slot, reason)
    }

    override fun onKeyboardModeChanged() {
        clearAddWordNotice()
    }

    override fun onAddWordNoticeUndo() {
        val notice = AddWordNoticeLogic.consumeUndo(addWordNotice, SystemClock.uptimeMillis())
        clearAddWordNotice()
        if (notice == null) return
        undoAddedWord(notice)
    }

    // Shows the transient add notice and arms its self-clear; only the current notice
    // instance can clear itself so a superseded timer never removes a newer notice.
    private fun showAddWordNotice(notice: AddWordNotice) {
        clearAddWordNotice()
        addWordNotice = notice
        keyboardView?.setAddWordNotice(notice)
        val delay = (notice.expiresAtMs - SystemClock.uptimeMillis()).coerceAtLeast(0L)
        val runnable = Runnable { clearAddWordNoticeIf(notice) }
        addWordNoticeRunnable = runnable
        mainHandler.postDelayed(runnable, delay)
    }

    private fun clearAddWordNoticeIf(notice: AddWordNotice) {
        if (addWordNotice !== notice) return
        addWordNoticeRunnable = null
        addWordNotice = null
        keyboardView?.setAddWordNotice(null)
    }

    private fun clearAddWordNotice() {
        addWordNoticeRunnable?.let { mainHandler.removeCallbacks(it) }
        addWordNoticeRunnable = null
        if (addWordNotice == null) return
        addWordNotice = null
        keyboardView?.setAddWordNotice(null)
    }

    // Undo removes the notice's word from the user lexicon and promotion rows, then
    // replays personalization so the engine forgets it again and the strip can return to
    // the unknown-word state for that word.
    private fun undoAddedWord(notice: AddWordNotice) {
        if (destroyed) return
        if (activePack?.id != notice.packId) return
        val packId = notice.packId
        val word = notice.word
        val current = UserLexiconStore.load(filesDir, packId)
        val remaining = UserLexiconStore.withoutWord(current, word)
        if (remaining != current && !UserLexiconStore.save(filesDir, packId, remaining)) {
            recordDiag(
                DiagEvent.USER_DATA_SAVE_FAILED,
                value = UserDataManager.DIAG_VALUE_LEXICON_DELETE,
            )
        }
        if (!LearningPromotionStore.removeWord(
                filesDir,
                packId,
                word,
                LearningStore.currentEpochDay(),
            )
        ) {
            recordDiag(
                DiagEvent.USER_DATA_DELETE_FAILED,
                value = UserDataManager.DIAG_VALUE_LEXICON_DELETE,
            )
        }
        personalizationSync.invalidateLexicon()
        if (!applyPersonalData { restoreAfterUndo(word) }) restoreAfterUndo(word)
    }

    private fun restoreAfterUndo(word: String) {
        if (destroyed) return
        session.invalidateRequestCache()
        if (session.composition.isEmpty() && session.restoreUnknownWord(word)) return
        requestSuggestions()
    }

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
     * Closes and bounds the host composing region before the local session drops its
     * word, so the next write inserts at the cursor instead of rewriting a stale span.
     * A rejected finish or a span that survives finishComposingText (finishKeepsComposing)
     * still needs the bound even when the local composition is already empty.
     */
    private fun finishHostComposition() {
        if (session.composition.isEmpty() && !session.hostCompositionUnsafe) return
        finishConnectionComposition(currentInputConnection)
    }

    /**
     * Returns false only when the current connection could not be prepared for a direct
     * write (prepareHostForDirectWrite rejected), so the caller must keep the host
     * protection flags across a same-connection session reset.
     */
    private fun finishConnectionComposition(connection: InputConnection?): Boolean {
        if (connection == null) return true
        if (connection === currentInputConnection) {
            return session.prepareHostForDirectWrite()
        }
        return try {
            connection.finishComposingText()
            true
        } catch (e: RuntimeException) {
            // No active editor connection; nothing to finish.
            true
        }
    }

    private fun beginField(info: EditorInfo?, restarting: Boolean) {
        if (!fieldStart.shouldReset(currentInputConnection, restarting)) return
        clearAddWordNotice()
        fieldActive = true
        pendingUndo = null
        fieldInputType = info?.inputType ?: 0
        fieldImeOptions = info?.imeOptions ?: 0
        val privateField = TracePrivacy.isPasswordField(fieldInputType, fieldImeOptions)
        if (privateField) {
            // Close the previous normal-field segment before suppressing, so its START is
            // never left orphan; the STOP carries only the reason, never field text.
            if (traceActive && traceEnabled && !traceSuppressed) {
                recordTrace(EditorTraceEvent(TraceAction.STOP, stopReason = "field_end"))
            }
            // Drop the trace sink and any pending flush before touching the private field;
            // no START/STOP or flush is emitted for the private field while it stays focused.
            traceSuppressed = true
            traceActive = false
            mainHandler.removeCallbacks(traceFlushRunnable)
            traceRecorder?.cancelPendingFlush()
            refreshTraceSink()
        }
        // A field start/restart drops host flags unconditionally: the previous field's
        // composing span is not carried into the new editing session.
        finishHostComposition()
        capsTraits = CapsTraits.from(fieldImeOptions, fieldInputType)
        session.resetField(EditorFlags.from(fieldImeOptions, fieldInputType))
        session.autocorrectEnabled = settings.autocorrect
        session.suggestionsEnabled = settings.suggestions
        // Password/number_password/no-personalized fields and a switched-off learning
        // toggle both disable engine personalization for the whole field;
        // setPersonalization also clears the engine result cache on its engine task.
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
        val selected = hasSelection ?: session.hasSelection()
        // Reuse the action's cached text; only a field start without cache reads the host.
        val before = session.cachedTextBeforeCursor(TextContextParser.LOOKBEHIND_CHARS)
            ?: textBeforeCursor(currentInputConnection, TextContextParser.LOOKBEHIND_CHARS)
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
        clearAddWordNotice()
        val previous = settings
        settings = loaded
        session.autocorrectEnabled = loaded.autocorrect
        session.suggestionsEnabled = loaded.suggestions
        keyboardView?.setSettings(loaded)
        if (!loaded.suggestions) {
            val safe = session.prepareHostForDirectWrite()
            session.resetField(session.flags, keepHostCompositionFlags = !safe)
            session.autocorrectEnabled = loaded.autocorrect
            session.suggestionsEnabled = false
            session.cancelPending()
            renderSuggestions()
        } else if (!previous.suggestions) {
            renderSuggestions()
        }
        if (loaded.activePack != previous.activePack || loaded.enabledPackIds != previous.enabledPackIds) {
            refreshPackIfChanged()
        }
    }

    private fun endField() {
        clearAddWordNotice()
        finishHostComposition()
        flushLearning()
        if (traceActive && traceEnabled && !traceSuppressed) {
            recordTrace(EditorTraceEvent(TraceAction.STOP, stopReason = "field_end"))
        }
        traceActive = false
        fieldActive = false
        fieldStart.clear()
        pendingUndo = null
        fieldInputType = 0
        fieldImeOptions = 0
        engine?.setPersonalization(learningEnabled)
        capsTraits = CapsTraits(CapsMode.NONE)
        // The field is ending; dropping host flags is safe because the connection is gone.
        session.resetField(EditorFlags())
        keyboardView?.resetState()
        renderSuggestions()
    }

    override fun onCommitText(text: String) {
        clearAddWordNotice()
        val connection = currentInputConnection ?: return
        pendingUndo = null
        if (session.flags.noSuggestions || !settings.suggestions) {
            // Direct writes skip EditorSession, so bound/close any surviving composing
            // span first; a rejected bound and rejected finish must not overwrite text.
            if (session.prepareHostForDirectWrite()) {
                connection.commitText(text, 1)
                session.noteDirectHostWrite()
                recordTrace(
                    EditorTraceEvent(
                        TraceAction.COMMIT,
                        char = text,
                        kind = "direct",
                        word = committedTraceWord(text, packRules),
                    ),
                )
            }
            if (!settings.suggestions) {
                session.cancelPending()
                renderSuggestions()
            }
            refreshAutoCapitalize()
            return
        }
        val rules = packRules
        val isLetter = text.length == 1 && TextContextParser.isWordChar(text[0], rules)
        // An internal hyphen stays in the live composition; with an empty composition or
        // one not ending in a word char it remains a boundary/punctuation.
        val joinsComposition = text == "-" &&
            TextContextParser.joinsCompositionWithHyphen(session.composition, rules)
        if (isLetter || joinsComposition) {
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
                            rules = rules,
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
        // Ack/duplicate callbacks change nothing and must stay read-free even when the
        // session has no cached pair (suggestions off/noSuggestions fields).
        if (!session.onUpdateSelection(newSelStart, newSelEnd, candidatesStart, candidatesEnd)) {
            refreshAutoCapitalize()
        }
    }

    override fun onDeleteBackward() {
        clearAddWordNotice()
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

    // Reverts the +TAP_DELTA reinforcement of an undone chip. The engine cannot lower
    // a learned weight incrementally, so the penalty invalidates the applied snapshot
    // and a full replay runs on this rare undo.
    private fun applyUndoPenalty(updates: List<LearningPolicy.LearningUpdate>) {
        val helper = learning ?: return
        val today = LearningStore.currentEpochDay()
        var changed = false
        for (update in updates) {
            val current = helper.entries
            val updated = LearningStore.penalize(
                current,
                update.prev2,
                update.prev1,
                update.next,
                update.delta,
                nowEpochDay = today,
                blockedWords = helper.blocked,
            )
            if (updated != current) {
                helper.replaceEntries(updated)
                changed = true
            }
        }
        if (!changed) return
        helper.markDirty()
        mainHandler.removeCallbacks(learningSaveRunnable)
        mainHandler.postDelayed(learningSaveRunnable, LEARNING_SAVE_DEBOUNCE_MS)
        personalizationSync.invalidateLearning()
        applyPersonalData()
    }

    /**
     * Moves the caret by [steps] characters from a horizontal slide over the spacebar.
     * Selection/cache synchronization and cursor math live in EditorSession; unknown
     * selection or rejected edits fall back to DPAD key events and resync afterwards.
     */
    override fun onCursorMove(steps: Int) {
        clearAddWordNotice()
        if (steps == 0) return
        if (currentInputConnection == null) return
        pendingUndo = null
        session.moveCursor(steps)
        refreshAutoCapitalize()
    }

    override fun onEditorAction() {
        clearAddWordNotice()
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
            // onEnter already resolved the deferred bound on the normal path; only pay
            // for an explicit prepare when the host is still flagged unsafe.
            val safe = !session.hostCompositionUnsafe || session.prepareHostForDirectWrite()
            if (safe && connection != null) {
                connection.commitText(session.enterCommitText(pendingWord), 1)
                session.confirmEnterCommit(pendingWord)
                session.noteDirectHostWrite()
                if (!hadSelection && previousWords != null) {
                    applyLearning(
                        LearningPolicy.commitUpdates(
                            pendingWord,
                            previousWords.first,
                            previousWords.second,
                            rules = packRules,
                        ),
                    )
                    confirmPromotion(pendingWord)
                }
            }
        }
        renderSuggestions()
        // Never commit the newline fallback while the host may still own an uncertain
        // composing region; the next resolved write reuses it safely.
        if (!sendDefaultEditorAction(true) && !session.hostCompositionUnsafe) {
            currentInputConnection?.let {
                it.commitText("\n", 1)
                session.noteDirectHostWrite()
            }
        }
        requestSuggestions()
        // The Enter BOUNDARY is traced after the commit/newline and the suggestion
        // request, so its snapshot already carries the post-commit host text.
        session.traceEnter()
        refreshAutoCapitalize()
    }

    override fun onSuggestionSelected(index: Int) {
        val connection = currentInputConnection ?: return
        val chip = shownChips.getOrNull(index)
        if (chip == null) {
            session.traceChipDropped(null, index, "not_current")
            return
        }
        clearAddWordNotice()
        if (!session.isCurrentChip(chip)) {
            session.traceChipDropped(chip.kind.name, index, "not_current")
            return
        }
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
                val updates = LearningPolicy.tapUpdates(applied.text, it.first, it.second, packRules)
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
        val item = session.wordMenu.getOrNull(index)
        if (item == null) {
            session.traceChipDropped(null, null, "not_current")
            return
        }
        if (!session.isCurrentMenuItem(item)) {
            val kindName = when (item.kind) {
                WordMenuItemKind.CORRECTION -> SuggestionKind.CORRECTION.name
                WordMenuItemKind.SPLIT -> SuggestionKind.SPLIT.name
                WordMenuItemKind.PREFIX -> SuggestionKind.PREFIX.name
                WordMenuItemKind.ADD_WORD -> SuggestionKind.ADD_WORD.name
                WordMenuItemKind.DISMISS -> null
            }
            session.traceChipDropped(kindName, null, "not_current")
            return
        }
        clearAddWordNotice()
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
                val updates = LearningPolicy.tapUpdates(applied.text, it.first, it.second, packRules)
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
        val trace = session.addWordChipTrace(chip)
        val plainRewrite = addWordToDictionary(chip.text)
        session.traceAddWord(trace, plainRewrite)
    }

    private fun handleAddWordMenuItem(item: WordMenuItem) {
        if (!canAddWord()) return
        val trace = session.addWordMenuTrace(item)
        val plainRewrite = addWordToDictionary(item.text)
        session.traceAddWord(trace, plainRewrite)
    }

    /**
     * Adds [word] to the user lexicon and returns the closed plain-rewrite token.
     * Early returns (no pack or engine, invalid, already stored, lexicon full, save
     * failure) happen before any rewrite was attempted, so they return null and the
     * ADD_WORD trace omits `plain_rewrite` instead of widening the closed rewrite token
     * set with a non-rewrite outcome.
     */
    private fun addWordToDictionary(word: String): String? {
        val packId = activePack?.id ?: return null
        val bloodEngine = engine ?: return null
        val current = UserLexiconStore.load(filesDir, packId)
        if (!UserLexiconStore.isValidWord(word, packRules)) {
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_UNCHANGED, detail = 1)
            notifyAddWord(AddWordOutcome.INVALID, word)
            requestSuggestions()
            return null
        }
        if (UserLexiconStore.containsWord(current, word)) {
            // Already stored (case/accent folded): never duplicate the row and keep
            // the existing surface.
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_UNCHANGED, detail = 2)
            notifyAddWord(AddWordOutcome.ALREADY_USER, word)
            requestSuggestions()
            return null
        }
        if (current.size >= UserLexiconStore.MAX_WORDS) {
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_UNCHANGED, detail = 3)
            notifyAddWord(AddWordOutcome.FULL, word)
            requestSuggestions()
            return null
        }
        val updated = UserLexiconStore.withWord(current, word, packRules)
        val previous = UserLexiconStore.snapshotFile(filesDir, packId)
        if (!UserLexiconStore.save(filesDir, packId, updated)) {
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_SAVE_FAILED)
            notifyAddWord(AddWordOutcome.SAVE_FAILED, word)
            requestSuggestions()
            return null
        }
        val rewrite = session.rewriteConfirmedWordPlainOutcome(word)
        if (rewrite != PlainRewriteOutcome.OK) {
            // The word joined the dictionary but the host kept its danger spans: drop the
            // stale mark and retry the plain rewrite once on the next selection callback.
            session.forgetMarkedUnknownWord(word)
            session.schedulePlainRewriteRetry(word, rewrite)
        }
        session.cancelPending()
        renderSuggestions()
        personalizationSync.addWord(packId, word) { result ->
            // Keep the on-disk invariants even if the engine or pack changed while the
            // add was in flight: only an accepted word stays in lexicon.txt.
            when (result) {
                AddWordResult.ADDED -> {
                    // A manual add clears any promotion row so the word stays manual and is
                    // never evicted by automatic promotion.
                    if (!LearningPromotionStore.removeWord(
                            filesDir,
                            packId,
                            word,
                            LearningStore.currentEpochDay(),
                        )
                    ) {
                        recordDiag(
                            DiagEvent.ADD_WORD_FAILED,
                            value = ADD_WORD_REASON_PROMOTION_FAILED,
                        )
                    }
                    notifyAddWord(AddWordOutcome.ADDED, word)
                }
                AddWordResult.NOOP -> {
                    // Known by the pack or a folded duplicate: restore the exact previous
                    // file so no ghost word stays in lexicon.txt.
                    revertAddedWord(packId, previous)
                    recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_ENGINE_NOOP)
                    notifyAddWord(AddWordOutcome.ALREADY_LANGUAGE, word)
                }
                AddWordResult.REJECTED -> {
                    revertAddedWord(packId, previous)
                    recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_ENGINE_REJECTED)
                    val outcome = if (!personalizationAllowed()) {
                        AddWordOutcome.PERSONALIZATION_OFF
                    } else {
                        AddWordOutcome.INVALID
                    }
                    notifyAddWord(outcome, word)
                }
            }
            if (destroyed || engine !== bloodEngine) return@addWord
            if (activePack?.id != packId) return@addWord
            if (result == AddWordResult.ADDED) {
                // Re-check the add gating on delivery: a field/pack/settings change while
                // the add was in flight must not surface a notice or an undo for it.
                AddWordNoticeLogic.noticeForOutcome(
                    canAddWord(),
                    AddWordOutcome.ADDED,
                    word,
                    packId,
                    SystemClock.uptimeMillis(),
                )?.let { showAddWordNotice(it) }
            }
            session.invalidateRequestCache()
            requestSuggestions()
        }
        return rewrite.token
    }

    private fun revertAddedWord(packId: String, previous: UserLexiconSnapshot?) {
        if (!UserLexiconStore.restoreFile(filesDir, packId, previous)) {
            recordDiag(DiagEvent.ADD_WORD_FAILED, value = ADD_WORD_REASON_REVERT_FAILED)
        }
    }

    // The IME has no visual channel of its own; a Toast on the application context is
    // shown over the keyboard without adding permissions or touching the host field.
    // Posted to the main handler so engine-thread callbacks never touch the UI directly.
    private fun notifyAddWord(outcome: AddWordOutcome, word: String) {
        if (destroyed) return
        val message = getString(AddWordFeedback.messageRes(outcome), word)
        mainHandler.post {
            if (destroyed) return@post
            try {
                Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
            } catch (_: RuntimeException) {
                // Toast is best effort; failing to show it must never break typing.
            }
        }
    }

    // One confirmation per committed word (boundary/Enter only; never chips, undo or
    // selection). The caller already gated on canLearn, READY engine, active pack and a
    // non-private field. Context is captured here and the confirmation runs on the
    // promotion worker (never the main thread) so the bounded isKnown query and the
    // atomic fsync writes cannot block typing. A lexicon change comes back to the main
    // thread to reload personalization in place, without restarting the engine;
    // promotion failures only emit a diagnostic.
    private fun confirmPromotion(word: String) {
        if (destroyed || !learningEnabled) return
        val packId = activePack?.id ?: return
        val bloodEngine = engine ?: return
        if (bloodEngine.status != BloodEngine.Status.READY) return
        val queue = promotionQueue ?: return
        val today = LearningStore.currentEpochDay()
        val rules = packRules
        queue.enqueueIfEnabled(
            learningEnabled = learningEnabled,
            packId = packId,
            word = word,
            todayEpochDay = today,
            queryKnown = { candidate -> bloodEngine.isKnown(candidate) },
            confirm = { confirmedPack, confirmedWord, epochDay, knownInPack, onDiag ->
                LearningPromotionStore.confirm(
                    filesDir = filesDir,
                    packId = confirmedPack,
                    word = confirmedWord,
                    todayEpochDay = epochDay,
                    knownInPack = knownInPack,
                    onDiag = onDiag,
                    rules = rules,
                )
            },
            onLexiconChanged = onLexiconChanged@{ changedPackId, result ->
                if (destroyed || engine !== bloodEngine) return@onLexiconChanged
                if (activePack?.id != changedPackId) return@onLexiconChanged
                val word = result.promotedWord
                if (word != null && result.evicted == null) {
                    // One promoted word is applied incrementally; the engine cache is
                    // cleared by userAdd, so the up-to-4000 learning rows stay intact.
                    personalizationSync.addWord(changedPackId, word) { result ->
                        if (result != AddWordResult.ADDED) {
                            recordDiag(
                                DiagEvent.ADD_WORD_FAILED,
                                value = if (result == AddWordResult.NOOP) {
                                    ADD_WORD_REASON_ENGINE_NOOP
                                } else {
                                    ADD_WORD_REASON_ENGINE_REJECTED
                                },
                            )
                        }
                        if (destroyed || engine !== bloodEngine) return@addWord
                        if (activePack?.id != changedPackId) return@addWord
                        session.invalidateRequestCache()
                        requestSuggestions()
                    }
                } else {
                    // An eviction removes a word the engine cannot drop incrementally:
                    // mark the snapshot stale so the next field rebuilds everything.
                    personalizationSync.invalidateLexicon()
                    applyPersonalData()
                }
            },
        )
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

    // Loads blocklist + learning on the ordered learning worker (after any pending save
    // of the same pack), normalizes/migrates the file when it exists, and invokes
    // onLoaded on main only if the result is still current for this pack and token.
    private fun reloadLearning(packId: String, onLoaded: () -> Unit = {}) {
        val helper = learning
        if (helper == null) {
            onLoaded()
            return
        }
        helper.reload(packId, onLoaded)
    }

    private fun applyLearning(updates: List<LearningPolicy.LearningUpdate>) {
        if (updates.isEmpty()) return
        val helper = learning ?: return
        val bloodEngine = engine ?: return
        if (bloodEngine.status != BloodEngine.Status.READY) return
        val today = LearningStore.currentEpochDay()
        val rules = packRules
        var changed = false
        for (update in updates) {
            if (!LearningStore.isLearnableWord(update.next, rules)) continue
            if (!LearningStore.isLearnableWord(update.prev1, rules)) continue
            if (update.prev2.isNotEmpty() &&
                !LearningStore.isLearnableWord(update.prev2, rules)
            ) {
                continue
            }
            val blocked = helper.blocked
            if (LearningStore.isBlocked(update.prev2, update.prev1, update.next, blocked)) continue
            val current = helper.entries
            val updated = LearningStore.record(
                current,
                update.prev2,
                update.prev1,
                update.next,
                update.delta,
                nowEpochDay = today,
                blockedWords = blocked,
                rules = rules,
            )
            if (updated != current) {
                helper.replaceEntries(updated)
                changed = true
            }
            // Per-key learning is incremental; the sync keeps the applied row count in
            // step and marks it stale if the engine rejects the increment.
            personalizationSync.learn(
                update.prev2,
                update.prev1,
                update.next,
                update.delta,
            ) { learning?.entries?.size ?: 0 }
        }
        if (changed) {
            helper.markDirty()
            mainHandler.removeCallbacks(learningSaveRunnable)
            mainHandler.postDelayed(learningSaveRunnable, LEARNING_SAVE_DEBOUNCE_MS)
        }
    }

    private fun flushLearning() {
        mainHandler.removeCallbacks(learningSaveRunnable)
        learning?.flush(activePack?.id)
    }

    // Another IME counts as enabled only while the system lists more than this one.
    private fun hasOtherEnabledIme(): Boolean =
        getSystemService(InputMethodManager::class.java)
            ?.enabledInputMethodList
            ?.let { it.size > 1 } == true

    private fun showImePicker() {
        getSystemService(InputMethodManager::class.java)?.showInputMethodPicker()
    }

    override fun onSpaceLongPress() {
        val currentCatalog = catalog
        val installedIds = currentCatalog?.let { installedPackIds(it) } ?: emptyList()
        val catalogOrder = currentCatalog?.packs?.map { it.id } ?: emptyList()
        val enabledIds = PackSelection.effectiveEnabled(
            installedIds,
            catalogOrder,
            settings.enabledPackIds,
            settings.activePack,
        )
        val hasOtherIme = hasOtherEnabledIme()
        when (spaceLongPress(enabledIds.size, hasOtherIme)) {
            SpaceLongPress.NONE -> Unit
            SpaceLongPress.IME_PICKER -> showImePicker()
            SpaceLongPress.PACK_PICKER, SpaceLongPress.PACK_PICKER_WITH_IME -> {
                val names = currentCatalog?.packs?.associate { it.id to it.name } ?: emptyMap()
                val activeId = PackSelection.resolveActive(
                    installedIds,
                    catalogOrder,
                    settings.enabledPackIds,
                    activePack?.id ?: settings.activePack,
                )
                val rows = SpacePicker.rows(
                    enabledIds = enabledIds,
                    names = names,
                    activePackId = activeId,
                    includeSwitchIme = hasOtherIme,
                    switchImeLabel = getString(R.string.space_picker_switch_ime),
                )
                keyboardView?.showSpacePicker(rows)
            }
        }
    }

    override fun onLanguageKeyLongPress() {
        when (languageKeyLongPress(hasOtherEnabledIme())) {
            LanguageKeyLongPress.IME_PICKER -> showImePicker()
            LanguageKeyLongPress.NONE -> Unit
        }
    }

    override fun onSpacePickerPackSelected(packId: String) {
        activatePackFromPicker(packId)
    }

    override fun onSpacePickerSwitchIme() {
        showImePicker()
    }

    // Pack picker selection: activating the current pack is a no-op; any other enabled
    // pack becomes active through the same persistence and refresh path as onSwitchLanguage.
    private fun activatePackFromPicker(packId: String) {
        val currentCatalog = catalog ?: return
        val installedIds = installedPackIds(currentCatalog)
        val order = currentCatalog.packs.map { it.id }
        val activeId = PackSelection.resolveActive(
            installedIds,
            order,
            settings.enabledPackIds,
            activePack?.id ?: settings.activePack,
        )
        if (packId == activeId) return
        val enabledIds = PackSelection.effectiveEnabled(
            installedIds,
            order,
            settings.enabledPackIds,
            settings.activePack,
        )
        if (packId !in enabledIds) return
        clearAddWordNotice()
        persistActivePack(packId)
        refreshPackIfChanged()
    }

    override fun onSwitchLanguage() {
        clearAddWordNotice()
        val currentCatalog = catalog
        if (currentCatalog == null) {
            // Initial pack preparation still running: remember the press so it is
            // applied once, when catalog and the engine exist.
            pendingLanguageSwitch = true
            return
        }
        val installedIds = installedPackIds(currentCatalog)
        val order = currentCatalog.packs.map { it.id }
        val currentId = PackSelection.resolveActive(
            installedIds,
            order,
            settings.enabledPackIds,
            activePack?.id ?: settings.activePack,
        ) ?: return
        val nextId = PackSelection.nextEnabledId(
            installedIds,
            order,
            settings.enabledPackIds,
            currentId,
        ) ?: return
        if (nextId == currentId) return
        persistActivePack(nextId)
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
        if (session.consumeWordMenuOpenRequest()) {
            keyboardView?.openWordMenu()
        }
    }

    private fun renderSuggestions() {
        val unknown = session.unknownWord
        showStrip(visibleStripSlots(session.chips, unknown, settings.suggestions), unknown)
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
