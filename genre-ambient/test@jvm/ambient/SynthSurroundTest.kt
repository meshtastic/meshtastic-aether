package org.meshtastic.aether.ambient

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import java.lang.management.ManagementFactory
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Surround through the ambient synth. Expected values follow from constant-power placement and the ITU-R BS.775
 * fold-down: a surround mix carries the same power as stereo, a voice sits where its bearing points, and the LFE holds
 * only the low end.
 */
class SynthSurroundTest {
    private val rate = TEST_RATE

    private fun Synth.renderChannels(frames: Int, block: Int = 512): FloatArray {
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

    private fun power(x: FloatArray, channels: Int, c: Int, from: Int = 0): Double {
        var sum = 0.0
        val frames = x.size / channels
        for (f in from until frames) {
            val v = x[f * channels + c].toDouble()
            sum += v * v
        }
        return sum / (frames - from)
    }

    private fun db(p: Double) = 10 * log10(p)

    private fun at(voice: Voice, seconds: Double, hz: Double, azimuth: Float) =
        NoteEvent((seconds * rate).toLong(), voice, hz, 0.6f, 0f, 0f, (2.5 * rate).toLong(), 0.5f, 1L, azimuth)

    /** A small scene: placed notes all round the listener, a pad bed and a wet reverb, so every route is in play. */
    private fun scene(layout: ChannelLayout): FloatArray {
        val synth = Synth(rate, layout)
        synth.schedule(controls(0, texture(wet = 0.6f, size = 0.4f)))
        val list = ArrayList<NoteEvent>()
        val voices = listOf(Voice.Bell, Voice.Mallet, Voice.Pluck, Voice.Bowed, Voice.Glass)
        for (i in 0 until 24) {
            val az = (i * 2 * PI / 12 - PI).toFloat()
            list += at(voices[i % voices.size], 0.4 * i, 220.0 * (1 + i % 4), az)
                .copy(pan = 0.7f * kotlin.math.sin(az), reverbSend = 0.5f)
        }
        list += note(Voice.Pad, 0, 110.0, 0.5f, 12.0).copy(pan = -0.3f, reverbSend = 0.4f)
        list += note(Voice.Pad, 0, 165.0, 0.5f, 12.0).copy(pan = 0.3f, reverbSend = 0.4f)
        synth.schedule(ComposerOutput(list, emptyList()))
        return synth.renderChannels(12 * rate)
    }

    // Regression: stereo reading the azimuth would change the default mix the moment composers fill it in.
    @Test
    fun `stereo ignores the azimuth and plays by pan alone`() {
        fun render(withAzimuth: Boolean): FloatArray {
            val synth = Synth(rate)
            val az = if (withAzimuth) 2.5f else Float.NaN
            val bell = at(Voice.Bell, 0.1, 440.0, az).copy(pan = 0.4f, reverbSend = 0.5f)
            synth.schedule(ComposerOutput(listOf(bell), emptyList()))
            return synth.renderChannels(3 * rate)
        }
        assertEquals(render(false).toList(), render(true).toList())
    }

    // Regression: the stereo pan folded south onto north; surround must put a node due south behind the listener.
    @Test
    fun `a dry note due south plays from the speakers behind`() {
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            val synth = Synth(rate, layout)
            synth.schedule(ComposerOutput(listOf(at(Voice.Bowed, 0.0, 330.0, PI.toFloat())), emptyList()))
            val x = synth.renderChannels(2 * rate)
            val ch = layout.channels
            val names = layout.speakers.map { it.name }
            val rear = if (layout == ChannelLayout.Surround51) listOf("SL", "SR") else listOf("BL", "BR")
            val back = rear.sumOf { power(x, ch, names.indexOf(it)) }
            val front = listOf("FL", "FR", "FC").sumOf { power(x, ch, names.indexOf(it)) }
            assertTrue(back > 0.0, "${layout.label} is silent")
            assertTrue(front < back * 1e-6, "${layout.label}: front ${db(front)} dB against back ${db(back)} dB")
        }
    }

