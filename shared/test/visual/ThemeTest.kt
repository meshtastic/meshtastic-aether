package org.meshtastic.aether.visual

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import org.meshtastic.aether.HINT_ALPHA
import org.meshtastic.aether.STATUS_ALPHA
import org.meshtastic.aether.theme.Brightness
import org.meshtastic.aether.theme.ambientColorScheme
import org.meshtastic.aether.ui.PANE_OPACITY_MIN
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ThemeTest {
    // Expected hex values are design standards v1.4 section 8.3, the dark role mapping.
    @Test
    fun `the Material scheme uses the standards dark mapping and not the purple defaults`() {
        val s = ambientColorScheme()
        assertEquals(Color(0xFF67EA94), s.primary)
        assertEquals(Color(0xFF0F1017), s.onPrimary)
        assertEquals(Color(0xFF1A1B26), s.surface)
        assertEquals(Color(0xFFFFB4AB), s.error)
        assertEquals(Color(0xFFECEDF3), s.onSurface)
    }

    // visual-ambient's tests draw with these colors as the default level; they must stay the level the app starts at.
    @Test
    fun `the default level is the key level the ambient tests draw with`() {
        val l = Brightness.light(Brightness.DEFAULT)
        assertEquals(Color(0xFF1A1B26), Color(l.backgroundTop))
        assertEquals(Color(0xFF0F1017), Color(l.backgroundBottom))
        assertEquals(Color(0xFFECEDF3), Color(l.haze))
        assertEquals(Color(0xFFB8BAC8), Color(l.edge))
        assertEquals(Color(0xFF67EA94), Color(l.anchor))
        assertEquals(Color(0xFFECEDF3), Color(l.text))
        assertEquals(0.65, l.dimFloor)
        assertEquals(false, l.keepBlack)
        assertEquals(1.0, l.gain)
    }

    // Regression: a 24 h cosine left 0.65 at 21:00 and 0.53 at 05:00, so evenings read as night.
    @Test
    fun `the default level is at full light from seven to twenty two and never leaves its floor`() {
        val std = Brightness.light(Brightness.DEFAULT)
        for (m in 7 * 60..22 * 60) assertEquals(1.0, std.dim(m), 1e-9, "minute $m")
        for (m in 0 until 1440) assertTrue(std.dim(m) >= 0.65 - 1e-9 && std.dim(m) <= 1.0 + 1e-9, "minute $m")
        for (m in 0..5 * 60) assertEquals(0.65, std.dim(m), 1e-9, "minute $m")
    }

    // Smoothstep midpoints are exactly halfway: 23:00 is half way down the 22:00 to 00:00 fade
    // and 06:00 half way up 05:00 to 07:00.
    @Test
    fun `the fade halfway points sit halfway between full light and the floor`() {
        assertEquals(0.825, Brightness.light(Brightness.DEFAULT).dim(23 * 60), 1e-9)
        assertEquals(0.825, Brightness.light(Brightness.DEFAULT).dim(6 * 60), 1e-9)
        assertEquals(0.9, Brightness.light(1f).dim(23 * 60), 1e-9)
        assertEquals(0.625, Brightness.light(Brightness.BLACK_UNTIL).dim(23 * 60), 1e-9)
    }

    // Regression: a step at midnight (a fade written as 00:00 to 05:00 from full light) pops the whole scene.
    @Test
    fun `the dim never jumps from one minute to the next`() {
        for (c in everyStop()) {
            val p = Brightness.light(c)
            for (m in 0 until 1439) assertTrue(abs(p.dim(m + 1) - p.dim(m)) < 0.01, "$c minute $m")
            assertTrue(abs(p.dim(0) - p.dim(1439)) < 0.01, "$c across midnight")
        }
    }

    // Regression: the night dim multiplied an already dark picture to black on a projector
    // (review: Projector floor 0.8).
    @Test
    fun `the top never dims below eighty percent and the true-black level dims deepest`() {
        for (m in 0 until 1440) {
            assertTrue(Brightness.light(1f).dim(m) >= 0.8 - 1e-9)
            assertTrue(
                Brightness.light(Brightness.BLACK_UNTIL).dim(m) <= Brightness.light(Brightness.DEFAULT).dim(m) + 1e-9,
            )
            assertTrue(Brightness.light(Brightness.DEFAULT).dim(m) <= Brightness.light(1f).dim(m) + 1e-9)
        }
        assertEquals(0.8, Brightness.light(1f).dim(2 * 60), 1e-9)
        assertEquals(0.25, Brightness.light(Brightness.BLACK_UNTIL).dim(2 * 60), 1e-9)
    }

    @Test
    fun `the true-black level has a black bottom and the top a brighter field than the default`() {
        assertEquals(Color(0xFF000000), Color(Brightness.light(Brightness.BLACK_UNTIL).backgroundBottom))
        val brightest = Color(Brightness.light(1f).backgroundTop).toRgb().relativeLuminance
        val standard = Color(Brightness.light(Brightness.DEFAULT).backgroundTop).toRgb().relativeLuminance
        assertTrue(brightest > standard)
    }

    // Design standards 9: text and the accent must reach 4.5:1 on the background they sit on.
    @Test
    fun `text and anchor contrast with every background at every level`() {
        for (c in everyStop()) {
            val p = Brightness.light(c)
            for (bg in listOf(Color(p.backgroundTop), Color(p.backgroundBottom))) {
                assertTrue(contrastRatio(Color(p.text).toRgb(), bg.toRgb()) >= 4.5, "$c text")
                assertTrue(contrastRatio(Color(p.anchor).toRgb(), bg.toRgb()) >= 4.5, "$c anchor")
            }
        }
    }

    // Regression: the controls hint drew the scene text at half alpha, 3.96:1 on the true-black field,
    // under the 4.5:1 of design standards 9.
    @Test
    fun `the scene status line and hint keep text contrast at their alpha on every background`() {
        for (c in everyStop()) {
            val p = Brightness.light(c)
            for (bg in listOf(Color(p.backgroundTop), Color(p.backgroundBottom))) {
                for (alpha in listOf(STATUS_ALPHA, HINT_ALPHA)) {
                    val text = Color(p.text).copy(alpha = alpha).compositeOver(bg)
                    assertTrue(contrastRatio(text.toRgb(), bg.toRgb()) >= 4.5, "$c text at $alpha")
                }
            }
        }
    }

    // Settings draws its text on the surface at the pane opacity over the scene; at the least opaque setting
    // the text and the quieter supporting text must still reach 4.5:1 on every background the scene can show.
    @Test
    fun `pane text keeps its contrast at the least opaque pane over every background`() {
        val scheme = ambientColorScheme()
        for (c in everyStop()) {
            val p = Brightness.light(c)
            for (bg in listOf(Color(p.backgroundTop), Color(p.backgroundBottom))) {
                val pane = scheme.surface.copy(alpha = PANE_OPACITY_MIN).compositeOver(bg)
                for (text in listOf(scheme.onSurface, scheme.onSurfaceVariant)) {
                    assertTrue(contrastRatio(text.toRgb(), pane.toRgb()) >= 4.5, "$c ${text.toArgb()}")
                }
            }
        }
    }

    // Regression: a halo sprite with a hard rim or a bright rim shows as a disc instead of a glow.
    @Test
    fun `the halo falls from full at the centre to nothing at the rim and never rises`() {
        assertEquals(1f, haloFalloff(0f), 1e-6f)
        assertEquals(0f, haloFalloff(1f), 1e-6f)
        assertEquals(0f, haloFalloff(1.4f), 1e-6f)
        var prev = 2f
        for (i in 0..20) {
            val v = haloFalloff(i / 20f)
            assertTrue(v <= prev + 1e-6f)
            prev = v
        }
    }

    // Time-of-day offset is a sine zero at 06:00 and 18:00, plus 12 at noon (the design: a small offset).
    @Test
    fun `the time of day hue offset is small and zero at six and eighteen`() {
        assertEquals(0.0, timeHueOffset(360), 1e-9)
        assertEquals(0.0, timeHueOffset(1080), 1e-9)
        assertEquals(12.0, timeHueOffset(720), 1e-9)
        assertTrue((0 until 1440).all { kotlin.math.abs(timeHueOffset(it)) <= 12.0 + 1e-9 })
    }

    // Regression: a hue shift must rotate the hue without changing brightness; zero saturation gives grey.
    @Test
    fun `shifting hue by 120 degrees moves red to green and zero saturation is grey`() {
        val g = Color(shiftColor(Color(1f, 0f, 0f).toArgb(), 120.0, 1.0, 1.0))
        assertEquals(0f, g.red, 1e-5f)
        assertEquals(1f, g.green, 1e-5f)
        assertEquals(0f, g.blue, 1e-5f)
        val grey = Color(shiftColor(Color(0.2f, 0.4f, 0.8f).toArgb(), 0.0, 0.0, 1.0))
        assertEquals(grey.red, grey.green, 1e-5f)
        assertEquals(grey.green, grey.blue, 1e-5f)
        assertEquals(0.8f, grey.red, 1e-5f)
    }

    // Regression: the flash burned to a white blob at alpha 1.0;
    // the design caps orb alpha near 0.7 and holds idle at 0.2 or more.
    @Test
    fun `orb alpha is capped near 0 point 7 and never invisible at the idle floor`() {
        assertEquals(0.7f, orbCoreAlpha(1.0), 1e-6f)
        assertTrue(orbHaloAlpha(1.0) <= 0.35f + 1e-6f)
        assertTrue(orbCoreAlpha(SceneModel.IDLE_FLOOR) >= 0.2f - 1e-6f)
        assertTrue(orbHaloAlpha(SceneModel.IDLE_FLOOR) > 0f)
        assertTrue(orbHaloAlpha(1.0) < orbCoreAlpha(1.0))
    }

    // Regression: the dither tile was random grey at alpha 0.03, which lifted pixels by up to 7.6 of 255.
    @Test
    fun `the dither lifts a dark pixel by at most two code values`() {
        // Source-over of white at alpha a lifts code c by a * (255 - c) / 255, at most a at black.
        val pixels = ditherPixels()
        for (px in pixels) assertTrue((px ushr 24) in 1..2, "dither alpha ${px ushr 24} of 255")
        assertTrue(pixels.any { it and 0xFFFFFF == 0xFFFFFF } && pixels.any { it and 0xFFFFFF == 0 })
    }
}

/** Every stop of the brightness slider, 0 to 1. */
internal fun everyStop(): List<Float> = (0..Brightness.STEPS + 1).map { it / (Brightness.STEPS + 1f) }
