package primigenum.blood.keyboard

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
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
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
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
    private var settings = KeyboardSettings()
    private lateinit var palette: SettingsPalette
    private lateinit var typefaces: BloodTypefaces

    private lateinit var content: LinearLayout
    private lateinit var noPackNotice: TextView
    private lateinit var statusView: TextView
    private lateinit var rowsContainer: LinearLayout
    private val operationButtons = ArrayList<Button>()
    private var autocorrectSwitch: Switch? = null
    private var suggestionsSwitch: Switch? = null
    private var languageKeySwitch: Switch? = null
    private var themeBlood: RadioButton? = null
    private var themeClassic: RadioButton? = null
    private val keyShapeButtons = ArrayList<RadioButton>()
    private val packActivateButtons = ArrayList<RadioButton>()
    private var themeSwitching = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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

    override fun onDestroy() {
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
        addPacksCard()
        addCreditsCard()
        setContentView(scroll)
        scroll.requestApplyInsets()
    }

    private fun addHeader() {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val logo = ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher_foreground)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = getString(R.string.app_name)
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(96), dp(96)))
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
        header.addView(titleColumn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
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

        card.addView(labelText(getString(R.string.settings_theme), 15f, palette.textPrimary, typefaces.bodyMedium))
        val group = RadioGroup(this).apply { orientation = LinearLayout.HORIZONTAL }
        val blood = radioButton(getString(R.string.settings_theme_blood), settings.theme == KeyboardTheme.BLOOD)
        val classic = radioButton(getString(R.string.settings_theme_classic), settings.theme == KeyboardTheme.CLASSIC)
        group.addView(blood)
        group.addView(classic)
        card.addView(
            group,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            },
        )
        card.addView(bodyText(getString(R.string.settings_theme_summary), 13f, palette.textSecondary))
        themeBlood = blood
        themeClassic = classic
        group.setOnCheckedChangeListener { _, checkedId ->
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
            autocorrectSwitch?.isEnabled = false
            suggestionsSwitch?.isEnabled = false
            languageKeySwitch?.isEnabled = false
            themeBlood?.isEnabled = false
            themeClassic?.isEnabled = false
            for (button in keyShapeButtons) button.isEnabled = false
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

    private fun renderRows() {
        val catalog = catalog ?: return
        rowsContainer.removeAllViews()
        operationButtons.clear()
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
    }

    private fun operationButton(label: String, onClick: () -> Unit): Button {
        val button = actionButton(label, trackBusy = true, onClick = onClick)
        button.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(6)
        }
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
        themeBlood?.isEnabled = controlsEnabled
        themeClassic?.isEnabled = controlsEnabled
        for (button in keyShapeButtons) button.isEnabled = controlsEnabled
        for (button in packActivateButtons) button.isEnabled = controlsEnabled
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            showStatus(getString(R.string.settings_no_browser))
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
        if (requestCode != REQUEST_IMPORT) return
        val uri = if (resultCode == RESULT_OK) data?.data else null
        if (uri == null) {
            showStatus(getString(R.string.settings_no_file))
            return
        }
        startImport(uri)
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
                    getString(R.string.settings_delete_error, "no instalado")
                }
            } catch (e: Exception) {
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

    private companion object {
        const val REQUEST_IMPORT = 4101
    }
}
