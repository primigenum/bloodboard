package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ColorWheelMathTest {

    private val hueTolerance = 1e-3f

    @Test
    fun cardinalPointsMapToClockwiseHuesStartingAtRight() {
        val radius = 100f
        val right = ColorWheelMath.pointToHueSaturation(radius, 0f, radius)
        assertEquals(0f, right.hue, hueTolerance)
        assertEquals(1f, right.saturation, 1e-6f)

        val down = ColorWheelMath.pointToHueSaturation(0f, radius, radius)
        assertEquals(90f, down.hue, hueTolerance)
        assertEquals(1f, down.saturation, 1e-6f)

        val left = ColorWheelMath.pointToHueSaturation(-radius, 0f, radius)
        assertEquals(180f, left.hue, hueTolerance)
        assertEquals(1f, left.saturation, 1e-6f)

        val up = ColorWheelMath.pointToHueSaturation(0f, -radius, radius)
        assertEquals(270f, up.hue, hueTolerance)
        assertEquals(1f, up.saturation, 1e-6f)

        assertEquals(45f, ColorWheelMath.pointToHueSaturation(50f, 50f, radius).hue, hueTolerance)
        assertEquals(135f, ColorWheelMath.pointToHueSaturation(-50f, 50f, radius).hue, hueTolerance)
        assertEquals(225f, ColorWheelMath.pointToHueSaturation(-50f, -50f, radius).hue, hueTolerance)
        assertEquals(315f, ColorWheelMath.pointToHueSaturation(50f, -50f, radius).hue, hueTolerance)
    }

    @Test
    fun centerGivesZeroSaturationAndDeterministicHue() {
        val center = ColorWheelMath.pointToHueSaturation(0f, 0f, 100f)
        assertEquals(0f, center.hue, 0f)
        assertEquals(0f, center.saturation, 0f)

        val nearCenter = ColorWheelMath.pointToHueSaturation(0.001f, 0f, 100f)
        assertEquals(0f, nearCenter.hue, hueTolerance)
        assertTrue(nearCenter.saturation > 0f && nearCenter.saturation < 0.001f)
    }

    @Test
    fun distanceFromCenterMapsLinearlyToSaturation() {
        val half = ColorWheelMath.pointToHueSaturation(50f, 0f, 100f)
        assertEquals(0f, half.hue, hueTolerance)
        assertEquals(0.5f, half.saturation, 1e-6f)

        val quarter = ColorWheelMath.pointToHueSaturation(0f, 25f, 100f)
        assertEquals(90f, quarter.hue, hueTolerance)
        assertEquals(0.25f, quarter.saturation, 1e-6f)

        val diagonal = ColorWheelMath.pointToHueSaturation(30f, 40f, 100f)
        assertEquals(53.1301f, diagonal.hue, 1e-2f)
        assertEquals(0.5f, diagonal.saturation, 1e-6f)
    }

    @Test
    fun pointsOutsideCircleClampToEdgeWithSameAngle() {
        val beyondRight = ColorWheelMath.pointToHueSaturation(300f, 0f, 100f)
        assertEquals(0f, beyondRight.hue, hueTolerance)
        assertEquals(1f, beyondRight.saturation, 0f)

        val beyondDown = ColorWheelMath.pointToHueSaturation(0f, 250f, 100f)
        assertEquals(90f, beyondDown.hue, hueTolerance)
        assertEquals(1f, beyondDown.saturation, 0f)

        val beyondDiagonal = ColorWheelMath.pointToHueSaturation(-300f, -400f, 100f)
        assertEquals(233.1301f, beyondDiagonal.hue, 1e-2f)
        assertEquals(1f, beyondDiagonal.saturation, 0f)
    }

    @Test
    fun nonPositiveOrInvalidRadiusFallsBackToSafeCenter() {
        for (radius in listOf(0f, -1f, -100f, Float.NaN, Float.POSITIVE_INFINITY)) {
            val hs = ColorWheelMath.pointToHueSaturation(40f, 30f, radius)
            assertEquals(0f, hs.hue, 0f)
            assertEquals(0f, hs.saturation, 0f)
        }
    }

    @Test
    fun markerPositionsFollowSameConvention() {
        val radius = 100f
        assertEquals(100f, ColorWheelMath.markerX(0f, 1f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerY(0f, 1f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerX(90f, 1f, radius), 1e-4f)
        assertEquals(100f, ColorWheelMath.markerY(90f, 1f, radius), 1e-4f)
        assertEquals(-100f, ColorWheelMath.markerX(180f, 1f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerY(180f, 1f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerX(270f, 1f, radius), 1e-4f)
        assertEquals(-100f, ColorWheelMath.markerY(270f, 1f, radius), 1e-4f)

        assertEquals(50f, ColorWheelMath.markerX(0f, 0.5f, radius), 1e-4f)
        assertEquals(50f, ColorWheelMath.markerY(90f, 0.5f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerX(123f, 0f, radius), 0f)
        assertEquals(0f, ColorWheelMath.markerY(123f, 0f, radius), 0f)
    }

    @Test
    fun markerClampsSaturationAndHandlesNonPositiveRadius() {
        val radius = 100f
        assertEquals(100f, ColorWheelMath.markerX(0f, 2f, radius), 1e-4f)
        assertEquals(0f, ColorWheelMath.markerX(0f, -1f, radius), 0f)
        assertEquals(0f, ColorWheelMath.markerY(90f, -1f, radius), 0f)
        assertEquals(100f, ColorWheelMath.markerY(90f, 1.5f, radius), 1e-4f)
        for (invalid in listOf(0f, -5f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertEquals(0f, ColorWheelMath.markerX(30f, 1f, invalid), 0f)
            assertEquals(0f, ColorWheelMath.markerY(30f, 1f, invalid), 0f)
        }
    }

    @Test
    fun markerAndPointConversionsRoundTrip() {
        val radius = 120f
        val hues = listOf(0f, 30f, 60f, 90f, 135f, 180f, 225f, 270f, 315f, 359f)
        val saturations = listOf(0f, 0.25f, 0.5f, 0.75f, 1f)
        for (hue in hues) {
            for (saturation in saturations) {
                val x = ColorWheelMath.markerX(hue, saturation, radius)
                val y = ColorWheelMath.markerY(hue, saturation, radius)
                assertEquals(
                    "distance hue=$hue sat=$saturation",
                    saturation * radius,
                    kotlin.math.hypot(x, y),
                    1e-3f,
                )
                val back = ColorWheelMath.pointToHueSaturation(x, y, radius)
                assertEquals("sat hue=$hue sat=$saturation", saturation, back.saturation, 1e-4f)
                val expectedHue = if (saturation == 0f) 0f else hue
                assertEquals("hue hue=$hue sat=$saturation", expectedHue, back.hue, 0.05f)
            }
        }
    }

    @Test
    fun hsvToArgbFixedCases() {
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(0f, 1f, 1f))
        assertEquals(0xFFFFFF00.toInt(), ColorWheelMath.hsvToArgb(60f, 1f, 1f))
        assertEquals(0xFF00FF00.toInt(), ColorWheelMath.hsvToArgb(120f, 1f, 1f))
        assertEquals(0xFF00FFFF.toInt(), ColorWheelMath.hsvToArgb(180f, 1f, 1f))
        assertEquals(0xFF0000FF.toInt(), ColorWheelMath.hsvToArgb(240f, 1f, 1f))
        assertEquals(0xFFFF00FF.toInt(), ColorWheelMath.hsvToArgb(300f, 1f, 1f))
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(360f, 1f, 1f))
        assertEquals(0xFF000000.toInt(), ColorWheelMath.hsvToArgb(120f, 1f, 0f))
        assertEquals(0xFFFFFFFF.toInt(), ColorWheelMath.hsvToArgb(120f, 0f, 1f))

        assertEquals(0xFFFF8000.toInt(), ColorWheelMath.hsvToArgb(30f, 1f, 1f))
        assertEquals(0xFFFF8080.toInt(), ColorWheelMath.hsvToArgb(0f, 0.5f, 1f))
        assertEquals(0xFF6699CC.toInt(), ColorWheelMath.hsvToArgb(210f, 0.5f, 0.8f))
        assertEquals(0xFF3366CC.toInt(), ColorWheelMath.hsvToArgb(220f, 0.75f, 0.8f))
    }

    @Test
    fun hsvToHexEmitsCanonicalUppercaseHex() {
        assertEquals("#FF0000", ColorWheelMath.hsvToHex(0f, 1f, 1f))
        assertEquals("#FFFF00", ColorWheelMath.hsvToHex(60f, 1f, 1f))
        assertEquals("#00FF00", ColorWheelMath.hsvToHex(120f, 1f, 1f))
        assertEquals("#00FFFF", ColorWheelMath.hsvToHex(180f, 1f, 1f))
        assertEquals("#0000FF", ColorWheelMath.hsvToHex(240f, 1f, 1f))
        assertEquals("#FF00FF", ColorWheelMath.hsvToHex(300f, 1f, 1f))
        assertEquals("#000000", ColorWheelMath.hsvToHex(0f, 0f, 0f))
        assertEquals("#000000", ColorWheelMath.hsvToHex(0f, 1f, -1f))
        assertEquals("#FFFFFF", ColorWheelMath.hsvToHex(0f, 0f, 1f))
        assertEquals("#FFFFFF", ColorWheelMath.hsvToHex(0f, 0f, 5f))
        assertEquals("#FF8000", ColorWheelMath.hsvToHex(30f, 1f, 1f))
        assertEquals("#6699CC", ColorWheelMath.hsvToHex(210f, 0.5f, 0.8f))
        assertEquals("#3366CC", ColorWheelMath.hsvToHex(220f, 0.75f, 0.8f))
        assertEquals("#FF0000", ColorWheelMath.hsvToHex(-360f, 1f, 1f))
    }

    @Test
    fun hsvClampsHueSaturationAndValue() {
        assertEquals(0xFFFF0080.toInt(), ColorWheelMath.hsvToArgb(-30f, 1f, 1f))
        assertEquals(
            ColorWheelMath.hsvToArgb(330f, 1f, 1f),
            ColorWheelMath.hsvToArgb(-30f, 1f, 1f),
        )
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(360f, 1f, 1f))
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(720f, 1f, 1f))
        assertEquals(0xFFFF8000.toInt(), ColorWheelMath.hsvToArgb(750f, 1f, 1f))
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(0f, 1.5f, 1f))
        assertEquals(0xFFFFFFFF.toInt(), ColorWheelMath.hsvToArgb(0f, -0.5f, 1f))
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(0f, 1f, 2f))
        assertEquals(0xFF000000.toInt(), ColorWheelMath.hsvToArgb(0f, 1f, -1f))
        assertEquals(0xFFFF0000.toInt(), ColorWheelMath.hsvToArgb(Float.NaN, 1f, 1f))
        assertEquals(0xFFFFFFFF.toInt(), ColorWheelMath.hsvToArgb(0f, Float.NaN, 1f))
        assertEquals(0xFF000000.toInt(), ColorWheelMath.hsvToArgb(0f, 1f, Float.NaN))
    }

    @Test
    fun normalizeHueWrapsIntoZeroUntil360() {
        assertEquals(330f, ColorWheelMath.normalizeHue(-30f), hueTolerance)
        assertEquals(0f, ColorWheelMath.normalizeHue(360f), 0f)
        assertEquals(0f, ColorWheelMath.normalizeHue(720f), 0f)
        assertEquals(0f, ColorWheelMath.normalizeHue(-360f), 0f)
        assertEquals(0f, ColorWheelMath.normalizeHue(0f), 0f)
        assertEquals(359.5f, ColorWheelMath.normalizeHue(-0.5f), hueTolerance)
        assertEquals(359.5f, ColorWheelMath.normalizeHue(359.5f), hueTolerance)
        assertEquals(5f, ColorWheelMath.normalizeHue(725f), hueTolerance)
        assertEquals(0f, ColorWheelMath.normalizeHue(Float.NaN), 0f)
        assertEquals(0f, ColorWheelMath.normalizeHue(Float.POSITIVE_INFINITY), 0f)
        assertEquals(0f, ColorWheelMath.normalizeHue(Float.NEGATIVE_INFINITY), 0f)
    }

    @Test
    fun clampUnitSanitizesRangeAndNonFinite() {
        assertEquals(0f, ColorWheelMath.clampUnit(-1f), 0f)
        assertEquals(0.25f, ColorWheelMath.clampUnit(0.25f), 0f)
        assertEquals(1f, ColorWheelMath.clampUnit(3f), 0f)
        assertEquals(0f, ColorWheelMath.clampUnit(Float.NaN), 0f)
        assertEquals(0f, ColorWheelMath.clampUnit(Float.NEGATIVE_INFINITY), 0f)
        assertEquals(1f, ColorWheelMath.clampUnit(Float.POSITIVE_INFINITY), 0f)
    }

    @Test
    fun brightnessMapsToValueAndBackExactlyAtFixedStops() {
        assertEquals(0f, ColorWheelMath.brightnessToValue(0), 0f)
        assertEquals(0.5f, ColorWheelMath.brightnessToValue(50), 0f)
        assertEquals(1f, ColorWheelMath.brightnessToValue(100), 0f)
        assertEquals(0f, ColorWheelMath.brightnessToValue(-10), 0f)
        assertEquals(1f, ColorWheelMath.brightnessToValue(150), 0f)

        assertEquals(0, ColorWheelMath.valueToBrightness(0f))
        assertEquals(50, ColorWheelMath.valueToBrightness(0.5f))
        assertEquals(100, ColorWheelMath.valueToBrightness(1f))
        assertEquals(33, ColorWheelMath.valueToBrightness(0.333f))
        assertEquals(34, ColorWheelMath.valueToBrightness(0.335f))
        assertEquals(0, ColorWheelMath.valueToBrightness(-1f))
        assertEquals(100, ColorWheelMath.valueToBrightness(2f))
        assertEquals(0, ColorWheelMath.valueToBrightness(Float.NaN))
        for (brightness in 0..100) {
            assertEquals(
                brightness,
                ColorWheelMath.valueToBrightness(ColorWheelMath.brightnessToValue(brightness)),
            )
        }
    }

    @Test
    fun hexToHsvParsesValidColors() {
        assertEquals(Hsv(0f, 1f, 1f), ColorWheelMath.hexToHsv("#FF0000"))
        assertEquals(Hsv(120f, 1f, 1f), ColorWheelMath.hexToHsv("#00FF00"))
        assertEquals(Hsv(240f, 1f, 1f), ColorWheelMath.hexToHsv("#0000FF"))
        assertEquals(Hsv(0f, 0f, 1f), ColorWheelMath.hexToHsv("#FFFFFF"))
        assertEquals(Hsv(0f, 0f, 0f), ColorWheelMath.hexToHsv("#000000"))
        assertEquals(Hsv(0f, 0f, 128f / 255f), ColorWheelMath.hexToHsv("#808080"))
        assertEquals(Hsv(0f, 1f, 1f), ColorWheelMath.hexToHsv("#ff0000"))

        val blueish = ColorWheelMath.hexToHsv("#3366CC")
        assertNotNull(blueish)
        assertEquals(220f, blueish!!.hue, 0.01f)
        assertEquals(0.75f, blueish.saturation, 1e-4f)
        assertEquals(0.8f, blueish.value, 1e-5f)

        val orange = ColorWheelMath.hexToHsv("#FF8000")
        assertEquals(30.1176f, orange!!.hue, 0.01f)
        assertEquals(1f, orange.saturation, 1e-5f)
        assertEquals(1f, orange.value, 0f)
    }

    @Test
    fun hexToHsvRejectsInvalidHex() {
        val invalid = listOf(
            null,
            "",
            "   ",
            "#12345",
            "#1234567",
            "#GGGGGG",
            "3366CC",
            "#3366CCAA",
            " #3366CC",
            "#3366CC ",
            "#336 6CC",
            "red",
            "#3366C",
            "#-12345",
            "0x3366CC",
        )
        for (raw in invalid) {
            assertNull("expected null for [$raw]", ColorWheelMath.hexToHsv(raw))
        }
        assertNotNull(ColorWheelMath.hexToHsv("#3366CC"))
    }

    @Test
    fun hexToHsvRoundTripsThroughHsvToHex() {
        val colors = listOf(
            "#FF0000",
            "#00FF00",
            "#0000FF",
            "#3366CC",
            "#FFFFFF",
            "#000000",
            "#808080",
            "#FF8000",
            "#FFFF00",
            "#00FFFF",
            "#FF00FF",
            "#123456",
            "#ABCDEF",
            "#010203",
            "#FEDCBA",
            "#FF00AA",
        )
        for (hex in colors) {
            val hsv = ColorWheelMath.hexToHsv(hex)
            assertNotNull(hex, hsv)
            assertEquals(hex, ColorWheelMath.hsvToHex(hsv!!.hue, hsv.saturation, hsv.value))
        }
    }

    @Test
    fun cardinalWheelPointsMapToExpectedHexAtFullBrightness() {
        val radius = 100f
        val cases = listOf(
            Triple(radius, 0f, "#FF0000"),
            Triple(0f, radius, "#80FF00"),
            Triple(-radius, 0f, "#00FFFF"),
            Triple(0f, -radius, "#8000FF"),
        )
        for ((dx, dy, expected) in cases) {
            val hs = ColorWheelMath.pointToHueSaturation(dx, dy, radius)
            assertEquals(expected, ColorWheelMath.hsvToHex(hs.hue, hs.saturation, 1f))
        }
    }
}
