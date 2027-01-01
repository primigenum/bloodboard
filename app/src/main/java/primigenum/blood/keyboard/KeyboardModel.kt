package primigenum.blood.keyboard

// Pure Kotlin keyboard model: layout, geometry, hit-testing, popup geometry and state
// transitions. It must stay free of Android imports so it can be unit-tested on the JVM.

enum class Layer { LETTERS, SYMBOLS }

/** Shift cycle: OFF -> ONCE -> ON -> OFF. */
enum class ShiftState { OFF, ONCE, ON }

enum class KeyAction { TEXT, SHIFT, DELETE, LAYER, ENTER, SYMBOLS_PAGE, SWITCH_LANGUAGE }

/** What a held key does after the long-press delay. */
enum class LongPressAction { NONE, ALTERNATIVES, SWITCH_IME, OPEN_SETTINGS }

/**
 * API 30+ can ask the framework to hide the IME navigation bar (`captionBar`), where
 * Android draws the hide-keyboard and IME-switcher buttons; older APIs cannot.
 */
fun shouldHideImeNavBar(sdkInt: Int): Boolean = sdkInt >= 30

data class KeySpec(
    val id: String,
    val label: String,
    val upperLabel: String = label,
    val action: KeyAction = KeyAction.TEXT,
    val isLetter: Boolean = false,
    val alternatives: List<String> = emptyList(),
    val alternativesUpper: List<String> = emptyList(),
    val weight: Float = 1f,
    val displayLabel: String? = null,
)

/** Density-independent metrics of the keyboard surface around the key area. */
data class KeyboardMetrics(
    val rowHeight: Float,
    val stripHeight: Float,
    val paddingX: Float,
    val paddingTop: Float,
    val paddingBottom: Float,
    val gapX: Float,
    val gapY: Float,
)

/**
 * Blood key metrics: tall rows (62dp) with narrow but visible gaps and 4dp padding so keys
 * use more of the surface without overlapping or losing the 48dp strip.
 */
object BloodKeyboardMetrics {
    const val ROW_HEIGHT_DP = 62f
    const val STRIP_HEIGHT_DP = 48f
    const val PADDING_X_DP = 4f
    const val PADDING_TOP_DP = 4f
    const val PADDING_BOTTOM_DP = 4f
    const val GAP_X_DP = 6f
    const val GAP_Y_DP = 8f

    fun toMetrics(density: Float): KeyboardMetrics = KeyboardMetrics(
        rowHeight = ROW_HEIGHT_DP * density,
        stripHeight = STRIP_HEIGHT_DP * density,
        paddingX = PADDING_X_DP * density,
        paddingTop = PADDING_TOP_DP * density,
        paddingBottom = PADDING_BOTTOM_DP * density,
        gapX = GAP_X_DP * density,
        gapY = GAP_Y_DP * density,
    )
}

