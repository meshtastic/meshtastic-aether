package org.meshtastic.aether.house

import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.StepSynth
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Design: a drum or breath made of filtered noise is the same level at any sample rate the sink may negotiate. */
class NoiseRateLevelTest {
    // Clap and Breath are pure filtered noise; the kick click, hat and snare noise sit under their tones.
    private val voices = listOf(Voice.Clap, Voice.Breath)

    private fun renderSecond(voice: Voice, rate: Int, seed: Int): FloatArray {
        val synth = StepSynth(rate, HouseTuning.copy(voiceSeed = seed))
        synth.schedule(ComposerOutput(listOf(NoteEvent(0L, voice, 220.0, 0.8f, 0f, 0f, rate / 4L, 0.5f)), emptyList()))
        val out = FloatArray(rate * 2)
        val buf = FloatArray(512 * 2)
        var done = 0
        while (done < rate) {
            val n = minOf(512, rate - done)
            synth.render(buf, n)
            buf.copyInto(out, done * 2, 0, n * 2)
            done += n
        }
        return out
    }

    private fun levelDb(voice: Voice, rate: Int): Double {
        var power = 0.0
        for (k in 0 until SEEDS) {
            var sum = 0.0
            for (s in renderSecond(voice, rate, SEED_BASE + SEED_STEP * k)) {
                assertTrue(s.isFinite(), "$voice at $rate Hz gave $s")
                sum += s.toDouble() * s
            }
            power += sum / (rate * 2)
        }
        return 20 * log10(sqrt(power / SEEDS) + 1e-12)
    }

    @Test
    fun `step synth noise voices keep their level at 44100 and 96000 hertz`() {
        val off = ArrayList<String>()
        for (voice in voices) {
            val ref = levelDb(voice, REF_RATE)
            for (rate in listOf(44_100, 96_000)) {
                val delta = levelDb(voice, rate) - ref
                val shown = "%.2f".format(delta)
                if (abs(delta) > TOLERANCE_DB) off += "$voice at $rate Hz is $shown dB from 48000 Hz"
            }
        }
        assertTrue(off.isEmpty(), off.joinToString("; "))
    }

    private companion object {
        const val REF_RATE = 48_000
        const val TOLERANCE_DB = 1.0
        const val SEEDS = 32
        const val SEED_BASE = 1_234_567
        const val SEED_STEP = 7_919
    }
}
