package org.meshtastic.aether.lofi

import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.ControlEvent
import org.meshtastic.aether.music.Texture
import org.meshtastic.aether.synth.StepSynth
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertTrue

/** Design: the tape hiss under the music is the same level at any sample rate the sink may negotiate. */
class HissRateLevelTest {
    private fun hissDb(rate: Int): Double {
        val synth = StepSynth(rate, LofiTuning)
        val t = Texture(110.0, 0.5f, 0.5f, 0f, 0.2f, 0f, 1f, emptyMap())
        synth.schedule(ComposerOutput(emptyList(), listOf(ControlEvent.SetTexture(0L, t))))
        val buf = FloatArray(512 * 2)
        var sum = 0.0
        var done = 0
        while (done < rate) {
            val n = minOf(512, rate - done)
            synth.render(buf, n)
            for (i in 0 until n * 2) {
                assertTrue(buf[i].isFinite(), "hiss at $rate Hz gave ${buf[i]}")
                sum += buf[i].toDouble() * buf[i]
            }
            done += n
        }
        return 20 * log10(sqrt(sum / (rate * 2)) + 1e-12)
    }

    @Test
    fun `tape hiss keeps its level at 44100 and 96000 hertz`() {
        val ref = hissDb(48_000)
        for (rate in listOf(44_100, 96_000)) {
            val delta = hissDb(rate) - ref
            assertTrue(abs(delta) <= 1.0, "hiss at $rate Hz is ${"%.2f".format(delta)} dB from 48000 Hz")
        }
    }
}
