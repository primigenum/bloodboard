package primigenum.blood.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EnterKeyLabelTest {

    private val layouts = listOf(
        LayoutRegistry.QWERTY_ES,
        LayoutRegistry.QWERTY_EN,
        LayoutRegistry.JCYUKEN,
    )
    private val pages = listOf(
        Layer.LETTERS to 1,
        Layer.SYMBOLS to 1,
        Layer.SYMBOLS to 2,
    )
    private val densities = listOf(1f, 1.5f, 2f, 2.625f, 3f)
    private val widthDps = listOf(320f, 360f, 411f, 440f, 488f)
    private val label = KeyboardLayout.LABEL_ENTER

    // The label font is monospace; 0.62em per glyph is a close estimate for layout tests.
    private fun measuredWidth(text: String, baseSize: Float): Float =
        text.length * 0.62f * baseSize

    private fun metricsFor(theme: KeyboardTheme, density: Float): KeyboardMetrics = when (theme) {
        KeyboardTheme.BLOOD -> BloodKeyboardMetrics.toMetrics(density)
        KeyboardTheme.CLASSIC -> KeyboardMetrics(
            rowHeight = 46f * density,
            stripHeight = 48f * density,
            paddingX = 6f * density,
            paddingTop = 8f * density,
            paddingBottom = 8f * density,
            gapX = 10f * density,
            gapY = 16f * density,
        )
    }

    private fun enterKey(
        metrics: KeyboardMetrics,
        width: Float,
        height: Float,
        layer: Layer,
        page: Int,
        layoutId: String,
        showLanguageKey: Boolean,
    ): PositionedKey = KeyboardLayout.keyboardLayout(
        layer = layer,
        width = width,
        height = height,
        bottomInset = 0f,
        metrics = metrics,
        symbolsPage = page,
        layoutId = layoutId,
        showLanguageKey = showLanguageKey,
    ).first { it.key.action == KeyAction.ENTER }

    private fun inside(inner: KeyRect, outer: KeyRect, epsilon: Float = 0.01f): Boolean =
        inner.left >= outer.left - epsilon && inner.right <= outer.right + epsilon &&
            inner.top >= outer.top - epsilon && inner.bottom <= outer.bottom + epsilon

    /** Exact containment in the rounded-rectangle path used by the ROUND key shape. */
    private fun insideRoundedRect(rect: KeyRect, x: Float, y: Float): Boolean {
        val radius = minOf(rect.width, rect.height) / 2f
        val innerLeft = rect.left + radius
        val innerRight = rect.right - radius
        val innerTop = rect.top + radius
        val innerBottom = rect.bottom - radius
        val dx = when {
            x < innerLeft -> innerLeft - x
            x > innerRight -> x - innerRight
            else -> 0f
        }
        val dy = when {
            y < innerTop -> innerTop - y
            y > innerBottom -> y - innerBottom
            else -> 0f
        }
        return dx * dx + dy * dy <= radius * radius + 0.001f
    }

    private fun assertGearAndLabelFit(
        placed: EnterKeyLabelLayout,
        key: KeyRect,
        density: Float,
        baseSize: Float,
        context: String,
    ) {
        val icon = placed.icon
        val text = placed.text
        assertEquals("$context icon must be square", icon.width, icon.height, 0.001f)
        assertTrue("$context icon size ${icon.width}", icon.width > 0f)
        assertTrue("$context icon inside key $icon / $key", inside(icon, key))
        assertTrue("$context text inside key $text / $key", inside(text, key))
        assertTrue(
            "$context textSize ${placed.textSize}",
            placed.textSize >= EnterKeyLabel.MIN_TEXT_DP * density - 0.01f,
        )
        assertTrue("$context textSize <= base", placed.textSize <= baseSize + 0.01f)
        assertTrue("$context text width ${text.width}", text.width > 0f)
        if (placed.stacked) {
            assertTrue("$context stacked icon above text", icon.bottom <= text.top + 0.001f)
            assertTrue(
                "$context stacked gap ${text.top - icon.bottom}",
                text.top - icon.bottom >= EnterKeyLabel.STACK_GAP_DP * density - 0.01f,
            )
            assertEquals("$context icon centered", key.centerX, icon.centerX, 0.01f)
            assertEquals("$context text centered", key.centerX, text.centerX, 0.01f)
            assertEquals(
                "$context stacked group centered",
                key.centerY,
                (icon.top + text.bottom) / 2f,
                0.01f,
            )
            assertTrue(
                "$context stacked text inside key width",
                text.left >= key.left - 0.01f && text.right <= key.right + 0.01f,
            )
            // At the 8sp floor an extremely long label may use the side padding down to the key edge.
            if (text.width <= key.width - 2f * EnterKeyLabel.PADDING_X_DP * density + 0.01f) {
                assertTrue(
                    "$context stacked text inside padded width",
                    text.left >= key.left + EnterKeyLabel.PADDING_X_DP * density - 0.01f,
                )
                assertTrue(
                    "$context stacked text inside padded width",
                    text.right <= key.right - EnterKeyLabel.PADDING_X_DP * density + 0.01f,
                )
            }
        } else {
            assertTrue("$context icon left of text", icon.right <= text.left + 0.001f)
            assertTrue(
                "$context side gap ${text.left - icon.right}",
                text.left - icon.right >= EnterKeyLabel.ICON_TEXT_GAP_DP * density - 0.01f,
            )
            assertEquals("$context icon vertically centered", key.centerY, icon.centerY, 0.01f)
            assertEquals("$context text vertically centered", key.centerY, text.centerY, 0.01f)
            assertEquals(
                "$context side group centered",
                key.centerX,
                (icon.left + text.right) / 2f,
                0.01f,
            )
            assertTrue(
                "$context side icon inside padded width",
                icon.left >= key.left + EnterKeyLabel.PADDING_X_DP * density - 0.01f,
            )
            assertTrue(
                "$context side text inside padded width",
                text.right <= key.right - EnterKeyLabel.PADDING_X_DP * density + 0.01f,
            )
        }
    }

    @Test
    fun gearAndLabelFitEveryLayoutLayerPageThemeDensityWidthAndShape() {
        var checked = 0
        for (density in densities) {
            for (theme in KeyboardTheme.entries) {
                val metrics = metricsFor(theme, density)
                val baseSize = 14f * density
                val measured = measuredWidth(label, baseSize)
                for (widthDp in widthDps) {
                    val width = widthDp * density
                    for (layoutId in layouts) {
                        for (showLanguageKey in listOf(true, false)) {
                            val height = KeyboardLayout.desiredHeight(
                                metrics, layoutId, showLanguageKey,
                            ).toFloat()
                            for ((layer, page) in pages) {
                                val enter = enterKey(
                                    metrics,
                                    width,
                                    height,
                                    layer,
                                    page,
                                    layoutId,
                                    showLanguageKey,
                                )
                                val placed = EnterKeyLabel.layout(
                                    enter.rect,
                                    measured,
                                    baseSize,
                                    density,
                                )
                                val context = "$theme d=$density w=$widthDp $layoutId " +
                                    "${showLanguageKey} $layer/$page"
                                assertGearAndLabelFit(placed, enter.rect, density, baseSize, context)
                                for (shape in KeyShape.entries) {
                                    val activeShape = KeyShape.forTheme(theme, shape)
                                    assertEquals(shape, activeShape)
                                    if (activeShape == KeyShape.ROUND) {
                                        val icon = placed.icon
                                        val text = placed.text
                                        assertTrue(
                                            "$context round icon TL",
                                            insideRoundedRect(enter.rect, icon.left, icon.top),
                                        )
                                        assertTrue(
                                            "$context round icon TR",
                                            insideRoundedRect(enter.rect, icon.right, icon.top),
                                        )
                                        assertTrue(
                                            "$context round icon BL",
                                            insideRoundedRect(enter.rect, icon.left, icon.bottom),
                                        )
                                        assertTrue(
                                            "$context round icon BR",
                                            insideRoundedRect(enter.rect, icon.right, icon.bottom),
                                        )
                                        assertTrue(
                                            "$context round text center",
                                            insideRoundedRect(enter.rect, text.centerX, text.centerY),
                                        )
                                        assertTrue(
                                            "$context round text left",
                                            insideRoundedRect(enter.rect, text.left, text.centerY),
                                        )
                                        assertTrue(
                                            "$context round text right",
                                            insideRoundedRect(enter.rect, text.right, text.centerY),
                                        )
                                        assertTrue(
                                            "$context round text top",
                                            insideRoundedRect(enter.rect, text.centerX, text.top),
                                        )
                                        assertTrue(
                                            "$context round text bottom",
                                            insideRoundedRect(enter.rect, text.centerX, text.bottom),
                                        )
                                    }
                                    checked++
                                }
                            }
                        }
                    }
                }
            }
        }
        assertTrue("expected many shape checks, got $checked", checked >= 15 * 2 * 3 * 3 * 2 * 3)
    }

    @Test
    fun standardWidthKeepsGearBesideLabelAtReadableSize() {
        val density = 2.625f
        val metrics = BloodKeyboardMetrics.toMetrics(density)
        val width = 488f * density
        val height = KeyboardLayout.desiredHeight(metrics).toFloat()
        val enter = enterKey(
            metrics, width, height, Layer.LETTERS, 1, LayoutRegistry.QWERTY_ES, true,
        )
        val baseSize = 14f * density
        val placed = EnterKeyLabel.layout(
            enter.rect,
            measuredWidth(label, baseSize),
            baseSize,
            density,
        )
        assertFalse(placed.stacked)
        assertTrue(placed.textSize >= EnterKeyLabel.MIN_READABLE_DP * density - 0.01f)
        assertGearAndLabelFit(placed, enter.rect, density, baseSize, "488dp blood")
    }

    @Test
    fun narrowKeyStacksGearAboveLabelInsteadOfShrinkingIt() {
        val density = 2.625f
        val metrics = BloodKeyboardMetrics.toMetrics(density)
        val width = 320f * density
        val height = KeyboardLayout.desiredHeight(metrics).toFloat()
        val enter = enterKey(
            metrics, width, height, Layer.LETTERS, 1, LayoutRegistry.QWERTY_ES, true,
        )
        val baseSize = 14f * density
        val placed = EnterKeyLabel.layout(
            enter.rect,
            measuredWidth(label, baseSize),
            baseSize,
            density,
        )
        assertTrue(placed.stacked)
        assertGearAndLabelFit(placed, enter.rect, density, baseSize, "320dp blood")
    }

    @Test
    fun longLabelStacksAndStaysInsideKey() {
        val density = 2.625f
        val baseSize = 14f * density
        val key = KeyRect(0f, 0f, 55f * density, 56f * density)
        val longLabel = "Introducir"
        val placed = EnterKeyLabel.layout(
            key,
            measuredWidth(longLabel, baseSize),
            baseSize,
            density,
        )
        assertTrue(placed.stacked)
        assertGearAndLabelFit(placed, key, density, baseSize, "long label")
    }

    @Test
    fun layoutIntoReusesTheSameHolderForDifferentKeys() {
        val density = 2f
        val baseSize = 14f * density
        val holder = EnterKeyLabelLayout()
        val wide = KeyRect(0f, 0f, 80f * density, 56f * density)
        EnterKeyLabel.layoutInto(
            holder, wide.left, wide.top, wide.width, wide.height,
            measuredWidth(label, baseSize), baseSize, density,
        )
        assertFalse(holder.stacked)
        val wideIcon = holder.icon
        val narrow = KeyRect(100f * density, 10f * density, 141f * density, 66f * density)
        EnterKeyLabel.layoutInto(
            holder, narrow.left, narrow.top, narrow.width, narrow.height,
            measuredWidth(label, baseSize), baseSize, density,
        )
        assertTrue(holder.stacked)
        assertTrue(holder.icon != wideIcon)
        assertTrue(inside(holder.icon, narrow))
        assertGearAndLabelFit(holder, narrow, density, baseSize, "reused holder")
    }

    @Test
    fun degenerateRectsAndInputsProduceZeroSizeWithoutCrashing() {
        val zero = KeyRect(0f, 0f, 0f, 0f)
        val placed = EnterKeyLabel.layout(zero, 100f, 36.75f, 2.625f)
        assertEquals(0f, placed.icon.width, 0.001f)
        assertEquals(0f, placed.text.width, 0.001f)
        assertFalse(placed.stacked)

        val rect = KeyRect(10f, 20f, 110f, 120f)
        val noText = EnterKeyLabel.layout(rect, 0f, 36.75f, 2.625f)
        assertEquals(0f, noText.icon.width, 0.001f)
        val noDensity = EnterKeyLabel.layout(rect, 50f, 36.75f, 0f)
        assertEquals(0f, noDensity.icon.width, 0.001f)
        val noBase = EnterKeyLabel.layout(rect, 50f, 0f, 2.625f)
        assertEquals(0f, noBase.icon.width, 0.001f)
    }
}
