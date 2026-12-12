package org.meshtastic.aether.holiday

import org.meshtastic.aether.audio.ChannelLayout
import org.meshtastic.aether.music.ComposerOutput
import org.meshtastic.aether.music.LocalMoment
import org.meshtastic.aether.music.NoteEvent
import org.meshtastic.aether.music.Voice
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HolidaySynthTest {
    private val sr = 48_000

    @Test
    fun `synth renders finite audible stereo audio for all jazz trio voices`() {
        val synth = HolidaySynth(sr, ChannelLayout.Stereo)
        val voices = listOf(
            Voice.Mallet, Voice.Pad, Voice.Sub, Voice.HiHatOpen, Voice.HiHatClosed,
            Voice.Snare, Voice.Kick, Voice.Vibes, Voice.Bell, Voice.Pluck,
            Voice.Kalimba, Voice.Shimmer, Voice.Breath, Voice.Gong, Voice.Harp,
        )
        val notes = voices.mapIndexed { idx, v ->
            NoteEvent(
                atFrame = idx * 480L,
                voice = v,
                pitchHz = 110.0 + idx * 45.0,
                velocity = 0.45f,
                pan = -0.4f + idx * 0.06f,
                reverbSend = 0.35f,
                durationFrames = sr / 2L,
                brightness = 0.55f,
            )
        }
        synth.schedule(ComposerOutput(notes, emptyList()))
        val buf = FloatArray(sr * 2)
        synth.render(buf, sr)
        assertEquals(0, synth.nonFiniteHits)
        var peak = 0f
        for (s in buf) {
            assertTrue(s.isFinite(), "non-finite sample $s")
            peak = maxOf(peak, abs(s))
        }
        assertTrue(peak > 0.01f && peak <= 1.0f, "unexpected peak $peak")
    }

    @Test
    fun `surround and headphone modes render finite audio without non finite hits`() {
        val surround = HolidaySynth(sr, ChannelLayout.Surround51)
        val composer = HolidayComposer(seed = 3L, sampleRate = sr, pinFormFull = true)
        surround.schedule(composer.advance(0L, sr.toLong(), LocalMoment(3, 720, 0L)))
        val out51 = FloatArray(sr / 2 * ChannelLayout.Surround51.channels)
        surround.render(out51, sr / 2)
        assertEquals(0, surround.nonFiniteHits)
        assertTrue(out51.any { abs(it) > 0.001f })

        val phones = HolidaySynth(sr, ChannelLayout.Stereo)
        phones.headphones = true
        val fresh = HolidayComposer(seed = 3L, sampleRate = sr, pinFormFull = true)
        phones.schedule(fresh.advance(0L, sr.toLong(), LocalMoment(3, 720, 0L)))
        val outStereo = FloatArray(sr / 2 * 2)
        phones.render(outStereo, sr / 2)
        assertEquals(0, phones.nonFiniteHits)
        assertTrue(outStereo.all { it.isFinite() })
        assertTrue(outStereo.any { abs(it) > 0.001f }, "the headphone render was silent")
    }

    @Test
    fun `a flood of node notes takes node voices and leaves the piano sounding`() {
        val pianoHz = 196.0
        // One node note more than the voices left beside the piano forces a steal; the voices left need none.
        val flooded = pianoLevelAfterNodes(pianoHz, HolidaySynth.VOICE_COUNT)
        val roomy = pianoLevelAfterNodes(pianoHz, HolidaySynth.VOICE_COUNT - 1)
        assertTrue(flooded > roomy * 0.7, "the piano was cut by a node note: $flooded against $roomy")
    }

    @Test
    fun `a lead note finding only bed voices sounding is dropped rather than cutting one`() {
        val over = leadLevelOverBed(bed = true)
        val alone = leadLevelOverBed(bed = false)
        assertTrue(over < alone * 0.1, "the lead stole a bed voice: $over against $alone alone")
    }

    /** The level at the lead's pitch when [bed] fills every voice with a long bass note before it arrives. */
    private fun leadLevelOverBed(bed: Boolean): Double {
        val synth = HolidaySynth(sr, ChannelLayout.Stereo)
        val notes = ArrayList<NoteEvent>()
        if (bed) {
            for (i in 0 until HolidaySynth.VOICE_COUNT) {
                notes += NoteEvent(i * 48L, Voice.Sub, 40.0 + i * 3.0, 0.2f, 0f, 0.1f, sr * 3L, 0.5f)
            }
        }
        notes += NoteEvent(sr / 2L, Voice.Mallet, 1_500.0, 0.7f, 0f, 0.1f, sr / 4L, 0.5f)
        synth.schedule(ComposerOutput(notes, emptyList()))
        val buf = FloatArray(sr * 2)
        synth.render(buf, sr)
        return goertzel(buf, sr / 2, sr, 1_500.0)
    }

    /**
     * The level at [pianoHz] after a piano note's ringing tail meets [nodeNotes] short node bells,
     * each younger than the piano and still ringing too, as a busy broker's packets land over the band.
     */
    private fun pianoLevelAfterNodes(pianoHz: Double, nodeNotes: Int): Double {
        val synth = HolidaySynth(sr, ChannelLayout.Stereo)
        val notes = ArrayList<NoteEvent>()
        notes += NoteEvent(0L, Voice.Mallet, pianoHz, 0.7f, 0f, 0.1f, sr / 20L, 0.5f)
        val spacing = sr / 200L
        for (i in 0 until nodeNotes) {
            notes += NoteEvent(
                atFrame = sr / 16L + i * spacing,
                voice = Voice.Bell,
                pitchHz = 2_000.0 + i * 40.0,
                velocity = 0.3f,
                pan = 0.3f,
                reverbSend = 0.1f,
                durationFrames = sr / 200L,
                brightness = 0.5f,
                node = 100L + i,
            )
        }
        synth.schedule(ComposerOutput(notes, emptyList()))
        val lastNode = sr / 16 + nodeNotes * spacing.toInt()
        val total = lastNode + sr / 10
        val buf = FloatArray(total * 2)
        synth.render(buf, total)
        return goertzel(buf, lastNode, total, pianoHz)
    }

    /** Magnitude of the left channel at [hz] over frames [from] until [to]. */
    private fun goertzel(buf: FloatArray, from: Int, to: Int, hz: Double): Double {
        val coeff = 2 * kotlin.math.cos(2 * kotlin.math.PI * hz / sr)
        var s1 = 0.0
        var s2 = 0.0
        for (i in from until to) {
            val s = buf[2 * i] + coeff * s1 - s2
            s2 = s1
            s1 = s
        }
        return kotlin.math.sqrt(s1 * s1 + s2 * s2 - coeff * s1 * s2) / (to - from)
    }

    @Test
    fun `skip advances time and discards past notes instead of playing them late`() {
        val synth = HolidaySynth(sr, ChannelLayout.Stereo)
        val pastNote = NoteEvent(0L, Voice.Mallet, 440.0, 0.7f, 0f, 0.4f, sr / 4L, 0.6f)
        synth.schedule(ComposerOutput(listOf(pastNote), emptyList()))
        synth.skip(sr.toLong())
        val out = FloatArray(512 * 2)
        synth.render(out, 512)
        assertEquals(0, synth.activeVoices)
        assertTrue(out.all { abs(it) < 1e-5f })
    }
}
