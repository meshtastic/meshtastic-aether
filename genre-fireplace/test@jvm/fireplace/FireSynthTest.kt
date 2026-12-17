package org.meshtastic.aether.fireplace

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.music.Voice
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FireSynthTest {
    private val rate = 48_000

    private fun FireSynth.renderAll(frames: Int, block: Int = 512): FloatArray {
        val ch = layout.channels
        val out = FloatArray(frames * ch)
        val buf = FloatArray(block * ch)
        var done = 0
        while (done < frames) {
            val n = minOf(block, frames - done)
            render(buf, n)
            buf.copyInto(out, done * ch, 0, n * ch)
            done += n
        }
        return out
    }

    private fun pop(at: Long, azimuth: Float = Float.NaN, pan: Float = 0f) =
        NoteEvent(at, Voice.Clap, 1800.0, 1f, pan, 0.2f, 2400L, 0.5f, 1L, azimuth)

    private fun rms(x: FloatArray, channels: Int, c: Int, fromFrame: Int, toFrame: Int): Double {
        var sum = 0.0
        for (f in fromFrame until toFrame) sum += x[f * channels + c].toDouble().let { it * it }
        return sqrt(sum / (toFrame - fromFrame))
    }

    // Design: with no packets the fire still sounds, so a bed that drops out in a gust lull would leave silence.
    @Test
    fun `the bed alone is audible in every one second window`() {
        val out = FireSynth(rate).renderAll(20 * rate)
        for (s in 1 until 20) {
            val level = 20 * log10(rms(out, 2, 0, s * rate, (s + 1) * rate))
            assertTrue(level > -60.0, "second $s sits at $level dBFS")
        }
    }

    // Design: autocorrelation under 0.3 at lags 1/1000 to 1/60 s; a tonal bed would read as a hum or a pitch.
    @Test
    fun `the bed has no pitch in the range of a hum`() {
        val out = FireSynth(rate).renderAll(6 * rate)
        val n = 2 * rate
        val x = DoubleArray(n) { out[(3 * rate + it) * 2].toDouble() }
        val mean = x.average()
        for (i in x.indices) x[i] -= mean
        var zero = 0.0
        for (v in x) zero += v * v
        var worst = 0.0
        for (lag in rate / 1000..rate / 60) {
            var acc = 0.0
            for (i in 0 until n - lag) acc += x[i] * x[i + lag]
            worst = maxOf(worst, acc / zero)
        }
        assertTrue(worst < 0.3, "autocorrelation peaks at $worst")
    }

    // Design: 200 pops a second stay finite and under the limiter's -1.9 dBFS;
    // a missing limiter or a NaN in a voice fails.
    @Test
    fun `two hundred pops a second stay finite and under the limiter ceiling`() {
        val synth = FireSynth(rate)
        val notes = ArrayList<NoteEvent>()
        for (i in 0 until 600) notes += pop(1000L + i * rate / 200L, pan = if (i % 2 == 0) -0.7f else 0.7f)
        synth.schedule(ComposerOutput(notes, emptyList()))
        val out = synth.renderAll(4 * rate)
        var peak = 0f
        for (v in out) {
            assertTrue(v == v && abs(v) < 1f, "non-finite or full scale sample $v")
            peak = maxOf(peak, abs(v))
        }
        assertEquals(0, synth.nonFiniteHits)
        assertTrue(peak > 0.3f, "the pops barely sound: peak $peak")
        assertTrue(peak <= 0.8035f, "peak $peak is over -1.9 dBFS")
    }

    // Design: azimuth pi/2 is due east, so 5.1 puts more of it on the right speakers than on the left.
    @Test
    fun `a pop at east in five point one sounds more on the right than the left`() {
        fun render(withPops: Boolean): FloatArray {
            val synth = FireSynth(rate, ChannelLayout.Surround51)
            val notes = (0 until 20).map { pop(rate / 2L + it * rate / 10L, azimuth = (PI / 2).toFloat()) }
            synth.schedule(ComposerOutput(if (withPops) notes else emptyList(), emptyList()))
            return synth.renderAll(3 * rate)
        }
        // The bed is the same either way, so the difference is the pops alone.
        val quiet = render(false)
        val pops = render(true)
        val diff = FloatArray(pops.size) { pops[it] - quiet[it] }
        val ch = 6
        val right = rms(diff, ch, 1, rate / 2, 3 * rate) + rms(diff, ch, 5, rate / 2, 3 * rate)
        val left = rms(diff, ch, 0, rate / 2, 3 * rate) + rms(diff, ch, 4, rate / 2, 3 * rate)
        assertTrue(right > 3 * left, "right $right against left $left")
    }

    // Design: night dims the bed by 3 dB, carried to the synth on the texture's Drone layer.
    @Test
    fun `the night level takes the bed down three decibels`() {
        fun bedRms(layer: Float): Double {
            val synth = FireSynth(rate)
            val flat = Texture(130.81, 0.5f, 0.5f, 0.35f, 0.2f, 0f, 0f, mapOf(BED_LEVEL_VOICE to layer))
            synth.schedule(ComposerOutput(emptyList(), listOf(ControlEvent.SetTexture(0L, flat))))
            return rms(synth.renderAll(14 * rate), 2, 0, 8 * rate, 14 * rate)
        }
        val drop = 20 * log10(bedRms(0.7079458f) / bedRms(1f))
        assertEquals(-3.0, drop, 0.3)
    }

    // AGENTS: the render loop allocates nothing; boxing or a temporary array in a voice would add GC pauses.
    @Test
    fun `ten seconds of rendering with every voice allocates almost nothing`() {
        val synth = FireSynth(rate)
        val notes = ArrayList<NoteEvent>()
        val kinds =
            listOf(Voice.Clap, Voice.HiHatClosed, Voice.Snare, Voice.Perc, Voice.Kick, Voice.HiHatOpen, Voice.Breath)
        for (i in 0 until 80) {
            notes += NoteEvent(
                1000L + i * rate / 8L,
                kinds[i % kinds.size],
                400.0 + 60 * i,
                0.7f,
                0.3f,
                0.4f,
                9600L,
                0.5f,
            )
        }
        synth.schedule(ComposerOutput(notes, emptyList()))
        val out = FloatArray(1024)
        synth.render(out, 512)
        val bean = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().threadId()
        val before = bean.getThreadAllocatedBytes(id)
        var frames = 0
        while (frames < 10 * rate) {
            synth.render(out, 512)
            frames += 512
        }
        val delta = bean.getThreadAllocatedBytes(id) - before
        assertTrue(delta < 16 * 1024, "allocated $delta bytes while rendering")
    }
}