data class KeyRect(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f

    // Half-open on right/bottom so adjacent rects never both claim a border point.
    fun contains(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom
}

data class PositionedKey(val key: KeySpec, val rect: KeyRect)

sealed class InputAction {
    data class Commit(val text: String) : InputAction()
    object Delete : InputAction()
    object Enter : InputAction()
    object SwitchLanguage : InputAction()
}

data class SuggestionStripGeometry(val total: KeyRect)

enum class SuggestionStripContent { CHIPS, NO_DICTIONARY, EMPTY }

object SuggestionStrip {
    /** The strip is static: three equal fixed slots ordered left, centre, right. */
    const val SLOT_COUNT = 3

    /** Centre slot that always carries the most likely (top-1) suggestion. */
    const val TOP_ONE_INDEX = 1

    /**
     * The 48dp strip is always reserved so the keyboard height and key positions never
     * depend on chips; suggestion chips share its full width.
     */
    fun geometry(width: Float, height: Float): SuggestionStripGeometry =
        SuggestionStripGeometry(
            total = KeyRect(0f, 0f, width.coerceAtLeast(0f), height.coerceAtLeast(0f)),
        )

    fun content(occupiedCount: Int, hasDictionary: Boolean): SuggestionStripContent = when {
        occupiedCount > 0 -> SuggestionStripContent.CHIPS
        !hasDictionary -> SuggestionStripContent.NO_DICTIONARY
        else -> SuggestionStripContent.EMPTY
    }

    fun slotRects(geometry: SuggestionStripGeometry): List<KeyRect> {
        val area = geometry.total
        if (area.width <= 0f || area.height <= 0f) return emptyList()
        val cellWidth = area.width / SLOT_COUNT
        return (0 until SLOT_COUNT).map { index ->
            KeyRect(
                left = area.left + index * cellWidth,
                top = area.top,
                right = area.left + (index + 1) * cellWidth,
                bottom = area.bottom,
            )
        }
    }

    fun slotIndexAt(
        geometry: SuggestionStripGeometry,
        x: Float,
        y: Float,
    ): Int? {
        val area = geometry.total
        if (area.width <= 0f || area.height <= 0f || !area.contains(x, y)) return null
        // Same boundaries as slotRects so exact cell edges always hit the drawn cell.
        val cellWidth = area.width / SLOT_COUNT
        return when {
            x < area.left + cellWidth -> 0
            x < area.left + 2f * cellWidth -> 1
            else -> 2
        }
    }
}

/**
 * Pure model of one fixed strip slot: either a quick chip, the unknown-word indicator
 * that opens the menu, or nothing drawn.
 */
sealed class SuggestionSlot {
    data class Chip(val chip: SuggestionChip) : SuggestionSlot()
    data class UnknownWord(val word: String) : SuggestionSlot()
    object Empty : SuggestionSlot()
}

/** What a touch on a non-empty strip slot resolves to. */
sealed class SuggestionTouchTarget {
    data class Chip(val chip: SuggestionChip) : SuggestionTouchTarget()
    data class UnknownWord(val word: String) : SuggestionTouchTarget()
}

/**
 * Builds the three strip slots. Without an active unknown-word state it mirrors
 * [SuggestionPolicy.placeInSlots] exactly. With one, the left slot holds the unknown
 * word and the remaining two hold quick chips: engine chips (C/S/P) come first and a
 * free slot then takes the existing ADD_WORD chip, so the visible `+ Añadir` never
 * displaces an engine candidate (two engine chips leave no room). The first quick chip
 * goes centre and the second fills its preferred side, skipping the occupied left
 * slot. Duplicate chip texts are shown once.
 */
fun stripSlots(
    chips: List<SuggestionChip>,
    unknownWord: UnknownWordState? = null,
): List<SuggestionSlot> {
    val active = unknownWord?.takeIf { it.menu.isNotEmpty() }
    if (active == null) {
        return SuggestionPolicy.placeInSlots(chips).map { chip ->
            if (chip == null) SuggestionSlot.Empty else SuggestionSlot.Chip(chip)
        }
    }
    val slots = arrayOfNulls<SuggestionSlot>(SuggestionStrip.SLOT_COUNT)
    slots[0] = SuggestionSlot.UnknownWord(active.word)
    val engine = chips.filter { it.kind != SuggestionKind.ADD_WORD }
    val add = chips.filter { it.kind == SuggestionKind.ADD_WORD }
    val quick = (engine + add).asSequence()
        .distinctBy { it.text }
        .take(SuggestionStrip.SLOT_COUNT - 1)
        .toList()
    slots[1] = quick.getOrNull(0)?.let { SuggestionSlot.Chip(it) }
    if (quick.size > 1) {
        val chip = quick[1]
        val prefersRight =
            chip.kind == SuggestionKind.NEXT_WORD || chip.kind == SuggestionKind.ADD_WORD
        val preferred = if (prefersRight) 2 else 0
        val fallback = 2 - preferred
        when {
            slots[preferred] == null -> slots[preferred] = SuggestionSlot.Chip(chip)
            slots[fallback] == null -> slots[fallback] = SuggestionSlot.Chip(chip)
        }
    }
    return slots.map { it ?: SuggestionSlot.Empty }
}

/**
 * Single predicate for the chips actually shown: the rendered strip and the trace
 * state both derive from this function so they can never diverge. With suggestions
 * disabled the strip is three empty slots; otherwise it is [stripSlots] (unknown-word
 * gap, `+ Añadir` gating, dedupe and >3 overflow all live there).
 */
fun visibleStripSlots(
    chips: List<SuggestionChip>,
    unknownWord: UnknownWordState? = null,
    suggestionsEnabled: Boolean = true,
): List<SuggestionSlot> {
    if (!suggestionsEnabled) return List(SuggestionStrip.SLOT_COUNT) { SuggestionSlot.Empty }
    return stripSlots(chips, unknownWord)
}

/** Closed trace token for one strip slot; never carries the word or chip label. */
fun stripKindOf(slot: SuggestionSlot): String = when (slot) {
    is SuggestionSlot.UnknownWord -> "UNKNOWN"
    SuggestionSlot.Empty -> "EMPTY"
    is SuggestionSlot.Chip -> when (slot.chip.kind) {
        SuggestionKind.CORRECTION -> "CORRECTION"
        SuggestionKind.SPLIT -> "SPLIT"
        SuggestionKind.PREFIX -> "PREFIX"
        SuggestionKind.NEXT_WORD -> "NEXT_WORD"
        SuggestionKind.ADD_WORD -> "ADD"
    }
}

/**
 * Whether [slots] holds the highlighted top-1 recommendation at [index]: only the
 * centre slot with an engine suggestion (CORRECTION/SPLIT/PREFIX/NEXT_WORD). Empty,
 * unknown-word, ADD_WORD and side slots never qualify.
 */
fun isTopOneRecommendation(slots: List<SuggestionSlot>, index: Int): Boolean {
    if (index != SuggestionStrip.TOP_ONE_INDEX) return false
    val chip = (slots.getOrNull(index) as? SuggestionSlot.Chip)?.chip ?: return false
    return when (chip.kind) {
        SuggestionKind.CORRECTION,
        SuggestionKind.SPLIT,
        SuggestionKind.PREFIX,
        SuggestionKind.NEXT_WORD,
        -> true
        SuggestionKind.ADD_WORD -> false
    }
}

/**
 * Resolves a strip touch with the same cell boundaries as [SuggestionStrip.slotIndexAt].
 * Empty slots, the gap outside the strip and out-of-range slots return null.
 */
fun stripTouchTargetAt(
    geometry: SuggestionStripGeometry,
    slots: List<SuggestionSlot>,
    x: Float,
    y: Float,
): SuggestionTouchTarget? {
    val index = SuggestionStrip.slotIndexAt(geometry, x, y) ?: return null
    return when (val slot = slots.getOrNull(index)) {
        is SuggestionSlot.Chip -> SuggestionTouchTarget.Chip(slot.chip)
        is SuggestionSlot.UnknownWord -> SuggestionTouchTarget.UnknownWord(slot.word)
        else -> null
    }
}

/**
 * Truncates [text] to at most [maxCodePoints] Unicode code points without splitting a
 * surrogate pair, appending [ellipsis] only when truncation happens. A non-positive
 * budget returns ""; when the ellipsis alone does not fit, the result is the ellipsis
 * prefix that fits (e.g. maxCodePoints = 1 with "…" returns "…").
 */
fun ellipsizeCodePoints(
    text: String,
    maxCodePoints: Int,
    ellipsis: String = "\u2026",
): String {
    if (maxCodePoints <= 0) return ""
    val total = text.codePointCount(0, text.length)
    if (total <= maxCodePoints) return text
    val ellipsisPoints = ellipsis.codePointCount(0, ellipsis.length)
    if (ellipsisPoints >= maxCodePoints) {
        if (ellipsisPoints == 0) return ""
        return ellipsis.substring(0, ellipsis.offsetByCodePoints(0, maxCodePoints))
    }
    val keep = maxCodePoints - ellipsisPoints
    return text.substring(0, text.offsetByCodePoints(0, keep)) + ellipsis
}

/** Reusable placement result; the view keeps one instance so onDraw allocates nothing. */
class EnterKeyLabelLayout {
    var iconLeft: Float = 0f
        private set
    var iconTop: Float = 0f
        private set
    var iconSize: Float = 0f
        private set
    var textLeft: Float = 0f
        private set
    var textTop: Float = 0f
        private set
    var textWidth: Float = 0f
        private set
    var textHeight: Float = 0f
        private set
    var textSize: Float = 0f
        private set
    var stacked: Boolean = false
        private set

    val icon: KeyRect
        get() = KeyRect(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize)
    val text: KeyRect
        get() = KeyRect(textLeft, textTop, textLeft + textWidth, textTop + textHeight)
    val textCenterX: Float get() = textLeft + textWidth / 2f
    val textCenterY: Float get() = textTop + textHeight / 2f

    internal fun set(
        iconLeft: Float,
        iconTop: Float,
        iconSize: Float,
        textLeft: Float,
        textTop: Float,
        textWidth: Float,
        textSize: Float,
        stacked: Boolean,
    ) {
        this.iconLeft = iconLeft
        this.iconTop = iconTop
        this.iconSize = iconSize
        this.textLeft = textLeft
        this.textTop = textTop
        this.textWidth = textWidth
        this.textHeight = textSize
        this.textSize = textSize
        this.stacked = stacked
    }
}

/**
 * Places the gear icon and label on the Enter key. Side by side is preferred; when the
 * label would shrink below a readable size the gear moves above the text. Pure geometry
 * so every layout, density and key shape can be checked on the JVM.
 */
object EnterKeyLabel {
    const val ICON_DP = 15f
    const val ICON_TEXT_GAP_DP = 4f
    const val STACK_GAP_DP = 2f
    const val PADDING_X_DP = 3f
    const val PADDING_Y_DP = 3f
    const val MIN_READABLE_DP = 11f
    const val MIN_TEXT_DP = 8f

    fun layout(
        keyRect: KeyRect,
        measuredTextWidth: Float,
        baseTextSize: Float,
        density: Float,
    ): EnterKeyLabelLayout {
        val out = EnterKeyLabelLayout()
        layoutInto(
            out,
            keyRect.left,
            keyRect.top,
            keyRect.width,
            keyRect.height,
            measuredTextWidth,
            baseTextSize,
            density,
        )
        return out
    }

    /** Writes the placement into [out] without allocating so onDraw can reuse one holder. */
    fun layoutInto(
        out: EnterKeyLabelLayout,
        left: Float,
        top: Float,
        width: Float,
        height: Float,
        measuredTextWidth: Float,
        baseTextSize: Float,
        density: Float,
    ) {
        val centerX = left + width / 2f
        val centerY = top + height / 2f
        if (width <= 0f || height <= 0f || density <= 0f ||
            measuredTextWidth <= 0f || baseTextSize <= 0f
        ) {
            out.set(centerX, centerY, 0f, centerX, centerY, 0f, baseTextSize, stacked = false)
            return
        }
        val padX = PADDING_X_DP * density
        val padY = PADDING_Y_DP * density
        val minSide = minOf(width, height)
        val iconSize = (ICON_DP * density).coerceAtMost(minSide * 0.5f)
        val gap = ICON_TEXT_GAP_DP * density
        val minTextSize = (MIN_TEXT_DP * density).coerceAtMost(baseTextSize)
        val readableSize = (MIN_READABLE_DP * density).coerceAtMost(baseTextSize)
            .coerceAtLeast(minTextSize)
        val sideMaxText = (width - 2f * padX - iconSize - gap).coerceAtLeast(0f)
        val readableWidth = measuredTextWidth * readableSize / baseTextSize
        if (sideMaxText >= readableWidth) {
            val textSize = if (measuredTextWidth > sideMaxText) {
                baseTextSize * sideMaxText / measuredTextWidth
            } else {
                baseTextSize
            }.coerceAtLeast(readableSize)
            val textWidth = measuredTextWidth * textSize / baseTextSize
            val total = iconSize + gap + textWidth
            val startX = centerX - total / 2f
            out.set(
                iconLeft = startX,
                iconTop = centerY - iconSize / 2f,
                iconSize = iconSize,
                textLeft = startX + iconSize + gap,
                textTop = centerY - textSize / 2f,
                textWidth = textWidth,
                textSize = textSize,
                stacked = false,
            )
            return
        }
        // Stacked fallback: gear on top, label underneath, both centered.
        val stackGap = STACK_GAP_DP * density
        val maxIconByHeight = (height - 2f * padY - stackGap - minTextSize)
            .coerceAtLeast(0f)
        val stackedIcon = iconSize.coerceAtMost(maxIconByHeight)
        val stackMaxText = (width - 2f * padX).coerceAtLeast(0f)
        val maxTextByHeight = (height - 2f * padY - stackedIcon - stackGap)
            .coerceAtLeast(0f)
        val fitWidthSize = if (stackMaxText > 0f) {
            baseTextSize * stackMaxText / measuredTextWidth
        } else {
            minTextSize
        }
        var textSize = minOf(baseTextSize, fitWidthSize)
        if (maxTextByHeight > 0f && textSize > maxTextByHeight) {
            textSize = maxTextByHeight
        }
        textSize = textSize.coerceIn(minTextSize, baseTextSize)
        val textWidth = measuredTextWidth * textSize / baseTextSize
        val totalHeight = stackedIcon + stackGap + textSize
        val contentTop = centerY - totalHeight / 2f
        out.set(
            iconLeft = centerX - stackedIcon / 2f,
            iconTop = contentTop,
            iconSize = stackedIcon,
            textLeft = centerX - textWidth / 2f,
            textTop = contentTop + stackedIcon + stackGap,
            textWidth = textWidth,
            textSize = textSize,
            stacked = true,
        )
    }
}

data class PopupLayout(val rect: KeyRect, val cells: List<KeyRect>)

/**
 * Pure layout registry keyed by the pack manifest `layout` id. Each spec owns the letter rows
 * (including the bottom row with the compact language switch key) and spacebar label; symbol
 * pages and long-press popups stay shared. Unknown ids resolve to Spanish QWERTY.
 */
data class LayoutSpec(
    val id: String,
    val rows: List<List<KeySpec>>,
    val spaceLabel: String,
    val languageCode: String,
)

object LayoutRegistry {
    const val QWERTY_ES = "qwerty_es"
    const val QWERTY_EN = "qwerty_en"
    const val JCYUKEN = "jcyuken"
    const val FALLBACK_ID = QWERTY_ES

    private fun letter(lower: String, lowerAlternatives: List<String> = emptyList()): KeySpec {
        val upper = lower.uppercase()
        return KeySpec(
            id = "letter_$lower",
            label = lower,
            upperLabel = upper,
            action = KeyAction.TEXT,
            isLetter = true,
            alternatives = lowerAlternatives,
            alternativesUpper = lowerAlternatives.map { it.uppercase() },
        )
    }

    private fun shiftKey(): KeySpec =
        KeySpec(
            id = "shift",
            label = KeyboardLayout.SHIFT_LABEL_OFF,
            action = KeyAction.SHIFT,
            weight = 1.5f,
        )

    private fun deleteKey(): KeySpec =
        KeySpec(
            id = "delete",
            label = KeyboardLayout.LABEL_DELETE,
            action = KeyAction.DELETE,
            weight = 1.6f,
        )

    private fun switchLanguageKey(code: String): KeySpec =
        KeySpec(
            id = "switch_language",
            label = code,
            action = KeyAction.SWITCH_LANGUAGE,
            weight = 0.9f,
        )

    private fun textKey(label: String, id: String): KeySpec =
        KeySpec(id = id, label = label, action = KeyAction.TEXT, weight = 1f)

    // Label is a single space so commitText receives " " while the key draws the language name.
    private fun spaceKey(label: String, weight: Float = 5.0f): KeySpec = KeySpec(
        id = KeyboardController.KEY_SPACE,
        label = " ",
        action = KeyAction.TEXT,
        weight = weight,
        displayLabel = label,
    )

    private fun enterKey(): KeySpec =
        KeySpec(
            id = "enter",
            label = KeyboardLayout.LABEL_ENTER,
            action = KeyAction.ENTER,
            weight = 1.6f,
        )

    // Bottom row weights sum to 11 in both variants: the hidden switch hands its 0.9 weight
    // to the spacebar so the remaining four keys keep their previous widths.
    private fun bottomRow(
        languageCode: String,
        spaceLabel: String,
        showLanguageKey: Boolean,
    ): List<KeySpec> {
        val keys = ArrayList<KeySpec>(if (showLanguageKey) 6 else 5)
        keys.add(
            KeySpec(
                id = "layer",
                label = KeyboardLayout.LABEL_LETTERS_TOGGLE,
                action = KeyAction.LAYER,
                weight = 1.5f,
            )
        )
        if (showLanguageKey) keys.add(switchLanguageKey(languageCode))
        keys.add(textKey(",", "comma"))
        keys.add(spaceKey(spaceLabel, if (showLanguageKey) 5.0f else 5.9f))
        keys.add(textKey(".", "period"))
        keys.add(enterKey())
        return keys
    }

    private fun spanishRows(showLanguageKey: Boolean): List<List<KeySpec>> = listOf(
        listOf(
            letter("q"), letter("w"), letter("e", listOf("é")), letter("r"), letter("t"),
            letter("y"), letter("u", listOf("ú", "ü")), letter("i", listOf("í")),
            letter("o", listOf("ó")), letter("p"),
        ),
        listOf(
            letter("a", listOf("á")), letter("s"), letter("d"), letter("f"), letter("g"),
            letter("h"), letter("j"), letter("k"), letter("l"), letter("ñ"),
        ),
        listOf(shiftKey()) +
            listOf("z", "x", "c", "v", "b").map { letter(it) } +
            listOf(letter("n", listOf("ñ")), letter("m")) +
            listOf(deleteKey()),
        bottomRow("ES", "Español", showLanguageKey),
    )

    private fun englishRows(showLanguageKey: Boolean): List<List<KeySpec>> = listOf(
        "qwertyuiop".map { letter(it.toString()) },
        "asdfghjkl".map { letter(it.toString()) },
        listOf(shiftKey()) + "zxcvbnm".map { letter(it.toString()) } + listOf(deleteKey()),
        bottomRow("EN", "English", showLanguageKey),
    )

    private fun russianRows(showLanguageKey: Boolean): List<List<KeySpec>> = listOf(
        "йцукенгшщзхъ".map { ch ->
            if (ch == 'е') letter("е", listOf("ё")) else letter(ch.toString())
        },
        "фывапролджэ".map { letter(it.toString()) },
        listOf(shiftKey()) + "ячсмитьбю".map { letter(it.toString()) } + listOf(deleteKey()),
        bottomRow("RU", "Русский", showLanguageKey),
    )

    private fun buildSpecs(showLanguageKey: Boolean): Map<String, LayoutSpec> = linkedMapOf(
        QWERTY_ES to LayoutSpec(QWERTY_ES, spanishRows(showLanguageKey), "Español", "ES"),
        QWERTY_EN to LayoutSpec(QWERTY_EN, englishRows(showLanguageKey), "English", "EN"),
        JCYUKEN to LayoutSpec(JCYUKEN, russianRows(showLanguageKey), "Русский", "RU"),
    )

    private val specs: Map<String, LayoutSpec> = buildSpecs(true)
    private val specsWithoutLanguageKey: Map<String, LayoutSpec> = buildSpecs(false)

    fun spec(id: String?, showLanguageKey: Boolean = true): LayoutSpec {
        val table = if (showLanguageKey) specs else specsWithoutLanguageKey
        return table[id] ?: table.getValue(FALLBACK_ID)
    }

    fun resolveId(id: String?, showLanguageKey: Boolean = true): String = spec(id, showLanguageKey).id
}

object KeyboardLayout {
    const val SHIFT_LABEL_OFF = "Mayús"
    const val SHIFT_LABEL_ON = "MAYÚS"
    const val LABEL_SHIFT_ONCE = "Mayús"
    const val LABEL_DELETE = "Borrar"
    const val LABEL_ENTER = "Intro"
    const val LABEL_LETTERS_TOGGLE = "?123"
    const val LABEL_SYMBOLS_TOGGLE = "ABC"
    const val LABEL_SYMBOLS_PAGE = "=\\<"
    const val LABEL_SYMBOLS_PAGE_BACK = "123"
    const val LABEL_SETTINGS = "Ajustes"
    const val LABEL_NO_DICTIONARY = "Sin diccionario"
    const val CURRENCY_KEY_ID = "sym_currency"

    private fun symbol(
        label: String,
        id: String = "sym_$label",
        weight: Float = 1f,
        alternatives: List<String> = emptyList(),
    ): KeySpec = KeySpec(
        id = id,
        label = label,
        action = KeyAction.TEXT,
        weight = weight,
        alternatives = alternatives,
    )

    private fun digit(value: Int): KeySpec =
        symbol(value.toString(), "digit_$value")

    private fun deleteKey(weight: Float = 1.5f): KeySpec =
        KeySpec(id = "delete", label = LABEL_DELETE, action = KeyAction.DELETE, weight = weight)

    private fun layerKey(label: String): KeySpec =
        KeySpec(id = "layer", label = label, action = KeyAction.LAYER, weight = 1.5f)

    private fun symbolsPageKey(label: String, id: String): KeySpec =
        KeySpec(id = id, label = label, action = KeyAction.SYMBOLS_PAGE, weight = 1.45f)

    private fun symbolSpaceKey(label: String): KeySpec = KeySpec(
        id = KeyboardController.KEY_SPACE,
        label = " ",
        action = KeyAction.TEXT,
        weight = 5.9f,
        displayLabel = label,
    )

    private fun enterKey(): KeySpec =
        KeySpec(id = "enter", label = LABEL_ENTER, action = KeyAction.ENTER, weight = 1.6f)

    // Symbol rows follow the Claviatura-style split: page one keeps frequent punctuation
    // and closing signs (opening forms stay in the long-press popup), while page two groups
    // brackets, operators and math keys. Ten-key rows align digits and page-two symbols.
    private fun symbolsPageOneTopRows(currency: Currency): List<List<KeySpec>> = listOf(
        (1..9).map { digit(it) } + digit(0),
        listOf("@", "#", "&", "-", "_", "+", "(", ")", "/").map { symbol(it) } +
            currencyKey(currency),
        listOf(
            symbolsPageKey(LABEL_SYMBOLS_PAGE, "sym_equals_less"),
            symbol("*"),
            symbol("\""),
            symbol("'"),
            symbol(":"),
            symbol(";"),
            symbol("!", alternatives = listOf("¡")),
            symbol("?", alternatives = listOf("¿")),
            deleteKey(1.5f),
        ),
    )

    // One currency key replaces the per-page currency symbols: the stored currency is the
    // label and the first alternative so releasing the popup on the anchor inserts it.
    private fun currencyKey(currency: Currency): KeySpec = symbol(
        label = currency.symbol,
        id = CURRENCY_KEY_ID,
        alternatives = listOf(currency.symbol) +
            Currency.entries.filter { it != currency }.map { it.symbol },
    )

    // Second symbol page: symbols that stay off page one (brackets, operators, math).
    private val symbolsPageTwoTopRows: List<List<KeySpec>> = listOf(
        listOf("%", "[", "]", "{", "}", "<", ">", "=", "\\").map { symbol(it) },
        listOf("~", "`", "|", "^", "°", "•").map { symbol(it) },
        listOf(
            symbolsPageKey(LABEL_SYMBOLS_PAGE_BACK, "sym_page_back"),
            symbol("÷"),
            symbol("×"),
            symbol("√"),
            symbol("π"),
            symbol("¿"),
            symbol("¡"),
            deleteKey(1.5f),
        ),
    )

    private fun symbolBottomRow(spaceLabel: String): List<KeySpec> = listOf(
        layerKey(LABEL_SYMBOLS_TOGGLE),
        symbol(",", "comma"),
        symbolSpaceKey(spaceLabel),
        symbol(".", "period"),
        enterKey(),
    )

    private val symbolRowsCache = HashMap<String, List<List<KeySpec>>>()

    fun rows(
        layer: Layer,
        symbolsPage: Int = 1,
        layoutId: String = LayoutRegistry.FALLBACK_ID,
        showLanguageKey: Boolean = true,
        currency: Currency = Currency.DEFAULT,
    ): List<List<KeySpec>> = when (layer) {
        Layer.LETTERS -> LayoutRegistry.spec(layoutId, showLanguageKey).rows
        Layer.SYMBOLS -> {
            val resolvedId = LayoutRegistry.resolveId(layoutId)
            val page = if (symbolsPage == 2) 2 else 1
            symbolRowsCache.getOrPut("$resolvedId:$page:${currency.storageValue}") {
                val spaceLabel = LayoutRegistry.spec(resolvedId).spaceLabel
                val top = if (page == 2) symbolsPageTwoTopRows else symbolsPageOneTopRows(currency)
                top + listOf(symbolBottomRow(spaceLabel))
            }
        }
    }

    /**
     * Distributes each row across the full width, including horizontal padding and gaps.
     * Returns an empty list when the available area cannot hold a positive row height.
     */
    fun layout(
        layer: Layer,
        width: Float,
        height: Float,
        metrics: KeyboardMetrics,
        symbolsPage: Int = 1,
        layoutId: String = LayoutRegistry.FALLBACK_ID,
        showLanguageKey: Boolean = true,
        currency: Currency = Currency.DEFAULT,
    ): List<PositionedKey> {
        val rows = rows(layer, symbolsPage, layoutId, showLanguageKey, currency)
        val rowCount = rows.size
        if (rowCount == 0) return emptyList()
        val usableHeight = height - metrics.paddingTop - metrics.paddingBottom -
            metrics.gapY * (rowCount - 1)
        if (usableHeight <= 0f) return emptyList()
        val rowHeight = usableHeight / rowCount
        val symbolTargets: List<Map<String, Float>?> = if (layer == Layer.SYMBOLS) {
            symbolTargets(
                rows,
                rows(Layer.LETTERS, 1, layoutId, showLanguageKey),
                width,
                metrics,
            )
        } else {
            emptyList()
        }
        val result = ArrayList<PositionedKey>()
        var y = metrics.paddingTop
        for ((rowIndex, row) in rows.withIndex()) {
            val usableWidth = width - 2f * metrics.paddingX - metrics.gapX * (row.size - 1)
            if (usableWidth > 0f) {
                val widths = rowWidths(row, usableWidth, symbolTargets.getOrNull(rowIndex))
                var x = metrics.paddingX
                for ((keyIndex, key) in row.withIndex()) {
                    val keyWidth = widths[keyIndex]
                    result.add(
                        PositionedKey(
                            key = key,
                            rect = KeyRect(x, y, x + keyWidth, y + rowHeight),
                        )
                    )
                    x += keyWidth + metrics.gapX
                }
            }
            y += rowHeight + metrics.gapY
        }
        return result
    }

    /**
     * Absolute widths that keep the symbol page's special keys aligned with the letter
     * layer at the same surface width: delete matches letter delete, the page key matches
     * shift, and the bottom row's ABC, space and Enter match ?123, space and Enter. The
     * remaining keys in each row absorb the width freed by having fewer gaps.
     */
    private fun symbolTargets(
        symbolRows: List<List<KeySpec>>,
        letterRows: List<List<KeySpec>>,
        width: Float,
        metrics: KeyboardMetrics,
    ): List<Map<String, Float>?> = symbolRows.mapIndexed { rowIndex, symbolRow ->
        val letterRow = letterRows.getOrNull(rowIndex)
        if (letterRow.isNullOrEmpty()) return@mapIndexed null
        val letterUsable = width - 2f * metrics.paddingX - metrics.gapX * (letterRow.size - 1)
        if (letterUsable <= 0f) return@mapIndexed null
        val letterWidths = rowWidths(letterRow, letterUsable, null)
        fun referenceWidth(predicate: (KeySpec) -> Boolean): Float? {
            val index = letterRow.indexOfFirst(predicate)
            return if (index >= 0) letterWidths[index] else null
        }
        val targets = LinkedHashMap<String, Float>()
        for (key in symbolRow) {
            val target = when {
                key.action == KeyAction.SYMBOLS_PAGE ->
                    referenceWidth { it.action == KeyAction.SHIFT }
                key.action == KeyAction.DELETE ->
                    referenceWidth { it.action == KeyAction.DELETE }
                key.action == KeyAction.LAYER ->
                    referenceWidth { it.action == KeyAction.LAYER }
                key.action == KeyAction.ENTER ->
                    referenceWidth { it.action == KeyAction.ENTER }
                key.id == KeyboardController.KEY_SPACE ->
                    referenceWidth { it.id == KeyboardController.KEY_SPACE }
                else -> null
            }
            if (target != null) targets[key.id] = target
        }
        targets.takeIf { it.isNotEmpty() }
    }

    private fun rowWidths(
        row: List<KeySpec>,
        usableWidth: Float,
        targets: Map<String, Float>?,
    ): FloatArray {
        val widths = FloatArray(row.size)
        if (targets != null && targets.isNotEmpty()) {
            var targetSum = 0f
            var remainingWeight = 0f
            for (key in row) {
                val target = targets[key.id]
                if (target != null) targetSum += target else remainingWeight += key.weight
            }
            val remaining = usableWidth - targetSum
            if (remaining > 0f && remainingWeight > 0f) {
                for ((index, key) in row.withIndex()) {
                    widths[index] = targets[key.id] ?: (remaining * key.weight / remainingWeight)
                }
                return widths
            }
        }
        val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
        if (totalWeight <= 0f) return widths
        for ((index, key) in row.withIndex()) {
            widths[index] = usableWidth * key.weight / totalWeight
        }
        return widths
    }

    fun hitTest(keys: List<PositionedKey>, x: Float, y: Float): PositionedKey? {
        for (positioned in keys) {
            if (positioned.rect.contains(x, y)) return positioned
        }
        return null
    }

    /**
     * Touch resolution inside [area] (view coordinates): an exact [hitTest] match wins; a
     * point in a gap or padding resolves to the nearest key by squared distance to its
     * rect. Equal distances keep the earlier key in layout order (top row first, left key
     * first), so ties are deterministic. Points outside [area] (suggestion strip, bottom
     * inset, outside the view) return null.
     */
    fun touchHitTest(
        keys: List<PositionedKey>,
        x: Float,
        y: Float,
        area: KeyRect,
    ): PositionedKey? {
        if (keys.isEmpty() || !area.contains(x, y)) return null
        hitTest(keys, x, y)?.let { return it }
        var best: PositionedKey? = null
        var bestDistance = Double.MAX_VALUE
        for (positioned in keys) {
            val r = positioned.rect
            val dx = when {
                x < r.left -> r.left - x
                x > r.right -> x - r.right
                else -> 0f
            }
            val dy = when {
                y < r.top -> r.top - y
                y > r.bottom -> y - r.bottom
                else -> 0f
            }
            val distance = dx.toDouble() * dx + dy.toDouble() * dy
            if (best == null) {
                best = positioned
                bestDistance = distance
            } else {
                val epsilon = 1e-9 * maxOf(1.0, bestDistance, distance)
                if (distance < bestDistance - epsilon) {
                    best = positioned
                    bestDistance = distance
                }
            }
        }
        return best
    }

    /**
     * Fixed view height: the suggestion strip is always reserved, so showing or hiding
     * chips never changes the keyboard height or moves the keys.
     */
    fun desiredHeight(
        metrics: KeyboardMetrics,
        layoutId: String = LayoutRegistry.FALLBACK_ID,
        showLanguageKey: Boolean = true,
    ): Int {
        val rowCount = rows(Layer.LETTERS, 1, layoutId, showLanguageKey).size
        return (metrics.stripHeight + metrics.paddingTop + rowCount * metrics.rowHeight +
            (rowCount - 1) * metrics.gapY + metrics.paddingBottom + 0.5f).toInt()
    }

    /**
     * Lays out the active layer below the reserved suggestion strip and above the bottom
     * gesture/navigation inset. Geometry depends only on size and layer, never on chips.
     */
    fun keyboardLayout(
        layer: Layer,
        width: Float,
        height: Float,
        bottomInset: Float,
        metrics: KeyboardMetrics,
        symbolsPage: Int = 1,
        layoutId: String = LayoutRegistry.FALLBACK_ID,
        showLanguageKey: Boolean = true,
        currency: Currency = Currency.DEFAULT,
    ): List<PositionedKey> {
        val areaHeight = height - metrics.stripHeight - bottomInset
        if (width <= 0f || areaHeight <= 0f) return emptyList()
        return layout(
            layer, width, areaHeight, metrics, symbolsPage, layoutId, showLanguageKey, currency,
        ).map { positioned ->
            val r = positioned.rect
            PositionedKey(
                key = positioned.key,
                rect = KeyRect(
                    r.left,
                    r.top + metrics.stripHeight,
                    r.right,
                    r.bottom + metrics.stripHeight,
                ),
            )
        }
    }
}

object PopupGeometry {
    // Small popup buttons: 28-34dp cells with a compact frame and a gap over the key.
    const val CELL_DP = 32f
    // Word labels (Settings) need a wider cell or the text shrinks to the 8sp floor.
    const val WORD_CELL_DP = 56f
    const val CELL_GAP_DP = 4f
    const val PADDING_DP = 4f
    const val ANCHOR_GAP_DP = 6f

    /** Cell width per label kind: wide for word labels, compact for single characters. */
    fun cellWidth(labels: List<String>, density: Float): Float =
        if (labels.any { it.length > 2 }) WORD_CELL_DP * density else CELL_DP * density

    /**
     * Places a small alternatives popup above the anchor key with 32dp-high cells, clamped
     * horizontally inside the view. Falls back below the key only when there is no room
     * above; the keyboard rows leave 52dp+ above the top row so the popup always fits.
     */
    fun layout(
        anchor: KeyRect,
        count: Int,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        cellWidth: Float = CELL_DP * density,
    ): PopupLayout {
        if (count <= 0 || density <= 0f) return PopupLayout(KeyRect(0f, 0f, 0f, 0f), emptyList())
        val cellHeight = CELL_DP * density
        val cellGap = CELL_GAP_DP * density
        val pad = PADDING_DP * density
        val anchorGap = ANCHOR_GAP_DP * density
        val totalWidth = count * cellWidth + (count - 1) * cellGap + 2f * pad
        val height = cellHeight + 2f * pad
        val maxLeft = (viewWidth - totalWidth).coerceAtLeast(0f)
        val left = (anchor.centerX - totalWidth / 2f).coerceIn(0f, maxLeft)
        var top = anchor.top - anchorGap - height
        if (top < 0f) {
            top = anchor.bottom + anchorGap
            if (top + height > viewHeight) {
                top = (viewHeight - height).coerceAtLeast(0f)
            }
        }
        val cells = (0 until count).map { index ->
            val cellLeft = left + pad + index * (cellWidth + cellGap)
            KeyRect(
                left = cellLeft,
                top = top + pad,
                right = cellLeft + cellWidth,
                bottom = top + pad + cellHeight,
            )
        }
        return PopupLayout(
            rect = KeyRect(left, top, left + totalWidth, top + height),
            cells = cells,
        )
    }

    fun cellIndexAt(popup: PopupLayout, x: Float, y: Float): Int? {
        popup.cells.forEachIndexed { index, cell ->
            if (cell.contains(x, y)) return index
        }
        return null
    }

    /**
     * Release rule: a cell under the finger chooses that alternative; releasing on the
     * anchor without sliding chooses the first alternative; anything else cancels (null).
     */
    fun selectionAt(
        popup: PopupLayout,
        anchor: KeyRect,
        x: Float,
        y: Float,
    ): Int? {
        cellIndexAt(popup, x, y)?.let { return it }
        if (anchor.contains(x, y)) return 0
        return null
    }

    /**
     * Release rule while the popup is open: commit the currently highlighted alternative,
     * including the nearest cell resolved in gaps or near the popup, and cancel when no
     * cell is highlighted.
     */
    fun releaseIndex(highlight: Int?, alternativeCount: Int): Int? {
        if (highlight == null || highlight < 0 || highlight >= alternativeCount) return null
        return highlight
    }

    /** Closest cell to a point, measured against each cell rectangle. */
    fun nearestCellIndex(popup: PopupLayout, x: Float, y: Float): Int? {
        if (popup.cells.isEmpty()) return null
        var bestIndex = 0
        var bestDistance = Float.MAX_VALUE
        popup.cells.forEachIndexed { index, cell ->
            val dx = when {
                x < cell.left -> cell.left - x
                x > cell.right -> x - cell.right
                else -> 0f
            }
            val dy = when {
                y < cell.top -> cell.top - y
                y > cell.bottom -> y - cell.bottom
                else -> 0f
            }
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                bestIndex = index
            }
        }
        return bestIndex
    }

    /**
     * Drag highlight: the cell under the finger, the first alternative while still on
     * the key, or the nearest cell while the finger is within half a cell of the popup.
     * Moving farther away clears the highlight so releasing there cancels.
     */
    fun highlightAt(
        popup: PopupLayout,
        anchor: KeyRect,
        x: Float,
        y: Float,
    ): Int? {
        cellIndexAt(popup, x, y)?.let { return it }
        if (anchor.contains(x, y)) return 0
        val slop = (popup.cells.firstOrNull()?.height ?: 0f) * 0.5f
        val r = popup.rect
        if (x >= r.left - slop && x < r.right + slop &&
            y >= r.top - slop && y < r.bottom + slop
        ) {
            return nearestCellIndex(popup, x, y)
        }
        return null
    }
}

