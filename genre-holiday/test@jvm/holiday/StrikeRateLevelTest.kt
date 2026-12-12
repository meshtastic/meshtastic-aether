package org.meshtastic.aether.holiday

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.SpeakerPanner
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Design: a note is the same level at any sample rate the sink may negotiate, so the noise burst behind it is too. */
class StrikeRateLevelTest {
    // Pluck and Harp take the plucked string, Gong and Kalimba the modal strike. The piano hammer and bass pluck sit
    // under their oscillators and do not move the voice's level.
    private val voices = listOf(Voice.Pluck, Voice.Harp, Voice.Gong, Voice.Kalimba)

    private fun renderSecond(voice: Voice, rate: Int, seed: Int): FloatArray {
        val v = HolidayVoice(rate, seed, SpeakerPanner(ChannelLayout.Stereo))
        v.begin(NoteEvent(0L, voice, 220.0, 0.8f, 0f, 0f, rate.toLong(), 0.5f))
        val out = FloatArray(rate)
        v.render(rate, out, 0.5f)
        return out
    }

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

    @Test
    fun `holiday burst voices keep their level at 44100 and 96000 hertz`() {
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

    private companion object {
        const val REF_RATE = 48_000
        const val TOLERANCE_DB = 1.0
        const val SEEDS = 64
        const val SEED_BASE = 1_234_567
        const val SEED_STEP = 7_919
    }
}
