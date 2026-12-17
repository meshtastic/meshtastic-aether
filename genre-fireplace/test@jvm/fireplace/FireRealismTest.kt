package org.meshtastic.aether.fireplace

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.Rng
import org.meshtastic.aether.synth.SpeakerPanner
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

class FireRealismTest {
    private val rate = 48_000

    private fun voice(note: NoteEvent, seconds: Double = 0.5): FloatArray {
        val v = FireVoice(rate, 77, SpeakerPanner(ChannelLayout.Stereo))
        v.begin(note)
        val out = FloatArray((seconds * rate).toInt())
        v.render(out.size, out)
        return out
    }

    private fun note(voice: Voice, hz: Double, holdSec: Double = 0.05) =
        NoteEvent(0L, voice, hz, 0.5f, 0f, 0f, (holdSec * rate).toLong(), 0.5f)

    private fun bandPower(x: FloatArray, fromHz: Int, toHz: Int, step: Int = 50): Double {
        var sum = 0.0
        var f = fromHz
        while (f < toHz) {
            var re = 0.0
            var im = 0.0
            for (i in x.indices) {
                val w = 0.5 - 0.5 * cos(2 * PI * i / x.size)
                re += x[i] * w * cos(2 * PI * f * i / rate)
                im += x[i] * w * sin(2 * PI * f * i / rate)
            }
            sum += re * re + im * im
            f += step
        }
        return sum
    }

    private fun bed(channel: Int, seconds: Int = 8): FloatArray {
        val synth = FireSynth(rate)
        val out = FloatArray(2 * 512)
        val keep = FloatArray(seconds * rate)
        var done = 0
        repeat(2 * rate / 512 + seconds * rate / 512) {
            synth.render(out, 512)
            val at = done - 2 * rate
            if (at >= 0 && at + 512 <= keep.size) for (i in 0 until 512) keep[at + i] = out[2 * i + channel]
            done += 512
        }
        return keep
    }

    // Owner ear check: the fire sounded like static. A steady bright bed (hiss, fizz) fails; the bed must sit at least
    // 20 dB under its 100 to 500 Hz band above 4 kHz.
    @Test
    fun `the bed holds almost nothing above four kilohertz`() {
        val bed = bed(0)
        var high = 0.0
        var low = 0.0
        for (w in 0 until 4) {
            val x = bed.copyOfRange(w * 2 * rate, w * 2 * rate + 16_384)
            high += bandPower(x, 4000, 12_000, 100)
            low += bandPower(x, 100, 500, 25)
        }
        val ratio = 10 * log10(high * 25 / (low * 100))
        assertTrue(ratio < -20.0, "above 4 kHz sits at $ratio dB against 100 to 500 Hz per bin")
    }

    // Checklist: the stereo bed is decorrelated between channels, inter-channel correlation under 0.3.
    @Test
    fun `the stereo bed channels are decorrelated`() {
        val l = bed(0)
        val r = bed(1)
        var ll = 0.0
        var rr = 0.0
        var lr = 0.0
        for (i in l.indices) {
            ll += l[i] * l[i]
            rr += r[i] * r[i]
            lr += l[i] * r[i]
        }
        val corr = lr / sqrt(ll * rr)
        assertTrue(abs(corr) < 0.3, "correlation $corr")
    }

    // Checklist: crackle bands are broad (Q 2 or less), so a snap never rings like a water drop. Averaged over many
    // snaps, the spectrum's spread around its mean frequency is at least a quarter of that frequency (a Q 12 ringing
    // band spreads under a twentieth).
    @Test
    fun `snap spectra are broad and do not ring`() {
        val freqs = (200..8000 step 50).toList()
        for (hz in doubleArrayOf(1000.0, 1800.0, 2800.0)) {
            val avg = DoubleArray(freqs.size)
            for (seed in 1..16) {
                val v = FireVoice(rate, seed * 31, SpeakerPanner(ChannelLayout.Stereo))
                v.begin(note(Voice.Clap, hz, holdSec = 0.04))
                val x = FloatArray(1024)
                v.render(x.size, x)
                for (k in freqs.indices) avg[k] += bandPower(x, freqs[k], freqs[k] + 1, 1)
            }
            val total = avg.sum()
            val mean = freqs.indices.sumOf { avg[it] * freqs[it] } / total
            val spread = sqrt(freqs.indices.sumOf { avg[it] * (freqs[it] - mean) * (freqs[it] - mean) } / total)
            assertTrue(spread > mean / 4, "snap at $hz Hz spreads $spread Hz around $mean Hz")
        }
    }