/**
 * Resolved geometry of the unknown-word panel: the panel, its fixed title, the clipped
 * row viewport, the visible rows translated by the clamped scroll offset and the
 * overflow indicator area reserved when rows remain below the viewport.
 */
data class WordMenuLayout(
    val panel: KeyRect,
    val title: KeyRect,
    /** Clipped area under the title where the rows scroll; empty when no row fits. */
    val viewport: KeyRect,
    /**
     * Visible item rows in content order. Rectangles keep their full height so labels
     * painted while dragging stay put; drawing clips them to [viewport].
     */
    val rows: List<KeyRect>,
    /** Absolute item indices represented by [rows]; [IntRange.EMPTY] when no row is visible. */
    val visibleRange: IntRange,
    val totalItems: Int,
    val itemCount: Int,
    /** Maximum fully visible rows in the viewport when there are enough items. */
    val maxVisibleRows: Int,
    /** Requested scroll offset clamped to `0..maxScroll`. */
    val scrollOffset: Float,
    /** Largest scroll offset: 0 when every item fits without scrolling. */
    val maxScroll: Float,
    /** Distance between consecutive row tops (row height plus gap). */
    val rowPitch: Float,
    /**
     * Reserved area for the "more rows below" indicator, outside [viewport] so it never
     * covers a tappable row; zero-width while every item fits or the last row is shown.
     */
    val overflow: KeyRect,
)

