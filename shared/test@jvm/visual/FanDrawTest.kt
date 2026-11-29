package org.meshtastic.aether.visual

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class FanDrawTest {
    private fun render(content: DrawScope.() -> Unit): ImageBitmap {
        val image = ImageBitmap(SIDE, SIDE)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(SIDE.toFloat(), SIDE.toFloat()), content)
        return image
    }

    // The fan batch replaces one tinted sprite draw per halo; it must look the same.
    @Test
    fun `a batched halo matches the halo drawn on its own`() {
        val sprite = haloSprite()
        val tint = Color(0.2f, 0.8f, 0.4f)
        val batch = FanBatch()
        batch.begin()
        batch.add(50f, 50f, 30f, tint.copy(alpha = 0.6f).toArgb())
        batch.finish()
        val paint = Paint().apply { color = Color.White }
        val batched = render { drawFans(batch, paint) }.toPixelMap()
        val single = render { HaloPainter(sprite).draw(this, Offset(50f, 50f), 30f, tint, 0.6f) }.toPixelMap()
        var worst = 0f
        for (y in 0 until SIDE) {
            for (x in 0 until SIDE) {
                val a = batched[x, y]
                val b = single[x, y]
                worst = maxOf(worst, abs(a.red * a.alpha - b.red * b.alpha), abs(a.green * a.alpha - b.green * b.alpha))
                worst = maxOf(worst, abs(a.alpha - b.alpha))
            }
        }
        assertTrue(worst < 0.03f, "largest difference $worst")
        val centre = batched[50, 50]
        assertTrue(centre.alpha > 0.5f && centre.green > centre.red, "centre $centre")
        assertTrue(batched[5, 5].alpha == 0f, "outside the disc stays clear")
    }

    @Test
    fun `discs left over from a fuller frame draw nothing`() {
        val sprite = haloSprite()
        val batch = FanBatch()
        batch.begin()
        batch.add(20f, 20f, 15f, Color.White.toArgb())
        batch.add(80f, 80f, 15f, Color.White.toArgb())
        batch.finish()
        batch.begin()
        batch.add(20f, 20f, 15f, Color.White.toArgb())
        batch.finish()
        val paint = Paint().apply { color = Color.White }
        val pixels = render { drawFans(batch, paint) }.toPixelMap()
        assertTrue(pixels[20, 20].alpha > 0.5f)
        assertTrue(pixels[80, 80].alpha == 0f)
    }

    @Test
    fun `a frame past one chunk draws the discs of every chunk`() {
        val batch = FanBatch()
        batch.begin()
        repeat(FanBatch.CHUNK) { batch.add(20f, 20f, 15f, Color.White.toArgb()) }
        batch.add(80f, 80f, 15f, Color.White.toArgb())
        batch.finish()
        val paint = Paint().apply { color = Color.White }
        val pixels = render { drawFans(batch, paint) }.toPixelMap()
        assertTrue(pixels[20, 20].alpha > 0.5f)
        assertTrue(pixels[80, 80].alpha > 0.5f)
        assertTrue(pixels[50, 50].alpha == 0f)
    }

    private companion object {
        const val SIDE = 100
    }
}
