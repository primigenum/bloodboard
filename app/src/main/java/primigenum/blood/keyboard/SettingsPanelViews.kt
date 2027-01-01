package primigenum.blood.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

// Small platform-View widgets for the proposal C settings panel. Icons are drawn
// with Canvas paths instead of res/drawable so the panel stays code-only and
// tintable with the pure tokens from SettingsTokens.

enum class SettingsIcon {
    CHECK,
    LINES,
    GLOBE,
    COIN,
    DROP,
    SQUARE,
    BOOK,
    PULSE,
    INFO,
    DOC,
    CHEVRON_RIGHT,
    CHEVRON_LEFT,
    SHARE,
    PLUS,
}

class SettingsIconView(context: Context) : View(context) {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val path = Path()
    private val arcRect = RectF()
    private var circleRadius = 0f
    private var roundedSquare = false
    private var dotX = Float.NaN
    private var dotY = Float.NaN
    private var strokeUnits = 1.7f

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun setIcon(icon: SettingsIcon, color: Int) {
        path.reset()
        arcRect.setEmpty()
        circleRadius = 0f
        roundedSquare = false
        dotX = Float.NaN
        dotY = Float.NaN
        when (icon) {
            SettingsIcon.CHECK -> {
                strokeUnits = 1.7f
                path.moveTo(5f, 12f)
                path.lineTo(10f, 17f)
                path.lineTo(20f, 7f)
            }
            SettingsIcon.LINES -> {
                strokeUnits = 1.7f
                path.moveTo(4f, 7f)
                path.lineTo(20f, 7f)
                path.moveTo(4f, 12f)
                path.lineTo(20f, 12f)
                path.moveTo(4f, 17f)
                path.lineTo(14f, 17f)
            }
            SettingsIcon.GLOBE -> {
                strokeUnits = 1.5f
                circleRadius = 9f
                path.moveTo(3f, 12f)
                path.lineTo(21f, 12f)
                path.moveTo(12f, 3f)
                path.cubicTo(15.5f, 7f, 15.5f, 17f, 12f, 21f)
                path.cubicTo(8.5f, 17f, 8.5f, 7f, 12f, 3f)
            }
            SettingsIcon.COIN -> {
                strokeUnits = 1.5f
                circleRadius = 9f
                path.moveTo(8f, 11.3f)
                path.lineTo(13.5f, 11.3f)
                path.moveTo(8f, 13.8f)
                path.lineTo(13.5f, 13.8f)
                arcRect.set(13f - 4.3f, 12f - 4.3f, 13f + 4.3f, 12f + 4.3f)
                path.addArc(arcRect, 90f, 180f)
            }
            SettingsIcon.DROP -> {
                strokeUnits = 1.6f
                path.moveTo(12f, 3f)
                path.cubicTo(15f, 7.2f, 18f, 10.2f, 18f, 14f)
                path.cubicTo(18f, 17.4f, 15.3f, 20f, 12f, 20f)
                path.cubicTo(8.7f, 20f, 6f, 17.4f, 6f, 14f)
                path.cubicTo(6f, 10.2f, 9f, 6.8f, 12f, 3f)
                path.close()
            }
            SettingsIcon.SQUARE -> {
                strokeUnits = 1.6f
                roundedSquare = true
            }
            SettingsIcon.BOOK -> {
                strokeUnits = 1.4f
                path.moveTo(6f, 4f)
                path.lineTo(17f, 4f)
                path.cubicTo(18.1f, 4f, 19f, 4.9f, 19f, 6f)
                path.lineTo(19f, 20f)
                path.lineTo(8f, 20f)
                path.cubicTo(6.9f, 20f, 6f, 19.1f, 6f, 18f)
                path.close()
                path.moveTo(6f, 16f)
                path.cubicTo(6f, 14.9f, 6.9f, 14f, 8f, 14f)
                path.lineTo(19f, 14f)
                path.moveTo(9.5f, 8.5f)
                path.lineTo(15.5f, 8.5f)
                path.moveTo(9.5f, 12f)
                path.lineTo(15.5f, 12f)
            }
            SettingsIcon.PULSE -> {
                strokeUnits = 1.6f
                path.moveTo(3f, 12f)
                path.lineTo(7f, 12f)
                path.lineTo(10f, 5f)
                path.lineTo(14f, 19f)
                path.lineTo(17f, 12f)
                path.lineTo(21f, 12f)
            }
            SettingsIcon.INFO -> {
                strokeUnits = 1.5f
                circleRadius = 9f
                path.moveTo(12f, 11f)
                path.lineTo(12f, 17f)
                dotX = 12f
                dotY = 7.6f
            }
            SettingsIcon.DOC -> {
                strokeUnits = 1.5f
                path.moveTo(7f, 3f)
                path.lineTo(14f, 3f)
                path.lineTo(18f, 7f)
                path.lineTo(18f, 21f)
                path.lineTo(7f, 21f)
                path.close()
                path.moveTo(14f, 3f)
                path.lineTo(14f, 7f)
                path.lineTo(18f, 7f)
                path.moveTo(9.5f, 12f)
                path.lineTo(14.5f, 12f)
                path.moveTo(9.5f, 16f)
                path.lineTo(14.5f, 16f)
            }
            SettingsIcon.CHEVRON_RIGHT -> {
                strokeUnits = 1.9f
                path.moveTo(9f, 6f)
                path.lineTo(15f, 12f)
                path.lineTo(9f, 18f)
            }
            SettingsIcon.CHEVRON_LEFT -> {
                strokeUnits = 1.9f
                path.moveTo(15f, 6f)
                path.lineTo(9f, 12f)
                path.lineTo(15f, 18f)
            }
            SettingsIcon.SHARE -> {
                strokeUnits = 1.7f
                path.moveTo(12f, 15f)
                path.lineTo(12f, 4f)
                path.moveTo(8f, 7f)
                path.lineTo(12f, 3f)
                path.lineTo(16f, 7f)
                path.moveTo(5f, 12f)
                path.lineTo(5f, 19f)
                path.lineTo(19f, 19f)
                path.lineTo(19f, 12f)
            }
            SettingsIcon.PLUS -> {
                strokeUnits = 2f
                path.moveTo(12f, 5f)
                path.lineTo(12f, 19f)
                path.moveTo(5f, 12f)
                path.lineTo(19f, 12f)
            }
        }
        strokePaint.color = color
        fillPaint.color = color
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width == 0 || height == 0) return
        val scale = minOf(width, height) / 24f
        canvas.save()
        canvas.scale(scale, scale)
        strokePaint.strokeWidth = strokeUnits
        if (circleRadius > 0f) canvas.drawCircle(12f, 12f, circleRadius, strokePaint)
        if (roundedSquare) canvas.drawRoundRect(5f, 5f, 19f, 19f, 4f, 4f, strokePaint)
        if (!path.isEmpty) canvas.drawPath(path, strokePaint)
        if (!dotX.isNaN()) canvas.drawCircle(dotX, dotY, 0.7f, fillPaint)
        canvas.restore()
    }
}