/**
 * Geometry of the unknown-word menu drawn over the keyboard. It never changes the
 * keyboard layout: the panel is an overlay clamped inside the view, anchored to the
 * unknown-word slot horizontally and preferring the space below the anchor (the strip
 * sits at the top, so the menu falls over the key area) while keeping the popup rule of
 * trying above first when there is room.
 */
object WordMenuGeometry {
    const val MARGIN_DP = 8f
    const val MAX_WIDTH_DP = 320f
    const val PADDING_DP = 8f
    const val TITLE_HEIGHT_DP = 36f
    const val ROW_HEIGHT_DP = 44f
    const val GAP_DP = 2f
    // Compact fallback minimum so a short head-room still offers a usable menu.
    const val COMPACT_ROW_MIN_DP = 22f
    // Reserved width (standard title row) and bottom band (compact) for the overflow hint;
    // the compact band needs at least its minimum height or it is not reserved at all.
    const val OVERFLOW_WIDTH_DP = 44f
    const val OVERFLOW_GAP_DP = 4f
    const val COMPACT_OVERFLOW_HEIGHT_DP = 14f
    const val COMPACT_OVERFLOW_MIN_DP = 10f
    /** Visible label of the overflow hint when rows remain below the viewport. */
    const val OVERFLOW_LABEL = "m\u00e1s"
    // Same distance to the anchor as the alternatives popup for a consistent overlay.
    const val ANCHOR_GAP_DP = PopupGeometry.ANCHOR_GAP_DP

