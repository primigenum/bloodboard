package primigenum.blood.keyboard

import java.util.Locale

// Pure-JVM row and hero model for the dictionaries section of the settings panel.
// No Android imports. Transitions delegate to PackSelection so the persisted state
// and the visible rows cannot drift apart.

enum class SettingsPackStatus { ACTIVE, ENABLED, DISABLED }

data class SettingsPackEntry(
    val id: String,
    val name: String,
)

data class SettingsPackRowModel(
    val id: String,
    val code: String,
    val name: String,
    val status: SettingsPackStatus,
    val isActive: Boolean,
    val isEnabled: Boolean,
    val showUseNow: Boolean,
    val switchChecked: Boolean,
    val switchEnabled: Boolean,
)

data class SettingsHeroModel(
    val activeId: String?,
    val activeName: String?,
    val code: String,
    val enabledCount: Int,
)

object SettingsPackRows {

    /** Two-letter uppercase badge for a pack id; longer ids are clipped to their prefix. */
    fun codeFor(id: String): String = id.trim().uppercase(Locale.ROOT).take(2)

    fun selectionState(settings: KeyboardSettings): PackSelection.State =
        PackSelection.State(activePack = settings.activePack, enabledPackIds = settings.enabledPackIds)

    fun applySelection(settings: KeyboardSettings, state: PackSelection.State): KeyboardSettings =
        settings.copy(activePack = state.activePack, enabledPackIds = state.enabledPackIds)

    fun build(
        entries: List<SettingsPackEntry>,
        catalogOrder: List<String>,
        state: PackSelection.State,
    ): List<SettingsPackRowModel> {
        val installedIds = entries.map { it.id }
        val ordered = PackSelection.order(installedIds, catalogOrder)
        val byId = entries.associateBy { it.id }
        val effective = PackSelection.effectiveEnabled(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        ).toSet()
        val activeId = PackSelection.resolveActive(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        )
        return ordered.mapNotNull { id ->
            val entry = byId[id] ?: return@mapNotNull null
            val enabled = id in effective
            val active = id == activeId
            SettingsPackRowModel(
                id = id,
                code = codeFor(id),
                name = entry.name,
                status = when {
                    active -> SettingsPackStatus.ACTIVE
                    enabled -> SettingsPackStatus.ENABLED
                    else -> SettingsPackStatus.DISABLED
                },
                isActive = active,
                isEnabled = enabled,
                showUseNow = enabled && !active,
                switchChecked = enabled,
                // The last enabled pack can never be turned off; a switch that looks
                // tappable would only lead to a rejected toggle.
                switchEnabled = !enabled || effective.size > 1,
            )
        }
    }

    /**
     * "Usar ahora": promotes an already enabled pack to active and materializes the
     * effective enabled set so pre-feature installs (no enabled_packs key) persist it.
     * Unknown or disabled packs are left untouched.
     */
    fun afterUseNow(
        installedIds: Collection<String>,
        catalogOrder: List<String>,
        state: PackSelection.State,
        packId: String,
    ): PackSelection.State {
        if (packId !in installedIds) return state
        val effective = PackSelection.effectiveEnabled(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        )
        if (packId !in effective) return state
        val next = PackSelection.State(activePack = packId, enabledPackIds = effective.toSet())
        return if (next == state) state else next
    }

    fun hero(
        entries: List<SettingsPackEntry>,
        catalogOrder: List<String>,
        state: PackSelection.State,
    ): SettingsHeroModel {
        val installedIds = entries.map { it.id }
        val activeId = PackSelection.resolveActive(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        )
        val enabledCount = PackSelection.effectiveEnabled(
            installedIds,
            catalogOrder,
            state.enabledPackIds,
            state.activePack,
        ).size
        val activeName = entries.firstOrNull { it.id == activeId }?.name
        return SettingsHeroModel(
            activeId = activeId,
            activeName = activeName,
            code = activeId?.let(::codeFor) ?: "",
            enabledCount = enabledCount,
        )
    }

    /** Hero meta line from singular/plural templates with "%1$d" and "%2$s" placeholders. */
    fun meta(
        enabledCount: Int,
        themeLabel: String,
        singularTemplate: String,
        pluralTemplate: String,
    ): String = String.format(
        Locale.ROOT,
        if (enabledCount == 1) singularTemplate else pluralTemplate,
        enabledCount,
        themeLabel,
    )

    /** Count subtitle from singular/plural templates with a single "%1$d" placeholder. */
    fun counter(
        count: Int,
        singularTemplate: String,
        pluralTemplate: String,
    ): String = String.format(
        Locale.ROOT,
        if (count == 1) singularTemplate else pluralTemplate,
        count,
    )
}