    // Checklist: each snap has a sub-millisecond attack: its energy starts at once instead of fading in, so the first
    // millisecond holds a real share of the first ten.
    @Test
    fun `ticks and snaps spend their energy from the first millisecond`() {
        for ((hz, hold) in listOf(5000.0 to 0.012, 1800.0 to 0.04, 1100.0 to 0.04)) {
            val x = voice(note(Voice.Clap, hz, hold))
            val first = x.take(rate / 1000).sumOf { it.toDouble() * it }
            val ten = x.take(rate / 100).sumOf { it.toDouble() * it }
            assertTrue(
                first > 0.15 * ten,
                "class at $hz Hz holds ${first / ten} of its energy in the first millisecond",
            )
        }
    }

    // Checklist: a log knock is a wood thunk with a noise burst, not a pitched tone: over 5 to 90 ms no 100 to 2000 Hz
    // bin stands more than 6 dB over the mean of its own octave (a ringing body stands 8 dB or more).
    @Test
    fun `a log knock is not a pitched tone`() {
        for (hz in doubleArrayOf(85.0, 110.0, 140.0)) {
            val x = voice(note(Voice.Perc, hz, holdSec = 0.22))
            val len = 4096
            val freqs = (100..2000 step 10).toList()
            val p = DoubleArray(freqs.size) { k ->
                val seg = FloatArray(len) { x[240 + it] }
                bandPower(seg, freqs[k], freqs[k] + 1, 1)
            }
            var worst = 0.0
            for (k in freqs.indices) {
                if (freqs[k] < 130 || freqs[k] > 1500) continue
                val near = freqs.indices.filter { freqs[it] >= freqs[k] / 1.414 && freqs[it] <= freqs[k] * 1.414 }
                worst = maxOf(worst, 10 * log10(p[k] / near.map { p[it] }.average()))
            }
            assertTrue(worst < 6.0, "knock at $hz Hz has a peak $worst dB over its octave")
        }
    }

    // Checklist: sap hiss is an irregular sputter: it drops to real gaps (under 5% of its loudest 1 ms)
    // for a good share of its length (a gate left open has none) and its loud segments vary in length
    // (coefficient of variation 0.5 or more).
    @Test
    fun `sap hiss sputters with real gaps and irregular segment lengths`() {
        val lengths = ArrayList<Int>()
        var silent = 0
        var frames = 0
        for (seed in 1..12) {
            val sap = SapHiss(rate, Rng(seed))
            val total = sap.begin(5500.0).toInt()
            val win = rate / 1000
            val env = DoubleArray(total / win) { w ->
                var s = 0.0
                for (i in 0 until win) s += abs(sap.next((w * win + i).toLong()))
                s / win
            }
            val top = env.max()
            val body = env.drop(env.size / 10).take(env.size / 2)
            silent += body.count { it < 0.05 * top }
            frames += body.size
            var run = 0
            for (e in env) {
                if (e > 0.25 * top) {
                    run++
                } else if (run > 0) {
                    lengths += run
                    run = 0
                }
            }
        }
        val mean = lengths.average()
        val cv = sqrt(lengths.map { (it - mean) * (it - mean) }.average()) / mean
        assertTrue(silent.toDouble() / frames > 0.1, "only ${silent.toDouble() / frames} of the hiss is silent")
        assertTrue(cv > 0.5, "${lengths.size} segments with variation $cv")
    }
}
