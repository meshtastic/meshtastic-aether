package org.meshtastic.aether.theme

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BrightnessTest {
    private fun level(stop: Int) = stop / (Brightness.STEPS + 1f)

    private fun Color.luminance(): Float = red + green + blue

    // The three key levels draw exactly the scenes the three named settings before this slider drew, so a saved level
    // or a migrated setting looks the same as it did.
    @Test
    fun `the key levels draw the dark and default and bright colors at full light`() {
        assertEquals(Brightness.DARK.copy(gain = 1.0), Brightness.light(Brightness.BLACK_UNTIL))
        assertEquals(Brightness.MID, Brightness.light(Brightness.DEFAULT))
        assertEquals(Brightness.BRIGHT, Brightness.light(1f))
    }

    @Test
    fun `below the true-black level the colors hold and the light falls five percent a stop to seventy percent`() {
        assertEquals(0.7, Brightness.light(0f).gain, 1e-6)
        val blackStops = Brightness.stop(Brightness.BLACK_UNTIL)
        for (stop in 1..blackStops) {
            val here = Brightness.light(level(stop))
            assertEquals(Brightness.light(level(stop - 1)).gain + 0.05, here.gain, 1e-6, "stop $stop")
            assertEquals(Brightness.DARK.copy(gain = here.gain), here, "stop $stop")
        }
    }

    // Regression: the background shader once lifted an OLED's black; the bottom of the slider must keep it off.
    @Test
    fun `only the true-black levels keep the field's lower edge black and skip the dither`() {
        for (stop in 0..Brightness.STEPS + 1) {
            val l = Brightness.light(level(stop))
            val black = level(stop) <= Brightness.BLACK_UNTIL
            assertEquals(black, l.keepBlack, "stop $stop")
            if (black) assertEquals(Color.Black, Color(l.backgroundBottom), "stop $stop")
        }
    }

    // One control: each stop up is never darker than the one below, in the field, the haze, the edges and the night.
    @Test
    fun `every stop up is at least as bright as the one below`() {
        for (stop in 1..Brightness.STEPS + 1) {
            val lo = Brightness.light(level(stop - 1))
            val hi = Brightness.light(level(stop))
            for (minute in listOf(2 * 60, 12 * 60)) {
                assertTrue(hi.dim(minute) >= lo.dim(minute) - 1e-9, "stop $stop dim at $minute")
            }
            assertTrue(Color(hi.backgroundTop).luminance() >= Color(lo.backgroundTop).luminance(), "stop $stop top")
            assertTrue(
                Color(hi.backgroundBottom).luminance() >= Color(lo.backgroundBottom).luminance(),
                "stop $stop bottom",
            )
            assertTrue(Color(hi.haze).luminance() >= Color(lo.haze).luminance(), "stop $stop haze")
        }
    }

    @Test
    fun `a blackout turns every pixel off`() {
        val p = Brightness.light(0.65f, blackout = true)
        assertTrue(p.keepBlack)
        assertEquals(0.0, p.dim(12 * 60))
        assertEquals(0.0, p.dim(2 * 60))
        assertFalse(Brightness.light(0.65f).keepBlack)
    }

    @Test
    fun `a level off the ends reads as the nearest end`() {
        assertEquals(0, Brightness.stop(-1f))
        assertEquals(Brightness.STEPS + 1, Brightness.stop(2f))
        assertEquals(Brightness.light(0f), Brightness.light(-1f))
        assertEquals(Brightness.light(1f), Brightness.light(2f))
    }
}
