package primigenum.blood.keyboard

// Pure-JVM selection logic for enabled dictionary packs. No Android imports.
//
// Invariants of every state returned with at least one installed pack:
// - enabled ids are a subset of installed ids;
// - the active pack is always effectively enabled;
// - there is never zero enabled packs while a pack is installed.

enum class SpaceLongPress { PACK_PICKER_WITH_IME, PACK_PICKER, IME_PICKER, NONE }

/** Long-press decision for the visible language key. */
enum class LanguageKeyLongPress { IME_PICKER, NONE }

/**
 * Spacebar long press decision: with more than one enabled pack it opens the pack
 * picker (plus the switch-keyboard row when another IME is enabled); with zero or one
 * pack it falls back to the system IME picker only while another IME is enabled.
 */
fun spaceLongPress(enabledCount: Int, hasOtherIme: Boolean): SpaceLongPress = when {
    enabledCount > 1 && hasOtherIme -> SpaceLongPress.PACK_PICKER_WITH_IME
    enabledCount > 1 -> SpaceLongPress.PACK_PICKER
    hasOtherIme -> SpaceLongPress.IME_PICKER
    else -> SpaceLongPress.NONE
}

/** The language key long press only opens the IME picker when another IME is enabled. */
fun languageKeyLongPress(hasOtherIme: Boolean): LanguageKeyLongPress =
    if (hasOtherIme) LanguageKeyLongPress.IME_PICKER else LanguageKeyLongPress.NONE

object PackSelection {

    data class State(
        val activePack: String?,
        val enabledPackIds: Set<String>,
    )

    data class ToggleResult(
        val state: State,
        val changed: Boolean,
        val rejected: Boolean = false,
    )

    /** Catalog packs first in catalog order, then unknown installed ids alphabetically. */
    fun order(installedIds: Collection<String>, catalogOrder: List<String>): List<String> {
        val installed = installedIds.toSet()
        val catalog = catalogOrder.filter { it in installed }.distinct()
        val known = catalogOrder.toSet()
        return catalog + installed.filter { it !in known }.sorted()
    }

    /**
     * Packs the engine should load. Explicit enabled ids win; with none enabled the
     * single resolved active pack stays enabled (compatibility with pre-feature installs).
     */
    fun effectiveEnabled(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        enabled: Set<String>,
        activePack: String?,
    ): List<String> {
        val ordered = order(installedIds, catalogOrder)
        val explicit = ordered.filter { it in enabled }
        if (explicit.isNotEmpty()) return explicit
        if (ordered.isEmpty()) return emptyList()
        return listOfNotNull(resolveActive(installedIds, catalogOrder, enabled, activePack))
    }

    /**
     * Active pack among the installed ones: the requested pack when effectively enabled,
     * else the first enabled pack, else the requested pack when installed, else the
     * default Spanish pack, else the first installed pack; null without installed packs.
     */
    fun resolveActive(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        enabled: Set<String>,
        activePack: String?,
    ): String? {
        val ordered = order(installedIds, catalogOrder)
        val explicit = ordered.filter { it in enabled }
        if (explicit.isNotEmpty()) {
            return if (activePack != null && activePack in explicit) activePack else explicit.first()
        }
        if (ordered.isEmpty()) return null
        if (activePack != null && activePack in ordered) return activePack
        if (PackStore.DEFAULT_PACK_ID in ordered) return PackStore.DEFAULT_PACK_ID
        return ordered.first()
    }

    /** Next effectively enabled pack after [activePack] with wrap-around. */
    fun nextEnabledId(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        enabled: Set<String>,
        activePack: String?,
    ): String? {
        val effective = effectiveEnabled(installedIds, catalogOrder, enabled, activePack)
        if (effective.size <= 1) return effective.firstOrNull()
        val index = effective.indexOf(activePack)
        return if (index >= 0) effective[(index + 1) % effective.size] else effective.first()
    }

    /**
     * Importing a pack enables it and keeps the previous active pack; the imported pack
     * becomes active only when there was no valid active pack before.
     */
    fun afterImport(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        state: State,
        importedId: String,
    ): State {
        val previousActive = resolveActive(installedIds, catalogOrder, state.enabledPackIds, state.activePack)
        val enabled = effectiveEnabled(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        ).toSet() + importedId
        return State(activePack = previousActive ?: importedId, enabledPackIds = enabled)
    }

    /**
     * Enabling materializes the implicit single-pack enablement; disabling keeps at
     * least one pack enabled (rejected otherwise) and moves the active pack forward
     * among the remaining enabled packs in order.
     */
    fun afterToggleEnabled(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        state: State,
        packId: String,
        enabledNow: Boolean,
    ): ToggleResult {
        if (packId !in installedIds) return ToggleResult(state, changed = false)
        val current = effectiveEnabled(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        ).toSet()
        if (enabledNow) {
            val enabled2 = current + packId
            val active2 = resolveActive(installedIds, catalogOrder, enabled2, state.activePack)
            val changed = enabled2 != state.enabledPackIds || active2 != state.activePack
            return ToggleResult(State(active2, enabled2), changed = changed)
        }
        if (packId !in current) return ToggleResult(state, changed = false)
        if (current.size <= 1) return ToggleResult(state, changed = false, rejected = true)
        val enabled2 = current - packId
        val active2 = if (state.activePack == packId || state.activePack !in enabled2) {
            val orderedCurrent = order(installedIds, catalogOrder).filter { it in current }
            val index = orderedCurrent.indexOf(packId)
            if (index >= 0) {
                orderedCurrent[(index + 1) % orderedCurrent.size]
            } else {
                order(installedIds, catalogOrder).first { it in enabled2 }
            }
        } else {
            state.activePack
        }
        return ToggleResult(State(active2, enabled2), changed = true)
    }

    /**
     * Deleting a pack drops it from the enabled set and moves the active pack to the next
     * enabled one; when the last enabled pack disappears the first installed one is
     * enabled instead so installed packs never stay all disabled.
     */
    fun afterDeletePack(
        installedAfter: Collection<String>,
        catalogOrder: List<String>,
        state: State,
        deletedId: String,
    ): State {
        val installed = installedAfter.toSet() - deletedId
        if (installed.isEmpty()) return State(activePack = null, enabledPackIds = emptySet())
        val validEnabled = state.enabledPackIds.filter { it != deletedId && it in installed }.toSet()
        val baseActive = state.activePack?.takeIf { it != deletedId && it in installed }
        val enabled2 = if (validEnabled.isEmpty()) {
            setOf(baseActive ?: order(installed, catalogOrder).first())
        } else if (baseActive != null && baseActive !in validEnabled && state.enabledPackIds.isEmpty()) {
            validEnabled + baseActive
        } else {
            validEnabled
        }
        val active2 = resolveActive(installed, catalogOrder, enabled2, baseActive)
        return State(activePack = active2, enabledPackIds = enabled2)
    }
}
