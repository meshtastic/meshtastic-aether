package org.meshtastic.aether.fireplace

import org.meshtastic.aether.synth.SmoothedTexture
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertTrue

class BedLevelParityTest {
    private val seg = 16384
    private val seeds = 8
    private val seconds = 30
    private val bands = linkedMapOf(
        "lap 15 to 60 Hz" to (15.0 to 60.0),
        "roar 300 to 500 Hz" to (300.0 to 500.0),
        "flame 700 to 1200 Hz" to (700.0 to 1200.0),
        "hiss 2500 to 3500 Hz" to (2500.0 to 3500.0),
    )

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                re[i] = re[j].also { re[j] = re[i] }
                im[i] = im[j].also { im[j] = im[i] }
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (s in 0 until n step len) {
                for (k in 0 until len / 2) {
                    val wr = cos(ang * k)
                    val wi = sin(ang * k)
                    val a = s + k
                    val b = a + len / 2
                    val tr = re[b] * wr - im[b] * wi
                    val ti = re[b] * wi + im[b] * wr
                    re[b] = re[a] - tr
                    im[b] = im[a] - ti
                    re[a] += tr
                    im[a] += ti
                }
            }
            len = len shl 1
        }
    }

    private fun addSegment(sig: FloatArray, from: Int, rate: Int, power: MutableMap<String, Double>) {
        val re = DoubleArray(seg) { sig[from + it] * (0.5 - 0.5 * cos(2 * PI * it / seg)) }
        val im = DoubleArray(seg)
        fft(re, im)
        for ((name, hz) in bands) {
            val lo = (hz.first * seg / rate).toInt()
            val hi = (hz.second * seg / rate).toInt()
            var sum = 0.0
            for (k in lo..hi) sum += re[k] * re[k] + im[k] * im[k]
            power[name] = power.getValue(name) + sum / seg
        }
    }

    private fun renderBed(rate: Int, seed: Int): FloatArray {
        val chain = BedChain(rate, seed * 7919)
        val texture = SmoothedTexture(rate)
        val sig = FloatArray(seconds * rate)
        val out = FloatArray(512)
        var done = 0
        while (done < sig.size) {
            val n = minOf(out.size, sig.size - done)
            chain.render(n, out, texture, 1f)
            out.copyInto(sig, done, 0, n)
            done += n
        }
        assertTrue(sig.all { it.isFinite() }, "bed output at $rate Hz is not finite")
        return sig
    }

    /** Mean power per band in dB, over [seeds] chains of [seconds] each, Welch with Hann segments. */
    private fun bandLevels(rate: Int): Map<String, Double> {
        val power = bands.keys.associateWith { 0.0 }.toMutableMap()
        var segments = 0
        for (seed in 1..seeds) {
            val sig = renderBed(rate, seed)
            for (from in 0..sig.size - seg step seg) {
                addSegment(sig, from, rate, power)
                segments++
            }
        }
        return power.mapValues { 10 * log10(it.value / segments) }
    }

    // Design: the bed's level does not depend on the sample rate; the output device rate must not change how loud
    // the roar, flicker, lapping and hiss are.
    @Test
    fun `every band of the bed keeps its level at 44100 and 96000 Hz relative to 48000`() {
        val ref = bandLevels(48_000)
        val off = mutableListOf<String>()
        for (rate in listOf(44_100, 96_000)) {
            val got = bandLevels(rate)
            for (name in bands.keys) {
                val diff = got.getValue(name) - ref.getValue(name)
                val within = diff.isFinite() && kotlin.math.abs(diff) < 1.0
                if (!within) off += "$name at $rate Hz is $diff dB from 48000 Hz"
            }
        }
        assertTrue(off.isEmpty(), off.joinToString())
    }

    /** Mean of [sample] over [seeds] chains of [seconds], as a level in dB; [shape] maps a sample first. */
    private fun levelDb(rate: Int, pick: (BedChain) -> Float, shape: (Float) -> Double): Double {
        var sum = 0.0
        for (seed in 1..seeds) {
            val chain = BedChain(rate, seed * 7919)
            repeat(seconds * rate) { sum += shape(pick(chain)) }
        }
        return 10 * log10(sum / (seeds.toLong() * seconds * rate))
    }

    // Design: the gate is normalized to a mean gain of one, so it must stay there at any rate.
    @Test
    fun `the hiss gate keeps its mean gain at any rate`() {
        val ref = levelDb(48_000, { it.burst() }) { it.toDouble() }
        for (rate in listOf(44_100, 96_000)) {
            val diff = levelDb(rate, { it.burst() }) { it.toDouble() } - ref
            assertTrue(kotlin.math.abs(diff) < 1.0, "hiss gate at $rate Hz is $diff dB from 48000 Hz")
        }
    }

    @Test
    fun `the flame flicker keeps its depth at any rate`() {
        val ref = levelDb(48_000, { it.wobble() }) { (it - 1.0) * (it - 1.0) }
        for (rate in listOf(44_100, 96_000)) {
            val diff = levelDb(rate, { it.wobble() }) { (it - 1.0) * (it - 1.0) } - ref
            assertTrue(kotlin.math.abs(diff) < 1.0, "flicker at $rate Hz is $diff dB from 48000 Hz")
        }
    }
}