    private val NO_OVERFLOW = KeyRect(0f, 0f, 0f, 0f)

    /** True when a layout selects an item; every item is reachable by scrolling. */
    fun isUsable(layout: WordMenuLayout): Boolean = layout.rows.isNotEmpty()

    /** True when the layout has a visible "more rows below" indicator. */
    fun hasOverflow(layout: WordMenuLayout): Boolean =
        layout.overflow.width > 0f && layout.overflow.height > 0f

    /** Clamps a scroll offset to `0..[maxScroll]`; non-finite input returns 0. */
    fun clampScroll(offset: Float, maxScroll: Float): Float {
        if (!offset.isFinite() || !(maxScroll > 0f)) return 0f
        return offset.coerceIn(0f, maxScroll)
    }

    /** Scroll offset after dragging [dy] pixels from [startOffset] (positive dy pulls content down). */
    fun dragScroll(startOffset: Float, dy: Float, maxScroll: Float): Float =
        clampScroll(startOffset - dy, maxScroll)

    /**
     * Lays out the panel for [itemCount] items scrolled to [scrollOffset]. The panel
     * stays fully inside the view with a margin (collapsed symmetrically on tiny views)
     * and never returns inverted rects. The title stays fixed while rows scroll inside
     * the viewport below it; when the view is too small for one row, [rows] is empty.
     */
    fun layout(
        anchor: KeyRect,
        itemCount: Int,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        scrollOffset: Float = 0f,
    ): WordMenuLayout {
        val items = itemCount.coerceAtLeast(0)
        val width = viewWidth.coerceAtLeast(0f)
        val height = viewHeight.coerceAtLeast(0f)
        if (density <= 0f || width <= 0f || height <= 0f) return emptyLayout(items)
        val margin = MARGIN_DP * density
        val pad = PADDING_DP * density
        val titleHeight = TITLE_HEIGHT_DP * density
        val rowHeight = ROW_HEIGHT_DP * density
        val gap = GAP_DP * density
        val anchorGap = ANCHOR_GAP_DP * density

        val marginX = minOf(margin, width / 2f)
        val marginY = minOf(margin, height / 2f)
        val panelWidth = minOf(MAX_WIDTH_DP * density, width - 2f * marginX).coerceAtLeast(0f)
        val maxPanelHeight = (height - 2f * marginY).coerceAtLeast(0f)

        // Rows only use the height left after padding and the title row.
        val contentBudget = (maxPanelHeight - 2f * pad - titleHeight).coerceAtLeast(0f)
        val maxRows = rowsThatFit(contentBudget, rowHeight, gap)
        val visibleCount = if (maxRows <= 0) 0 else minOf(maxRows, items)
        val rowsHeight = if (visibleCount > 0) {
            gap + visibleCount * rowHeight + (visibleCount - 1) * gap
        } else {
            0f
        }
        val panelHeight = (2f * pad + titleHeight + rowsHeight).coerceAtMost(maxPanelHeight)

        val maxLeft = (width - marginX - panelWidth).coerceAtLeast(marginX)
        val left = (anchor.centerX - panelWidth / 2f).coerceIn(marginX, maxLeft)
        var top = anchor.top - anchorGap - panelHeight
        if (top < marginY) {
            top = anchor.bottom + anchorGap
            if (top + panelHeight > height - marginY) top = height - marginY - panelHeight
        }
        top = top.coerceIn(marginY, (height - marginY - panelHeight).coerceAtLeast(marginY))
        val right = left + panelWidth
        val bottom = top + panelHeight
        val panel = KeyRect(left, top, right, bottom)

        // Padding collapses on tiny views so the inner content never inverts.
        val padX = minOf(pad, panelWidth / 2f)
        val padY = minOf(pad, panelHeight / 2f)
        val innerLeft = left + padX
        val innerRight = right - padX
        val innerTop = top + padY
        val innerBottom = bottom - padY
        val actualTitleHeight = minOf(titleHeight, innerBottom - innerTop)
        val title = KeyRect(innerLeft, innerTop, innerRight, innerTop + actualTitleHeight)
        if (visibleCount <= 0 || innerRight <= innerLeft) {
            val emptyViewport = KeyRect(innerLeft, title.bottom, innerLeft, title.bottom)
            return WordMenuLayout(
                panel = panel,
                title = title,
                viewport = emptyViewport,
                rows = emptyList(),
                visibleRange = IntRange.EMPTY,
                totalItems = items,
                itemCount = items,
                maxVisibleRows = maxRows,
                scrollOffset = 0f,
                maxScroll = 0f,
                rowPitch = rowHeight + gap,
                overflow = NO_OVERFLOW,
            )
        }
        // Reserve a right-side indicator slot in the title whenever rows remain below the
        // viewport, so the title text fits beside it and the slot never covers a row.
        val overflowReserve = if (items > maxRows) {
            minOf(OVERFLOW_WIDTH_DP * density, (innerRight - innerLeft) * 0.4f).coerceAtLeast(0f)
        } else {
            0f
        }
        val overflowArea = if (overflowReserve > 0f) {
            KeyRect(innerRight - overflowReserve, innerTop, innerRight, innerTop + actualTitleHeight)
        } else {
            NO_OVERFLOW
        }
        val viewportTop = title.bottom + gap
        val viewportHeight = (visibleCount * rowHeight + (visibleCount - 1) * gap)
            .coerceAtMost((innerBottom - viewportTop).coerceAtLeast(0f))
        val viewport = KeyRect(innerLeft, viewportTop, innerRight, viewportTop + viewportHeight)
        return scrolledLayout(
            panel = panel,
            title = title,
            viewport = viewport,
            items = items,
            rowHeight = rowHeight,
            gap = gap,
            maxVisibleRows = maxRows,
            scrollOffset = scrollOffset,
            overflowArea = overflowArea,
        )
    }

