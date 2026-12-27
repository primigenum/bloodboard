package primigenum.blood.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * Hue-saturation color wheel with a circular marker. Hue follows [ColorWheelMath]
 * (0 degrees at 3 o'clock, clockwise) so the sweep gradient lines up with the
 * marker, and the radial white overlay paints S = 0 at the center. The wheel is
 * always drawn at full value; [value] colors the marker so the settings dialog can
 * pair the wheel with its brightness slider.
 */
class ColorWheelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** Brightness (V in [0, 1]) used for the marker; the wheel itself stays at V = 1. */
    var value: Float = 1f
        set(newValue) {
            val clamped = ColorWheelMath.clampUnit(newValue)
            if (clamped != field) {
                field = clamped
                invalidate()
            }
        }

    private val density = resources.displayMetrics.density
    private val maxMarkerRadius = MARKER_RADIUS_DP * density
    private val markerInset = MARKER_INSET_DP * density

    private var hue = 0f
    private var saturation = 1f
    private var centerX = 0f
    private var centerY = 0f
    private var wheelRadius = 0f
    private var markerPixelRadius = 0f
    private var markerOutlineRadius = 0f
    private var sweepShader: SweepGradient? = null
    private var radialShader: RadialGradient? = null

    private val wheelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val whitenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val markerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
    }
    private val markerOutlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(MARKER_OUTLINE_ALPHA, 0, 0, 0)
    }

    private var colorChangedListener: ((hue: Float, saturation: Float) -> Unit)? = null
    private var colorSelectedListener: ((hue: Float, saturation: Float) -> Unit)? = null

    init {
        isSaveEnabled = false
    }

    /** Current hue in degrees [0, 360), wrapped with [ColorWheelMath.normalizeHue]. */
    fun getHue(): Float = hue

    /** Current saturation in [0, 1]. */
    fun getSaturation(): Float = saturation

    /** Snapshot of the current selection including [value]. */
    fun currentHsv(): Hsv = Hsv(hue, saturation, value)

    /** Canonical uppercase #RRGGBB for the current selection. */
    fun currentHex(): String = ColorWheelMath.hsvToHex(hue, saturation, value)

    /**
     * Moves the marker to [hue] (wrapped) and [saturation] (clamped) without notifying
     * listeners. Right=0, down=90, left=180, up=270, matching [ColorWheelMath].
     */
    fun setHsv(hue: Float, saturation: Float) {
        val normalizedHue = ColorWheelMath.normalizeHue(hue)
        val clampedSaturation = ColorWheelMath.clampUnit(saturation)
        if (normalizedHue != this.hue || clampedSaturation != this.saturation) {
            this.hue = normalizedHue
            this.saturation = clampedSaturation
            invalidate()
        }
    }

    /**
     * Positions the wheel from a strict #RRGGBB: hue, saturation and [value] are taken
     * from the color so the marker paints exactly that hex. Invalid hex leaves the
     * current state untouched and returns false. Listeners are not notified.
     */
    fun setColorHex(hex: String): Boolean {
        val hsv = ColorWheelMath.hexToHsv(hex) ?: return false
        hue = hsv.hue
        saturation = hsv.saturation
        value = hsv.value
        invalidate()
        return true
    }

    /**
     * Notified on every user update (DOWN, MOVE and UP) with the wheel hue and
     * saturation so the dialog can recompute preview, hex and brightness live.
     * Programmatic setters never call it.
     */
    fun setOnColorChangedListener(listener: ((hue: Float, saturation: Float) -> Unit)?) {
        colorChangedListener = listener
    }

    /**
     * Notified once when the gesture finishes (UP) with the final hue and saturation,
     * separate from [setOnColorChangedListener] so callers can persist on release.
     */
    fun setOnColorSelectedListener(listener: ((hue: Float, saturation: Float) -> Unit)?) {
        colorSelectedListener = listener
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (DEFAULT_SIZE_DP * density).toInt()
        setMeasuredDimension(
            resolveSize(desired, widthMeasureSpec),
            resolveSize(desired, heightMeasureSpec),
        )
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val contentWidth = w - paddingLeft - paddingRight
        val contentHeight = h - paddingTop - paddingBottom
        val side = min(contentWidth, contentHeight)
        if (side <= 0) {
            clearGeometry()
            return
        }
        centerX = paddingLeft + contentWidth / 2f
        centerY = paddingTop + contentHeight / 2f
        wheelRadius = (side / 2f - markerInset).coerceAtLeast(0f)
        if (wheelRadius <= 0f) {
            clearGeometry()
            return
        }
        markerPixelRadius = min(maxMarkerRadius, wheelRadius * MARKER_MAX_WHEEL_FRACTION)
        markerOutlineRadius = markerPixelRadius * MARKER_OUTLINE_FRACTION
        markerRingPaint.strokeWidth = markerPixelRadius * MARKER_RING_FRACTION
        // Gradients depend on center and radius, so they are rebuilt only here.
        sweepShader = SweepGradient(centerX, centerY, HUE_COLORS, null)
        radialShader = RadialGradient(
            centerX,
            centerY,
            wheelRadius,
            Color.WHITE,
            WHITE_TRANSPARENT,
            Shader.TileMode.CLAMP,
        )
    }

    private fun clearGeometry() {
        wheelRadius = 0f
        markerPixelRadius = 0f
        markerOutlineRadius = 0f
        sweepShader = null
        radialShader = null
    }

    override fun onDraw(canvas: Canvas) {
        if (wheelRadius <= 0f) return
        wheelPaint.shader = sweepShader
        whitenPaint.shader = radialShader
        canvas.drawCircle(centerX, centerY, wheelRadius, wheelPaint)
        canvas.drawCircle(centerX, centerY, wheelRadius, whitenPaint)

        val markerX = centerX + ColorWheelMath.markerX(hue, saturation, wheelRadius)
        val markerY = centerY + ColorWheelMath.markerY(hue, saturation, wheelRadius)
        markerFillPaint.color = ColorWheelMath.hsvToArgb(hue, saturation, value)
        canvas.drawCircle(
            markerX,
            markerY,
            markerPixelRadius + markerOutlineRadius,
            markerOutlinePaint,
        )
        canvas.drawCircle(markerX, markerY, markerPixelRadius, markerFillPaint)
        canvas.drawCircle(markerX, markerY, markerPixelRadius, markerRingPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                updateFromTouch(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_UP -> {
                updateFromTouch(event.x, event.y)
                performClick()
                colorSelectedListener?.invoke(hue, saturation)
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
            else -> return super.onTouchEvent(event)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun updateFromTouch(x: Float, y: Float) {
        if (wheelRadius <= 0f) return
        val hs = ColorWheelMath.pointToHueSaturation(x - centerX, y - centerY, wheelRadius)
        val changed = hs.hue != hue || hs.saturation != saturation
        hue = hs.hue
        saturation = hs.saturation
        if (changed) invalidate()
        colorChangedListener?.invoke(hue, saturation)
    }

    private companion object {
        const val DEFAULT_SIZE_DP = 240f
        const val MARKER_RADIUS_DP = 10f
        const val MARKER_INSET_DP = 14f
        const val MARKER_MAX_WHEEL_FRACTION = 0.24f
        const val MARKER_OUTLINE_FRACTION = 0.18f
        const val MARKER_RING_FRACTION = 0.24f
        const val MARKER_OUTLINE_ALPHA = 160
        const val WHITE_TRANSPARENT = 0x00FFFFFF

        // Hue stops every 60 degrees: red, yellow, green, cyan, blue, magenta, red.
        val HUE_COLORS = intArrayOf(
            0xFFFF0000.toInt(),
            0xFFFFFF00.toInt(),
            0xFF00FF00.toInt(),
            0xFF00FFFF.toInt(),
            0xFF0000FF.toInt(),
            0xFFFF00FF.toInt(),
            0xFFFF0000.toInt(),
        )
    }
}
