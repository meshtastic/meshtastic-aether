package org.meshtastic.aether.synth

import org.meshtastic.aether.audio.ChannelLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Expected values come from the constant-power pan law and Pulkki's 2D VBAP, not from a run of the code. */
class SpeakerPannerTest {
    private val deg = PI / 180.0

    private fun gains(layout: ChannelLayout, azimuthDegrees: Double, pan: Float = 0f): FloatArray {
        val out = FloatArray(layout.channels)
        val az = if (azimuthDegrees.isNaN()) Float.NaN else (azimuthDegrees * deg).toFloat()
        SpeakerPanner(layout).gains(az, pan, out)
        return out
    }

    private fun power(g: FloatArray) = g.sumOf { (it * it).toDouble() }

    // Regression: stereo must stay the pan law the synths always used, so the default mix does not change.
    @Test
    fun `stereo is the constant-power pan of the note's pan and ignores azimuth`() {
        for (pan in listOf(-1f, -0.7f, 0f, 0.3f, 1f)) {
            val angle = (pan + 1f) * PI.toFloat() / 4f
            val g = gains(ChannelLayout.Stereo, 120.0, pan)
            assertEquals(cos(angle), g[0])
            assertEquals(sin(angle), g[1])
        }
    }

    @Test
    fun `surround gains are constant power all the way round`() {
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            var a = -180.0
            while (a <= 180.0) {
                assertEquals(1.0, power(gains(layout, a)), 1e-5, "${layout.label} at $a")
                a += 7.5
            }
        }
    }

    // Regression: a source at a speaker's own azimuth must not leak into its neighbor.
    @Test
    fun `a source at a speaker's azimuth plays only from that speaker`() {
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            for ((i, s) in layout.speakers.withIndex()) {
                val az = s.azimuthDegrees ?: continue
                val g = gains(layout, az)
                for (c in g.indices) {
                    assertEquals(
                        if (c == i) 1f else 0f,
                        g[c],
                        1e-5f,
                        "${layout.label} ${s.name} ch $c",
                    )
                }
            }
        }
    }

    @Test
    fun `the LFE takes no placed voice`() {
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            for (a in -180..180 step 15) assertEquals(0f, gains(layout, a.toDouble())[layout.lfeIndex])
        }
    }

    // The VBAP pair's gains point the summed speaker vector straight at the source.
    @Test
    fun `the summed speaker vector points at the source`() {
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            for (a in listOf(-170.0, -100.0, -45.0, 10.0, 60.0, 100.0, 135.0, 179.0)) {
                val g = gains(layout, a)
                var x = 0.0
                var y = 0.0
                for ((i, s) in layout.speakers.withIndex()) {
                    val az = (s.azimuthDegrees ?: continue) * deg
                    x += g[i] * sin(az)
                    y += g[i] * cos(az)
                }
                assertEquals(a, atan2(x, y) / deg, 1e-3, "${layout.label} at $a")
            }
        }
    }

    // Regression: south used to collapse to center; behind must now play from the rear speakers only.
    @Test
    fun `a source behind plays from the rear and not the front`() {
        val g51 = gains(ChannelLayout.Surround51, 180.0)
        assertEquals(0f, g51[0] + g51[1] + g51[2], 1e-6f)
        assertEquals(g51[4], g51[5], 1e-6f)
        val g71 = gains(ChannelLayout.Surround71, 180.0)
        assertEquals(0f, g71[0] + g71[1] + g71[2] + g71[6] + g71[7], 1e-6f)
        assertEquals(g71[4], g71[5], 1e-6f)
    }

    @Test
    fun `no azimuth places by pan on the front arc`() {
        val center = gains(ChannelLayout.Surround51, Double.NaN, 0f)
        assertEquals(1f, center[2], 1e-6f)
        val right = gains(ChannelLayout.Surround51, Double.NaN, 1f)
        assertEquals(1f, right[1], 1e-6f)
        val half = gains(ChannelLayout.Surround71, Double.NaN, -0.5f)
        assertTrue(half[0] > 0f && half[2] > 0f && abs(half[1]) < 1e-6f)
        val direct = gains(ChannelLayout.Surround71, -15.0)
        for (c in half.indices) assertEquals(direct[c], half[c], 1e-6f)
    }
}