    /**
     * Compact fallback for short views/head-rooms where [layout] leaves no rows. The
     * title row and outer margins are dropped and the panel is anchored to the bottom
     * edge (the keyboard top for the IME head-room); the single-row height shrinks when
     * the standard row does not fit, never below [COMPACT_ROW_MIN_DP], and extra items
     * scroll. Returns an empty layout when not even one minimal row fits, so callers
     * never open a useless menu.
     */
    fun layoutCompact(
        anchor: KeyRect,
        itemCount: Int,
        viewWidth: Float,
        viewHeight: Float,
        density: Float,
        scrollOffset: Float = 0f,
    ): WordMenuLayout {
        val items = itemCount.coerceAtLeast(0)
        val width = viewWidth.coerceAtLeast(0f)
        // The panel is anchored to the bottom edge (the keyboard top); pixel geometry is
        // integral, so a fractional view height never lets it spill past that edge.
        val height = kotlin.math.floor(viewHeight.coerceAtLeast(0f))
        if (density <= 0f || width <= 0f || height <= 0f || items <= 0) return emptyLayout(items)
        val gap = minOf(GAP_DP * density, height / 16f)
        val rowBase = ROW_HEIGHT_DP * density
        val rowMin = COMPACT_ROW_MIN_DP * density
        if (height < rowMin) return emptyLayout(items)
        val fullRows = if (height < rowBase) {
            1
        } else {
            minOf(items, rowsThatFit(height, rowBase, gap).coerceAtLeast(1))
        }
        val needsOverflow = items > fullRows
        val availableBand = (height - rowMin).coerceAtLeast(0f)
        val overflowHeight = if (needsOverflow &&
            availableBand >= COMPACT_OVERFLOW_MIN_DP * density
        ) {
            minOf(COMPACT_OVERFLOW_HEIGHT_DP * density, availableBand)
        } else {
            0f
        }
        val rowsBudget = (height - overflowHeight).coerceAtLeast(0f)
        val rowsCount: Int
        val rowHeight: Float
        if (overflowHeight > 0f) {
            if (rowsBudget < rowBase) {
                rowsCount = 1
                rowHeight = rowsBudget
            } else {
                rowsCount = minOf(items, rowsThatFit(rowsBudget, rowBase, gap).coerceAtLeast(1))
                rowHeight = rowBase
            }
        } else if (height < rowBase) {
            rowsCount = 1
            rowHeight = height
        } else {
            rowsCount = fullRows
            rowHeight = rowBase
        }
        val panelWidth = minOf(MAX_WIDTH_DP * density, width)
        val left = (anchor.centerX - panelWidth / 2f).coerceIn(0f, width - panelWidth)
        val right = left + panelWidth
        val rowsHeight = rowsCount * rowHeight + (rowsCount - 1) * gap
        val panelHeight = (rowsHeight + overflowHeight).coerceAtMost(height)
        val top = height - panelHeight
        val panel = KeyRect(left, top, right, height)
        val viewport = KeyRect(left, top, right, top + rowsHeight)
        val overflowArea = if (overflowHeight > 0f) {
            KeyRect(left, top + rowsHeight, right, height)
        } else {
            NO_OVERFLOW
        }
        return scrolledLayout(
            panel = panel,
            title = KeyRect(left, top, right, top),
            viewport = viewport,
            items = items,
            rowHeight = rowHeight,
            gap = gap,
            maxVisibleRows = rowsCount,
            scrollOffset = scrollOffset,
            overflowArea = overflowArea,
        )
    }

