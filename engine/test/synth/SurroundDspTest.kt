package org.meshtastic.aether.synth

import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The limiter and reverb pieces surround adds; expected values follow from linked limiting and from the taps only
 * reading the tank.
 */
class SurroundDspTest {
    private val rate = 48_000

    // Regression: a surround frame limited per channel moves the image; a stereo one must match the two-channel path
    // exactly.
    @Test
    fun `an eight-channel limiter takes one gain from the loudest channel`() {
        val lim = PeakLimiter(rate, channels = 8)
        val frame = FloatArray(8)
        val out = FloatArray(8)
        var settled = FloatArray(8)
        for (i in 0 until rate / 4) {
            for (c in 0 until 8) frame[c] = if (c == 5) 4f else 0.2f
            lim.processFrame(frame, 0, out, 0)
            if (i == rate / 4 - 1) settled = out.copyOf()
        }
        val g = settled[0] / 0.2f
        assertEquals(PeakLimiter.THRESHOLD / 4f, g, 1e-3f)
        for (c in 0 until 8) if (c != 5) assertEquals(settled[0], settled[c], 0f)
        assertEquals(PeakLimiter.THRESHOLD, settled[5], 1e-3f)
    }

    @Test
    fun `a two-channel processFrame matches process sample for sample`() {
        val a = PeakLimiter(rate)
        val b = PeakLimiter(rate)
        val pairA = FloatArray(2)
        val pairB = FloatArray(2)
        val frame = FloatArray(2)
        for (i in 0 until 20_000) {
            val x = (if (i in 5000..9000) 5.0 else 0.4) * sin(i * 0.031)
            frame[0] = x.toFloat()
            frame[1] = (-0.6 * x).toFloat()
            a.process(frame[0], frame[1], pairA)
            b.processFrame(frame, 0, pairB, 0)
            assertEquals(pairA[0], pairB[0], 0f, "frame $i")
            assertEquals(pairA[1], pairB[1], 0f, "frame $i")
        }
    }

    private fun impulse(n: Int) = FloatArray(n).also { it[0] = 1f }

    private fun rms(x: FloatArray, from: Int) = sqrt(x.drop(from).sumOf { (it * it).toDouble() } / (x.size - from))

    private fun correlation(a: FloatArray, b: FloatArray, from: Int): Double {
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (i in from until a.size) {
            ab += a[i] * b[i]
            aa += a[i] * a[i]
            bb += b[i] * b[i]
        }
        return ab / sqrt(aa * bb)
    }

    private class Wet(val l: FloatArray, val r: FloatArray, val rl: FloatArray, val rr: FloatArray)

    private fun renderWet(rear: Boolean, frames: Int): Wet {
        val reverb = Reverb(rate)
        reverb.setRt60(12.0)
        val input = impulse(frames)
        val w = Wet(FloatArray(frames), FloatArray(frames), FloatArray(frames), FloatArray(frames))
        val block = 64
        val inBlock = FloatArray(block)
        val l = FloatArray(block)
        val r = FloatArray(block)
        val pair = FloatArray(2 * block)
        if (rear) reverb.rear = pair
        var at = 0
        while (at < frames) {
            val n = minOf(block, frames - at)
            input.copyInto(inBlock, 0, at, at + n)
            reverb.process(inBlock, l, r, n)
            l.copyInto(w.l, at, 0, n)
            r.copyInto(w.r, at, 0, n)
            for (i in 0 until n) {
                w.rl[at + i] = pair[2 * i]
                w.rr[at + i] = pair[2 * i + 1]
            }
            at += n
        }
        return w
    }

    // Regression: reading rear taps must never change the front pair, or the stereo mix would drift from surround.
    @Test
    fun `the rear taps leave the front pair unchanged`() {
        val with = renderWet(rear = true, frames = rate)
        val without = renderWet(rear = false, frames = rate)
        assertEquals(without.l.toList(), with.l.toList())
        assertEquals(without.r.toList(), with.r.toList())
    }

    // Regression: copying the front tail to the rear speakers makes a phantom image in the middle of the room, not a
    // space around it.
    @Test
    fun `the rear tail is about as loud as the front and decorrelated from it`() {
        val w = renderWet(rear = true, frames = rate * 2)
        val from = rate / 5
        val front = (rms(w.l, from) + rms(w.r, from)) / 2
        val back = (rms(w.rl, from) + rms(w.rr, from)) / 2
        val db = 20 * kotlin.math.log10(back / front)
        assertTrue(abs(db) < 3.0, "rear is $db dB from front")
        for ((name, c) in listOf(
            "L-RL" to correlation(w.l, w.rl, from),
            "R-RR" to correlation(w.r, w.rr, from),
            "L-RR" to correlation(w.l, w.rr, from),
            "R-RL" to correlation(w.r, w.rl, from),
            "RL-RR" to correlation(w.rl, w.rr, from),
        )) {
            assertTrue(abs(c) < 0.3, "$name correlation $c")
        }
    }
}
