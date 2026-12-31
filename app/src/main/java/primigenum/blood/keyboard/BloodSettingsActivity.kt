package primigenum.blood.keyboard

import android.app.Activity
import android.app.AlertDialog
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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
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
 * Platform-View settings screen with Blood tokens, persisted keyboard settings, pack
 * catalog, privacy note, SAF import, safe delete and OFL licenses dialog. No AndroidX,
 * Compose, WebView or network permission; the catalog and license texts come from assets.
 */
class BloodSettingsActivity : Activity() {

    private var catalog: Catalog? = null
    private var importer: PackImporter? = null
    private var busy = false
    private var worker: ExecutorService? = null

    private lateinit var preferences: KeyboardPreferences
    private var diagnosticLog: DiagnosticLog? = null
    private var settings = KeyboardSettings()
    private lateinit var palette: SettingsPalette
    private lateinit var typefaces: BloodTypefaces

    private lateinit var content: LinearLayout
    private lateinit var noPackNotice: TextView
    private lateinit var statusView: TextView
    private lateinit var rowsContainer: LinearLayout
    private lateinit var lexiconScopeView: TextView
    private lateinit var lexiconActionsRow: LinearLayout
    private lateinit var lexiconEmptyView: TextView
    private lateinit var lexiconRows: LinearLayout
    private lateinit var lexiconClearButton: Button
    private lateinit var learningScopeView: TextView
    private lateinit var learningStatsView: TextView
    private lateinit var learningShowRow: LinearLayout
    private lateinit var learningActionsRow: LinearLayout
    private lateinit var learningEmptyView: TextView
    private lateinit var learningRows: LinearLayout
    private lateinit var learningClearButton: Button
    // Visibility-only flag for the learning list; intentionally not persisted.
    private var learningShow = false
    private var confirmDialog: AlertDialog? = null
    private var colorDialog: Dialog? = null
    private val operationButtons = ArrayList<Button>()
    private val packOperationButtons = ArrayList<Button>()
    private val wordOperationButtons = ArrayList<Button>()
    private var autocorrectSwitch: Switch? = null
    private var suggestionsSwitch: Switch? = null
    private var languageKeySwitch: Switch? = null
    private var learningShowSwitch: Switch? = null
    private var diagSummaryView: TextView? = null
    private var traceSummaryView: TextView? = null
    private var traceSwitch: Switch? = null
    private var traceSwitchSummaryView: TextView? = null
    private var traceSwitchGuard = false
    private var currencySpinner: Spinner? = null
    private var themeBlood: RadioButton? = null
    private var themeClassic: RadioButton? = null
    private var borderSampleView: View? = null
    private var borderValueView: TextView? = null
    private var borderChooseButton: Button? = null
    private var borderResetButton: Button? = null
    private var textSampleView: View? = null
    private var textValueView: TextView? = null
    private var textChooseButton: Button? = null
    private var textResetButton: Button? = null
    private val keyShapeButtons = ArrayList<RadioButton>()
    private val packActivateButtons = ArrayList<RadioButton>()
    private var themeSwitching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val diag = DiagnosticLog(filesDir)
        diag.load()
        diagnosticLog = diag
        preferences = KeyboardPreferences.open(this)
        settings = preferences.load()
        typefaces = BloodTypefaces(resources)
        palette = SettingsPalettes.forTheme(settings.theme)
        window.statusBarColor = palette.pageBackground
        window.navigationBarColor = palette.pageBackground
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
            showStatus(getString(R.string.settings_catalog_error))
            return
        }
        catalog = loaded
        importer = PackImporter(filesDir, loaded)
        renderRows()
    }

    override fun onResume() {
        super.onResume()
        refreshDiagSummary()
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

    private fun buildLayout() {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(palette.pageBackground)
            isFillViewport = true
            clipToPadding = true
        }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(24))
            setBackgroundColor(palette.pageBackground)
        }
        scroll.addView(
            content,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        // targetSdk 35 draws edge-to-edge; pad the scroll viewport so its content is clipped
        // below the status bar and above the navigation bar instead of sliding underneath.
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            val left: Int
            val top: Int
            val right: Int
            val bottom: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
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
        addHeader()
        addKeyboardCard()
        addAppearanceCard()
        addPacksCard()
        addLexiconCard()
        addLearningCard()
        addDiagnosticCard()
        addCreditsCard()
        setContentView(scroll)
        scroll.requestApplyInsets()
    }

    private fun addHeader() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.app_name)
        }
        row.addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        titleColumn.addView(
            TextView(this).apply {
                text = getString(R.string.app_name).uppercase(Locale.ROOT)
                textSize = 28f
                typeface = typefaces.display
                setTextColor(palette.wordmark)
                letterSpacing = 0.02f
                includeFontPadding = false
            },
        )
        titleColumn.addView(
            bodyText(getString(R.string.settings_version, appVersion()), 13f, palette.textSecondary).apply {
                setPadding(0, dp(4), 0, dp(4))
            },
        )
        val themeLabel = if (settings.theme == KeyboardTheme.BLOOD) {
            R.string.settings_theme_blood
        } else {
            R.string.settings_theme_classic
        }
        titleColumn.addView(
            sealView(getString(themeLabel)),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        row.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        header.addView(
            actionButton(getString(R.string.settings_share), trackBusy = true) { confirmShare() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        content.addView(
            header,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(16)
            },
        )
    }

    private fun addKeyboardCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_keyboard)))

        val autocorrect = makeSwitch(settings.autocorrect) { checked ->
            updateSettings(settings.copy(autocorrect = checked))
        }
        autocorrectSwitch = autocorrect
        card.addView(
            switchRow(
                getString(R.string.settings_autocorrect),
                getString(R.string.settings_autocorrect_summary),
                autocorrect,
            ),
        )
        addDivider(card)

        val suggestions = makeSwitch(settings.suggestions) { checked ->
            updateSettings(settings.copy(suggestions = checked))
        }
        suggestionsSwitch = suggestions
        card.addView(
            switchRow(
                getString(R.string.settings_suggestions),
                getString(R.string.settings_suggestions_summary),
                suggestions,
            ),
        )
        addDivider(card)

        val languageKey = makeSwitch(settings.languageKey) { checked ->
            updateSettings(settings.copy(languageKey = checked))
        }
        languageKeySwitch = languageKey
        card.addView(
            switchRow(
                getString(R.string.settings_language_key),
                getString(R.string.settings_language_key_summary),
                languageKey,
            ),
        )
        addDivider(card)

        card.addView(labelText(getString(R.string.settings_currency), 15f, palette.textPrimary, typefaces.bodyMedium))
        val spinner = Spinner(this).apply {
            background = roundedDrawable(palette.fieldBackground, palette.fieldBorder, palette.fieldRadiusDp)
            minimumHeight = dp(48)
            adapter = currencyAdapter()
            setSelection(settings.currency.ordinal, false)
            contentDescription = getString(R.string.settings_currency)
        }
        spinner.setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                val currency = Currency.entries.getOrNull(position) ?: return
                if (currency == settings.currency) return
                // Persisting the preference is enough: the IME listener updates the view live.
                updateSettings(settings.copy(currency = currency))
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        })
        card.addView(
            spinner,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        card.addView(bodyText(getString(R.string.settings_currency_summary), 13f, palette.textSecondary))
        currencySpinner = spinner
        content.addView(card, cardLayoutParams())
    }

    private fun addAppearanceCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_appearance)))

        card.addView(labelText(getString(R.string.settings_theme), 15f, palette.textPrimary, typefaces.bodyMedium))
        val themeGroup = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val blood = radioButton(getString(R.string.settings_theme_blood), settings.theme == KeyboardTheme.BLOOD)
        val classic = radioButton(getString(R.string.settings_theme_classic), settings.theme == KeyboardTheme.CLASSIC)
        themeGroup.addView(blood)
        themeGroup.addView(classic)
        card.addView(
            themeGroup,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        card.addView(bodyText(getString(R.string.settings_theme_summary), 13f, palette.textSecondary))
        themeBlood = blood
        themeClassic = classic
        themeGroup.setOnCheckedChangeListener { _, checkedId ->
            if (themeSwitching) return@setOnCheckedChangeListener
            val theme = when (checkedId) {
                blood.id -> KeyboardTheme.BLOOD
                classic.id -> KeyboardTheme.CLASSIC
                else -> return@setOnCheckedChangeListener
            }
            if (theme == settings.theme) return@setOnCheckedChangeListener
            updateSettings(settings.copy(theme = theme), recreateAfter = true)
        }
        addDivider(card)

        val activeThemeName = getString(
            if (settings.theme == KeyboardTheme.BLOOD) {
                R.string.settings_theme_blood
            } else {
                R.string.settings_theme_classic
            },
        )
        card.addView(
            labelText(
                getString(R.string.settings_border_customize, activeThemeName),
                15f,
                palette.textPrimary,
                typefaces.bodyMedium,
            ),
        )
        addAppearanceColorRow(card, ColorTarget.ACCENT)
        addDivider(card)
        addAppearanceColorRow(card, ColorTarget.TEXT)
        updateColorRows()
        addDivider(card)

        card.addView(
            labelText(
                getString(R.string.settings_key_shape),
                15f,
                palette.textPrimary,
                typefaces.bodyMedium,
            ),
        )
        val shapeGroup = RadioGroup(this).apply { orientation = LinearLayout.VERTICAL }
        val drop = radioButton(
            getString(R.string.settings_key_shape_drop),
            settings.keyShape == KeyShape.DROP,
        )
        val square = radioButton(
            getString(R.string.settings_key_shape_square),
            settings.keyShape == KeyShape.SQUARE,
        )
        val round = radioButton(
            getString(R.string.settings_key_shape_round),
            settings.keyShape == KeyShape.ROUND,
        )
        shapeGroup.addView(drop)
        shapeGroup.addView(square)
        shapeGroup.addView(round)
        card.addView(
            shapeGroup,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        card.addView(
            bodyText(getString(R.string.settings_key_shape_summary), 13f, palette.textSecondary),
        )
        keyShapeButtons.clear()
        keyShapeButtons.add(drop)
        keyShapeButtons.add(square)
        keyShapeButtons.add(round)
        shapeGroup.setOnCheckedChangeListener { _, checkedId ->
            val shape = when (checkedId) {
                drop.id -> KeyShape.DROP
                square.id -> KeyShape.SQUARE
                round.id -> KeyShape.ROUND
                else -> return@setOnCheckedChangeListener
            }
            if (shape == settings.keyShape) return@setOnCheckedChangeListener
            // Persisting the preference is enough: the IME listener updates the view live.
            updateSettings(settings.copy(keyShape = shape))
        }
        content.addView(card, cardLayoutParams())
    }

    private fun addAppearanceColorRow(card: LinearLayout, target: ColorTarget) {
        val labelRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_color
            ColorTarget.TEXT -> R.string.settings_text_color
        }
        val summaryRes = when (target) {
            ColorTarget.ACCENT -> R.string.settings_border_color_summary
            ColorTarget.TEXT -> R.string.settings_text_color_summary
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
        }
        val sample = View(this).apply {
            contentDescription = getString(labelRes)
        }
        row.addView(
            sample,
            LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) },
        )
        val valueColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), dp(8), dp(4))
        }
        valueColumn.addView(
            labelText(getString(labelRes), 14f, palette.textSecondary, typefaces.body),
        )
        val value = labelText("", 15f, palette.textPrimary, typefaces.bodyMedium)
        valueColumn.addView(value)
        row.addView(valueColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val choose = actionButton(getString(R.string.settings_border_color_choose), trackBusy = true) {
            showColorDialog(target)
        }
        buttons.addView(
            choose,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val reset = actionButton(getString(R.string.settings_border_reset), trackBusy = true) {
            resetColor(target)
        }
        buttons.addView(
            reset,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(4) },
        )
        row.addView(
            buttons,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        card.addView(
            row,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        card.addView(bodyText(getString(summaryRes), 13f, palette.textSecondary))
        when (target) {
            ColorTarget.ACCENT -> {
                borderSampleView = sample
                borderValueView = value
                borderChooseButton = choose
                borderResetButton = reset
            }
            ColorTarget.TEXT -> {
                textSampleView = sample
                textValueView = value
                textChooseButton = choose
                textResetButton = reset
            }
        }
    }

    private fun updateColorRows() {
        val theme = settings.theme
        val base = KeyboardPalettes.forTheme(theme)
        val defaultLabel = getString(R.string.settings_border_color_default)
        val accentOverride = BorderColorUi.overrideHex(settings, theme, ColorTarget.ACCENT)
        val accentColor = HexColor.toArgb(accentOverride) ?: base.keyBorder
        borderSampleView?.background = roundedDrawable(accentColor, palette.fieldBorder, BloodTheme.RADIUS_CHIP_DP)
        borderValueView?.text = BorderColorUi.rowLabel(
            settings,
            theme,
            ColorTarget.ACCENT,
            defaultLabel,
        )
        borderResetButton?.visibility = if (accentOverride == null) View.GONE else View.VISIBLE
        val textOverride = BorderColorUi.overrideHex(settings, theme, ColorTarget.TEXT)
        val textColor = HexColor.toArgb(textOverride) ?: base.keyText
        textSampleView?.background = roundedDrawable(textColor, palette.fieldBorder, BloodTheme.RADIUS_CHIP_DP)
        textValueView?.text = BorderColorUi.rowLabel(
            settings,
            theme,
            ColorTarget.TEXT,
            defaultLabel,
        )
        textResetButton?.visibility = if (textOverride == null) View.GONE else View.VISIBLE
    }

    private fun resetColor(target: ColorTarget) {
        val theme = settings.theme
        if (BorderColorUi.overrideHex(settings, theme, target) == null) return
        updateSettings(BorderColorUi.withOverride(settings, theme, target, null))
        updateColorRows()
    }

    private fun addPacksCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_packs)))
        card.addView(bodyText(getString(R.string.settings_privacy), 14f, palette.textPrimary))
        noPackNotice = bodyText(getString(R.string.settings_no_pack), 14f, palette.notice).apply {
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(noPackNotice)
        statusView = TextView(this).apply {
            textSize = 14f
            typeface = typefaces.bodyMedium
            setTextColor(palette.status)
            setPadding(0, dp(6), 0, dp(6))
        }
        card.addView(statusView)
        rowsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(
            rowsContainer,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
        )
        content.addView(card, cardLayoutParams())
    }

    private fun addLexiconCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_lexicon)))
        card.addView(bodyText(getString(R.string.settings_lexicon_summary), 14f, palette.textPrimary))
        lexiconScopeView = bodyText(getString(R.string.settings_user_data_no_pack), 14f, palette.textSecondary).apply {
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(lexiconScopeView)
        lexiconActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        lexiconActionsRow.addView(weightedActionButton(getString(R.string.settings_export)) { confirmExportLexicon() })
        lexiconActionsRow.addView(
            weightedActionButton(getString(R.string.settings_import_data)) {
                requestUserDataImport(REQUEST_IMPORT_LEXICON)
            },
        )
        card.addView(
            lexiconActionsRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        lexiconEmptyView = bodyText(getString(R.string.settings_lexicon_empty), 14f, palette.notice).apply {
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        card.addView(lexiconEmptyView)
        lexiconRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        card.addView(
            lexiconRows,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        lexiconClearButton = actionButton(getString(R.string.settings_delete_all), trackBusy = true) {
            confirmClearLexicon()
        }.apply { visibility = View.GONE }
        card.addView(
            lexiconClearButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        content.addView(card, cardLayoutParams())
    }

    private fun addLearningCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_learning)))
        card.addView(bodyText(getString(R.string.settings_learning_summary), 14f, palette.textPrimary))
        val learningControl = makeSwitch(preferences.learningEnabled) { checked ->
            preferences.learningEnabled = checked
        }
        card.addView(
            switchRow(
                getString(R.string.settings_learning_enabled),
                getString(R.string.settings_learning_enabled_summary),
                learningControl,
            ),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        learningScopeView = bodyText(getString(R.string.settings_user_data_no_pack), 14f, palette.textSecondary).apply {
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(learningScopeView)
        learningStatsView = bodyText("", 13f, palette.textSecondary).apply {
            setPadding(0, dp(6), 0, 0)
            visibility = View.GONE
        }
        card.addView(learningStatsView)
        val showSwitch = makeSwitch(false) { checked ->
            learningShow = checked
            renderUserDataCards()
        }
        learningShowSwitch = showSwitch
        learningShowRow = switchRow(
            getString(R.string.settings_learning_show),
            getString(R.string.settings_learning_show_summary),
            showSwitch,
        ).apply { visibility = View.GONE }
        card.addView(learningShowRow)
        learningActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        learningActionsRow.addView(weightedActionButton(getString(R.string.settings_export)) { confirmExportLearning() })
        learningActionsRow.addView(
            weightedActionButton(getString(R.string.settings_import_data)) {
                requestUserDataImport(REQUEST_IMPORT_LEARNING)
            },
        )
        card.addView(
            learningActionsRow,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        learningEmptyView = bodyText(getString(R.string.settings_learning_empty), 14f, palette.notice).apply {
            setPadding(0, dp(8), 0, 0)
            visibility = View.GONE
        }
        card.addView(learningEmptyView)
        learningRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        card.addView(
            learningRows,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        learningClearButton = actionButton(getString(R.string.settings_delete_all), trackBusy = true) {
            confirmClearLearning()
        }.apply { visibility = View.GONE }
        card.addView(
            learningClearButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        content.addView(card, cardLayoutParams())
    }

    private fun addDiagnosticCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_diagnostics)))
        card.addView(bodyText(getString(R.string.settings_diag_intro), 14f, palette.textPrimary))
        diagSummaryView = bodyText("", 13f, palette.textSecondary).apply {
            setPadding(0, dp(8), 0, 0)
        }
        card.addView(diagSummaryView)
        traceSummaryView = bodyText("", 13f, palette.textSecondary).apply {
            setPadding(0, dp(2), 0, 0)
        }
        card.addView(traceSummaryView)
        card.addView(
            actionButton(getString(R.string.settings_diag_export), trackBusy = true) { confirmExportDiagnostics() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        card.addView(
            actionButton(getString(R.string.settings_trace_export), trackBusy = true) { confirmExportTraces() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        card.addView(
            actionButton(getString(R.string.settings_diag_clear), trackBusy = true) { confirmClearDiagnostics() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        val traceControl = makeSwitch(preferences.traceRecordingEnabled) { checked ->
            onTraceSwitchChanged(checked)
        }
        traceSwitch = traceControl
        card.addView(
            traceSwitchRow(traceControl, preferences.traceRecordingEnabled),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            },
        )
        content.addView(card, cardLayoutParams())
    }

    // Mirrors switchRow but keeps the summary view so the trace switch can show the
    // on/off state next to the plaintext warning.
    private fun traceSwitchRow(control: Switch, enabled: Boolean): LinearLayout {
        val label = getString(R.string.settings_trace_switch)
        val summary = bodyText(traceSwitchSummary(enabled), 13f, palette.textSecondary)
        traceSwitchSummaryView = summary
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
            val texts = LinearLayout(this@BloodSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(12), 0)
            }
            texts.addView(labelText(label, 15f, palette.textPrimary, typefaces.bodyMedium))
            texts.addView(summary)
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            control.contentDescription = label
            addView(control)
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

    private fun diagnosticFile(): File =
        File(File(File(filesDir, DiagnosticLog.ROOT_DIR), DiagnosticLog.DIAG_DIR), DiagnosticLog.FILE_NAME)

    private fun traceFile(): File =
        File(File(File(filesDir, TraceRecorder.ROOT_DIR), TraceRecorder.TRACES_DIR), TraceRecorder.FILE_NAME)

    // Settings has no engine handle, so the export header records "unknown" instead
    // of guessing an engine state.
    private fun diagnosticHeader(): DiagnosticHeader {
        val installed = catalog?.let { PackStore.findInstalled(filesDir, it, settings.activePack) }
        // Aggregate counters of the active pack's user dictionary; zero when no
        // pack is installed or the lexicon is missing/corrupt.
        val counts = UserLexiconStore.countsFor(filesDir, installed?.id)
        return DiagnosticHeader(
            versionName = appVersion(),
            versionCode = appVersionCode(),
            androidApi = Build.VERSION.SDK_INT,
            abi = deviceAbi(),
            pack = if (installed != null) "${installed.id} ${installed.version}" else "",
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

    private fun addCreditsCard() {
        val card = card()
        card.addView(sectionTitle(getString(R.string.settings_section_credits)))
        card.addView(bodyText(getString(R.string.settings_attribution), 14f, palette.textSecondary))
        val licenses = actionButton(getString(R.string.settings_licenses), trackBusy = false) {
            showLicensesDialog()
        }
        card.addView(
            licenses,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            },
        )
        content.addView(card, cardLayoutParams())
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedDrawable(palette.cardBackground, palette.cardBorder, palette.cardRadiusDp)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun cardLayoutParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(16)
        }

    private fun addDivider(parent: LinearLayout) {
        parent.addView(
            View(this).apply { setBackgroundColor(palette.divider) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            },
        )
    }

    private fun sectionTitle(text: String): TextView = TextView(this).apply {
        this.text = text.uppercase(Locale.ROOT)
        textSize = 19f
        typeface = typefaces.condensed
        letterSpacing = 0.04f
        setTextColor(palette.sectionTitle)
        setPadding(0, 0, 0, dp(10))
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

    private fun makeSwitch(checked: Boolean, onChange: (Boolean) -> Unit): BloodSwitch =
        BloodSwitch(this).apply {
            isChecked = checked
            checkedTrackColor = palette.switchTrackOn
            uncheckedTrackColor = palette.switchTrackOff
            thumbColor = palette.switchThumb
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }

    private fun radioButton(label: String, checked: Boolean): RadioButton =
        RadioButton(this).apply {
            id = View.generateViewId()
            text = label
            textSize = 15f
            typeface = typefaces.bodyMedium
            setTextColor(palette.textPrimary)
            buttonTintList = stateColorList(palette.radioChecked, palette.radioUnchecked)
            isChecked = checked
            setPadding(0, 0, dp(16), 0)
        }

    private fun switchRow(label: String, summary: String, control: Switch): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(0, dp(4), 0, dp(4))
            val texts = LinearLayout(this@BloodSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, dp(12), 0)
            }
            texts.addView(labelText(label, 15f, palette.textPrimary, typefaces.bodyMedium))
            texts.addView(bodyText(summary, 13f, palette.textSecondary))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            control.contentDescription = label
            addView(control)
        }

    // Platform Spinner rows ignore the Activity theme, so both item views are built here
    // with palette colors to stay legible on the selected field and in the dropdown popup.
    private fun currencyAdapter(): ArrayAdapter<String> {
        val labels = Currency.entries.map { currency ->
            getString(
                when (currency) {
                    Currency.EUR -> R.string.settings_currency_eur
                    Currency.USD -> R.string.settings_currency_usd
                    Currency.GBP -> R.string.settings_currency_gbp
                    Currency.JPY -> R.string.settings_currency_jpy
                },
            )
        }
        return object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                spinnerItemView(labels[position], selected = true)

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View =
                spinnerItemView(labels[position], selected = false)
        }.apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
    }

    private fun spinnerItemView(label: String, selected: Boolean): TextView =
        labelText(label, 15f, palette.textPrimary, typefaces.bodyMedium).apply {
            gravity = Gravity.CENTER_VERTICAL
            includeFontPadding = false
            minimumHeight = dp(48)
            if (selected) {
                setPadding(dp(12), 0, dp(12), 0)
                setCompoundDrawablesRelativeWithIntrinsicBounds(
                    0,
                    0,
                    android.R.drawable.arrow_down_float,
                    0,
                )
                compoundDrawableTintList = ColorStateList.valueOf(palette.textSecondary)
            } else {
                background = ColorDrawable(palette.cardBackground)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
        }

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
        if (trackBusy) operationButtons.add(this)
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

    private fun stateColorList(checkedColor: Int, uncheckedColor: Int): ColorStateList = ColorStateList(
        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
        intArrayOf(checkedColor, uncheckedColor),
    )

    private fun roundedDrawable(fill: Int, stroke: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fill)
            if (stroke != fill) setStroke(dp(1), stroke)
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

    private fun renderRows() {
        val catalog = catalog ?: return
        rowsContainer.removeAllViews()
        // Only pack buttons are rebuilt here; static user-data buttons stay registered.
        for (button in packOperationButtons) operationButtons.remove(button)
        packOperationButtons.clear()
        packActivateButtons.clear()
        val activeId = PackStore.findInstalled(filesDir, catalog, settings.activePack)?.id
        var anyNotInstalled = false
        catalog.packs.forEachIndexed { index, entry ->
            val state = PackStore.state(filesDir, entry)
            if (state.status == PackInstallStatus.NOT_INSTALLED) anyNotInstalled = true
            if (index > 0) {
                rowsContainer.addView(
                    View(this).apply { setBackgroundColor(palette.divider) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(12)
                        bottomMargin = dp(12)
                    },
                )
            }
            val stateLabel = when (state.status) {
                PackInstallStatus.NOT_INSTALLED -> getString(R.string.settings_not_installed)
                PackInstallStatus.INSTALLED -> getString(
                    R.string.settings_installed,
                    state.installedVersion ?: entry.version,
                )
                PackInstallStatus.UPDATE_AVAILABLE -> getString(
                    R.string.settings_update_available,
                    state.installedVersion ?: "?",
                    entry.version,
                )
            }
            val badgeLabel = when (state.status) {
                PackInstallStatus.NOT_INSTALLED -> getString(R.string.settings_badge_not_installed)
                PackInstallStatus.INSTALLED -> getString(R.string.settings_badge_installed)
                PackInstallStatus.UPDATE_AVAILABLE -> getString(R.string.settings_badge_update)
            }
            val info = buildString {
                append(entry.name).append(" (").append(entry.id).append(")\n")
                append(getString(R.string.settings_version, entry.version)).append('\n')
                append("Tamaño: ").append(entry.size).append(" B\n")
                append("Licencia: ").append(entry.license).append('\n')
                append("Origen: ").append(entry.source).append('\n')
                append("Atribución: ").append(entry.attribution).append('\n')
                append("Estado: ").append(stateLabel)
            }
            val titleRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                labelText(entry.name, 16f, palette.textPrimary, typefaces.bodyMedium),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            titleRow.addView(sealView(badgeLabel))
            rowsContainer.addView(
                titleRow,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            val field = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedDrawable(palette.fieldBackground, palette.fieldBorder, palette.fieldRadiusDp)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            field.addView(
                bodyText(info, 14f, palette.textPrimary),
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            rowsContainer.addView(
                field,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                    bottomMargin = dp(8)
                },
            )

            if (state.status != PackInstallStatus.NOT_INSTALLED) {
                val active = RadioButton(this).apply {
                    id = View.generateViewId()
                    text = getString(R.string.settings_pack_activate)
                    textSize = 14f
                    typeface = typefaces.bodyMedium
                    setTextColor(palette.textPrimary)
                    buttonTintList = stateColorList(palette.radioChecked, palette.radioUnchecked)
                    isChecked = activeId == entry.id
                    setPadding(0, 0, dp(12), 0)
                    setOnClickListener {
                        if (activeId == entry.id && settings.activePack == entry.id) {
                            isChecked = true
                        } else {
                            rowsContainer.post { activatePack(entry) }
                        }
                    }
                }
                packActivateButtons.add(active)
                rowsContainer.addView(
                    active,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            }

            val webRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            webRow.addView(operationButton(getString(R.string.settings_open_web)) { openUrl(entry.url) })
            webRow.addView(operationButton(getString(R.string.settings_open_page)) { openUrl(entry.page) })
            rowsContainer.addView(webRow)

            val packRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            packRow.addView(operationButton(getString(R.string.settings_import)) { requestImport() })
            if (state.status != PackInstallStatus.NOT_INSTALLED) {
                packRow.addView(operationButton(getString(R.string.settings_delete)) { deletePack(entry) })
            }
            rowsContainer.addView(packRow)
        }
        noPackNotice.visibility = if (anyNotInstalled) View.VISIBLE else View.GONE
        updateBusyButtons()
        renderUserDataCards()
    }

    private fun activePackId(): String? {
        val catalog = catalog ?: return null
        return PackStore.findInstalled(filesDir, catalog, settings.activePack)?.id
    }

    private fun activePackName(packId: String): String =
        catalog?.packs?.firstOrNull { it.id == packId }?.name ?: packId

    private fun renderUserDataCards() {
        // Per-word delete buttons are recreated below; drop the previous set from the
        // busy list so it cannot grow or keep stale references.
        for (button in wordOperationButtons) operationButtons.remove(button)
        wordOperationButtons.clear()
        val packId = activePackId()
        if (packId == null) {
            val notice = getString(R.string.settings_user_data_no_pack)
            lexiconScopeView.text = notice
            learningScopeView.text = notice
            lexiconActionsRow.visibility = View.GONE
            lexiconEmptyView.visibility = View.GONE
            lexiconRows.removeAllViews()
            lexiconClearButton.visibility = View.GONE
            learningStatsView.visibility = View.GONE
            learningShowRow.visibility = View.GONE
            learningActionsRow.visibility = View.GONE
            learningEmptyView.visibility = View.GONE
            learningRows.removeAllViews()
            learningRows.visibility = View.GONE
            learningClearButton.visibility = View.GONE
            return
        }
        val scope = getString(R.string.settings_user_data_pack, activePackName(packId), packId)
        lexiconScopeView.text = scope
        learningScopeView.text = scope
        val snapshot = UserDataManager.load(filesDir, packId, onDiag = ::diagSink)
        lexiconActionsRow.visibility = View.VISIBLE
        renderWordRows(lexiconRows, snapshot.lexicon) { word -> deleteLexiconWord(packId, word) }
        lexiconEmptyView.visibility = if (snapshot.lexicon.isEmpty()) View.VISIBLE else View.GONE
        lexiconClearButton.visibility = if (snapshot.lexicon.isEmpty()) View.GONE else View.VISIBLE
        learningStatsView.visibility = View.VISIBLE
        learningStatsView.text = getString(
            R.string.settings_learning_stats,
            snapshot.learningWords.size,
            snapshot.learningRows,
            LearningStore.MAX_ROWS,
        )
        learningShowRow.visibility = View.VISIBLE
        learningActionsRow.visibility = View.VISIBLE
        if (learningShow) {
            renderWordRows(learningRows, snapshot.learningWords) { word -> deleteLearningWord(packId, word) }
            learningRows.visibility = View.VISIBLE
            learningEmptyView.visibility = if (snapshot.learningWords.isEmpty()) View.VISIBLE else View.GONE
        } else {
            learningRows.removeAllViews()
            learningRows.visibility = View.GONE
            learningEmptyView.visibility = View.GONE
        }
        learningClearButton.visibility = if (snapshot.learningRows > 0) View.VISIBLE else View.GONE
        updateBusyButtons()
    }

    private fun renderWordRows(
        container: LinearLayout,
        words: List<String>,
        onDelete: (String) -> Unit,
    ) {
        container.removeAllViews()
        for (word in words) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(44)
            }
            row.addView(
                labelText(word, 15f, palette.textPrimary, typefaces.body),
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
            val delete = actionButton(getString(R.string.settings_delete_word), trackBusy = true) {
                onDelete(word)
            }
            wordOperationButtons.add(delete)
            row.addView(
                delete,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
            container.addView(
                row,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    private fun deleteLexiconWord(packId: String, word: String) {
        if (isFinishing || isDestroyed) return
        UserDataManager.deleteLexiconWord(filesDir, packId, word, onDiag = ::diagSink)
        notifyUserDataChanged()
        renderUserDataCards()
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
        renderUserDataCards()
    }

    private fun confirmClearLexicon() {
        if (isFinishing || isDestroyed) return
        if (activePackId() == null) return
        showConfirmDialog(
            getString(R.string.settings_delete_lexicon_title),
            getString(R.string.settings_delete_lexicon_message),
            getString(R.string.settings_delete_confirm),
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
        onPositive: () -> Unit,
    ) {
        confirmDialog?.dismiss()
        var decided = false
        val dialog = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(positiveLabel) { _, _ ->
                decided = true
                if (!isFinishing && !isDestroyed) onPositive()
            }
            .setNegativeButton(negativeLabel) { _, _ ->
                decided = true
                if (!isFinishing && !isDestroyed) onCancel?.invoke()
            }
            .create()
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
        dialog.show()
    }

    private fun clearActiveLexicon() {
        val packId = activePackId() ?: return
        UserDataManager.clearLexicon(filesDir, packId, onDiag = ::diagSink)
        notifyUserDataChanged()
        renderUserDataCards()
    }

    private fun clearActiveLearning() {
        val packId = activePackId() ?: return
        UserDataManager.clearLearning(filesDir, packId, onDiag = ::diagSink)
        notifyUserDataChanged()
        renderUserDataCards()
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
                    renderUserDataCards()
                }
                updateBusyButtons()
                showStatus(message)
            }
        }
    }

    private fun weightedActionButton(label: String, onClick: () -> Unit): Button {
        val button = actionButton(label, trackBusy = true, onClick = onClick)
        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        }
        return button
    }

    private fun operationButton(label: String, onClick: () -> Unit): Button {
        val button = weightedActionButton(label, onClick)
        packOperationButtons.add(button)
        return button
    }

    private fun updateBusyButtons() {
        for (button in operationButtons) {
            button.isEnabled = !busy
            button.alpha = if (busy) 0.45f else 1f
        }
        val controlsEnabled = !busy && !themeSwitching
        autocorrectSwitch?.isEnabled = controlsEnabled
        suggestionsSwitch?.isEnabled = controlsEnabled
        languageKeySwitch?.isEnabled = controlsEnabled
        learningShowSwitch?.isEnabled = controlsEnabled
        traceSwitch?.isEnabled = controlsEnabled
        currencySpinner?.isEnabled = controlsEnabled
        themeBlood?.isEnabled = controlsEnabled
        themeClassic?.isEnabled = controlsEnabled
        for (button in keyShapeButtons) button.isEnabled = controlsEnabled
        for (button in packActivateButtons) button.isEnabled = controlsEnabled
        borderChooseButton?.isEnabled = controlsEnabled
        borderResetButton?.isEnabled = controlsEnabled
        textChooseButton?.isEnabled = controlsEnabled
        textResetButton?.isEnabled = controlsEnabled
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
            val message = try {
                val stream = contentResolver.openInputStream(uri)
                    ?: throw PackImportException("error de E/S: no se pudo abrir el archivo")
                val entry = stream.use { importer.importFromStream(it) }
                getString(R.string.settings_import_success, entry.id, entry.version)
            } catch (e: Exception) {
                recordDiag(DiagEvent.PACK_IMPORT_FAILED, value = 1)
                getString(R.string.settings_import_error, e.message ?: "importacion fallida")
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                busy = false
                renderRows()
                showStatus(message)
            }
        }
    }

    private fun activatePack(entry: CatalogPack) {
        if (isFinishing || isDestroyed || busy) return
        if (settings.activePack == entry.id) {
            renderRows()
            return
        }
        settings = settings.copy(activePack = entry.id)
        val saved = preferences.save(settings)
        renderRows()
        showStatus(
            if (saved) {
                getString(R.string.settings_pack_activated, entry.name)
            } else {
                getString(R.string.settings_save_error)
            },
        )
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
                var saveFailed = false
                if (deleted && settings.activePack == entry.id) {
                    settings = settings.copy(activePack = null)
                    saveFailed = !preferences.save(settings)
                }
                renderRows()
                showStatus(if (saveFailed) getString(R.string.settings_save_error) else message)
            }
        }
    }

    private fun beginOperation() {
        busy = true
        updateBusyButtons()
    }

    private fun showStatus(text: String) {
        statusView.text = text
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
        body.addView(sectionTitle(getString(titleRes)))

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
        container.addView(sectionTitle(getString(R.string.settings_licenses_title)))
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