    // Regression: copying the bed and reverb into the extra speakers on top of the front
    // makes surround louder than stereo.
    @Test
    fun `a surround mix carries the same power as stereo`() {
        val stereo = scene(ChannelLayout.Stereo)
        val stereoPower = power(stereo, 2, 0) + power(stereo, 2, 1)
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            val x = scene(layout)
            val total = (0 until layout.channels).filter { it != layout.lfeIndex }.sumOf {
                power(
                    x,
                    layout.channels,
                    it,
                )
            }
            val diff = db(total) - db(stereoPower)
            assertTrue(kotlin.math.abs(diff) < 1.0, "${layout.label} is $diff dB from stereo")
        }
    }

    /** Cross, folded and stereo energy sums of [side]: the surround mix [x] folded by [m] against [stereo]. */
    private fun foldSums(
        x: FloatArray,
        stereo: FloatArray,
        m: FloatArray,
        ch: Int,
        side: Int,
    ): Triple<Double, Double, Double> {
        var ab = 0.0
        var aa = 0.0
        var bb = 0.0
        for (f in 0 until x.size / ch) {
            var folded = 0.0
            for (c in 0 until ch) folded += x[f * ch + c] * m[c * 2 + side]
            val s = stereo[f * 2 + side].toDouble()
            ab += folded * s
            aa += folded * folded
            bb += s * s
        }
        return Triple(ab, aa, bb)
    }

    // The surround mix folded down per ITU-R BS.775 keeps each side of the stereo picture.
    @Test
    fun `the stereo fold-down of surround tracks the stereo mix`() {
        val stereo = scene(ChannelLayout.Stereo)
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            val x = scene(layout)
            val ch = layout.channels
            val m = layout.stereoFoldDown
            val frames = x.size / ch
            for (side in 0..1) {
                val (ab, aa, bb) = foldSums(x, stereo, m, ch, side)
                val corr = ab / sqrt(aa * bb)
                val diff = db(aa / frames) - db(bb / frames)
                assertTrue(corr > 0.8, "${layout.label} side $side correlation $corr")
                assertTrue(kotlin.math.abs(diff) < 2.0, "${layout.label} side $side fold-down is $diff dB from stereo")
            }
        }
    }

    // Regression: an LFE fed full range doubles every high note through the subwoofer.
    @Test
    fun `the LFE carries a low drone and not a high bell`() {
        fun lfeShare(voice: Voice, hz: Double): Double {
            val synth = Synth(rate, ChannelLayout.Surround51)
            synth.schedule(controls(0, texture(wet = 0f)))
            synth.schedule(notes(note(voice, 0, hz, 0.7f, 3.0)))
            val x = synth.renderChannels(2 * rate)
            val mains = (0 until 6).filter { it != 3 }.sumOf { power(x, 6, it, rate / 4) }
            return power(x, 6, 3, rate / 4) / mains
        }
        val low = lfeShare(Voice.Drone, 55.0)
        val high = lfeShare(Voice.Bell, 2000.0)
        assertTrue(low > 0.01, "a 55 Hz drone puts only ${db(low)} dB into the LFE")
        assertTrue(high < low * 1e-3, "a 2 kHz bell puts ${db(high)} dB into the LFE against the drone's ${db(low)} dB")
    }

    // Regression: a surround bus that allocates per block adds GC pauses the sink must absorb.
    @Test
    fun `rendering seven point one allocates almost nothing`() {
        val synth = Synth(rate, ChannelLayout.Surround71)
        val list = ArrayList<NoteEvent>()
        val voices = Voice.entries
        for (i in 0 until 60) {
            list += at(voices[i % voices.size], 0.03 + i / 6.0, 110.0 * (1 + i % 6), (i * 0.5f) - 3f)
                .copy(reverbSend = 0.5f)
        }
        synth.schedule(ComposerOutput(list, emptyList()))
        synth.schedule(controls(0, texture(wet = 0.5f).copy(noise = 0.2f)))
        val out = FloatArray(512 * 8)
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
