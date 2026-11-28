package org.meshtastic.aether.theme

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BrightnessTest {
    private fun level(stop: Int) = stop / (Brightness.STEPS + 1f)

    @Test
    fun `the slider runs from OLED night at the bottom through Standard to Projector at the top`() {
        assertEquals(PaletteChoice.OledNight, Brightness.look(0f))
        assertEquals(PaletteChoice.Standard, Brightness.look(0.5f))
        assertEquals(PaletteChoice.Projector, Brightness.look(1f))
        val looks = (0..Brightness.STEPS + 1).map { Brightness.look(level(it)) }
        val order = listOf(PaletteChoice.OledNight, PaletteChoice.Standard, PaletteChoice.Projector)
        assertEquals(looks.sortedBy { order.indexOf(it) }, looks)
        for (choice in PaletteChoice.entries) assertEquals(7, looks.count { it == choice }, choice.name)
    }

    // A look named by --look or saved by an older build starts at full light, on its own third.
    @Test
    fun `each look sits on the slider at full light`() {
        for (choice in PaletteChoice.entries) {
            val preset = Brightness.preset(choice)
            assertEquals(choice, Brightness.look(preset), choice.name)
            assertEquals(1.0, Brightness.gain(preset), 1e-9, choice.name)
            assertEquals(choice.palette, Brightness.palette(preset), choice.name)
        }
        assertEquals(1f, Brightness.preset(PaletteChoice.Projector))
    }

    @Test
    fun `the light falls by five percent a stop down each third to seventy percent`() {
        assertEquals(0.7, Brightness.gain(0f), 1e-9)
        assertEquals(0.7, Brightness.gain(level(7)), 1e-9)
        assertEquals(0.7, Brightness.gain(level(14)), 1e-9)
        for (stop in 1..Brightness.STEPS + 1) {
            if (stop % 7 != 0) {
                assertEquals(Brightness.gain(level(stop - 1)) + 0.05, Brightness.gain(level(stop)), 1e-9, "stop $stop")
            }
        }
    }

    // Regression: an in-between color would leave the standards palette; the slider only scales the light.
    @Test
    fun `every stop keeps the colors of its look and only scales the light`() {
        for (stop in 0..Brightness.STEPS + 1) {
            val p = Brightness.palette(level(stop))
            val look = Brightness.look(level(stop)).palette
            assertEquals(look.copy(gain = p.gain), p, "stop $stop")
            assertEquals(look.dim(12 * 60) * p.gain, p.dim(12 * 60), 1e-9, "stop $stop")
        }
    }

    @Test
    fun `a blackout turns every pixel off`() {
        val p = Brightness.palette(0.65f, blackout = true)
        assertTrue(p.trueBlack)
        assertEquals(0.0, p.dim(12 * 60))
        assertEquals(0.0, p.dim(2 * 60))
    }

    @Test
    fun `a level off the ends reads as the nearest end`() {
        assertEquals(0, Brightness.stop(-1f))
        assertEquals(Brightness.STEPS + 1, Brightness.stop(2f))
    }
}
