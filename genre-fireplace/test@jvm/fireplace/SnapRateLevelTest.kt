package org.meshtastic.aether.fireplace

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import org.meshtastic.aether.synth.SpeakerPanner
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Design: a crackle or knock is the same level at any sample rate the sink may negotiate. */
class SnapRateLevelTest {
    // A short Clap is a tick, Perc a knock and Kick a thump: the voices that strike through a noise burst;
    // a Snare is a snap and a long Clap a pop, which filter raw noise, as do the sap hiss
    // (HiHatOpen) and the draught (Breath).
    private data class Case(val name: String, val voice: Voice, val holdSec: Double)

    private val burstCases = listOf(
        Case("tick", Voice.Clap, 0.01),
        Case("knock", Voice.Perc, 0.1),
        Case("thump", Voice.Kick, 0.1),
        Case("snap", Voice.Snare, 0.05),
        Case("pop", Voice.Clap, 0.2),
        Case("sap", Voice.HiHatOpen, 0.5),
        Case("draught", Voice.Breath, 0.5),
    )

    private fun renderSecond(case: Case, rate: Int, seed: Int): FloatArray {
        val v = FireVoice(rate, seed, SpeakerPanner(ChannelLayout.Stereo))
        v.begin(NoteEvent(0L, case.voice, 220.0, 0.8f, 0f, 0f, (case.holdSec * rate).toLong(), 0.5f))
        val out = FloatArray(rate)
        v.render(rate, out)
        return out
    }

    private fun levelDb(case: Case, rate: Int): Double {
        var power = 0.0
        for (k in 0 until SEEDS) {
            val out = renderSecond(case, rate, SEED_BASE + SEED_STEP * k)
            var sum = 0.0
            for (s in out) {
                assertTrue(s.isFinite(), "${case.name} at $rate Hz gave $s")
                sum += s.toDouble() * s
            }
            power += sum / out.size
        }
        return 20 * log10(sqrt(power / SEEDS) + 1e-12)
    }

    private fun deltas(cases: List<Case>): List<String> {
        val off = ArrayList<String>()
        for (case in cases) {
            val ref = levelDb(case, REF_RATE)
            for (rate in listOf(44_100, 96_000)) {
                val delta = levelDb(case, rate) - ref
                val shown = "%.2f".format(delta)
                if (abs(delta) > TOLERANCE_DB) off += "${case.name} at $rate Hz is $shown dB from 48000 Hz"
            }
        }
        return off
    }

    @Test
    fun `burst driven fire voices keep their level at 44100 and 96000 hertz`() {
        val off = deltas(burstCases)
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
