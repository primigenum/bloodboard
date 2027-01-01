package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPackRowsTest {

    private val catalog = listOf("es", "en", "ru")

    private val entries = listOf(
        SettingsPackEntry("es", "Español"),
        SettingsPackEntry("en", "English"),
        SettingsPackEntry("ru", "Русский"),
    )

    private fun row(list: List<SettingsPackRowModel>, id: String): SettingsPackRowModel =
        list.first { it.id == id }

    // 1. badge codes

    @Test
    fun codeForUppercasesTrimsAndClipsToTwoLetters() {
        assertEquals("ES", SettingsPackRows.codeFor("es"))
        assertEquals("EN", SettingsPackRows.codeFor(" en "))
        assertEquals("EN", SettingsPackRows.codeFor("english"))
        assertEquals("", SettingsPackRows.codeFor(""))
    }

    // 2. rows: active, enabled and disabled states

    @Test
    fun rowsFollowCatalogOrderAndDescribeEachState() {
        val state = PackSelection.State(activePack = "es", enabledPackIds = setOf("en", "es"))
        val rows = SettingsPackRows.build(entries, catalog, state)
        assertEquals(listOf("es", "en", "ru"), rows.map { it.id })
        assertEquals(listOf("ES", "EN", "RU"), rows.map { it.code })
        assertEquals(listOf("Español", "English", "Русский"), rows.map { it.name })

        val es = row(rows, "es")
        assertEquals(SettingsPackStatus.ACTIVE, es.status)
        assertTrue(es.isActive)
        assertTrue(es.isEnabled)
        assertFalse(es.showUseNow)
        assertTrue(es.switchChecked)
        assertTrue(es.switchEnabled)

        val en = row(rows, "en")
        assertEquals(SettingsPackStatus.ENABLED, en.status)
        assertFalse(en.isActive)
        assertTrue(en.isEnabled)
        assertTrue(en.showUseNow)
        assertTrue(en.switchChecked)
        assertTrue(en.switchEnabled)

        val ru = row(rows, "ru")
        assertEquals(SettingsPackStatus.DISABLED, ru.status)
        assertFalse(ru.isActive)
        assertFalse(ru.isEnabled)
        assertFalse(ru.showUseNow)
        assertFalse(ru.switchChecked)
        assertTrue(ru.switchEnabled)
    }

    // 3. negative checks of section 6: ES+EN enabled with ES active

    @Test
    fun enabledNonActivePackOffersUseNowAndIsNotReportedAsActive() {
        val state = PackSelection.State(activePack = "es", enabledPackIds = setOf("es", "en"))
        val rows = SettingsPackRows.build(entries, catalog, state)

        val en = row(rows, "en")
        assertTrue(en.showUseNow)
        assertEquals(SettingsPackStatus.ENABLED, en.status)
        assertFalse(en.isActive)
        assertTrue(en.isEnabled)

        val es = row(rows, "es")
        assertEquals(SettingsPackStatus.ACTIVE, es.status)
        assertTrue(es.isActive)
        assertFalse(es.showUseNow)
    }

    @Test
    fun lastEnabledPackCannotBeDisabledFromRowOrToggle() {
        val state = PackSelection.State(activePack = "es", enabledPackIds = setOf("es"))
        val rows = SettingsPackRows.build(entries, catalog, state)
        val es = row(rows, "es")
        assertTrue(es.isActive)
        assertFalse(es.switchEnabled)

        val toggle = PackSelection.afterToggleEnabled(listOf("es", "en"), catalog, state, "es", enabledNow = false)
        assertTrue(toggle.rejected)
        assertFalse(toggle.changed)
        assertEquals(state, toggle.state)
    }

    @Test
    fun compatibilityWithoutEnabledPacksTreatsActivePackAsTheOnlyEnabled() {
        // Pre-feature installs persisted only active_pack.
        val settings = KeyboardSettings(activePack = "es")
        assertTrue(settings.enabledPackIds.isEmpty())
        val state = SettingsPackRows.selectionState(settings)

        val rows = SettingsPackRows.build(entries, catalog, state)
        val es = row(rows, "es")
        assertEquals(SettingsPackStatus.ACTIVE, es.status)
        assertTrue(es.switchChecked)
        assertFalse(es.switchEnabled)
        assertFalse(es.showUseNow)

        val en = row(rows, "en")
        assertEquals(SettingsPackStatus.DISABLED, en.status)
        assertFalse(en.switchChecked)
        assertTrue(en.switchEnabled)
        assertFalse(en.showUseNow)

        val hero = SettingsPackRows.hero(entries, catalog, state)
        assertEquals("es", hero.activeId)
        assertEquals("ES", hero.code)
        assertEquals(1, hero.enabledCount)
    }

    @Test
    fun compatibilityWithoutEnabledPacksResolvesPersistedNonDefaultActive() {
        val state = PackSelection.State(activePack = "en", enabledPackIds = emptySet())
        val rows = SettingsPackRows.build(entries, catalog, state)
        assertEquals(SettingsPackStatus.ACTIVE, row(rows, "en").status)
        assertEquals(SettingsPackStatus.DISABLED, row(rows, "es").status)
        assertEquals(1, SettingsPackRows.hero(entries, catalog, state).enabledCount)
    }

    // 4. "usar ahora"

    @Test
    fun afterUseNowPromotesEnabledPackAndMaterializesEnabledSet() {
        val installed = listOf("es", "en")
        val state = PackSelection.State(activePack = "es", enabledPackIds = emptySet())
        val next = SettingsPackRows.afterUseNow(installed, catalog, state, "es")
        assertEquals(PackSelection.State("es", setOf("es")), next)
        assertTrue(next != state)

        val materialized = PackSelection.State("es", setOf("es", "en"))
        val promoted = SettingsPackRows.afterUseNow(installed, catalog, materialized, "en")
        assertEquals(PackSelection.State("en", setOf("es", "en")), promoted)

        val rows = SettingsPackRows.build(entries, catalog, promoted)
        assertEquals(SettingsPackStatus.ACTIVE, row(rows, "en").status)
        assertEquals(SettingsPackStatus.ENABLED, row(rows, "es").status)
        assertTrue(row(rows, "es").showUseNow)
    }

    @Test
    fun afterUseNowIgnoresUnknownOrDisabledPacks() {
        val installed = listOf("es", "en")
        val state = PackSelection.State("es", setOf("es"))
        assertEquals(state, SettingsPackRows.afterUseNow(installed, catalog, state, "ru"))
        assertEquals(state, SettingsPackRows.afterUseNow(installed, catalog, state, "en"))
        assertEquals(state, SettingsPackRows.afterUseNow(installed, catalog, state, "es"))
    }

    @Test
    fun applySelectionRoundTripsActiveAndEnabled() {
        val settings = KeyboardSettings(activePack = "es", enabledPackIds = emptySet())
        val state = PackSelection.State("en", setOf("es", "en"))
        val applied = SettingsPackRows.applySelection(settings, state)
        assertEquals("en", applied.activePack)
        assertEquals(setOf("es", "en"), applied.enabledPackIds)
        assertEquals(state, SettingsPackRows.selectionState(applied))
    }

    // 5. transitions driven by PackSelection

    @Test
    fun toggleKeepsActiveWhileDisablingNonActivePack() {
        val installed = listOf("es", "en")
        val state = PackSelection.State("es", setOf("es", "en"))
        val toggle = PackSelection.afterToggleEnabled(installed, catalog, state, "en", enabledNow = false)
        assertFalse(toggle.rejected)
        assertTrue(toggle.changed)
        assertEquals("es", toggle.state.activePack)
        assertEquals(setOf("es"), toggle.state.enabledPackIds)
        val rows = SettingsPackRows.build(entries, catalog, toggle.state)
        assertEquals(SettingsPackStatus.DISABLED, row(rows, "en").status)
        assertFalse(row(rows, "en").showUseNow)
    }

    @Test
    fun importEnablesImportedPackAndKeepsPreviousActive() {
        val installed = listOf("es", "en")
        val state = PackSelection.State("es", emptySet())
        val next = PackSelection.afterImport(installed, catalog, state, "en")
        assertEquals("es", next.activePack)
        assertEquals(setOf("es", "en"), next.enabledPackIds)
        val rows = SettingsPackRows.build(entries, catalog, next)
        assertEquals(SettingsPackStatus.ACTIVE, row(rows, "es").status)
        assertEquals(SettingsPackStatus.ENABLED, row(rows, "en").status)
    }

    @Test
    fun deleteMovesActiveToNextEnabledPack() {
        val state = PackSelection.State("es", setOf("es", "en"))
        val after = PackSelection.afterDeletePack(listOf("es", "en"), catalog, state, "es")
        assertEquals("en", after.activePack)
        assertEquals(setOf("en"), after.enabledPackIds)
        val rows = SettingsPackRows.build(listOf(SettingsPackEntry("en", "English")), catalog, after)
        assertEquals(1, rows.size)
        assertEquals(SettingsPackStatus.ACTIVE, rows[0].status)
        assertFalse(rows[0].switchEnabled)
    }

    @Test
    fun deleteLastInstalledPackLeavesEmptyState() {
        val state = PackSelection.State("es", setOf("es"))
        val after = PackSelection.afterDeletePack(emptyList(), catalog, state, "es")
        assertNull(after.activePack)
        assertTrue(after.enabledPackIds.isEmpty())
        val hero = SettingsPackRows.hero(emptyList(), catalog, after)
        assertNull(hero.activeId)
        assertNull(hero.activeName)
        assertEquals("", hero.code)
        assertEquals(0, hero.enabledCount)
        assertTrue(SettingsPackRows.build(emptyList(), catalog, after).isEmpty())
    }

    // 6. hero and formatting helpers

    @Test
    fun heroNamesActivePackAndCountsEnabledPacks() {
        val state = PackSelection.State("en", setOf("es", "en"))
        val hero = SettingsPackRows.hero(entries, catalog, state)
        assertEquals("en", hero.activeId)
        assertEquals("English", hero.activeName)
        assertEquals("EN", hero.code)
        assertEquals(2, hero.enabledCount)
    }

    @Test
    fun heroDisablesCodeWithoutInstalledPacks() {
        val hero = SettingsPackRows.hero(emptyList(), catalog, PackSelection.State(null, emptySet()))
        assertNull(hero.activeId)
        assertNull(hero.activeName)
        assertEquals("", hero.code)
    }

    @Test
    fun metaAndCounterChooseSingularOrPluralTemplate() {
        val singular = "%1\$d diccionario · Tema %2\$s"
        val plural = "%1\$d diccionarios · Tema %2\$s"
        assertEquals("1 diccionario · Tema Blood", SettingsPackRows.meta(1, "Blood", singular, plural))
        assertEquals("2 diccionarios · Tema Classic", SettingsPackRows.meta(2, "Classic", singular, plural))

        assertEquals("1 palabra propia", SettingsPackRows.counter(1, "%1\$d palabra propia", "%1\$d palabras propias"))
        assertEquals("0 palabras propias", SettingsPackRows.counter(0, "%1\$d palabra propia", "%1\$d palabras propias"))
        assertEquals("7 palabras propias", SettingsPackRows.counter(7, "%1\$d palabra propia", "%1\$d palabras propias"))
    }

    @Test
    fun buildSkipsEntriesMissingFromInstalledListAndKeepsUnknownInstalled() {
        val state = PackSelection.State("zz", setOf("zz"))
        val rows = SettingsPackRows.build(listOf(SettingsPackEntry("zz", "Zeta")), catalog, state)
        assertEquals(listOf("zz"), rows.map { it.id })
        assertEquals("ZZ", rows[0].code)
        assertEquals(SettingsPackStatus.ACTIVE, rows[0].status)
    }
}
