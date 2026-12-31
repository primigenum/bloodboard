package primigenum.blood.keyboard

// Pure-JVM state and layout for the transient strip notice shown after a manual
// add-to-dictionary ("Añadida «palabra» · Deshacer"). No Android imports so show,
// expire, clear, consume-undo and the layout at the narrowest view stay JVM-testable.

/** One accepted add; the notice only applies to [word] in [packId] until [expiresAtMs]. */
data class AddWordNotice(
    val word: String,
    val packId: String,
    val expiresAtMs: Long,
)

object AddWordNoticeLogic {
    const val DURATION_MS = 3000L

    fun show(
        word: String,
        packId: String,
        nowMs: Long,
        durationMs: Long = DURATION_MS,
    ): AddWordNotice? {
        if (word.isEmpty() || packId.isEmpty() || durationMs <= 0L) return null
        return AddWordNotice(word, packId, nowMs + durationMs)
    }

    /** Returns [notice] while it has not expired at [nowMs]; expired notices are inert. */
    fun active(notice: AddWordNotice?, nowMs: Long): AddWordNotice? {
        val current = notice ?: return null
        return if (nowMs < current.expiresAtMs) current else null
    }

    /** Any letter, delete, boundary, cursor, field, mode, settings or pack change clears it. */
    fun clearOnTransition(notice: AddWordNotice?): AddWordNotice? = null

    /**
     * Consumes the notice for an undo tap: an expired or already consumed notice returns
     * null so a second or late tap is a no-op.
     */
    fun consumeUndo(notice: AddWordNotice?, nowMs: Long): AddWordNotice? =
        active(notice, nowMs)

    /**
     * Only an accepted add in a state that still allows adding shows a notice; negative
     * outcomes and gated fields (password/restricted/no-personalized/add disabled) stay
     * silent so there is never an undo for a word that was not added.
     */
    fun noticeForOutcome(
        allowAdd: Boolean,
        outcome: AddWordOutcome,
        word: String,
        packId: String?,
        nowMs: Long,
        durationMs: Long = DURATION_MS,
    ): AddWordNotice? {
        if (!allowAdd || outcome != AddWordOutcome.ADDED) return null
        if (packId.isNullOrEmpty()) return null
        return show(word, packId, nowMs, durationMs)
    }
}

/**
 * Geometry of the strip notice. The undo button on the right is never truncated; the
 * confirmation shares the remaining left area via [WordTextFit] and is blanked when the
 * area cannot fit even the ellipsis. Injected [measure] keeps this independent of Paint.
 */
object AddWordNoticeLayout {
    const val PADDING_DP = 8f
    const val GAP_DP = 8f
    const val UNDO_PADDING_DP = 10f
    const val UNDO_VERTICAL_DP = 8f

    data class Layout(
        val confirmation: String,
        val confirmationLeft: Float,
        val confirmationWidth: Float,
        val undoLabel: String,
        val undoLeft: Float,
        val undoTop: Float,
        val undoRight: Float,
        val undoBottom: Float,
    ) {
        fun undoContains(x: Float, y: Float, slop: Float = 0f): Boolean {
            val slack = if (slop > 0f) slop else 0f
            return x >= undoLeft - slack && x <= undoRight + slack &&
                y >= undoTop - slack && y <= undoBottom + slack
        }
    }

    fun layout(
        confirmationText: String,
        undoLabel: String,
        viewWidth: Float,
        stripHeight: Float,
        density: Float,
        measure: (String) -> Float,
    ): Layout? {
        if (!(viewWidth > 0f) || !(stripHeight > 0f) || !(density > 0f)) return null
        if (undoLabel.isEmpty()) return null
        val undoLabelWidth = measure(undoLabel)
        if (!(undoLabelWidth > 0f)) return null
        val padding = PADDING_DP * density
        val gap = GAP_DP * density
        val undoWidth = undoLabelWidth + 2f * UNDO_PADDING_DP * density
        if (undoWidth + 2f * padding > viewWidth) return null
        val vertical = UNDO_VERTICAL_DP * density
        val undoTop = vertical
        val undoBottom = stripHeight - vertical
        if (!(undoBottom > undoTop)) return null
        val undoRight = viewWidth - padding
        val undoLeft = undoRight - undoWidth
        val budget = undoLeft - gap - padding
        if (!(budget > 0f)) return null
        val fitted = WordTextFit.fit(confirmationText, budget, measure)
        val fittedWidth = if (fitted.isEmpty()) 0f else measure(fitted)
        // WordTextFit can fall back to a bare ellipsis wider than the budget.
        val fits = fitted.isNotEmpty() && fittedWidth <= budget
        val confirmation = if (fits) fitted else ""
        val confirmationWidth = if (fits) fittedWidth else 0f
        val areaCenter = (padding + (undoLeft - gap)) / 2f
        val confirmationLeft = if (fits) {
            (areaCenter - confirmationWidth / 2f).coerceAtLeast(padding)
        } else {
            padding
        }
        return Layout(
            confirmation = confirmation,
            confirmationLeft = confirmationLeft,
            confirmationWidth = confirmationWidth,
            undoLabel = undoLabel,
            undoLeft = undoLeft,
            undoTop = undoTop,
            undoRight = undoRight,
            undoBottom = undoBottom,
        )
    }
}
