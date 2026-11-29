package org.meshtastic.aether.tools

import org.meshtastic.aether.Genres
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SR = 48_000

/** docs/tools.md, Loudness: the targets every genre's offline render must meet. */
private const val BUSY_TARGET_LUFS = -16.0
private const val BUSY_TOLERANCE_LU = 2.0
private const val SPARSE_LOUDEST_LUFS = -16.0
private const val SPARSE_QUIETEST_LUFS = -24.0
private const val TRUE_PEAK_CEILING_DBTP = -1.0
private const val RENDER_SECONDS = 300

class TruePeakTest {
    // Regression: a sample-peak meter reads a quarter-rate sine sampled at 45 degrees 3 dB low, missing a DAC's overs.
    @Test
    fun `a 12 kHz sine sampled between its crests reads its amplitude as true peak and not its sample peak`() {
        val amplitude = 0.5
        val tp = TruePeak()
        var samplePeak = 0.0
        for (i in 0 until SR) {
            val x = amplitude * sin(2 * PI * 12_000.0 * i / SR + PI / 4)
            samplePeak = maxOf(samplePeak, kotlin.math.abs(x))
            tp.push(x, x)
        }
        assertEquals(20 * log10(amplitude), tp.dbtp, 0.1)
        assertEquals(20 * log10(amplitude * sin(PI / 4)), 20 * log10(samplePeak), 0.01)
    }

    @Test
    fun `silence has no true peak`() {
        val tp = TruePeak()
        repeat(1000) { tp.push(0.0, 0.0) }
        assertEquals(Double.NEGATIVE_INFINITY, tp.dbtp)
    }
}

class LoudnessTargetTest {
    // Regression: the device pass heard the mix at the limiter on every peak, with overs past -1 dBTP; a gain change in
    // any genre's synth or the shared limiter must keep each genre near the documented loudness.
    @Test
    fun `every genre on a busy mesh lands near minus 16 LUFS with true peak under minus 1 dBTP`() {
        val misses = Genres.all.mapNotNull { genre ->
            val m = measureLoudness(genre, Density.Busy, RENDER_SECONDS)
            val loud = abs(m.integratedLufs - BUSY_TARGET_LUFS) <= BUSY_TOLERANCE_LU
            val peak = m.truePeakDbtp <= TRUE_PEAK_CEILING_DBTP
            if (loud && peak) null else "${genre.id} ${m.integratedLufs} LUFS ${m.truePeakDbtp} dBTP"
        }
        assertTrue(misses.isEmpty(), "busy renders off target: $misses")
    }

    @Test
    fun `every genre on a sparse mesh stays audible and below the busy mix`() {
        val misses = Genres.all.mapNotNull { genre ->
            val m = measureLoudness(genre, Density.Sparse, RENDER_SECONDS)
            val loud = m.integratedLufs in SPARSE_QUIETEST_LUFS..SPARSE_LOUDEST_LUFS
            val peak = m.truePeakDbtp <= TRUE_PEAK_CEILING_DBTP
            if (loud && peak) null else "${genre.id} ${m.integratedLufs} LUFS ${m.truePeakDbtp} dBTP"
        }
        assertTrue(misses.isEmpty(), "sparse renders off target: $misses")
    }
}
