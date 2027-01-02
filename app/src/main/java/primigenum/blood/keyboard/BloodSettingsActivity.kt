package primigenum.blood.keyboard

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Platform-View settings panel built on the proposal C ("Panel Blood") layout: a root
 * screen with sections and in-Activity sub-screens for pack detail, user dictionary,
 * learned words, diagnostics and credits. No AndroidX, Compose, WebView or network
 * permission; the catalog and license texts come from assets.
 */
class BloodSettingsActivity : Activity() {

    private sealed class SettingsScreen {
        object Root : SettingsScreen()
        data class PackDetail(val packId: String) : SettingsScreen()
        object Lexicon : SettingsScreen()
        object LearningWords : SettingsScreen()
        object Diagnostics : SettingsScreen()
        object Credits : SettingsScreen()
    }

    private class ColorRowRefs(val sample: View, val value: TextView)

    private var catalog: Catalog? = null
    private var importer: PackImporter? = null
    private var busy = false
    private var worker: ExecutorService? = null

    private lateinit var preferences: KeyboardPreferences
    private var diagnosticLog: DiagnosticLog? = null
    private var settings = KeyboardSettings()
    private lateinit var palette: SettingsPalette
    private lateinit var tokens: SettingsPanelTokens
    private lateinit var typefaces: BloodTypefaces

    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private var screen: SettingsScreen = SettingsScreen.Root
    private var statusMessage: String? = null
    private var statusView: TextView? = null
    private val operationViews = ArrayList<View>()
    private val busyControls = ArrayList<Pair<View, Boolean>>()
    private val colorRows = HashMap<ColorTarget, ColorRowRefs>()
    private var currencyValueView: TextView? = null
    private var lexiconCounterView: TextView? = null
    private var learningCounterView: TextView? = null
    private var diagSummaryView: TextView? = null
    private var traceSummaryView: TextView? = null
    private var traceSwitch: Switch? = null
    private var traceSwitchSummaryView: TextView? = null
    private var traceSwitchGuard = false
    private var confirmDialog: Dialog? = null
    private var colorDialog: Dialog? = null
    private var themeSwitching = false
    // Survives renderScreen() rebuilds so typing in the root test field is not lost.
    private var testInputText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val diag = DiagnosticLog(filesDir)
        diag.load()
        diagnosticLog = diag
        preferences = KeyboardPreferences.open(this)
        settings = preferences.load()
        typefaces = BloodTypefaces(resources)
        palette = SettingsPalettes.forTheme(settings.theme)
        tokens = SettingsTokens.forTheme(settings.theme)
        window.statusBarColor = tokens.page
        window.navigationBarColor = tokens.page
        worker = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "blood-settings").apply { isDaemon = true }
        }
        buildLayout()
        val loaded = try {
            assets.open("catalog.json").use { input ->
                PackCatalog.parse(input.readBytes().toString(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            null
        }
        if (loaded == null) {
            statusMessage = getString(R.string.settings_catalog_error)
            renderScreen(false)
            return
        }
        catalog = loaded
        importer = PackImporter(filesDir, loaded)
        renderScreen(false)
    }

    override fun onResume() {
        super.onResume()
        refreshDiagSummary()
        // The keyboard can add or clear user words while this Activity is stopped, so
        // the root counters must be re-read without rebuilding the screen.
        refreshLearningSummary()
    }

    override fun onDestroy() {
        colorDialog?.dismiss()
        colorDialog = null
        confirmDialog?.dismiss()
        confirmDialog = null
        worker?.shutdownNow()
        worker = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (screen != SettingsScreen.Root) {
            navigate(SettingsScreen.Root)
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    // Navigation and screen rendering

    private fun buildLayout() {
        scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = true
        }
        scroll.background = SettingsBackdropDrawable(tokens.page, tokens.halo, resources.displayMetrics.density)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(6), dp(16), dp(24))
        }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        // targetSdk 35 draws edge-to-edge; pad the scroll viewport so its content is clipped
        // below the status bar, above the navigation bar and above the IME (so the root
        // test field stays reachable while the keyboard is visible) instead of sliding
        // underneath.
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                left = bars.left
                top = bars.top
                right = bars.right
                bottom = bars.bottom
            } else {
                @Suppress("DEPRECATION")
                left = insets.systemWindowInsetLeft
                @Suppress("DEPRECATION")
                top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                right = insets.systemWindowInsetRight
                @Suppress("DEPRECATION")
                bottom = insets.systemWindowInsetBottom
            }
            view.setPadding(left, top, right, bottom)
            insets
        }
        setContentView(scroll)
        scroll.requestApplyInsets()
    }

    private fun renderScreen(preserveScroll: Boolean) {
        val previousY = if (preserveScroll) scroll.scrollY else 0
        content.removeAllViews()
        statusView = null
        currencyValueView = null
        lexiconCounterView = null
        learningCounterView = null
        diagSummaryView = null
        traceSummaryView = null
        traceSwitch = null
        traceSwitchSummaryView = null
        operationViews.clear()
        busyControls.clear()
        colorRows.clear()
        when (val current = screen) {
            SettingsScreen.Root -> buildRoot()
            is SettingsScreen.PackDetail -> {
                val entry = packEntry(current.packId)
                if (entry == null || !isInstalled(entry)) {
                    screen = SettingsScreen.Root
                    buildRoot()
                } else {
                    buildPackDetail(entry)
                }
            }
            SettingsScreen.Lexicon -> buildLexiconScreen()
            SettingsScreen.LearningWords -> buildLearningWordsScreen()
            SettingsScreen.Diagnostics -> buildDiagnosticsScreen()
            SettingsScreen.Credits -> buildCreditsScreen()
        }
        updateBusyButtons()
        if (preserveScroll) {
            scroll.post { if (!isDestroyed) scroll.scrollTo(0, previousY) }
        } else {
            scroll.scrollTo(0, 0)
        }
        if (screen == SettingsScreen.Diagnostics) refreshDiagSummary()
    }

    private fun requestRefresh(preserveScroll: Boolean = true) {
        content.post {
            if (!isFinishing && !isDestroyed) renderScreen(preserveScroll)
        }
    }

    private fun navigate(target: SettingsScreen) {
        if (busy) return
        screen = target
        statusMessage = null
        renderScreen(false)
    }

    private fun packEntry(id: String): CatalogPack? =
        catalog?.packs?.firstOrNull { it.id == id }

    private fun isInstalled(entry: CatalogPack): Boolean =
        PackStore.state(filesDir, entry).status != PackInstallStatus.NOT_INSTALLED

    private fun installedCatalogPacks(): List<CatalogPack> {
        val loaded = catalog ?: return emptyList()
        return loaded.packs.filter { isInstalled(it) }
    }

    private fun catalogOrder(): List<String> = catalog?.packs?.map { it.id } ?: emptyList()

    private fun selectionState(): PackSelection.State = SettingsPackRows.selectionState(settings)

    private fun activePackId(): String? {
        val installed = installedCatalogPacks().map { it.id }
        return PackSelection.resolveActive(installed, catalogOrder(), settings.enabledPackIds, settings.activePack)
    }

    private fun activePackName(packId: String): String = packEntry(packId)?.name ?: packId

    private fun themeLabel(): String = getString(
        if (settings.theme == KeyboardTheme.BLOOD) {
            R.string.settings_theme_blood
        } else {
            R.string.settings_theme_classic
        },
    )

    // Root screen

    private fun buildRoot() {
        val entries = installedCatalogPacks().map { SettingsPackEntry(it.id, it.name) }
        val order = catalogOrder()
        val state = selectionState()
        val hero = SettingsPackRows.hero(entries, order, state)
        addTopBar()
        addHero(hero)
        addTestFieldSection()
        addKeyboardSection()
        addPacksSection(entries, order, state)
        addAppearanceSection()
        addLearningSection()
        addSystemSection()
        statusView = createStatusView()
        content.addView(statusView)
        content.addView(
            footerView(),
            matchWrap().apply { topMargin = dp(18) },
        )
    }

    private fun addTopBar() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        val brand = TextView(this).apply {
            text = getString(R.string.settings_heading)
            textSize = 13f
            typeface = typefaces.condensed
            letterSpacing = 0.2f
            setTextColor(tokens.topBrand)
            includeFontPadding = false
            maxLines = 1
        }
        bar.addView(brand, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val version = TextView(this).apply {
            text = getString(R.string.settings_top_version, appVersion())
            textSize = 12.5f
            typeface = typefaces.body
            setTextColor(tokens.value)
            includeFontPadding = false
            gravity = Gravity.END
            maxLines = 1
        }
        val versionParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = dp(8) }
        bar.addView(version, versionParams)
        content.addView(bar, matchWrap())
    }

    private fun addHero(hero: SettingsHeroModel) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(15), dp(16), dp(14))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                if (tokens.heroGradient) {
                    colors = intArrayOf(tokens.heroStart, tokens.heroEnd)
                    orientation = GradientDrawable.Orientation.TL_BR
                } else {
                    setColor(tokens.heroStart)
                }
                cornerRadius = dp(tokens.heroRadiusDp).toFloat()
                setStroke(dp(1), tokens.heroBorder)
            }
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            TextView(this).apply {
                text = getString(R.string.settings_hero_eyebrow)
                textSize = 11.5f
                typeface = typefaces.condensed
                letterSpacing = 0.2f
                setTextColor(tokens.heroEyebrow)
                includeFontPadding = false
            },
        )
        column.addView(
            labelText(hero.activeName ?: getString(R.string.settings_hero_no_pack), 25f, tokens.heroName, typefaces.bodyBold)
                .apply {
                    setPadding(0, dp(6), 0, 0)
                    includeFontPadding = false
                },
        )
        val meta = SettingsPackRows.meta(
            hero.enabledCount,
            themeLabel(),
            getString(R.string.settings_hero_meta_one),
            getString(R.string.settings_hero_meta_many),
        )
        column.addView(
            labelText(meta, 12f, tokens.heroMeta, typefaces.body).apply {
                setPadding(0, dp(4), 0, 0)
                includeFontPadding = false
            },
        )
        box.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (hero.code.isNotEmpty()) {
            val code = TextView(this).apply {
                text = hero.code
                textSize = 64f
                typeface = typefaces.display
                setTextColor(tokens.heroCode)
                includeFontPadding = false
                setLineSpacing(0f, 1f)
                letterSpacing = 0.02f
            }
            box.addView(
                code,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { marginStart = dp(12) },
            )
        }
        content.addView(box, matchWrap())
    }

    private fun addTestFieldSection() {
        addSectionHeader(getString(R.string.settings_section_test))
        val card = panelCard()
        val input = EditText(this).apply {
            // Plain text without NO_SUGGESTIONS so the strip offers chips here; this is
            // the in-Settings target for manual keyboard tests.
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            textSize = 16f
            typeface = typefaces.body
            setTextColor(tokens.value)
            setHintTextColor(tokens.sub)
            hint = getString(R.string.settings_test_hint)
            // The panel card draws the fill and border; drop the platform underline.
            background = ColorDrawable(Color.TRANSPARENT)
            includeFontPadding = false
            minimumHeight = dp(48)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            if (testInputText.isNotEmpty()) {
                setText(testInputText)
                setSelection(testInputText.length)
            }
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                testInputText = s?.toString() ?: ""
            }
        })
        input.setOnClickListener { showTestKeyboard(input) }
        input.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) showTestKeyboard(input) }
        card.addView(input, matchWrap())
        content.addView(card, matchWrap())
    }

    // The emulator may expose a hardware keyboard, so focus alone does not always raise the IME.
    private fun showTestKeyboard(input: EditText) {
        input.post {
            if (isFinishing || isDestroyed) return@post
            getSystemService(InputMethodManager::class.java)
                ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun addKeyboardSection() {
        addSectionHeader(getString(R.string.settings_section_keyboard))
        val card = panelCard()
        val autocorrect = makeSwitch(settings.autocorrect) { checked ->
            if (!busy && !themeSwitching) updateSettings(settings.copy(autocorrect = checked))
        }
        card.addView(addSwitchRow(SettingsIcon.CHECK, getString(R.string.settings_autocorrect), autocorrect))
        card.addView(panelDivider())
        val suggestions = makeSwitch(settings.suggestions) { checked ->
            if (!busy && !themeSwitching) updateSettings(settings.copy(suggestions = checked))
        }
        card.addView(addSwitchRow(SettingsIcon.LINES, getString(R.string.settings_suggestions), suggestions))
        card.addView(panelDivider())
        val languageKey = makeSwitch(settings.languageKey) { checked ->
            if (!busy && !themeSwitching) updateSettings(settings.copy(languageKey = checked))
        }
        card.addView(addSwitchRow(SettingsIcon.GLOBE, getString(R.string.settings_language_key), languageKey))
        card.addView(panelDivider())
        val currencyRow = rowContainer()
        currencyRow.addView(
            iconBox(SettingsIcon.COIN),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        addGrowTexts(currencyRow, getString(R.string.settings_currency_row), null, hasIcon = true)
        val value = labelText(currencyLabel(settings.currency), 12.5f, tokens.value, typefaces.body).apply {
            includeFontPadding = false
        }
        currencyValueView = value
        addTrail(currencyRow, value)
        addTrail(currencyRow, chevronView(), 16, 16)
        clickableRow(currencyRow) { showCurrencyDialog() }
        card.addView(currencyRow)
        content.addView(card, matchWrap())
    }

    private fun addPacksSection(
        entries: List<SettingsPackEntry>,
        order: List<String>,
        state: PackSelection.State,
    ) {
        addSectionHeader(getString(R.string.settings_section_packs))
        val card = panelCard()
        if (entries.isEmpty()) {
            card.addView(
                bodyText(getString(R.string.settings_no_pack), 13f, palette.notice).apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                },
            )
        }
        val rows = SettingsPackRows.build(entries, order, state)
        rows.forEachIndexed { index, model ->
            if (index > 0) card.addView(panelDivider())
            card.addView(buildPackRow(model))
        }
        val cta = importDictionaryCta()
        card.addView(
            cta,
            matchWrap().apply {
                topMargin = dp(10)
                bottomMargin = dp(13)
                marginStart = dp(14)
                marginEnd = dp(14)
            },
        )
        content.addView(card, matchWrap())
        content.addView(
            bodyText(getString(R.string.settings_dictionary_note), 11.5f, tokens.note).apply {
                setLineSpacing(0f, 1.3f)
            },
            matchWrap().apply {
                topMargin = dp(8)
                marginStart = dp(6)
                marginEnd = dp(6)
            },
        )
    }

    private fun buildPackRow(model: SettingsPackRowModel): LinearLayout {
        val row = rowContainer()
        row.addView(
            packBadge(model.code, model.isEnabled),
            LinearLayout.LayoutParams(dp(tokens.badgeDp), dp(tokens.badgeDp)),
        )
        val statusText = getString(
            when (model.status) {
                SettingsPackStatus.ACTIVE -> R.string.settings_pack_status_active
                SettingsPackStatus.ENABLED -> R.string.settings_pack_status_enabled
                SettingsPackStatus.DISABLED -> R.string.settings_pack_status_disabled
            },
        )
        addGrowTexts(row, model.name, statusText, hasIcon = true)
        if (model.showUseNow) {
            val useNow = tonalButton(getString(R.string.settings_use_now)) { usePackNow(model.id) }
            addTrail(row, useNow)
        }
        val control = makeSwitch(model.switchChecked) { checked ->
            if (!busy && !themeSwitching) onPackToggle(model.id, checked)
        }
        control.contentDescription = getString(R.string.settings_pack_switch, model.name)
        addTrail(row, control)
        registerControl(control, model.switchEnabled)
        addTrail(row, chevronView(), 16, 16)
        clickableRow(row) { navigate(SettingsScreen.PackDetail(model.id)) }
        return row
    }

    private fun addAppearanceSection() {
        addSectionHeader(getString(R.string.settings_section_appearance))
        val card = panelCard()

        val themeRow = rowContainer()
        themeRow.addView(
            iconBox(SettingsIcon.DROP),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        addGrowTexts(themeRow, getString(R.string.settings_theme), null, hasIcon = true)
        val themeSegment = buildSegment(
            labels = listOf(
                getString(R.string.settings_theme_blood),
                getString(R.string.settings_theme_classic),
            ),
            selectedIndex = if (settings.theme == KeyboardTheme.BLOOD) 0 else 1,
            fullWidth = false,
        ) { index ->
            val theme = if (index == 0) KeyboardTheme.BLOOD else KeyboardTheme.CLASSIC
            if (theme != settings.theme) updateSettings(settings.copy(theme = theme), recreateAfter = true)
        }
        addTrail(themeRow, themeSegment)
        registerControl(themeSegment, true)
        card.addView(themeRow)
        card.addView(panelDivider())

        val shapeRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val shapeTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        shapeTop.addView(
            iconBox(SettingsIcon.SQUARE),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        addGrowTexts(shapeTop, getString(R.string.settings_key_shape), null, hasIcon = true)
        shapeRow.addView(shapeTop)
        val shapeSegment = buildSegment(
            labels = listOf(
                getString(R.string.settings_key_shape_drop),
                getString(R.string.settings_key_shape_square),
                getString(R.string.settings_key_shape_round),
            ),
            selectedIndex = settings.keyShape.ordinal,
            fullWidth = true,
        ) { index ->
            val shape = KeyShape.entries.getOrNull(index) ?: return@buildSegment
            if (shape != settings.keyShape) {
                updateSettings(settings.copy(keyShape = shape))
                requestRefresh(true)
            }
        }
        shapeRow.addView(
            shapeSegment,
            matchWrap().apply { topMargin = dp(10) },
        )
        registerControl(shapeSegment, true)
        card.addView(shapeRow)
        card.addView(panelDivider())

        card.addView(buildColorRow(ColorTarget.ACCENT))
        card.addView(panelDivider())
        card.addView(buildColorRow(ColorTarget.TEXT))
        content.addView(card, matchWrap())
        updateColorRows()
    }

    private fun buildColorRow(target: ColorTarget): LinearLayout {
        val labelRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_color
            ColorTarget.TEXT -> R.string.settings_text_color
        }
        val row = rowContainer()
        val swatch = View(this).apply {
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            background = roundedDrawable(colorFor(target), tokens.swatchBorder, tokens.swatchRadiusDp)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedDrawable(tokens.rowIconFill, tokens.rowIconFill, tokens.iconBoxRadiusDp)
            addView(swatch, LinearLayout.LayoutParams(dp(20), dp(20)))
        }
        row.addView(box, LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)))
        addGrowTexts(row, getString(labelRes), null, hasIcon = true)
        val value = labelText("", 12.5f, tokens.value, typefaces.body).apply { includeFontPadding = false }
        addTrail(row, value)
        addTrail(row, chevronView(), 16, 16)
        clickableRow(row) { showColorDialog(target) }
        colorRows[target] = ColorRowRefs(swatch, value)
        return row
    }

    private fun addLearningSection() {
        addSectionHeader(getString(R.string.settings_section_learning_words))
        val card = panelCard()
        val counters = learningCounters()
        card.addView(
            navRow(
                SettingsIcon.BOOK,
                getString(R.string.settings_lexicon_row),
                counters.first,
                { lexiconCounterView = it },
            ) { navigate(SettingsScreen.Lexicon) },
        )
        card.addView(panelDivider())
        val learningRow = rowContainer()
        learningRow.addView(
            iconBox(SettingsIcon.PULSE),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        learningCounterView = addGrowTexts(
            learningRow,
            getString(R.string.settings_learning_row),
            counters.second,
            hasIcon = true,
        )
        val learningSwitch = makeSwitch(preferences.learningEnabled) { checked ->
            if (!busy && !themeSwitching) preferences.learningEnabled = checked
        }
        learningSwitch.contentDescription = getString(R.string.settings_learning_enabled)
        addTrail(learningRow, learningSwitch)
        registerControl(learningSwitch, true)
        card.addView(learningRow)
        card.addView(panelDivider())
        card.addView(
            navRow(SettingsIcon.LINES, getString(R.string.settings_learning_words_row), null) {
                navigate(SettingsScreen.LearningWords)
            },
        )
        content.addView(card, matchWrap())
    }

    // Subtitle texts of the active pack's user dictionary and learned words rows.
    private fun learningCounters(): Pair<String, String> {
        val packId = activePackId()
        val snapshot = packId?.let { UserDataManager.load(filesDir, it, onDiag = ::diagSink) }
        if (snapshot == null) {
            val missing = getString(R.string.settings_no_active_pack_short)
            return missing to missing
        }
        val lexicon = SettingsPackRows.counter(
            snapshot.lexicon.size,
            getString(R.string.settings_lexicon_count_one),
            getString(R.string.settings_lexicon_count_many),
        )
        val learning = SettingsPackRows.counter(
            snapshot.learningWords.size,
            getString(R.string.settings_learning_count_one),
            getString(R.string.settings_learning_count_many),
        )
        return lexicon to learning
    }

    private fun refreshLearningSummary() {
        if (lexiconCounterView == null && learningCounterView == null) return
        val counters = learningCounters()
        lexiconCounterView?.text = counters.first
        learningCounterView?.text = counters.second
    }

    private fun addSystemSection() {
        addSectionHeader(getString(R.string.settings_section_system))
        val card = panelCard()
        card.addView(
            navRow(
                SettingsIcon.INFO,
                getString(R.string.settings_diag_title),
                getString(R.string.settings_diag_row_sub),
            ) { navigate(SettingsScreen.Diagnostics) },
        )
        card.addView(panelDivider())
        card.addView(
            navRow(SettingsIcon.DOC, getString(R.string.settings_credits_title), null) {
                navigate(SettingsScreen.Credits)
            },
        )
        content.addView(card, matchWrap())
    }

    // Sub-screens

    private fun addSubHeader(title: String) {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(12))
        }
        val back = iconButton(SettingsIcon.CHEVRON_LEFT, getString(R.string.settings_back)) {
            navigate(SettingsScreen.Root)
        }
        // Back must stay usable while a background operation finishes.
        operationViews.remove(back)
        bar.addView(
            back,
            LinearLayout.LayoutParams(dp(tokens.iconButtonDp), dp(tokens.iconButtonDp)),
        )
        val titleView = labelText(title, 17f, tokens.label, typefaces.bodyBold).apply {
            includeFontPadding = false
        }
        bar.addView(
            titleView,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
        )
        content.addView(bar, matchWrap())
    }

    private fun buildPackDetail(entry: CatalogPack) {
        addSubHeader(getString(R.string.settings_pack_detail_title))
        val state = PackStore.state(filesDir, entry)
        val installedVersion = state.installedVersion ?: entry.version
        val entries = installedCatalogPacks().map { SettingsPackEntry(it.id, it.name) }
        val model = SettingsPackRows.build(entries, catalogOrder(), selectionState())
            .firstOrNull { it.id == entry.id }

        val headerCard = panelCard()
        val headerRow = rowContainer()
        headerRow.addView(
            packBadge(SettingsPackRows.codeFor(entry.id), model?.isEnabled == true),
            LinearLayout.LayoutParams(dp(tokens.badgeDp), dp(tokens.badgeDp)),
        )
        val statusText = when (model?.status) {
            SettingsPackStatus.ACTIVE -> getString(R.string.settings_pack_status_active)
            SettingsPackStatus.ENABLED -> getString(R.string.settings_pack_status_enabled)
            SettingsPackStatus.DISABLED -> getString(R.string.settings_pack_status_disabled)
            null -> getString(R.string.settings_not_installed)
        }
        addGrowTexts(headerRow, entry.name, statusText, hasIcon = true)
        addTrail(headerRow, sealView(installBadgeLabel(state)))
        headerCard.addView(headerRow)
        content.addView(headerCard, matchWrap().apply { bottomMargin = dp(12) })

        val infoCard = panelCard()
        val versionText = if (state.status == PackInstallStatus.UPDATE_AVAILABLE) {
            getString(R.string.settings_update_available, installedVersion, entry.version)
        } else {
            installedVersion
        }
        val infoRows = listOf(
            getString(R.string.settings_pack_id) to entry.id,
            getString(R.string.settings_pack_version) to versionText,
            getString(R.string.settings_pack_size) to getString(R.string.settings_pack_size_value, entry.size),
            getString(R.string.settings_pack_license) to entry.license,
            getString(R.string.settings_pack_origin) to entry.source,
            getString(R.string.settings_pack_attribution) to entry.attribution,
            getString(R.string.settings_pack_status) to installStateLabel(entry, state),
        )
        infoRows.forEachIndexed { index, (label, value) ->
            if (index > 0) infoCard.addView(panelDivider())
            addInfoRow(infoCard, label, value)
        }
        content.addView(infoCard, matchWrap().apply { bottomMargin = dp(12) })

        val actionsCard = panelCard()
        if (model != null) {
            val toggleLabel = getString(R.string.settings_pack_enable)
            val toggleRow = rowContainer()
            toggleRow.addView(
                iconBox(SettingsIcon.CHECK),
                LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
            )
            addGrowTexts(toggleRow, toggleLabel, null, hasIcon = true)
            val control = makeSwitch(model.switchChecked) { checked ->
                if (!busy && !themeSwitching) onPackToggle(model.id, checked)
            }
            control.contentDescription = getString(R.string.settings_pack_switch, model.name)
            addTrail(toggleRow, control)
            registerControl(control, model.switchEnabled)
            actionsCard.addView(toggleRow)
            if (model.showUseNow) {
                actionsCard.addView(panelDivider())
                actionsCard.addView(
                    navRow(SettingsIcon.CHECK, getString(R.string.settings_use_now), null) {
                        usePackNow(model.id)
                    },
                )
            }
            actionsCard.addView(panelDivider())
        }
        actionsCard.addView(
            navRow(SettingsIcon.GLOBE, getString(R.string.settings_open_web), null) { openUrl(entry.url) },
        )
        actionsCard.addView(panelDivider())
        actionsCard.addView(
            navRow(SettingsIcon.DOC, getString(R.string.settings_open_page), null) { openUrl(entry.page) },
        )
        content.addView(actionsCard, matchWrap().apply { bottomMargin = dp(12) })

        content.addView(
            dangerButton(getString(R.string.settings_pack_delete_title)) { confirmDeletePack(entry) },
            matchWrap(),
        )
        appendStatus()
    }

    private fun buildLexiconScreen() {
        addSubHeader(getString(R.string.settings_lexicon_row))
        val packId = activePackId()
        if (packId == null) {
            content.addView(
                noticeCard(getString(R.string.settings_user_data_no_pack)),
                matchWrap().apply { bottomMargin = dp(12) },
            )
            appendStatus()
            return
        }
        val snapshot = UserDataManager.load(filesDir, packId, onDiag = ::diagSink)
        val infoCard = panelCard()
        val info = pageBody()
        info.addView(
            labelText(
                getString(R.string.settings_user_data_pack, activePackName(packId), packId),
                13f,
                tokens.sub,
                typefaces.body,
            ),
        )
        info.addView(
            bodyText(getString(R.string.settings_lexicon_summary), 12f, tokens.sub).apply {
                setPadding(0, dp(6), 0, 0)
            },
        )
        val actions = actionRow()
        actions.addView(
            secondaryButton(getString(R.string.settings_export)) { confirmExportLexicon() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) },
        )
        actions.addView(
            secondaryButton(getString(R.string.settings_import_data)) {
                requestUserDataImport(REQUEST_IMPORT_LEXICON)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        info.addView(actions, matchWrap().apply { topMargin = dp(10) })
        infoCard.addView(info)
        content.addView(infoCard, matchWrap().apply { bottomMargin = dp(12) })

        val listCard = panelCard()
        if (snapshot.lexicon.isEmpty()) {
            listCard.addView(
                bodyText(getString(R.string.settings_lexicon_empty), 13f, palette.notice).apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                },
            )
        } else {
            snapshot.lexicon.forEachIndexed { index, word ->
                if (index > 0) listCard.addView(panelDivider())
                listCard.addView(wordRow(word) { deleteLexiconWord(packId, word) })
            }
        }
        content.addView(listCard, matchWrap().apply { bottomMargin = dp(12) })
        if (snapshot.lexicon.isNotEmpty()) {
            content.addView(
                dangerButton(getString(R.string.settings_delete_all)) { confirmClearLexicon() },
                matchWrap(),
            )
        }
        appendStatus()
    }

    private fun buildLearningWordsScreen() {
        addSubHeader(getString(R.string.settings_learning_words_row))
        val packId = activePackId()
        if (packId == null) {
            content.addView(
                noticeCard(getString(R.string.settings_user_data_no_pack)),
                matchWrap().apply { bottomMargin = dp(12) },
            )
            appendStatus()
            return
        }
        val snapshot = UserDataManager.load(filesDir, packId, onDiag = ::diagSink)
        val infoCard = panelCard()
        val info = pageBody()
        info.addView(
            labelText(
                getString(R.string.settings_user_data_pack, activePackName(packId), packId),
                13f,
                tokens.sub,
                typefaces.body,
            ),
        )
        info.addView(
            bodyText(getString(R.string.settings_learning_summary), 12f, tokens.sub).apply {
                setPadding(0, dp(6), 0, 0)
            },
        )
        info.addView(
            labelText(
                getString(
                    R.string.settings_learning_stats,
                    snapshot.learningWords.size,
                    snapshot.learningRows,
                    LearningStore.MAX_ROWS,
                ),
                12f,
                tokens.value,
                typefaces.body,
            ).apply { setPadding(0, dp(6), 0, 0) },
        )
        val actions = actionRow()
        actions.addView(
            secondaryButton(getString(R.string.settings_export)) { confirmExportLearning() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) },
        )
        actions.addView(
            secondaryButton(getString(R.string.settings_import_data)) {
                requestUserDataImport(REQUEST_IMPORT_LEARNING)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        info.addView(actions, matchWrap().apply { topMargin = dp(10) })
        infoCard.addView(info)
        content.addView(infoCard, matchWrap().apply { bottomMargin = dp(12) })

        val listCard = panelCard()
        if (snapshot.learningWords.isEmpty()) {
            listCard.addView(
                bodyText(getString(R.string.settings_learning_empty), 13f, palette.notice).apply {
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                },
            )
        } else {
            snapshot.learningWords.forEachIndexed { index, word ->
                if (index > 0) listCard.addView(panelDivider())
                listCard.addView(wordRow(word) { deleteLearningWord(packId, word) })
            }
        }
        content.addView(listCard, matchWrap().apply { bottomMargin = dp(12) })
        if (snapshot.learningRows > 0) {
            content.addView(
                dangerButton(getString(R.string.settings_delete_all)) { confirmClearLearning() },
                matchWrap(),
            )
        }
        appendStatus()
    }

    private fun buildDiagnosticsScreen() {
        addSubHeader(getString(R.string.settings_diag_title))
        val card = panelCard()
        val body = pageBody()
        body.addView(bodyText(getString(R.string.settings_diag_intro), 13f, tokens.sub))
        diagSummaryView = labelText("", 12f, tokens.value, typefaces.body).apply {
            setPadding(0, dp(8), 0, 0)
        }
        body.addView(diagSummaryView)
        traceSummaryView = labelText("", 12f, tokens.value, typefaces.body).apply {
            setPadding(0, dp(2), 0, 0)
        }
        body.addView(traceSummaryView)
        body.addView(
            secondaryButton(getString(R.string.settings_diag_export)) { confirmExportDiagnostics() },
            matchWrap().apply { topMargin = dp(12) },
        )
        body.addView(
            secondaryButton(getString(R.string.settings_trace_export)) { confirmExportTraces() },
            matchWrap().apply { topMargin = dp(8) },
        )
        body.addView(
            secondaryButton(getString(R.string.settings_share)) { confirmShare() },
            matchWrap().apply { topMargin = dp(8) },
        )
        card.addView(body)
        card.addView(panelDivider())
        card.addView(buildTraceSwitchRow())
        content.addView(card, matchWrap().apply { bottomMargin = dp(12) })
        content.addView(
            dangerButton(getString(R.string.settings_diag_clear)) { confirmClearDiagnostics() },
            matchWrap(),
        )
        appendStatus()
    }

    private fun buildTraceSwitchRow(): LinearLayout {
        val label = getString(R.string.settings_trace_switch)
        val enabled = preferences.traceRecordingEnabled
        val row = rowContainer()
        row.addView(
            iconBox(SettingsIcon.DOC),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            labelText(label, 15f, tokens.label, typefaces.bodyMedium).apply { includeFontPadding = false },
        )
        val summary = bodyText(traceSwitchSummary(enabled), 11.5f, tokens.sub).apply {
            setPadding(0, dp(1), 0, 0)
            includeFontPadding = false
        }
        traceSwitchSummaryView = summary
        column.addView(summary)
        row.addView(
            column,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(12) },
        )
        val control = makeSwitch(enabled) { checked -> onTraceSwitchChanged(checked) }
        control.contentDescription = label
        traceSwitch = control
        addTrail(row, control)
        registerControl(control, true)
        return row
    }

    private fun buildCreditsScreen() {
        addSubHeader(getString(R.string.settings_credits_title))
        val card = panelCard()
        val body = pageBody()
        body.addView(
            labelText(getString(R.string.settings_version, appVersion()), 13f, tokens.value, typefaces.body),
        )
        body.addView(
            bodyText(getString(R.string.settings_attribution), 13f, tokens.sub).apply {
                setPadding(0, dp(10), 0, 0)
            },
        )
        body.addView(
            bodyText(getString(R.string.settings_privacy), 13f, tokens.sub).apply {
                setPadding(0, dp(10), 0, 0)
            },
        )
        card.addView(body)
        content.addView(card, matchWrap().apply { bottomMargin = dp(12) })
        content.addView(
            secondaryButton(getString(R.string.settings_licenses)) { showLicensesDialog() },
            matchWrap(),
        )
        appendStatus()
    }

    private fun appendStatus() {
        statusView = createStatusView()
        content.addView(statusView)
    }

    // Visual helpers for proposal C

    private fun matchWrap(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    private fun addSectionHeader(text: String) {
        val view = TextView(this).apply {
            this.text = text.uppercase(Locale.ROOT)
            textSize = 11.5f
            typeface = typefaces.condensed
            letterSpacing = 0.18f
            setTextColor(tokens.sectionTitle)
            includeFontPadding = false
        }
        content.addView(
            view,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(20)
                bottomMargin = dp(7)
                marginStart = dp(6)
            },
        )
    }

    private fun panelCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(tokens.cardFill, tokens.cardBorder, tokens.cardRadiusDp)
    }

    private fun panelDivider(): View = View(this).apply {
        setBackgroundColor(tokens.divider)
    }.also { it.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)) }

    private fun rowContainer(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(tokens.rowMinHeightDp)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun addGrowTexts(row: LinearLayout, label: String, sub: String?, hasIcon: Boolean): TextView? {
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(
            labelText(label, 15f, tokens.label, typefaces.bodyMedium).apply { includeFontPadding = false },
        )
        var subView: TextView? = null
        if (sub != null) {
            subView = bodyText(sub, 11.5f, tokens.sub).apply {
                setPadding(0, dp(1), 0, 0)
                includeFontPadding = false
            }
            column.addView(subView)
        }
        val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        if (hasIcon) params.marginStart = dp(12)
        row.addView(column, params)
        return subView
    }

    private fun addTrail(row: LinearLayout, view: View, widthDp: Int = -1, heightDp: Int = -1) {
        val params = LinearLayout.LayoutParams(
            if (widthDp > 0) dp(widthDp) else ViewGroup.LayoutParams.WRAP_CONTENT,
            if (heightDp > 0) dp(heightDp) else ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        params.marginStart = dp(9)
        row.addView(view, params)
    }

    private fun iconBox(icon: SettingsIcon): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        background = roundedDrawable(tokens.rowIconFill, tokens.rowIconFill, tokens.iconBoxRadiusDp)
        addView(
            SettingsIconView(this@BloodSettingsActivity).apply { setIcon(icon, tokens.rowIconTint) },
            LinearLayout.LayoutParams(dp(19), dp(19)),
        )
    }

    private fun chevronView(): SettingsIconView = SettingsIconView(this).apply {
        setIcon(SettingsIcon.CHEVRON_RIGHT, tokens.chevron)
    }

    private fun clickableRow(row: LinearLayout, onClick: () -> Unit) {
        row.isClickable = true
        row.isFocusable = true
        row.setOnClickListener { if (!busy && !themeSwitching) onClick() }
        registerControl(row, true)
    }

    private fun registerControl(view: View, baseEnabled: Boolean = true) {
        busyControls.add(view to baseEnabled)
    }

    private fun addSwitchRow(
        icon: SettingsIcon,
        label: String,
        control: BloodSwitch,
        baseEnabled: Boolean = true,
    ): LinearLayout {
        val row = rowContainer()
        row.addView(
            iconBox(icon),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        addGrowTexts(row, label, null, hasIcon = true)
        control.contentDescription = label
        addTrail(row, control)
        registerControl(control, baseEnabled)
        return row
    }

    private fun navRow(
        icon: SettingsIcon,
        label: String,
        sub: String?,
        subSink: ((TextView?) -> Unit)? = null,
        onClick: () -> Unit,
    ): LinearLayout {
        val row = rowContainer()
        row.addView(
            iconBox(icon),
            LinearLayout.LayoutParams(dp(tokens.iconBoxDp), dp(tokens.iconBoxDp)),
        )
        val subView = addGrowTexts(row, label, sub, hasIcon = true)
        subSink?.invoke(subView)
        addTrail(row, chevronView(), 16, 16)
        clickableRow(row, onClick)
        return row
    }

    private fun pageBody(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun actionRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
    }

    private fun noticeCard(text: String): LinearLayout = panelCard().apply {
        addView(
            bodyText(text, 13f, palette.notice).apply {
                setPadding(dp(14), dp(12), dp(14), dp(12))
            },
        )
    }

    private fun wordRow(word: String, onDelete: () -> Unit): LinearLayout {
        val row = rowContainer()
        row.addView(
            labelText(word, 15f, tokens.label, typefaces.body),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        addTrail(row, secondaryButton(getString(R.string.settings_delete_word), onDelete))
        return row
    }

    private fun buildSegment(
        labels: List<String>,
        selectedIndex: Int,
        fullWidth: Boolean,
        onSelect: (Int) -> Unit,
    ): SettingsSegment {
        val density = resources.displayMetrics.density
        val segment = SettingsSegment(this)
        segment.configure(tokens, fullWidth, density)
        labels.forEachIndexed { index, label ->
            segment.addOption(label, index == selectedIndex, fullWidth, tokens, typefaces, density, index)
        }
        segment.onSelect = { index ->
            if (!busy && !themeSwitching) onSelect(index)
        }
        return segment
    }

    private fun packBadge(code: String, enabled: Boolean): TextView = TextView(this).apply {
        text = code
        textSize = 13.5f
        typeface = typefaces.condensed
        letterSpacing = 0.04f
        includeFontPadding = false
        gravity = Gravity.CENTER
        if (enabled) {
            setTextColor(tokens.badgeOnText)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(tokens.badgeRadiusDp).toFloat()
                setColor(tokens.badgeOnFill)
                setStroke(dp(1), tokens.badgeOnBorder)
            }
        } else {
            setTextColor(tokens.badgeOffText)
            background = roundedDrawable(tokens.badgeOffFill, tokens.badgeOffFill, tokens.badgeRadiusDp)
        }
    }

    private fun iconButton(icon: SettingsIcon, description: String, onClick: () -> Unit): LinearLayout {
        val button = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedDrawable(tokens.iconButtonFill, tokens.iconButtonBorder, tokens.iconButtonRadiusDp)
            contentDescription = description
            isClickable = true
            isFocusable = true
            setOnClickListener { if (!busy) onClick() }
            addView(
                SettingsIconView(this@BloodSettingsActivity).apply { setIcon(icon, tokens.iconButtonIcon) },
                LinearLayout.LayoutParams(dp(19), dp(19)),
            )
        }
        operationViews.add(button)
        return button
    }

    private fun tonalButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = typefaces.bodyMedium
        setTextColor(tokens.tonalText)
        includeFontPadding = false
        gravity = Gravity.CENTER
        minimumHeight = dp(44)
        setPadding(dp(12), dp(6), dp(12), dp(6))
        background = pillDrawable(tokens.tonalFill)
        isClickable = true
        isFocusable = true
        setOnClickListener { if (!busy && !themeSwitching) onClick() }
    }.also { operationViews.add(it) }

    private fun importDictionaryCta(): LinearLayout {
        val cta = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(44)
            background = pillDrawable(tokens.ctaFill)
            isClickable = true
            isFocusable = true
            setOnClickListener { if (!busy && !themeSwitching) requestImport() }
            addView(
                SettingsIconView(this@BloodSettingsActivity).apply { setIcon(SettingsIcon.PLUS, tokens.ctaText) },
                LinearLayout.LayoutParams(dp(17), dp(17)),
            )
            addView(
                labelText(getString(R.string.settings_import_dictionary), 14f, tokens.ctaText, typefaces.bodyMedium)
                    .apply {
                        includeFontPadding = false
                        setPadding(dp(8), 0, 0, 0)
                    },
            )
        }
        operationViews.add(cta)
        return cta
    }

    private fun secondaryButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = typefaces.bodyMedium
        setTextColor(tokens.label)
        includeFontPadding = false
        gravity = Gravity.CENTER
        minimumHeight = dp(44)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = pillDrawable(tokens.segFill)
        isClickable = true
        isFocusable = true
        setOnClickListener { if (!busy && !themeSwitching) onClick() }
    }.also { operationViews.add(it) }

    private fun dangerButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        typeface = typefaces.bodyMedium
        setTextColor(tokens.dangerText)
        includeFontPadding = false
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = pillDrawable(tokens.dangerFill)
        isClickable = true
        isFocusable = true
        setOnClickListener { if (!busy && !themeSwitching) onClick() }
    }.also { operationViews.add(it) }

    private fun pillDrawable(fill: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = tokens.buttonRadiusDp * resources.displayMetrics.density
        setColor(fill)
    }

    private fun addInfoRow(card: LinearLayout, label: String, value: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        row.addView(
            labelText(label.uppercase(Locale.ROOT), 11.5f, tokens.sub, typefaces.condensed).apply {
                letterSpacing = 0.08f
                includeFontPadding = false
            },
        )
        row.addView(
            labelText(value, 13.5f, tokens.label, typefaces.body).apply {
                setPadding(0, dp(2), 0, 0)
            },
        )
        card.addView(row)
    }

    private fun footerView(): TextView = TextView(this).apply {
        text = getString(R.string.settings_footer)
        textSize = 11f
        typeface = typefaces.condensed
        letterSpacing = 0.1f
        setTextColor(tokens.footer)
        gravity = Gravity.CENTER
        includeFontPadding = false
    }

    private fun createStatusView(): TextView = bodyText(statusMessage ?: "", 13f, palette.status).apply {
        visibility = if (statusMessage == null) View.GONE else View.VISIBLE
        setPadding(0, dp(12), 0, 0)
    }

    private fun installBadgeLabel(state: PackInstallState): String = getString(
        when (state.status) {
            PackInstallStatus.NOT_INSTALLED -> R.string.settings_badge_not_installed
            PackInstallStatus.INSTALLED -> R.string.settings_badge_installed
            PackInstallStatus.UPDATE_AVAILABLE -> R.string.settings_badge_update
        },
    )

    private fun installStateLabel(entry: CatalogPack, state: PackInstallState): String = when (state.status) {
        PackInstallStatus.NOT_INSTALLED -> getString(R.string.settings_not_installed)
        PackInstallStatus.INSTALLED -> getString(R.string.settings_installed, state.installedVersion ?: entry.version)
        PackInstallStatus.UPDATE_AVAILABLE -> getString(
            R.string.settings_update_available,
            state.installedVersion ?: "?",
            entry.version,
        )
    }

    private fun currencyLabelRes(currency: Currency): Int = when (currency) {
        Currency.EUR -> R.string.settings_currency_eur
        Currency.USD -> R.string.settings_currency_usd
        Currency.GBP -> R.string.settings_currency_gbp
        Currency.JPY -> R.string.settings_currency_jpy
    }

    private fun currencyLabel(currency: Currency): String = getString(currencyLabelRes(currency))

    private fun colorFor(target: ColorTarget): Int {
        val base = KeyboardPalettes.forTheme(settings.theme)
        val overrideHex = BorderColorUi.overrideHex(settings, settings.theme, target)
        return HexColor.toArgb(overrideHex) ?: when (target) {
            ColorTarget.ACCENT -> base.keyBorder
            ColorTarget.TEXT -> base.keyText
        }
    }

    private fun updateColorRows() {
        val theme = settings.theme
        val defaultLabel = getString(R.string.settings_border_color_default)
        for ((target, refs) in colorRows) {
            refs.sample.background = roundedDrawable(colorFor(target), tokens.swatchBorder, tokens.swatchRadiusDp)
            refs.value.text = BorderColorUi.rowLabel(settings, theme, target, defaultLabel)
        }
    }

    private fun makeSwitch(checked: Boolean, onChange: (Boolean) -> Unit): BloodSwitch =
        BloodSwitch(this).apply {
            isChecked = checked
            checkedTrackColor = palette.switchTrackOn
            uncheckedTrackColor = palette.switchTrackOff
            thumbColor = palette.switchThumb
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun labelText(text: String, sizeSp: Float, color: Int, typeface: Typeface): TextView =
        TextView(this).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(color)
            this.typeface = typeface
            setLineSpacing(0f, 1.15f)
        }

    private fun bodyText(text: String, sizeSp: Float, color: Int): TextView =
        labelText(text, sizeSp, color, typefaces.body)

    private fun sealView(text: String): TextView = TextView(this).apply {
        this.text = text.uppercase(Locale.ROOT)
        textSize = 11f
        typeface = typefaces.bodyBold
        letterSpacing = 0.04f
        setTextColor(palette.sealText)
        background = roundedDrawable(palette.sealFill, palette.sealFill, BloodTheme.RADIUS_CHIP_DP)
        setPadding(dp(8), dp(3), dp(8), dp(3))
        includeFontPadding = false
    }

    private fun roundedDrawable(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != fill) setStroke(dp(1), stroke)
        }

    private fun buttonBackground(): Drawable {
        val states = StateListDrawable()
        states.addState(
            intArrayOf(android.R.attr.state_pressed),
            roundedDrawable(palette.buttonPressedFill, palette.buttonPressedFill, BloodTheme.RADIUS_CHIP_DP),
        )
        states.addState(
            intArrayOf(android.R.attr.state_enabled),
            roundedDrawable(palette.buttonFill, palette.buttonBorder, BloodTheme.RADIUS_CHIP_DP),
        )
        states.addState(
            intArrayOf(),
            roundedDrawable(palette.buttonFill, palette.buttonBorder, BloodTheme.RADIUS_CHIP_DP).apply {
                alpha = 90
            },
        )
        return states
    }

    private fun buttonTextColors(): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_pressed), intArrayOf()),
        intArrayOf(palette.buttonPressedText, palette.buttonText),
    )

    private fun actionButton(
        label: String,
        trackBusy: Boolean = true,
        onClick: () -> Unit,
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 14f
        typeface = typefaces.bodyMedium
        includeFontPadding = false
        minimumHeight = dp(44)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = buttonBackground()
        setTextColor(buttonTextColors())
        stateListAnimator = null
        elevation = 0f
        setOnClickListener { if (!trackBusy || !busy) onClick() }
        if (trackBusy) operationViews.add(this)
    }

    private fun dialogTitle(text: String): TextView =
        labelText(text.uppercase(Locale.ROOT), 18f, palette.textPrimary, typefaces.condensed).apply {
            letterSpacing = 0.04f
            setPadding(0, 0, 0, dp(10))
        }

    private fun dialogPanel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(20), dp(20), dp(16))
        background = roundedDrawable(tokens.cardFill, tokens.cardBorder, tokens.cardRadiusDp)
    }

    private fun dialogActionButton(
        label: String,
        textColor: Int,
        fill: Int,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        text = label
        textSize = 14f
        typeface = typefaces.bodyMedium
        setTextColor(textColor)
        includeFontPadding = false
        gravity = Gravity.CENTER
        minimumHeight = dp(44)
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = roundedDrawable(fill, fill, tokens.buttonRadiusDp)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun updateBusyButtons() {
        for (view in operationViews) {
            view.isEnabled = !busy
            view.alpha = if (busy) 0.45f else 1f
        }
        val controlsEnabled = !busy && !themeSwitching
        for ((view, base) in busyControls) {
            val enabled = controlsEnabled && base
            if (view.isEnabled != enabled) view.isEnabled = enabled
            if (view !is SettingsSegment) view.alpha = if (enabled) 1f else 0.45f
        }
    }

    private fun beginOperation() {
        busy = true
        updateBusyButtons()
    }

    private fun showStatus(text: String) {
        statusMessage = text
        val view = statusView
        if (view != null) {
            view.text = text
            view.visibility = View.VISIBLE
        }
    }

    private fun updateSettings(newSettings: KeyboardSettings, recreateAfter: Boolean = false) {
        if (newSettings == settings) return
        settings = newSettings
        if (!preferences.save(settings)) {
            showStatus(getString(R.string.settings_save_error))
        }
        if (recreateAfter) {
            themeSwitching = true
            updateBusyButtons()
            content.animate()
                .alpha(0f)
                .setDuration(BloodTheme.TRANSITION_MS)
                .withEndAction {
                    if (!isFinishing && !isDestroyed) recreate()
                }
                .start()
        }
    }

    private fun appVersion(): String = try {
        @Suppress("DEPRECATION")
        packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }

    // Settings operations are rare, so each failure is flushed right away; only the
    // DiagEvent code and fixed integers are recorded, never the error text.
    private fun recordDiag(event: DiagEvent, value: Int = 0, detail: Int = 0) {
        val log = diagnosticLog ?: return
        log.record(event, value, detail)
        log.flush()
    }

    private fun diagSink(event: DiagEvent, value: Int, detail: Int) {
        recordDiag(event, value, detail)
    }

    // Pack selection actions (T3)

    private fun onPackToggle(packId: String, enabledNow: Boolean) {
        if (busy || themeSwitching) {
            requestRefresh(true)
            return
        }
        val installedIds = installedCatalogPacks().map { it.id }
        val result = PackSelection.afterToggleEnabled(
            installedIds,
            catalogOrder(),
            selectionState(),
            packId,
            enabledNow,
        )
        if (result.rejected) {
            showToast(getString(R.string.settings_pack_last_enabled))
            requestRefresh(true)
            return
        }
        if (!result.changed) {
            requestRefresh(true)
            return
        }
        applySelection(result.state)
    }

    private fun usePackNow(packId: String) {
        if (busy || themeSwitching) return
        val installedIds = installedCatalogPacks().map { it.id }
        val next = SettingsPackRows.afterUseNow(installedIds, catalogOrder(), selectionState(), packId)
        if (next == selectionState()) return
        val saved = applySelection(next)
        if (saved) showStatus(getString(R.string.settings_pack_activated, activePackName(packId)))
    }

    private fun applySelection(state: PackSelection.State): Boolean {
        settings = SettingsPackRows.applySelection(settings, state)
        val saved = preferences.save(settings)
        requestRefresh(true)
        if (!saved) showStatus(getString(R.string.settings_save_error))
        return saved
    }

    private fun confirmDeletePack(entry: CatalogPack) {
        if (isFinishing || isDestroyed || busy) return
        showConfirmDialog(
            getString(R.string.settings_pack_delete_title),
            getString(R.string.settings_pack_delete_message, entry.name),
            getString(R.string.settings_delete_confirm),
            destructive = true,
        ) {
            deletePack(entry)
        }
    }

    private fun deletePack(entry: CatalogPack) {
        val importer = importer ?: return
        if (busy) return
        beginOperation()
        showStatus(getString(R.string.settings_deleting))
        worker?.execute {
            var deleted = false
            val message = try {
                deleted = importer.deleteInstalled(entry)
                if (deleted) {
                    getString(R.string.settings_delete_success, entry.id)
                } else {
                    recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 1, detail = 1)
                    getString(R.string.settings_delete_error, "no instalado")
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 1, detail = 2)
                getString(R.string.settings_delete_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                if (deleted) {
                    val installedAfter = installedCatalogPacks().map { it.id }
                    val next = PackSelection.afterDeletePack(
                        installedAfter,
                        catalogOrder(),
                        selectionState(),
                        entry.id,
                    )
                    settings = SettingsPackRows.applySelection(settings, next)
                    val saved = preferences.save(settings)
                    screen = SettingsScreen.Root
                    renderScreen(false)
                    showStatus(if (saved) message else getString(R.string.settings_save_error))
                } else {
                    renderScreen(true)
                    showStatus(message)
                }
            }
        }
    }

    // Share, diagnostics and user data operations (unchanged behaviour)

    // Texts and selection are built once off the UI thread before the
    // confirmation so the warning describes exactly what shareNow will write.
    private data class SharePreparation(
        val diagnosticText: String,
        val traceText: String?,
        val selection: List<ShareExport.ShareFile>,
    )

    private fun prepareShare(): SharePreparation {
        val log = DiagnosticLog(filesDir)
        log.load()
        val diagnosticText = log.render(diagnosticHeader())
        if (diagnosticText.isBlank()) {
            return SharePreparation(diagnosticText, null, emptyList())
        }
        val traceHeader = traceHeader()
        val recorder = TraceRecorder(filesDir, header = traceHeader)
        recorder.load()
        val traceCount = recorder.eventCount()
        val traceText = if (traceCount > 0) recorder.exportText(traceHeader) else null
        val selection = ShareExport.selection(traceCount)
        if (selection.any { it.name == ShareExport.TRACES_FILE_NAME } && traceText == null) {
            throw IOException("no hay trazas para compartir")
        }
        return SharePreparation(diagnosticText, traceText, selection)
    }

    private fun confirmShare() {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        beginOperation()
        executor.execute {
            var preparation: SharePreparation? = null
            var failure: String? = null
            try {
                preparation = prepareShare()
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_EXPORT_FAILED, value = 5)
                failure = getString(R.string.settings_share_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                if (isFinishing) return@runOnUiThread
                val error = failure
                val prepared = preparation
                if (error != null) {
                    showToast(error)
                    return@runOnUiThread
                }
                if (prepared == null || prepared.diagnosticText.isBlank()) {
                    showToast(getString(R.string.settings_share_empty))
                    return@runOnUiThread
                }
                val hasTraces = prepared.selection.any { it.name == ShareExport.TRACES_FILE_NAME }
                showConfirmDialog(
                    getString(R.string.settings_share_title),
                    getString(
                        if (hasTraces) {
                            R.string.settings_share_warning_both
                        } else {
                            R.string.settings_share_warning_diag
                        },
                    ),
                    getString(R.string.settings_share_confirm),
                ) {
                    shareNow(prepared)
                }
            }
        }
    }

    private fun shareNow(prepared: SharePreparation) {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        beginOperation()
        executor.execute {
            val shareDir = ShareExport.shareDir(cacheDir)
            var shared: List<ShareExport.ShareFile> = emptyList()
            var failure: String? = null
            try {
                if (!shareDir.isDirectory && !shareDir.mkdirs()) {
                    throw IOException("no se pudo crear la carpeta para compartir")
                }
                // Drop earlier exports (including symlinks, without following
                // them) so a previous traces file is never left behind or
                // writable through.
                shareDir.listFiles()?.forEach { file ->
                    if (ShareExport.isAllowedName(file.name) &&
                        (Files.isSymbolicLink(file.toPath()) || file.isFile)
                    ) {
                        Files.deleteIfExists(file.toPath())
                    }
                }
                for (shareFile in prepared.selection) {
                    val text = if (shareFile.name == ShareExport.DIAGNOSTIC_FILE_NAME) {
                        prepared.diagnosticText
                    } else {
                        prepared.traceText ?: throw IOException("no hay trazas para compartir")
                    }
                    val target = ShareExport.resolveInShareDir(shareDir, shareFile.name)
                        ?: throw IOException("nombre de archivo no permitido")
                    val targetPath = target.toPath()
                    if (Files.isSymbolicLink(targetPath)) {
                        throw IOException("nombre de archivo no permitido")
                    }
                    Files.deleteIfExists(targetPath)
                    // CREATE_NEW refuses to follow or overwrite an entry
                    // recreated between the checks above and the write.
                    Files.write(
                        targetPath,
                        text.toByteArray(Charsets.UTF_8),
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE,
                    )
                }
                shared = prepared.selection
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_EXPORT_FAILED, value = 5)
                failure = getString(R.string.settings_share_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                val error = failure
                if (error != null) {
                    showToast(error)
                } else if (!isFinishing) {
                    launchShare(shared)
                }
            }
        }
    }

    private fun launchShare(files: List<ShareExport.ShareFile>) {
        if (files.isEmpty() || isFinishing || isDestroyed) return
        val uris = files.map { file ->
            Uri.Builder()
                .scheme("content")
                .authority(ShareExport.AUTHORITY)
                .appendPath(file.name)
                .build()
        }
        val clip = ClipData.newUri(contentResolver, files[0].name, uris[0])
        for (index in 1 until uris.size) {
            clip.addItem(ClipData.Item(uris[index]))
        }
        val multiple = files.size > 1
        val send = Intent().apply {
            action = if (multiple) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND
            type = ShareExport.MIME_TYPE
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (multiple) {
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            } else {
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        }
        try {
            val chooser = Intent.createChooser(send, getString(R.string.settings_share_title)).apply {
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(chooser)
        } catch (e: ActivityNotFoundException) {
            showToast(getString(R.string.settings_no_picker))
        }
    }

    private fun confirmExportDiagnostics() {
        if (isFinishing || isDestroyed || busy) return
        showConfirmDialog(
            getString(R.string.settings_diag_export_title),
            getString(R.string.settings_diag_export_warning),
            getString(R.string.settings_export_choose),
        ) {
            launchExport(REQUEST_EXPORT_DIAGNOSTIC)
        }
    }

    private fun confirmExportTraces() {
        if (isFinishing || isDestroyed || busy) return
        showConfirmDialog(
            getString(R.string.settings_trace_export_title),
            getString(R.string.settings_trace_export_warning),
            getString(R.string.settings_export_choose),
        ) {
            checkTracesBeforeExport()
        }
    }

    // Counts traces off the UI thread so an empty export never creates an empty
    // document through SAF.
    private fun checkTracesBeforeExport() {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        executor.execute {
            val count = TraceRecorder(filesDir, header = traceHeader()).also { it.load() }.eventCount()
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (count == 0) {
                    showToast(getString(R.string.settings_trace_export_empty))
                } else {
                    launchExport(REQUEST_EXPORT_TRACES)
                }
            }
        }
    }

    private fun confirmClearDiagnostics() {
        if (isFinishing || isDestroyed || busy) return
        showConfirmDialog(
            getString(R.string.settings_diag_clear_title),
            getString(R.string.settings_diag_clear_message),
            getString(R.string.settings_delete_confirm),
            destructive = true,
        ) {
            clearDiagnostics()
        }
    }

    private fun startDiagnosticExport(uri: Uri) {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        beginOperation()
        executor.execute {
            val message = try {
                val log = DiagnosticLog(filesDir)
                log.load()
                writeExportFile(uri, log.render(diagnosticHeader()))
                getString(R.string.settings_diag_export_success, log.eventCount())
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_EXPORT_FAILED, value = 3)
                getString(R.string.settings_diag_export_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                refreshDiagSummary()
                showToast(message)
            }
        }
    }

    private fun startTraceExport(uri: Uri) {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        beginOperation()
        executor.execute {
            val message = try {
                val header = traceHeader()
                val recorder = TraceRecorder(filesDir, header = header)
                recorder.load()
                val count = recorder.eventCount()
                if (count == 0) {
                    getString(R.string.settings_trace_export_empty)
                } else {
                    writeExportFile(uri, recorder.exportText(header))
                    getString(R.string.settings_trace_export_success, count)
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_EXPORT_FAILED, value = 4)
                getString(R.string.settings_trace_export_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                refreshDiagSummary()
                showToast(message)
            }
        }
    }

    private fun clearDiagnostics() {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        beginOperation()
        executor.execute {
            var failed = false
            try {
                DiagnosticLog(filesDir).clear()
                diagnosticLog?.clear()
                if (diagnosticFile().exists()) {
                    recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 1)
                    failed = true
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 1)
                failed = true
            }
            try {
                TraceRecorder(filesDir).clear()
                if (traceFile().exists()) {
                    recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 2)
                    failed = true
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_CLEAR_FAILED, value = 2)
                failed = true
            }
            // The running IME keeps its own in-memory buffers; tell it to drop them as
            // well so a delayed flush cannot rewrite the deleted files. Sent even after a
            // partial failure to clear whatever the service still holds.
            try {
                sendBroadcast(Intent(TecladoBloodService.ACTION_DIAGNOSTIC_CLEARED).setPackage(packageName))
            } catch (e: RuntimeException) {
                // The keyboard service may not be running; the files are already deleted.
            }
            val message = if (failed) {
                getString(R.string.settings_diag_clear_error)
            } else {
                getString(R.string.settings_diag_clear_success)
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                refreshDiagSummary()
                showToast(message)
            }
        }
    }

    private fun refreshDiagSummary() {
        diagnosticLog?.let { log ->
            // Reload so counts also include events the IME flushed while this screen was open.
            log.load()
            diagSummaryView?.text = getString(
                R.string.settings_diag_summary_diagnostic,
                log.eventCount(),
                log.byteSize(),
            )
        }
        val executor = worker ?: return
        val enabled = preferences.traceRecordingEnabled
        executor.execute {
            val recorder = TraceRecorder(filesDir, header = traceHeader())
            recorder.load()
            val text = getString(
                if (enabled) R.string.settings_diag_summary_traces_on else R.string.settings_diag_summary_traces_off,
                recorder.eventCount(),
                recorder.byteSize(),
            )
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                traceSummaryView?.text = text
            }
        }
    }

    private fun traceSwitchSummary(enabled: Boolean): String =
        getString(
            if (enabled) R.string.settings_trace_switch_summary_on else R.string.settings_trace_switch_summary_off,
        )

    private fun onTraceSwitchChanged(checked: Boolean) {
        if (traceSwitchGuard) return
        if (!checked) {
            applyTraceRecording(false)
            return
        }
        showConfirmDialog(
            getString(R.string.settings_trace_confirm_title),
            getString(R.string.settings_trace_confirm_message),
            getString(R.string.settings_diag_accept),
            onCancel = { setTraceSwitchChecked(false) },
        ) {
            applyTraceRecording(true)
        }
    }

    private fun setTraceSwitchChecked(checked: Boolean) {
        val control = traceSwitch ?: return
        if (control.isChecked == checked) return
        traceSwitchGuard = true
        try {
            control.isChecked = checked
        } finally {
            traceSwitchGuard = false
        }
    }

    // Persists the preference first and then wakes the IME so it flips its live
    // recorder; the broadcast is best effort like ACTION_USER_DATA_CHANGED.
    private fun applyTraceRecording(enabled: Boolean) {
        preferences.traceRecordingEnabled = enabled
        setTraceSwitchChecked(enabled)
        traceSwitchSummaryView?.text = traceSwitchSummary(enabled)
        try {
            sendBroadcast(Intent(TecladoBloodService.ACTION_TRACE_SETTING_CHANGED).setPackage(packageName))
        } catch (e: RuntimeException) {
            // The keyboard service may not be running; the preference is already persisted.
        }
        refreshDiagSummary()
    }

    private fun diagnosticFile(): File =
        File(File(File(filesDir, DiagnosticLog.ROOT_DIR), DiagnosticLog.DIAG_DIR), DiagnosticLog.FILE_NAME)

    private fun traceFile(): File =
        File(File(File(filesDir, TraceRecorder.ROOT_DIR), TraceRecorder.TRACES_DIR), TraceRecorder.FILE_NAME)

    // Settings has no engine handle, so the export header records "unknown" instead
    // of guessing an engine state.
    private fun diagnosticHeader(): DiagnosticHeader {
        val activeId = activePackId()
        val packText = activeId?.let { id ->
            val entry = packEntry(id) ?: return@let null
            val installedVersion = PackStore.state(filesDir, entry).installedVersion ?: entry.version
            "$id $installedVersion"
        } ?: ""
        // Aggregate counters of the active pack's user dictionary; zero when no
        // pack is installed or the lexicon is missing/corrupt.
        val counts = UserLexiconStore.countsFor(filesDir, activeId)
        return DiagnosticHeader(
            versionName = appVersion(),
            versionCode = appVersionCode(),
            androidApi = Build.VERSION.SDK_INT,
            abi = deviceAbi(),
            pack = packText,
            engineStatus = ENGINE_STATUS_UNKNOWN,
            userLexiconWords = counts.total,
            userLexiconLen1to4 = counts.len1to4,
            userLexiconLen5to6 = counts.len5to6,
            userLexiconLen7to8 = counts.len7to8,
            userLexiconLen9plus = counts.len9plus,
        )
    }

    private fun traceHeader(): TraceHeader = TraceHeader(
        versionName = appVersion(),
        versionCode = appVersionCode(),
        androidApi = Build.VERSION.SDK_INT,
        abi = deviceAbi(),
    )

    private fun deviceAbi(): String = Build.SUPPORTED_ABIS.firstOrNull() ?: ""

    private fun appVersionCode(): Int = try {
        packageManager.getPackageInfo(packageName, 0).longVersionCode.toInt()
    } catch (e: Exception) {
        0
    }

    private fun showToast(text: String) {
        try {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        } catch (e: RuntimeException) {
            // No window token during teardown; the operation itself already finished.
        }
    }

    private fun deleteLexiconWord(packId: String, word: String) {
        if (isFinishing || isDestroyed) return
        UserDataManager.deleteLexiconWord(filesDir, packId, word, onDiag = ::diagSink)
        notifyUserDataChanged()
        requestRefresh(true)
    }

    private fun deleteLearningWord(packId: String, word: String) {
        if (isFinishing || isDestroyed) return
        UserDataManager.deleteLearningWord(
            filesDir,
            packId,
            word,
            onDiag = ::diagSink,
            rules = PackRules.forPack(filesDir, packId),
        )
        notifyUserDataChanged()
        requestRefresh(true)
    }

    private fun confirmClearLexicon() {
        if (isFinishing || isDestroyed) return
        if (activePackId() == null) return
        showConfirmDialog(
            getString(R.string.settings_delete_lexicon_title),
            getString(R.string.settings_delete_lexicon_message),
            getString(R.string.settings_delete_confirm),
            destructive = true,
        ) {
            clearActiveLexicon()
        }
    }

    private fun confirmClearLearning() {
        if (isFinishing || isDestroyed) return
        if (activePackId() == null) return
        showConfirmDialog(
            getString(R.string.settings_delete_learning_title),
            getString(R.string.settings_delete_learning_message),
            getString(R.string.settings_delete_confirm),
            destructive = true,
        ) {
            clearActiveLearning()
        }
    }

    private fun confirmExportLexicon() {
        if (isFinishing || isDestroyed || busy) return
        if (activePackId() == null) return
        showConfirmDialog(
            getString(R.string.settings_export_lexicon_title),
            getString(R.string.settings_export_lexicon_warning),
            getString(R.string.settings_export_choose),
        ) {
            launchExport(REQUEST_EXPORT_LEXICON)
        }
    }

    private fun confirmExportLearning() {
        if (isFinishing || isDestroyed || busy) return
        if (activePackId() == null) return
        showConfirmDialog(
            getString(R.string.settings_export_learning_title),
            getString(R.string.settings_export_learning_warning),
            getString(R.string.settings_export_choose),
        ) {
            launchExport(REQUEST_EXPORT_LEARNING)
        }
    }

    private fun launchExport(requestCode: Int) {
        if (isFinishing || isDestroyed || busy) return
        val fileName = when (requestCode) {
            REQUEST_EXPORT_LEXICON -> {
                val packId = activePackId() ?: return
                "bloodboard-$packId-diccionario.txt"
            }
            REQUEST_EXPORT_LEARNING -> {
                val packId = activePackId() ?: return
                "bloodboard-$packId-aprendizaje.tsv"
            }
            REQUEST_EXPORT_DIAGNOSTIC -> "bloodboard-diagnostico.txt"
            REQUEST_EXPORT_TRACES -> "bloodboard-trazas.jsonl"
            else -> return
        }
        try {
            val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/plain"
                putExtra(Intent.EXTRA_TITLE, fileName)
            }
            startActivityForResult(intent, requestCode)
        } catch (e: ActivityNotFoundException) {
            showStatus(getString(R.string.settings_no_picker))
        }
    }

    private fun requestUserDataImport(requestCode: Int) {
        if (isFinishing || isDestroyed || busy) return
        if (activePackId() == null) return
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, requestCode)
        } catch (e: ActivityNotFoundException) {
            showStatus(getString(R.string.settings_no_picker))
        }
    }

    private fun showConfirmDialog(
        title: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String = getString(R.string.settings_delete_cancel),
        onCancel: (() -> Unit)? = null,
        destructive: Boolean = false,
        onPositive: () -> Unit,
    ) {
        confirmDialog?.dismiss()
        var decided = false
        val dialog = Dialog(this)
        val container = dialogPanel()
        container.addView(dialogTitle(title))
        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val dialogWidth = (screenWidth * 0.92f).toInt()
        val body = labelText(message, 14f, tokens.sub, typefaces.body)
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            addView(
                body,
                ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
        }
        body.measure(
            View.MeasureSpec.makeMeasureSpec((dialogWidth - dp(40)).coerceAtLeast(1), View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val messageHeight = minOf(body.measuredHeight, (screenHeight * 0.45f).toInt()).coerceAtLeast(1)
        container.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, messageHeight),
        )
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val negative = dialogActionButton(negativeLabel, tokens.label, tokens.segFill) {
            decided = true
            dialog.dismiss()
            if (!isFinishing && !isDestroyed) onCancel?.invoke()
        }
        val positive = dialogActionButton(
            positiveLabel,
            if (destructive) tokens.dangerText else tokens.ctaText,
            if (destructive) tokens.dangerFill else tokens.ctaFill,
        ) {
            decided = true
            dialog.dismiss()
            if (!isFinishing && !isDestroyed) onPositive()
        }
        buttons.addView(
            negative,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) },
        )
        buttons.addView(positive, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        container.addView(
            buttons,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(16)
            },
        )
        // Back press or outside tap counts as Cancelar so an import cannot leave busy stuck.
        dialog.setOnCancelListener {
            if (decided) return@setOnCancelListener
            decided = true
            if (!isFinishing && !isDestroyed) onCancel?.invoke()
        }
        dialog.setOnDismissListener {
            if (confirmDialog === dialog) confirmDialog = null
        }
        confirmDialog = dialog
        dialog.setContentView(container)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(dialogWidth, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun clearActiveLexicon() {
        val packId = activePackId() ?: return
        UserDataManager.clearLexicon(filesDir, packId, onDiag = ::diagSink)
        notifyUserDataChanged()
        requestRefresh(true)
    }

    private fun clearActiveLearning() {
        val packId = activePackId() ?: return
        UserDataManager.clearLearning(filesDir, packId, onDiag = ::diagSink)
        notifyUserDataChanged()
        requestRefresh(true)
    }

    private fun notifyUserDataChanged() {
        try {
            sendBroadcast(Intent(TecladoBloodService.ACTION_USER_DATA_CHANGED).setPackage(packageName))
        } catch (e: RuntimeException) {
            // The keyboard service may not be running; data is already persisted.
        }
    }

    private fun startExport(uri: Uri, lexicon: Boolean) {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        val packId = activePackId()
        if (packId == null) {
            showStatus(getString(R.string.settings_user_data_no_pack))
            return
        }
        beginOperation()
        executor.execute {
            val message = try {
                if (lexicon) {
                    val words = UserLexiconStore.load(filesDir, packId)
                    writeExportFile(uri, UserDataTransfer.exportLexicon(words))
                    getString(R.string.settings_export_lexicon_success, words.size)
                } else {
                    val now = LearningStore.currentEpochDay()
                    val entries = LearningFileGate.withLock {
                        val blocked = LearningBlocklistStore.load(filesDir, packId).toSet()
                        LearningStore.load(filesDir, packId, now, blocked)
                    }
                    writeExportFile(uri, UserDataTransfer.exportLearning(entries))
                    getString(R.string.settings_export_learning_success, entries.size)
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_EXPORT_FAILED, value = if (lexicon) 1 else 2)
                getString(R.string.settings_export_error, e.message ?: "error")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                updateBusyButtons()
                showStatus(message)
            }
        }
    }

    // Some document providers reject Android's truncate mode ("wt"); plain "w"
    // truncates there too, so fall back only when the mode itself is refused.
    private fun writeExportFile(uri: Uri, text: String) {
        val stream = try {
            contentResolver.openOutputStream(uri, "wt")
        } catch (e: IllegalArgumentException) {
            contentResolver.openOutputStream(uri, "w")
        } catch (e: UnsupportedOperationException) {
            contentResolver.openOutputStream(uri, "w")
        } ?: throw IOException("no se pudo abrir el archivo")
        stream.use { output ->
            output.write(text.toByteArray(Charsets.UTF_8))
            output.flush()
        }
    }

    private fun startUserDataImport(uri: Uri, lexicon: Boolean) {
        if (isFinishing || isDestroyed || busy) return
        val executor = worker ?: return
        if (activePackId() == null) {
            showStatus(getString(R.string.settings_user_data_no_pack))
            return
        }
        beginOperation()
        executor.execute {
            var pending: PendingImport? = null
            var status: String? = null
            try {
                val packId = activePackId()
                if (packId == null) {
                    status = getString(R.string.settings_user_data_no_pack)
                } else {
                    val stream = contentResolver.openInputStream(uri)
                        ?: throw IOException("no se pudo abrir el archivo")
                    val text = stream.use { UserDataTransfer.readBoundedUtf8(it) }
                    val rules = PackRules.forPack(filesDir, packId)
                    if (lexicon) {
                        val current = UserLexiconStore.load(filesDir, packId)
                        val parsed = UserDataTransfer.importLexicon(current, text, rules)
                        val error = parsed.error
                        if (error != null) {
                            recordDiag(DiagEvent.SETTINGS_IMPORT_FAILED, value = 1, detail = 1)
                            status = getString(R.string.settings_import_error, error)
                        } else {
                            pending = PendingImport.Lexicon(packId, parsed, text, rules)
                        }
                    } else {
                        val now = LearningStore.currentEpochDay()
                        val (blocked, current) = LearningFileGate.withLock {
                            val loadedBlocked =
                                LearningBlocklistStore.load(filesDir, packId).toSet()
                            loadedBlocked to LearningStore.load(filesDir, packId, now, loadedBlocked)
                        }
                        val parsed =
                            UserDataTransfer.importLearning(current, text, now, blocked, rules)
                        val error = parsed.error
                        if (error != null) {
                            recordDiag(DiagEvent.SETTINGS_IMPORT_FAILED, value = 2, detail = 1)
                            status = getString(R.string.settings_import_error, error)
                        } else {
                            pending = PendingImport.Learning(packId, parsed)
                        }
                    }
                }
            } catch (e: Exception) {
                recordDiag(DiagEvent.SETTINGS_IMPORT_FAILED, value = if (lexicon) 1 else 2, detail = 2)
                status = getString(R.string.settings_import_error, e.message ?: "error")
            }
            val ready = pending
            val failure = status
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    busy = false
                    updateBusyButtons()
                    return@runOnUiThread
                }
                if (ready == null) {
                    busy = false
                    updateBusyButtons()
                    showStatus(failure ?: getString(R.string.settings_import_error, "error"))
                } else {
                    showImportConfirm(ready)
                }
            }
        }
    }

    private fun showImportConfirm(pending: PendingImport) {
        val title: String
        val message: String
        when (pending) {
            is PendingImport.Lexicon -> {
                val result = pending.result
                title = getString(R.string.settings_import_lexicon_title)
                message = getString(
                    R.string.settings_import_lexicon_message,
                    result.totalRead,
                    result.added,
                    result.existing,
                    result.invalid,
                    result.resultWords,
                )
            }
            is PendingImport.Learning -> {
                val result = pending.result
                title = getString(R.string.settings_import_learning_title)
                message = getString(
                    R.string.settings_import_learning_message,
                    result.added,
                    result.updated,
                    result.resultRows,
                )
            }
        }
        // busy stays true while the dialog is open; cancelling must release it.
        showConfirmDialog(
            title,
            message,
            getString(R.string.settings_import_confirm),
            onCancel = { cancelPendingImport() },
        ) {
            applyImport(pending)
        }
    }

    private fun cancelPendingImport() {
        busy = false
        updateBusyButtons()
        showStatus(getString(R.string.settings_import_cancelled))
    }

    private fun applyImport(pending: PendingImport) {
        if (isFinishing || isDestroyed) {
            busy = false
            updateBusyButtons()
            return
        }
        val executor = worker
        if (executor == null) {
            busy = false
            updateBusyButtons()
            return
        }
        executor.execute {
            var saved = false
            var lexiconSummary: LexiconImportSummary? = null
            val currentPack = activePackId()
            val kind = if (pending is PendingImport.Lexicon) 1 else 2
            val message = when {
                currentPack == null -> getString(R.string.settings_user_data_no_pack)
                currentPack != pending.packId -> getString(R.string.settings_import_pack_changed)
                else -> try {
                    saved = when (pending) {
                        is PendingImport.Lexicon -> {
                            val result = UserDataManager.importLexicon(
                                filesDir = filesDir,
                                packId = currentPack,
                                text = pending.text,
                                rules = pending.rules,
                                onDiag = { event, value, detail ->
                                    recordDiag(event, value, detail)
                                },
                            )
                            lexiconSummary = result
                            result.error == null
                        }
                        is PendingImport.Learning -> {
                            val rows = pending.result.rows
                            LearningFileGate.withLock {
                                val ok = LearningStore.save(filesDir, currentPack, rows)
                                if (ok) LearningFileGate.markExternalChangeLocked()
                                ok
                            }
                        }
                    }
                    if (saved && pending is PendingImport.Lexicon) {
                        // Imported lexicon words are manual: drop c/r rows for words now in
                        // the lexicon and orphan a rows. Failure never undoes the import.
                        if (!LearningPromotionStore.reconcileWithLexicon(
                                filesDir,
                                currentPack,
                                UserLexiconStore.load(filesDir, currentPack),
                                LearningStore.currentEpochDay(),
                            )
                        ) {
                            recordDiag(DiagEvent.USER_DATA_SAVE_FAILED, value = 1, detail = 2)
                        }
                    }
                    if (saved) {
                        when (pending) {
                            is PendingImport.Lexicon -> {
                                val summary = lexiconSummary
                                getString(
                                    R.string.settings_import_lexicon_success,
                                    summary?.added ?: 0,
                                    summary?.existing ?: 0,
                                    summary?.invalid ?: 0,
                                    summary?.pending ?: 0,
                                    summary?.totalRead ?: 0,
                                )
                            }
                            is PendingImport.Learning -> getString(
                                R.string.settings_import_learning_success,
                                pending.result.added,
                                pending.result.updated,
                                pending.result.resultRows,
                            )
                        }
                    } else {
                        recordDiag(DiagEvent.SETTINGS_IMPORT_FAILED, value = kind, detail = 1)
                        val failure = (pending as? PendingImport.Lexicon)?.let { lexiconSummary?.error }
                        getString(
                            R.string.settings_import_error,
                            failure ?: "no se pudo guardar el archivo",
                        )
                    }
                } catch (e: Exception) {
                    recordDiag(DiagEvent.SETTINGS_IMPORT_FAILED, value = kind, detail = 2)
                    getString(R.string.settings_import_error, e.message ?: "error")
                }
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    busy = false
                    updateBusyButtons()
                    return@runOnUiThread
                }
                busy = false
                if (saved) {
                    notifyUserDataChanged()
                    renderScreen(true)
                }
                updateBusyButtons()
                showStatus(message)
            }
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: RuntimeException) {
            showStatus(getString(R.string.settings_no_browser))
        }
    }

    private fun requestImport() {
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, REQUEST_IMPORT)
        } catch (e: ActivityNotFoundException) {
            showStatus(getString(R.string.settings_no_picker))
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = if (resultCode == RESULT_OK) data?.data else null
        when (requestCode) {
            REQUEST_IMPORT -> {
                if (uri == null) {
                    showStatus(getString(R.string.settings_no_file))
                    return
                }
                startImport(uri)
            }
            REQUEST_EXPORT_LEXICON, REQUEST_EXPORT_LEARNING -> {
                if (uri == null) {
                    showStatus(getString(R.string.settings_export_cancelled))
                    return
                }
                startExport(uri, requestCode == REQUEST_EXPORT_LEXICON)
            }
            REQUEST_IMPORT_LEXICON, REQUEST_IMPORT_LEARNING -> {
                if (uri == null) {
                    showStatus(getString(R.string.settings_import_cancelled))
                    return
                }
                startUserDataImport(uri, requestCode == REQUEST_IMPORT_LEXICON)
            }
            REQUEST_EXPORT_DIAGNOSTIC -> {
                if (uri == null) {
                    showToast(getString(R.string.settings_export_cancelled))
                    return
                }
                startDiagnosticExport(uri)
            }
            REQUEST_EXPORT_TRACES -> {
                if (uri == null) {
                    showToast(getString(R.string.settings_export_cancelled))
                    return
                }
                startTraceExport(uri)
            }
        }
    }

    private fun startImport(uri: Uri) {
        val importer = importer ?: return
        if (busy) return
        beginOperation()
        showStatus(getString(R.string.settings_importing))
        worker?.execute {
            var imported: CatalogPack? = null
            val message = try {
                val stream = contentResolver.openInputStream(uri)
                    ?: throw PackImportException("error de E/S: no se pudo abrir el archivo")
                val entry = stream.use { importer.importFromStream(it) }
                imported = entry
                getString(R.string.settings_import_success, entry.id, entry.version)
            } catch (e: Exception) {
                recordDiag(DiagEvent.PACK_IMPORT_FAILED, value = 1)
                getString(R.string.settings_import_error, e.message ?: "importacion fallida")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                val entry = imported
                var saveFailed = false
                if (entry != null) {
                    val installedIds = installedCatalogPacks().map { it.id }
                    val next = PackSelection.afterImport(installedIds, catalogOrder(), selectionState(), entry.id)
                    settings = SettingsPackRows.applySelection(settings, next)
                    saveFailed = !preferences.save(settings)
                }
                renderScreen(true)
                showStatus(if (saveFailed) getString(R.string.settings_save_error) else message)
            }
        }
    }

    private fun showCurrencyDialog() {
        if (isFinishing || isDestroyed || busy || themeSwitching) return
        val dialog = Dialog(this)
        val container = dialogPanel()
        container.addView(dialogTitle(getString(R.string.settings_currency)))
        Currency.entries.forEach { currency ->
            val selected = currency == settings.currency
            val row = labelText(
                currencyLabel(currency),
                15f,
                if (selected) tokens.segSelectedText else tokens.segText,
                typefaces.bodyMedium,
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
                includeFontPadding = false
                minimumHeight = dp(48)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                val fill = if (selected) tokens.segSelectedFill else tokens.segFill
                background = roundedDrawable(fill, fill, tokens.segRadiusDp)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dialog.dismiss()
                    if (currency == settings.currency) return@setOnClickListener
                    // Persisting the preference is enough: the IME listener updates the view live.
                    updateSettings(settings.copy(currency = currency))
                    currencyValueView?.text = currencyLabel(currency)
                }
            }
            container.addView(
                row,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(8) },
            )
        }
        val cancel = dialogActionButton(
            getString(R.string.settings_delete_cancel),
            tokens.label,
            tokens.segFill,
        ) { dialog.dismiss() }
        container.addView(
            cancel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16) },
        )
        dialog.setContentView(container)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    private fun showColorDialog(target: ColorTarget) {
        if (isFinishing || isDestroyed || busy || themeSwitching) return
        colorDialog?.dismiss()
        val theme = settings.theme
        var state = BorderColorState.initial(settings, theme, target)
        val titleRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_dialog_title
            ColorTarget.TEXT -> R.string.settings_text_dialog_title
        }
        val previewDescriptionRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_preview_description
            ColorTarget.TEXT -> R.string.settings_text_preview_description
        }
        val resetLabelRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_reset
            ColorTarget.TEXT -> R.string.settings_text_reset
        }

        val dialog = Dialog(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
            background = roundedDrawable(
                palette.cardBackground,
                palette.cardBorder,
                BloodTheme.RADIUS_WINDOW_DP,
            )
        }
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(
            body,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        body.addView(dialogTitle(getString(titleRes)))

        val preview = BorderPreviewView(this).apply {
            contentDescription = getString(previewDescriptionRes)
        }
        body.addView(
            preview,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(112)),
        )

        val screenWidth = resources.displayMetrics.widthPixels
        val screenHeight = resources.displayMetrics.heightPixels
        val wheelSize = minOf((screenWidth * 0.58f).toInt(), dp(220))
        val wheel = ColorWheelView(this).apply {
            contentDescription = getString(R.string.settings_border_wheel_description)
        }
        body.addView(
            wheel,
            LinearLayout.LayoutParams(wheelSize, wheelSize).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(12)
            },
        )

        val brightnessLabel = labelText("", 14f, palette.textPrimary, typefaces.bodyMedium)
        body.addView(
            brightnessLabel,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        val brightness = SeekBar(this).apply {
            max = ColorWheelMath.MAX_BRIGHTNESS
            contentDescription = getString(R.string.settings_border_brightness_label)
            progressTintList = ColorStateList.valueOf(tokens.segSelectedFill)
            progressBackgroundTintList = ColorStateList.valueOf(tokens.divider)
            thumbTintList = ColorStateList.valueOf(tokens.segSelectedFill)
        }
        body.addView(
            brightness,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )

        val sampleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
        }
        val swatch = View(this)
        sampleRow.addView(
            swatch,
            LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) },
        )
        val hexLabel = labelText("", 16f, palette.textPrimary, typefaces.bodyMedium)
        sampleRow.addView(hexLabel, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(
            sampleRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )

        fun renderSelection() {
            preview.setPalette(theme, state.previewPalette())
            val argb = HexColor.toArgb(state.selectedHex) ?: palette.fieldBorder
            swatch.background = roundedDrawable(argb, palette.fieldBorder, BloodTheme.RADIUS_CHIP_DP)
            hexLabel.text = state.selectedHex
            brightnessLabel.text = getString(
                R.string.settings_border_brightness,
                ColorWheelMath.valueToBrightness(wheel.value),
            )
        }

        fun persistOverride(override: String?) {
            if (override == BorderColorUi.overrideHex(settings, theme, target)) return
            updateSettings(BorderColorUi.withOverride(settings, theme, target, override))
            updateColorRows()
        }

        fun selectFromWheel(hue: Float, saturation: Float) {
            state = state.select(ColorWheelMath.hsvToHex(hue, saturation, wheel.value))
            renderSelection()
        }

        wheel.setColorHex(state.selectedHex)
        brightness.progress = ColorWheelMath.valueToBrightness(wheel.value)
        brightness.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                wheel.value = ColorWheelMath.brightnessToValue(progress)
                selectFromWheel(wheel.getHue(), wheel.getSaturation())
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                if (state.hasPendingChanges) {
                    state = state.commitSelection()
                    persistOverride(state.selectedHex)
                }
                renderSelection()
            }
        })
        wheel.setOnColorChangedListener { hue, saturation ->
            selectFromWheel(hue, saturation)
        }
        wheel.setOnColorSelectedListener { hue, saturation ->
            selectFromWheel(hue, saturation)
            if (state.hasPendingChanges) {
                state = state.commitSelection()
                persistOverride(state.selectedHex)
            }
            renderSelection()
        }

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val reset = actionButton(getString(resetLabelRes), trackBusy = false) {
            state = state.reset()
            wheel.setColorHex(state.selectedHex)
            val hsv = ColorWheelMath.hexToHsv(state.selectedHex)
            wheel.value = hsv?.value ?: 1f
            brightness.progress = ColorWheelMath.valueToBrightness(wheel.value)
            renderSelection()
            persistOverride(null)
        }
        val done = actionButton(getString(R.string.settings_border_done), trackBusy = false) {
            dialog.dismiss()
        }
        buttons.addView(
            reset,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(6) },
        )
        buttons.addView(done, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // Let the scroll body shrink into the remaining height so the fixed button row
        // stays inside the dialog window on short or landscape screens.
        container.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        container.addView(
            buttons,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        dialog.setContentView(
            container,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        dialog.setCanceledOnTouchOutside(true)
        dialog.setOnDismissListener {
            if (colorDialog === dialog) colorDialog = null
            if (!isFinishing && !isDestroyed) {
                // Release, Reset and Done already persisted their state; this catches BACK,
                // outside taps and brightness drags that ended without another write.
                persistOverride(state.overrideOnClose)
            }
        }
        colorDialog = dialog
        renderSelection()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val safeHeight = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val bars = metrics.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars())
            DialogLayout.safeAreaHeight(metrics.bounds.height(), bars.top, bars.bottom)
        } else {
            DialogLayout.legacySafeHeight(screenHeight)
        }
        dialog.window?.setLayout(
            (screenWidth * 0.92f).toInt(),
            DialogLayout.dialogHeight(screenHeight, safeHeight, dp(8)),
        )
    }

    private fun showLicensesDialog() {
        val dialog = Dialog(this)
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(16))
            background = roundedDrawable(
                palette.cardBackground,
                palette.cardBorder,
                BloodTheme.RADIUS_WINDOW_DP,
            )
        }
        container.addView(dialogTitle(getString(R.string.settings_licenses_title)))
        val scroll = ScrollView(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        val text = TextView(this).apply {
            text = licenseText()
            textSize = 12.5f
            typeface = typefaces.body
            setTextColor(palette.licenseText)
            setLineSpacing(0f, 1.2f)
            setPadding(0, 0, 0, dp(12))
        }
        scroll.addView(
            text,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        val screenHeight = resources.displayMetrics.heightPixels
        container.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (screenHeight * 0.55f).toInt()),
        )
        val close = actionButton(getString(R.string.settings_licenses_close), trackBusy = false) {
            dialog.dismiss()
        }
        container.addView(
            close,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        dialog.setContentView(container)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dialog.show()
        val screenWidth = resources.displayMetrics.widthPixels
        dialog.window?.setLayout((screenWidth * 0.92f).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun licenseText(): String = buildString {
        append(getString(R.string.settings_attribution)).append("\n\n")
        append(getString(R.string.settings_licenses_fonts)).append("\n\n")
        append(getString(R.string.settings_licenses_packs)).append("\n\n")
        append("=== OpenMono (OpenMono-OFL.txt) ===\n")
        append(readAssetText("licenses/OpenMono-OFL.txt"))
        append("\n\n=== Anton (anton-OFL.txt) ===\n")
        append(readAssetText("licenses/anton-OFL.txt"))
        append("\n\n=== Tatoeba (Tatoeba-CC-BY-2.0-FR.txt) ===\n")
        append(readAssetText("licenses/Tatoeba-CC-BY-2.0-FR.txt"))
    }

    private fun readAssetText(path: String): String = try {
        assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
    } catch (e: Exception) {
        getString(R.string.settings_licenses_error)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private sealed class PendingImport {
        abstract val packId: String

        data class Lexicon(
            override val packId: String,
            val result: LexiconImportResult,
            val text: String,
            val rules: PackRules?,
        ) : PendingImport()

        data class Learning(
            override val packId: String,
            val result: LearningImportResult,
        ) : PendingImport()
    }

    private companion object {
        const val REQUEST_IMPORT = 4101
        const val REQUEST_EXPORT_LEXICON = 4102
        const val REQUEST_IMPORT_LEXICON = 4103
        const val REQUEST_EXPORT_LEARNING = 4104
        const val REQUEST_IMPORT_LEARNING = 4105
        const val REQUEST_EXPORT_DIAGNOSTIC = 4106
        const val REQUEST_EXPORT_TRACES = 4107
        const val ENGINE_STATUS_UNKNOWN = "unknown"
    }
}
