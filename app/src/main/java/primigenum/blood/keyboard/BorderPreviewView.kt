package primigenum.blood.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.View

/**
 * Compact live preview for the color dialogs: a letter key, an Enter key, a
 * pressed key and a popup sample painted with the effective [KeyboardPalette].
 * It shows the chosen accent C and its derived C' on borders/fills, the label
 * override on key texts and the untouched popup/pressed colors, so both color
 * dialogs preview the whole palette derived from their draft plus the other
 * stored override.
 */
class BorderPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private var theme = KeyboardTheme.DEFAULT
    private var palette = KeyboardPalettes.forTheme(theme)
    private val density = resources.displayMetrics.density
    private val panelMargin = 10f * density
    private val innerPadding = 8f * density
    private val keyGap = 6f * density
    private val popupPadding = 4f * density
    private val letterTextSize = 18f * density
    private val popupTextSize = 14f * density
    private val keyStrokeWidth = 1f * density
    private val popupStrokeWidth = 1.5f * density

    private var keyCorner = palette.keyRadiusDp * density
    private var chipCorner = palette.chipRadiusDp * density
    private var windowCorner = palette.windowRadiusDp * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val panelRect = RectF()
    private val keyRect = RectF()
    private val popupRect = RectF()
    private val cellRect = RectF()

    /** Updates the preview palette; both color dialogs call this on every live change. */
    fun setPalette(theme: KeyboardTheme, palette: KeyboardPalette) {
        this.theme = theme
        this.palette = palette
        keyCorner = palette.keyRadiusDp * density
        chipCorner = palette.chipRadiusDp * density
        windowCorner = palette.windowRadiusDp * density
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize((DEFAULT_WIDTH_DP * density).toInt(), widthMeasureSpec),
            resolveSize((DEFAULT_HEIGHT_DP * density).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val left = paddingLeft + panelMargin
        val top = paddingTop + panelMargin
        val right = width - paddingRight - panelMargin
        val bottom = height - paddingBottom - panelMargin
        if (right <= left || bottom <= top) return

        panelRect.set(left, top, right, bottom)
        fillPaint.color = palette.background
        canvas.drawRoundRect(panelRect, windowCorner, windowCorner, fillPaint)

        val innerLeft = left + innerPadding
        val innerTop = top + innerPadding
        val innerRight = right - innerPadding
        val innerBottom = bottom - innerPadding
        val availableWidth = innerRight - innerLeft
        val availableHeight = innerBottom - innerTop
        if (availableWidth <= keyGap * 2f || availableHeight <= 0f) return

        val popupHeight = availableHeight * 0.30f
        val keysHeight = availableHeight - popupHeight - keyGap
        if (keysHeight <= 0f) return
        val keyWidth = (availableWidth - keyGap * 2f) / 3f
        if (keyWidth <= 0f) return

        // Letter key: shows the accent border and the label color override.
        keyRect.set(innerLeft, innerTop, innerLeft + keyWidth, innerTop + keysHeight)
        drawKey(canvas, keyRect, palette.keyFill, palette.keyBorder, palette.keyText, SAMPLE_LETTER)

        // Enter key: accent fill/border and either the label override or contrast text.
        val enterLeft = innerLeft + keyWidth + keyGap
        keyRect.set(enterLeft, innerTop, enterLeft + keyWidth, innerTop + keysHeight)
        drawKey(canvas, keyRect, palette.enterFill, palette.enterBorder, palette.enterText, SAMPLE_ENTER)

        // Pressed key: Blood uses the reveal end C' fill, Classic keeps its pressed fill.
        val pressedLeft = enterLeft + keyWidth + keyGap
        val pressedFill = if (theme == KeyboardTheme.BLOOD) palette.pressRevealEnd else palette.pressedFill
        val pressedText = palette.pressedText ?: palette.keyText
        keyRect.set(pressedLeft, innerTop, pressedLeft + keyWidth, innerTop + keysHeight)
        drawKey(canvas, keyRect, pressedFill, palette.pressedBorder, pressedText, SAMPLE_LETTER)

        // Popup sample: popup border and cells exactly as the active palette draws them.
        val popupTop = innerTop + keysHeight + keyGap
        popupRect.set(innerLeft, popupTop, innerRight, popupTop + popupHeight)
        fillPaint.color = palette.popupBackground
        canvas.drawRoundRect(popupRect, windowCorner, windowCorner, fillPaint)
        strokePaint.color = palette.popupBorder
        strokePaint.strokeWidth = popupStrokeWidth
        canvas.drawRoundRect(popupRect, windowCorner, windowCorner, strokePaint)

        val cellWidth = (popupRect.width() - popupPadding * 2f - popupPadding) / 2f
        val cellTop = popupRect.top + popupPadding
        val cellBottom = popupRect.bottom - popupPadding
        if (cellWidth <= 0f || cellBottom <= cellTop) return
        cellRect.set(popupRect.left + popupPadding, cellTop, popupRect.left + popupPadding + cellWidth, cellBottom)
        fillPaint.color = palette.popupSelectedFill
        canvas.drawRoundRect(cellRect, chipCorner, chipCorner, fillPaint)
        drawCenteredText(canvas, SAMPLE_POPUP_SELECTED, cellRect, palette.popupSelectedText, popupTextSize)
        cellRect.set(cellRect.right + popupPadding, cellTop, cellRect.right + popupPadding + cellWidth, cellBottom)
        drawCenteredText(canvas, SAMPLE_POPUP_PLAIN, cellRect, palette.popupText, popupTextSize)
    }

    private fun drawKey(
        canvas: Canvas,
        rect: RectF,
        fill: Int,
        border: Int,
        textColor: Int,
        label: String,
    ) {
        fillPaint.color = fill
        canvas.drawRoundRect(rect, keyCorner, keyCorner, fillPaint)
        strokePaint.color = border
        strokePaint.strokeWidth = keyStrokeWidth
        canvas.drawRoundRect(rect, keyCorner, keyCorner, strokePaint)
        drawCenteredText(canvas, label, rect, textColor, letterTextSize)
    }

    private fun drawCenteredText(canvas: Canvas, label: String, rect: RectF, color: Int, size: Float) {
        textPaint.textSize = size
        textPaint.color = color
        val baseline = rect.top + rect.height() / 2f - (textPaint.ascent() + textPaint.descent()) / 2f
        canvas.drawText(label, rect.centerX(), baseline, textPaint)
    }

    private companion object {
        const val DEFAULT_WIDTH_DP = 260f
        const val DEFAULT_HEIGHT_DP = 112f
        const val SAMPLE_LETTER = "A"
        const val SAMPLE_ENTER = "↵"
        const val SAMPLE_POPUP_SELECTED = "a"
        const val SAMPLE_POPUP_PLAIN = "b"
    }
}
