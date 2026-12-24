package primigenum.blood.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.Switch

/**
 * Platform Switch with a custom Canvas track/thumb so the ON and OFF colors match the
 * Blood tokens exactly instead of the theme's translucent track tint. Checked state,
 * clicks and accessibility come from Switch itself.
 */
class BloodSwitch(context: Context) : Switch(context) {

    var checkedTrackColor: Int = BloodTheme.ACCENT
    var uncheckedTrackColor: Int = BloodTheme.OUTLINE
    var thumbColor: Int = BloodTheme.CONTROL_ACTIVE

    private val density = resources.displayMetrics.density
    private val trackWidth = 46f * density
    private val trackHeight = 26f * density
    private val thumbRadius = 10f * density
    private val left = (56f * density - trackWidth) / 2f
    private val rect = RectF()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        showText = false
        isSaveEnabled = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredWidth = (56f * density).toInt()
        val desiredHeight = (48f * density).toInt()
        setMeasuredDimension(
            resolveSize(desiredWidth, widthMeasureSpec),
            resolveSize(desiredHeight, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val top = (height - trackHeight) / 2f
        rect.set(left, top, left + trackWidth, top + trackHeight)
        fillPaint.color = if (isChecked) checkedTrackColor else uncheckedTrackColor
        val radius = trackHeight / 2f
        canvas.drawRoundRect(rect, radius, radius, fillPaint)

        val thumbInset = trackHeight / 2f
        val centerX = if (isChecked) {
            left + trackWidth - thumbInset
        } else {
            left + thumbInset
        }
        val centerY = height / 2f
        fillPaint.color = thumbColor
        canvas.drawCircle(centerX, centerY, thumbRadius, fillPaint)
    }
}
