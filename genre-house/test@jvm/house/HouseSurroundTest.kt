package org.meshtastic.aether.house

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.MusicSynth
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.StepSynth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Surround through the house step synth: placement by bearing, the same power as stereo,
 * and stereo unchanged by bearings.
 */
class HouseSurroundTest {
    private val rate = 32_000

    private fun MusicSynth.renderChannels(frames: Int, block: Int = 512): FloatArray {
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

    private fun power(x: FloatArray, channels: Int, c: Int): Double {
        var sum = 0.0
        for (f in 0 until x.size / channels) {
            val v = x[f * channels + c].toDouble()
            sum += v * v
        }
        return sum / (x.size / channels)
    }

    private fun stab(seconds: Double, azimuth: Float, pan: Float = 0f, send: Float = 0f) =
        NoteEvent((seconds * rate).toLong(), Voice.Stab, 330.0, 0.6f, pan, send, rate.toLong(), 0.5f, 1L, azimuth)

    @Test
    fun `stereo ignores the azimuth and plays by pan alone`() {
        fun render(azimuth: Float): FloatArray {
            val synth = StepSynth(rate, HouseTuning)
            synth.schedule(ComposerOutput(listOf(stab(0.1, azimuth, pan = 0.4f, send = 0.5f)), emptyList()))
            return synth.renderChannels(2 * rate)
        }
        assertEquals(render(Float.NaN).toList(), render(2.5f).toList())
    }

    @Test
    fun `a node due south plays from the rear in 5_1`() {
        val synth = StepSynth(rate, HouseTuning, ChannelLayout.Surround51)
        synth.schedule(ComposerOutput(listOf(stab(0.1, PI.toFloat())), emptyList()))
        val x = synth.renderChannels(rate)
        val front = power(x, 6, 0) + power(x, 6, 1) + power(x, 6, 2)
        val rear = power(x, 6, 4) + power(x, 6, 5)
        assertTrue(rear > 100 * front, "rear $rear front $front")
    }

    @Test
    fun `surround carries the power of stereo`() {
        fun total(layout: ChannelLayout): Double {
            val synth = StepSynth(rate, HouseTuning, layout)
            val notes = (0 until 12).map { i ->
                val az = (i * PI / 6 - PI).toFloat()
                stab(0.3 * i, az, pan = 0.7f * sin(az), send = 0.5f)
            }
            synth.schedule(ComposerOutput(notes, emptyList()))
            val x = synth.renderChannels(6 * rate)
            return (0 until layout.channels).filter { it != layout.lfeIndex }.sumOf { power(x, layout.channels, it) }
        }
        val stereo = total(ChannelLayout.Stereo)
        for (layout in listOf(ChannelLayout.Surround51, ChannelLayout.Surround71)) {
            val diff = 10 * log10(total(layout) / stereo)
            assertTrue(abs(diff) < 1.0, "${layout.label} is $diff dB from stereo")
        }
    }
}
