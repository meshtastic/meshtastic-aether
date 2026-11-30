package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** A Compose color's 8-bit channels, for tests that check the theme's Compose colors. */
internal fun Color.toRgb(): Rgb = rgbOf(toArgb())

/**
 * The look's color math runs on packed ARGB so it needs no Compose; these hold it to the Compose [Color] math it
 * replaced, value for value, so the scene's pixels stay what they were.
 */
class ColorParityTest {
    private val rnd = Random(7)

    private fun color() = Color(rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256), rnd.nextInt(256))

    @Test
    fun `packing channels matches a compose color`() {
        repeat(CASES) {
            val r = rnd.nextFloat()
            val g = rnd.nextFloat()
            val b = rnd.nextFloat()
            val a = rnd.nextFloat()
            assertEquals(Color(r, g, b, a).toArgb(), DisplayList.argb(r, g, b, a), "$r $g $b $a")
        }
    }

    @Test
    fun `a hue shift matches the compose one`() {
        repeat(CASES) {
            val c = color()
            val hue = rnd.nextDouble(-400.0, 400.0)
            val sat = rnd.nextDouble(0.0, 1.2)
            val value = rnd.nextDouble(0.0, 1.5)
            assertEquals(composeShift(c, hue, sat, value).toArgb(), shiftColor(c.toArgb(), hue, sat, value))
        }
    }

    @Test
    fun `desaturating and cooling and a new alpha match the compose ones`() {
        repeat(CASES) {
            val c = color()
            val sat = rnd.nextDouble(-0.2, 1.2)
            val mix = rnd.nextFloat()
            val alpha = rnd.nextFloat()
            assertEquals(composeDesaturate(c, sat).toArgb(), desaturate(c.toArgb(), sat))
            assertEquals(composeCool(c, mix).toArgb(), cool(c.toArgb(), mix))
            assertEquals(c.copy(alpha = alpha).toArgb(), withAlpha(c.toArgb(), alpha))
        }
    }

    private companion object {
        const val CASES = 20_000

        // The hexcone, as visual-ambient's ColorSpace.kt has it.
        const val HUE_SECTORS = 6.0
        const val SECTOR_DEG = 60.0
        const val FULL_TURN_DEG = 360.0
        const val RED_SECTOR = 0
        const val YELLOW_SECTOR = 1
        const val GREEN_SECTOR = 2
        const val CYAN_SECTOR = 3
        const val BLUE_SECTOR = 4
        const val GREY_EPSILON = 1e-12
        val COOL_TINT = Color(0.55f, 0.70f, 1.0f)

        fun composeShift(c: Color, hueDeg: Double, saturation: Double, value: Double): Color {
            val r = c.red.toDouble()
            val g = c.green.toDouble()
            val b = c.blue.toDouble()
            val hi = max(r, max(g, b))
            val lo = min(r, min(g, b))
            val d = hi - lo
            var h = when {
                d < GREY_EPSILON -> 0.0
                hi == r -> ((g - b) / d).mod(HUE_SECTORS)
                hi == g -> (b - r) / d + GREEN_SECTOR
                else -> (r - g) / d + BLUE_SECTOR
            } * SECTOR_DEG
            h = (h + hueDeg).mod(FULL_TURN_DEG)
            val s = (if (hi < GREY_EPSILON) 0.0 else d / hi) * saturation
            val v = hi * value
            val hp = h / SECTOR_DEG
            val chroma = v * s
            val x = chroma * (1 - abs(hp.mod(2.0) - 1))
            val m = v - chroma
            val (r1, g1, b1) = when (hp.toInt()) {
                RED_SECTOR -> Triple(chroma, x, 0.0)
                YELLOW_SECTOR -> Triple(x, chroma, 0.0)
                GREEN_SECTOR -> Triple(0.0, chroma, x)
                CYAN_SECTOR -> Triple(0.0, x, chroma)
                BLUE_SECTOR -> Triple(x, 0.0, chroma)
                else -> Triple(chroma, 0.0, x)
            }
            return Color(
                (r1 + m).toFloat().coerceIn(0f, 1f),
                (g1 + m).toFloat().coerceIn(0f, 1f),
                (b1 + m).toFloat().coerceIn(0f, 1f),
                c.alpha,
            )
        }

        fun composeDesaturate(c: Color, saturation: Double): Color {
            val grey = 0.2126f * c.red + 0.7152f * c.green + 0.0722f * c.blue
            val k = saturation.toFloat().coerceIn(0f, 1f)
            return Color(grey + (c.red - grey) * k, grey + (c.green - grey) * k, grey + (c.blue - grey) * k, c.alpha)
        }

        fun composeCool(c: Color, mix: Float): Color = if (mix <= 0f) {
            c
        } else {
            Color(
                c.red + (COOL_TINT.red - c.red) * mix,
                c.green + (COOL_TINT.green - c.green) * mix,
                c.blue + (COOL_TINT.blue - c.blue) * mix,
                c.alpha,
            )
        }

    }
}
