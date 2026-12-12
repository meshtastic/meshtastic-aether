package org.meshtastic.aether.ambient

import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Design: a note is the same level at any sample rate the sink may negotiate, so is the burst that strikes it. */
class StrikeRateLevelTest {
    private val struck = listOf(Voice.Mallet, Voice.Marimba, Voice.Vibes, Voice.Kalimba, Voice.Gong)
    private val plucked = listOf(Voice.Pluck, Voice.Harp)
    private val noisy = listOf(Voice.Breath)

    private fun renderSecond(voice: Voice, rate: Int, seed: Int): FloatArray {
        val v = SynthVoice(rate, seed)
        v.begin(NoteEvent(0L, voice, 220.0, 0.8f, 0f, 0f, rate.toLong(), 0.5f))
        val out = FloatArray(rate)
        v.render(rate, out, 0.5f, 0.2f)
        return out
    }

    /** RMS in dB over the note's first second, with the power averaged over several seeds. */
    private fun levelDb(voice: Voice, rate: Int): Double {
        var power = 0.0
        for (k in 0 until SEEDS) {
            val out = renderSecond(voice, rate, SEED_BASE + SEED_STEP * k)
            var sum = 0.0
            for (s in out) {
                assertTrue(s.isFinite(), "$voice at $rate Hz gave $s")
                sum += s.toDouble() * s
            }
            power += sum / out.size
        }
        return 20 * log10(sqrt(power / SEEDS) + 1e-12)
    }

    private fun assertRateFree(voices: List<Voice>) {
        val off = ArrayList<String>()
        for (voice in voices) {
            val ref = levelDb(voice, REF_RATE)
            for (rate in listOf(44_100, 96_000)) {
                val delta = levelDb(voice, rate) - ref
                if (abs(delta) > TOLERANCE_DB) off += "$voice at $rate Hz is ${"%.2f".format(delta)} dB from 48000 Hz"
            }
        }
        assertTrue(off.isEmpty(), off.joinToString("; "))
    }

    @Test
    fun `struck modal voices keep their level at 44100 and 96000 hertz`() = assertRateFree(struck)

    @Test
    fun `plucked string voices keep their level at 44100 and 96000 hertz`() = assertRateFree(plucked)

    @Test
    fun `breath voice keeps its level at 44100 and 96000 hertz`() = assertRateFree(noisy)

    private fun roomNoiseDb(rate: Int): Double {
        val synth = Synth(rate)
        synth.schedule(controls(0, texture(wet = 0f).copy(noise = 1f)))
        val out = synth.renderAll(rate)
        var sum = 0.0
        for (s in out) {
            assertTrue(s.isFinite(), "room noise at $rate Hz gave $s")
            sum += s.toDouble() * s
        }
        return 20 * log10(sqrt(sum / out.size) + 1e-12)
    }

    @Test
    fun `room noise keeps its level at 44100 and 96000 hertz`() {
        val ref = roomNoiseDb(REF_RATE)
        for (rate in listOf(44_100, 96_000)) {
            val delta = roomNoiseDb(rate) - ref
            assertTrue(abs(delta) <= TOLERANCE_DB, "room noise at $rate Hz is ${"%.2f".format(delta)} dB from 48000 Hz")
        }
    }

    private companion object {
        const val REF_RATE = 48_000
        const val TOLERANCE_DB = 1.0
        const val SEEDS = 64
        const val SEED_BASE = 1_234_567
        const val SEED_STEP = 7_919
    }
}
