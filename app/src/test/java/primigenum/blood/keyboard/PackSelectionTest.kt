package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PackSelectionTest {

    private val catalog = listOf("es", "en", "ru")

    private fun assertInvariant(installed: List<String>, state: PackSelection.State) {
        assertTrue(state.enabledPackIds.all { it in installed })
        if (installed.isEmpty()) {
            assertNull(state.activePack)
            assertTrue(state.enabledPackIds.isEmpty())
            return
        }
        assertTrue("active=${state.activePack} installed=$installed", state.activePack == null || state.activePack in installed)
        val effective = PackSelection.effectiveEnabled(
            installed,
            catalog,
            state.enabledPackIds,
            state.activePack,
        )
        assertTrue("effective=$effective installed=$installed", effective.isNotEmpty())
        val resolved = PackSelection.resolveActive(installed, catalog, state.enabledPackIds, state.activePack)
        assertTrue("resolved=$resolved effective=$effective", resolved != null && resolved in effective)
        val active = state.activePack
        if (active != null) assertTrue("active=$active effective=$effective", active in effective)
    }

    // 1. order

    @Test
    fun orderFollowsCatalogThenAlphabeticalUnknownInstalled() {
        assertEquals(listOf("es", "en", "ru"), PackSelection.order(listOf("ru", "en", "es"), catalog))
        assertEquals(listOf("es", "aa", "zz"), PackSelection.order(listOf("zz", "es", "aa"), catalog))
        assertEquals(listOf("es", "en"), PackSelection.order(listOf("en", "en", "es"), catalog))
        assertEquals(listOf("es"), PackSelection.order(listOf("es"), catalog))
        assertEquals(emptyList<String>(), PackSelection.order(emptyList(), catalog))
        assertEquals(listOf("aa", "zz"), PackSelection.order(listOf("zz", "aa"), emptyList()))
    }

    // 2. effectiveEnabled / resolveActive

    @Test
    fun effectiveEnabledUsesExplicitEnabledIdsInOrder() {
        assertEquals(
            listOf("es", "en"),
            PackSelection.effectiveEnabled(listOf("es", "en", "ru"), catalog, setOf("en", "es"), "es"),
        )
        assertEquals(
            listOf("en", "ru"),
            PackSelection.effectiveEnabled(listOf("es", "en", "ru"), catalog, setOf("en", "ru"), "es"),
        )
    }

    @Test
    fun effectiveEnabledIgnoresEnabledIdsThatAreNotInstalled() {
        assertEquals(
            listOf("es"),
            PackSelection.effectiveEnabled(listOf("es", "en"), catalog, setOf("es", "de"), "de"),
        )
        assertEquals(
            listOf("es"),
            PackSelection.effectiveEnabled(listOf("es"), catalog, setOf("de", "fr"), "de"),
        )
    }

    @Test
    fun resolveActiveReturnsFirstEnabledWhenRequestedActiveIsDisabled() {
        assertEquals(
            "en",
            PackSelection.resolveActive(listOf("es", "en", "ru"), catalog, setOf("en", "ru"), "es"),
        )
        assertEquals(
            "en",
            PackSelection.resolveActive(listOf("es", "en", "ru"), catalog, setOf("en", "ru"), null),
        )
    }

    @Test
    fun compatWithoutEnabledKeyKeepsOnlyActivePack() {
        assertEquals(
            listOf("es"),
            PackSelection.effectiveEnabled(listOf("es", "en"), catalog, emptySet(), "es"),
        )
        assertEquals(
            "es",
            PackSelection.resolveActive(listOf("es", "en"), catalog, emptySet(), "es"),
        )
        assertEquals(
            listOf("es"),
            PackSelection.effectiveEnabled(listOf("es", "en"), catalog, emptySet(), "ru"),
        )
        assertEquals(
            "es",
            PackSelection.resolveActive(listOf("es", "en"), catalog, emptySet(), "ru"),
        )
    }

    @Test
    fun compatResolvesInstalledActiveThenDefaultSpanishThenFirstOrdered() {
        assertEquals(
            "ru",
            PackSelection.resolveActive(listOf("en", "ru"), catalog, emptySet(), "ru"),
        )
        assertEquals(
            listOf("ru"),
            PackSelection.effectiveEnabled(listOf("en", "ru"), catalog, emptySet(), "ru"),
        )
        assertEquals(
            "es",
            PackSelection.resolveActive(listOf("en", "es"), catalog, emptySet(), null),
        )
        assertEquals(
            "en",
            PackSelection.resolveActive(listOf("ru", "en"), catalog, emptySet(), null),
        )
        assertEquals(
            "aa",
            PackSelection.resolveActive(listOf("zz", "aa"), catalog, emptySet(), null),
        )
    }

    @Test
    fun noInstalledPacksYieldsEmptyAndNull() {
        assertEquals(emptyList<String>(), PackSelection.effectiveEnabled(emptyList(), catalog, setOf("es"), "es"))
        assertNull(PackSelection.resolveActive(emptyList(), catalog, setOf("es"), "es"))
        assertNull(PackSelection.resolveActive(emptyList(), catalog, emptySet(), null))
    }

    // 3. nextEnabledId

    @Test
    fun nextEnabledIdCyclesOnlyEnabledPacksWithWrapAround() {
        val installed = listOf("es", "en", "ru")
        assertEquals("en", PackSelection.nextEnabledId(installed, catalog, setOf("es", "en", "ru"), "es"))
        assertEquals("ru", PackSelection.nextEnabledId(installed, catalog, setOf("es", "en", "ru"), "en"))
        assertEquals("es", PackSelection.nextEnabledId(installed, catalog, setOf("es", "en", "ru"), "ru"))
        assertEquals("ru", PackSelection.nextEnabledId(installed, catalog, setOf("es", "ru"), "es"))
        assertEquals("es", PackSelection.nextEnabledId(installed, catalog, setOf("es", "ru"), "ru"))
    }

    @Test
    fun nextEnabledIdReturnsSameWhenOnlyOneIsEnabledOrCompatible() {
        assertEquals("en", PackSelection.nextEnabledId(listOf("es", "en"), catalog, setOf("en"), "en"))
        assertEquals("en", PackSelection.nextEnabledId(listOf("es", "en"), catalog, setOf("en"), "es"))
        assertEquals("es", PackSelection.nextEnabledId(listOf("es", "en"), catalog, emptySet(), "es"))
        assertNull(PackSelection.nextEnabledId(emptyList(), catalog, setOf("es"), "es"))
    }

    @Test
    fun nextEnabledIdFallsBackToFirstWhenActiveIsOutsideEnabled() {
        assertEquals("en", PackSelection.nextEnabledId(listOf("es", "en", "ru"), catalog, setOf("en", "ru"), "es"))
        assertEquals("en", PackSelection.nextEnabledId(listOf("es", "en", "ru"), catalog, setOf("en", "ru"), null))
    }

    // 4. afterImport

    @Test
    fun afterImportEnablesAndActivatesTheFirstInstalledPack() {
        val result = PackSelection.afterImport(
            listOf("es"),
            catalog,
            PackSelection.State(null, emptySet()),
            "es",
        )
        assertEquals(PackSelection.State("es", setOf("es")), result)
        assertInvariant(listOf("es"), result)
    }

    @Test
    fun afterImportKeepsValidActiveAndMaterializesImplicitEnabled() {
        val result = PackSelection.afterImport(
            listOf("es", "en"),
            catalog,
            PackSelection.State("es", emptySet()),
            "en",
        )
        assertEquals(PackSelection.State("es", setOf("es", "en")), result)
        assertInvariant(listOf("es", "en"), result)
    }

    @Test
    fun afterImportKeepsActiveAndDoesNotDuplicateAlreadyEnabledPack() {
        val installed = listOf("es", "en", "ru")
        val state = PackSelection.State("en", setOf("es", "en"))
        val again = PackSelection.afterImport(installed, catalog, state, "en")
        assertEquals(PackSelection.State("en", setOf("es", "en")), again)
        val third = PackSelection.afterImport(installed, catalog, again, "ru")
        assertEquals(PackSelection.State("en", setOf("es", "en", "ru")), third)
        assertInvariant(installed, third)
    }

    // 5. afterToggleEnabled

    @Test
    fun enablingNewPackKeepsActiveAndMaterializesImplicitState() {
        val result = PackSelection.afterToggleEnabled(
            listOf("es", "en"),
            catalog,
            PackSelection.State("es", emptySet()),
            "en",
            enabledNow = true,
        )
        assertTrue(result.changed)
        assertFalse(result.rejected)
        assertEquals(PackSelection.State("es", setOf("es", "en")), result.state)
        assertInvariant(listOf("es", "en"), result.state)
    }

    @Test
    fun disablingNonActivePackKeepsActive() {
        val result = PackSelection.afterToggleEnabled(
            listOf("es", "en", "ru"),
            catalog,
            PackSelection.State("es", setOf("es", "en", "ru")),
            "ru",
            enabledNow = false,
        )
        assertTrue(result.changed)
        assertFalse(result.rejected)
        assertEquals(PackSelection.State("es", setOf("es", "en")), result.state)
        assertInvariant(listOf("es", "en", "ru"), result.state)
    }

    @Test
    fun disablingActivePackMovesToNextEnabledInOrderWithWrap() {
        val installed = listOf("es", "en", "ru")
        val fromEs = PackSelection.afterToggleEnabled(
            installed,
            catalog,
            PackSelection.State("es", setOf("es", "en", "ru")),
            "es",
            enabledNow = false,
        )
        assertTrue(fromEs.changed)
        assertFalse(fromEs.rejected)
        assertEquals(PackSelection.State("en", setOf("en", "ru")), fromEs.state)
        assertInvariant(installed, fromEs.state)

        val fromRu = PackSelection.afterToggleEnabled(
            installed,
            catalog,
            PackSelection.State("ru", setOf("es", "en", "ru")),
            "ru",
            enabledNow = false,
        )
        assertTrue(fromRu.changed)
        assertEquals(PackSelection.State("es", setOf("es", "en")), fromRu.state)
        assertInvariant(installed, fromRu.state)
    }

    @Test
    fun disablingActivePackWhenActiveWasNotEnabledMovesToNextEnabled() {
        val installed = listOf("es", "en", "ru")
        val result = PackSelection.afterToggleEnabled(
            installed,
            catalog,
            PackSelection.State("es", setOf("en", "ru")),
            "en",
            enabledNow = false,
        )
        assertTrue(result.changed)
        assertFalse(result.rejected)
        assertEquals(PackSelection.State("ru", setOf("ru")), result.state)
        assertInvariant(installed, result.state)
    }

    @Test
    fun disablingLastEnabledPackIsRejectedWithIdenticalState() {
        val implicit = PackSelection.State("es", emptySet())
        val implicitResult = PackSelection.afterToggleEnabled(
            listOf("es", "en"),
            catalog,
            implicit,
            "es",
            enabledNow = false,
        )
        assertTrue(implicitResult.rejected)
        assertFalse(implicitResult.changed)
        assertEquals(implicit, implicitResult.state)

        val explicit = PackSelection.State("es", setOf("es"))
        val explicitResult = PackSelection.afterToggleEnabled(
            listOf("es", "en"),
            catalog,
            explicit,
            "es",
            enabledNow = false,
        )
        assertTrue(explicitResult.rejected)
        assertFalse(explicitResult.changed)
        assertEquals(explicit, explicitResult.state)
    }

    @Test
    fun togglingNonInstalledPackIsANoOp() {
        val state = PackSelection.State("es", setOf("es"))
        val enable = PackSelection.afterToggleEnabled(listOf("es"), catalog, state, "en", enabledNow = true)
        assertFalse(enable.changed)
        assertFalse(enable.rejected)
        assertEquals(state, enable.state)
        val disable = PackSelection.afterToggleEnabled(listOf("es"), catalog, state, "en", enabledNow = false)
        assertFalse(disable.changed)
        assertFalse(disable.rejected)
        assertEquals(state, disable.state)
    }

    @Test
    fun togglingAlreadyEnabledPackReportsNoChange() {
        val state = PackSelection.State("es", setOf("es", "en"))
        val enabled = PackSelection.afterToggleEnabled(
            listOf("es", "en"),
            catalog,
            state,
            "en",
            enabledNow = true,
        )
        assertFalse(enabled.changed)
        assertFalse(enabled.rejected)
        assertEquals(state, enabled.state)

        val disabled = PackSelection.afterToggleEnabled(
            listOf("es", "en"),
            catalog,
            PackSelection.State("es", setOf("es")),
            "en",
            enabledNow = false,
        )
        assertFalse(disabled.changed)
        assertFalse(disabled.rejected)
        assertEquals(PackSelection.State("es", setOf("es")), disabled.state)
    }

    // 6. afterDeletePack

    @Test
    fun deletingNonActivePackKeepsActiveAndDropsOnlyThatId() {
        val result = PackSelection.afterDeletePack(
            listOf("es", "en"),
            catalog,
            PackSelection.State("en", setOf("es", "en", "ru")),
            "ru",
        )
        assertEquals(PackSelection.State("en", setOf("es", "en")), result)
        assertFalse(result.enabledPackIds.contains("ru"))
        assertInvariant(listOf("es", "en"), result)
    }

    @Test
    fun deletingActivePackWithAnotherEnabledMovesActiveToNextEnabled() {
        val result = PackSelection.afterDeletePack(
            listOf("en", "ru"),
            catalog,
            PackSelection.State("es", setOf("es", "en", "ru")),
            "es",
        )
        assertEquals(PackSelection.State("en", setOf("en", "ru")), result)
        assertFalse(result.enabledPackIds.contains("es"))
        assertInvariant(listOf("en", "ru"), result)
    }

    @Test
    fun deletingActiveWithEnabledEsEnDeletingEsActivatesEn() {
        val result = PackSelection.afterDeletePack(
            listOf("en"),
            catalog,
            PackSelection.State("es", setOf("es", "en")),
            "es",
        )
        assertEquals(PackSelection.State("en", setOf("en")), result)
        assertInvariant(listOf("en"), result)
    }

    @Test
    fun deletingOnlyEnabledPackEnablesFirstInstalledAndActivatesIt() {
        val result = PackSelection.afterDeletePack(
            listOf("en", "ru", "es"),
            catalog,
            PackSelection.State("ru", setOf("ru")),
            "ru",
        )
        assertEquals(PackSelection.State("es", setOf("es")), result)
        assertInvariant(listOf("en", "ru", "es"), result)
    }

    @Test
    fun deletingActiveCompatPackKeepsInstalledActiveWhenEnabledWasImplicit() {
        val result = PackSelection.afterDeletePack(
            listOf("en"),
            catalog,
            PackSelection.State("en", emptySet()),
            "es",
        )
        assertEquals(PackSelection.State("en", setOf("en")), result)
        assertInvariant(listOf("en"), result)
    }

    @Test
    fun deletingLastInstalledPackClearsState() {
        val result = PackSelection.afterDeletePack(
            emptyList(),
            catalog,
            PackSelection.State("es", setOf("es")),
            "es",
        )
        assertEquals(PackSelection.State(null, emptySet()), result)
        assertInvariant(emptyList(), result)
    }

    @Test
    fun afterDeletePackDropsDeletedIdEvenIfStillListedAsInstalled() {
        val result = PackSelection.afterDeletePack(
            listOf("es", "ru"),
            catalog,
            PackSelection.State("es", setOf("es", "ru")),
            "ru",
        )
        assertEquals(PackSelection.State("es", setOf("es")), result)
        assertFalse(result.enabledPackIds.contains("ru"))
        assertInvariant(listOf("es"), result)
    }

    @Test
    fun deletingActivePackWhenActiveWasNotEnabledFallsBackToFirstEnabled() {
        val result = PackSelection.afterDeletePack(
            listOf("en", "ru"),
            catalog,
            PackSelection.State("es", setOf("en", "ru")),
            "es",
        )
        assertEquals(PackSelection.State("en", setOf("en", "ru")), result)
        assertInvariant(listOf("en", "ru"), result)
    }

    // 7. Spacebar long press decision

    @Test
    fun spaceLongPressOpensPackPickerWithMoreThanOneEnabledPack() {
        assertEquals(SpaceLongPress.PACK_PICKER_WITH_IME, spaceLongPress(2, true))
        assertEquals(SpaceLongPress.PACK_PICKER_WITH_IME, spaceLongPress(3, true))
        assertEquals(SpaceLongPress.PACK_PICKER, spaceLongPress(2, false))
        assertEquals(SpaceLongPress.PACK_PICKER, spaceLongPress(3, false))
    }

    @Test
    fun spaceLongPressFallsBackToImePickerOrNothingWithZeroOrOneEnabledPack() {
        assertEquals(SpaceLongPress.IME_PICKER, spaceLongPress(0, true))
        assertEquals(SpaceLongPress.IME_PICKER, spaceLongPress(1, true))
        assertEquals(SpaceLongPress.NONE, spaceLongPress(0, false))
        assertEquals(SpaceLongPress.NONE, spaceLongPress(1, false))
    }

    @Test
    fun languageKeyLongPressOpensImePickerOnlyWithAnotherEnabledIme() {
        assertEquals(LanguageKeyLongPress.IME_PICKER, languageKeyLongPress(true))
        assertEquals(LanguageKeyLongPress.NONE, languageKeyLongPress(false))
    }

    // 8. Invariant across a matrix of inputs and operations

    @Test
    fun everyNonEmptyResultSatisfiesInvariants() {
        val installedCases = listOf(
            listOf("es", "en", "ru"),
            listOf("es", "en"),
            listOf("en", "ru"),
            listOf("es", "ru"),
            listOf("en"),
            listOf("es"),
            listOf("zz", "es"),
        )
        for (installed in installedCases) {
            // Valid inputs only: enabled subset of installed and active installed or null.
            val enabledCases = listOf(
                emptySet(),
                setOf(installed.first()),
                setOf(installed.last()),
                installed.drop(1).toSet(),
                installed.toSet(),
            )
            val activeCases = listOf<String?>(null) + installed
            for (enabled in enabledCases) {
                for (active in activeCases) {
                    val state = PackSelection.State(active, enabled)
                    val inputEffective = PackSelection.effectiveEnabled(installed, catalog, enabled, active)
                    if (active != null && active !in inputEffective) continue
                    assertInvariant(installed, PackSelection.afterImport(installed, catalog, state, installed.first()))
                    for (packId in installed) {
                        assertInvariant(
                            installed,
                            PackSelection.afterToggleEnabled(installed, catalog, state, packId, true).state,
                        )
                        assertInvariant(
                            installed,
                            PackSelection.afterToggleEnabled(installed, catalog, state, packId, false).state,
                        )
                        val remaining = installed - packId
                        assertInvariant(
                            remaining,
                            PackSelection.afterDeletePack(installed, catalog, state, packId),
                        )
                    }
                }
            }
        }
    }
}
