package primigenum.blood.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Minimal keyboard surface drawn with Canvas. Geometry and state live in KeyboardModel.kt;
 * this class maps touch events, timers, the suggestion strip and painting.
 */
class BloodKeyboardView(
    context: Context,
    private val listener: Listener,
) : View(context) {

    interface Listener {
        fun onCommitText(text: String)
        fun onDeleteBackward()
        fun onEditorAction()
        fun onSuggestionSelected(index: Int)

        /** Absolute index in the active unknown-word menu (candidate or ADD_WORD). */
        fun onWordMenuItemSelected(index: Int) {}

        /** Long press on the spacebar; the service decides between pack picker and IME picker. */
        fun onSpaceLongPress()

        /** Long press on the language key; the service opens the IME picker when another IME exists. */
        fun onLanguageKeyLongPress() {}

        /** A pack row of the spacebar picker was tapped; [packId] is installed and enabled. */
        fun onSpacePickerPackSelected(packId: String) {}

        /** The switch-keyboard row of the spacebar picker was tapped. */
        fun onSpacePickerSwitchIme() {}

        /** Any modal overlay (word menu or pack picker) opened or closed; refreshes the insets. */
        fun onModalOverlayVisibilityChanged(open: Boolean) {}

        fun onSettingsRequested()
        fun onSwitchLanguage()

        /** Horizontal slide over the spacebar; positive moves right, negative left. */
        fun onCursorMove(steps: Int)

        /** The modal word menu opened or closed; the service refreshes the window insets. */
        fun onWordMenuVisibilityChanged(open: Boolean) {}

        /**
         * The modal word menu opened or closed with a closed trace token ([reason]) and,
         * when opening, its [origin] (`strip`/`confirmed`). Never carries text.
         */
        fun onWordMenuChanged(open: Boolean, reason: String, origin: String? = null) {}

        /**
         * A strip gesture toward a chip or the unknown-word indicator was swallowed by
         * the notice overlay or a popup before reaching the session; [kind] is a closed
         * chip-kind token (or null) and [reason] a closed drop token.
         */
        fun onChipTapDropped(kind: String?, slot: Int?, reason: String) {}

        /** Undo was tapped on the transient add-word strip notice. */
        fun onAddWordNoticeUndo() {}

        /** The keyboard layer, shift state or symbols page changed from a tap. */
        fun onKeyboardModeChanged() {}
    }

    private val controller = KeyboardController()
    private val density = resources.displayMetrics.density
    private val typefaces = BloodTypefaces(resources)

    private var keyboardTheme: KeyboardTheme = KeyboardTheme.DEFAULT
    private var accentOverride: String? = null
    private var textOverride: String? = null
    private var palette: KeyboardPalette = KeyboardPalettes.forTheme(keyboardTheme)
    private var chipCornerRadius = palette.chipRadiusDp * density
    private var windowCornerRadius = palette.windowRadiusDp * density
    private var suggestionsEnabled: Boolean = true
    private var keyShape: KeyShape = KeyShape.DEFAULT
    private var layoutId: String = LayoutRegistry.FALLBACK_ID
    private var languageKeyVisible: Boolean = KeyboardSettings.DEFAULT_LANGUAGE_KEY
    private var currencyKey: Currency = KeyboardSettings.DEFAULT_CURRENCY

    private val strokeWidth = 1f * density
    private val letterTextSize = 21f * density
    private val labelTextSize = 14f * density
    private val spaceTextSize = 13f * density
    private val alternativeHintTextSize = 9f * density
    private val popupTextSize = 18f * density
    private val menuTitleTextSize = 16f * density
    private val menuRowTextSize = 15f * density
    private val minTextSize = 8f * density
    private val stripHeight = 48f * density
    private val bloodMetrics = BloodKeyboardMetrics.toMetrics(density)
    private val classicMetrics = KeyboardMetrics(
        rowHeight = 46f * density,
        stripHeight = stripHeight,
        paddingX = 6f * density,
        paddingTop = 8f * density,
        paddingBottom = 8f * density,
        gapX = 10f * density,
        gapY = 16f * density,
    )
    private var metrics = bloodMetrics

    private var keys: List<PositionedKey> = emptyList()
    private var keysLayer: Layer? = null
    private var keysSymbolsPage: Int = -1
    private var keysLayout: String = ""
    private var keysShowLanguageKey: Boolean = true
    private var keysCurrency: Currency = KeyboardSettings.DEFAULT_CURRENCY
    private var keysWidth: Int = -1
    private var keysHeight: Int = -1
    private var keysBottomInset: Int = -1
    private var bottomInset: Int = 0
    private var layoutKeyboardHeight: Int = 0

    private var stripSlots: List<SuggestionSlot> = List(SuggestionStrip.SLOT_COUNT) { SuggestionSlot.Empty }
    private var wordMenu: UnknownWordState? = null
    private var wordMenuUi: WordMenuUiState = WordMenuUiState.CLOSED
    private var wordMenuPointerId: Int? = null
    private var spacePickerUi: SpacePickerUiState = SpacePickerUiState.CLOSED
    private var spacePickerRows: List<SpacePickerRow> = emptyList()
    private var spacePickerPointerId: Int? = null
    // Pointer whose long press opened the picker; its remaining events are swallowed
    // until it lifts so the finger that triggered the overlay never selects a row.
    private var spacePickerTriggerId: Int? = null
    private var pendingSpacePickerTriggerId: Int? = null
    private var spacePickerLayoutCache: SpacePickerLayout? = null
    private var spacePickerLayoutRows: Int = -1
    private var spacePickerLayoutWidth: Int = -1
    private var spacePickerLayoutHeight: Int = -1
    private var spacePickerLabelKey: Int? = null
    private var spacePickerLabels: List<String> = emptyList()
    private var addWordNotice: AddWordNotice? = null
    private var noticePointerId: Int? = null
    private var noticeCacheConfirmation: String = ""
    private var noticeCacheUndo: String = ""
    private var noticeCacheWidth: Int = -1
    private var noticeCacheHeight: Float = -1f
    private var noticeLayoutCache: AddWordNoticeLayout.Layout? = null
    private var hasDictionary: Boolean = false
    private val activePointers = ActivePointers()

    // Fitted labels are cached per word/items/window/width so onDraw never re-truncates per frame.
    private var stripWordCacheWord: String? = null
    private var stripWordCacheViewWidth: Int = -1
    private var stripWordLayout: UnknownWordChipLayout.Layout? = null
    private var menuCacheKey: WordMenuLabelCacheKey? = null
    private var menuTitleLabel: String = ""
    private var menuRowLabels: List<String> = emptyList()
    private var menuLayoutCache: WordMenuLayout? = null
    private var menuLayoutScroll: Float = -1f
    private var menuLayoutItems: Int = -1
    private var menuLayoutWidth: Int = -1
    private var menuLayoutHeight: Int = -1

    private val stripPressedIndex: Int?
        get() = activePointers.firstOfKind(PointerKind.STRIP)?.stripIndex

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val cursorStepPx = CursorSlide.STEP_DP * density

    private var popup: PopupLayout? = null
    private var popupKey: PositionedKey? = null
    private var popupAlternatives: List<String> = emptyList()
    private var popupSelection: Int? = null

    private var pressScale: Float = 1f
    private var pressScaleFrom: Float = 1f
    private var pressScaleTarget: Float = 1f
    private var pressAnimationStart: Long = 0L

    private var pressRevealActive: Boolean = false
    private var pressRevealProgress: Float = 0f
    private var pressRevealStart: Long = 0L
    private var pressRevealTouchX: Float = 0f
    private var pressRevealTouchY: Float = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    // Fixed shader created once; normal Blood keys draw a local-height path so the gradient
    // maps to each key without allocating a shader per key in onDraw.
    private val bloodKeyFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        shader = LinearGradient(
            0f,
            0f,
            0f,
            bloodMetrics.rowHeight,
            intArrayOf(
                BloodTheme.KEY_FILL_TOP,
                BloodTheme.KEY_FILL_MID,
                BloodTheme.KEY_FILL_BASE,
            ),
            floatArrayOf(0f, 0.62f, 1f),
            Shader.TileMode.CLAMP,
        )
    }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = this@BloodKeyboardView.strokeWidth
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = typefaces.bodyMedium
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = typefaces.bodyBold
        textSize = alternativeHintTextSize
    }
    private val menuTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = typefaces.bodyMedium
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val spacePickerRowPadX = 12f * density
    private val spacePickerCheckWidth = 18f * density
    private val spacePickerCheckGap = 6f * density
    private val rect = RectF()
    private val localKeyRect = RectF()
    private val keyPath = Path()
    private val wavePath = Path()
    private var waveBuffer = FloatArray(64)
    // Unit gear built once; drawGear scales it into the Enter key with no per-frame Path.
    private val gearPath = buildGearPath()
    private val enterLabelLayout = EnterKeyLabelLayout()

    // Two scheduled ticks (midpoint and completion) keep the press reveal cheap:
    // progress is derived from uptime, with no allocation and no per-frame loop.
    private val pressRevealRunnable = object : Runnable {
        override fun run() {
            if (!pressRevealActive) return
            val elapsed = (SystemClock.uptimeMillis() - pressRevealStart).coerceAtLeast(0L)
            val fraction = (elapsed.toFloat() / BloodTheme.PRESS_REVEAL_MS).coerceIn(0f, 1f)
            pressRevealProgress = fraction
            if (fraction >= 1f) pressRevealActive = false
            invalidate()
        }
    }

    private val pressAnimationRunnable = object : Runnable {
        override fun run() {
            val elapsed = (SystemClock.uptimeMillis() - pressAnimationStart).toFloat()
            val duration = BloodTheme.PRESS_FEEDBACK_MS.toFloat()
            val fraction = if (duration <= 0f) 1f else (elapsed / duration).coerceIn(0f, 1f)
            pressScale = pressScaleFrom + (pressScaleTarget - pressScaleFrom) * fraction
            invalidate()
            if (fraction < 1f) postOnAnimation(this)
        }
    }

    /** Applies persisted theme and suggestion visibility without rebuilding the view. */
    fun setSettings(settings: KeyboardSettings) {
        var changed = false
        val nextAccentOverride = BorderColorUi.overrideHex(settings, settings.theme, ColorTarget.ACCENT)
        val nextTextOverride = BorderColorUi.overrideHex(settings, settings.theme, ColorTarget.TEXT)
        val themeChanged = keyboardTheme != settings.theme
        if (themeChanged || accentOverride != nextAccentOverride || textOverride != nextTextOverride) {
            keyboardTheme = settings.theme
            accentOverride = nextAccentOverride
            textOverride = nextTextOverride
            palette = KeyboardPalettes.forSettings(
                settings.theme,
                nextAccentOverride,
                nextTextOverride,
            )
            chipCornerRadius = palette.chipRadiusDp * density
            windowCornerRadius = palette.windowRadiusDp * density
            if (themeChanged) {
                cancelPressReveal()
                val nextMetrics = if (settings.theme == KeyboardTheme.BLOOD) bloodMetrics else classicMetrics
                if (nextMetrics != metrics) {
                    metrics = nextMetrics
                    clearKeysCache()
                    requestLayout()
                }
            }
            changed = true
        }
        if (suggestionsEnabled != settings.suggestions) {
            suggestionsEnabled = settings.suggestions
            val normalized = WordMenuInteraction.normalizeStrip(stripSlots, wordMenu, suggestionsEnabled)
            stripSlots = normalized.slots
            wordMenu = normalized.unknownWord
            stripWordCacheWord = null
            stripWordCacheViewWidth = -1
            stripWordLayout = null
            resetWordMenu("strip_change")
            val strip = activePointers.firstOfKind(PointerKind.STRIP)
            if (strip != null) {
                removePointer(strip)
                updatePressScale()
            }
            changed = true
        }
        if (keyShape != settings.keyShape) {
            keyShape = settings.keyShape
            changed = true
        }
        if (languageKeyVisible != settings.languageKey) {
            languageKeyVisible = settings.languageKey
            clearKeysCache()
            keysBottomInset = -1
            clearGesture()
            requestLayout()
            changed = true
        }
        if (currencyKey != settings.currency) {
            currencyKey = settings.currency
            clearKeysCache()
            keysBottomInset = -1
            clearGesture()
            requestLayout()
            changed = true
        }
        if (changed) {
            // Any visible settings change resets the modal overlays and pressed state.
            resetWordMenu("strip_change")
            resetSpacePicker()
            invalidate()
        }
    }

    /** Switches the letter rows and spacebar label to the layout declared by the active pack. */
    fun setLayout(id: String) {
        val resolved = LayoutRegistry.resolveId(id)
        if (resolved == layoutId) return
        layoutId = resolved
        clearKeysCache()
        requestLayout()
        invalidate()
    }

    /** Called on field changes and lifecycle resets: shift off, letters layer, no gesture. */
    fun resetState() {
        clearGesture("field_end")
        resetAddWordNotice()
        controller.reset()
        invalidate()
    }

    /** Reflects automatic sentence capitalization from the host editor into the shift key. */
    fun applyAutoCapitalize(active: Boolean) {
        if (controller.applyAutoCapitalize(active)) invalidate()
    }

    /** Bottom navigation/gesture inset kept clear below the bottom key row. */
    fun setBottomInset(inset: Int) {
        val clamped = inset.coerceAtLeast(0)
        if (clamped == bottomInset) return
        bottomInset = clamped
        requestLayout()
        invalidate()
    }

    /**
     * Sets the three-slot strip and optional unknown-word menu state on the main thread.
     * Slots normalize to three entries; the unknown word stays active only while
     * suggestions are enabled, its menu is non-empty and slot 0 is the unknown-word
     * indicator. Any strip change closes the menu, resets scroll/pressed state and cancels
     * active strip gestures; the strip area stays reserved so keyboard height and key
     * positions never change.
     */
    fun setSuggestionStrip(slots: List<SuggestionSlot>, unknownWord: UnknownWordState?) {
        val normalized = WordMenuInteraction.normalizeStrip(slots, unknownWord, suggestionsEnabled)
        if (normalized.slots == stripSlots && normalized.unknownWord == wordMenu) return
        stripSlots = normalized.slots
        wordMenu = normalized.unknownWord
        stripWordCacheWord = null
        stripWordCacheViewWidth = -1
        stripWordLayout = null
        resetWordMenu("strip_change")
        resetSpacePicker()
        val strip = activePointers.firstOfKind(PointerKind.STRIP)
        if (strip != null) {
            removePointer(strip)
            updatePressScale()
        }
        invalidate()
    }

    /**
     * Compatibility adapter for the service's positional chips; the unknown-word menu
     * stays inactive and missing or extra entries are normalized away. New callers use
     * [setSuggestionStrip] to deliver the full strip state.
     */
    fun setSuggestions(chips: List<SuggestionChip?>) {
        val slots = List(SuggestionStrip.SLOT_COUNT) { index ->
            val chip = chips.getOrNull(index)
            if (chip == null) SuggestionSlot.Empty else SuggestionSlot.Chip(chip)
        }
        setSuggestionStrip(slots, null)
    }

    /**
     * Shows or clears the transient add-word notice that overlays the strip. The notice
     * never changes strip slots or geometry; null clears it and cancels any pressed undo.
     */
    fun setAddWordNotice(notice: AddWordNotice?) {
        if (addWordNotice == notice) return
        addWordNotice = notice
        noticePointerId = null
        clearNoticeLayoutCache()
        invalidate()
    }

    private fun clearNoticeLayoutCache() {
        noticeCacheConfirmation = ""
        noticeCacheUndo = ""
        noticeCacheWidth = -1
        noticeCacheHeight = -1f
        noticeLayoutCache = null
    }

    private fun resetAddWordNotice() {
        addWordNotice = null
        noticePointerId = null
        clearNoticeLayoutCache()
    }

    private fun resetWordMenu(reason: String = "other") {
        updateWordMenuUi(WordMenuInteraction.close(), reason)
        wordMenuPointerId = null
        menuCacheKey = null
    }

    private fun resetSpacePicker() {
        setSpacePickerUi(SpacePickerInteraction.close())
        spacePickerRows = emptyList()
        spacePickerPointerId = null
        spacePickerTriggerId = null
        pendingSpacePickerTriggerId = null
        spacePickerLayoutCache = null
        spacePickerLayoutRows = -1
        spacePickerLayoutWidth = -1
        spacePickerLayoutHeight = -1
        spacePickerLabelKey = null
        spacePickerLabels = emptyList()
    }

    private fun setSpacePickerUi(next: SpacePickerUiState) {
        val wasOpen = spacePickerUi.open
        spacePickerUi = next
        if (wasOpen != next.open) listener.onModalOverlayVisibilityChanged(next.open)
    }

    private fun updateWordMenuUi(next: WordMenuUiState, reason: String = "other", origin: String? = null) {
        val wasOpen = wordMenuUi.open
        wordMenuUi = next
        if (wasOpen != next.open) {
            listener.onWordMenuVisibilityChanged(next.open)
            listener.onWordMenuChanged(next.open, reason, if (next.open) origin else null)
        }
    }

    /** Whether a valid installed pack is loaded; without one the strip shows the empty-pack notice. */
    fun setHasDictionary(hasDictionary: Boolean) {
        if (this.hasDictionary == hasDictionary) return
        this.hasDictionary = hasDictionary
        invalidate()
    }

    override fun onDetachedFromWindow() {
        // Drop any pending long-press, popup and delete timers so nothing fires detached.
        clearGesture()
        removeCallbacks(pressAnimationRunnable)
        removeCallbacks(pressRevealRunnable)
        pressScale = 1f
        pressScaleFrom = 1f
        pressScaleTarget = 1f
        super.onDetachedFromWindow()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredKeyboardHeight =
            KeyboardLayout.desiredHeight(metrics, layoutId, languageKeyVisible) + bottomInset
        val desiredHeight =
            desiredKeyboardHeight + ImeWindowGeometry.headroomPx(density)
        val minWidth = (320f * density).toInt()
        val measuredWidth = resolveSize(minWidth, widthMeasureSpec)
        val measuredHeight = resolveSize(desiredHeight, heightMeasureSpec)
        // The keyboard keeps its desired height anchored at the bottom; the head-room
        // takes the slack and collapses when the window is clamped below that height.
        layoutKeyboardHeight = desiredKeyboardHeight
        setMeasuredDimension(measuredWidth, measuredHeight)
    }

    /** Keyboard height anchored at the bottom of the view (strip, keys and bottom inset). */
    fun keyboardHeight(): Int = layoutKeyboardHeight.coerceAtMost(height).coerceAtLeast(0)

    /** Transparent area above the keyboard where the unknown-word panel is drawn. */
    private fun headroomHeight(): Int = (height - keyboardHeight()).coerceAtLeast(0)

    /** Whether the modal unknown-word menu is open. */
    fun wordMenuOpen(): Boolean = wordMenuUi.open

    /** Whether any modal overlay is open; drives the window touchable region. */
    fun modalOverlayOpen(): Boolean = wordMenuUi.open || spacePickerUi.open

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        clearKeysCache()
        keysBottomInset = -1
        // A shrunk head-room (rotation or window resize) may leave no usable row; close
        // instead of keeping an empty modal that still captures every touch.
        if (wordMenuUi.open) {
            val layout = wordMenuLayout()
            if (layout == null || !WordMenuGeometry.isUsable(layout)) {
                resetWordMenu("other")
                invalidate()
            } else if (layout.scrollOffset != wordMenuUi.scrollOffset) {
                updateWordMenuUi(wordMenuUi.copy(scrollOffset = layout.scrollOffset))
                invalidate()
            }
        }
        if (spacePickerUi.open) {
            val layout = spacePickerLayout(spacePickerRows.size)
            if (!SpacePickerGeometry.isUsable(layout)) {
                resetSpacePicker()
                invalidate()
            }
        }
    }

    private fun clearKeysCache() {
        keys = emptyList()
        keysLayer = null
        keysSymbolsPage = -1
        keysLayout = ""
        keysShowLanguageKey = languageKeyVisible
        keysCurrency = currencyKey
        keysWidth = -1
        keysHeight = -1
    }

    private fun ensureKeys() {
        val w = width
        val h = keyboardHeight()
        if (w <= 0 || h <= 0 || h.toFloat() <= stripHeight + bottomInset) {
            keys = emptyList()
            return
        }
        if (keysWidth == w && keysHeight == h && keysLayer == controller.layer &&
            keysSymbolsPage == controller.symbolsPage && keysLayout == layoutId &&
            keysShowLanguageKey == languageKeyVisible && keysCurrency == currencyKey &&
            keysBottomInset == bottomInset && keys.isNotEmpty()
        ) {
            return
        }
        keys = KeyboardLayout.keyboardLayout(
            layer = controller.layer,
            width = w.toFloat(),
            height = h.toFloat(),
            bottomInset = bottomInset.toFloat(),
            metrics = metrics,
            symbolsPage = controller.symbolsPage,
            layoutId = layoutId,
            showLanguageKey = languageKeyVisible,
            currency = currencyKey,
        )
        keysLayer = controller.layer
        keysSymbolsPage = controller.symbolsPage
        keysLayout = layoutId
        keysShowLanguageKey = languageKeyVisible
        keysCurrency = currencyKey
        keysWidth = w
        keysHeight = h
        keysBottomInset = bottomInset
    }

    private fun clearGesture(reason: String = "other") {
        val removed = activePointers.clearAll()
        for (gesture in removed) cancelPointerTasks(gesture)
        noticePointerId = null
        clearPopup()
        cancelPressReveal()
        animatePressScale(1f)
        resetWordMenu(reason)
        resetSpacePicker()
    }

    private fun cancelPointerTasks(gesture: PointerGesture) {
        gesture.longPressTask?.let { removeCallbacks(it) }
        gesture.spaceLongPressTask?.let { removeCallbacks(it) }
        gesture.deleteRepeatTask?.let { removeCallbacks(it) }
        gesture.longPressTask = null
        gesture.spaceLongPressTask = null
        gesture.deleteRepeatTask = null
    }

    private fun clearPopup() {
        popup = null
        popupKey = null
        popupAlternatives = emptyList()
        popupSelection = null
    }

    private fun removePointer(gesture: PointerGesture) {
        if (activePointers.get(gesture.pointerId) === gesture) {
            activePointers.remove(gesture.pointerId)
        }
        cancelPointerTasks(gesture)
        if (gesture.popupActive) clearPopup()
    }

    private fun updatePressScale() {
        animatePressScale(if (activePointers.anyPressFeedback()) BloodTheme.PRESS_SCALE else 1f)
    }

    private fun cancelPressReveal() {
        removeCallbacks(pressRevealRunnable)
        pressRevealActive = false
        pressRevealProgress = 0f
    }

    private fun startPressReveal(x: Float, y: Float) {
        cancelPressReveal()
        pressRevealTouchX = x
        pressRevealTouchY = y
        if (keyboardTheme != KeyboardTheme.BLOOD) return
        pressRevealStart = SystemClock.uptimeMillis()
        pressRevealActive = true
        // Midpoint and completion invalidations; progress comes from uptime.
        val half = BloodTheme.PRESS_REVEAL_MS / 2
        postDelayed(pressRevealRunnable, half)
        postDelayed(pressRevealRunnable, BloodTheme.PRESS_REVEAL_MS)
    }

    private fun animatePressScale(target: Float) {
        if (pressScaleTarget == target) return
        removeCallbacks(pressAnimationRunnable)
        pressScaleFrom = pressScale
        pressScaleTarget = target
        pressAnimationStart = SystemClock.uptimeMillis()
        invalidate()
        postOnAnimation(pressAnimationRunnable)
    }

    private fun stripGeometry(): SuggestionStripGeometry =
        SuggestionStrip.geometry(width.toFloat(), stripHeight)

    private fun stripSlotIndexAt(x: Float, y: Float): Int? {
        if (!suggestionsEnabled || width <= 0) return null
        val slot = SuggestionStrip.slotIndexAt(stripGeometry(), x, y) ?: return null
        val entry = stripSlots.getOrNull(slot) ?: SuggestionSlot.Empty
        return slot.takeIf { entry != SuggestionSlot.Empty }
    }

    private fun stripTargetAt(x: Float, y: Float): SuggestionTouchTarget? {
        if (!suggestionsEnabled || width <= 0) return null
        return stripTouchTargetAt(stripGeometry(), stripSlots, x, y)
    }

    private fun wordMenuLayout(): WordMenuLayout? {
        val menu = wordMenu ?: return null
        val headroom = headroomHeight()
        if (width <= 0 || headroom <= 0) return null
        val itemCount = menu.menu.size
        val scrollOffset = wordMenuUi.scrollOffset
        val cached = menuLayoutCache
        if (cached != null &&
            menuLayoutScroll == scrollOffset &&
            menuLayoutItems == itemCount &&
            menuLayoutWidth == width &&
            menuLayoutHeight == headroom
        ) {
            return cached
        }
        val layout = ImeWindowGeometry.menuLayout(
            itemCount = itemCount,
            viewWidth = width.toFloat(),
            headroomHeight = headroom.toFloat(),
            density = density,
            scrollOffset = scrollOffset,
        )
        menuLayoutCache = layout
        menuLayoutScroll = scrollOffset
        menuLayoutItems = itemCount
        menuLayoutWidth = width
        menuLayoutHeight = headroom
        return layout
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (wordMenuUi.open) return handleWordMenuTouch(event)
        if (spacePickerUi.open) return handleSpacePickerTouch(event)
        val headroom = headroomHeight().toFloat()
        if (headroom <= 0f) return handleKeyboardTouch(event)
        // Keyboard routing works in keyboard-local coordinates; the head-room sits at
        // the top of the view, so keyboard touches are shifted up by its height.
        event.offsetLocation(0f, -headroom)
        return try {
            handleKeyboardTouch(event)
        } finally {
            event.offsetLocation(0f, headroom)
        }
    }

    private fun handleKeyboardTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A fresh down starts a new gesture; drop anything left from a stale stream.
                if (!activePointers.isEmpty) clearGesture()
                startPointer(event, event.actionIndex)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                startPointer(event, event.actionIndex)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                var changed = false
                for (index in 0 until event.pointerCount) {
                    val gesture = activePointers.get(event.getPointerId(index)) ?: continue
                    if (movePointer(gesture, event.getX(index), event.getY(index))) changed = true
                }
                if (changed) invalidate()
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val index = event.actionIndex
                finishPointer(event.getPointerId(index), event.getX(index), event.getY(index))
                return true
            }
            MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                finishPointer(event.getPointerId(index), event.getX(index), event.getY(index))
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                clearGesture()
                invalidate()
                return true
            }
            else -> return super.onTouchEvent(event)
        }
    }

    /** Modal touch handling for the open unknown-word menu; extra pointers are ignored. */
    private fun handleWordMenuTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (wordMenuPointerId != null) return true
                if (!activePointers.isEmpty) {
                    // Drop stale pointers without closing the modal menu.
                    val removed = activePointers.clearAll()
                    for (gesture in removed) cancelPointerTasks(gesture)
                    clearPopup()
                    cancelPressReveal()
                    animatePressScale(1f)
                }
                val pointerId = event.getPointerId(event.actionIndex)
                wordMenuPointerId = pointerId
                dispatchWordMenuTouch(
                    WordMenuTouchPhase.DOWN,
                    event.getX(event.actionIndex),
                    event.getY(event.actionIndex),
                )
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val pointerId = wordMenuPointerId ?: return true
                val index = event.findPointerIndex(pointerId)
                if (index < 0) return true
                dispatchWordMenuTouch(WordMenuTouchPhase.MOVE, event.getX(index), event.getY(index))
                return true
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val pointerId = event.getPointerId(index)
                if (wordMenuPointerId != null && pointerId != wordMenuPointerId) return true
                dispatchWordMenuTouch(WordMenuTouchPhase.UP, event.getX(index), event.getY(index))
                wordMenuPointerId = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dispatchWordMenuTouch(WordMenuTouchPhase.CANCEL, event.x, event.y)
                wordMenuPointerId = null
                invalidate()
                return true
            }
            else -> return true
        }
    }

    private fun dispatchWordMenuTouch(phase: WordMenuTouchPhase, x: Float, y: Float) {
        val menu = wordMenu
        val layout = wordMenuLayout()
        if (menu == null || layout == null) {
            resetWordMenu()
            invalidate()
            return
        }
        val outcome = WordMenuInteraction.dispatch(
            wordMenuUi,
            phase,
            layout,
            menu.menu,
            x,
            y,
            touchSlop,
        )
        if (!outcome.consumed) return
        val closeReason = when (outcome.action) {
            is WordMenuTouchAction.SelectItem -> "confirmed_tap"
            WordMenuTouchAction.Dismiss -> "dismiss"
            WordMenuTouchAction.None -> when (phase) {
                WordMenuTouchPhase.DOWN -> "outside"
                WordMenuTouchPhase.CANCEL -> "dismiss"
                else -> "other"
            }
        }
        updateWordMenuUi(outcome.state, closeReason)
        if (!wordMenuUi.open) wordMenuPointerId = null
        when (val action = outcome.action) {
            WordMenuTouchAction.None, WordMenuTouchAction.Dismiss -> Unit
            is WordMenuTouchAction.SelectItem -> listener.onWordMenuItemSelected(action.index)
        }
        invalidate()
    }

    /** Starts a gesture for the pointer at [index]; ignored touches never enter the map. */
    private fun startPointer(event: MotionEvent, index: Int) {
        val pointerId = event.getPointerId(index)
        val x = event.getX(index)
        val y = event.getY(index)
        if (y < stripHeight) {
            val notice = AddWordNoticeLogic.active(addWordNotice, SystemClock.uptimeMillis())
            if (notice != null) {
                // While the notice overlays the strip only its undo button reacts; taps
                // elsewhere on the strip are swallowed so no hidden chip or menu opens.
                val layout = noticeLayout(notice, width.toFloat(), stripHeight) ?: return
                if (noticePointerId == null && layout.undoContains(x, y)) {
                    noticePointerId = pointerId
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    invalidate()
                } else if (stripTargetAt(x, y) != null) {
                    val slotIndex = SuggestionStrip.slotIndexAt(stripGeometry(), x, y)
                    val kind = (stripSlots.getOrNull(slotIndex ?: -1) as? SuggestionSlot.Chip)
                        ?.chip?.kind?.name
                    listener.onChipTapDropped(kind, slotIndex, "tap_blocked_notice")
                }
                return
            }
            val target = stripTargetAt(x, y) ?: return
            val slotIndex = SuggestionStrip.slotIndexAt(stripGeometry(), x, y) ?: return
            // The alternatives popup owns the strip while it is visible; the menu is not
            // open here, so only the dropped chip tap is traced.
            if (target is SuggestionTouchTarget.UnknownWord && popup != null) {
                listener.onChipTapDropped(null, slotIndex, "popup_blocked")
                return
            }
            if (activePointers.hasKind(PointerKind.STRIP)) return
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            val gesture = PointerGesture(pointerId, PointerKind.STRIP, downX = x, downY = y)
            gesture.stripIndex = slotIndex
            activePointers.add(gesture)
            updatePressScale()
            invalidate()
            return
        }
        ensureKeys()
        val keyArea = KeyRect(
            left = 0f,
            top = stripHeight,
            right = width.toFloat(),
            bottom = keyboardHeight().toFloat() - bottomInset,
        )
        val hit = KeyboardLayout.touchHitTest(keys, x, y, keyArea) ?: return
        activePointers.get(pointerId)?.let { removePointer(it) }
        // One tap tick per accepted pointer down (keys, DELETE and chips); long-press
        // timers keep their own LONG_PRESS feedback.
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val kind =
            if (hit.key.id == KeyboardController.KEY_SPACE) PointerKind.SPACE else PointerKind.KEY
        val gesture = PointerGesture(pointerId, kind, hit, x, y)
        activePointers.add(gesture)
        startPressReveal(x, y)
        updatePressScale()
        when (hit.key.action) {
            KeyAction.DELETE -> {
                listener.onDeleteBackward()
                val repeat = object : Runnable {
                    override fun run() {
                        val current = activePointers.get(pointerId)
                        if (current !== gesture) return
                        if (current.key?.key?.action != KeyAction.DELETE) return
                        listener.onDeleteBackward()
                        postDelayed(this, KeyboardController.DELETE_REPEAT_INTERVAL_MS)
                    }
                }
                gesture.deleteRepeatTask = repeat
                postDelayed(repeat, KeyboardController.DELETE_REPEAT_INITIAL_MS)
            }
            else -> when (controller.longPressAction(hit.key)) {
                LongPressAction.ALTERNATIVES, LongPressAction.OPEN_SETTINGS -> {
                    val task = object : Runnable {
                        override fun run() {
                            if (activePointers.get(pointerId) !== gesture) return
                            if (gesture.popupActive || popup != null) return
                            val anchor = gesture.key ?: return
                            val labels = controller.longPressLabels(anchor.key)
                            if (labels.isEmpty()) return
                            popup = PopupGeometry.layout(
                                anchor = anchor.rect,
                                count = labels.size,
                                viewWidth = width.toFloat(),
                                viewHeight = keyboardHeight().toFloat(),
                                density = density,
                                cellWidth = PopupGeometry.cellWidth(labels, density),
                            )
                            popupKey = anchor
                            popupAlternatives = labels
                            popupSelection = 0
                            gesture.popupActive = true
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            invalidate()
                        }
                    }
                    gesture.longPressTask = task
                    postDelayed(task, KeyboardController.LONG_PRESS_MS)
                }
                LongPressAction.SWITCH_IME -> {
                    val task = object : Runnable {
                        override fun run() {
                            if (activePointers.get(pointerId) !== gesture) return
                            val anchor = gesture.key ?: return
                            val isSpace = anchor.key.id == KeyboardController.KEY_SPACE
                            val isLanguage = anchor.key.action == KeyAction.SWITCH_LANGUAGE
                            if (!isSpace && !isLanguage) return
                            gesture.spaceLongPressFired = true
                            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            if (isSpace) {
                                pendingSpacePickerTriggerId = pointerId
                                listener.onSpaceLongPress()
                                if (!spacePickerUi.open) pendingSpacePickerTriggerId = null
                            } else {
                                listener.onLanguageKeyLongPress()
                            }
                            invalidate()
                        }
                    }
                    gesture.spaceLongPressTask = task
                    postDelayed(task, KeyboardController.SPACE_LONG_PRESS_MS)
                }
                LongPressAction.NONE -> Unit
            }
        }
        invalidate()
    }

    /** Applies one pointer's move; returns whether the frame needs a redraw. */
    private fun movePointer(gesture: PointerGesture, x: Float, y: Float): Boolean {
        when (gesture.kind) {
            PointerKind.STRIP -> {
                val hit = stripSlotIndexAt(x, y)
                if (hit != gesture.stripIndex) {
                    gesture.stripIndex = hit
                    updatePressScale()
                    return true
                }
                return false
            }
            else -> Unit
        }
        val key = gesture.key ?: return false
        if (gesture.popupActive) {
            val currentPopup = popup ?: return false
            val anchor = popupKey?.rect ?: return false
            val selection = PopupGeometry.highlightAt(currentPopup, anchor, x, y)
            if (selection != popupSelection) {
                popupSelection = selection
                return true
            }
            return false
        }
        if (gesture.spaceLongPressFired) {
            if (!KeyTouchSlop.contains(key.rect, x, y, touchSlop)) {
                removePointer(gesture)
                updatePressScale()
                return true
            }
            return false
        }
        if (gesture.kind == PointerKind.SPACE && !gesture.cursorMode) {
            val dx = x - gesture.downX
            val dy = y - gesture.downY
            if (CursorSlide.shouldEnterCursorMode(dx, dy, touchSlop)) {
                gesture.cursorMode = true
                gesture.spaceLongPressTask?.let { removeCallbacks(it) }
                gesture.spaceLongPressTask = null
                gesture.longPressTask?.let { removeCallbacks(it) }
                gesture.longPressTask = null
            } else if (CursorSlide.shouldCancelVertical(dx, dy, touchSlop)) {
                // A vertical slide abandons the space tap and its IME picker timer.
                removePointer(gesture)
                updatePressScale()
                return true
            } else {
                return false
            }
        }
        if (gesture.cursorMode) {
            // Sliding outside the key rect keeps cursor mode alive; only real steps redraw.
            val steps = CursorSlide.stepsBetween(x, gesture.cursorAnchorX, cursorStepPx)
            if (steps == 0) return false
            listener.onCursorMove(steps)
            gesture.cursorAnchorX += steps * cursorStepPx
            return true
        }
        if (!KeyTouchSlop.contains(key.rect, x, y, touchSlop)) {
            // Drifting past the key plus slop cancels tap, long-press and delete repeat.
            removePointer(gesture)
            updatePressScale()
            return true
        }
        return false
    }

    /** Finishes the gesture of the pointer that lifted; other pointers keep their state. */
    private fun finishPointer(pointerId: Int, x: Float, y: Float) {
        if (noticePointerId != null && pointerId == noticePointerId) {
            noticePointerId = null
            val notice = AddWordNoticeLogic.active(addWordNotice, SystemClock.uptimeMillis())
            val layout = notice?.let { noticeLayout(it, width.toFloat(), stripHeight) }
            invalidate()
            if (layout != null && layout.undoContains(x, y, touchSlop)) {
                listener.onAddWordNoticeUndo()
            }
            return
        }
        val gesture = activePointers.get(pointerId) ?: return
        when (gesture.kind) {
            PointerKind.STRIP -> {
                val target = stripTargetAt(x, y)
                val slotIndex = SuggestionStrip.slotIndexAt(stripGeometry(), x, y)
                removePointer(gesture)
                updatePressScale()
                when (target) {
                    is SuggestionTouchTarget.Chip ->
                        if (slotIndex != null) listener.onSuggestionSelected(slotIndex)
                    is SuggestionTouchTarget.UnknownWord -> openWordMenuFromStrip("strip", "strip_tap")
                    null -> Unit
                }
                invalidate()
            }
            PointerKind.KEY, PointerKind.SPACE -> finishKeyGesture(gesture, x, y)
        }
    }

    /**
     * Opens the pack picker overlay with the rows delivered by the service. An empty list
     * or a head-room too short for one row leaves the picker closed; opening drops any
     * live key gesture and remembers the long-press pointer whose tail must be ignored.
     */
    fun showSpacePicker(rows: List<SpacePickerRow>) {
        val trigger = pendingSpacePickerTriggerId
        pendingSpacePickerTriggerId = null
        if (rows.isEmpty()) return
        val layout = spacePickerLayout(rows.size)
        if (!SpacePickerGeometry.isUsable(layout)) return
        clearGesture()
        spacePickerRows = rows
        spacePickerPointerId = null
        spacePickerTriggerId = trigger
        spacePickerLabelKey = null
        setSpacePickerUi(SpacePickerInteraction.open())
        invalidate()
    }

    /** Modal touch handling for the open pack picker; the trigger pointer tail is swallowed. */
    private fun handleSpacePickerTouch(event: MotionEvent): Boolean {
        val trigger = spacePickerTriggerId
        if (trigger != null) {
            when (event.actionMasked) {
                MotionEvent.ACTION_CANCEL -> {
                    spacePickerTriggerId = null
                    dispatchSpacePickerTouch(SpacePickerTouchPhase.CANCEL, event.x, event.y)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.actionIndex) == trigger) {
                        spacePickerTriggerId = null
                    }
                    return true
                }
                else -> return true
            }
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (spacePickerPointerId != null) return true
                val pointerId = event.getPointerId(event.actionIndex)
                spacePickerPointerId = pointerId
                dispatchSpacePickerTouch(
                    SpacePickerTouchPhase.DOWN,
                    event.getX(event.actionIndex),
                    event.getY(event.actionIndex),
                )
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val pointerId = spacePickerPointerId ?: return true
                val index = event.findPointerIndex(pointerId)
                if (index < 0) return true
                dispatchSpacePickerTouch(SpacePickerTouchPhase.MOVE, event.getX(index), event.getY(index))
                return true
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val index = event.actionIndex
                val pointerId = event.getPointerId(index)
                if (spacePickerPointerId != null && pointerId != spacePickerPointerId) return true
                dispatchSpacePickerTouch(SpacePickerTouchPhase.UP, event.getX(index), event.getY(index))
                spacePickerPointerId = null
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dispatchSpacePickerTouch(SpacePickerTouchPhase.CANCEL, event.x, event.y)
                spacePickerPointerId = null
                return true
            }
            else -> return true
        }
    }

    private fun dispatchSpacePickerTouch(phase: SpacePickerTouchPhase, x: Float, y: Float) {
        if (!spacePickerUi.open) return
        val layout = spacePickerLayout(spacePickerRows.size)
        if (!SpacePickerGeometry.isUsable(layout)) {
            resetSpacePicker()
            invalidate()
            return
        }
        val outcome = SpacePickerInteraction.dispatch(spacePickerUi, phase, layout, x, y)
        if (!outcome.consumed) return
        setSpacePickerUi(outcome.state)
        if (!outcome.state.open) {
            spacePickerPointerId = null
            spacePickerTriggerId = null
        }
        when (val action = outcome.action) {
            SpacePickerTouchAction.None -> Unit
            is SpacePickerTouchAction.SelectRow -> {
                val row = spacePickerRows.getOrNull(action.index)
                if (row != null) {
                    when (row.kind) {
                        SpacePickerRowKind.PACK -> row.packId?.let { listener.onSpacePickerPackSelected(it) }
                        SpacePickerRowKind.SWITCH_IME -> listener.onSpacePickerSwitchIme()
                    }
                }
            }
        }
        invalidate()
    }

    private fun spacePickerLayout(rowCount: Int): SpacePickerLayout {
        val headroom = headroomHeight()
        if (width <= 0 || headroom <= 0 || rowCount <= 0) return SpacePickerGeometry.empty()
        val cached = spacePickerLayoutCache
        if (cached != null &&
            spacePickerLayoutRows == rowCount &&
            spacePickerLayoutWidth == width &&
            spacePickerLayoutHeight == headroom
        ) {
            return cached
        }
        val layout = SpacePickerGeometry.layout(
            rowCount = rowCount,
            viewWidth = width.toFloat(),
            headroomHeight = headroom.toFloat(),
            density = density,
        )
        spacePickerLayoutCache = layout
        spacePickerLayoutRows = rowCount
        spacePickerLayoutWidth = width
        spacePickerLayoutHeight = headroom
        return layout
    }

    /**
     * Opens the modal unknown-word menu for the strip state last delivered by the service
     * (a tap on a confirmed marked unknown word). Ignored when no actionable menu is active.
     */
    fun openWordMenu() {
        openWordMenuFromStrip("confirmed", "confirmed_tap")
        invalidate()
    }

    /**
     * Opens the unknown-word menu after a strip tap. The alternatives popup takes
     * precedence; otherwise concurrent pointers and the popup are dropped before the
     * modal menu opens so no key or strip gesture stays alive underneath.
     */
    private fun openWordMenuFromStrip(origin: String, reason: String) {
        val menu = wordMenu ?: return
        if (popup != null) {
            // Closing an actually open menu emits the single WORD_MENU close; with the
            // menu already closed there is nothing to report.
            if (wordMenuUi.open) {
                updateWordMenuUi(WordMenuInteraction.close(), "popup_blocked")
            }
            return
        }
        val opened = WordMenuInteraction.open(menu, suggestionsEnabled, wordMenuUi, origin)
        if (!opened.open) return
        // A repeated trigger for the same origin/window keeps the open state and its
        // scroll: no gesture drop, reset or second open.
        if (opened === wordMenuUi) return
        // A head-room too short for one row never opens a dead menu.
        val layout = wordMenuLayout() ?: return
        if (!WordMenuGeometry.isUsable(layout)) return
        clearGesture()
        updateWordMenuUi(opened, reason, origin)
        wordMenuPointerId = null
    }

    private fun finishKeyGesture(gesture: PointerGesture, x: Float, y: Float) {
        val currentPopup = popup
        val anchor = popupKey
        val alternatives = popupAlternatives
        if (gesture.popupActive && currentPopup != null && anchor != null) {
            // The highlighted cell wins (including nearest cells in gaps); no highlight cancels.
            // Enter's single entry opens Settings instead of committing text.
            val index = PopupGeometry.releaseIndex(popupSelection, alternatives.size)
            if (index != null) {
                if (controller.longPressAction(anchor.key) == LongPressAction.OPEN_SETTINGS) {
                    listener.onSettingsRequested()
                } else {
                    val beforeLayer = controller.layer
                    val beforeShift = controller.shift
                    val beforeSymbolsPage = controller.symbolsPage
                    val action = controller.commitAlternative(anchor.key, index)
                    if (action != null) listener.onCommitText(action.text)
                    if (controller.layer != beforeLayer || controller.shift != beforeShift ||
                        controller.symbolsPage != beforeSymbolsPage
                    ) {
                        listener.onKeyboardModeChanged()
                    }
                }
            }
        } else {
            val target = gesture.releaseCommitKey(x, y, touchSlop)
            if (target != null) performTap(target.key)
        }
        removePointer(gesture)
        updatePressScale()
        invalidate()
    }

    private fun performTap(key: KeySpec) {
        val beforeLayer = controller.layer
        val beforeShift = controller.shift
        val beforeSymbolsPage = controller.symbolsPage
        when (val action = controller.tap(key)) {
            null -> Unit
            is InputAction.Commit -> listener.onCommitText(action.text)
            InputAction.Delete -> listener.onDeleteBackward()
            InputAction.Enter -> listener.onEditorAction()
            InputAction.SwitchLanguage -> listener.onSwitchLanguage()
        }
        if (controller.layer != beforeLayer || controller.shift != beforeShift ||
            controller.symbolsPage != beforeSymbolsPage
        ) {
            listener.onKeyboardModeChanged()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val headroom = headroomHeight()
        val keyboardHeight = keyboardHeight()
        // Only the keyboard area paints its background; the head-room stays
        // transparent so the app behind shows around the menu panel.
        rect.set(0f, headroom.toFloat(), width.toFloat(), (headroom + keyboardHeight).toFloat())
        fillPaint.color = palette.background
        canvas.drawRect(rect, fillPaint)
        // Keyboard drawing keeps its local coordinates below the head-room.
        canvas.save()
        canvas.translate(0f, headroom.toFloat())
        drawSuggestionStrip(canvas)
        ensureKeys()
        for (positioned in keys) drawKey(canvas, positioned)
        val currentPopup = popup
        if (currentPopup != null) drawPopup(canvas, currentPopup)
        canvas.restore()
        val menu = wordMenu
        if (menu != null && wordMenuUi.open) {
            val layout = wordMenuLayout()
            if (layout == null || !WordMenuGeometry.isUsable(layout)) {
                resetWordMenu("other")
            } else {
                drawWordMenu(canvas, layout, menu, wordMenuUi)
            }
        }
        if (spacePickerUi.open) {
            val layout = spacePickerLayout(spacePickerRows.size)
            if (!SpacePickerGeometry.isUsable(layout)) {
                resetSpacePicker()
            } else {
                drawSpacePicker(canvas, layout)
            }
        }
    }

    private fun drawSuggestionStrip(canvas: Canvas) {
        val w = width.toFloat()
        val h = stripHeight
        rect.set(0f, 0f, w, h)
        fillPaint.color = palette.stripBackground
        canvas.drawRect(rect, fillPaint)
        rect.set(0f, h - strokeWidth, w, h)
        fillPaint.color = palette.stripBorder
        canvas.drawRect(rect, fillPaint)
        if (w <= 0f) return
        // The notice overlay replaces the strip content while active; slots and geometry
        // stay untouched so the strip returns to the unknown-word state on clear/undo.
        if (drawAddWordNotice(canvas, w, h)) return
        var occupied = 0
        var countIndex = 0
        while (countIndex < stripSlots.size) {
            if (stripSlots[countIndex] != SuggestionSlot.Empty) occupied++
            countIndex++
        }
        val content = if (suggestionsEnabled) {
            SuggestionStrip.content(occupied, hasDictionary)
        } else {
            SuggestionStripContent.EMPTY
        }
        when (content) {
            SuggestionStripContent.CHIPS -> {
                val cellWidth = w / SuggestionStrip.SLOT_COUNT
                val innerTop = strokeWidth
                val innerBottom = h - strokeWidth
                val topOneStyle = SuggestionStripHighlight.topOne(palette)
                var index = 0
                while (index < SuggestionStrip.SLOT_COUNT) {
                    val slot = stripSlots.getOrNull(index)
                    if (slot == null || slot == SuggestionSlot.Empty) {
                        index++
                        continue
                    }
                    val cellLeft = index * cellWidth
                    val cellRight = cellLeft + cellWidth
                    val innerLeft = cellLeft + strokeWidth
                    val innerRight = cellRight - strokeWidth
                    val pressedChip = stripPressedIndex == index
                    val topOne = isTopOneRecommendation(stripSlots, index)
                    when (slot) {
                        is SuggestionSlot.Chip -> {
                            val chip = slot.chip
                            val correction = chip.kind == SuggestionKind.CORRECTION
                            when {
                                pressedChip -> {
                                    val centerX = (innerLeft + innerRight) / 2f
                                    val centerY = (innerTop + innerBottom) / 2f
                                    val halfWidth = (innerRight - innerLeft) * pressScale / 2f
                                    val halfHeight = (innerBottom - innerTop) * pressScale / 2f
                                    rect.set(
                                        centerX - halfWidth,
                                        centerY - halfHeight,
                                        centerX + halfWidth,
                                        centerY + halfHeight,
                                    )
                                    fillPaint.color = palette.stripPressedFill
                                    canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
                                }
                                topOne -> {
                                    // Accent outline plus bold text marks the recommendation
                                    // without relying on color alone (WCAG 1.4.1).
                                    rect.set(innerLeft, innerTop, innerRight, innerBottom)
                                    strokePaint.color = topOneStyle.outlineColor
                                    strokePaint.strokeWidth = strokeWidth
                                    canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, strokePaint)
                                }
                                correction -> {
                                    rect.set(innerLeft, innerTop, innerRight, innerBottom)
                                    fillPaint.color = palette.stripCorrectionFill
                                    canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
                                }
                                index > 0 && stripSlots.getOrNull(index - 1) is SuggestionSlot.Chip -> {
                                    rect.set(
                                        cellLeft,
                                        7f * density,
                                        cellLeft + strokeWidth,
                                        h - 7f * density,
                                    )
                                    fillPaint.color = palette.stripDivider
                                    canvas.drawRect(rect, fillPaint)
                                }
                            }
                            val color = when {
                                pressedChip -> palette.stripPressedText
                                topOne -> topOneStyle.textColor
                                correction -> palette.stripCorrectionText
                                else -> palette.stripText
                            }
                            val bold = topOne && !pressedChip && topOneStyle.bold
                            if (bold) textPaint.typeface = typefaces.bodyBold
                            drawCenteredTextBounds(
                                canvas,
                                SuggestionPolicy.chipLabel(chip),
                                innerLeft,
                                innerTop,
                                innerRight - innerLeft,
                                innerBottom - innerTop,
                                color,
                                labelTextSize,
                            )
                            if (bold) textPaint.typeface = typefaces.bodyMedium
                        }
                        is SuggestionSlot.UnknownWord -> {
                            // Fade the chip while the modal menu is open; only painting
                            // changes, never the slots, touch routing or trace kinds.
                            val menuOpen = wordMenuUi.open
                            if (pressedChip) {
                                val centerX = (innerLeft + innerRight) / 2f
                                val centerY = (innerTop + innerBottom) / 2f
                                val halfWidth = (innerRight - innerLeft) * pressScale / 2f
                                val halfHeight = (innerBottom - innerTop) * pressScale / 2f
                                rect.set(
                                    centerX - halfWidth,
                                    centerY - halfHeight,
                                    centerX + halfWidth,
                                    centerY + halfHeight,
                                )
                                fillPaint.color = UnknownWordChipLayout.attenuatedColor(
                                    palette.stripPressedFill,
                                    menuOpen,
                                )
                                canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
                            } else {
                                rect.set(innerLeft, innerTop, innerRight, innerBottom)
                                fillPaint.color = UnknownWordChipLayout.attenuatedColor(
                                    palette.wordChipFill,
                                    menuOpen,
                                )
                                canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
                            }
                            val color = UnknownWordChipLayout.attenuatedColor(
                                if (pressedChip) palette.stripPressedText else palette.wordChipText,
                                menuOpen,
                            )
                            drawUnknownWordChip(
                                canvas,
                                slot.word,
                                innerLeft,
                                innerTop,
                                innerRight,
                                innerBottom,
                                color,
                                pressedChip,
                            )
                        }
                        SuggestionSlot.Empty -> Unit
                    }
                    index++
                }
            }
            SuggestionStripContent.NO_DICTIONARY -> {
                drawCenteredTextBounds(
                    canvas,
                    KeyboardLayout.LABEL_NO_DICTIONARY,
                    0f,
                    0f,
                    w,
                    h,
                    palette.stripMutedText,
                    labelTextSize,
                )
            }
            SuggestionStripContent.EMPTY -> Unit
        }
    }

    /**
     * Draws the unknown word fitted by code points with its wavy red underline plus the
     * leading `Nueva` marker that states the chip opens the word menu.
     */
    private fun drawAddWordNotice(canvas: Canvas, w: Float, h: Float): Boolean {
        val notice = AddWordNoticeLogic.active(addWordNotice, SystemClock.uptimeMillis())
            ?: return false
        val layout = noticeLayout(notice, w, h) ?: return false
        val pressed = noticePointerId != null
        textPaint.textSize = labelTextSize
        val baseline = (layout.undoTop + layout.undoBottom) / 2f -
            (textPaint.ascent() + textPaint.descent()) / 2f
        if (layout.confirmation.isNotEmpty()) {
            textPaint.color = palette.stripText
            canvas.drawText(layout.confirmation, layout.confirmationLeft, baseline, textPaint)
        }
        rect.set(layout.undoLeft, layout.undoTop, layout.undoRight, layout.undoBottom)
        fillPaint.color = if (pressed) palette.stripPressedFill else palette.stripCorrectionFill
        canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
        strokePaint.color = palette.stripCorrectionText
        strokePaint.strokeWidth = strokeWidth
        canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, strokePaint)
        textPaint.color = if (pressed) palette.stripPressedText else palette.stripCorrectionText
        canvas.drawText(
            layout.undoLabel,
            layout.undoLeft + AddWordNoticeLayout.UNDO_PADDING_DP * density,
            baseline,
            textPaint,
        )
        return true
    }

    private fun noticeLayout(
        notice: AddWordNotice,
        w: Float,
        h: Float,
    ): AddWordNoticeLayout.Layout? {
        val confirmation = context.getString(R.string.add_word_notice, notice.word)
        val undo = context.getString(R.string.add_word_notice_undo)
        val cached = noticeLayoutCache
        if (cached != null && noticeCacheConfirmation == confirmation &&
            noticeCacheUndo == undo && noticeCacheWidth == width && noticeCacheHeight == h
        ) {
            return cached
        }
        textPaint.textSize = labelTextSize
        val computed = AddWordNoticeLayout.layout(confirmation, undo, w, h, density) { candidate ->
            textPaint.measureText(candidate)
        }
        noticeCacheConfirmation = confirmation
        noticeCacheUndo = undo
        noticeCacheWidth = width
        noticeCacheHeight = h
        noticeLayoutCache = computed
        return computed
    }

    private fun drawUnknownWordChip(
        canvas: Canvas,
        word: String,
        innerLeft: Float,
        innerTop: Float,
        innerRight: Float,
        innerBottom: Float,
        color: Int,
        pressed: Boolean,
    ) {
        val layout = unknownWordChipLayout(word, innerRight - innerLeft) ?: return
        // The paint is shared with the keys drawn after the strip, so its size must be
        // restored on every frame instead of relying on a cache miss having set it.
        textPaint.textSize = labelTextSize
        val centerX = (innerLeft + innerRight) / 2f
        val baseline = innerTop + (innerBottom - innerTop) / 2f -
            (textPaint.ascent() + textPaint.descent()) / 2f
        textPaint.color = color
        val startX = centerX - layout.totalWidth / 2f
        canvas.drawText(layout.marker, startX + layout.markerWidth / 2f, baseline, textPaint)
        if (layout.word.isEmpty()) return
        val wordCenterX = startX + layout.markerWidth + layout.gap + layout.wordWidth / 2f
        canvas.drawText(layout.word, wordCenterX, baseline, textPaint)
        val waveLeft = max(innerLeft + 2f * density, wordCenterX - layout.wordWidth / 2f)
        val waveRight = minOf(innerRight - 2f * density, wordCenterX + layout.wordWidth / 2f)
        val waveY = baseline + textPaint.descent() +
            (WordUnderline.AMPLITUDE_DP + 0.5f) * density
        val underlineColor = if (pressed) palette.stripPressedText else palette.wordUnderline
        drawWaveUnderline(canvas, waveLeft, waveRight, waveY, underlineColor)
    }

    private fun unknownWordChipLayout(word: String, chipWidth: Float): UnknownWordChipLayout.Layout? {
        textPaint.textSize = labelTextSize
        val cached = stripWordLayout
        if (cached != null && stripWordCacheWord == word && stripWordCacheViewWidth == width) {
            return cached
        }
        val computed = UnknownWordChipLayout.layout(word, chipWidth, density) { candidate ->
            textPaint.measureText(candidate)
        }
        stripWordCacheWord = word
        stripWordCacheViewWidth = width
        stripWordLayout = computed
        return computed
    }

    /** Strokes a deterministic wavy underline clipped to [startX, endX]. */
    private fun drawWaveUnderline(
        canvas: Canvas,
        startX: Float,
        endX: Float,
        baselineY: Float,
        color: Int,
    ) {
        if (endX <= startX) return
        val amplitude = WordUnderline.AMPLITUDE_DP * density
        val wavelength = WordUnderline.WAVELENGTH_DP * density
        val segments = WordUnderline.segmentCount(endX - startX, wavelength)
        if (segments <= 0) return
        val needed = (segments + 1) * 2
        if (waveBuffer.size < needed) waveBuffer = FloatArray(needed)
        val points = WordUnderline.fillWavePoints(
            waveBuffer,
            startX,
            endX,
            baselineY,
            amplitude,
            wavelength,
        )
        if (points <= 0) return
        wavePath.reset()
        wavePath.moveTo(waveBuffer[0], waveBuffer[1])
        var i = 1
        while (i < points) {
            wavePath.lineTo(waveBuffer[i * 2], waveBuffer[i * 2 + 1])
            i++
        }
        strokePaint.color = color
        strokePaint.strokeWidth = WordUnderline.STROKE_WIDTH_DP * density
        canvas.drawPath(wavePath, strokePaint)
        strokePaint.strokeWidth = strokeWidth
    }

    private fun drawKey(canvas: Canvas, positioned: PositionedKey) {
        val key = positioned.key
        val r = positioned.rect
        val isCurrency = key.id == KeyboardLayout.CURRENCY_KEY_ID
        var fill = palette.keyFill
        var border = palette.keyBorder
        var textColor = palette.keyText

        when (key.action) {
            KeyAction.ENTER -> {
                fill = palette.enterFill
                border = palette.enterBorder
                textColor = palette.enterText
            }
            KeyAction.SHIFT -> when (controller.shift) {
                ShiftState.OFF -> {
                    fill = palette.functionFill
                    border = palette.functionBorder
                    textColor = palette.functionText
                }
                ShiftState.ONCE -> {
                    fill = palette.shiftOnceFill
                    border = palette.shiftOnceBorder
                    textColor = palette.shiftOnceText
                }
                ShiftState.ON -> {
                    fill = palette.shiftOnFill
                    border = palette.shiftOnBorder
                    textColor = palette.shiftOnText
                }
            }
            KeyAction.DELETE -> {
                fill = palette.functionFill
                border = palette.functionBorder
                textColor = palette.functionText
            }
            KeyAction.LAYER, KeyAction.SYMBOLS_PAGE, KeyAction.SWITCH_LANGUAGE -> {
                fill = palette.layerFill
                border = palette.layerBorder
                textColor = palette.layerText
            }
            KeyAction.TEXT -> if (key.id == KeyboardController.KEY_SPACE) {
                textColor = palette.spaceText
            }
        }
        if (isCurrency) {
            // Gold coin styling in both themes so the currency key reads apart from symbols.
            fill = palette.currencyFill
            border = palette.currencyBorder
            textColor = palette.currencyText
        }

        val pressedKey = activePointers.isKeyPressed(key.id)
        val bloodKeys = keyboardTheme == KeyboardTheme.BLOOD
        if (pressedKey && !bloodKeys && !isCurrency) {
            // Classic keys keep the instant pressed look.
            fill = palette.pressedFill
            border = palette.pressedBorder
            palette.pressedText?.let { textColor = it }
        }
        if (pressedKey && isCurrency) {
            fill = palette.currencyPressedFill
            border = palette.currencyPressedBorder
            textColor = palette.currencyText
        }

        if (pressedKey && pressScale < 0.999f) {
            val halfWidth = r.width * pressScale / 2f
            val halfHeight = r.height * pressScale / 2f
            rect.set(
                r.centerX - halfWidth,
                r.centerY - halfHeight,
                r.centerX + halfWidth,
                r.centerY + halfHeight,
            )
        } else {
            rect.set(r.left, r.top, r.right, r.bottom)
        }

        var hintColor = palette.hintText
        if (pressedKey && !bloodKeys && !isCurrency) hintColor = palette.pressedText ?: palette.hintText
        if (isCurrency) hintColor = palette.currencyText
        val activeShape = KeyShape.forTheme(keyboardTheme, keyShape)
        // Local coordinates let the fixed gradient span this key's own height and keep
        // every shape path origin-based for both themes.
        localKeyRect.set(0f, 0f, rect.width(), rect.height())
        buildKeyPath(activeShape, localKeyRect)
        val keySave = canvas.save()
        canvas.translate(rect.left, rect.top)
        if (bloodKeys) {
            if (key.action == KeyAction.TEXT && !isCurrency) {
                canvas.drawPath(keyPath, bloodKeyFillPaint)
            } else {
                fillPaint.color = fill
                canvas.drawPath(keyPath, fillPaint)
            }
            var borderColor = border
            if (pressedKey && !isCurrency) {
                val progress = pressRevealProgress
                borderColor = BloodTheme.lerpColor(
                    palette.pressRevealStart,
                    palette.pressRevealEnd,
                    progress,
                )
                if (progress > 0f) {
                    val cx = rect.width() / 2f
                    val cy = rect.height() / 2f
                    val touchX = cx + (pressRevealTouchX - r.centerX) * pressScale
                    val touchY = cy + (pressRevealTouchY - r.centerY) * pressScale
                    val farX = max(abs(touchX), abs(rect.width() - touchX))
                    val farY = max(abs(touchY), abs(rect.height() - touchY))
                    val maxDistance = sqrt(farX * farX + farY * farY)
                    val radius = maxDistance * progress
                    fillPaint.color = BloodTheme.lerpColor(
                        palette.pressRevealStart,
                        palette.pressRevealEnd,
                        progress,
                    )
                    val revealSave = canvas.save()
                    canvas.clipPath(keyPath)
                    canvas.drawCircle(touchX, touchY, radius, fillPaint)
                    canvas.restoreToCount(revealSave)
                    val dx = touchX - cx
                    val dy = touchY - cy
                    if (radius * radius >= dx * dx + dy * dy) {
                        textColor = palette.pressedText ?: textColor
                        hintColor = palette.pressedText ?: hintColor
                    }
                }
            }
            strokePaint.strokeWidth = strokeWidth
            strokePaint.color = borderColor
            canvas.drawPath(keyPath, strokePaint)
        } else {
            fillPaint.color = fill
            canvas.drawPath(keyPath, fillPaint)
            strokePaint.strokeWidth = strokeWidth
            strokePaint.color = border
            canvas.drawPath(keyPath, strokePaint)
        }
        canvas.restoreToCount(keySave)

        val label = controller.labelFor(key)
        if (label.isNotBlank()) {
            val baseSize = when {
                key.id == KeyboardController.KEY_SPACE -> spaceTextSize
                key.isLetter -> letterTextSize
                else -> labelTextSize
            }
            if (key.action == KeyAction.ENTER) {
                drawEnterKeyLabel(canvas, label, rect, textColor, baseSize)
            } else {
                drawCenteredTextBounds(
                    canvas,
                    label,
                    rect.left,
                    rect.top,
                    rect.width(),
                    rect.height(),
                    textColor,
                    baseSize,
                )
            }
        }
        val hint = controller.alternativeHint(key)
        // The currency key's first alternative equals its label, so the corner hint would
        // only duplicate the symbol; long-press still opens the popup.
        val showHint = hint != null &&
            !(key.id == KeyboardLayout.CURRENCY_KEY_ID && hint == label)
        if (hint != null && showHint) {
            hintPaint.color = hintColor
            if (activeShape == KeyShape.ROUND) {
                // Rounded keycaps are capsules/circles: keep the hint inside the top cap.
                val radius = minOf(rect.width(), rect.height()) / 2f
                val baseline = rect.top + radius * 0.80f
                canvas.drawText(hint, rect.centerX() + radius * 0.45f, baseline, hintPaint)
            } else {
                // Drop tapers at the top and square is flat, so the lower right stays clear.
                val baseline = rect.bottom - 6f * density
                canvas.drawText(hint, rect.right - 8f * density, baseline, hintPaint)
            }
        }
    }

    /** Draws the Enter key's gear icon plus its label as one centered group. */
    private fun drawEnterKeyLabel(
        canvas: Canvas,
        label: String,
        r: RectF,
        color: Int,
        baseSize: Float,
    ) {
        textPaint.textSize = baseSize
        val measured = textPaint.measureText(label)
        EnterKeyLabel.layoutInto(
            enterLabelLayout,
            r.left,
            r.top,
            r.width(),
            r.height(),
            measured,
            baseSize,
            density,
        )
        textPaint.textSize = enterLabelLayout.textSize
        textPaint.color = color
        val baseline = enterLabelLayout.textCenterY -
            (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(label, enterLabelLayout.textCenterX, baseline, textPaint)
        drawGear(canvas, enterLabelLayout.iconLeft, enterLabelLayout.iconTop, enterLabelLayout.iconSize, color)
    }

    /** Scale-transforms the unit gear into the icon box; fillPaint is reused. */
    private fun drawGear(canvas: Canvas, left: Float, top: Float, size: Float, color: Int) {
        if (size <= 0f) return
        val save = canvas.save()
        canvas.translate(left, top)
        canvas.scale(size, size)
        fillPaint.color = color
        canvas.drawPath(gearPath, fillPaint)
        canvas.restoreToCount(save)
    }

    /** Builds an 8-tooth gear with a hollow center in a 0..1 box once per view. */
    private fun buildGearPath(): Path {
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        val center = 0.5f
        val teeth = 8
        val step = (2.0 * PI / teeth).toFloat()
        val outerRadius = 0.47f
        val rootRadius = 0.32f
        val outerHalf = step * 0.19f
        val rootHalf = step * 0.31f
        var started = false
        fun point(angle: Float, radius: Float) {
            val x = center + cos(angle) * radius
            val y = center + sin(angle) * radius
            if (started) {
                path.lineTo(x, y)
            } else {
                path.moveTo(x, y)
                started = true
            }
        }
        for (tooth in 0 until teeth) {
            val base = tooth * step - (PI / 2.0).toFloat()
            point(base - rootHalf, rootRadius)
            point(base - outerHalf, outerRadius)
            point(base + outerHalf, outerRadius)
            point(base + rootHalf, rootRadius)
        }
        path.close()
        path.addCircle(center, center, 0.15f, Path.Direction.CCW)
        return path
    }

    /** Reuses one Path for every keycap shape to keep onDraw allocation-free. */
    private fun buildKeyPath(shape: KeyShape, r: RectF) {
        val w = r.width()
        val h = r.height()
        if (w <= 0f || h <= 0f) {
            keyPath.reset()
            return
        }
        when (shape) {
            KeyShape.DROP -> buildDropPath(r)
            KeyShape.SQUARE, KeyShape.ROUND -> {
                val radius = BloodTheme.keyShapeCornerRadius(shape, minOf(w, h), density)
                keyPath.reset()
                keyPath.addRoundRect(r, radius, radius, Path.Direction.CW)
            }
        }
    }

    /**
     * Soft blood drop: a slightly off-center rounded tip leans into full-width shoulders
     * and a broad bulb with generous rounded bottom corners. Fits the key rect exactly.
     */
    private fun buildDropPath(r: RectF) {
        val w = r.width()
        val h = r.height()
        val corner = BloodTheme.dropCornerRadius(minOf(w, h), density)
        val tipX = r.left + w * 0.54f
        val shoulderY = r.top + h * 0.52f
        val bottomStart = r.bottom - corner
        val k = corner * 0.5523f
        keyPath.reset()
        keyPath.moveTo(tipX, r.top)
        keyPath.cubicTo(
            r.left + w * 0.66f, r.top + h * 0.05f,
            r.right, r.top + h * 0.26f,
            r.right, shoulderY,
        )
        keyPath.lineTo(r.right, bottomStart)
        keyPath.cubicTo(
            r.right, bottomStart + k,
            r.right - corner + k, r.bottom,
            r.right - corner, r.bottom,
        )
        keyPath.lineTo(r.left + corner, r.bottom)
        keyPath.cubicTo(
            r.left + corner - k, r.bottom,
            r.left, bottomStart + k,
            r.left, bottomStart,
        )
        keyPath.lineTo(r.left, shoulderY)
        keyPath.cubicTo(
            r.left, r.top + h * 0.26f,
            r.left + w * 0.42f, r.top + h * 0.05f,
            tipX, r.top,
        )
        keyPath.close()
    }

    private fun drawPopup(canvas: Canvas, layout: PopupLayout) {
        val r = layout.rect
        rect.set(r.left, r.top, r.right, r.bottom)
        fillPaint.color = palette.popupBackground
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, fillPaint)
        strokePaint.color = palette.popupBorder
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, strokePaint)
        strokePaint.strokeWidth = strokeWidth

        // Hot path: index loop over the precomputed cells with the shared RectF so a frame
        // allocates neither an iterator nor per-cell KeyRect objects.
        val cells = layout.cells
        val selection = popupSelection ?: -1
        var index = 0
        while (index < cells.size) {
            val cell = cells[index]
            val selected = selection == index
            rect.set(
                cell.left + strokeWidth,
                cell.top + strokeWidth,
                cell.right - strokeWidth,
                cell.bottom - strokeWidth,
            )
            if (selected) {
                fillPaint.color = palette.popupSelectedFill
                canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
            }
            if (index < popupAlternatives.size) {
                val label = popupAlternatives[index]
                val color = if (selected) palette.popupSelectedText else palette.popupText
                drawCenteredTextBounds(
                    canvas,
                    label,
                    rect.left,
                    rect.top,
                    rect.width(),
                    rect.height(),
                    color,
                    popupTextSize,
                )
            }
            index++
        }
    }

    /**
     * Draws the unknown-word menu overlay after the keyboard: rounded panel, fixed
     * truncated word title with the wavy underline and the rows scrolled and clipped to
     * the viewport (ADD_WORD accented, DISMISS muted, pressed row highlighted).
     */
    private fun drawWordMenu(
        canvas: Canvas,
        layout: WordMenuLayout,
        menu: UnknownWordState,
        ui: WordMenuUiState,
    ) {
        val panel = layout.panel
        if (panel.width <= 0f || panel.height <= 0f) return
        rect.set(panel.left, panel.top, panel.right, panel.bottom)
        fillPaint.color = palette.popupBackground
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, fillPaint)
        strokePaint.color = palette.popupBorder
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, strokePaint)
        strokePaint.strokeWidth = strokeWidth
        updateMenuLabelCache(layout, menu)
        drawWordMenuTitle(canvas, layout)
        drawWordMenuRows(canvas, layout, menu, ui)
        drawWordMenuOverflow(canvas, layout)
    }

    /** Width available to the title text once the overflow indicator slot is reserved. */
    private fun menuTitleAvailableWidth(layout: WordMenuLayout): Float {
        val titlePadX = 2f * density
        val overflowSpace = if (WordMenuGeometry.hasOverflow(layout)) {
            layout.overflow.width + WordMenuGeometry.OVERFLOW_GAP_DP * density
        } else {
            0f
        }
        return (layout.title.width - 2f * titlePadX - overflowSpace).coerceAtLeast(0f)
    }

    private fun drawWordMenuTitle(canvas: Canvas, layout: WordMenuLayout) {
        val title = layout.title
        if (title.width <= 0f || title.height <= 0f) return
        val titlePadX = 2f * density
        if (menuTitleLabel.isNotEmpty()) {
            menuTextPaint.typeface = typefaces.bodyBold
            menuTextPaint.textSize = menuTitleTextSize
            menuTextPaint.textAlign = Paint.Align.LEFT
            menuTextPaint.color = palette.popupText
            val baseline = title.top + title.height / 2f -
                (menuTextPaint.ascent() + menuTextPaint.descent()) / 2f
            val textLeft = title.left + titlePadX
            canvas.drawText(menuTitleLabel, textLeft, baseline, menuTextPaint)
            val measured = menuTextPaint.measureText(menuTitleLabel)
            val waveEnd = (textLeft + measured)
                .coerceAtMost(textLeft + menuTitleAvailableWidth(layout))
            val waveY = baseline + menuTextPaint.descent() +
                (WordUnderline.AMPLITUDE_DP + 0.5f) * density
            drawWaveUnderline(canvas, textLeft, waveEnd, waveY, palette.wordUnderline)
        }
    }

    /**
     * Draws the "more rows below" hint in the reserved area outside the row viewport:
     * a theme divider on the edge facing the rows plus a muted `más` label.
     */
    private fun drawWordMenuOverflow(canvas: Canvas, layout: WordMenuLayout) {
        if (!WordMenuGeometry.hasOverflow(layout)) return
        val overflow = layout.overflow
        val below = overflow.top >= layout.viewport.bottom - 0.001f
        fillPaint.color = palette.stripDivider
        if (below) {
            rect.set(overflow.left, overflow.top, overflow.right, overflow.top + strokeWidth)
            canvas.drawRect(rect, fillPaint)
        } else {
            rect.set(overflow.left, overflow.top, overflow.left + strokeWidth, overflow.bottom)
            canvas.drawRect(rect, fillPaint)
        }
        val textSize = minOf(menuRowTextSize, overflow.height * 0.72f).coerceAtLeast(minTextSize)
        menuTextPaint.typeface = typefaces.bodyBold
        menuTextPaint.textSize = textSize
        menuTextPaint.textAlign = Paint.Align.CENTER
        menuTextPaint.color = palette.stripMutedText
        val baseline = overflow.top + overflow.height / 2f -
            (menuTextPaint.ascent() + menuTextPaint.descent()) / 2f
        canvas.drawText(WordMenuGeometry.OVERFLOW_LABEL, overflow.centerX, baseline, menuTextPaint)
        menuTextPaint.textAlign = Paint.Align.LEFT
    }

    private fun drawWordMenuRows(
        canvas: Canvas,
        layout: WordMenuLayout,
        menu: UnknownWordState,
        ui: WordMenuUiState,
    ) {
        val viewport = layout.viewport
        if (viewport.width <= 0f || viewport.height <= 0f) return
        menuTextPaint.typeface = typefaces.bodyMedium
        menuTextPaint.textSize = menuRowTextSize
        menuTextPaint.textAlign = Paint.Align.LEFT
        val rowPadX = 4f * density
        val separatorGap = WordMenuGeometry.GAP_DP * density
        // Partially scrolled rows keep their full-height rects; clip them to the viewport.
        val save = canvas.save()
        canvas.clipRect(viewport.left, viewport.top, viewport.right, viewport.bottom)
        var rowIndex = 0
        while (rowIndex < layout.rows.size) {
            val row = layout.rows[rowIndex]
            val absolute = layout.visibleRange.first + rowIndex
            val item = menu.menu.getOrNull(absolute)
            val pressed = ui.pressedRow == absolute
            if (item != null &&
                (item.kind == WordMenuItemKind.ADD_WORD || item.kind == WordMenuItemKind.DISMISS)
            ) {
                val lineY = row.top - separatorGap / 2f
                rect.set(row.left, lineY - strokeWidth / 2f, row.right, lineY + strokeWidth / 2f)
                fillPaint.color = palette.stripDivider
                canvas.drawRect(rect, fillPaint)
            }
            if (pressed) {
                rect.set(
                    row.left + strokeWidth,
                    row.top + strokeWidth,
                    row.right - strokeWidth,
                    row.bottom - strokeWidth,
                )
                fillPaint.color = palette.popupSelectedFill
                canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
            }
            val color = when {
                pressed -> palette.popupSelectedText
                item == null -> palette.popupText
                item.kind == WordMenuItemKind.ADD_WORD -> palette.wordUnderline
                item.kind == WordMenuItemKind.DISMISS -> palette.stripMutedText
                else -> palette.popupText
            }
            menuTextPaint.color = color
            val label = menuRowLabels.getOrNull(rowIndex) ?: item?.label ?: ""
            if (label.isNotEmpty() && row.height > 0f) {
                val baseline = row.top + row.height / 2f -
                    (menuTextPaint.ascent() + menuTextPaint.descent()) / 2f
                canvas.drawText(label, row.left + rowPadX, baseline, menuTextPaint)
            }
            rowIndex++
        }
        canvas.restoreToCount(save)
    }

    private fun updateMenuLabelCache(layout: WordMenuLayout, menu: UnknownWordState) {
        val key = wordMenuLabelCacheKey(menu, layout, width)
        if (menuCacheKey == key) return
        menuCacheKey = key
        val firstRowWidth = key.rowWidth
        val measure: (String) -> Float = { candidate -> menuTextPaint.measureText(candidate) }
        val titleAvailable = if (layout.title.width > 0f) menuTitleAvailableWidth(layout) else 0f
        menuTextPaint.typeface = typefaces.bodyBold
        menuTextPaint.textSize = menuTitleTextSize
        menuTitleLabel = if (layout.title.width > 0f) {
            WordTextFit.fit(menu.word, titleAvailable, measure)
        } else {
            ""
        }
        menuTextPaint.typeface = typefaces.bodyMedium
        menuTextPaint.textSize = menuRowTextSize
        val rowPadX = 4f * density
        val rowAvailable = (firstRowWidth - 2f * rowPadX).coerceAtLeast(0f)
        val labels = ArrayList<String>(layout.rows.size)
        var rowIndex = 0
        while (rowIndex < layout.rows.size) {
            val absolute = layout.visibleRange.first + rowIndex
            val label = menu.menu.getOrNull(absolute)?.label ?: ""
            labels.add(if (firstRowWidth > 0f) WordTextFit.fit(label, rowAvailable, measure) else label)
            rowIndex++
        }
        menuRowLabels = labels
    }

    /**
     * Draws the pack picker overlay: rounded panel, one row per enabled pack (active in
     * bold with a check mark) and the switch-keyboard row below a theme divider.
     */
    private fun drawSpacePicker(canvas: Canvas, layout: SpacePickerLayout) {
        val panel = layout.panel
        if (panel.width <= 0f || panel.height <= 0f) return
        rect.set(panel.left, panel.top, panel.right, panel.bottom)
        fillPaint.color = palette.popupBackground
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, fillPaint)
        strokePaint.color = palette.popupBorder
        strokePaint.strokeWidth = 1.5f * density
        canvas.drawRoundRect(rect, windowCornerRadius, windowCornerRadius, strokePaint)
        strokePaint.strokeWidth = strokeWidth
        updateSpacePickerLabels(layout)
        val pressedRow = spacePickerUi.pressedRow
        val gap = SpacePickerGeometry.GAP_DP * density
        var index = 0
        while (index < layout.rows.size) {
            val row = layout.rows[index]
            val item = spacePickerRows.getOrNull(index)
            if (item?.kind == SpacePickerRowKind.SWITCH_IME) {
                val lineY = row.top - gap / 2f
                rect.set(row.left, lineY - strokeWidth / 2f, row.right, lineY + strokeWidth / 2f)
                fillPaint.color = palette.stripDivider
                canvas.drawRect(rect, fillPaint)
            }
            val pressed = pressedRow == index
            if (pressed) {
                rect.set(
                    row.left + strokeWidth,
                    row.top + strokeWidth,
                    row.right - strokeWidth,
                    row.bottom - strokeWidth,
                )
                fillPaint.color = palette.popupSelectedFill
                canvas.drawRoundRect(rect, chipCornerRadius, chipCornerRadius, fillPaint)
            }
            if (item != null) {
                val color = if (pressed) palette.popupSelectedText else palette.popupText
                val label = spacePickerLabels.getOrNull(index) ?: item.label
                menuTextPaint.typeface = if (item.active) typefaces.bodyBold else typefaces.bodyMedium
                menuTextPaint.textSize = menuRowTextSize
                menuTextPaint.textAlign = Paint.Align.LEFT
                menuTextPaint.color = color
                if (label.isNotEmpty() && row.height > 0f) {
                    val baseline = row.top + row.height / 2f -
                        (menuTextPaint.ascent() + menuTextPaint.descent()) / 2f
                    canvas.drawText(label, row.left + spacePickerRowPadX, baseline, menuTextPaint)
                }
                if (item.active) drawSpacePickerCheck(canvas, row, color)
            }
            index++
        }
    }

    private fun drawSpacePickerCheck(canvas: Canvas, row: KeyRect, color: Int) {
        val size = minOf(12f * density, row.height * 0.3f)
        if (!(size > 0f)) return
        val centerX = row.right - spacePickerRowPadX - spacePickerCheckWidth / 2f
        val centerY = row.top + row.height / 2f
        keyPath.reset()
        keyPath.moveTo(centerX - 0.38f * size, centerY + 0.02f * size)
        keyPath.lineTo(centerX - 0.1f * size, centerY + 0.3f * size)
        keyPath.lineTo(centerX + 0.4f * size, centerY - 0.32f * size)
        checkPaint.color = color
        checkPaint.strokeWidth = 1.8f * density
        canvas.drawPath(keyPath, checkPaint)
    }

    private fun updateSpacePickerLabels(layout: SpacePickerLayout) {
        val rowWidth = layout.rows.firstOrNull()?.width ?: 0f
        if (rowWidth <= 0f) {
            spacePickerLabels = emptyList()
            return
        }
        var hash = 1
        for (row in spacePickerRows) {
            hash = 31 * hash + row.kind.ordinal
            hash = 31 * hash + row.label.hashCode()
            hash = 31 * hash + if (row.active) 1 else 0
        }
        val key = 31 * hash + rowWidth.toBits()
        if (spacePickerLabelKey == key) return
        spacePickerLabelKey = key
        val available = (rowWidth - 2f * spacePickerRowPadX - spacePickerCheckWidth - spacePickerCheckGap)
            .coerceAtLeast(0f)
        val measure: (String) -> Float = { candidate -> menuTextPaint.measureText(candidate) }
        val labels = ArrayList<String>(spacePickerRows.size)
        for (row in spacePickerRows) {
            menuTextPaint.typeface = if (row.active) typefaces.bodyBold else typefaces.bodyMedium
            menuTextPaint.textSize = menuRowTextSize
            labels.add(WordTextFit.fit(row.label, available, measure))
        }
        spacePickerLabels = labels
    }

    private fun drawCenteredTextBounds(
        canvas: Canvas,
        text: String,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        color: Int,
        baseSize: Float,
    ) {
        var size = baseSize
        textPaint.textSize = size
        val available = width - 8f * density
        val measured = textPaint.measureText(text)
        if (available > 0f && measured > available) {
            size = (size * available / measured).coerceAtLeast(minTextSize)
            textPaint.textSize = size
        }
        textPaint.color = color
        val baseline = top + height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(text, left + width / 2f, baseline, textPaint)
    }
}
