package primigenum.blood.keyboard

import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Color at a wheel point. [hue] is in degrees [0, 360) measured clockwise from the
 * +X axis (right = 0, down = 90, left = 180, up = 270) so it lines up with Android's
 * SweepGradient; [saturation] and [value] are in [0, 1].
 */
data class Hsv(val hue: Float, val saturation: Float, val value: Float)

/** Wheel position: [hue] in degrees [0, 360) clockwise from +X, [saturation] in [0, 1]. */
data class HueSaturation(val hue: Float, val saturation: Float)

/**
 * Pure, stateless geometry and HSV math for the color wheel. Offsets are relative to
 * the wheel center with +Y pointing down (screen coordinates): hue 0 sits at +X and
 * grows clockwise, saturation is the distance from the center divided by the radius.
 */
object ColorWheelMath {
    const val MAX_BRIGHTNESS = 100

    private const val FULL_TURN = 360f
    private const val SECTOR = 60f
    private const val MAX_CHANNEL = 255f

    /**
     * Wraps any finite hue into [0, 360): -30 becomes 330, 360 and 720 become 0.
     * Non-finite input maps to 0 so callers never propagate NaN into geometry.
     */
    fun normalizeHue(hue: Float): Float {
        if (!hue.isFinite()) return 0f
        val wrapped = hue % FULL_TURN
        val positive = if (wrapped < 0f) wrapped + FULL_TURN else wrapped
        return if (positive >= FULL_TURN || positive == 0f) 0f else positive
    }

    /** Clamps [value] to [0, 1]; NaN maps to 0 and infinities clamp to 0 or 1. */
    fun clampUnit(value: Float): Float = if (value.isNaN()) 0f else value.coerceIn(0f, 1f)

    /**
     * Converts a touch offset from the wheel center into hue and saturation. Points
     * outside the circle clamp to saturation 1 while keeping their angle; the exact
     * center returns saturation 0 with a deterministic hue of 0. A radius <= 0 or
     * non-finite, or non-finite offsets, return the safe center (0, 0) instead of
     * dividing by zero.
     */
    fun pointToHueSaturation(dx: Float, dy: Float, radius: Float): HueSaturation {
        if (!radius.isFinite() || radius <= 0f) return HueSaturation(0f, 0f)
        if (!dx.isFinite() || !dy.isFinite()) return HueSaturation(0f, 0f)
        val distance = hypot(dx, dy)
        if (distance <= 0f || !distance.isFinite()) return HueSaturation(0f, 0f)
        val degrees = Math.toDegrees(kotlin.math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
        return HueSaturation(
            hue = normalizeHue(degrees),
            saturation = clampUnit(distance / radius),
        )
    }

    /** Horizontal marker offset from the center: saturation * radius * cos(hue). */
    fun markerX(hue: Float, saturation: Float, radius: Float): Float {
        val distance = markerDistance(saturation, radius)
        return distance * cos(Math.toRadians(normalizeHue(hue).toDouble())).toFloat()
    }

    /** Vertical marker offset from the center: saturation * radius * sin(hue), down positive. */
    fun markerY(hue: Float, saturation: Float, radius: Float): Float {
        val distance = markerDistance(saturation, radius)
        return distance * sin(Math.toRadians(normalizeHue(hue).toDouble())).toFloat()
    }

    private fun markerDistance(saturation: Float, radius: Float): Float {
        if (!radius.isFinite() || radius <= 0f) return 0f
        return clampUnit(saturation) * radius
    }

    /**
     * Converts HSV to opaque ARGB. Hue wraps into [0, 360), saturation and value clamp
     * to [0, 1], and every channel rounds half up as trunc(channel * 255 + 0.5).
     */
    fun hsvToArgb(hue: Float, saturation: Float, value: Float): Int {
        val normalizedHue = normalizeHue(hue)
        val s = clampUnit(saturation)
        val v = clampUnit(value)
        val sectorPosition = normalizedHue / SECTOR
        val whole = floor(sectorPosition)
        val sector = whole.toInt() % 6
        val f = sectorPosition - whole
        val p = v * (1f - s)
        val q = v * (1f - s * f)
        val t = v * (1f - s * (1f - f))
        val r: Float
        val g: Float
        val b: Float
        when (sector) {
            0 -> {
                r = v
                g = t
                b = p
            }
            1 -> {
                r = q
                g = v
                b = p
            }
            2 -> {
                r = p
                g = v
                b = t
            }
            3 -> {
                r = p
                g = q
                b = v
            }
            4 -> {
                r = t
                g = p
                b = v
            }
            else -> {
                r = v
                g = p
                b = q
            }
        }
        return (0xFF shl 24) or
            (channelToByte(r) shl 16) or
            (channelToByte(g) shl 8) or
            channelToByte(b)
    }

    private fun channelToByte(channel: Float): Int =
        (channel * MAX_CHANNEL + 0.5f).toInt().coerceIn(0, 255)

    /** Canonical uppercase #RRGGBB for HSV, formatted through [HexColor.format]. */
    fun hsvToHex(hue: Float, saturation: Float, value: Float): String =
        HexColor.format(hsvToArgb(hue, saturation, value))

    /**
     * Parses a strict #RRGGBB through [HexColor.toArgb]; anything HexColor rejects
     * returns null. V is max/255, S is 0 when V is 0 else (max - min)/max, and H is in
     * degrees consistent with [hsvToHex] so valid colors round-trip exactly.
     */
    fun hexToHsv(hex: String?): Hsv? {
        val argb = HexColor.toArgb(hex) ?: return null
        val r = ((argb shr 16) and 0xFF) / MAX_CHANNEL
        val g = ((argb shr 8) and 0xFF) / MAX_CHANNEL
        val b = (argb and 0xFF) / MAX_CHANNEL
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val delta = max - min
        val value = max
        val saturation = if (max <= 0f) 0f else delta / max
        val hue = if (delta <= 0f) {
            0f
        } else {
            val raw = when (max) {
                r -> SECTOR * ((g - b) / delta)
                g -> SECTOR * ((b - r) / delta + 2f)
                else -> SECTOR * ((r - g) / delta + 4f)
            }
            normalizeHue(raw)
        }
        return Hsv(hue, saturation, value)
    }

    /** SeekBar brightness 0..100 to value 0..1; out-of-range input clamps to 0 or 100. */
    fun brightnessToValue(brightness: Int): Float =
        brightness.coerceIn(0, MAX_BRIGHTNESS) / MAX_BRIGHTNESS.toFloat()

    /** Value 0..1 to SeekBar 0..100 rounding to nearest; non-finite maps to 0. */
    fun valueToBrightness(value: Float): Int = (clampUnit(value) * MAX_BRIGHTNESS).roundToInt()
}
