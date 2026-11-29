package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GradientShaderTest {
    private fun render(content: DrawScope.() -> Unit): PixelMap {
        val image = ImageBitmap(SIDE, SIDE)
        val size = Size(SIDE.toFloat(), SIDE.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size, content)
        return image.toPixelMap()
    }

    private fun shaded(top: Color, bottom: Color, keepBlack: Boolean, haze: Color = Color.Transparent): PixelMap {
        val gradient = assertNotNull(ditheredGradient())
        val paint = gradient.paint
        val backdrop = Backdrop().also {
            it.top = top
            it.bottom = bottom
            it.end = Offset(0f, SIDE.toFloat())
            it.haze = haze
            it.hazeCenter = HAZE_CENTER
            it.hazeRadius = HAZE_RADIUS
            it.keepBlack = keepBlack
        }
        return render {
            paint.shader = gradient.shader(backdrop)
            drawIntoCanvas { it.drawRect(0f, 0f, size.width, size.height, paint) }
        }
    }

    private fun skia(top: Color, bottom: Color, haze: Color = Color.Transparent): PixelMap = render {
        drawRect(Brush.verticalGradient(listOf(top, bottom)))
        val brush = Brush.radialGradient(listOf(haze, Color.Transparent), center = HAZE_CENTER, radius = HAZE_RADIUS)
        drawCircle(brush, radius = HAZE_RADIUS, center = HAZE_CENTER)
    }

    private fun worstDifference(a: PixelMap, b: PixelMap): Int {
        var worst = 0
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                val p = a[x, y]
                val q = b[x, y]
                worst = maxOf(worst, abs(code(p) - code(q)), abs(((p.red - q.red) * 255).roundToInt()))
                worst = maxOf(worst, abs(((p.blue - q.blue) * 255).roundToInt()))
            }
        }
        return worst
    }

    // The haze moved into the shader because Android dithers its own gradients; it must look as Skia's did.
    @Test
    fun `the haze in the shader matches Skia's radial gradient`() {
        val top = Color(0.10f, 0.05f, 0.20f)
        val bottom = Color(0.02f, 0.12f, 0.06f)
        val haze = Color(0.6f, 0.65f, 0.7f, 0.4f)
        val worst = worstDifference(shaded(top, bottom, keepBlack = true, haze = haze), skia(top, bottom, haze))
        assertTrue(worst <= 1, "largest difference $worst code values")
    }

    private fun code(c: Color) = (c.green * 255).roundToInt()

    // The shader replaces Skia's own gradient; past its noise it must be the same gradient.
    @Test
    fun `the shader's gradient matches Skia's to within its dither`() {
        val top = Color(0.10f, 0.05f, 0.20f)
        val bottom = Color(0.02f, 0.12f, 0.06f)
        val worst = worstDifference(shaded(top, bottom, keepBlack = false), skia(top, bottom))
        assertTrue(worst <= 2, "largest difference $worst code values")
    }

    // A row of a band one code value wide must hold both neighbouring values, which is what hides the band.
    @Test
    fun `a gradient too shallow for eight bits is dithered`() {
        val ours = shaded(Color(0f, 10f / 255, 0f), Color(0f, 12f / 255, 0f), keepBlack = false)
        val values = (0 until SIDE).map { code(ours[it, SIDE / 2]) }.toSet()
        assertTrue(values.size >= 2, "one row holds $values")
        val mean = (0 until SIDE).sumOf { code(ours[it, SIDE / 2]) } / SIDE.toDouble()
        assertTrue(abs(mean - 11.0) < 0.5, "mean $mean")
    }

    // The true-black look fades to black; dither near the bottom lit 73% of the pixels an OLED should leave off.
    @Test
    fun `a true black look gets no dither, so its black stays off`() {
        val top = Color(0.04f, 0.04f, 0.05f)
        val ours = shaded(top, Color.Black, keepBlack = true)
        val skia = render { drawRect(Brush.verticalGradient(listOf(top, Color.Black))) }
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                val a = ours[x, y]
                val b = skia[x, y]
                assertTrue(abs(code(a) - code(b)) <= 1, "($x, $y) is ${code(a)}, Skia ${code(b)}")
            }
        }
        for (x in 0 until SIDE) assertEquals(0, code(ours[x, SIDE - 1]) + (ours[x, SIDE - 1].red * 255).roundToInt())
        val row = SIDE * 3 / 4
        assertEquals(1, (0 until SIDE).map { code(ours[it, row]) }.toSet().size, "a row without dither is one value")
    }

    private companion object {
        const val SIDE = 64
        const val HAZE_RADIUS = 40f
        val HAZE_CENTER = Offset(30f, 34f)
    }
}
