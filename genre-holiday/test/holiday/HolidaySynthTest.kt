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
            Voice.Kalimba, Voice.Shimmer, Voice.Breath,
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