    /**
     * Builds the final layout: clamps the requested offset and emits only the rows that
     * intersect [viewport] translated by the clamped offset, keeping their full height.
     * [overflowArea] is shown only while rows remain below the last visible one, so it
     * disappears when everything fits or the scroll reaches the end.
     */
    private fun scrolledLayout(
        panel: KeyRect,
        title: KeyRect,
        viewport: KeyRect,
        items: Int,
        rowHeight: Float,
        gap: Float,
        maxVisibleRows: Int,
        scrollOffset: Float,
        overflowArea: KeyRect = NO_OVERFLOW,
    ): WordMenuLayout {
        val pitch = rowHeight + gap
        if (items <= 0 || rowHeight <= 0f || pitch <= 0f || viewport.height <= 0f) {
            return WordMenuLayout(
                panel = panel,
                title = title,
                viewport = viewport,
                rows = emptyList(),
                visibleRange = IntRange.EMPTY,
                totalItems = items,
                itemCount = items,
                maxVisibleRows = maxVisibleRows,
                scrollOffset = 0f,
                maxScroll = 0f,
                rowPitch = if (pitch > 0f) pitch else 0f,
                overflow = NO_OVERFLOW,
            )
        }
        val contentHeight = items * rowHeight + (items - 1) * gap
        val maxScroll = (contentHeight - viewport.height).coerceAtLeast(0f)
        val offset = clampScroll(scrollOffset, maxScroll)
        val rows = ArrayList<KeyRect>(maxVisibleRows.coerceAtLeast(1))
        var firstIndex = -1
        var i = (kotlin.math.floor(offset / pitch).toInt() - 1).coerceAtLeast(0)
        while (i < items) {
            val rowTop = viewport.top - offset + i * pitch
            if (rowTop >= viewport.bottom) break
            val rowBottom = rowTop + rowHeight
            if (rowBottom > viewport.top) {
                if (firstIndex < 0) firstIndex = i
                rows.add(KeyRect(viewport.left, rowTop, viewport.right, rowBottom))
            }
            i++
        }
        val lastVisible = if (firstIndex < 0) -1 else firstIndex + rows.size - 1
        val overflow = if (lastVisible >= 0 && lastVisible < items - 1) overflowArea else NO_OVERFLOW
        return WordMenuLayout(
            panel = panel,
            title = title,
            viewport = viewport,
            rows = rows,
            visibleRange = if (firstIndex < 0) IntRange.EMPTY else firstIndex until (firstIndex + rows.size),
            totalItems = items,
            itemCount = items,
            maxVisibleRows = maxVisibleRows,
            scrollOffset = offset,
            maxScroll = maxScroll,
            rowPitch = pitch,
            overflow = overflow,
        )
    }