/** Pill-shaped single-choice segment: selected option filled with the accent. */
class SettingsSegment(context: Context) : LinearLayout(context) {

    private val options = ArrayList<TextView>()
    private var baseEnabled = true

    var onSelect: ((Int) -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    fun configure(tokens: SettingsPanelTokens, fullWidth: Boolean, density: Float) {
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = segmentRadius(tokens, density)
            setColor(tokens.segFill)
        }
        val pad = Math.round(3f * density)
        setPadding(pad, pad, pad, pad)
    }

    private fun segmentRadius(tokens: SettingsPanelTokens, density: Float): Float =
        if (tokens.segRadiusDp >= 999) 999f * density else tokens.segRadiusDp * density

    fun addOption(
        label: String,
        selected: Boolean,
        fullWidth: Boolean,
        tokens: SettingsPanelTokens,
        typefaces: BloodTypefaces,
        density: Float,
        index: Int,
    ) {
        val option = TextView(context).apply {
            text = label
            textSize = 12.5f
            typeface = if (selected) typefaces.bodyBold else typefaces.bodyMedium
            setTextColor(if (selected) tokens.segSelectedText else tokens.segText)
            gravity = Gravity.CENTER
            includeFontPadding = false
            minimumHeight = Math.round(44f * density)
            val horizontal = Math.round((if (fullWidth) 6f else 13f) * density)
            val vertical = Math.round((if (fullWidth) 7f else 6f) * density)
            setPadding(horizontal, vertical, horizontal, vertical)
            background = if (selected) {
                GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = segmentRadius(tokens, density)
                    setColor(tokens.segSelectedFill)
                }
            } else {
                null
            }
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (baseEnabled) onSelect?.invoke(index)
            }
            contentDescription = if (selected) context.getString(R.string.settings_selected, label) else label
        }
        val params = if (fullWidth) {
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        } else {
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        if (options.isNotEmpty()) params.marginStart = Math.round(2f * density)
        options.add(option)
        addView(option, params)
    }

    fun setOptionEnabled(enabled: Boolean) {
        baseEnabled = enabled
        for (option in options) {
            option.isEnabled = enabled
            option.alpha = if (enabled) 1f else 0.5f
        }
    }

    // Children own the click listeners, so a disabled segment must also disable them.
    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        setOptionEnabled(enabled)
    }
}

/**
 * Page fill plus the soft red halo the mockup paints above the top center. The halo is a
 * radial gradient anchored outside the view; Classic passes a transparent halo so only
 * the flat page color is drawn.
 */
class SettingsBackdropDrawable(
    private val page: Int,
    private val halo: Int,
    private val density: Float,
) : Drawable() {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(canvas: Canvas) {
        val bounds = bounds
        canvas.drawColor(page)
        if ((halo ushr 24) == 0) return
        paint.shader = RadialGradient(
            bounds.exactCenterX(),
            -40f * density,
            420f * density,
            halo,
            halo and 0x00FFFFFF,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(bounds, paint)
        paint.shader = null
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