    private fun emptyLayout(items: Int): WordMenuLayout = WordMenuLayout(
        panel = KeyRect(0f, 0f, 0f, 0f),
        title = KeyRect(0f, 0f, 0f, 0f),
        viewport = KeyRect(0f, 0f, 0f, 0f),
        rows = emptyList(),
        visibleRange = IntRange.EMPTY,
        totalItems = items,
        itemCount = items,
        maxVisibleRows = 0,
        scrollOffset = 0f,
        maxScroll = 0f,
        rowPitch = 0f,
        overflow = NO_OVERFLOW,
    )

    /**
     * Absolute item index under a point, or null on the title, the gaps or outside the
     * visible viewport (rows scrolled past the viewport edges are not tappable).
     */
    fun itemIndexAt(layout: WordMenuLayout, x: Float, y: Float): Int? {
        if (layout.rows.isEmpty()) return null
        if (!layout.viewport.contains(x, y)) return null
        val start = layout.visibleRange.first
        layout.rows.forEachIndexed { index, row ->
            if (row.contains(x, y)) return start + index
        }
        return null
    }

    /** True when a point falls inside the panel; used to close the menu on outside taps. */
    fun contains(layout: WordMenuLayout, x: Float, y: Float): Boolean =
        layout.panel.contains(x, y)

    private fun rowsThatFit(budget: Float, rowHeight: Float, gap: Float): Int {
        if (rowHeight <= 0f) return 0
        // n rows need a leading gap and n rows with n-1 inner gaps: n * (rowHeight + gap).
        return (budget / (rowHeight + gap)).toInt().coerceAtLeast(0)
    }
}

class KeyboardController {
    var layer: Layer = Layer.LETTERS
        private set

    var shift: ShiftState = ShiftState.OFF
        private set

    /** True while ShiftState.ONCE was armed automatically at a sentence/word start. */
    var autoShift: Boolean = false
        private set

    var symbolsPage: Int = 1
        private set

    val uppercase: Boolean get() = shift != ShiftState.OFF

    fun reset() {
        layer = Layer.LETTERS
        shift = ShiftState.OFF
        autoShift = false
        symbolsPage = 1
    }

    /**
     * Arms an automatic ONCE only from OFF; never overrides a manual ON or manual ONCE.
     * Clearing the active start drops an automatic ONCE but keeps a manual shift.
     */
    fun applyAutoCapitalize(active: Boolean): Boolean {
        val previousShift = shift
        val previousAuto = autoShift
        if (active) {
            if (shift == ShiftState.OFF) {
                shift = ShiftState.ONCE
                autoShift = true
            }
        } else if (autoShift) {
            if (shift == ShiftState.ONCE) shift = ShiftState.OFF
            autoShift = false
        }
        return shift != previousShift || autoShift != previousAuto
    }

    fun labelFor(key: KeySpec): String = when {
        key.action == KeyAction.SHIFT -> shiftLabel(shift)
        key.isLetter && uppercase -> key.upperLabel
        key.displayLabel != null -> key.displayLabel
        else -> key.label
    }

    fun alternativesFor(key: KeySpec): List<String> {
        if (!key.isLetter) return if (key.action == KeyAction.TEXT) key.alternatives else emptyList()
        return if (uppercase) key.alternativesUpper else key.alternatives
    }

    fun alternativeHint(key: KeySpec): String? = alternativesFor(key).firstOrNull()

    fun longPressAction(key: KeySpec): LongPressAction = when {
        key.id == KEY_SPACE || key.action == KeyAction.SWITCH_LANGUAGE ->
            LongPressAction.SWITCH_IME
        key.action == KeyAction.ENTER -> LongPressAction.OPEN_SETTINGS
        key.action == KeyAction.TEXT && alternativesFor(key).isNotEmpty() ->
            LongPressAction.ALTERNATIVES
        else -> LongPressAction.NONE
    }

    /** Popup cells a held key shows: its alternatives or the single Settings shortcut. */
    fun longPressLabels(key: KeySpec): List<String> = when (longPressAction(key)) {
        LongPressAction.ALTERNATIVES -> alternativesFor(key)
        LongPressAction.OPEN_SETTINGS -> listOf(KeyboardLayout.LABEL_SETTINGS)
        else -> emptyList()
    }

    fun tap(key: KeySpec): InputAction? = when (key.action) {
        KeyAction.SHIFT -> {
            autoShift = false
            shift = nextShift(shift)
            null
        }
        KeyAction.LAYER -> {
            layer = if (layer == Layer.LETTERS) Layer.SYMBOLS else Layer.LETTERS
            symbolsPage = 1
            null
        }
        KeyAction.SYMBOLS_PAGE -> {
            if (layer == Layer.SYMBOLS) {
                symbolsPage = if (symbolsPage == 1) 2 else 1
            }
            null
        }
        KeyAction.DELETE -> InputAction.Delete
        KeyAction.ENTER -> InputAction.Enter
        KeyAction.SWITCH_LANGUAGE -> InputAction.SwitchLanguage
        KeyAction.TEXT -> {
            val text = if (key.isLetter && uppercase) key.upperLabel else key.label
            consumeShiftOnce(key)
            InputAction.Commit(text)
        }
    }

    fun commitAlternative(key: KeySpec, index: Int): InputAction.Commit? {
        val options = alternativesFor(key)
        if (options.isEmpty()) return null
        val chosen = options[index.coerceIn(0, options.lastIndex)]
        consumeShiftOnce(key)
        return InputAction.Commit(chosen)
    }

    // ONCE is consumed by a letter; ON persists. Symbols, space and punctuation do not.
    private fun consumeShiftOnce(key: KeySpec) {
        if (!key.isLetter) return
        if (shift == ShiftState.ONCE) shift = ShiftState.OFF
        autoShift = false
    }

    companion object {
        const val KEY_SPACE = "space"
        const val LONG_PRESS_MS = 450L
        const val SPACE_LONG_PRESS_MS = 400L
        const val DELETE_REPEAT_INITIAL_MS = 400L
        const val DELETE_REPEAT_INTERVAL_MS = 55L

        fun nextShift(current: ShiftState): ShiftState = when (current) {
            ShiftState.OFF -> ShiftState.ONCE
            ShiftState.ONCE -> ShiftState.ON
            ShiftState.ON -> ShiftState.OFF
        }

        fun shiftLabel(state: ShiftState): String = when (state) {
            ShiftState.OFF -> KeyboardLayout.SHIFT_LABEL_OFF
            ShiftState.ONCE -> KeyboardLayout.LABEL_SHIFT_ONCE
            ShiftState.ON -> KeyboardLayout.SHIFT_LABEL_ON
        }
    }
}
